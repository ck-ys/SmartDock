# -*- coding: utf-8 -*-
"""运行代理（broker）的单元测试（被测对象 = 同目录上一级的 broker.py，也就是镜像里跑的那一份）。

纪律（仓规）：不起任何 socket、不开任何端口——HTTP 壳层保持极薄，协议规矩全部落在
Broker 的 handle_* 方法上，测试直接调它们；docker 一律用 FakeDocker 顶替（本机没有
docker，真 docker 只能在 12 的测试栈上验）。鉴权比对、路径授权、加固 argv、并发上限、
回收、自检缓存，逐条对应施工计划 3.2 节；29 条用例名与 4.1 节清单一字不差。

跑法：cd deploy/broker && python -m unittest discover -s tests -v
"""

from __future__ import annotations

import contextlib
import io
import json
import os
import re
import subprocess
import sys
import time
import types
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import broker  # noqa: E402

TOKEN = "unit-test-token-0123456789abcdef"   # 32 字符，过启动门槛
ROOT = "/app/data/assistant-workspace"
JOB = "a1b2c3d4e5f6"                          # 合法的 12 位小写十六进制
JOB_OTHER = "0f1e2d3c4b5a"
IMAGE = "smartdock-tools:1.0"
MAPPED_VOLUME_SRC = "/var/lib/docker/volumes/sd_data/_data"

# docker inspect --format '{{json .Mounts}}' 的两种典型回话：命名卷 / 宿主目录绑定挂载
MOUNTS_VOLUME = [
    {"Type": "volume", "Name": "sd_data", "Source": MAPPED_VOLUME_SRC,
     "Destination": "/app/data", "RW": True, "Mode": "z", "Propagation": ""},
]
MOUNTS_BIND = [
    {"Type": "bind", "Source": "/srv/smartdock", "Destination": "/app/data"},
    {"Type": "bind", "Source": "/srv/smartdock/workspace-tmp",
     "Destination": "/app/data/assistant-workspace/tmp"},
]
MOUNTS_NONE_COVER = [
    {"Type": "volume", "Name": "pg", "Source": "/var/lib/docker/volumes/pg/_data",
     "Destination": "/var/lib/postgresql"},
]

# 体检第一趟事实脚本的回话（W2 的 check_tools.py 是另一个包写的，这里按 3.2 节格式造）
FACTS = {"uid": "65534", "net": ["lo"], "memoryMaxBytes": 805306368, "pidsMax": 128,
         "capEff": "0000000000000000", "rootReadOnly": True}
TOOLS_JSON = json.dumps({"ok": True, "items": [
    {"key": "pandas", "label": "pandas", "present": True, "version": "2.2.3", "impact": ""},
    {"key": "libreoffice", "label": "LibreOffice", "present": False, "version": "",
     "impact": "docx / xlsx / pptx 转 PDF 会失败。"},
]}, ensure_ascii=False)


# ---- docker 假替身：记录每一笔 argv，按匹配器给回话 ----

def m_run(argv):
    return argv[:2] == ["docker", "run"]

def m_image(argv):
    return argv[:2] == ["docker", "image"]

def m_version(argv):
    return argv[:2] == ["docker", "version"]

def m_info(argv):
    return argv[:2] == ["docker", "info"]

def m_df(argv):
    return argv[:3] == ["docker", "system", "df"]

def m_mounts(argv):
    return "{{json .Mounts}}" in argv

def m_ps_startup(argv):
    return argv[:3] == ["docker", "ps", "-a"]

def m_ps_sandbox(argv):
    return argv[:2] == ["docker", "ps"] and "label=smartdock.sandbox=1" in argv


# 真 Docker 上量过的 --format 模板（2026-12-08 在 12 的测试栈上量的：引擎 26.1.4 ＋ 命令行 27.5.1）。
# 替身不解析 Go 模板——broker 里写了没量过的模板，这里一律当错（同一条命令真机上也一定是错）。
# 教训：docker version 的模板原先写成 {{.ServerVersion}}（那是 docker info 的字段名），38 条单测全绿，
# 真机上 /v1/ping 却一律 DOCKER_ERROR（can't evaluate field ServerVersion in type system.versionInfo）。
VERIFIED_FORMATS = {
    "version": ("{{.Server.Version}}", "{{.Client.Version}}"),
    "info": ("{{.ServerVersion}}", "{{.NCPU}}|{{.MemTotal}}"),
    "system": ("{{json .}}",),                                     # docker system df
    "inspect": ("{{json .Mounts}}", "{{.Name}}|{{.State.StartedAt}}"),
    "ps": ("{{.Names}}", "{{.ID}}"),
}


class UnverifiedTemplate(BaseException):
    """故意不继承 Exception：broker 里即便有兜底的 except Exception 也吞不掉它，测试一定红。"""


def unverified_template(argv):
    """argv 里带着没量过的 --format 模板时返回一句人话；量过的（或不带 --format 的）回 None。"""
    if "--format" not in argv or len(argv) < 3:
        return None
    sub, template = argv[1], argv[argv.index("--format") + 1]
    if template in VERIFIED_FORMATS.get(sub, ()):
        return None
    return "docker %s --format %s 没在真 Docker 上量过（加进 VERIFIED_FORMATS 之前先在 12 上跑一遍）" % (
        sub, template)


class FakeDocker:
    """顶替 broker.Docker：记下每笔调用；按入队顺序给第一笔匹配上的回话。"""

    def __init__(self):
        self.calls = []   # (argv, timeout)
        self.stack = []   # (matcher 或 None, 结果)；结果是 (rc, out, err) 或异常实例
        self.default = (0, "", "")

    def queue(self, result, matcher=None):
        self.stack.append((matcher, result))

    def run(self, argv, timeout=None):
        argv = [str(a) for a in argv]
        self.calls.append((argv, timeout))
        bad = unverified_template(argv)
        if bad is not None:
            raise UnverifiedTemplate(bad)
        for i, (matcher, result) in enumerate(self.stack):
            if matcher is None or matcher(argv):
                self.stack.pop(i)
                if isinstance(result, Exception):
                    raise result
                return result
        return self.default

    def argvs(self):
        return [c[0] for c in self.calls]

    def last(self):
        return self.calls[-1][0]

    def runs(self):
        return [c for c in self.calls if c[0][:2] == ["docker", "run"]]


