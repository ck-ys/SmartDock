# -*- coding: utf-8 -*-
"""工具镜像黄金场景 · 本机单测（标准库 unittest，照 deploy/converter/tests 的路子）。

跑法：cd deploy/tools && python -m unittest discover -s tests -v

覆盖：
- s04 / s06 / s07 / s08 / s09 / s10 六条场景在本机（临时目录）走完 make → solve → verify；
  每条走完再「篡改产物」，断言 verify 会拒绝——证明校验真有牙，不是恒过；
- s05 要 LibreOffice（soffice），本机没有 → skipTest（到服务器上跑）；
- pandas / python-docx / python-pptx 导入不了 → skip，而不是报错；
- check_tools.py 在本机跑：输出恰一行合法 JSON、13 个条目、ok 与 present 自洽、缺件不抛异常
  （本机缺 LibreOffice，ok 应为 false、退出码 1——这正好覆盖「缺了不抛异常」的路径）。
"""

from __future__ import annotations

import json
import shutil
import subprocess
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

TOOLS_DIR = Path(__file__).resolve().parent.parent
SCENARIOS_DIR = TOOLS_DIR / "scenarios"
CHECK_TOOLS = TOOLS_DIR / "scripts" / "check_tools.py"

# 依赖探测：缺什么就 skip 什么（镜像里全都有；本机开发环境不一定齐）
try:
    import pandas  # noqa: F401
    HAVE_PANDAS = True
except ImportError:
    HAVE_PANDAS = False
try:
    import docx  # noqa: F401
    HAVE_DOCX = True
except ImportError:
    HAVE_DOCX = False
try:
    import pptx  # noqa: F401
    HAVE_PPTX = True
except ImportError:
    HAVE_PPTX = False
try:
    import openpyxl  # noqa: F401
    HAVE_OPENPYXL = True
except ImportError:
    HAVE_OPENPYXL = False

HAVE_SOFFICE = shutil.which("soffice") is not None
HAVE_PDFTOTEXT = shutil.which("pdftotext") is not None and shutil.which("pdfinfo") is not None

sys.path.insert(0, str(SCENARIOS_DIR))
import run_golden  # noqa: E402


def run_script(script: Path, root: Path) -> subprocess.CompletedProcess:
    import os
    env = dict(os.environ)
    env.setdefault("PYTHONIOENCODING", "utf-8")
    return subprocess.run(
        [sys.executable, str(script), str(root)],
        capture_output=True, text=True, encoding="utf-8", errors="replace",
        timeout=300, env=env,
    )


class ScenarioCase(unittest.TestCase):
    """公共骨架：临时目录 + make → solve → verify 三步全 0 退出。"""

    sid = ""  # 子类给

    def run_scenario(self) -> Path:
        root = Path(tempfile.mkdtemp(prefix=f"golden-{self.sid}-"))
        self.addCleanup(shutil.rmtree, root, ignore_errors=True)
        for step in ("make.py", "solve.py", "verify.py"):
            proc = run_script(SCENARIOS_DIR / self.sid / step, root)
            self.assertEqual(
                proc.returncode, 0,
                f"{self.sid}/{step} 应退出 0，实际 {proc.returncode}\n"
                f"stdout:\n{proc.stdout}\nstderr:\n{proc.stderr}")
        return root


class TestS04MergeXlsx(ScenarioCase):
    sid = "s04_merge_xlsx"

    @unittest.skipUnless(HAVE_PANDAS, "本机没有 pandas，装好再跑（镜像里有）")
    def test_make_solve_verify_then_reject_tampered(self):
        root = self.run_scenario()
        self.assertTrue((root / "out" / "merged.xlsx").is_file())
        # 篡改：改掉合并结果里的一个格子 → verify 必须拒绝
        from openpyxl import load_workbook
        target = root / "out" / "merged.xlsx"
        sheet = load_workbook(target).active
        sheet.cell(row=2, column=4, value=999999.99)
        sheet.parent.save(target)
        proc = run_script(SCENARIOS_DIR / self.sid / "verify.py", root)
        self.assertNotEqual(proc.returncode, 0, "被篡改的产物必须被 verify 抓到")


