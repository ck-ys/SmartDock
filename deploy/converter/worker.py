#!/usr/bin/env python3
"""SmartDock 文档转换工人（Docker 转换运行时设计页第一期，2026-12-06）。

一个容器同一时刻只做一件转换：向后端长轮询领活（25 秒），领到就下载原文件、
在临时目录里用 LibreOffice 无头转成 PDF，再交回后端；做完清掉临时目录，接着领下一件。
连续做满 JOBS_PER_LIFE 件就退出，让 compose 重新拉起一个干净的容器（设计页 §07）。

安全边界（设计页 §08）由 compose 保证：断网、非 root（UID 10001）、只读根文件系统、
/tmp 用 tmpfs、去能力、禁提权、限内存 / CPU / 进程数。工人自己再做三道文件检查：
后缀白名单、单件 ≤50 MB、zip 炸弹比例 / 条目数 / 页数。

与后端之间只走 HTTP：任务号、状态、心跳。没有登录态，靠 X-Converter-Token 自证。
五条接口与后端 AssistantConversionInternalController 一一对应（见 PATHS），
tests/test_protocol_guard.py 会拿控制器源码逐条对账——改了一边另一边没跟上，测试就红。

单元测试：tests/（cd deploy/converter && python -m unittest discover -s tests -v）。
"""
import os
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import threading
import time
import zipfile

import requests

BACKEND = os.environ.get("BACKEND_URL", "http://backend:8080").rstrip("/")
TOKEN = os.environ.get("SMARTDOCK_CONVERTER_TOKEN", "").strip()
WORKER_ID = os.environ.get("CONVERTER_WORKER_ID", "").strip() or socket.gethostname()
VERSION = "smartdock-converter/1.1"
JOBS_PER_LIFE = int(os.environ.get("CONVERTER_JOBS_PER_LIFE", "20"))
MAX_SOURCE = 50 * 1024 * 1024
MAX_OUTPUT = 200 * 1024 * 1024
MAX_PAGES = 300
MAX_ZIP_ENTRIES = 5000                 # pptx 里压缩条目数上限
MAX_UNCOMPRESSED = 500 * 1024 * 1024   # pptx 解压后总字节数上限
CONVERT_TIMEOUT = 180
CLAIM_TIMEOUT = 40
# 镜像里 /tmp 是 tmpfs；单测把它指到临时目录（本机 Windows 没有 /tmp）
TMP_DIR = os.environ.get("CONVERTER_TMP_DIR", "/tmp")

# 与后端 AssistantConversionInternalController 一一对应；%s 处填任务号
PATHS = {
    "claim": "/assistant/conversion/internal/claim",
    "heartbeat": "/assistant/conversion/internal/heartbeat",
    "source": "/assistant/conversion/internal/%s/source",
    "complete": "/assistant/conversion/internal/%s/complete",
    "fail": "/assistant/conversion/internal/%s/fail",
}

HEADERS = {"X-Converter-Token": TOKEN}

_state = {"status": "IDLE", "task": None, "leaseId": None, "done": 0, "message": ""}
_stop = threading.Event()


def log(msg):
    print(f"[{WORKER_ID}] {msg}", flush=True)


def rss_mb():
    try:
        with open("/proc/self/status", encoding="ascii") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    return int(line.split()[1]) // 1024
    except OSError:
        pass
    return 0


def cpu_percent():
    """两次采样之间的进程 CPU 百分比（单核口径）。"""
    try:
        with open("/proc/self/stat", encoding="ascii") as f:
            parts = f.read().split()
        ticks = int(parts[13]) + int(parts[14])
        hz = os.sysconf("SC_CLK_TCK")
        now = time.monotonic()
        key = "_last_cpu"
        prev = getattr(cpu_percent, key, None)
        setattr(cpu_percent, key, (ticks, now))
        if prev is None or now <= prev[1]:
            return 0
        pct = (ticks - prev[0]) / hz / (now - prev[1]) * 100.0
        return max(0, min(100, int(pct)))
    except (OSError, ValueError, IndexError):
        return 0


def heartbeat_payload():
    """每 10 秒发给后端的一包：后端拿它判断工人在线、给手上的任务续租。"""
    # 心跳与主循环并发，任务号和本次认领编号必须取自同一份状态。
    state = _state.copy()
    return {
        "workerId": WORKER_ID,
        "status": state["status"],
        "currentTaskId": state["task"],
        "leaseId": state["leaseId"],
        "memUsedMb": rss_mb(),
        "cpuPercent": cpu_percent(),
        "doneToday": state["done"],
        "version": VERSION,
        "message": state["message"][:500],
    }