# ---- 造件工具 ----

def make_broker(fake=None, **over):
    cfg = broker.Config(
        token=over.get("token", TOKEN),
        image=over.get("image", IMAGE),
        source_container=over.get("source_container", "backend-1"),
        workspace_root=over.get("workspace_root", ROOT),
        max_jobs=over.get("max_jobs", 2),
    )
    fake = fake if fake is not None else FakeDocker()
    b = broker.Broker(cfg, docker=fake, tickets=broker.Tickets(ttl=over.get("ticket_ttl", 30)))
    return b, fake


def run_body(b, job_id=JOB, **over):
    body = {"jobId": job_id,
            "dir": "%s/tmp/exec-%s" % (b.cfg.workspace_root, job_id),
            "command": "echo hi",
            "timeoutSeconds": 10}
    body.update(over)
    return body


def probe_body(b, job_id=JOB, **over):
    body = {"jobId": job_id,
            "dir": "%s/tmp/probe-%s" % (b.cfg.workspace_root, job_id),
            "fileName": "from-backend.txt"}
    body.update(over)
    return body


def prime_happy(fake, mounts=MOUNTS_VOLUME, sandbox=(0, "", "")):
    """排好一次成功的 run 需要的 docker 回话：镜像在、挂载表、沙箱退出 0。
    probe 用例传 sandbox=None（两趟的回话由用例自己按顺序排）。"""
    fake.queue((0, "", ""), matcher=m_image)
    fake.queue((0, json.dumps(mounts), ""), matcher=m_mounts)
    if sandbox is not None:
        fake.queue(sandbox, matcher=m_run)


def prime_ping(fake):
    """排好 ping 需要的 docker 回话（disk_usage 由用例自己 patch）。"""
    fake.queue((0, "27.1.1\n", ""), matcher=m_version)
    fake.queue((0, "", ""), matcher=m_image)
    fake.queue((0, TOOLS_JSON, ""), matcher=m_run)
    fake.queue((0, "8|17179869184\n", ""), matcher=m_info)
    fake.queue((0, '{"Type":"Images","TotalCount":"5","Active":"3","Size":"2.1GB","Reclaimable":"500MB"}\n'
                   '{"Type":"Build Cache","TotalCount":"12","Active":"0","Size":"1.055GB","Reclaimable":"940MB"}\n',
                ""), matcher=m_df)
    fake.queue((0, json.dumps(MOUNTS_VOLUME), ""), matcher=m_mounts)


