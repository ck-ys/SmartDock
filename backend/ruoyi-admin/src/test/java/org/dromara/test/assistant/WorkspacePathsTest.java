package org.dromara.test.assistant;

import com.smartdock.assistant.engine.workspace.WorkspaceFileException;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件拍板板（2026-12-04）多审回修：{@code WorkspacePaths} 里两条没有用例的关。
 *
 * <ul>
 *   <li>多审第 4 席 S4-07：threadId 进目录名的唯一屏障是 {@code safeSegment}——接口层的用例在
 *       「归属」那一关就 404 了，没有一次走到净化；把它改成原样返回，没有任何测试会红。</li>
 *   <li>多审第 1 席 S1-06：Windows 保留设备名带空格（{@code NUL .txt}）能过校验，落盘时才炸成 500。</li>
 * </ul>
 *
 * 纯函数单测（@Tag("local")）。
 */
@Tag("local")
class WorkspacePathsTest {

    @Test
    void safeSegmentKeepsOnlyLettersDigitsUnderscoreAndDash() {
        assertEquals("anon", WorkspacePaths.safeSegment(null), "空值给 anon");
        assertEquals("anon", WorkspacePaths.safeSegment("   "), "全空白给 anon");
        assertEquals("a-b_C9", WorkspacePaths.safeSegment("a-b_C9"), "正常值原样");
        // 多审二轮第 3 席 S3-5：别的字符不再一律换「_」（那会撞车），改成「~＋编码」——两个不同的号
        // 永远映射到两个不同的目录名（见下一条用例）
        assertEquals("~00002e~00002e~00002f~00002e~00002e~00002fbackup", WorkspacePaths.safeSegment("../../backup"), "点和斜杠都编掉");
        assertEquals("~00002e~00002e", WorkspacePaths.safeSegment(".."), "纯两个点不许原样过（否则就是「上一级」）");
        assertEquals("~00002e", WorkspacePaths.safeSegment("."));
        assertEquals("~00005cx", WorkspacePaths.safeSegment("\\x"));
        assertEquals("a~00002fb", WorkspacePaths.safeSegment("a/b"));
        assertEquals("~00002fabs", WorkspacePaths.safeSegment("/abs"));
        // 固定六位：换行符（0x0a）后面跟个数字「0」，和「不换行空格」（0x00a0）编出来不能是同一串
        assertEquals("~00000a0", WorkspacePaths.safeSegment("\n0"), "编码后面还能跟原样字符，位数必须固定才分得清");
        assertEquals("~0000a0", WorkspacePaths.safeSegment("\u00A0"));
        // 只留 ASCII 的字母数字：中文、表情也编（四字节的表情用六位也编得下）
        assertEquals("~007532~01f600~004e59", WorkspacePaths.safeSegment("甲😀乙"), "非 ASCII 字符一律编掉");
        // 超长：前 48 位 ＋ ~ ＋ 31 位摘要，总长正好 80（不再是单纯截断——截断会撞）
        String longSafe = WorkspacePaths.safeSegment("a".repeat(120));
        assertEquals(80, longSafe.length(), "最长 80 个字符");
        assertEquals("a".repeat(48) + "~", longSafe.substring(0, 49), "超长的段：前 48 位保留，后面接摘要");
    }

