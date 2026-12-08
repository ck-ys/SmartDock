# -*- coding: utf-8 -*-
"""「助手能用的命令」白名单 ↔ 工具镜像：两边必须对得上（主审加修，2026-12-08）。

为什么要有这个文件：后端命令白名单（CommandScreening.java）告诉模型「这些命令能用」，
工具镜像（Dockerfile）负责真的装上。两边各写各的，没有任何东西盯着——主审在真基底镜像上逐条量：
41 条命令里基底自带 29 条，其余 12 条全靠安装清单；而旧的安装清单里 node / file / column 三条没人装，
自检的 13 个条目照样全绿：模型按工具说明去用，一跑就 command not found。

三道防线，各管一段：
① 这份文件（开发时）：whitelist.txt 与后端白名单逐条对；每条命令要么是基底镜像本来就有的
   （BASE_IMAGE_HAS，真镜像上量出来的），要么 Dockerfile 的 apt-get install 里有提供它的包
   （APT_PACKAGE_OF）。后端加了命令、镜像没跟 → 红。
② 镜像自检（运行时）：check_tools.py 逐条查 whitelist.txt 里的命令在不在，缺的报进缺件卡——
   镜像是从旧 Dockerfile 构建的、或者基底换了版本，这里兜住。
③ 本文件也测 ②：名单里放一条不存在的命令，自检必须把它报出来、退出码 1。

跑法：cd deploy/tools && python -m unittest discover -s tests -v
"""

from __future__ import annotations

import json
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent.parent
REPO_ROOT = TOOLS_DIR.parent.parent
JAVA_WHITELIST = (REPO_ROOT / "backend" / "ruoyi-modules" / "ruoyi-assistant" / "src" / "main" / "java"
                  / "com" / "smartdock" / "assistant" / "engine" / "runtime" / "CommandScreening.java")
DOCKERFILE = TOOLS_DIR / "Dockerfile"
WHITELIST = TOOLS_DIR / "whitelist.txt"
CHECK_TOOLS = TOOLS_DIR / "scripts" / "check_tools.py"

# 基底镜像 python:3.12-slim（Debian 13）里本来就有的命令——2026-12-08 在真镜像上逐条 command -v 量出来的，不是猜的。
# 基底换大版本后要重量；量法（把白名单贴进 for）：
#   docker run --rm python:3.12-slim sh -c 'for c in python python3 …; do command -v "$c" >/dev/null 2>&1 && echo "OK $c" || echo "MISSING $c"; done'
BASE_IMAGE_HAS = {
    "python", "python3", "mkdir", "cp", "mv", "touch", "rm", "rmdir", "ls", "cat", "head", "tail", "grep",
    "wc", "sort", "uniq", "cut", "awk", "sed", "tr", "paste", "md5sum", "sha256sum", "diff", "comm",
    "basename", "dirname", "echo", "printf",
}

# 基底没有、靠 Dockerfile 的 apt-get install 装的命令 → 提供它的软件包（名字以 Debian 包名为准）
APT_PACKAGE_OF = {
    "node": "nodejs",
    "soffice": "libreoffice-core",
    "libreoffice": "libreoffice-core",
    "pandoc": "pandoc",
    "pdftotext": "poppler-utils",
    "pdfinfo": "poppler-utils",
    "pdftoppm": "poppler-utils",
    "zip": "zip",
    "unzip": "unzip",
    "jq": "jq",
    "file": "file",
    "column": "bsdextrautils",
}

# 自检里「白名单命令缺了」那条条目的 key 前缀（与 check_tools.py 约定）
CMD_KEY_PREFIX = "cmd-"


def read_whitelist_file() -> list:
    """whitelist.txt 里的命令（去注释、去空行，保持顺序）——和 check_tools.py 的读法一致。"""
    names = []
    for line in WHITELIST.read_text(encoding="utf-8").splitlines():
        name = line.strip()
        if name and not name.startswith("#"):
            names.append(name)
    return names


def read_backend_whitelist() -> list:
    """从后端源码里抠五组命令（保持后端的组和顺序）。后端结构变了就同步改这里——不许悄悄回空。"""
    source = JAVA_WHITELIST.read_text(encoding="utf-8")
    groups = re.findall(r'new Group\("([^"]+)",\s*List\.of\(([^)]*)\)\)', source)
    if len(groups) != 5:
        raise AssertionError(
            f"CommandScreening.java 里应当有 5 个 Group（写脚本 / 文档转换 / 压缩包 / 文件整理 / 看文本），"
            f"实际抠到 {len(groups)} 个——后端结构变了就同步改这里的正则")
    names = []
    for _label, body in groups:
        names.extend(re.findall(r'"([^"]+)"', body))
    return names


def apt_install_stanza() -> str:
    """Dockerfile 里 apt-get install … 到清列表之前的那一段（装了哪些包以它为准）。"""
    text = DOCKERFILE.read_text(encoding="utf-8")
    match = re.search(r"apt-get install[^\n]*(?:\\\n[^\n]*)*?rm -rf /var/lib/apt/lists", text)
    if not match:
        raise AssertionError("Dockerfile 里找不到 apt-get install 那一段——结构变了就同步改这里")
    return match.group(0)


