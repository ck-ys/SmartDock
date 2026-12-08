#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""SmartDock 运行代理（broker）（运行环境与文档工具链施工计划 W1，2026-12-08）。

后端容器里没有 docker、也不给它 socket：跑脚本的活全托给本服务。它住在 compose 的
内部网络里（不映射宿主机端口，nginx 不代理），拿着宿主机的 docker CLI，替后端起
「用完即删」的加固小房间跑脚本。只认五件事：探活 / 领票 / 体检 / 跑 / 杀；
不接受自由路径、自由镜像、自由容器名，不提供 build / exec / 通用代理。

三层对象（tests/test_broker.py 用 FakeDocker 顶替最下面一层，整包零第三方依赖）：
  Broker   协议与校验：鉴权、字段严格校验、路径授权、挂载表换算、并发上限、
           孤儿回收、自检缓存
  Docker   唯一会起子进程的地方：run(argv, timeout) -> (rc, stdout, stderr)；
           argv 一律列表、shell 永远 False；超时抛 subprocess.TimeoutExpired
  Tickets  票：30 秒有效、只能用一次、绑定一个任务号；待用上限 1000 张

鉴权两层（3.2 节，一个字不改）：
  长期密钥  环境变量 SMARTDOCK_BROKER_TOKEN（≥16 字符，否则拒绝启动，退出码 2），
            只用于 GET /v1/ping 和 POST /v1/ticket；
  票        /v1/probe、/v1/run、/v1/kill 必须带票：30 秒有效、只能用一次、绑定任务号。
两类凭据都走 Authorization: Bearer <值> 头；比对一律 hmac.compare_digest；
日志里永不出现密钥或票。

安全边界不靠镜像，靠 compose：内部网络（tools_net, internal）、只读根、去能力、禁提权。
单元测试：tests/（cd deploy/broker && python -m unittest discover -s tests -v）。
"""
from __future__ import annotations

import contextlib
import hmac
import json
import os
import posixpath
import re
import secrets
import shutil
import subprocess
import sys
import threading
import time
from datetime import datetime, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

VERSION = "smartdock-broker/1.0"

JOB_ID_RE = re.compile(r"^[0-9a-f]{12}$")
SAFE_NAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]*$")  # 体检输入文件名：不许带路径
RFC3339_UTC_RE = re.compile(
    r"^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2}):(\d{2})(?:\.\d+)?Z$")

MAX_BODY = 256 * 1024          # 请求体上限
MAX_OUTPUT = 64 * 1024         # stdout / stderr 各最多回 64 KB
MAX_TICKETS = 1000             # 待用票据上限
REMEMBER_USED = 4096           # 用过的票据按条数记一小阵子（回 TICKET_USED 用），防内存涨
SWEEP_INTERVAL_SECONDS = 60    # 定期清场间隔
SANDBOX_MAX_AGE_SECONDS = 15 * 60   # 沙箱容器起了超过 15 分钟就拆
PROBE_LEG_TIMEOUT_SECONDS = 30      # 体检单趟上限（两趟各算各的）
TOOL_CHECK_TTL_SECONDS = 300        # 工具镜像自检缓存 5 分钟
TOOL_CHECK_RUN_TIMEOUT = 120        # 自检容器本身的上限
HOST_TTL_SECONDS = 60               # 「这台机器」那几个数（磁盘 / 内存 / CPU / 构建缓存）缓存 1 分钟
MOUNT_TTL_SECONDS = 30              # 后端容器挂载表缓存 30 秒
DOCKER_CALL_TIMEOUT = 15            # inspect / ps / rm 这类快命令的上限
HTTP_TIMEOUT = 30                   # 一条连接上读 / 写最多等 30 秒：半开连接不许占着线程不放

# 体检第一趟「事实脚本」：在工具镜像里用 python3 -c 跑，往 stdout 打一行 JSON。
# 六道墙一次量完：身份 / 网卡 / 内存上限 / 进程数上限 / 系统能力 / 根目录只读。
FACTS_SCRIPT = """\
import json, os
def rd(p):
    try:
        with open(p) as f:
            return f.read().strip()
    except OSError:
        return None
mem = rd('/sys/fs/cgroup/memory.max')
if not mem or mem == 'max':
    mem = rd('/sys/fs/cgroup/memory/memory.limit_in_bytes')
try:
    mem = int(mem)
except (TypeError, ValueError):
    mem = None
pids = rd('/sys/fs/cgroup/pids.max')
if not pids or pids == 'max':
    pids = rd('/sys/fs/cgroup/pids/pids.max')
try:
    pids = int(pids)
except (TypeError, ValueError):
    pids = None
cap = '0'
try:
    with open('/proc/self/status') as f:
        for line in f:
            if line.startswith('CapEff:'):
                cap = line.split(':', 1)[1].strip()
except OSError:
    pass
ro = True
try:
    with open('/.__sd_probe_write', 'w') as f:
        f.write('x')
    os.remove('/.__sd_probe_write')
    ro = False
except OSError:
    pass
try:
    net = sorted(os.listdir('/sys/class/net'))
except OSError:
    net = []