class BrokerTest(unittest.TestCase):
    """29 条用例与施工计划 4.1 节清单同名同序；每条钉住 3.2 节的一条规矩。"""

    # ---- 鉴权：health 免鉴权；ping 只认长期密钥 ----

    def test_health_needs_no_auth(self):
        b, _fake = make_broker()
        self.assertEqual(b.handle_health(), {"ok": True})

    def test_ping_rejects_wrong_token(self):
        b, fake = make_broker()
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_ping("Bearer definitely-not-the-token")
        self.assertEqual((cm.exception.code, cm.exception.status), ("UNAUTHORIZED", 401))
        # 头都不带也一样拒
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_ping("")
        self.assertEqual(cm.exception.code, "UNAUTHORIZED")
        # 正确的密钥能过鉴权关（对照组）
        prime_ping(fake)
        with mock.patch.object(broker, "disk_usage",
                               lambda p: types.SimpleNamespace(total=1, free=1)):
            ping = b.handle_ping("Bearer " + TOKEN)
        self.assertTrue(ping["ok"])

    def test_ping_reports_docker_image_policy_host(self):
        b, fake = make_broker()
        prime_ping(fake)
        with mock.patch.object(broker, "disk_usage",
                               lambda p: types.SimpleNamespace(total=123456, free=789)):
            ping = b.handle_ping("Bearer " + TOKEN)
        self.assertTrue(ping["ok"])
        self.assertEqual(ping["docker"], {"serverVersion": "27.1.1"})
        self.assertEqual(ping["image"], {"ref": IMAGE, "present": True})
        self.assertEqual(ping["policy"]["workspaceRoot"], ROOT)
        self.assertEqual(ping["workspaceRoot"], ROOT)
        self.assertEqual(ping["host"]["diskFreeBytes"], 789)
        self.assertEqual(ping["host"]["diskTotalBytes"], 123456)
        self.assertEqual(ping["host"]["cpus"], 8)
        self.assertEqual(ping["host"]["memTotalBytes"], 17179869184)
        self.assertEqual(ping["host"]["buildCacheReclaimable"], "940MB")
        self.assertEqual(ping["jobs"], {"running": 0, "max": 2})
        # 自检脚本回话里 pandas 在、LibreOffice 缺：readyTools / missing 如实分开
        self.assertEqual(ping["readyTools"], ["pandas"])
        self.assertEqual(ping["missing"], [
            {"key": "libreoffice", "label": "LibreOffice",
             "impact": "docx / xlsx / pptx 转 PDF 会失败。"}])
        self.assertTrue(ping["ready"])   # ready = docker 通 且 镜像在

    # ---- 票：30 秒、只能一次、绑定任务号 ----

    def test_ticket_is_single_use(self):
        b, fake = make_broker()
        prime_happy(fake)
        t = b.tickets.issue(JOB)
        res = b.handle_run("Bearer " + t, run_body(b))
        self.assertTrue(res["ok"])
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + t, run_body(b))   # 同一张票再来一次
        self.assertEqual((cm.exception.code, cm.exception.status), ("TICKET_USED", 401))

    def test_ticket_expires(self):
        b, fake = make_broker()
        prime_happy(fake)
        b.tickets.ttl = 0.05   # 把有效期缩到 50 毫秒
        t = b.tickets.issue(JOB)
        time.sleep(0.12)
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + t, run_body(b))
        self.assertEqual((cm.exception.code, cm.exception.status), ("TICKET_EXPIRED", 401))

    def test_ticket_is_bound_to_job(self):
        b, fake = make_broker()
        prime_happy(fake)
        t = b.tickets.issue(JOB)
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + t, run_body(b, JOB_OTHER))   # 票是 A 任务的，拿来跑 B
        self.assertEqual((cm.exception.code, cm.exception.status), ("TICKET_MISMATCH", 403))

    # ---- 请求体严格校验：越权字段一律 400（换镜像 / 要 root / 多挂目录） ----

    def _assert_unknown_field_rejected(self, field, value):
        b, fake = make_broker()
        body = run_body(b)
        body[field] = value
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + b.tickets.issue(JOB), body)
        self.assertEqual((cm.exception.code, cm.exception.status), ("BAD_REQUEST", 400))
        self.assertIn(field, cm.exception.message)
        # 拒在动手之前：一个容器都不许起
        self.assertEqual(fake.runs(), [])

    def test_run_rejects_unknown_field_image(self):
        self._assert_unknown_field_rejected("image", "evil:latest")

    def test_run_rejects_unknown_field_user(self):
        self._assert_unknown_field_rejected("user", "root")

    def test_run_rejects_unknown_field_mounts(self):
        self._assert_unknown_field_rejected("mounts", ["/etc"])

    # ---- 路径授权：只认 <根>/tmp/exec-<jobId>（probe 为 probe-<jobId>） ----

    def _assert_dir_rejected(self, dir_value):
        b, fake = make_broker()
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b, dir=dir_value))
        self.assertEqual((cm.exception.code, cm.exception.status), ("PATH_FORBIDDEN", 403))
        self.assertEqual(fake.runs(), [])

    def test_run_rejects_dir_outside_root(self):
        self._assert_dir_rejected("/etc/passwd")

    def test_run_rejects_dir_with_dotdot(self):
        self._assert_dir_rejected("%s/tmp/exec-%s/../secrets" % (ROOT, JOB))

    def test_run_rejects_dir_of_another_session(self):
        self._assert_dir_rejected("%s/s/other-session/file.txt" % ROOT)

    def test_run_rejects_dir_not_matching_job_id(self):
        # 路径本身合法，但属于另一个任务号：同样 403
        self._assert_dir_rejected("%s/tmp/exec-%s" % (ROOT, JOB_OTHER))

    def test_run_rejects_bad_timeout_and_empty_command(self):
        b, fake = make_broker()
        for bad in (0, -5, "60", 60.5, None, True, 601):   # 601 超过 BROKER_MAX_TIMEOUT 默认 600
            with self.assertRaises(broker.ApiError) as cm:
                b.handle_run("Bearer " + b.tickets.issue(JOB),
                             run_body(b, timeoutSeconds=bad))
            self.assertEqual(cm.exception.code, "BAD_REQUEST",
                             "timeoutSeconds=%r 应该被拒" % (bad,))
        for empty in ("", "   "):
            with self.assertRaises(broker.ApiError) as cm:
                b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b, command=empty))
            self.assertEqual(cm.exception.code, "BAD_REQUEST")
        self.assertEqual(fake.runs(), [])

    # ---- 路径换算：查后端容器挂载表，取盖住 dir 的最长前缀 ----

    def test_run_maps_named_volume_via_mount_table(self):
        b, fake = make_broker()
        prime_happy(fake, mounts=MOUNTS_VOLUME)
        b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        mount_arg = [a for a in fake.last() if a.startswith("type=bind,src=")]
        self.assertEqual(mount_arg, [
            "type=bind,src=%s/assistant-workspace/tmp/exec-%s,dst=/work" % (MAPPED_VOLUME_SRC, JOB)])

    def test_run_maps_bind_mount_via_mount_table(self):
        b, fake = make_broker()
        prime_happy(fake, mounts=MOUNTS_BIND)
        b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        mount_arg = [a for a in fake.last() if a.startswith("type=bind,src=")]
        # 两条挂载都盖得住时，取 Destination 更长的那条（/app/data/assistant-workspace/tmp）
        self.assertEqual(mount_arg,
                         ["type=bind,src=/srv/smartdock/workspace-tmp/exec-%s,dst=/work" % JOB])

    def test_run_without_covering_mount_is_unmapped(self):
        b, fake = make_broker()
        prime_happy(fake, mounts=MOUNTS_NONE_COVER)
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        self.assertEqual((cm.exception.code, cm.exception.status), ("PATH_UNMAPPED", 409))
        self.assertIn("挂一个卷", cm.exception.message)
        self.assertEqual(fake.runs(), [])

    # ---- 加固 argv：与 3.2 节那段逐字一致（外加主审补的内存硬上限 --memory-swap） ----

    def test_run_argv_is_hardened_exactly(self):
        b, fake = make_broker()
        prime_happy(fake, mounts=MOUNTS_VOLUME)
        b.handle_run("Bearer " + b.tickets.issue(JOB),
                     run_body(b, command="python3 /work/job.py"))
        expected = [
            "docker", "run", "--rm", "--name", "sd-job-" + JOB,
            "--label", "smartdock.sandbox=1", "--label", "smartdock.broker=1",
            "--network", "none", "--user", "65534:65534",
            "--memory", "768m", "--memory-swap", "768m", "--cpus", "1", "--pids-limit", "128",
            "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--read-only",
            "--tmpfs", "/tmp:size=64m,mode=1777,noexec", "--env", "HOME=/tmp",
            "--mount", "type=bind,src=%s/assistant-workspace/tmp/exec-%s,dst=/work"
                       % (MAPPED_VOLUME_SRC, JOB),
            "--workdir", "/work",
            IMAGE, "sh", "-c", "python3 /work/job.py",
        ]
        self.assertIn(expected, fake.argvs())

    def test_probe_argv_is_hardened_exactly(self):
        b, fake = make_broker()
        prime_happy(fake, mounts=MOUNTS_VOLUME, sandbox=None)
        fake.queue((0, json.dumps(FACTS) + "\n", ""), matcher=m_run)   # 第一趟：事实脚本
        fake.queue((0, "", ""), matcher=m_run)                          # 第二趟：挂目录
        b.handle_probe("Bearer " + b.tickets.issue(JOB), probe_body(b))
        runs = [a for a, _ in fake.runs()]
        self.assertEqual(len(runs), 2)
        leg1, leg2 = runs
        hardening = ["--network", "none", "--user", "65534:65534",
                     "--memory", "768m", "--memory-swap", "768m", "--cpus", "1", "--pids-limit", "128",
                     "--cap-drop", "ALL", "--security-opt", "no-new-privileges",
                     "--read-only", "--tmpfs", "/tmp:size=64m,mode=1777,noexec",
                     "--env", "HOME=/tmp"]
        for argv in (leg1, leg2):
            self.assertEqual(argv[:3], ["docker", "run", "--rm"])
            # 一整段原样连着出现才算数。以前是「每个词各自都在」——参数和它的值对不上也能过
            # （主审变异实测：把 --memory-swap 的值改成 769m，这条例子当时没红）
            contiguous = any(argv[i:i + len(hardening)] == hardening
                             for i in range(len(argv) - len(hardening) + 1))
            self.assertTrue(contiguous, "加固参数没有按这个顺序连着出现：%s" % (argv[:26],))
            self.assertIn("smartdock.sandbox=1", argv)
            self.assertIn("smartdock.broker=1", argv)
        # 第一趟：不挂目录，用 python3 跑事实脚本
        self.assertNotIn("--mount", leg1)
        self.assertEqual(leg1[-3:], ["python3", "-c", broker.FACTS_SCRIPT])
        # 第二趟：挂 /work，sh -c 逐字
        self.assertEqual(leg2[leg2.index("--mount") + 1],
                         "type=bind,src=%s/assistant-workspace/tmp/probe-%s,dst=/work"
                         % (MAPPED_VOLUME_SRC, JOB))
        self.assertEqual(leg2[leg2.index("--workdir") + 1], "/work")
        self.assertEqual(leg2[-4:], [IMAGE, "sh", "-c",
                                     "cat /work/from-backend.txt > /work/answer.txt"])
        # 容器名只由 broker 拼：sd-probe-<随机 hex12>，两趟同一个
        name1 = leg1[leg1.index("--name") + 1]
        name2 = leg2[leg2.index("--name") + 1]
        self.assertRegex(name1, r"^sd-probe-[0-9a-f]{12}$")
        self.assertEqual(name1, name2)

    # ---- 超时、并发、kill、回收 ----

    def test_timeout_kills_the_job_container(self):
        b, fake = make_broker()
        prime_happy(fake, sandbox=subprocess.TimeoutExpired(cmd="docker", timeout=25))
        res = b.handle_run("Bearer " + b.tickets.issue(JOB),
                           run_body(b, timeoutSeconds=10))
        self.assertTrue(res["ok"])
        self.assertTrue(res["timedOut"])
        self.assertIsNone(res["exitCode"])
        self.assertFalse(res["oomSuspected"])
        self.assertEqual(fake.runs()[0][1], 25)   # docker run 的等待 = timeoutSeconds + 15
        self.assertIn(["docker", "rm", "-f", "sd-job-" + JOB], fake.argvs())

    def test_max_jobs_is_global(self):
        b, fake = make_broker(max_jobs=1)
        prime_happy(fake)
        b.slot_acquire()   # 人工占住唯一名额，模拟另一趟正在跑
        try:
            with self.assertRaises(broker.ApiError) as cm:
                b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
            self.assertEqual((cm.exception.code, cm.exception.status), ("BUSY", 409))
            # 体检占的是同一个全局名额
            fake.queue((0, "", ""), matcher=m_image)
            fake.queue((0, json.dumps(MOUNTS_VOLUME), ""), matcher=m_mounts)
            with self.assertRaises(broker.ApiError) as cm:
                b.handle_probe("Bearer " + b.tickets.issue(JOB_OTHER),
                               probe_body(b, JOB_OTHER))
            self.assertEqual(cm.exception.code, "BUSY")
        finally:
            b.slot_release()
        fake.queue((0, "", ""), matcher=m_image)
        fake.queue((0, json.dumps(MOUNTS_VOLUME), ""), matcher=m_mounts)
        fake.queue((0, "", ""), matcher=m_run)
        res = b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        self.assertTrue(res["ok"])

    def test_kill_only_touches_its_own_job_container(self):
        b, fake = make_broker()
        res = b.handle_kill("Bearer " + b.tickets.issue(JOB), {"jobId": JOB})
        self.assertEqual(res, {"ok": True, "killed": True})
        rms = [a for a in fake.argvs() if a[:2] == ["docker", "rm"]]
        self.assertEqual(rms, [["docker", "rm", "-f", "sd-job-" + JOB]])
        self.assertEqual(fake.runs(), [])   # kill 不许起任何容器
        # 容器已经不在（或本来就没有）：killed=false，而不是报错
        fake.queue((1, "", "No such container"), matcher=lambda a: a[:2] == ["docker", "rm"])
        res2 = b.handle_kill("Bearer " + b.tickets.issue(JOB), {"jobId": JOB})
        self.assertEqual(res2, {"ok": True, "killed": False})
        rms2 = [a for a in fake.argvs() if a[:2] == ["docker", "rm"]]
        self.assertEqual(rms2, [["docker", "rm", "-f", "sd-job-" + JOB],
                                ["docker", "rm", "-f", "sd-job-" + JOB]])

    def test_startup_sweep_removes_broker_labelled_containers(self):
        b, fake = make_broker()
        fake.queue((0, "sd-job-aabbccddeeff\nsd-probe-112233445566\n", ""), matcher=m_ps_startup)
        removed = b.startup_sweep()
        self.assertEqual(sorted(removed), ["sd-job-aabbccddeeff", "sd-probe-112233445566"])
        ps = [a for a in fake.argvs() if a[:2] == ["docker", "ps"]]
        self.assertEqual(len(ps), 1)
        self.assertIn("label=smartdock.broker=1", ps[0])
        rms = [a for a in fake.argvs() if a[:2] == ["docker", "rm"]]
        self.assertEqual(sorted(rms), [["docker", "rm", "-f", "sd-job-aabbccddeeff"],
                                       ["docker", "rm", "-f", "sd-probe-112233445566"]])

    def test_periodic_sweep_removes_old_sandboxes_only(self):
        b, fake = make_broker()

        def rfc(dt):
            return dt.strftime("%Y-%m-%dT%H:%M:%S.%f") + "Z"

        old = datetime.now(timezone.utc) - timedelta(minutes=20)
        young = datetime.now(timezone.utc) - timedelta(minutes=1)
        fake.queue((0, "abc123def456\nfff111222333\n", ""), matcher=m_ps_sandbox)
        fake.queue((0, "/sd-job-old|%s\n" % rfc(old), ""),
                   matcher=lambda a: "abc123def456" in a)
        fake.queue((0, "/sd-job-young|%s\n" % rfc(young), ""),
                   matcher=lambda a: "fff111222333" in a)
        removed = b.sweep_old_sandboxes()
        self.assertEqual(removed, ["sd-job-old"])
        rms = [a for a in fake.argvs() if a[:2] == ["docker", "rm"]]
        self.assertEqual(rms, [["docker", "rm", "-f", "sd-job-old"]])

    # ---- 退出码 137 = 疑似内存超限 ----

    def test_exit_137_flags_oom(self):
        b, fake = make_broker()
        prime_happy(fake, sandbox=(137, "", "killed"))
        res = b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        self.assertTrue(res["oomSuspected"])
        self.assertEqual(res["exitCode"], 137)
        self.assertFalse(res["timedOut"])
        # 对照：正常退出码不冒充 OOM
        prime_happy(fake, sandbox=(0, "hi\n", ""))
        res2 = b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        self.assertFalse(res2["oomSuspected"])
        self.assertEqual(res2["exitCode"], 0)

    # ---- 体检：两趟小房间，回事实与挂载结果 ----

    def test_probe_returns_facts_and_mount_result(self):
        b, fake = make_broker()
        prime_happy(fake, mounts=MOUNTS_VOLUME, sandbox=None)
        fake.queue((0, json.dumps(FACTS) + "\n", ""), matcher=m_run)
        fake.queue((0, "", ""), matcher=m_run)
        res = b.handle_probe("Bearer " + b.tickets.issue(JOB), probe_body(b))
        self.assertEqual(sorted(res), ["durationMs", "exitCode", "facts", "mappedDir",
                                       "mountOk", "ok", "stderr", "stdout"])
        self.assertTrue(res["ok"])
        self.assertTrue(res["mountOk"])
        self.assertEqual(res["exitCode"], 0)
        self.assertEqual(res["facts"], FACTS)
        self.assertEqual(res["mappedDir"],
                         "%s/assistant-workspace/tmp/probe-%s" % (MAPPED_VOLUME_SRC, JOB))
        # 对照：第二趟失败 → mountOk=false、退出码如实回
        prime_happy(fake, mounts=MOUNTS_VOLUME, sandbox=None)
        fake.queue((0, json.dumps(FACTS) + "\n", ""), matcher=m_run)
        fake.queue((1, "", "cat: can't open"), matcher=m_run)
        res2 = b.handle_probe("Bearer " + b.tickets.issue(JOB), probe_body(b))
        self.assertFalse(res2["mountOk"])
        self.assertEqual(res2["exitCode"], 1)

    # ---- 镜像缺失：ping 如实上报，run 被拦 ----

    def test_image_missing_is_reported(self):
        b, fake = make_broker()
        fake.queue((1, "", "No such image"), matcher=m_image)
        fake.queue((1, "", "No such image"), matcher=m_image)   # 留一笔给后面的 run
        fake.queue((0, "27.1.1\n", ""), matcher=m_version)
        fake.queue((0, "8|17179869184\n", ""), matcher=m_info)
        fake.queue((0, "", ""), matcher=m_df)
        fake.queue((0, "[]", ""), matcher=m_mounts)
        with mock.patch.object(broker, "disk_usage",
                               lambda p: types.SimpleNamespace(total=1, free=1)):
            ping = b.handle_ping("Bearer " + TOKEN)
        self.assertFalse(ping["image"]["present"])
        self.assertFalse(ping["ready"])
        self.assertEqual(ping["readyTools"], [])
        self.assertEqual(len(ping["missing"]), 1)   # missing 里只有「工具镜像」一条
        self.assertEqual(ping["missing"][0]["key"], "image")
        self.assertEqual(ping["missing"][0]["label"], "工具镜像")
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        self.assertEqual((cm.exception.code, cm.exception.status), ("IMAGE_MISSING", 409))

    # ---- 启动门槛：密钥 <16 字符拒绝启动，退出码 2 ----

    def test_short_token_refuses_to_start(self):
        base = {"SMARTDOCK_BROKER_TOKEN": "short",
                "BROKER_IMAGE": IMAGE,
                "BROKER_SOURCE_CONTAINER": "backend-1"}
        with mock.patch.dict(os.environ, base):
            with self.assertRaises(SystemExit) as cm:
                broker.main()
        self.assertEqual(cm.exception.code, 2)
        # 一个都不配，同样拒绝
        with mock.patch.dict(os.environ, {k: "" for k in base}):
            with self.assertRaises(SystemExit) as cm:
                broker.main()
        self.assertEqual(cm.exception.code, 2)
        # 对照：配齐三样就不在配置关被拒（startup_problems 是纯函数，不起端口）
        good = broker.Config(token="x" * 16, image=IMAGE, source_container="backend-1")
        self.assertEqual(broker.startup_problems(good), [])

    # ---- 日志卫生：密钥与票永不落日志 ----

    def test_logs_never_contain_token_or_ticket(self):
        b, fake = make_broker()
        prime_happy(fake)
        wrong = "wrong-wrong-wrong-0123456789"
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf):
            with contextlib.suppress(broker.ApiError):
                b.handle_ticket("Bearer " + wrong, {"jobId": JOB})   # 错密钥被拒
            t = b.handle_ticket("Bearer " + TOKEN, {"jobId": JOB})["ticket"]
            b.handle_run("Bearer " + t, run_body(b))
            t2 = b.tickets.issue(JOB)
            b.handle_kill("Bearer " + t2, {"jobId": JOB})
        out = buf.getvalue()
        self.assertNotIn(TOKEN, out)
        self.assertNotIn(wrong, out)
        self.assertNotIn(t, out)
        self.assertNotIn(t2, out)
        self.assertIn("job=" + JOB, out)   # 阳性对照：日志确实在写，且只写非敏感字段