    @Test
    void safeSegmentNeverMapsTwoDifferentIdsToOneFolderName() {
        // 多审二轮第 3 席 S3-5：原来「非字母数字一律换 _」，a.b 和 a_b 是两个会话、却落进同一个文件夹——
        // 文件、留底、会话锁全按这个名字算，撞了就是两个会话互相看见对方的文件
        String[] ids = {"a.b", "a_b", "a~eb", "a b", "a/b", "a\\b", "a.b.", "a．b", "甲", "é", "e\u0301"};
        java.util.Set<String> names = new java.util.HashSet<>();
        for (String id : ids) {
            String name = WorkspacePaths.safeSegment(id);
            assertTrue(names.add(name), "两个不同的号映射到了同一个目录名: " + id + " → " + name);
            assertTrue(name.length() <= 80);
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                assertTrue((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-' || c == '~', "目录名里只许有字母数字和 _-~（" + name + "）");
                assertFalse(name.equals(".") || name.equals(".."), "不许映射成「这一级 / 上一级」: " + name);
            }
        }
        // 超长的两个号只在第 80 位之后不同：截断后也不许撞
        String longA = WorkspacePaths.safeSegment("x".repeat(100) + "1");
        String longB = WorkspacePaths.safeSegment("x".repeat(100) + "2");
        assertTrue(longA.length() <= 80 && longB.length() <= 80);
        assertTrue(!longA.equals(longB), "超长的号截断后撞车了");
        // 纯数字的租户号 / uuid 会话号：原样（现有目录和锁的键不变）
        assertEquals("000000", WorkspacePaths.safeSegment("000000"));
        assertEquals("3f2b1c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d", WorkspacePaths.safeSegment("3f2b1c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d"));
    }

    @Test
    void baseOfWalksUpExactlyFourLevelsFromTheSessionFolder(@TempDir Path base) {
        // 多审二轮第 4 席 P2-5：baseOf 之前没有纯函数用例（写工具靠它从会话文件夹反推工作区根）
        Path root = base.toAbsolutePath().normalize();
        assertEquals(root, WorkspacePaths.baseOf(WorkspacePaths.sessionDir(root, "000000", 7L, "th-base")),
            "s/<租户>/<用户>/<会话> 往上四层 = 根");
        assertEquals(root, WorkspacePaths.baseOf(WorkspacePaths.sessionDir(base, "000000", 7L, "th-base")),
            "传相对路径进来也按绝对路径算");
    }

    @Test
    void hostileIdsCannotClimbOutOfTheirOwnFolder(@TempDir Path base) {
        // 拼出来的目录永远钉在 根/s/<一段>/<用户>/<一段> 与 根/backup/<一段>/<用户>/<一段> 里：
        // 期望值写死（不借 safeSegment 自己算），净化要是退回「原样返回」，这里立刻红
        Path root = base.toAbsolutePath().normalize();
        String hostileThread = "../../backup/000000/1/victim";

        Path session = WorkspacePaths.sessionDir(base, "../../backup", 7L, hostileThread);
        Path backup = WorkspacePaths.backupDir(base, "../../backup", 7L, hostileThread);

        String encTenant = "~00002e~00002e~00002f~00002e~00002e~00002fbackup";
        // 会话号编完是 82 个字符（比 80 的线长 2 个）→ 走「前 48 位＋~＋摘要前 31 位」；摘要是用 Python 对这一串算好写死的
        String encThread = "~00002e~00002e~00002f~00002e~00002e~00002fbackup~b9d5deb60e590bfd0767696d85edc71";
        assertEquals(80, encThread.length(), "期望值自己先要是 80 位");
        assertEquals(root.resolve("s").resolve(encTenant).resolve("7").resolve(encThread), session.normalize());
        assertEquals(root.resolve("backup").resolve(encTenant).resolve("7").resolve(encThread), backup.normalize());
        for (Path p : new Path[] {session, backup}) {
            Path rel = root.relativize(p.normalize());
            assertEquals(4, rel.getNameCount(), "根下面恰好四段（目录 / 租户 / 用户 / 会话）: " + rel);
            for (Path part : rel) {
                assertTrue(!part.toString().equals("..") && !part.toString().equals("."), "没有上下级跳转段: " + rel);
            }
        }
        // 正常的 uuid 会话号原样落目录（前端 crypto.randomUUID()）：目录名 = 会话号
        String uuid = "3f2b1c4d-5e6f-4a7b-8c9d-0e1f2a3b4c5d";
        assertEquals(root.resolve("s").resolve("000000").resolve("7").resolve(uuid),
            WorkspacePaths.sessionDir(base, "000000", 7L, uuid));
    }

    @Test
    void windowsReservedNamesWithSpacesAreRejectedUpFront() {
        // NUL .txt / CON .md / aux  .txt：设备名后面跟空格，Windows 落盘时按设备名处理 → 写失败。
        // 该在入口就按「文件名不合法」拒（400），而不是等到盘上炸成 500
        for (String bad : new String[] {"NUL .txt", "CON .md", "aux  .txt", "nul .txt", "com1 .csv", "LPT1 .json"}) {
            WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
                () -> WorkspacePaths.normalizeWritePath(bad));
            assertEquals(400, e.status(), bad);
            assertTrue(e.getMessage().contains("保留设备名"), bad + " → " + e.getMessage());
        }
        // 不误伤：正常名字里带空格、或者只是以 con 开头
        assertEquals("my notes.md", WorkspacePaths.normalizeWritePath("my notes.md"));
        assertEquals("conclusion.md", WorkspacePaths.normalizeWritePath("conclusion.md"));
        assertEquals("reports/con summary.csv", WorkspacePaths.normalizeWritePath("reports/con summary.csv"));
    }