def heartbeat_loop():
    while not _stop.is_set():
        try:
            requests.post(BACKEND + PATHS["heartbeat"],
                          json=heartbeat_payload(), headers=HEADERS, timeout=10)
        except requests.RequestException as e:
            log(f"心跳失败：{e}")
        _stop.wait(10)


def claim():
    try:
        r = requests.get(BACKEND + PATHS["claim"],
                         params={"workerId": WORKER_ID, "wait": 25, "leaseAware": "true"},
                         headers=HEADERS, timeout=CLAIM_TIMEOUT)
        if r.status_code == 401:
            log("令牌不对或后端没有配置转换令牌，退出（检查 SMARTDOCK_CONVERTER_TOKEN）")
            sys.exit(3)
        r.raise_for_status()
        return (r.json() or {}).get("task")
    except (requests.RequestException, ValueError) as e:
        log(f"领活失败：{e}")
        time.sleep(3)
        return None


def check_source(name, path):
    if not name.lower().endswith((".ppt", ".pptx")):
        raise ValueError("只支持 PPT / PPTX")
    size = os.path.getsize(path)
    if size > MAX_SOURCE:
        raise ValueError(f"文件太大：{size // (1024 * 1024)} MB，上限 50 MB")
    if name.lower().endswith(".pptx"):
        try:
            with zipfile.ZipFile(path) as z:
                infos = z.infolist()
                if len(infos) > MAX_ZIP_ENTRIES:
                    raise ValueError("压缩包里的条目太多，拒绝转换")
                total = sum(i.file_size for i in infos)
                if total > MAX_UNCOMPRESSED:
                    raise ValueError("解压后超过 500 MB，拒绝转换")
                for i in infos:
                    if i.file_size > 10 * 1024 * 1024 and i.compress_size > 0 \
                            and i.file_size / i.compress_size > 100:
                        raise ValueError("疑似压缩炸弹，拒绝转换")
                with z.open("ppt/presentation.xml") as f:
                    xml = f.read()
                pages = xml.count(b"<p:sldId ")
                if pages > MAX_PAGES:
                    raise ValueError(f"页数 {pages} 超过上限 {MAX_PAGES}")
        except (zipfile.BadZipFile, KeyError) as e:
            raise ValueError("这个 PPTX 打不开（不是有效的 PPTX）") from e


def _task_params(lease_id):
    # 先升级工人时，旧后端还没有返回 leaseId，保持原查询参数。
    params = {"workerId": WORKER_ID}
    if lease_id:
        params["leaseId"] = lease_id
    return params


def download_source(task_id, dest, lease_id=None):
    url = BACKEND + PATHS["source"] % task_id
    with requests.get(url, params=_task_params(lease_id), headers=HEADERS,
                      stream=True, timeout=60) as r:
        r.raise_for_status()
        written = 0
        with open(dest, "wb") as f:
            for chunk in r.iter_content(1024 * 1024):
                if chunk:
                    written += len(chunk)
                    if written > MAX_SOURCE:
                        raise ValueError("下载超过 50 MB，中止")
                    f.write(chunk)
        return written


def _kill_tree(proc):
    """整组杀：soffice 是壳脚本，只杀壳会留下 soffice.bin 一直占着 CPU（非 POSIX 退回单进程）。"""
    if not hasattr(os, "killpg"):
        proc.kill()
        return
    try:
        os.killpg(os.getpgid(proc.pid), signal.SIGKILL)
    except (ProcessLookupError, PermissionError):
        proc.kill()


def _run_soffice(cmd, timeout, err_path):
    """跑 soffice 到结束，返回 (退出码, 错误输出末尾 300 字)。

    超时或收到退出信号就整组杀掉再抛 ValueError。错误输出写文件而不是管道：
    一边轮询一边不读管道，输出一多就会把 soffice 堵死。
    """
    with open(err_path, "w", encoding="utf-8", errors="replace") as err:
        proc = subprocess.Popen(cmd, stdout=subprocess.DEVNULL, stderr=err,
                                start_new_session=True)
        deadline = time.monotonic() + timeout
        while proc.poll() is None:
            if _stop.is_set():
                _kill_tree(proc)
                proc.wait()
                raise ValueError("工人收到退出信号，转换中止（租约到期后自动重排）")
            if time.monotonic() >= deadline:
                _kill_tree(proc)
                proc.wait()
                raise ValueError(f"转换超过 {int(timeout)} 秒，已终止")
            time.sleep(0.25)
    with open(err_path, encoding="utf-8", errors="replace") as f:
        return proc.returncode, f.read()[-300:]