class HotPathAndRobustnessTest(unittest.TestCase):
    """主审对账加的（2026-12-08）：不在 4.1 节那 29 条清单里，钉的是跨包接缝上的几条——
    后端每次跑脚本前会发一次 3 秒超时的探活（ping?quick=1），这一路不许被慢调用堵住。"""

    def _broker(self):
        b, fake = make_broker()
        b._kick_refresh = lambda: None   # 单测里不起后台线程
        return b, fake

    def test_quick_ping_never_runs_the_tool_check_or_slow_docker_calls(self):
        b, fake = self._broker()
        fake.queue((0, "27.1.1\n", ""), matcher=m_version)
        fake.queue((0, "", ""), matcher=m_image)
        ping = b.handle_ping("Bearer " + TOKEN, quick=True)
        self.assertTrue(ping["ok"])
        self.assertTrue(ping["ready"], "ready 只看 Docker 通不通、镜像在不在，这两条都是快命令")
        self.assertFalse(ping["toolsChecked"], "一次都没量过：如实报「还没量」，不冒充「不缺」")
        self.assertEqual(ping["missing"], [])
        self.assertEqual(ping["readyTools"], [])
        self.assertIsNone(ping["host"]["diskFreeBytes"])
        kinds = [c[0][:3] for c in fake.calls]
        self.assertNotIn(["docker", "system", "df"], kinds, "docker system df 在镜像多的机器上要好几秒")
        self.assertNotIn(["docker", "info"], kinds)
        self.assertEqual(len(fake.runs()), 0, "快速探活不起自检容器")
        self.assertEqual(len(fake.calls), 2, "只敲两条快命令（version / image inspect）")

    def test_quick_ping_serves_measured_values_without_measuring_again(self):
        b, fake = self._broker()
        prime_ping(fake)
        with mock.patch.object(broker, "disk_usage",
                               lambda p: types.SimpleNamespace(total=123456, free=789)):
            b.handle_ping("Bearer " + TOKEN)   # 体检那一路：就地量
        fake.calls.clear()
        fake.queue((0, "27.1.1\n", ""), matcher=m_version)
        fake.queue((0, "", ""), matcher=m_image)
        ping = b.handle_ping("Bearer " + TOKEN, quick=True)
        self.assertTrue(ping["toolsChecked"])
        self.assertEqual(ping["readyTools"], ["pandas"])
        self.assertEqual(ping["host"]["diskFreeBytes"], 789)
        self.assertEqual(len(fake.calls), 2, "有缓存就不再量")

    def test_stale_values_are_refreshed_in_background_not_on_the_hot_path(self):
        b, fake = make_broker()
        kicked = []
        b._kick_refresh = lambda: kicked.append(1)
        prime_ping(fake)
        with mock.patch.object(broker, "disk_usage",
                               lambda p: types.SimpleNamespace(total=123456, free=789)):
            b.handle_ping("Bearer " + TOKEN)
        # 把两份缓存都拨旧
        b._tools_cache = (time.monotonic() - 9999, b._tools_cache[1])
        b._host_cache = (time.monotonic() - 9999, b._host_cache[1])
        fake.calls.clear()
        fake.queue((0, "27.1.1\n", ""), matcher=m_version)
        fake.queue((0, "", ""), matcher=m_image)
        ping = b.handle_ping("Bearer " + TOKEN, quick=True)
        self.assertEqual(ping["readyTools"], ["pandas"], "旧值先给出去，不空着")
        self.assertEqual(len(kicked), 1, "过期了：后台刷新一次")
        self.assertEqual(len(fake.calls), 2, "这一回自己不量")

    def test_refresh_caches_remeasures_both_and_skips_when_fresh(self):
        b, fake = self._broker()
        fake.queue((0, "", ""), matcher=m_image)
        fake.queue((0, TOOLS_JSON, ""), matcher=m_run)
        fake.queue((0, "8|17179869184\n", ""), matcher=m_info)
        fake.queue((0, "", ""), matcher=m_df)
        fake.queue((0, json.dumps(MOUNTS_VOLUME), ""), matcher=m_mounts)
        with mock.patch.object(broker, "disk_usage",
                               lambda p: types.SimpleNamespace(total=5, free=2)):
            b.refresh_caches()
        self.assertEqual(b._tools_cache[1]["ready"], ["pandas"])
        self.assertEqual(b._host_cache[1]["cpus"], 8)
        fake.calls.clear()
        b.refresh_caches()
        self.assertEqual(fake.calls, [], "没过期就不重量")

    def test_ping_docker_error_carries_the_cause_not_a_half_sentence(self):
        # 后端在这句前面自己会写「运行代理在，但它那边连不上 Docker：」，broker 只给原因，别把半句话再说一遍
        b, fake = make_broker()
        fake.queue((1, "", "Cannot connect to the Docker daemon at unix:///var/run/docker.sock"), matcher=m_version)
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_ping("Bearer " + TOKEN)
        self.assertEqual((cm.exception.code, cm.exception.status), ("DOCKER_ERROR", 502))
        self.assertTrue(cm.exception.message.startswith("docker version 没成功"), cm.exception.message)
        self.assertIn("Cannot connect to the Docker daemon", cm.exception.message)

    def test_docker_version_uses_the_template_a_real_engine_accepts(self):
        # 2026-12-08 在 12 的测试栈上量的（引擎 26.1.4 ＋ 命令行 27.5.1）：{{.Server.Version}} 回 26.1.4；
        # {{.ServerVersion}}（docker info 的字段名）和 {{.Version}} 都报 can't evaluate field … in type system.versionInfo。
        # 单测里的替身不解析模板，所以这条既钉命令原文，也靠替身那张「只认真机量过的模板」的表把关。
        b, fake = make_broker()
        prime_ping(fake)
        with mock.patch.object(broker, "disk_usage", lambda p: types.SimpleNamespace(total=1, free=1)):
            ping = b.handle_ping("Bearer " + TOKEN)
        self.assertEqual(fake.argvs()[0], ["docker", "version", "--format", "{{.Server.Version}}"])
        self.assertEqual(ping["docker"]["serverVersion"], "27.1.1")

    def test_the_fake_refuses_templates_never_measured_on_a_real_docker(self):
        # 替身自己那道门：没量过的模板必须炸。替身不解析 Go 模板，只能靠 VERIFIED_FORMATS 替真机把关——
        # 这道门被删了，broker 里的模板写错就又没人管了，所以这条钉着它还在。
        fake = FakeDocker()
        for argv in (["docker", "version", "--format", "{{.ServerVersion}}"],
                     ["docker", "version", "--format", "{{.Version}}"],
                     ["docker", "info", "--format", "{{.Server.Version}}"]):
            with self.assertRaises(UnverifiedTemplate):
                fake.run(argv)
        self.assertEqual(fake.run(["docker", "image", "inspect", IMAGE]), (0, "", ""), "不带 --format 的不查")

    def test_an_image_missing_cache_is_dropped_once_the_image_is_built(self):
        # 12 实测的顺序：先起 broker（工具镜像还没建）、后建镜像。旧缓存不作废的话，页面最长 5 分钟
        # 一边说镜像在、一边说缺件「工具镜像」。
        b, fake = make_broker()
        b._kick_refresh = lambda: None
        fake.queue((0, "26.1.4\n", ""), matcher=m_version)
        fake.queue((1, "", "No such image"), matcher=m_image)
        fake.queue((0, "4|25101787136\n", ""), matcher=m_info)
        fake.queue((0, "", ""), matcher=m_df)
        fake.queue((0, json.dumps(MOUNTS_BIND), ""), matcher=m_mounts)
        with mock.patch.object(broker, "disk_usage", lambda p: types.SimpleNamespace(total=1, free=1)):
            first = b.handle_ping("Bearer " + TOKEN)
        self.assertFalse(first["image"]["present"])
        self.assertEqual([m["key"] for m in first["missing"]], ["image"])

        fake.queue((0, "26.1.4\n", ""), matcher=m_version)
        fake.queue((0, "", ""), matcher=m_image)
        quick = b.handle_ping("Bearer " + TOKEN, quick=True)
        self.assertTrue(quick["image"]["present"])
        self.assertEqual(quick["missing"], [], "旧缓存里那句「缺工具镜像」不能再给出去")
        self.assertFalse(quick["toolsChecked"], "还没真量过，就如实说没量")

        fake.queue((0, "26.1.4\n", ""), matcher=m_version)
        fake.queue((0, "", ""), matcher=m_image)
        fake.queue((0, TOOLS_JSON, ""), matcher=m_run)
        slow = b.handle_ping("Bearer " + TOKEN)
        self.assertEqual(slow["readyTools"], ["pandas"])
        self.assertEqual([m["key"] for m in slow["missing"]], ["libreoffice"], "给的是真自检的结果，不再是那句「缺工具镜像」")

    def test_host_dir_with_a_comma_is_refused(self):
        # --mount 的参数是逗号分隔的；宿主机路径里带逗号会被 Docker 拆成别的选项
        b, fake = make_broker()
        fake.queue((0, "", ""), matcher=m_image)
        fake.queue((0, json.dumps([{"Type": "bind", "Source": "/srv/a,b", "Destination": "/app/data"}]), ""),
                   matcher=m_mounts)
        with self.assertRaises(broker.ApiError) as cm:
            b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        self.assertEqual((cm.exception.code, cm.exception.status), ("PATH_UNMAPPED", 409))
        self.assertEqual(len(fake.runs()), 0, "没起小房间")

    def test_run_output_is_capped_so_a_chatty_script_cannot_blow_up_memory(self):
        # broker 是拿着宿主机 Docker 的那个进程：脚本打多少输出都不能把它撑爆——照读照丢，只留前 64 KB
        d = broker.Docker()
        rc, out, err = d.run([sys.executable, "-c",
                              "import sys; sys.stdout.write('x' * 3000000); sys.stdout.flush(); "
                              "sys.stderr.write('e' * 3000000)"], timeout=120)
        self.assertEqual(rc, 0)
        self.assertEqual(len(out), broker.MAX_OUTPUT)
        self.assertEqual(len(err), broker.MAX_OUTPUT)

    def test_timeout_still_raises_with_the_partial_output(self):
        d = broker.Docker()
        with self.assertRaises(subprocess.TimeoutExpired) as cm:
            d.run([sys.executable, "-c",
                   "import sys, time; sys.stdout.write('partial'); sys.stdout.flush(); time.sleep(5)"], timeout=1)
        self.assertIn(b"partial", cm.exception.stdout or b"")

    def test_http_handler_does_not_wait_forever_on_a_half_open_connection(self):
        b, _fake = make_broker()
        self.assertEqual(broker.make_handler(b).timeout, 30)


