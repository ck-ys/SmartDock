#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""工具镜像自检：逐项检查 13 个工具在不在，只打印一行 JSON。

镜像里跑：python3 /opt/smartdock/check_tools.py
（broker 的 /v1/ping 也用它做自检，结果缓存 5 分钟。）

输出一行 JSON：{"ok":true/false,"items":[{key,label,present,version,impact},...]}
- 任何一项查不到都不许抛异常：标 present:false、整体 ok:false、退出码 1；
- version 查不到就填 null（不算缺件，present 才算）；
- 缺了会怎样（impact）是给人看的人话，broker 拿去填缺件卡。

13 个条目之外，还逐条查「助手能用的命令」名单（whitelist.txt，构建时一起拷进镜像）在不在：
工具说明告诉模型这些命令能用，镜像里却缺一条，它一用就失败——2026-12-08 主审在真镜像上量到
node / file / column 三条就这么缺着，而 13 个条目全绿。缺的命令各报一个条目（key 以 cmd- 开头）；
在的不列，所以镜像齐全时输出还是那 13 个条目。

条目与 impact 文案按施工计划 4.2 节第 2 条逐字写（libreoffice / cjk-fonts 两条为计划原文）。
"""

from __future__ import annotations

import glob
import importlib
import importlib.metadata
import json
import os
import platform
import shutil
import subprocess
import sys

# 命令名单文件（Dockerfile 里 COPY 进镜像）。换位置只为了测试：跑自检前设环境变量指到别的文件。
WHITELIST_FILE = os.environ.get("SMARTDOCK_COMMAND_WHITELIST", "/opt/smartdock/whitelist.txt")

# 白名单里有、镜像里没有的命令：缺了会怎样（给管理页缺件卡的人话）
COMMAND_MISSING_IMPACT = (
    "工具说明告诉助手「这个命令能用」，但工具镜像里没装——脚本里一用就失败。"
    "在服务器的 deploy/ 目录执行 docker compose --profile tools build tools 重新构建就有了。"
)

# 条目表：key / label（逐字照计划） / impact（缺了会怎样）
ITEMS = [
    ("python", "Python 3.12", "没有它任何脚本都跑不了（镜像已损坏）。"),
    ("pandas", "pandas", "表格合并、清洗、分块统计类任务会失败。"),
    ("openpyxl", "openpyxl", "xlsx 表格读写会失败。"),
    ("python-docx", "python-docx", "Word（docx）文档读写会失败。"),
    ("python-pptx", "python-pptx", "PPT（pptx）读写会失败。"),
    ("libreoffice", "LibreOffice", "docx / xlsx / pptx 转 PDF 会失败。"),
    ("cjk-fonts", "中文字体（Noto Sans CJK）", "转出来的 PDF 里中文会变成方块。"),
    ("pandoc", "pandoc", "Markdown / HTML / docx 等格式互转会失败。"),
    ("poppler", "poppler（pdftotext）", "PDF 抽文本、查页数会失败。"),
    ("jq", "jq", "命令行处理 JSON 会失败。"),
    ("git", "git", "git 版本管理相关任务会失败。"),
    ("zip", "zip", "压缩包做不出来（命令行方式；python 的 zipfile 不受影响）。"),
    ("unzip", "unzip", "压缩包解不开（命令行方式；python 的 zipfile 不受影响）。"),
]


def _mod_version(module_name: str, dist_name: str):
    """Python 库：import 拿版本；import 失败或缺版本属性时回退元数据；再不行就 None。"""
    try:
        mod = importlib.import_module(module_name)
        for attr in ("__version__", "version"):
            value = getattr(mod, attr, None)
            if isinstance(value, str) and value.strip():
                return value.strip()
        return importlib.metadata.version(dist_name)
    except Exception:
        return None


def _cmd_present_and_version(exe_name: str, version_args):
    """命令行工具：which 找到才算在；能打出 --version 就取第一行当版本。"""
    exe = shutil.which(exe_name)
    if not exe:
        return False, None
    try:
        proc = subprocess.run(
            [exe, *version_args], capture_output=True, text=True, timeout=30
        )
        first_line = ((proc.stdout or "") + (proc.stderr or "")).strip().splitlines()
        version = first_line[0].strip() if first_line else None
        return True, version or None
    except Exception:
        return True, None  # 找得到就算在，版本打不出来不算缺


def _cjk_fonts_present_and_version():
    """中文字体：直接找字体文件（不依赖 fontconfig——slim 镜像按 --no-install-recommends 装时可能没有它）。"""
    patterns = []
    for base in ("/usr/share/fonts", "/usr/local/share/fonts"):
        patterns.append(f"{base}/**/*Noto*CJK*")
        patterns.append(f"{base}/**/*CJK*")
    for pattern in patterns:
        try:
            hits = glob.glob(pattern, recursive=True)
        except Exception:
            hits = []
        if hits:
            return True, None
    return False, None


def check_one(key: str):
    """单项检查，永不抛异常。返回 (present, version)。"""
    try:
        if key == "python":
            return True, platform.python_version()
        for key_of_mod, module_name, dist_name in (
            ("pandas", "pandas", "pandas"),
            ("openpyxl", "openpyxl", "openpyxl"),
            ("python-docx", "docx", "python-docx"),
            ("python-pptx", "pptx", "python-pptx"),
        ):
            if key == key_of_mod:
                version = _mod_version(module_name, dist_name)
                return (version is not None, version)
        if key == "libreoffice":
            return _cmd_present_and_version("soffice", ["--version"])
        if key == "cjk-fonts":
            return _cjk_fonts_present_and_version()
        if key == "pandoc":
            return _cmd_present_and_version("pandoc", ["--version"])
        if key == "poppler":
            return _cmd_present_and_version("pdftotext", ["-v"])
        if key == "jq":
            return _cmd_present_and_version("jq", ["--version"])
        if key == "git":
            return _cmd_present_and_version("git", ["--version"])
        if key == "zip":
            return _cmd_present_and_version("zip", ["-v"])
        if key == "unzip":
            return _cmd_present_and_version("unzip", ["-v"])
    except Exception:
        pass
    return False, None


def load_whitelist(path=None):
    """读命令名单：一行一条，# 开头是注释，空行跳过。文件不存在回 None（比如在本机开发目录里跑，不是在镜像里）。"""
    target = path or WHITELIST_FILE
    with open(target, encoding="utf-8") as handle:
        names = []
        for line in handle:
            name = line.strip()
            if name and not name.startswith("#"):
                names.append(name)
        return names