print(json.dumps({
    'uid': str(os.getuid()),
    'net': net,
    'memoryMaxBytes': mem,
    'pidsMax': pids,
    'capEff': cap,
    'rootReadOnly': ro,
}))
"""


def log(msg):
    """人话日志。纪律：密钥和票永不进这里（handle_* 里只打任务号、退出码、耗时）。"""
    print("[broker] " + msg, flush=True)


class ApiError(Exception):
    """协议内的失败：code 是给程序看的错码，status 是 HTTP 状态码，message 是人话。"""

    def __init__(self, code, status, message):
        super().__init__(message)
        self.code = code
        self.status = status
        self.message = message


def deny(code, status, message):
    raise ApiError(code, status, message)


def clip_bytes(data):
    """stdout / stderr 截到 64 KB 再回（先按字节截，再尽量按 UTF-8 解）。"""
    if data is None:
        return ""
    if isinstance(data, str):
        data = data.encode("utf-8", "replace")
    return data[:MAX_OUTPUT].decode("utf-8", "replace")


def parse_json_maybe(text):
    try:
        return json.loads((text or "").strip())
    except ValueError:
        return None


def parse_rfc3339_utc(s):
    """docker 的 .State.StartedAt 形如 2026-12-08T01:02:03.123456789Z（UTC）。"""
    m = RFC3339_UTC_RE.match((s or "").strip())
    if not m:
        return None
    dt = datetime(int(m.group(1)), int(m.group(2)), int(m.group(3)),
                  int(m.group(4)), int(m.group(5)), int(m.group(6)), tzinfo=timezone.utc)
    return dt.timestamp()


def disk_usage(path):
    """包一层方便测试替换：返回 shutil 的 usage(total, used, free)。"""
    return shutil.disk_usage(path)


def _decode(data):
    if data is None:
        return ""
    if isinstance(data, bytes):
        return data.decode("utf-8", "replace")
    return data


class Config:
    """全部配置来自环境变量（3.2 节的清单，名字一个不改）。"""

    def __init__(self, token, image, source_container,
                 workspace_root="/app/data/assistant-workspace",
                 max_jobs=2, memory="768m", cpus="1", pids="128",
                 max_timeout=14_400, port=8090, ticket_ttl=30):
        root = (workspace_root or "/app/data/assistant-workspace").strip() \
            or "/app/data/assistant-workspace"
        if root != "/":
            root = root.rstrip("/") or "/"
        self.token = (token or "").strip()
        self.image = (image or "").strip()
        self.source_container = (source_container or "").strip()
        self.workspace_root = root
        self.max_jobs = max_jobs
        self.memory = memory
        self.cpus = cpus
        self.pids = pids
        self.max_timeout = max_timeout
        self.port = port
        self.ticket_ttl = ticket_ttl

    @classmethod
    def from_env(cls, env=None):
        env = os.environ if env is None else env
        return cls(
            token=env.get("SMARTDOCK_BROKER_TOKEN") or "",
            image=env.get("BROKER_IMAGE") or "",
            source_container=env.get("BROKER_SOURCE_CONTAINER") or "",
            workspace_root=env.get("BROKER_WORKSPACE_ROOT") or "/app/data/assistant-workspace",
            max_jobs=int(env.get("BROKER_MAX_JOBS") or 2),
            memory=(env.get("BROKER_MEMORY") or "768m").strip(),
            cpus=(env.get("BROKER_CPUS") or "1").strip(),
            pids=(env.get("BROKER_PIDS") or "128").strip(),
            max_timeout=int(env.get("BROKER_MAX_TIMEOUT") or 14_400),
            port=int(env.get("BROKER_PORT") or 8090),
            ticket_ttl=int(env.get("BROKER_TICKET_TTL_SECONDS") or 30),
        )


def startup_problems(cfg):
    """启动门槛：三样必填（3.2 节），缺一样都是一条人话；main() 见到就退出码 2。"""
    problems = []
    if len(cfg.token) < 16:
        problems.append("SMARTDOCK_BROKER_TOKEN 没配或短于 16 个字符：拒绝启动。"
                        "请在 compose 的环境变量里给一把够长的共享密钥")
    if not cfg.image:
        problems.append("BROKER_IMAGE 没配：拒绝启动。"
                        "要填跑脚本用的工具镜像名（如 smartdock-tools:1.0）")
    if not cfg.source_container:
        problems.append("BROKER_SOURCE_CONTAINER 没配：拒绝启动。"
                        "要填后端容器名——broker 靠查它的挂载表来换算会话文件夹的宿主机路径")
    return problems


class Docker:
    """唯一会起子进程的地方。argv 一律列表、shell 永远 False；超时抛 TimeoutExpired。

    stdout / stderr <b>各只留前 MAX_OUTPUT 字节</b>，其余照读照丢：不限的话，一个狂打输出的脚本
    （哪怕关在 768 MB 的小房间里）能把几 GB 文本灌进这个进程——它可是拿着宿主机 Docker 的那一个，
    被撑爆就等于全站跑脚本跟着重启（主审对账，2026-12-08）。
    """

    def run(self, argv, timeout=DOCKER_CALL_TIMEOUT):
        proc = subprocess.Popen([str(a) for a in argv], shell=False,
                                stdout=subprocess.PIPE, stderr=subprocess.PIPE)
        kept = [bytearray(), bytearray()]   # [stdout, stderr] 各留前 MAX_OUTPUT 字节

        def drain(pipe, buf):
            try:
                while True:
                    chunk = pipe.read1(65536)
                    if not chunk:
                        return
                    room = MAX_OUTPUT - len(buf)
                    if room > 0:
                        buf += chunk[:room]
            except (OSError, ValueError):
                return
            finally:
                try:
                    pipe.close()
                except (OSError, ValueError):
                    pass

        readers = [threading.Thread(target=drain, args=(proc.stdout, kept[0]), daemon=True),
                   threading.Thread(target=drain, args=(proc.stderr, kept[1]), daemon=True)]
        for t in readers:
            t.start()
        try:
            proc.wait(timeout=timeout)
        except subprocess.TimeoutExpired:
            proc.kill()   # 只杀了 docker 命令行这一头；已经起来的容器由调用方 docker rm -f 收
            proc.wait()
            for t in readers:
                t.join(5)
            raise subprocess.TimeoutExpired(argv, timeout,
                                            output=bytes(kept[0]), stderr=bytes(kept[1]))
        for t in readers:
            t.join(5)
        return proc.returncode, _decode(bytes(kept[0])), _decode(bytes(kept[1]))


class Tickets:
    """票：30 秒有效、只能用一次、绑定一个任务号；待用上限 1000 张。

    核销过的票按条数记一小阵子（REMEMBER_USED），让「用过的票」能回 TICKET_USED
    而不是含糊的「过期」；记满就忘最老的（票本身 64 位十六进制随机数，不敏感但也不落日志）。
    """

    def __init__(self, ttl=30, cap=MAX_TICKETS):
        self.ttl = ttl
        self.cap = cap
        self._lock = threading.Lock()
        self._active = {}    # ticket -> {jobId, issued, ticket}
        self._used = {}
        self._used_order = []

    def issue(self, job_id):
        with self._lock:
            self._purge_locked()
            if len(self._active) >= self.cap:
                raise ApiError("BUSY", 409, "待用的票太多（上限 %d），请稍后再领" % self.cap)
            ticket = secrets.token_hex(32)   # 64 位十六进制
            self._active[ticket] = {"jobId": job_id, "issued": time.monotonic(),
                                    "ticket": ticket}
            return ticket

    def check(self, ticket, job_id):
        """只校验不消费：用过的 → TICKET_USED；不存在/过期 → TICKET_EXPIRED；
        任务号对不上 → TICKET_MISMATCH。真正消费在 execute 前的 consume()。"""
        with self._lock:
            if ticket in self._used:
                deny("TICKET_USED", 401, "这张票已经用过（一张票只许用一次），请重新领票")
            rec = self._active.get(ticket)
            if rec is None:
                deny("TICKET_EXPIRED", 401,
                     "票不存在或已过期（%g 秒有效），请重新领票" % self.ttl)
            if not hmac.compare_digest(ticket.encode("utf-8"),
                                       str(rec["ticket"]).encode("utf-8")):
                deny("TICKET_USED", 401, "票对不上，请重新领票")
            if time.monotonic() - rec["issued"] > self.ttl:
                del self._active[ticket]
                deny("TICKET_EXPIRED", 401,
                     "票已过期（%g 秒有效），请重新领票" % self.ttl)
            if not hmac.compare_digest(str(rec["jobId"]), str(job_id)):
                deny("TICKET_MISMATCH", 403, "票和任务号对不上（一张票只绑定一个任务号）")

    def consume(self, ticket):
        """原子消费：只能用一次的「一次」就发生在这一步；并发抢同一张票只会有一个成功。"""
        with self._lock:
            if ticket not in self._active:
                deny("TICKET_USED", 401, "这张票已经用过（一张票只许用一次），请重新领票")
            del self._active[ticket]
            self._remember_used_locked(ticket)

    def _purge_locked(self):
        now = time.monotonic()
        for t in [t for t, rec in self._active.items()
                  if now - rec["issued"] > self.ttl]:
            del self._active[t]

    def _remember_used_locked(self, ticket):
        self._used[ticket] = True
        self._used_order.append(ticket)
        while len(self._used_order) > REMEMBER_USED:
            self._used.pop(self._used_order.pop(0), None)


def strict_fields(body, allowed):
    """请求体必须是 JSON 对象、字段一个不多一个不少——「多出来的字段一律 400（不是忽略）」，
    换镜像（image）、要 root（user）、多挂目录（mounts）这类越权要求全走这条被拒。"""
    if not isinstance(body, dict):
        deny("BAD_REQUEST", 400, "请求体必须是 JSON 对象")
    extra = sorted(set(body) - set(allowed))
    if extra:
        deny("BAD_REQUEST", 400,
             "请求体里有不被接受的字段：%s（换镜像、要 root、多挂目录这类要求一律不收）"
             % "、".join(str(x) for x in extra))
    missing = sorted(set(allowed) - set(body))
    if missing:
        deny("BAD_REQUEST", 400, "请求体缺字段：%s" % "、".join(sorted(missing)))
    return body


def require_job_id(value):
    if not isinstance(value, str) or not JOB_ID_RE.match(value):
        deny("BAD_REQUEST", 400, "jobId 必须是 12 位小写十六进制")
    return value


class Broker:
    """协议与校验。handle_* 返回成功回包（dict），失败一律抛 ApiError。"""

    def __init__(self, cfg, docker=None, tickets=None):
        self.cfg = cfg
        self.docker = docker if docker is not None else Docker()
        self.tickets = tickets if tickets is not None else Tickets(ttl=cfg.ticket_ttl)
        self._slots = threading.BoundedSemaphore(max(1, int(cfg.max_jobs)))
        self._lock = threading.Lock()
        self._running = 0
        self._mount_cache = None    # (loaded_at, table)
        self._tools_cache = None    # (loaded_at, {"ready": [...], "missing": [...]})
        self._host_cache = None     # (loaded_at, {磁盘 / 内存 / CPU / 构建缓存})
        self._refresh_want = threading.Event()   # 有缓存过期了，请后台重量
        self._refresh_lock = threading.Lock()
        self._refresh_thread = None
        self._refreshing = threading.Lock()      # 同一时刻只许一个线程在量
        self._stop = threading.Event()

    # ---- 并发名额（BROKER_MAX_JOBS 全局信号量，体检也占名额） ----

    def slot_acquire(self):
        if not self._slots.acquire(blocking=False):
            deny("BUSY", 409, "跑脚本的小房间满了（最多 %d 个），稍后再试" % self.cfg.max_jobs)
        with self._lock:
            self._running += 1

    def slot_release(self):
        with self._lock:
            self._running -= 1
        self._slots.release()

    @contextlib.contextmanager
    def _slot(self):
        self.slot_acquire()
        try:
            yield
        finally:
            self.slot_release()

    def _running_count(self):
        with self._lock:
            return self._running

    # ---- 鉴权 ----

    @staticmethod
    def _bearer(authorization):
        value = (authorization or "").strip()
        # 「Bearer」后面没有值 = 没带凭据。HTTP 头的值两头的空白在传输层就被裁掉了，客户端发
        # "Authorization: Bearer "，到这儿只剩 "Bearer"——所以连只有这一个词的也要认出来
        # （主审 2026-12-08 在 12 上实测：以前这种请求被回成「票不存在或已过期」，其实它根本没带凭据）
        lowered = value[:7].lower()
        if lowered == "bearer ":
            value = value[7:].strip()
        elif lowered == "bearer":
            value = ""
        if not value:
            deny("UNAUTHORIZED", 401, "没有带凭据")
        return value

    def _check_token(self, authorization):
        value = self._bearer(authorization)
        if not hmac.compare_digest(value.encode("utf-8"),
                                   self.cfg.token.encode("utf-8")):
            deny("UNAUTHORIZED", 401, "密钥不对")

    # ---- 各接口 ----

    def handle_health(self):
        return {"ok": True}

    def handle_ticket(self, authorization, body):
        self._check_token(authorization)
        fields = strict_fields(body, {"jobId"})
        job_id = require_job_id(fields["jobId"])
        ticket = self.tickets.issue(job_id)
        log("ticket job=%s 已发（票本身不落日志）" % job_id)
        return {"ok": True, "ticket": ticket, "expiresInSeconds": self.tickets.ttl}

    def handle_ping(self, authorization, quick=False):
        """探活。

        quick=False（体检那一路）：自检和宿主机的数过期了就地重量，拿到的永远是新鲜的。
        quick=True（后端每次跑脚本前的用前探活，那边只给 3 秒）：只敲两条快命令（docker version / image inspect），
        其余一律给缓存——过期了请后台刷新、这一回不堵；一次都没量过就如实报 toolsChecked=false。
        以前两种调用是同一条路：自检缓存每 5 分钟过期一次，过期后的第一次用前探活会被自检容器堵过 3 秒，
        后端就把运行环境判成「不可用」并摘掉跑脚本（主审对账，2026-12-08）。
        """
        self._check_token(authorization)
        version = self._docker_version()          # docker 不通 → DOCKER_ERROR 502
        image_present = self._image_present()
        if quick:
            self._kick_refresh()
        tools = self._tool_check(image_present, quick)
        host = self._host_facts(quick)
        return {
            "ok": True,
            "docker": {"serverVersion": version},
            "image": {"ref": self.cfg.image, "present": image_present},
            "policy": {
                "workspaceRoot": self.cfg.workspace_root,
                "memory": str(self.cfg.memory),
                "cpus": str(self.cfg.cpus),
                "pids": str(self.cfg.pids),
                "maxTimeoutSeconds": self.cfg.max_timeout,
                "maxJobs": self.cfg.max_jobs,
                "ticketTtlSeconds": self.tickets.ttl,
            },
            "host": host,
            "jobs": {"running": self._running_count(), "max": self.cfg.max_jobs},
            "missing": tools["missing"],
            "readyTools": tools["ready"],
            "toolsChecked": not tools.get("unchecked", False),   # false＝还没量过，missing / readyTools 是空的，别当成「不缺」
            "ready": bool(image_present),   # 真 = Docker 通（否则根本到不了这）＋ 工具镜像在
            "workspaceRoot": self.cfg.workspace_root,
        }

    def handle_run(self, authorization, body):
        ticket = self._bearer(authorization)
        fields = strict_fields(body, {"jobId", "dir", "command", "timeoutSeconds"})
        job_id = require_job_id(fields["jobId"])
        command = fields["command"]
        if not isinstance(command, str) or not command.strip():
            deny("BAD_REQUEST", 400, "command 不能为空")
        timeout_seconds = fields["timeoutSeconds"]
        if isinstance(timeout_seconds, bool) or not isinstance(timeout_seconds, int) \
                or timeout_seconds <= 0 or timeout_seconds > self.cfg.max_timeout:
            deny("BAD_REQUEST", 400,
                 "timeoutSeconds 必须是 1–%d 的整数" % self.cfg.max_timeout)
        self.tickets.check(ticket, job_id)
        self._require_dir("%s/tmp/exec-%s" % (self.cfg.workspace_root, job_id),
                          fields["dir"])
        self._require_image()
        host_dir = self.map_dir(fields["dir"])
        with self._slot():
            self.tickets.consume(ticket)   # 名额到手才消费票；票已被人用掉 → TICKET_USED
            name = "sd-job-" + job_id
            argv = self._sandbox_argv(name=name, mount_src=host_dir,
                                      wrap=("sh", "-c", command))
            started = time.monotonic()
            timed_out = False
            rc = None
            try:
                rc, out, err = self.docker.run(argv, timeout=timeout_seconds + 15)
            except subprocess.TimeoutExpired as e:
                timed_out = True
                out, err = e.stdout or b"", e.stderr or b""
                self._rm_force(name)   # 到点强拆；容器退出码拿不到 → exitCode=null
            duration_ms = int((time.monotonic() - started) * 1000)
            oom_suspected = rc == 137   # 137 = 128+SIGKILL：不是我们杀的，多半是内存超限
            log("run job=%s exit=%s timedOut=%s oom=%s dur=%dms"
                % (job_id, rc, timed_out, oom_suspected, duration_ms))
            return {
                "ok": True,
                "exitCode": rc,
                "timedOut": timed_out,
                "oomSuspected": oom_suspected,
                "stdout": clip_bytes(out),
                "stderr": clip_bytes(err),
                "durationMs": duration_ms,
            }

    def handle_probe(self, authorization, body):
        ticket = self._bearer(authorization)
        fields = strict_fields(body, {"jobId", "dir", "fileName"})
        job_id = require_job_id(fields["jobId"])
        file_name = fields["fileName"]
        if not isinstance(file_name, str) or len(file_name) > 255 \
                or not SAFE_NAME_RE.match(file_name):
            deny("BAD_REQUEST", 400,
                 "fileName 只能是普通文件名（字母数字与 . _ -，不许带路径）")
        self.tickets.check(ticket, job_id)
        self._require_dir("%s/tmp/probe-%s" % (self.cfg.workspace_root, job_id),
                          fields["dir"])
        self._require_image()
        host_dir = self.map_dir(fields["dir"])
        with self._slot():
            self.tickets.consume(ticket)
            name = "sd-probe-" + secrets.token_hex(6)   # 随机 hex12
            started = time.monotonic()
            # 第一趟：不挂目录，用 python3 量六道墙
            facts_argv = self._sandbox_argv(name=name, wrap=("python3", "-c", FACTS_SCRIPT))
            rc1, out1, err1 = self._run_probe_leg(facts_argv, name)
            facts = parse_json_maybe(out1)
            if not isinstance(facts, dict):
                deny("DOCKER_ERROR", 502,
                     "体检第一趟没有回话（事实脚本的 stdout 不是 JSON）：%s" % clip_bytes(err1))
            # 第二趟：挂会话目录，读后端写的文件、写 answer.txt——目录进得去出得来才算映射成功
            answer_cmd = "cat /work/%s > /work/answer.txt" % file_name
            mount_argv = self._sandbox_argv(name=name, mount_src=host_dir,
                                            wrap=("sh", "-c", answer_cmd))
            rc2, out2, err2 = self._run_probe_leg(mount_argv, name)
            duration_ms = int((time.monotonic() - started) * 1000)
            log("probe job=%s mount=%s exit=%s dur=%dms"
                % (job_id, rc2 == 0, rc2, duration_ms))
            return {
                "ok": True,
                "exitCode": rc2,
                "mountOk": rc2 == 0,
                "mappedDir": host_dir,
                "facts": facts,
                "stdout": clip_bytes(out2),
                "stderr": clip_bytes(err2),
                "durationMs": duration_ms,
            }

    def handle_kill(self, authorization, body):
        ticket = self._bearer(authorization)
        fields = strict_fields(body, {"jobId"})
        job_id = require_job_id(fields["jobId"])
        self.tickets.check(ticket, job_id)
        self.tickets.consume(ticket)
        name = "sd-job-" + job_id   # 只对这个名字动手，别的容器碰不到
        rc, _out, _err = self.docker.run(["docker", "rm", "-f", name],
                                         timeout=DOCKER_CALL_TIMEOUT)
        killed = rc == 0
        log("kill job=%s killed=%s" % (job_id, killed))
        return {"ok": True, "killed": killed}

    # ---- docker 相关的小步骤 ----

    def _docker_version(self):
        # 模板写法是 2026-12-08 在真 Docker 上量出来的（引擎 26.1.4 ＋ 命令行 27.5.1）：docker version 的模板
        # 套在「服务端版本信息」的外面，要写 .Server.Version。写成 {{.ServerVersion}} 单测照样全绿（替身不解析
        # 模板），真机却一律 DOCKER_ERROR——那是 docker info 的字段名（can't evaluate field ServerVersion）。
        rc, out, err = self.docker.run(
            ["docker", "version", "--format", "{{.Server.Version}}"],
            timeout=DOCKER_CALL_TIMEOUT)
        if rc != 0:
            # 只给原因：调用方（后端）会在这句前面自己写「运行代理在，但它那边连不上 Docker：」
            deny("DOCKER_ERROR", 502, "docker version 没成功：%s" % clip_bytes(err))
        return out.strip()

    def _image_present(self):
        rc, _out, _err = self.docker.run(["docker", "image", "inspect", self.cfg.image],
                                         timeout=DOCKER_CALL_TIMEOUT)
        return rc == 0

    def _require_image(self):
        if not self._image_present():
            deny("IMAGE_MISSING", 409,
                 "工具镜像 %s 还没构建：在服务器的 deploy/ 目录执行"
                 " docker compose --profile tools build tools" % self.cfg.image)

    @staticmethod
    def _says_image_missing(tools):
        return any(str(m.get("key")) == "image" for m in tools.get("missing", []))

    def _tool_check(self, image_present, quick=False):
        """工具自检结果，缓存 5 分钟。新鲜的直接给；quick 时过期也不堵（后台刷新、先给旧值）。"""
        now = time.monotonic()
        cached = self._tools_cache
        # 这份缓存是在「镜像还没构建」时量的，而镜像现在已经有了（运维刚构建完）：作废、马上重量。
        # 不作废的话页面最长 5 分钟一边说镜像在、一边说缺件「工具镜像」（12 实测：先起 broker、后建镜像就是这个顺序）。
        if cached is not None and image_present and self._says_image_missing(cached[1]):
            self._tools_cache = None
            cached = None
        if cached is not None and now - cached[0] < TOOL_CHECK_TTL_SECONDS:
            return cached[1]
        if quick:
            if cached is not None:
                return cached[1]
            return {"ready": [], "missing": [], "unchecked": True}
        return self._measure_tools(now, image_present)

    def _measure_tools(self, now, image_present):
        """真跑一趟工具镜像自检（python3 /opt/smartdock/check_tools.py）。
        脚本缺东西时按 W2 口径退出码 1 但 stdout 仍是合法 JSON——所以只看 stdout。"""
        if not image_present:
            result = {"ready": [], "missing": [{
                "key": "image", "label": "工具镜像",
                "impact": "跑脚本的房间起不来：所有脚本任务都会失败。",
            }]}
        else:
            name = "sd-probe-" + secrets.token_hex(6)
            argv = self._sandbox_argv(
                name=name, wrap=("python3", "/opt/smartdock/check_tools.py"))
            rc, out, err = self.docker.run(argv, timeout=TOOL_CHECK_RUN_TIMEOUT)
            data = parse_json_maybe(out)
            items = data.get("items") if isinstance(data, dict) else None
            if not isinstance(items, list):
                deny("DOCKER_ERROR", 502,
                     "工具自检脚本没有回话（stdout 不是 JSON，退出码 %s）：%s"
                     % (rc, clip_bytes(err)))
            result = {
                "ready": [str(i.get("label") or i.get("key"))
                          for i in items if i.get("present")],
                "missing": [{"key": str(i.get("key")),
                             "label": str(i.get("label") or i.get("key")),
                             "impact": str(i.get("impact") or "")}
                            for i in items if not i.get("present")],
            }
        self._tools_cache = (now, result)
        return result

    def _host_facts(self, quick=False):
        """「这台机器」一栏的数，缓存 1 分钟（其中 docker system df 在镜像多的机器上要好几秒，不能上热路径）。"""
        now = time.monotonic()
        cached = self._host_cache
        if cached is not None and now - cached[0] < HOST_TTL_SECONDS:
            return cached[1]
        if quick:
            if cached is not None:
                return cached[1]
            return {"diskFreeBytes": None, "diskTotalBytes": None, "memTotalBytes": None,
                    "cpus": None, "buildCacheReclaimable": None}
        return self._measure_host(now)

    def _measure_host(self, now):
        """「这台机器」一栏的实时数：磁盘看会话文件夹所在的卷，内存 / CPU / 构建缓存看 daemon。"""
        total = free = None
        guess = self._workspace_host_root_guess()
        for candidate in (guess, "/"):
            try:
                usage = disk_usage(candidate)
                total, free = usage.total, usage.free
                break
            except OSError:
                continue
        cpus = mem_total = None
        rc, out, _err = self.docker.run(
            ["docker", "info", "--format", "{{.NCPU}}|{{.MemTotal}}"],
            timeout=DOCKER_CALL_TIMEOUT)
        if rc == 0:
            left, sep, right = out.strip().partition("|")
            if sep:
                try:
                    cpus = int(left)
                    mem_total = int(right)
                except ValueError:
                    pass
        reclaimable = None
        rc, out, _err = self.docker.run(
            ["docker", "system", "df", "--format", "{{json .}}"],
            timeout=30)
        if rc == 0:
            for line in out.splitlines():
                line = line.strip()
                if not line:
                    continue
                try:
                    row = json.loads(line)
                except ValueError:
                    continue
                if str(row.get("Type") or "").lower().startswith("build"):
                    reclaimable = row.get("Reclaimable")
        facts = {"diskFreeBytes": free, "diskTotalBytes": total,
                 "memTotalBytes": mem_total, "cpus": cpus,
                 "buildCacheReclaimable": reclaimable}
        self._host_cache = (now, facts)
        return facts

    # ---- 缓存的量与刷新（启动预热 / 用前探活发现过期 / 定期清场都走这里） ----

    def refresh_caches(self):
        """把过期的自检和宿主机的数重新量一遍；没过期的不动。同一时刻只许一个线程在量。"""
        if not self._refreshing.acquire(blocking=False):
            return
        try:
            now = time.monotonic()
            cached = self._tools_cache
            if cached is None or now - cached[0] >= TOOL_CHECK_TTL_SECONDS:
                try:
                    self._measure_tools(now, self._image_present())
                except (ApiError, OSError, subprocess.SubprocessError) as e:
                    log("工具自检没量成（先留着旧值）：%s" % (getattr(e, "message", None) or repr(e)))
            cached = self._host_cache
            if cached is None or now - cached[0] >= HOST_TTL_SECONDS:
                try:
                    self._measure_host(now)
                except (ApiError, OSError, subprocess.SubprocessError) as e:
                    log("宿主机的数没量成（先留着旧值）：%s" % (getattr(e, "message", None) or repr(e)))
        finally:
            self._refreshing.release()

    def _kick_refresh(self):
        """请后台线程把过期的缓存重新量一遍（最多一个线程，重复请求合并成一次）。"""
        self._refresh_want.set()
        with self._refresh_lock:
            if self._refresh_thread is None or not self._refresh_thread.is_alive():
                self._refresh_thread = threading.Thread(
                    target=self._refresh_loop, name="cache-refresh", daemon=True)
                self._refresh_thread.start()

    def _refresh_loop(self):
        while self._refresh_want.wait():
            self._refresh_want.clear()
            try:
                self.refresh_caches()
            except Exception:
                log("后台刷新出错（下一次再试）：%r" % (sys.exc_info()[1],))

    def warm_up(self):
        """启动预热：后端第一次来探活之前，先把自检和宿主机的数量好。"""
        self._kick_refresh()

    def _workspace_host_root_guess(self):
        """会话文件夹根目录大概率对应的宿主机路径（磁盘余量说这条卷的事）。失败就退回容器内路径。"""
        try:
            cover = self._longest_cover(self.mount_table(), self.cfg.workspace_root)
        except ApiError:
            return self.cfg.workspace_root
        if cover is None:
            return self.cfg.workspace_root
        return self._join_host(*cover)

    # ---- 路径授权与挂载表换算 ----

    def mount_table(self):
        """后端容器的挂载表（docker inspect --format '{{json .Mounts}}'），缓存 30 秒。"""
        now = time.monotonic()
        if self._mount_cache is not None and now - self._mount_cache[0] < MOUNT_TTL_SECONDS:
            return self._mount_cache[1]
        rc, out, err = self.docker.run(
            ["docker", "inspect", "--format", "{{json .Mounts}}",
             self.cfg.source_container],
            timeout=DOCKER_CALL_TIMEOUT)
        if rc != 0:
            deny("DOCKER_ERROR", 502,
                 "查不到后端容器 %s 的挂载表：%s" % (self.cfg.source_container, clip_bytes(err)))
        try:
            table = json.loads(out)
        except ValueError:
            deny("DOCKER_ERROR", 502, "后端容器 %s 的挂载表不是合法 JSON"
                 % self.cfg.source_container)
        if not isinstance(table, list):
            table = []
        self._mount_cache = (now, table)
        return table

    @staticmethod
    def _longest_cover(table, container_dir):
        """挂载表里「Destination 盖住 container_dir 的最长前缀」那条 → (Source, 余下部分)；盖不住 → None。"""
        best = None   # (source, remainder, dest_len)
        for m in table:
            if not isinstance(m, dict):
                continue
            dest = str(m.get("Destination") or "")
            source = str(m.get("Source") or "")
            if not dest or not source:
                continue
            remainder = None
            if dest == "/":
                remainder = container_dir
            elif container_dir == dest:
                remainder = ""
            elif container_dir.startswith(dest if dest.endswith("/") else dest + "/"):
                remainder = container_dir[len(dest):]
            if remainder is None:
                continue
            if best is None or len(dest) > best[2]:
                best = (source, remainder, len(dest))
        if best is None:
            return None
        return best[0], best[1]

    @staticmethod
    def _join_host(source, remainder):
        if not remainder:
            return source or "/"
        return source.rstrip("/") + remainder

    def map_dir(self, container_dir):
        cover = self._longest_cover(self.mount_table(), container_dir)
        if cover is None:
            root = self.cfg.workspace_root
            deny("PATH_UNMAPPED", 409,
                 "后端容器的 %s 不在任何挂载上：容器一重建文件就丢，运行代理也没法把它挂进"
                 "小房间。请给后端容器的 %s（或 %s）挂一个卷"
                 % (root, posixpath.dirname(root) or "/", root))
        host = self._join_host(*cover)
        # --mount 的参数是逗号分隔的几段：宿主机路径里带逗号会被 Docker 拆成别的选项——这种路径不收
        if any(c in host for c in ",\n\r\x00"):
            deny("PATH_UNMAPPED", 409,
                 "会话文件夹在宿主机上的路径里有运行代理没法挂的字符（逗号 / 换行）：%r" % host)
        return host

    def _require_dir(self, expected, value):
        """dir 必须恰好等于 <根>/tmp/exec-<jobId>（跑）或 <根>/tmp/probe-<jobId>（体检）。
        自由路径一律不收：带 ..、出根目录、指向别的会话目录、任务号对不上 → PATH_FORBIDDEN。"""
        if isinstance(value, str) and value == expected:
            return value
        if not isinstance(value, str):
            deny("BAD_REQUEST", 400, "dir 必须是字符串")
        parts = value.split("/")
        if ".." in parts:
            why = "路径里有 .."
        elif value != self.cfg.workspace_root \
                and not value.startswith(self.cfg.workspace_root + "/"):
            why = "路径不在会话文件夹根目录（%s）之内" % self.cfg.workspace_root
        elif "/s/" in value:
            why = "路径指向别的会话目录"
        else:
            why = "这个接口只认 %s" % expected
        deny("PATH_FORBIDDEN", 403, why + "；自由路径一律不收")

    # ---- 加固 argv 与小房间 ----

    def _sandbox_argv(self, name, wrap, mount_src=None):
        """3.2 节那段加固参数 + 一条内存硬上限，逐字一致；subprocess 拿到的永远是列表，没有 shell 拼串。"""
        argv = [
            "docker", "run", "--rm", "--name", name,
            "--label", "smartdock.sandbox=1", "--label", "smartdock.broker=1",
            "--network", "none", "--user", "65534:65534",
            "--memory", str(self.cfg.memory),
            # 只写 --memory 时 Docker 默认还给等量的交换分区（768 MB 的房间实际能用 1536 MB，还把宿主机往交换分区里挤）。
            # --memory-swap 与 --memory 相等 = 一点交换分区都不给，超了当场被杀（主审 2026-12-08 在 12 上实测：
            # 加这一条之前申请 1200 MB 的脚本退出码 0，加上之后 137）。
            "--memory-swap", str(self.cfg.memory),
            "--cpus", str(self.cfg.cpus),
            "--pids-limit", str(self.cfg.pids),
            "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--read-only",
            "--tmpfs", "/tmp:size=64m,mode=1777,noexec", "--env", "HOME=/tmp",
        ]
        if mount_src is not None:
            argv += ["--mount", "type=bind,src=%s,dst=/work" % mount_src,
                     "--workdir", "/work"]
        return argv + [self.cfg.image] + list(wrap)

    def _run_probe_leg(self, argv, name):
        try:
            return self.docker.run(argv, timeout=PROBE_LEG_TIMEOUT_SECONDS)
        except subprocess.TimeoutExpired:
            self._rm_force(name)
            deny("DOCKER_ERROR", 502,
                 "体检小房间 %d 秒内没跑完，已强拆" % PROBE_LEG_TIMEOUT_SECONDS)

    def _rm_force(self, name):
        try:
            self.docker.run(["docker", "rm", "-f", name], timeout=DOCKER_CALL_TIMEOUT)
        except Exception:
            log("强拆 %s 失败（定期清场会兜底）：%r" % (name, sys.exc_info()[1]))

    # ---- 回收：启动清场 + 每 60 秒拆超时沙箱 ----

    def startup_sweep(self):
        """启动清场：带 smartdock.broker=1 标签的容器都是上次进程留下的孤儿，一律删。"""
        rc, out, err = self.docker.run(
            ["docker", "ps", "-a", "--filter", "label=smartdock.broker=1",
             "--format", "{{.Names}}"],
            timeout=DOCKER_CALL_TIMEOUT)
        if rc != 0:
            log("启动清场失败（docker ps）：%s" % clip_bytes(err))
            return []
        removed = []
        for name in [n.strip() for n in out.splitlines() if n.strip()]:
            rc2, _o, _e = self.docker.run(["docker", "rm", "-f", name],
                                          timeout=DOCKER_CALL_TIMEOUT)
            if rc2 == 0:
                removed.append(name)
        if removed:
            log("启动清场：删掉 %d 个上一次留下的容器（%s）" % (len(removed), "、".join(removed)))
        return removed

    def sweep_old_sandboxes(self, max_age_seconds=SANDBOX_MAX_AGE_SECONDS):
        """定期清场：带 smartdock.sandbox=1 标签、起了超过 15 分钟的容器删掉，年轻的留着。"""
        rc, out, err = self.docker.run(
            ["docker", "ps", "--filter", "label=smartdock.sandbox=1",
             "--format", "{{.ID}}"],
            timeout=DOCKER_CALL_TIMEOUT)
        if rc != 0:
            log("定期清场失败（docker ps）：%s" % clip_bytes(err))
            return []
        cutoff = time.time() - max_age_seconds
        removed = []
        for cid in [c.strip() for c in out.splitlines() if c.strip()]:
            rc2, out2, _e = self.docker.run(
                ["docker", "inspect", "--format", "{{.Name}}|{{.State.StartedAt}}", cid],
                timeout=DOCKER_CALL_TIMEOUT)
            if rc2 != 0:
                continue   # 已经没了就不用管
            name, _sep, started_at = out2.strip().partition("|")
            started = parse_rfc3339_utc(started_at)
            if started is None or started >= cutoff:
                continue   # 起始时间读不懂或还年轻：不动
            name = name.lstrip("/") or cid
            rc3, _o, _e = self.docker.run(["docker", "rm", "-f", name],
                                          timeout=DOCKER_CALL_TIMEOUT)
            if rc3 == 0:
                removed.append(name)
        if removed:
            log("定期清场：拆掉 %d 个起了超过 15 分钟的沙箱（%s）" % (len(removed), "、".join(removed)))
        return removed

    def start_reaper(self):
        thread = threading.Thread(target=self._reaper_loop,
                                  name="sandbox-reaper", daemon=True)
        thread.start()
        return thread

    def _reaper_loop(self):
        while not self._stop.wait(SWEEP_INTERVAL_SECONDS):
            try:
                self.sweep_old_sandboxes()
            except Exception:
                log("定期清场出错（下一轮再试）：%r" % (sys.exc_info()[1],))
            # 宿主机的数缓存 1 分钟：跟着清场的节拍在后台换一批，用前探活来取时一直是热的
            self._kick_refresh()


def _wants_quick(query):
    """?quick=1（或 true）：用前探活那一路——只敲快命令、其余给缓存，不等慢调用。"""
    for part in (query or "").split("&"):
        key, _sep, value = part.partition("=")
        if key == "quick" and value in ("1", "true", "yes"):
            return True
    return False


def make_handler(broker_obj):
    """HTTP 壳层：一个分发 + 统一的错误回包。协议逻辑全在 Broker，这里不掺业务。"""

    class Handler(BaseHTTPRequestHandler):
        server_version = VERSION
        timeout = HTTP_TIMEOUT   # 半开的连接 30 秒后由标准库自己断开，不占着线程

        def do_GET(self):
            self._dispatch("GET")

        def do_POST(self):
            self._dispatch("POST")

        def _dispatch(self, method):
            try:
                payload, status = self._route(method)
            except ApiError as e:
                self._send({"ok": False, "error": e.code, "message": e.message}, e.status)
            except Exception:
                log("内部错误：%r" % (sys.exc_info()[1],))
                self._send({"ok": False, "error": "INTERNAL", "message": "broker 内部错误"}, 500)
            else:
                self._send(payload, status)

        def _route(self, method):
            path, _sep, query = self.path.partition("?")
            authorization = self.headers.get("Authorization", "")
            if method == "GET" and path == "/v1/health":
                return broker_obj.handle_health(), 200
            if method == "GET" and path == "/v1/ping":
                return broker_obj.handle_ping(authorization, quick=_wants_quick(query)), 200
            if method == "POST" and path == "/v1/ticket":
                return broker_obj.handle_ticket(authorization, self._read_json()), 200
            if method == "POST" and path == "/v1/probe":
                return broker_obj.handle_probe(authorization, self._read_json()), 200
            if method == "POST" and path == "/v1/run":
                return broker_obj.handle_run(authorization, self._read_json()), 200
            if method == "POST" and path == "/v1/kill":
                return broker_obj.handle_kill(authorization, self._read_json()), 200
            deny("NOT_FOUND", 404, "没有这个接口")

        def _read_json(self):
            try:
                length = int(self.headers.get("Content-Length") or 0)
            except ValueError:
                length = 0
            if length <= 0:
                deny("BAD_REQUEST", 400, "请求体为空或没有 Content-Length")
            if length > MAX_BODY:
                deny("BAD_REQUEST", 400, "请求体超过 256 KB，拒绝")
            raw = self.rfile.read(length)
            try:
                return json.loads(raw.decode("utf-8"))
            except (ValueError, UnicodeDecodeError):
                deny("BAD_REQUEST", 400, "请求体不是合法 JSON")

        def _send(self, payload, status):
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            self.close_connection = True   # 一问一答就断：内部服务，别留长连接的麻烦
            self.send_response(status)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(data)))
            self.send_header("Connection", "close")
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, fmt, *args):
            pass   # 访问日志静音：请求头里可能有票据，不能让它落盘

    return Handler


def main():
    cfg = Config.from_env()
    problems = startup_problems(cfg)
    if problems:
        for p in problems:
            log(p)
        sys.exit(2)
    broker_obj = Broker(cfg)
    removed = []
    try:
        removed = broker_obj.startup_sweep()
    except Exception:
        log("启动清场出错（先接着起服务，docker 状态由 /v1/ping 如实上报）：%r"
            % (sys.exc_info()[1],))
    broker_obj.start_reaper()
    broker_obj.warm_up()
    httpd = ThreadingHTTPServer(("0.0.0.0", cfg.port), make_handler(broker_obj))
    log("listening on 0.0.0.0:%d image=%s workspace=%s source=%s maxJobs=%d%s"
        % (cfg.port, cfg.image, cfg.workspace_root, cfg.source_container, cfg.max_jobs,
           ("；启动清场删了 %d 个旧容器" % len(removed)) if removed else ""))
    try:
        httpd.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