class SandboxMemoryIsHardCappedTest(unittest.TestCase):
    """内存上限必须是硬的：小房间一点交换分区都不给（主审 2026-12-08 在 12 上实测抓到）。

    只写 `--memory 768m` 时，Docker 默认还允许容器再用等量的交换分区（内存 + 交换 = 1536 MB）。
    12 上实测：申请 1200 MB 的脚本在小房间里跑成功了（退出码 0），文档写的却是「768 MB 封顶」；
    更糟的是它把宿主机往交换分区里挤——broker 自己和别的服务都在这台机器上。
    `--memory-swap` 与 `--memory` 相等 = 这个容器没有交换分区可用，超了当场被杀（实测退出码 137）。
    """

    def _sandbox_argvs(self, cfg=None):
        """一次体检的两趟 + 一次跑任务：三种小房间的启动参数。"""
        fake = FakeDocker()
        cfg = cfg or broker.Config(token=TOKEN, image=IMAGE, source_container="backend-1", workspace_root=ROOT)
        b = broker.Broker(cfg, docker=fake, tickets=broker.Tickets(ttl=30))
        prime_happy(fake, mounts=MOUNTS_VOLUME, sandbox=None)
        fake.queue((0, json.dumps(FACTS) + "\n", ""), matcher=m_run)   # 体检第一趟
        fake.queue((0, "", ""), matcher=m_run)                          # 体检第二趟
        b.handle_probe("Bearer " + b.tickets.issue(JOB), probe_body(b))
        prime_happy(fake, mounts=MOUNTS_VOLUME)
        b.handle_run("Bearer " + b.tickets.issue(JOB), run_body(b))
        return [c[0] for c in fake.runs()]

    def _value(self, argv, flag):
        self.assertIn(flag, argv, "小房间的启动参数里缺 %s" % flag)
        return argv[argv.index(flag) + 1]

    def test_sandbox_gets_no_swap_on_top_of_its_memory_cap(self):
        argvs = self._sandbox_argvs()
        self.assertEqual(len(argvs), 3)
        for argv in argvs:
            self.assertEqual(self._value(argv, "--memory-swap"), self._value(argv, "--memory"))

    def test_swap_cap_follows_the_configured_memory(self):
        cfg = broker.Config(token=TOKEN, image=IMAGE, source_container="backend-1",
                            workspace_root=ROOT, memory="1500m")
        for argv in self._sandbox_argvs(cfg):
            self.assertEqual(self._value(argv, "--memory"), "1500m")
            self.assertEqual(self._value(argv, "--memory-swap"), "1500m",
                             "调大内存上限时，交换分区的口子不能跟着变成「再给一倍」")

    def test_host_golden_script_uses_the_same_hardening_flags(self):
        """deploy/tools/run-on-host.sh 自称「与 broker 一字不差」——那就真比一遍，别只写在注释里。
        这一条先红过一次（主审 2026-12-08）：broker 加了 --memory-swap，脚本没跟，文档还是「一字不差」。"""
        script = Path(__file__).resolve().parent.parent.parent / "tools" / "run-on-host.sh"
        if not script.is_file():
            self.skipTest("这份拷贝里没有 deploy/tools/run-on-host.sh")
        text = script.read_text(encoding="utf-8").replace("\\\n", " ")
        match = re.search(r'docker run --rm --name "\$CONTAINER" (.*?)"\$IMAGE"', text, re.S)
        self.assertIsNotNone(match, "脚本里没找到那段 docker run")
        script_flags = match.group(1).split()
        script_flags = script_flags[script_flags.index("--label"):script_flags.index("--mount")]
        for argv in self._sandbox_argvs():
            broker_flags = argv[argv.index("--label"):argv.index("--mount")] \
                if "--mount" in argv else argv[argv.index("--label"):argv.index("--env") + 2]
            self.assertEqual(script_flags, broker_flags)