def missing_whitelist_commands(path=None):
    """名单里、这个环境里找不到的命令（按名单顺序）。

    名单文件不存在、读不了，都回空——这份名单查不了不算「工具缺件」（自检不许因此抛异常或误报）。
    真缺命令时每一项都要报出来，所以逐条查、不因某一条出错就整份放弃。
    """
    try:
        names = load_whitelist(path)
    except (OSError, UnicodeDecodeError):
        return []
    missing = []
    for name in names or []:
        try:
            found = shutil.which(name) is not None
        except Exception:
            found = False
        if not found:
            missing.append(name)
    return missing


def main() -> int:
    items = []
    ok = True
    for key, label, impact in ITEMS:
        present, version = check_one(key)
        if not present:
            ok = False
        items.append(
            {"key": key, "label": label, "present": present,
             "version": version, "impact": impact}
        )
    # 「能用的命令」名单：缺一条报一条（在的不占条目）。名单文件不在（没拷进镜像 / 本机开发）＝没查到缺的
    for name in missing_whitelist_commands():
        ok = False
        items.append(
            {"key": "cmd-" + name, "label": "命令 " + name, "present": False,
             "version": None, "impact": COMMAND_MISSING_IMPACT}
        )
    report = {"ok": ok, "items": items}
    sys.stdout.reconfigure(encoding="utf-8")
    print(json.dumps(report, ensure_ascii=False))
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