class TestWhitelistMatchesBackend(unittest.TestCase):

    def test_whitelist_file_is_the_backend_whitelist_in_the_same_order(self):
        self.assertEqual(read_whitelist_file(), read_backend_whitelist(),
                         "deploy/tools/whitelist.txt 与后端命令白名单不一致：改了一边就要改另一边")

    def test_no_command_appears_twice(self):
        names = read_whitelist_file()
        self.assertEqual(len(names), len(set(names)), "名单里有重复的命令")


def unprotected_msg(names: list) -> str:
    return ("往 BASE_IMAGE_HAS（基底实测自带）或 APT_PACKAGE_OF（靠 apt 装）里加一行；"
            "都不在就说明没人保证它进镜像——" + ", ".join(names))


class TestEveryWhitelistedCommandIsInTheImage(unittest.TestCase):

    def test_each_command_comes_from_the_base_image_or_an_apt_package(self):
        names = read_whitelist_file()
        unprovided = [n for n in names if n not in BASE_IMAGE_HAS and n not in APT_PACKAGE_OF]
        self.assertEqual(unprovided, [],
                         f"这些白名单命令没有任何东西保证它装进镜像：{unprotected_msg(unprovided)}")

    def test_each_mapped_package_is_really_in_the_dockerfile(self):
        stanza = apt_install_stanza()
        needed = sorted({APT_PACKAGE_OF[n] for n in read_whitelist_file() if n in APT_PACKAGE_OF})
        absent = [pkg for pkg in needed if not re.search(r"(?<![\w.-])" + re.escape(pkg) + r"(?![\w.-])", stanza)]
        self.assertEqual(absent, [],
                         f"Dockerfile 的 apt-get install 里没有这些包（白名单命令会缺）：{absent}")

    def test_the_mapping_table_does_not_keep_commands_that_left_the_whitelist(self):
        stale = sorted(set(APT_PACKAGE_OF) - set(read_whitelist_file()))
        self.assertEqual(stale, [], f"APT_PACKAGE_OF 里是已不在白名单的命令，删掉别留着误导：{stale}")

    def test_the_whitelist_file_is_copied_into_the_image(self):
        text = DOCKERFILE.read_text(encoding="utf-8")
        self.assertRegex(text, r"COPY\s+whitelist\.txt\s+/opt/smartdock/whitelist\.txt",
                         "Dockerfile 必须把 whitelist.txt 拷到 /opt/smartdock/whitelist.txt——"
                         "不然镜像自检查不了命令名单（文件不在＝静默不查）")

    def test_no_command_is_claimed_by_both_the_base_and_apt(self):
        both = sorted(BASE_IMAGE_HAS & set(APT_PACKAGE_OF))
        self.assertEqual(both, [], f"这些命令既算基底自带、又写了 apt 包，二选一：{both}")


class TestCheckToolsReportsMissingCommands(unittest.TestCase):

    def run_check(self, whitelist_text: str):
        with tempfile.TemporaryDirectory(prefix="sd-whitelist-") as tmp:
            path = Path(tmp) / "whitelist.txt"
            path.write_text(whitelist_text, encoding="utf-8")
            env = dict(os.environ)
            env["SMARTDOCK_COMMAND_WHITELIST"] = str(path)
            env.setdefault("PYTHONIOENCODING", "utf-8")
            proc = subprocess.run([sys.executable, str(CHECK_TOOLS)], capture_output=True,
                                  text=True, encoding="utf-8", errors="replace", timeout=180, env=env)
        lines = [line for line in proc.stdout.strip().splitlines() if line.strip()]
        self.assertEqual(len(lines), 1, f"stdout 应恰一行，实际 {len(lines)} 行；stderr:\n{proc.stderr}")
        return proc.returncode, json.loads(lines[0])

    def test_a_whitelisted_command_missing_from_the_image_is_reported_and_fails_the_check(self):
        code, report = self.run_check("# 注释行不算\n\npython\nsd-no-such-command-zz\nanother-missing-one\n")
        cmd_items = [item for item in report["items"] if item["key"].startswith(CMD_KEY_PREFIX)]
        self.assertEqual([item["key"] for item in cmd_items],
                         [CMD_KEY_PREFIX + "sd-no-such-command-zz", CMD_KEY_PREFIX + "another-missing-one"],
                         "缺的命令按名单顺序各报一条；在的（python）不占条目")
        for item in cmd_items:
            self.assertFalse(item["present"])
            self.assertTrue(item["label"].endswith(item["key"][len(CMD_KEY_PREFIX):]), "条目名要点出是哪条命令")
            self.assertIn("工具镜像里没装", item["impact"], "缺了会怎样要用人话说清")
        self.assertFalse(report["ok"], "缺白名单命令＝自检不通过")
        self.assertEqual(code, 1)
        self.assertFalse(report["items"][0]["key"].startswith(CMD_KEY_PREFIX), "13 个工具条目仍排在前面")

    def test_present_commands_add_no_item(self):
        code, report = self.run_check("python\n")
        self.assertEqual([item["key"] for item in report["items"] if item["key"].startswith(CMD_KEY_PREFIX)], [],
                         "名单里的命令都在：不许多报条目（镜像齐全时输出还是那 13 个条目）")
        self.assertEqual(len(report["items"]), 13)
        self.assertEqual(code, 0 if report["ok"] else 1)


if __name__ == "__main__":
    unittest.main()