    /**
     * 网页端上传的文件名（写文件总板 v1.2 Q13-1，2026-12-06）：用户电脑上的名字不归我们管——能修的就修、
     * 修不了的才拒；但「修」不许改扩展名（改了就变成「帮你把 .zip 当 .xlsx」，用户会以为能读）。
     */
    @Test
    void uploadNamesAreCleanedUpWithoutEverChangingTheType() {
        assertEquals("部门费用明细.xlsx", WorkspacePaths.uploadName("部门费用明细.xlsx"), "正常名字原样");
        assertEquals("2026 Q4 预算_最终_.xlsx", WorkspacePaths.uploadName("2026 Q4 预算[最终].xlsx"),
            "不许出现的字符换成 _");
        assertEquals("报表.xlsx", WorkspacePaths.uploadName("  .报表.xlsx "), "首尾的空格和点去掉");
        assertEquals("_NUL.txt", WorkspacePaths.uploadName("NUL.txt"), "Windows 保留设备名前面加 _");
        assertEquals("隐藏.md", WorkspacePaths.uploadName(".隐藏.md"), "隐藏文件名去掉开头的点也能传（不然会被当系统文件）");
        // 太长：截前缀、后缀保住
        String longName = WorkspacePaths.uploadName("第".repeat(120) + ".xlsx");
        assertEquals(80, longName.length(), "每段最多 80 个字符: " + longName);
        assertTrue(longName.endsWith(".xlsx"), longName);

        for (String bad : new String[] {"../跑出去.md", "a/b.xlsx", "C:\\fakepath\\x.xlsx"}) {
            WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
                () -> WorkspacePaths.uploadName(bad), bad);
            assertEquals(400, e.status(), bad);
            assertTrue(e.getMessage().contains("不能带目录"), bad + " → " + e.getMessage());
        }
        // 包.zip 已进会话文件夹（W3c / 运行环境板裁定 10：.zip 当压缩包类型收），不再当「类型不对」的样本；
        // 换成 .rar（B.3 明确先只认 zip，rar / 7z 不收）
        for (String wrongType : new String[] {"包.rar", "page.html", "noext"}) {
            WorkspaceFileException e = assertThrows(WorkspaceFileException.class,
                () -> WorkspacePaths.uploadName(wrongType), wrongType);
            assertEquals(400, e.status(), wrongType);
            assertTrue(e.getMessage().contains("xlsx"), "话里说清认哪些: " + e.getMessage());
        }
        assertEquals(400, assertThrows(WorkspaceFileException.class,
            () -> WorkspacePaths.uploadName("...xlsx")).status(), "清理完名字是空的也要拒");
    }

    /**
     * W3c（运行环境板裁定 10，2026-12-08）：{@code .py} 进纯文本（用户上传的脚本能存、能当文本读 / 写 / 改）、
     * {@code .zip} 进「压缩包」（能上传、能下载、能交回；不能当纯文本写 / 改 / 读）。
     * 两句 hint 不再手写名单、从集合拼（排序后），文案逐字钉在这里——名单再变，这句话必须跟着变。
     */
    @Test
    void pyJoinsPlainTextAndZipJoinsArchivesWithHintsSpelledFromTheSets() {
        // .py：写 / 读 / 上传全放行
        assertEquals("a.py", WorkspacePaths.normalizeWritePath("a.py"));
        assertEquals("脚本.py", WorkspacePaths.normalizeWritePath("脚本.py"));
        assertEquals("a.py", WorkspacePaths.normalizeReadPath("a.py"));
        assertEquals("dir/脚本.py", WorkspacePaths.normalizeReadPath("dir\\脚本.py"));
        assertEquals("脚本.py", WorkspacePaths.normalizeUploadPath("脚本.py"));

        // .zip：读 / 上传放行（SERVED 里），写 / 改被 ARCHIVE_NOT_TEXT 拦下
        assertEquals("包.zip", WorkspacePaths.normalizeReadPath("包.zip"));
        assertEquals("包.zip", WorkspacePaths.normalizeUploadPath("包.zip"));
        WorkspaceFileException zipWrite = assertThrows(WorkspaceFileException.class,
            () -> WorkspacePaths.normalizeWritePath("包.zip"));
        assertEquals(400, zipWrite.status());
        assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT, zipWrite.getMessage(), "写 .zip 要抛 ARCHIVE_NOT_TEXT 原话");
        assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT,
            assertThrows(WorkspaceFileException.class, () -> WorkspacePaths.normalizeWritePath("a/b.zip")).getMessage());

        // isArchive 照 isImage 的口径：按扩展名认，路径 / 大小写无关
        assertTrue(WorkspacePaths.isArchive("包.zip"));
        assertTrue(WorkspacePaths.isArchive("out/data.ZIP"));
        assertFalse(WorkspacePaths.isArchive("a.py"));
        assertFalse(WorkspacePaths.isArchive("zip"));          // 没有扩展名不算
        assertFalse(WorkspacePaths.isArchive("zipfile.txt"));  // 名字带 zip 不算

        // 上传名：.zip / .py 照常清理放行
        assertEquals("包.zip", WorkspacePaths.uploadName("包.zip"));
        assertEquals("脚本.py", WorkspacePaths.uploadName(" 脚本.py "));

        // SERVED = 纯文本 ∪ 文档 ∪ 图片 ∪ 压缩包，恰好 14 个、逐项点清
        Set<String> served = WorkspacePaths.SERVED_EXTENSIONS;
        assertEquals(Set.of("csv", "docx", "jpeg", "jpg", "json", "md", "pdf", "png", "ppt", "pptx", "py",
            "txt", "xlsx", "zip"), served, "可服务类型恰好 14 个（纯文本 5 ＋ 文档 5 ＋ 图片 3 ＋ 压缩包 1）");
        assertEquals(14, served.size());
        // 四个集合的源码仍是 Set.of(...) 字面量：前端 servedExtGuard.test.ts 靠正则从这份源码里抠集合

        // 两句 hint 从集合拼、逐字钉（防名单加进集合、句子却忘了改）。
        // TEXT_ONLY_HINT 是 private：经 normalizeWritePath 的拒绝话术整句断言
        WorkspaceFileException hint = assertThrows(WorkspaceFileException.class,
            () -> WorkspacePaths.normalizeWritePath("a.exe"));
        assertEquals("只支持纯文本文件（csv / json / md / py / txt），不能写 .exe", hint.getMessage());
        assertEquals("只支持纯文本（csv / json / md / py / txt）、文档（docx / pdf / ppt / pptx / xlsx）、"
                + "图片（jpeg / jpg / png）和压缩包（zip），不能传 .rar",
            assertThrows(WorkspaceFileException.class, () -> WorkspacePaths.uploadName("a.rar")).getMessage());
        assertEquals("zip 是压缩包（二进制），不能当纯文本写或改；要打包 / 解包请让助手跑脚本（zip / unzip，或 python 的 zipfile）",
            WorkspacePaths.ARCHIVE_NOT_TEXT);
    }
}
