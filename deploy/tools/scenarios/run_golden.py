#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""黄金场景跑批：逐条执行 s04–s10 七条场景，每条 = 造输入(make) → 参考解法(solve) → 校验(verify) → 清场。

镜像里跑：python3 /opt/smartdock/scenarios/run_golden.py（/work 是工作目录）。
场景工作根取环境变量 GOLDEN_ROOT（默认 /work/golden）；跑完每条的产物留在 GOLDEN_ROOT/out/<场景>/。

最后只打印一行 JSON 报告（broker / 验收脚本解析它）：
  {"total":7,"passed":n,"failed":m,"items":[{"id","name","passed","rows","durationMs","detail"[,"maxRssMb"]},...]}
行数、耗时都是真跑出来的；rows 是各场景「主要数量」的口径（合并行数/页数/清洗行数/统计行数/图数/表行/文件数），
失败时 rows=null。maxRssMb 只在解法的统计行里报了峰值内存的场景才有（s07）。退出码：failed>0 → 1。

失败现场不清（留在 GOLDEN_ROOT/work/<id>/），便于上服务器排查；成功条目清场，只留产物。
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

SCENARIOS = [
    ("s04_merge_xlsx", "三个 xlsx 合并成一张"),
    ("s05_docx_to_pdf", "docx 转 PDF 且中文正常"),
    ("s06_clean_csv", "CSV 清洗去重"),
    ("s07_chunk_aggregate", "大表切块统计"),
    ("s08_swap_pptx_image", "pptx 换一张图"),
    ("s09_docx_table_to_xlsx", "文档里抽表格落到 xlsx"),
    ("s10_rename_zip", "批量改名并打包 zip"),
]
STEP_TIMEOUT_SECONDS = 300   # 单步（make/solve/verify）超时；s07 全量校验在慢机器上也富余
SCENARIOS_BASE = Path(__file__).resolve().parent   # 场景脚本本体所在目录（镜像里 = /opt/smartdock/scenarios）


def run_step(script: Path, root: Path) -> tuple[int, str, str]:
    env = dict(os.environ)
    env.setdefault("PYTHONIOENCODING", "utf-8")
    env.setdefault("PYTHONUTF8", "1")
    proc = subprocess.run(
        [sys.executable, str(script), str(root)],
        capture_output=True, text=True, encoding="utf-8",
        errors="replace", timeout=STEP_TIMEOUT_SECONDS, env=env,
    )
    return proc.returncode, proc.stdout or "", proc.stderr or ""


def last_json_line(stdout: str) -> dict | None:
    """取 stdout 里最后一行能解析成 JSON 且是对象的内容（solve/verify 的统计行）。"""
    for line in reversed(stdout.strip().splitlines()):
        line = line.strip()
        if not line.startswith("{"):
            continue
        try:
            parsed = json.loads(line)
        except ValueError:
            continue
        if isinstance(parsed, dict):
            return parsed
    return None


def tail(text: str, limit: int = 400) -> str:
    text = (text or "").strip().replace("\n", " ⏎ ")
    return text[-limit:]


def run_scenario(sid: str, name: str, base: Path, out_root: Path) -> dict:
    started = time.monotonic()
    root = base / sid
    if root.exists():
        shutil.rmtree(root)
    (root / "out").mkdir(parents=True, exist_ok=True)

    solve_out = ""
    for step in ("make.py", "solve.py", "verify.py"):
        code, stdout, stderr = run_step(SCENARIOS_BASE / sid / step, root)
        if step == "solve.py":
            solve_out = stdout
        if code != 0:
            duration_ms = int((time.monotonic() - started) * 1000)
            detail = (f"{step} 退出码 {code}：{tail(stderr) or tail(stdout)}；"
                      f"失败现场保留在 {root}")
            return {"id": sid, "name": name, "passed": False,
                    "rows": None, "durationMs": duration_ms, "detail": detail}

    # 产物搬进规范位置 GOLDEN_ROOT/out/<场景>/，然后清场
    final_out = out_root / sid
    if final_out.exists():
        shutil.rmtree(final_out)
    shutil.move(str(root / "out"), str(final_out))
    shutil.rmtree(root, ignore_errors=True)

    verified = last_json_line(stdout)
    rows = verified.get("rows") if verified else None
    note = (verified or {}).get("note") or tail(stdout) or "make/solve/verify 三步退出码全 0"
    duration_ms = int((time.monotonic() - started) * 1000)
    item = {"id": sid, "name": name, "passed": True,
            "rows": rows, "durationMs": duration_ms, "detail": note}
    # 解法在统计行里报了自己的峰值内存（s07：maxRssMb，MB）就原样带进报告——README 对 s07 的承诺靠这几行兑现；
    # 别的场景不报，就不多出这个键（主审 2026-12-08 在 12 上跑七条时抓到：说明写了、报告里没有）
    peak = last_json_line(solve_out)
    peak = peak.get("maxRssMb") if peak else None
    if isinstance(peak, (int, float)) and not isinstance(peak, bool):
        item["maxRssMb"] = peak
    return item


def main() -> int:
    sys.stdout.reconfigure(encoding="utf-8")
    golden_root = Path(os.environ.get("GOLDEN_ROOT", "/work/golden"))
    out_root = golden_root / "out"
    out_root.mkdir(parents=True, exist_ok=True)

    items = [run_scenario(sid, name, golden_root / "work", out_root)
             for sid, name in SCENARIOS]
    passed = sum(1 for item in items if item["passed"])
    report = {"total": len(items), "passed": passed,
              "failed": len(items) - passed, "items": items}
    print(json.dumps(report, ensure_ascii=False))
    return 1 if report["failed"] else 0


if __name__ == "__main__":
    sys.exit(main())
