# -*- coding: utf-8 -*-
"""工人 ↔ 后端 协议对账（契约守卫）。

背景（2026-12-06 多审 C 席 P1-4 查出来的真事）：仓里曾同时存在两套工人，
有单元测试的那套（已删）发的是 POST /internal/converter/claim……后端从来没有这些接口，
测试全绿却连不上后端。单测只能证明「工人按自己以为的协议发请求」，
证明不了「后端真这么收」。所以这里不起网络，两头都对账：

    后端这一头：读 AssistantConversionInternalController 源码，取出每条接口的方法、路径、
                参数注解、请求体记录类的字段；
    工人这一头：  用内存假 requests 让工人真发一笔，抓下它实际发出的 URL / 参数 / 请求体；
    然后逐项比。改了任何一边另一边没跟上，这里就红。

跑法：cd deploy/converter && python -m unittest discover -s tests -v
"""

from __future__ import annotations

import os
import re
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import worker  # noqa: E402

CONTROLLER = (Path(__file__).resolve().parents[3]
              / "backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/controller"
              / "AssistantConversionInternalController.java")

# 工人每条接口用的 HTTP 方法（worker.py 里是 requests.get / requests.post）
METHODS = {
    "claim": "GET",
    "heartbeat": "POST",
    "source": "GET",
    "complete": "POST",
    "fail": "POST",
}


def controller_source():
    if not CONTROLLER.exists():
        raise AssertionError(f"找不到后端控制器源码：{CONTROLLER}（仓库结构变了要同步改这条测试）")
    return CONTROLLER.read_text(encoding="utf-8")


def controller_mappings(src):
    """返回 [(方法, 完整路径, 这条接口的源码：注解 + 方法体)]；路径里的 {id} 换成 %s 方便和工人对比。"""
    base = re.search(r'@RequestMapping\("([^"]+)"\)', src).group(1)
    found = list(re.finditer(
        r'@(Get|Post)Mapping\((?:value = )?"([^"]+)"[^)]*\)\s*\n\s*public\s', src))
    chunks = []
    for i, m in enumerate(found):
        end = found[i + 1].start() if i + 1 < len(found) else len(src)
        path = (base + m.group(2)).replace("/{id}/", "/%s/")
        chunks.append((m.group(1).upper(), path, src[m.start():end]))
    return chunks


def record_fields(src, name):
    """取出控制器里 record Xxx(String a, Integer b, …) 的字段名集合。"""
    components = re.search(r'record ' + name + r'\(([^)]*)\)', src).group(1)
    return {c.strip().split()[-1] for c in components.split(",")}


# ---- 内存假 requests：只记不下发 ----

class _Response:
    status_code = 200

    def __init__(self, json_data=None, chunks=()):
        self._json = json_data
        self._chunks = list(chunks)

    def json(self):
        return self._json

    def raise_for_status(self):
        pass

    def iter_content(self, chunk_size):
        while self._chunks:
            yield self._chunks.pop(0)

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


class _Capture:
    RequestException = worker.requests.RequestException

    def __init__(self):
        self.calls = []  # (方法, URL, 关键字参数)

    def get(self, url, **kwargs):
        self.calls.append(("GET", url, kwargs))
        return _Response({"task": None}, chunks=[b"abc"])

    def post(self, url, **kwargs):
        self.calls.append(("POST", url, kwargs))
        return _Response({"ok": True, "status": "DONE"})


class ProtocolGuardTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.src = controller_source()
        cls.mappings = controller_mappings(cls.src)
        cls.by_key = {(method, path): body for method, path, body in cls.mappings}

    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self._tmp.cleanup)
        self.capture = _Capture()
        for attr, value in (("requests", self.capture), ("BACKEND", "http://backend.test"),
                            ("WORKER_ID", "worker-test"), ("HEADERS", {"X-Converter-Token": "t"}),
                            ("TMP_DIR", self._tmp.name)):
            patcher = mock.patch.object(worker, attr, value)
            patcher.start()
            self.addCleanup(patcher.stop)
        worker._state.update(status="IDLE", task=None, done=0, message="")

    def sent(self, key):
        """工人在这条接口上实际发出的第一笔请求的 (方法, URL, 关键字参数)。"""
        suffix = worker.PATHS[key] % 7 if "%s" in worker.PATHS[key] else worker.PATHS[key]
        for method, url, kwargs in self.capture.calls:
            if url.endswith(suffix):
                return method, url, kwargs
        self.fail(f"工人没有往 {suffix} 发请求")

    def beat_once(self):
        """让心跳循环发一笔就收尾：心跳循环是先发再看退出标志，所以标志得在发完后置位。"""
        original_post = self.capture.post

        def post_then_stop(url, **kwargs):
            response = original_post(url, **kwargs)
            worker._stop.set()
            return response

        try:
            with mock.patch.object(self.capture, "post", side_effect=post_then_stop):
                worker.heartbeat_loop()
        finally:
            worker._stop.clear()

    def test_controller_exposes_exactly_the_five_endpoints_the_worker_uses(self):
        expected = {(METHODS[k], worker.PATHS[k]) for k in worker.PATHS}
        actual = {(method, path) for method, path, _body in self.mappings}
        self.assertEqual(len(self.mappings), 5, "控制器里的接口数变了：工人这边要跟着对账")
        self.assertEqual(actual, expected, "工人发的（方法, 路径）和后端控制器对不上")

    def test_worker_actually_sends_the_method_and_path_of_each_endpoint(self):
        pdf = Path(self._tmp.name, "out.pdf")
        pdf.write_bytes(b"%PDF-1.4\nhi")
        src = Path(self._tmp.name, "in.pptx")
        worker.claim()
        worker.download_source(7, str(src))
        worker.report_done(7, str(pdf))
        worker.report_fail(7, "CONVERT", "原因")
        self.beat_once()
        for key in worker.PATHS:
            with self.subTest(endpoint=key):
                method, url, _kwargs = self.sent(key)
                expected_url = "http://backend.test" + worker.PATHS[key] % 7 \
                    if "%s" in worker.PATHS[key] else "http://backend.test" + worker.PATHS[key]
                self.assertEqual((method, url), (METHODS[key], expected_url))

    def test_every_request_carries_the_converter_token_header(self):
        pdf = Path(self._tmp.name, "out.pdf")
        pdf.write_bytes(b"%PDF-1.4\nhi")
        worker.claim()
        worker.download_source(7, str(Path(self._tmp.name, "x.pptx")))
        worker.report_done(7, str(pdf))
        worker.report_fail(7, "CONVERT", "原因")
        # 后端只认这一个请求头；工人每笔请求都只带这一个头（不带别的身份）
        self.assertIn('@RequestHeader(value = "X-Converter-Token"', self.src)
        for method, url, kwargs in self.capture.calls:
            with self.subTest(url=url):
                self.assertEqual(set(kwargs["headers"]), {"X-Converter-Token"})

    def test_worker_id_is_sent_where_the_controller_demands_it(self):
        worker.claim()
        worker.download_source(7, str(Path(self._tmp.name, "x.pptx")))
        pdf = Path(self._tmp.name, "out.pdf")
        pdf.write_bytes(b"%PDF-1.4\nhi")
        worker.report_done(7, str(pdf))
        for key in ("claim", "source", "complete"):
            with self.subTest(endpoint=key):
                controller_body = self.by_key[(METHODS[key], worker.PATHS[key])]
                self.assertIn('@RequestParam("workerId")', controller_body)
                _method, _url, kwargs = self.sent(key)
                self.assertEqual(kwargs["params"].get("workerId"), "worker-test")

    def test_claim_negotiates_lease_ids_and_download_and_upload_send_them(self):
        worker.claim()
        self.assertIn('value = "leaseAware"', self.by_key[("GET", worker.PATHS["claim"])])
        self.assertEqual(self.sent("claim")[2]["params"].get("leaseAware"), "true")
        pdf = Path(self._tmp.name, "out.pdf")
        pdf.write_bytes(b"%PDF-ok")
        worker.download_source(7, str(Path(self._tmp.name, "in.ppt")), "123")
        worker.report_done(7, str(pdf), "123")
        for key in ("source", "complete"):
            self.assertIn('value = "leaseId"', self.by_key[(METHODS[key], worker.PATHS[key])])
            self.assertEqual(self.sent(key)[2]["params"]["leaseId"], "123")

    def test_complete_is_multipart_and_the_part_name_matches(self):
        pdf = Path(self._tmp.name, "out.pdf")
        pdf.write_bytes(b"%PDF-1.4\nhi")
        worker.report_done(7, str(pdf))
        controller_body = self.by_key[("POST", worker.PATHS["complete"])]
        self.assertIn("MediaType.MULTIPART_FORM_DATA_VALUE", controller_body)
        part = re.search(r'@RequestPart\("([^"]+)"\)', controller_body).group(1)
        _method, _url, kwargs = self.sent("complete")
        self.assertIn(part, kwargs.get("files") or {}, "后端要的 multipart 字段名和工人发的不一致")

    def test_claim_reads_the_task_field_the_controller_writes(self):
        controller_body = self.by_key[("GET", worker.PATHS["claim"])]
        self.assertIn('body.put("task", task)', controller_body)
        with mock.patch.object(self.capture, "get",
                               side_effect=lambda *a, **k: _Response({"task": {"taskId": 7}})):
            self.assertEqual(worker.claim(), {"taskId": 7})

    def test_complete_reads_the_status_field_the_controller_writes(self):
        controller_body = self.by_key[("POST", worker.PATHS["complete"])]
        self.assertIn('body.put("status"', controller_body)
        pdf = Path(self._tmp.name, "out.pdf")
        pdf.write_bytes(b"%PDF-1.4\nhi")
        self.assertEqual(worker.report_done(7, str(pdf)), "DONE")

    def test_heartbeat_body_matches_the_controller_record(self):
        controller_body = self.by_key[("POST", worker.PATHS["heartbeat"])]
        self.assertIn("@RequestBody HeartbeatBo bo", controller_body)
        expected = record_fields(self.src, "HeartbeatBo")
        self.beat_once()
        _method, _url, kwargs = self.sent("heartbeat")
        self.assertEqual(set(kwargs["json"]), expected, "心跳请求体的字段两边不一致")

    def test_fail_body_matches_the_controller_record(self):
        controller_body = self.by_key[("POST", worker.PATHS["fail"])]
        self.assertIn("@RequestBody FailBo bo", controller_body)
        expected = record_fields(self.src, "FailBo")
        worker.report_fail(7, "CONVERT", "原因")
        _method, _url, kwargs = self.sent("fail")
        self.assertEqual(set(kwargs["json"]), expected, "失败回报的请求体字段两边不一致")

    def test_every_worker_call_site_goes_through_the_paths_table(self):
        """工人里不许再出现拼死的接口地址：一律走 PATHS，上面的对账才管得到。"""
        src = Path(worker.__file__).read_text(encoding="utf-8")
        literals = re.findall(r'"(/assistant/conversion/internal[^"]*)"', src)
        self.assertEqual(sorted(literals), sorted(worker.PATHS.values()),
                         "有接口地址没写进 PATHS 表（或表里多了没用到的）")


if __name__ == "__main__":
    unittest.main()