class CredentialParsingTest(unittest.TestCase):
    """「Authorization: Bearer」后面没有值 = 没带凭据（主审 2026-12-08 在 12 上实测抓到）。"""

    def test_a_bare_bearer_header_counts_as_no_credential(self):
        # HTTP 头的值两头的空白在传输层就被裁掉了：客户端发 "Authorization: Bearer "，到服务器手上只剩 "Bearer"。
        # 以前这种请求走到后面被回成「票不存在或已过期」/「密钥不对」——其实它根本没带凭据，该说「没有带凭据」
        for header in ("Bearer", "Bearer ", "bearer", "", None):
            with self.assertRaises(broker.ApiError) as cm:
                broker.Broker._bearer(header)
            self.assertEqual((cm.exception.code, cm.exception.status), ("UNAUTHORIZED", 401), repr(header))
            self.assertEqual(cm.exception.message, "没有带凭据", repr(header))

    def test_a_real_bearer_value_is_returned_untouched(self):
        self.assertEqual(broker.Broker._bearer("Bearer abc123"), "abc123")
        self.assertEqual(broker.Broker._bearer("bearer abc123"), "abc123")
        self.assertEqual(broker.Broker._bearer("  Bearer   abc123  "), "abc123")
        self.assertEqual(broker.Broker._bearer("abc123"), "abc123")   # 没写 Bearer 前缀也认


if __name__ == "__main__":
    unittest.main()
