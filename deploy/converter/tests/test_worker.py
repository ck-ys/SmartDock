# -*- coding: utf-8 -*-
"""文档转换工人的单元测试（工人 = 同目录上一级的 worker.py，也就是镜像里跑的那一份）。

纪律（仓规）：不起任何 socket、不监听任何端口——HTTP 全走内存假 requests（FakeRequests），
soffice 一律用假的或拿 Python 自己当「子进程」替身，本机没有 LibreOffice 也不影响。
跑法：cd deploy/converter && python -m unittest discover -s tests -v
（不加 -I：requests 装在当前用户的 site-packages 里，隔离模式看不到它；镜像里装在系统目录不受影响）

每条用例都对应实现里一段具体逻辑——把那段实现删掉，这条用例就会红（见人话日志的变异记录）。
协议本身（URL / 方法 / 参数名）另由 tests/test_protocol_guard.py 拿后端控制器源码对账。
"""

from __future__ import annotations

import io
import json
import os
import signal
import subprocess
import sys
import tempfile
import time
import unittest
import zipfile
from pathlib import Path
from unittest import mock

import requests

# 不依赖「当前目录在不在 sys.path 里」：手工补上工人代码所在目录
sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import worker  # noqa: E402


# ---- 内存假 requests：按「方法 + URL 结尾」挂响应，记下每一笔请求 ----

class Call:
    """一笔发出的请求：方法 / URL / 查询参数 / JSON 体 / 令牌头 / 上传的文件。"""

    def __init__(self, method, url, kwargs):
        self.method = method
        self.url = url
        self.params = kwargs.get("params")
        self.json = kwargs.get("json")
        self.headers = kwargs.get("headers")
        self.timeout = kwargs.get("timeout")
        self.file = None  # (文件名, 字节, 类型)
        files = kwargs.get("files") or {}
        if "file" in files:
            name, handle, ctype = files["file"]
            self.file = (name, handle.read(), ctype)


class FakeResponse:
    def __init__(self, status_code=200, json_data=None, chunks=()):
        self.status_code = status_code
        self._json = json_data
        self.chunks = list(chunks)  # 留在对象上：断言「超限后不再继续读」要看剩几块

    def json(self):
        if self._json is None:
            raise ValueError("这趟响应没有 JSON 体")
        return self._json

    def raise_for_status(self):
        if self.status_code >= 400:
            raise requests.HTTPError(f"HTTP {self.status_code}")

    def iter_content(self, chunk_size):
        while self.chunks:
            yield self.chunks.pop(0)

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class FakeRequests:
    RequestException = requests.RequestException  # 工人 except 子句要认这个类

    def __init__(self):
        self.calls = []
        self.routes = []  # (方法, URL 结尾, 响应或 None, 要抛的异常或 None, 回调或 None)

    def add(self, method, suffix, response=None, error=None, on_call=None):
        self.routes.append((method, suffix, response, error, on_call))

    def _call(self, method, url, kwargs):
        call = Call(method, url, kwargs)
        self.calls.append(call)
        for m, suffix, response, error, on_call in self.routes:
            if m == method and url.endswith(suffix):
                if on_call is not None:
                    on_call(call)
                if error is not None:
                    raise error
                return response
        raise AssertionError(f"工人发了一笔没排到的请求：{method} {url}")

    def get(self, url, **kwargs):
        return self._call("GET", url, kwargs)

    def post(self, url, **kwargs):
        return self._call("POST", url, kwargs)

    def to(self, suffix):
        return [c for c in self.calls if c.url.endswith(suffix)]


# ---- 素材 ----

def pptx_bytes(content=b"<p:sldId /><p:sldId />", extra=None):
    """现造一个合法的小 pptx（本质是 zip），里面放演示文稿主文件。"""
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("ppt/presentation.xml", content)
        for name, data in (extra or {}).items():
            zf.writestr(name, data)
    return buf.getvalue()