def convert(src, outdir):
    env = dict(os.environ)
    env["HOME"] = TMP_DIR
    profile = tempfile.mkdtemp(prefix="lo-profile-", dir=TMP_DIR)
    cmd = [
        "soffice", "--headless", "--norestore", "--invisible", "--nolockcheck",
        "--nodefault", "--nofirststartwizard",
        "-env:UserInstallation=file://" + profile,
        "--convert-to", "pdf:impress_pdf_Export",
        "--outdir", outdir, src,
    ]
    try:
        returncode, tail = _run_soffice(cmd, CONVERT_TIMEOUT, os.path.join(profile, "soffice.err"))
    finally:
        shutil.rmtree(profile, ignore_errors=True)
    if returncode != 0:
        raise ValueError("LibreOffice 转换失败：" + tail)
    name = os.path.splitext(os.path.basename(src))[0] + ".pdf"
    out = os.path.join(outdir, name)
    if not os.path.isfile(out) or os.path.getsize(out) == 0:
        raise ValueError("LibreOffice 没有产出 PDF")
    if os.path.getsize(out) > MAX_OUTPUT:
        raise ValueError("转换结果超过 200 MB，已拒绝")
    return out


def report_fail(task_id, code, message, lease_id=None):
    try:
        requests.post(BACKEND + PATHS["fail"] % task_id,
                      json={"workerId": WORKER_ID, "leaseId": lease_id, "code": code, "message": message[:1000]},
                      headers=HEADERS, timeout=15)
    except requests.RequestException as e:
        log(f"回报失败也失败（租约到期会重排）：{e}")


def report_done(task_id, pdf_path, lease_id=None):
    name = os.path.basename(pdf_path)
    with open(pdf_path, "rb") as f:
        r = requests.post(BACKEND + PATHS["complete"] % task_id,
                          params=_task_params(lease_id),
                          files={"file": (name, f, "application/pdf")},
                          headers=HEADERS, timeout=180)
    r.raise_for_status()
    return (r.json() or {}).get("status", "")


def process(task):
    task_id = task["taskId"]
    lease_id = task.get("leaseId")
    _state.update(status="BUSY", task=task_id, leaseId=lease_id, message=task.get("sourceName", ""))
    work = tempfile.mkdtemp(prefix="conv-", dir=TMP_DIR)
    try:
        # 只取文件名：任务单里的名字带路径也写不进临时目录外面
        name = os.path.basename(task.get("sourceName") or ("task-%s.pptx" % task_id))
        if not name.lower().endswith((".ppt", ".pptx")):
            raise ValueError("只支持 PPT / PPTX")
        if int(task.get("sourceBytes") or 0) > MAX_SOURCE:
            raise ValueError("文件太大：上限 50 MB")
        src = os.path.join(work, name)
        got = download_source(task_id, src, lease_id)
        if got != task.get("sourceBytes"):
            raise ValueError("下载字节数与任务单不一致（可能文件被改过），已放弃")
        check_source(task.get("sourceName", ""), src)
        pdf = convert(src, work)
        status = report_done(task_id, pdf, lease_id)
        _state["done"] += 1
        log(f"完成 {task_id} -> {status}（{os.path.getsize(pdf)} 字节）")
    except ValueError as e:
        log(f"失败 {task_id}：{e}")
        report_fail(task_id, "CONVERT", str(e), lease_id)
    except requests.RequestException as e:
        log(f"交回失败 {task_id}（租约到期会重排）：{e}")
    finally:
        shutil.rmtree(work, ignore_errors=True)
        _state.update(status="IDLE", task=None, leaseId=None, message="")


def work_loop():
    """领活 → 做活，直到收到退出信号或做满 JOBS_PER_LIFE 件。"""
    while not _stop.is_set():
        if JOBS_PER_LIFE > 0 and _state["done"] >= JOBS_PER_LIFE:
            log(f"做满 {JOBS_PER_LIFE} 件，退出让 compose 重启一个干净容器")
            break
        task = claim()
        if task:
            process(task)
    _stop.set()


def main():
    if not TOKEN:
        log("没有 SMARTDOCK_CONVERTER_TOKEN，退出")
        sys.exit(2)
    log(f"启动：backend={BACKEND} jobs_per_life={JOBS_PER_LIFE}")
    threading.Thread(target=heartbeat_loop, daemon=True).start()
    try:
        work_loop()
    finally:
        _stop.set()
        time.sleep(1)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, lambda *_: _stop.set())
    main()