class TestS05DocxToPdf(ScenarioCase):
    sid = "s05_docx_to_pdf"

    def setUp(self):
        if not HAVE_SOFFICE:
            raise unittest.SkipTest("第 5 条要 LibreOffice（soffice），本机没有，到服务器（12）上跑")
        if not (HAVE_DOCX and HAVE_PDFTOTEXT):
            raise unittest.SkipTest("本机缺 python-docx 或 poppler（pdftotext/pdfinfo），跳过")

    def test_make_solve_verify_then_reject_tampered(self):
        root = self.run_scenario()
        pdf = root / "out" / "合同.pdf"
        self.assertTrue(pdf.is_file())
        # 篡改：把 PDF 截断成半个文件 → pdfinfo/pdftotext 必须拿不到原文
        data = pdf.read_bytes()
        pdf.write_bytes(data[: len(data) // 3])
        proc = run_script(SCENARIOS_DIR / self.sid / "verify.py", root)
        self.assertNotEqual(proc.returncode, 0, "被截断的 PDF 必须被 verify 抓到")


class TestS06CleanCsv(ScenarioCase):
    sid = "s06_clean_csv"

    @unittest.skipUnless(HAVE_PANDAS, "本机没有 pandas，装好再跑（镜像里有）")
    def test_make_solve_verify_then_reject_tampered(self):
        root = self.run_scenario()
        self.assertTrue((root / "out" / "clean.csv").is_file())
        # 篡改：偷偷删掉清洗结果的第一行数据 → verify 必须拒绝
        target = root / "out" / "clean.csv"
        lines = target.read_text(encoding="utf-8").splitlines()
        target.write_text("\n".join([lines[0]] + lines[2:]) + "\n", encoding="utf-8")
        proc = run_script(SCENARIOS_DIR / self.sid / "verify.py", root)
        self.assertNotEqual(proc.returncode, 0, "少一行的产物必须被 verify 抓到")

    @unittest.skipUnless(HAVE_PANDAS, "本机没有 pandas，装好再跑（镜像里有）")
    def test_input_shape_matches_spec(self):
        """输入形状独立断言：5000 行、空值行恰 200、去重后恰 4700、日期两种写法都在。
        防的是「expected 与实际一起错」——出题人自己把题出错了，verify 对错账是对得平的。"""
        root = Path(tempfile.mkdtemp(prefix="golden-s06-shape-"))
        self.addCleanup(shutil.rmtree, root, ignore_errors=True)
        proc = run_script(SCENARIOS_DIR / self.sid / "make.py", root)
        self.assertEqual(proc.returncode, 0, proc.stderr)
        csv_path = root / "input" / "rows.csv"
        lines = csv_path.read_text(encoding="utf-8").splitlines()
        rows = [line.split(",") for line in lines[1:]]
        self.assertEqual(len(rows), 5000)
        city_col = lines[0].split(",").index("城市")
        date_col = lines[0].split(",").index("入职日期")
        self.assertEqual(sum(1 for row in rows if row[city_col] == ""), 200,
                         "空值行必须恰好 200（挖空必须落进全集）")
        self.assertEqual(len({tuple(row) for row in rows}), 4700, "去重后必须 4700 行")
        slash_dates = [row[date_col] for row in rows if "/" in row[date_col]]
        dash_dates = [row[date_col] for row in rows if "/" not in row[date_col]]
        self.assertTrue(slash_dates and dash_dates, "日期两种写法都必须出现")
        expected = json.loads((root / "input" / "expected.json").read_text(encoding="utf-8"))
        self.assertEqual(expected["rows"], 4500, "清洗预期必须是 4500 行（5000−300−200）")


class TestS07ChunkAggregate(ScenarioCase):
    sid = "s07_chunk_aggregate"

    @unittest.skipUnless(HAVE_PANDAS, "本机没有 pandas，装好再跑（镜像里有）")
    def test_make_solve_verify_then_reject_tampered(self):
        root = self.run_scenario()
        stats_path = root / "out" / "category_totals.csv"
        self.assertTrue(stats_path.is_file())
        # 篡改：把第一个品类的合计改掉 → verify 自己重算对不上账
        lines = stats_path.read_text(encoding="utf-8").splitlines()
        name, amount = lines[1].rsplit(",", 1)
        lines[1] = f"{name},{float(amount) + 1000.0:.2f}"
        stats_path.write_text("\n".join(lines) + "\n", encoding="utf-8")
        proc = run_script(SCENARIOS_DIR / self.sid / "verify.py", root)
        self.assertNotEqual(proc.returncode, 0, "被改过的合计必须被 verify 抓到")


class TestS08SwapPptxImage(ScenarioCase):
    sid = "s08_swap_pptx_image"

    @unittest.skipUnless(HAVE_PPTX, "本机没有 python-pptx，装好再跑（镜像里有）")
    def test_make_solve_verify_then_reject_tampered(self):
        root = self.run_scenario()
        self.assertTrue((root / "out" / "deck.pptx").is_file())
        # 篡改：把产物换回没换图的原始 deck（图还是旧图）→ verify 必须拒绝
        shutil.copyfile(root / "input" / "deck.pptx", root / "out" / "deck.pptx")
        proc = run_script(SCENARIOS_DIR / self.sid / "verify.py", root)
        self.assertNotEqual(proc.returncode, 0, "没换图的产物必须被 verify 抓到")


class TestS09DocxTableToXlsx(ScenarioCase):
    sid = "s09_docx_table_to_xlsx"

    @unittest.skipUnless(HAVE_DOCX and HAVE_OPENPYXL,
                         "本机没有 python-docx / openpyxl，装好再跑（镜像里有）")
    def test_make_solve_verify_then_reject_tampered(self):
        root = self.run_scenario()
        self.assertTrue((root / "out" / "table.xlsx").is_file())
        # 篡改：改掉 xlsx 里一格 → verify 必须拒绝
        from openpyxl import load_workbook
        target = root / "out" / "table.xlsx"
        sheet = load_workbook(target).active
        sheet.cell(row=3, column=2, value=0)
        sheet.parent.save(target)
        proc = run_script(SCENARIOS_DIR / self.sid / "verify.py", root)
        self.assertNotEqual(proc.returncode, 0, "被篡改的格子必须被 verify 抓到")


class TestS10RenameZip(ScenarioCase):
    sid = "s10_rename_zip"

    def test_make_solve_verify_then_reject_tampered(self):
        root = self.run_scenario()
        self.assertTrue((root / "out" / "bundle.zip").is_file())
        # 篡改：重打包时偷偷少放一个条目 → verify 必须拒绝
        target = root / "out" / "bundle.zip"
        with zipfile.ZipFile(target) as bundle:
            entries = [(item, bundle.read(item.filename)) for item in bundle.infolist()]
        with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as bundle:
            for item, payload in entries[:-1]:
                bundle.writestr(item, payload)
        proc = run_script(SCENARIOS_DIR / self.sid / "verify.py", root)
        self.assertNotEqual(proc.returncode, 0, "少一个条目的 zip 必须被 verify 抓到")


class TestRunGoldenRegistry(unittest.TestCase):
    """跑批注册表：七条、id 对得上目录。"""

    def test_registry_has_seven_scenarios(self):
        ids = [sid for sid, _ in run_golden.SCENARIOS]
        self.assertEqual(len(ids), 7)
        expected = ["s04_merge_xlsx", "s05_docx_to_pdf", "s06_clean_csv",
                    "s07_chunk_aggregate", "s08_swap_pptx_image",
                    "s09_docx_table_to_xlsx", "s10_rename_zip"]
        self.assertEqual(ids, expected)
        for sid, _ in run_golden.SCENARIOS:
            self.assertTrue((SCENARIOS_DIR / sid).is_dir(), f"缺场景目录 {sid}")
            for step in ("make.py", "solve.py", "verify.py"):
                self.assertTrue((SCENARIOS_DIR / sid / step).is_file(),
                                f"{sid} 缺 {step}")


class TestRunGoldenReportCarriesPeakMemory(unittest.TestCase):
    """跑批报告要带解法自己报的峰值内存（README 对 s07 的承诺）。

    主审 2026-12-08 在 12 上跑七条时抓到：s07 的解法在统计行里报了 maxRssMb，跑批报告里却没有这个数——
    说明写了、实现没接。这里用一个假的场景目录（三个入口都是几行脚本）验这两件事：
    统计行里有 maxRssMb → 原样进报告条目；没有 → 不多出这个键。
    """

    FAKE = "s99_fake"

    def run_fake(self, solve_stats: str) -> dict:
        tmp = Path(tempfile.mkdtemp(prefix="golden-fake-"))
        self.addCleanup(shutil.rmtree, tmp, ignore_errors=True)
        base = tmp / "scenarios"
        fake = base / self.FAKE
        fake.mkdir(parents=True)
        (fake / "make.py").write_text(
            "import sys\nfrom pathlib import Path\nPath(sys.argv[1], 'input').mkdir(parents=True, exist_ok=True)\n",
            encoding="utf-8")
        (fake / "solve.py").write_text(
            "import sys\nfrom pathlib import Path\n"
            "Path(sys.argv[1], 'out', 'x.txt').write_text('ok', encoding='utf-8')\n"
            f"print({solve_stats!r})\n", encoding="utf-8")
        (fake / "verify.py").write_text("print('{\"rows\": 7, \"note\": \"假场景通过\"}')\n", encoding="utf-8")
        (tmp / "out").mkdir()
        old_base = run_golden.SCENARIOS_BASE
        run_golden.SCENARIOS_BASE = base
        try:
            return run_golden.run_scenario(self.FAKE, "假场景", tmp / "work", tmp / "out")
        finally:
            run_golden.SCENARIOS_BASE = old_base

    def test_the_peak_memory_the_solve_reports_lands_in_the_report_item(self):
        item = self.run_fake('{"rows": 100000, "maxRssMb": 60.9}')
        self.assertTrue(item["passed"], item)
        self.assertEqual(item["rows"], 7, "rows 以校验那一步为准")
        self.assertEqual(item["maxRssMb"], 60.9, "解法报的峰值内存要进报告")

    def test_no_peak_line_no_such_key(self):
        item = self.run_fake('{"rows": 7}')
        self.assertTrue(item["passed"], item)
        self.assertNotIn("maxRssMb", item, "解法没报峰值内存：不许多出一个假的 0")


class TestCheckToolsScript(unittest.TestCase):
    """自检脚本：恰一行合法 JSON、13 个条目、缺件不抛异常（本机缺 LibreOffice 恰好覆盖缺件路径）。

    条目数从 11 改成 13（W3c，2026-12-08）：白名单加了 zip / unzip 两条命令、工具镜像要同批装上，
    自检条目表跟着变长——这是条目表变长，不是放宽断言（条目集合与 present/ok 自洽的断言原样保留）。
    """

    def test_prints_one_json_line_with_13_items(self):
        proc = subprocess.run(
            [sys.executable, str(CHECK_TOOLS)], capture_output=True,
            text=True, encoding="utf-8", errors="replace", timeout=120)
        self.assertIn(proc.returncode, (0, 1),
                      f"退出码只能是 0/1，实际 {proc.returncode}；stderr:\n{proc.stderr}")
        lines = [line for line in proc.stdout.strip().splitlines() if line.strip()]
        self.assertEqual(len(lines), 1, f"stdout 应恰一行，实际 {len(lines)} 行")
        report = json.loads(lines[0])
        self.assertIsInstance(report["ok"], bool)
        self.assertEqual(len(report["items"]), 13)
        expected_keys = {"python", "pandas", "openpyxl", "python-docx", "python-pptx",
                         "libreoffice", "cjk-fonts", "pandoc", "poppler", "jq", "git",
                         "zip", "unzip"}
        self.assertEqual({item["key"] for item in report["items"]}, expected_keys)
        for item in report["items"]:
            self.assertIsInstance(item["present"], bool)
            self.assertIn("impact", item)
        all_present = all(item["present"] for item in report["items"])
        self.assertEqual(report["ok"], all_present, "ok 必须与「是否全部 present」自洽")
        self.assertEqual(proc.returncode, 0 if all_present else 1,
                         "退出码必须与 ok 一致（本机缺 LibreOffice → ok=false、退出码 1）")


if __name__ == "__main__":
    unittest.main()