class WorkerTestCase(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.fake = FakeRequests()
        self.patches = [
            mock.patch.object(worker, "requests", self.fake),
            mock.patch.object(worker, "TMP_DIR", str(self.tmp)),
            mock.patch.object(worker, "BACKEND", "http://backend.test"),
            mock.patch.object(worker, "TOKEN", "test-token"),
            mock.patch.object(worker, "WORKER_ID", "worker-test"),
            mock.patch.object(worker, "HEADERS", {"X-Converter-Token": "test-token"}),
        ]
        for p in self.patches:
            p.start()
        self.reset_state()

    def tearDown(self):
        worker._stop.clear()
        for p in reversed(self.patches):
            p.stop()
        self._tmp.cleanup()

    def reset_state(self):
        worker._state.update(status="IDLE", task=None, done=0, message="")
        worker._stop.clear()

    def patch(self, attr, value):
        """再叠一层补丁（按启动的倒序收尾），别用 patch.stopall——会连 setUp 的补丁一起停两次。"""
        p = mock.patch.object(worker, attr, value)
        p.start()
        self.addCleanup(p.stop)
        return value

    def write(self, name, data):
        path = self.tmp / name
        path.write_bytes(data)
        return str(path)


# ================= 领活 =================

class ClaimTests(WorkerTestCase):
    def test_claim_is_a_long_poll_get_with_worker_id(self):
        task = {"taskId": 7, "sourceName": "demo.pptx", "sourceBytes": 10}
        self.fake.add("GET", worker.PATHS["claim"], FakeResponse(200, {"task": task}))

        self.assertEqual(worker.claim(), task)

        call = self.fake.to(worker.PATHS["claim"])[0]
        self.assertEqual(call.params, {"workerId": "worker-test", "wait": 25, "leaseAware": "true"})
        self.assertEqual(call.headers, {"X-Converter-Token": "test-token"})
        self.assertEqual(call.timeout, 40)

    def test_claim_returns_none_when_nothing_to_do(self):
        self.fake.add("GET", worker.PATHS["claim"], FakeResponse(200, {"task": None}))
        self.assertIsNone(worker.claim())

    def test_claim_exits_with_code_3_when_token_is_rejected(self):
        self.fake.add("GET", worker.PATHS["claim"], FakeResponse(401, {"ok": False}))
        with self.assertRaises(SystemExit) as ctx:
            worker.claim()
        self.assertEqual(ctx.exception.code, 3)

    def test_claim_network_error_backs_off_and_returns_none(self):
        self.fake.add("GET", worker.PATHS["claim"], error=requests.ConnectionError("后端没起来"))
        with mock.patch.object(worker.time, "sleep") as sleep:
            self.assertIsNone(worker.claim())
        sleep.assert_called_once_with(3)


# ================= 原文件三道检查 =================

class CheckSourceTests(WorkerTestCase):
    def test_rejects_other_extensions(self):
        for name in ("a.docx", "a.exe", "a.pptx.txt"):
            with self.assertRaises(ValueError, msg=f"应拒绝 {name}"):
                worker.check_source(name, self.write("x", b"x"))

    def test_rejects_file_over_source_limit(self):
        path = self.write("big.ppt", b"x" * 11)
        with mock.patch.object(worker, "MAX_SOURCE", 10):
            with self.assertRaises(ValueError) as ctx:
                worker.check_source("big.ppt", path)
        self.assertIn("文件太大", str(ctx.exception))

    def test_rejects_pptx_with_too_many_entries(self):
        extra = {f"ppt/slides/slide{i}.xml": b"<x/>" for i in range(6)}
        path = self.write("many.pptx", pptx_bytes(extra=extra))
        with mock.patch.object(worker, "MAX_ZIP_ENTRIES", 5):
            with self.assertRaises(ValueError) as ctx:
                worker.check_source("many.pptx", path)
        self.assertIn("条目太多", str(ctx.exception))

    def test_rejects_pptx_that_inflates_too_much(self):
        path = self.write("big.pptx", pptx_bytes(content=b"<p:sldId />" * 100))
        with mock.patch.object(worker, "MAX_UNCOMPRESSED", 50):
            with self.assertRaises(ValueError) as ctx:
                worker.check_source("big.pptx", path)
        self.assertIn("解压后超过", str(ctx.exception))

    def test_rejects_suspected_zip_bomb(self):
        # 单条目 11 MB 全零、压缩后只有十几 KB：压缩比远超 100
        path = self.write("bomb.pptx", pptx_bytes(extra={"ppt/media/blob.bin": bytes(11 * 1024 * 1024)}))
        with self.assertRaises(ValueError) as ctx:
            worker.check_source("bomb.pptx", path)
        self.assertIn("压缩炸弹", str(ctx.exception))

    def test_rejects_more_pages_than_allowed(self):
        path = self.write("long.pptx", pptx_bytes(content=b"<p:sldId />" * 4))
        with mock.patch.object(worker, "MAX_PAGES", 3):
            with self.assertRaises(ValueError) as ctx:
                worker.check_source("long.pptx", path)
        self.assertIn("页数 4", str(ctx.exception))

    def test_rejects_broken_pptx(self):
        path = self.write("bad.pptx", b"not a zip at all")
        with self.assertRaises(ValueError) as ctx:
            worker.check_source("bad.pptx", path)
        self.assertIn("打不开", str(ctx.exception))

    def test_rejects_pptx_without_presentation_xml(self):
        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as zf:
            zf.writestr("[Content_Types].xml", "<Types/>")
        path = self.write("empty.pptx", buf.getvalue())
        with self.assertRaises(ValueError) as ctx:
            worker.check_source("empty.pptx", path)
        self.assertIn("打不开", str(ctx.exception))

    def test_accepts_a_normal_pptx_and_a_small_ppt(self):
        pptx = self.write("ok.pptx", pptx_bytes())
        ppt = self.write("ok.ppt", b"\xd0\xcf\x11\xe0legacy")
        self.assertIsNone(worker.check_source("ok.pptx", pptx))
        self.assertIsNone(worker.check_source("ok.ppt", ppt))


# ================= 下载 =================

class DownloadSourceTests(WorkerTestCase):
    def test_streams_bytes_to_disk_and_returns_count(self):
        dest = self.tmp / "src.pptx"
        response = FakeResponse(200, chunks=[b"abc", b"de"])
        self.fake.add("GET", worker.PATHS["source"] % 42, response)

        self.assertEqual(worker.download_source(42, str(dest)), 5)
        self.assertEqual(dest.read_bytes(), b"abcde")

        call = self.fake.to("/source")[0]
        self.assertEqual(call.url, "http://backend.test" + worker.PATHS["source"] % 42)
        self.assertEqual(call.params, {"workerId": "worker-test"})
        self.assertEqual(call.headers, {"X-Converter-Token": "test-token"})

    def test_stops_midway_when_over_the_limit(self):
        dest = self.tmp / "src.pptx"
        response = FakeResponse(200, chunks=[b"12345678", b"abcdefgh", b"zz"])
        self.fake.add("GET", worker.PATHS["source"] % 42, response)

        with mock.patch.object(worker, "MAX_SOURCE", 10):
            with self.assertRaises(ValueError) as ctx:
                worker.download_source(42, str(dest))
        self.assertIn("下载超过", str(ctx.exception))
        self.assertLessEqual(dest.stat().st_size, 10)
        self.assertEqual(response.chunks, [b"zz"], "超限后不该继续读后面的块")


# ================= 调 LibreOffice =================

class ConvertTests(WorkerTestCase):
    def fake_soffice(self, pdf_bytes=b"%PDF-1.4\nhi", returncode=0, tail=""):
        def run(cmd, timeout, err_path):
            name = os.path.splitext(os.path.basename(cmd[-1]))[0] + ".pdf"
            Path(cmd[cmd.index("--outdir") + 1], name).write_bytes(pdf_bytes)
            return returncode, tail
        return run

    def test_runs_soffice_headless_into_a_fresh_profile_and_returns_pdf(self):
        src = self.write("季度汇报.pptx", pptx_bytes())
        seen = {}

        def run(cmd, timeout, err_path):
            seen.update(cmd=list(cmd), timeout=timeout, err=err_path)
            Path(cmd[cmd.index("--outdir") + 1], "季度汇报.pdf").write_bytes(b"%PDF-1.4\nhi")
            return 0, ""

        with mock.patch.object(worker, "_run_soffice", run):
            out = worker.convert(src, str(self.tmp))

        self.assertEqual(Path(out).read_bytes(), b"%PDF-1.4\nhi")
        cmd = seen["cmd"]
        self.assertEqual(cmd[0], "soffice")
        for flag in ("--headless", "--norestore", "--invisible", "--nolockcheck"):
            self.assertIn(flag, cmd)
        self.assertIn("pdf:impress_pdf_Export", cmd)
        self.assertTrue(any(a.startswith("-env:UserInstallation=file://") for a in cmd))
        self.assertEqual(seen["timeout"], 180)
        # LibreOffice 配置目录（lo-profile-*）用完就删，outdir 里只留输入和产物
        self.assertEqual(sorted(p.name for p in self.tmp.iterdir()),
                         ["季度汇报.pdf", "季度汇报.pptx"])

    def test_nonzero_exit_raises_with_output_tail(self):
        src = self.write("a.pptx", pptx_bytes())
        with mock.patch.object(worker, "_run_soffice", self.fake_soffice(returncode=2, tail="boom")):
            with self.assertRaises(ValueError) as ctx:
                worker.convert(src, str(self.tmp))
        self.assertIn("boom", str(ctx.exception))

    def test_no_output_raises(self):
        src = self.write("a.pptx", pptx_bytes())

        def nothing(cmd, timeout, err_path):
            return 0, ""
        with mock.patch.object(worker, "_run_soffice", nothing):
            with self.assertRaises(ValueError) as ctx:
                worker.convert(src, str(self.tmp))
        self.assertIn("没有产出", str(ctx.exception))

    def test_empty_output_raises(self):
        src = self.write("a.pptx", pptx_bytes())
        with mock.patch.object(worker, "_run_soffice", self.fake_soffice(pdf_bytes=b"")):
            with self.assertRaises(ValueError) as ctx:
                worker.convert(src, str(self.tmp))
        self.assertIn("没有产出", str(ctx.exception))

    def test_oversized_output_raises(self):
        src = self.write("a.pptx", pptx_bytes())
        with mock.patch.object(worker, "_run_soffice", self.fake_soffice(pdf_bytes=b"%PDF-123456")), \
                mock.patch.object(worker, "MAX_OUTPUT", 5):
            with self.assertRaises(ValueError) as ctx:
                worker.convert(src, str(self.tmp))
        self.assertIn("200 MB", str(ctx.exception))


class RunSofficeTests(unittest.TestCase):
    """_run_soffice 拿 Python 自己当子进程替身：验证超时 / 退出信号 / 退出码三条路。"""

    SLEEPER = [sys.executable, "-c", "import time; time.sleep(60)"]

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.err = os.path.join(self._tmp.name, "soffice.err")

    def tearDown(self):
        worker._stop.clear()
        self._tmp.cleanup()

    def test_returns_exit_code_and_output_tail(self):
        cmd = [sys.executable, "-c", "import sys; sys.stderr.write('x' * 400 + 'boom'); sys.exit(3)"]
        self.assertEqual(worker._run_soffice(cmd, 30, self.err), (3, "x" * 296 + "boom"))

    def test_timeout_kills_the_process_and_raises(self):
        started = time.monotonic()
        with self.assertRaises(ValueError) as ctx:
            worker._run_soffice(self.SLEEPER, 0.3, self.err)
        self.assertIn("已终止", str(ctx.exception))
        self.assertLess(time.monotonic() - started, 20)

    def test_exit_signal_cancels_the_conversion(self):
        worker._stop.set()
        try:
            with self.assertRaises(ValueError) as ctx:
                worker._run_soffice(self.SLEEPER, 30, self.err)
        finally:
            worker._stop.clear()
        self.assertIn("退出信号", str(ctx.exception))

    def test_kill_tree_actually_kills(self):
        proc = subprocess.Popen(self.SLEEPER, start_new_session=True)
        try:
            worker._kill_tree(proc)
            self.assertIsNotNone(proc.wait(timeout=10), "被杀的进程不该还活着")
        finally:
            if proc.poll() is None:
                proc.kill()


# ================= 回报 =================

class ReportTests(WorkerTestCase):
    def test_report_done_uploads_the_pdf_as_multipart_and_returns_status(self):
        pdf = self.write("out.pdf", b"%PDF-1.4\nhello")
        self.fake.add("POST", worker.PATHS["complete"] % 42, FakeResponse(200, {"ok": True, "status": "DONE"}))

        self.assertEqual(worker.report_done(42, pdf), "DONE")

        call = self.fake.to("/complete")[0]
        self.assertEqual(call.url, "http://backend.test" + worker.PATHS["complete"] % 42)
        self.assertEqual(call.params, {"workerId": "worker-test"})
        self.assertEqual(call.file, ("out.pdf", b"%PDF-1.4\nhello", "application/pdf"))
        self.assertEqual(call.headers, {"X-Converter-Token": "test-token"})
        # 交回的是整份 PDF，可能几十 MB：给够 180 秒（改成 1 秒大文件全交不回去）
        self.assertEqual(call.timeout, 180)

    def test_report_done_raises_on_rejection(self):
        pdf = self.write("out.pdf", b"%PDF-1.4\nhello")
        self.fake.add("POST", worker.PATHS["complete"] % 42, FakeResponse(500, {}))
        with self.assertRaises(requests.HTTPError):
            worker.report_done(42, pdf)

    def test_report_fail_sends_worker_code_and_clipped_message(self):
        self.fake.add("POST", worker.PATHS["fail"] % 42, FakeResponse(200, {"ok": True}))
        worker.report_fail(42, "CONVERT", "原因" * 1000)
        call = self.fake.to("/fail")[0]
        self.assertEqual(call.url, "http://backend.test" + worker.PATHS["fail"] % 42)
        self.assertEqual(call.json["workerId"], "worker-test")
        self.assertEqual(call.json["code"], "CONVERT")
        self.assertEqual(len(call.json["message"]), 1000)

    def test_report_fail_swallow_network_error(self):
        self.fake.add("POST", worker.PATHS["fail"] % 42, error=requests.ConnectionError("断了"))
        worker.report_fail(42, "CONVERT", "原因")  # 不抛：租约到期后端会重排


# ================= 干一件活 =================

class ProcessTests(WorkerTestCase):
    def setUp(self):
        super().setUp()
        self.task = {"taskId": 42, "sourceName": "季度汇报.pptx", "sourceBytes": 3}

    def instrument(self, download=None, check_error=None, convert_error=None):
        """把四步换成假的并记录调用顺序；返回 (顺序表, 各步的 mock)。"""
        order = []

        def dl(task_id, dest, lease_id=None):
            order.append("download")
            Path(dest).write_bytes(b"abc")
            return 3 if download is None else download

        def ck(name, path):
            order.append("check")
            if check_error:
                raise check_error

        def cv(src, outdir):
            order.append("convert")
            if convert_error:
                raise convert_error
            out = Path(outdir, "季度汇报.pdf")
            out.write_bytes(b"%PDF-1.4\nhi")
            return str(out)

        def done(task_id, pdf, lease_id=None):
            order.append("done")
            return "DONE"

        def fail(task_id, code, message, lease_id=None):
            order.append(("fail", code, message))

        mocks = (mock.patch.object(worker, "download_source", dl),
                 mock.patch.object(worker, "check_source", ck),
                 mock.patch.object(worker, "convert", cv),
                 mock.patch.object(worker, "report_done", done),
                 mock.patch.object(worker, "report_fail", fail))
        for m in mocks:
            m.start()
            self.addCleanup(m.stop)
        return order

    def test_two_claims_by_the_same_worker_echo_only_their_own_lease(self):
        beats = []
        task = {**self.task, "sourceName": "brief.ppt", "attempt": 1}
        self.fake.add("GET", worker.PATHS["source"] % 42, FakeResponse(chunks=[b"abc"]),
                      on_call=lambda _: beats.append(worker.heartbeat_payload()))
        self.fake.add("POST", worker.PATHS["complete"] % 42, FakeResponse(json_data={"ok": True, "status": "DONE"}))
        self.fake.add("POST", worker.PATHS["fail"] % 42, FakeResponse(json_data={"ok": True, "status": "FAILED"}))
        self.patch("convert", lambda _src, _dir: self.write("brief.pdf", b"%PDF-ok"))

        worker.process({**task, "leaseId": "2138630000000000999"})
        worker.process({**task, "leaseId": "2138630000000001301", "sourceName": "bad.docx"})

        self.assertEqual(beats[0]["currentTaskId"], 42)
        self.assertEqual(beats[0]["workerId"], "worker-test")
        self.assertEqual(beats[0].get("leaseId"), "2138630000000000999")
        for key in ("source", "complete"):
            params = self.fake.to(worker.PATHS[key] % 42)[0].params
            self.assertEqual(params, {"workerId": "worker-test", "leaseId": "2138630000000000999"})
        failure = self.fake.to(worker.PATHS["fail"] % 42)[0].json
        self.assertEqual(failure.get("leaseId"), "2138630000000001301")
        self.assertEqual(failure["workerId"], "worker-test")
        self.assertIsNone(worker.heartbeat_payload().get("leaseId"))

    def test_happy_path_counts_the_job_and_cleans_up(self):
        order = self.instrument()
        worker.process(self.task)
        self.assertEqual(order, ["download", "check", "convert", "done"])
        self.assertEqual(worker._state["done"], 1)
        self.assertEqual(worker._state["status"], "IDLE")
        self.assertIsNone(worker._state["task"])
        self.assertEqual(list(self.tmp.iterdir()), [], "临时目录应删干净")

    def test_unsupported_extension_fails_before_downloading(self):
        order = self.instrument()
        worker.process({**self.task, "sourceName": "说明.docx"})
        self.assertEqual(order, [("fail", "CONVERT", "只支持 PPT / PPTX")])

    def test_declared_size_over_limit_fails_before_downloading(self):
        order = self.instrument()
        with mock.patch.object(worker, "MAX_SOURCE", 10):
            worker.process({**self.task, "sourceBytes": 11})
        self.assertEqual(len(order), 1)
        self.assertEqual(order[0][1], "CONVERT")
        self.assertIn("文件太大", order[0][2])

    def test_byte_count_mismatch_aborts_before_converting(self):
        order = self.instrument(download=2)
        worker.process(self.task)
        self.assertEqual(order, ["download", ("fail", "CONVERT", mock.ANY)])
        self.assertIn("不一致", order[1][2])

    def test_source_name_is_flattened_to_its_file_name(self):
        dests = []

        def dl(task_id, dest, lease_id=None):
            dests.append(dest)
            return 3
        self.instrument(download=3)
        self.patch("download_source", dl)
        worker.process({**self.task, "sourceName": "../../etc/passwd.pptx"})
        self.assertEqual(len(dests), 1)
        self.assertEqual(os.path.basename(dests[0]), "passwd.pptx")
        work_dir = Path(dests[0]).parent  # 临时工作目录 = TMP_DIR 下新建的 conv-*
        self.assertTrue(work_dir.name.startswith("conv-"))
        self.assertEqual(work_dir.parent.resolve(), self.tmp.resolve())

    def test_check_failure_is_reported_with_its_message(self):
        order = self.instrument(check_error=ValueError("疑似压缩炸弹，拒绝转换"))
        worker.process(self.task)
        self.assertEqual(order, ["download", "check", ("fail", "CONVERT", "疑似压缩炸弹，拒绝转换")])

    def test_convert_failure_is_reported(self):
        order = self.instrument(convert_error=ValueError("LibreOffice 转换失败：x"))
        worker.process(self.task)
        self.assertEqual(order[-1], ("fail", "CONVERT", "LibreOffice 转换失败：x"))
        self.assertEqual(worker._state["done"], 0)

    def test_upload_failure_is_not_reported_as_convert_failure(self):
        # 交回时网络断了：不能再报 fail（后端可能已经收到），靠租约到期重排
        order = self.instrument()
        self.patch("report_done", mock.Mock(side_effect=requests.ConnectionError("交回时断了")))
        worker.process(self.task)
        self.assertEqual(order, ["download", "check", "convert"])
        self.assertEqual(worker._state["status"], "IDLE")


# ================= 主循环 =================

class WorkLoopTests(WorkerTestCase):
    def script(self, outcomes):
        """claim 按顺序返回 outcomes；剧本用完就置退出标志，防止测试跑飞。"""
        state = {"next": 0}

        def claim():
            i = state["next"]
            state["next"] += 1
            if i >= len(outcomes):
                worker._stop.set()
                return None
            return outcomes[i]
        return claim

    def test_recycles_after_jobs_per_life(self):
        """做满额定件数就退出（docs/deploy.md 承诺「做满 20 件换干净容器」）。"""
        def count(task):
            worker._state["done"] += 1  # 真的 process() 做完会记一笔，这里替它记
        tasks = [{"taskId": i} for i in range(3)]
        with mock.patch.object(worker, "claim", self.script(tasks)), \
                mock.patch.object(worker, "process", side_effect=count) as process, \
                mock.patch.object(worker, "JOBS_PER_LIFE", 2):
            worker.work_loop()
        self.assertEqual(process.call_count, 2, "做满 2 件就该退出，不该领第 3 件")

    def test_zero_means_never_recycle(self):
        def count(task):
            worker._state["done"] += 1
        tasks = [{"taskId": i} for i in range(3)]
        with mock.patch.object(worker, "claim", self.script(tasks)), \
                mock.patch.object(worker, "process", side_effect=count) as process, \
                mock.patch.object(worker, "JOBS_PER_LIFE", 0):
            worker.work_loop()
        self.assertEqual(process.call_count, 3)

    def test_keeps_polling_when_there_is_no_task(self):
        with mock.patch.object(worker, "claim", self.script([None, None, {"taskId": 1}])), \
                mock.patch.object(worker, "process") as process:
            worker.work_loop()
        process.assert_called_once_with({"taskId": 1})

    def test_main_refuses_to_start_without_token(self):
        with mock.patch.object(worker, "TOKEN", ""), mock.patch.object(worker, "log"):
            with self.assertRaises(SystemExit) as ctx:
                worker.main()
        self.assertEqual(ctx.exception.code, 2)


# ================= 心跳 =================

class HeartbeatTests(WorkerTestCase):
    def test_payload_matches_what_the_admin_page_shows(self):
        worker._state.update(status="BUSY", task=42, done=3, message="季度汇报.pptx")
        payload = worker.heartbeat_payload()
        self.assertEqual(set(payload), {"workerId", "status", "currentTaskId", "leaseId", "memUsedMb",
                                        "cpuPercent", "doneToday", "version", "message"})
        self.assertEqual(payload["workerId"], "worker-test")
        self.assertEqual(payload["status"], "BUSY")
        self.assertEqual(payload["currentTaskId"], 42)
        self.assertEqual(payload["doneToday"], 3)
        self.assertEqual(payload["version"], worker.VERSION)

    def test_message_is_clipped_to_500_chars(self):
        worker._state.update(message="长" * 600)
        self.assertEqual(len(worker.heartbeat_payload()["message"]), 500)

    def test_loop_posts_to_the_heartbeat_endpoint(self):
        self.fake.add("POST", worker.PATHS["heartbeat"], FakeResponse(200, {"ok": True}),
                      on_call=lambda call: worker._stop.set())
        worker.heartbeat_loop()
        call = self.fake.to(worker.PATHS["heartbeat"])[0]
        self.assertEqual(call.headers, {"X-Converter-Token": "test-token"})
        self.assertEqual(call.json["workerId"], "worker-test")

    def test_loop_survives_network_error(self):
        def flaky(call):
            worker._stop.set()  # 发过一次就收尾，别真等 10 秒
        self.fake.add("POST", worker.PATHS["heartbeat"], error=requests.ConnectionError("断了"), on_call=flaky)
        worker.heartbeat_loop()  # 不抛：心跳失败只记日志，下一轮接着发
        self.assertEqual(len(self.fake.to(worker.PATHS["heartbeat"])), 1)


# ================= 第二轮多审 glm54 P2-12：改坏了也没人红的几处，补上钉子 =================
# 这些行为原来就是对的，只是没有测试钉住——把实现改坏，上面 54 条照样全绿。
# 下面每条都对着一个具体的「改坏方式」（W1 / W2 / W5 / W6 / W9 / W10 / W11 / W8，见人话日志）。

class CleanupAndBoundaryPins(WorkerTestCase):

    def test_profile_dir_is_removed_even_when_soffice_times_out(self):
        # W1：LibreOffice 的配置目录（lo-profile-*）在「超时 / 异常」那条路上也要删，不然 tmpfs 越占越多
        src = self.write("a.pptx", pptx_bytes())

        def boom(cmd, timeout, err_path):
            Path(err_path).write_text("x", encoding="utf-8")
            raise ValueError("转换超过 180 秒，已终止")

        with mock.patch.object(worker, "_run_soffice", boom):
            with self.assertRaises(ValueError):
                worker.convert(src, str(self.tmp))

        self.assertEqual(sorted(p.name for p in self.tmp.iterdir()), ["a.pptx"], "超时也要删掉配置目录")

    def test_work_dir_is_removed_even_when_the_job_fails(self):
        # W2：失败的活也要把临时工作目录（conv-*）删掉
        task = {"taskId": 42, "sourceName": "a.pptx", "sourceBytes": 3}

        def download(task_id, dest, lease_id=None):
            Path(dest).write_bytes(b"abc")
            return 3

        self.patch("download_source", download)
        self.patch("check_source", lambda name, path: None)
        self.patch("report_fail", lambda *args: None)
        self.patch("convert", mock.Mock(side_effect=ValueError("LibreOffice 转换失败：x")))

        worker.process(task)

        self.assertEqual(list(self.tmp.iterdir()), [], "失败的活也要把临时工作目录删掉")

    def test_source_exactly_at_the_limit_passes_one_byte_more_is_refused(self):
        # W6：上限是「大于才拒」，正好到上限的要收
        with mock.patch.object(worker, "MAX_SOURCE", 10):
            self.assertIsNone(worker.check_source("edge.ppt", self.write("edge.ppt", b"x" * 10)))
            with self.assertRaises(ValueError, msg="多 1 个字节才拒"):
                worker.check_source("over.ppt", self.write("over.ppt", b"x" * 11))

    def test_download_exactly_at_the_limit_is_kept(self):
        # W9：下到正好上限的字节数不算超
        dest = self.tmp / "src.ppt"
        self.fake.add("GET", worker.PATHS["source"] % 42, FakeResponse(200, chunks=[b"12345678", b"ab"]))
        with mock.patch.object(worker, "MAX_SOURCE", 10):
            self.assertEqual(worker.download_source(42, str(dest)), 10)
        self.assertEqual(dest.read_bytes(), b"12345678ab")

    def test_pptx_with_exactly_the_page_limit_passes(self):
        # W5：页数正好到上限的收，多 1 页才拒（上面那条老的只钉了「多 1 页」）
        path = self.write("edge.pptx", pptx_bytes(content=b"<p:sldId />" * 3))
        with mock.patch.object(worker, "MAX_PAGES", 3):
            self.assertIsNone(worker.check_source("edge.pptx", path))
            with self.assertRaises(ValueError):
                worker.check_source("over.pptx", self.write("over.pptx", pptx_bytes(content=b"<p:sldId />" * 4)))


class CpuPercentTests(unittest.TestCase):
    """cpu_percent 读的是 Linux 的 /proc，本机 Windows 没有：拿假的 /proc 喂两次采样。"""

    @staticmethod
    def stat_line(utime, stime):
        # /proc/self/stat 的前 15 个字段，第 14 / 15 个（下标 13 / 14）是用户态 / 内核态时间片
        return f"123 (python) S 1 1 1 0 -1 4194304 100 0 0 0 {utime} {stime} 0 0"

    def test_cpu_percent_is_measured_between_two_samples(self):
        # W11：管理页的「CPU%」来自这里。返回 0 的话页面上永远是 0，看不出工人是不是卡死
        if hasattr(worker.cpu_percent, "_last_cpu"):
            del worker.cpu_percent._last_cpu
        samples = iter([self.stat_line(1000, 0), self.stat_line(1055, 0)])
        clocks = iter([1000.0, 1001.0])
        real_open = open

        def fake_open(path, *args, **kwargs):
            if str(path) == "/proc/self/stat":
                return io.StringIO(next(samples))
            return real_open(path, *args, **kwargs)

        try:
            with mock.patch("builtins.open", fake_open), \
                    mock.patch.object(worker.os, "sysconf", return_value=100, create=True), \
                    mock.patch.object(worker.time, "monotonic", lambda: next(clocks, 1001.0)):
                self.assertEqual(worker.cpu_percent(), 0, "第一次采样没有上一回可比：0")
                # 两次采样差 55 个时间片，每秒 100 片，隔了 1 秒 → 55%
                self.assertEqual(worker.cpu_percent(), 55)
        finally:
            if hasattr(worker.cpu_percent, "_last_cpu"):
                del worker.cpu_percent._last_cpu


@unittest.skipUnless(hasattr(os, "killpg"), "整组杀靠 POSIX 的 killpg；Windows 上工人本来就退回只杀单进程")
class KillTreeKillsTheWholeGroupTests(unittest.TestCase):
    """W10：soffice 是个壳脚本，真干活的是它拉起来的 soffice.bin。只杀壳 = soffice.bin 留着一直占 CPU。"""

    GRANDCHILD = (
        "import sys, time\n"
        "with open(sys.argv[1], 'w') as f:\n"
        "    while True:\n"
        "        f.write('x')\n"
        "        f.flush()\n"
        "        time.sleep(0.2)\n"
    )
    CHILD = (
        "import subprocess, sys, time\n"
        "p = subprocess.Popen([sys.executable, '-c', sys.argv[2], sys.argv[1]])\n"
        "print(p.pid, flush=True)\n"
        "time.sleep(60)\n"
    )

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.beat = Path(self._tmp.name) / "beat.txt"
        self.pids = []

    def tearDown(self):
        # 测试失败时也别把进程留在机器上
        for pid in self.pids:
            try:
                os.kill(pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        worker._stop.clear()
        self._tmp.cleanup()

    def beats(self):
        return len(self.beat.read_text()) if self.beat.exists() else 0

    def wait_for_beats(self, at_least, timeout=15):
        deadline = time.monotonic() + timeout
        while self.beats() < at_least and time.monotonic() < deadline:
            time.sleep(0.1)

    def test_grandchildren_die_too(self):
        proc = subprocess.Popen([sys.executable, "-c", self.CHILD, str(self.beat), self.GRANDCHILD],
                                stdout=subprocess.PIPE, text=True, start_new_session=True)
        try:
            grand = int(proc.stdout.readline())
            self.pids.append(grand)
            self.wait_for_beats(3)
            self.assertGreaterEqual(self.beats(), 3, "前提：孙进程真的在跑")

            worker._kill_tree(proc)
            proc.wait(timeout=10)

            first = self.beats()
            time.sleep(1.5)
            self.assertEqual(self.beats(), first, "孙进程还在跑：只杀了壳，没杀整组")
        finally:
            if proc.poll() is None:
                proc.kill()


if __name__ == "__main__":
    unittest.main()
