package org.dromara.test.assistant;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.engine.tools.ToolIdentity;
import com.smartdock.assistant.engine.tools.WorkspaceWriteTools;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 写文件拍板板（2026-12-04）STEP 0 ②：写工具三件的边界用例。
 *
 * <p>守四件事——①写 / 改 / 列目录的正常返回里带着文件卡要的数据（路径、行数、字节数、第几版、
 * 有没有留底）；②越界一律拒（绝对路径 / .. / 符号链接 / 系统目录 / 白名单外扩展名），
 * 拒绝时给人话、盘上一个字节都不写；③留底落在会话文件夹外面；④超配额拒写并给人话。</p>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。</p>
 */
@Tag("local")
class WorkspaceWriteToolsTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TENANT = "000000";
    private static final Long USER = 1L;
    private static final String THREAD = "ws-thread-a";

    private static WorkspaceWriteTools tools(Path base) {
        ToolIdentity id = new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null);
        return new WorkspaceWriteTools(id, new WorkspaceStore(base, TENANT, USER, THREAD));
    }

    private static Path sessionDir(Path base) {
        return WorkspacePaths.sessionDir(base, TENANT, USER, THREAD);
    }

    private static JsonNode parse(String out) throws Exception {
        return JSON.readTree(out);
    }

    private static String rejectMsg(JsonNode n) {
        return n.path("message").asText("");
    }

    @Test
    void writeNewFileReportsCardData(@TempDir Path base) throws Exception {
        String content = "# 三张表对比\n\n| 口径 | 华东 |\n| --- | --- |\n| 销售额 | 1,204 |\n";
        JsonNode out = parse(tools(base).writeFile("compare.md", content));

        assertTrue(out.path("ok").asBoolean(), "写入成功: " + out);
        assertEquals("compare.md", out.path("path").asText(), "回相对路径");
        assertEquals("compare.md", out.path("name").asText());
        assertEquals(5, out.path("lines").asInt(), "行数给文件卡用");
        assertEquals(content.getBytes(StandardCharsets.UTF_8).length, out.path("bytes").asInt(), "字节数按 UTF-8");
        assertEquals(1, out.path("version").asInt(), "第一次写 = 第 1 版");
        assertFalse(out.path("backup").asBoolean(), "新建文件没有旧内容，不留底");
        assertEquals(content, Files.readString(sessionDir(base).resolve("compare.md"), StandardCharsets.UTF_8),
            "盘上内容与入参逐字一致");
    }

    @Test
    void overwriteBacksUpOldContentOutsideSessionFolder(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        t.writeFile("compare.md", "version one\n");
        JsonNode out = parse(t.writeFile("compare.md", "version two\n"));

        assertEquals(2, out.path("version").asInt(), "第二次写 = 第 2 版");
        assertTrue(out.path("backup").asBoolean(), "覆盖前留了底");
        Path backupDir = WorkspacePaths.backupDir(base, TENANT, USER, THREAD);
        // 多审第 4 席 S4-10：原来这里是「留底目录 .startsWith(会话目录) 取反」——两个常量路径相比，恒真。
        // 改成钉结构：两棵树是工作区根下的兄弟、同一个会话在两棵树里的三级路径相同，只有根不同；
        // 留底要是被挪进会话目录里（多一层 / 少一层），这里立刻红
        Path root = base.toRealPath();
        Path relSession = root.relativize(sessionDir(base).toRealPath());
        Path relBackup = root.relativize(backupDir.toRealPath());
        assertEquals(4, relSession.getNameCount(), "会话目录 = 根/s/租户/用户/会话");
        assertEquals(4, relBackup.getNameCount(), "留底目录 = 根/backup/租户/用户/会话");
        assertEquals(WorkspacePaths.SESSION_DIR, relSession.getName(0).toString());
        assertEquals(WorkspacePaths.BACKUP_DIR, relBackup.getName(0).toString());
        assertEquals(relSession.subpath(1, 4), relBackup.subpath(1, 4), "两棵树里的租户 / 用户 / 会话三级相同");
        try (Stream<Path> backups = Files.list(backupDir)) {
            List<Path> files = backups.toList();
            assertEquals(1, files.size(), "留底目录里正好一份旧内容: " + files);
            assertEquals("version one\n", Files.readString(files.get(0), StandardCharsets.UTF_8), "留底 = 覆盖前的内容");
        }
        try (Stream<Path> sessionFiles = Files.list(sessionDir(base))) {
            assertEquals(List.of("compare.md"), sessionFiles.map(p -> p.getFileName().toString()).toList(),
                "会话文件夹里不残留临时文件");
        }
    }

    @Test
    void rejectsAbsolutePathsWithoutWritingAnything(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        for (String bad : new String[] {"/etc/passwd.md", "C:\\tmp\\x.md", "C:/tmp/x.md", "\\\\server\\share\\x.md"}) {
            JsonNode out = parse(t.writeFile(bad, "x"));
            assertFalse(out.path("ok").asBoolean(), "应拒: " + bad);
            assertTrue(rejectMsg(out).contains("只能写本会话文件夹"), bad + " → " + out);
        }
        Files.createDirectories(sessionDir(base));
        try (Stream<Path> files = Files.list(sessionDir(base))) {
            assertEquals(0, files.count(), "被拒的写入一个字节都不落盘");
        }
    }

    @Test
    void rejectsParentTraversalIncludingBackupDir(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        String[] bad = {
            "../x.md",
            "a/../../x.md",
            "..\\..\\backup\\000000\\1\\ws-thread-a\\x.md",
            "../../backup/000000/1/ws-thread-a/x.md",
            "sub/../../backup/x.md"
        };
        for (String p : bad) {
            JsonNode out = parse(t.writeFile(p, "x"));
            assertFalse(out.path("ok").asBoolean(), "应拒: " + p);
            assertTrue(rejectMsg(out).contains(".."), p + " → " + out);
        }
        try (Stream<Path> files = Files.walk(base)) {
            List<Path> written = files.filter(Files::isRegularFile).toList();
            assertEquals(0, written.size(), "越界路径不许在任何位置落文件: " + written);
        }
    }

    @Test
    void rejectsSymlinkEscape(@TempDir Path base) throws Exception {
        Path outside = base.getParent().resolve("ws-outside-dir");
        Files.createDirectories(sessionDir(base));
        Files.createDirectories(outside);
        boolean linked;
        try {
            Files.createSymbolicLink(sessionDir(base).resolve("link"), outside);
            linked = true;
        } catch (Exception e) {
            linked = false;
        }
        // Windows 非开发者模式没有符号链接权限：显式跳过（surefire 记 aborted，不混进通过数）
        Assumptions.assumeTrue(linked, "本机无符号链接权限，跳过");

        JsonNode out = parse(tools(base).writeFile("link/x.md", "x"));
        assertFalse(out.path("ok").asBoolean(), "符号链接指向会话文件夹外必须拒: " + out);
        try (Stream<Path> files = Files.list(outside)) {
            assertEquals(0, files.count(), "链接指向的外部目录里不许出现文件");
        }
    }

    @Test
    void rejectsReservedSystemDirAndWhitelistExtensions(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        JsonNode reserved = parse(t.writeFile("large_tool_results/agent-a/x.md", "x"));
        assertFalse(reserved.path("ok").asBoolean(), "系统目录（驱逐归档）不许写");
        assertTrue(rejectMsg(reserved).contains("系统目录"), reserved.toString());

        for (String p : new String[] {"x.html", "x.svg", "x.js", "x.exe", "x", "x.", "x.md.html"}) {
            JsonNode out = parse(t.writeFile(p, "x"));
            assertFalse(out.path("ok").asBoolean(), "应拒: " + p);
            // W3c 后 hint 从集合拼、名单重排过：csv / json / md / py / txt（原来钉的旧名单段 md / csv / json / txt 已不存在）
            assertTrue(rejectMsg(out).contains("csv / json / md / py / txt"), p + " → " + out);
        }
        Files.createDirectories(sessionDir(base));
        try (Stream<Path> files = Files.walk(sessionDir(base))) {
            assertEquals(0, files.filter(Files::isRegularFile).count(), "白名单外一个都不落盘");
        }
    }

    @Test
    void acceptsPlainNamesAndRejectsOddOnes(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        // 板上「没查的高风险区 ②」：中文 / 空格 / 圆括号 / 子目录 / 大小写扩展名 都能写、能列、能读
        for (String ok : new String[] {"季度 数据(华东).md", "reports/q3-总结.txt", "数据 配额.JSON", "a/b/c.csv"}) {
            JsonNode out = parse(t.writeFile(ok, "x\n"));
            assertTrue(out.path("ok").asBoolean(), ok + " 应能写: " + out);
            assertEquals(ok, out.path("path").asText(), "返回的相对路径与入参一致（不改名）");
        }
        String tooLong = "a".repeat(81) + ".md";
        // 总长上限（>200 字符）：每段都合法（80/80/64），只有整条长度这一关能拦
        String tooLongTotal = "a".repeat(80) + "/" + "b".repeat(80) + "/" + "c".repeat(60) + ".md";
        for (String bad : new String[] {"😀.md", ".hidden.md", "a..md", "a*b.md", "a?b.md", "a|b.md", "a<b.md",
            tooLong, tooLongTotal, "x/ y.md", "a//b.md", "a/./b.md", " CON.md", "CON.md", "nul.txt", "com1.csv"}) {
            JsonNode out = parse(t.writeFile(bad, "x"));
            assertFalse(out.path("ok").asBoolean(), "应拒: " + bad);
            assertTrue(rejectMsg(out).contains("文件名"), bad + " → " + out);
        }
        // R6-1（2026-12-08）：第三层目录不再归「文件名不合法」——目录上限回 UNSUPPORTED + 上限话
        // （「a/b/c.csv」两层目录照旧能写，见上面 ok 清单；WorkspaceDirsTest 逐条钉上限）
        JsonNode thirdLevel = parse(t.writeFile("a/b/c/d.md", "x"));
        assertFalse(thirdLevel.path("ok").asBoolean(), "第 3 层目录应拒: " + thirdLevel);
        assertEquals("UNSUPPORTED", thirdLevel.path("errorType").asText(), "做不了 ≠ 没权限: " + thirdLevel);
        assertTrue(rejectMsg(thirdLevel).contains("2 层"), thirdLevel.toString());
    }

    @Test
    void editReplacesTheOnlyMatchAndBacksUp(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        t.writeFile("notes.txt", "alpha beta gamma\n");
        JsonNode out = parse(t.editFile("notes.txt", "beta", "BETA"));

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals("alpha BETA gamma\n", Files.readString(sessionDir(base).resolve("notes.txt")),
            "只替换命中的那一处");
        assertEquals(2, out.path("version").asInt(), "改一次 = 第 2 版");
        assertTrue(out.path("backup").asBoolean(), "改之前留底");
        assertEquals(1, out.path("replacements").asInt(), "替换处数回给模型");
    }

    @Test
    void editRefusesWhenNoMatchOrAmbiguousOrMissing(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        t.writeFile("notes.txt", "a b a\n");

        JsonNode missing = parse(t.editFile("nope.txt", "x", "y"));
        assertFalse(missing.path("ok").asBoolean());
        assertTrue(rejectMsg(missing).contains("不存在"), missing.toString());

        JsonNode none = parse(t.editFile("notes.txt", "zzz", "y"));
        assertFalse(none.path("ok").asBoolean());
        assertTrue(rejectMsg(none).contains("找不到"), none.toString());

        JsonNode twice = parse(t.editFile("notes.txt", "a", "A"));
        assertFalse(twice.path("ok").asBoolean());
        assertTrue(rejectMsg(twice).contains("出现了 2 处"), twice.toString());

        assertEquals("a b a\n", Files.readString(sessionDir(base).resolve("notes.txt")), "被拒的修改不动原文件");
    }

    @Test
    void listShowsOnlySessionFiles(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);
        t.writeFile("compare.md", "1\n");
        t.writeFile("reports/q3.csv", "2\n");
        // 框架驱逐归档 + 白名单外文件：都在会话文件夹里，但不属于「会话文件」
        Files.createDirectories(sessionDir(base).resolve("large_tool_results/agent-a"));
        Files.writeString(sessionDir(base).resolve("large_tool_results/agent-a/big.json"), "{}");
        Files.writeString(sessionDir(base).resolve("stray.html"), "<b>x</b>");

        JsonNode out = parse(t.listFiles());

        assertTrue(out.path("ok").asBoolean(), out.toString());
        List<String> paths = new ArrayList<>();
        out.path("files").forEach(f -> paths.add(f.path("path").asText()));
        assertEquals(List.of("compare.md", "reports/q3.csv"), paths, "只列白名单内的会话文件，按路径排序");
        assertEquals(1, out.path("files").get(0).path("version").asInt(), "清单带版本号");
    }

    @Test
    void quotaRejectsWhenSessionIsOverItsLimit(@TempDir Path base) throws Exception {
        // 小上限验逻辑：会话上限 1 MB
        ToolIdentity id = new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null);
        WorkspaceStore small = new WorkspaceStore(base, TENANT, USER, THREAD,
            1024L * 1024, 1024L * 1024 * 1024, 1024L * 1024 * 512);
        WorkspaceWriteTools t = new WorkspaceWriteTools(id, small);
        String kb600 = "x".repeat(600 * 1024);
        assertTrue(parse(t.writeFile("a.txt", kb600)).path("ok").asBoolean(), "第一份 600 KB 写得进去");

        JsonNode second = parse(t.writeFile("b.txt", kb600));
        assertFalse(second.path("ok").asBoolean(), "第二份 600 KB 超过 1 MB，拒");
        assertTrue(rejectMsg(second).contains("超过"), second.toString());
        assertFalse(Files.exists(sessionDir(base).resolve("b.txt")), "被拒的文件不落盘");

        // 覆盖自己不算新增：会话上限只算当前文件，a.txt 再写一次 600 KB 仍然可以
        // （留底占用记在用户上限里，见 quotaCountsBackupsTowardUserLimit）
        assertTrue(parse(t.writeFile("a.txt", kb600.replace('x', 'y'))).path("ok").asBoolean(), "覆盖不增加会话占用");
    }

    @Test
    void quotaRejectsReal51MbSessionWithDefaultLimits(@TempDir Path base) throws Exception {
        // 板 STEP 1 验收原话：造一个 51 MB 的会话，写入被拒，工具返回一句人话提示
        Path dir = sessionDir(base);
        Files.createDirectories(dir);
        Files.write(dir.resolve("big1.csv"), new byte[30 * 1024 * 1024]);
        Files.write(dir.resolve("big2.csv"), new byte[21 * 1024 * 1024]);

        JsonNode out = parse(tools(base).writeFile("small.md", "x"));

        assertFalse(out.path("ok").asBoolean(), "51 MB 的会话拒写: " + out);
        assertTrue(rejectMsg(out).contains("50 MB"), "人话里点明上限: " + out);
        assertFalse(Files.exists(dir.resolve("small.md")));
    }

    @Test
    void quotaCountsBackupsTowardUserLimit(@TempDir Path base) throws Exception {
        // 用户上限 = 会话文件 + 留底（留底也是盘上的占用）；小上限验逻辑：用户上限 1 MB
        ToolIdentity id = new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null);
        WorkspaceStore small = new WorkspaceStore(base, TENANT, USER, THREAD,
            1024L * 1024 * 20, 1024L * 1024, 1024L * 1024);
        WorkspaceWriteTools t = new WorkspaceWriteTools(id, small);
        String kb400 = "x".repeat(400 * 1024);
        assertTrue(parse(t.writeFile("a.txt", kb400)).path("ok").asBoolean(), "当前 400 KB");
        assertTrue(parse(t.writeFile("a.txt", kb400.replace('x', 'y'))).path("ok").asBoolean(),
            "覆盖一次：当前 400 + 留底 400 = 800 KB");

        JsonNode third = parse(t.writeFile("a.txt", kb400.replace('x', 'z')));
        assertFalse(third.path("ok").asBoolean(), "再覆盖一次会到 1200 KB，超过用户上限: " + third);
        assertTrue(rejectMsg(third).contains("上限"), third.toString());
    }

    @Test
    void successLedgerSummaryCarriesFileRef(@TempDir Path base) throws Exception {
        // 写文件批 2026-12-04：审计摘要尾巴钉「（文件 compare.md#vN）」，账本行才能指回具体文件的第几版
        List<String> summaries = new ArrayList<>();
        com.smartdock.assistant.engine.core.AssistantActionLedgerHook.Port port =
            new com.smartdock.assistant.engine.core.AssistantActionLedgerHook.Port() {
                @Override
                public Long open(String tenantId, Long userId, String runId, String threadId, String toolName,
                                 String argsJson, String idempotencyKey, String releaseMode) {
                    return 9L;
                }

                @Override
                public void finish(Long rowId, boolean ok, String summary, Long refId) {
                    assertEquals(9L, rowId);
                    assertTrue(ok, "成功路径应记 ok");
                    summaries.add(summary);
                }
            };
        com.smartdock.assistant.engine.core.AssistantActionLedgerHook hook =
            new com.smartdock.assistant.engine.core.AssistantActionLedgerHook(port, TENANT, USER, THREAD, null);
        ToolIdentity id = new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null);
        WorkspaceWriteTools t = new WorkspaceWriteTools(id,
            new WorkspaceStore(base, TENANT, USER, THREAD), hook, THREAD);

        t.writeFile("compare.md", "a\nb\n");
        t.editFile("compare.md", "a\n", "a1\n");

        assertEquals(2, summaries.size());
        assertTrue(summaries.get(0).endsWith("（文件 compare.md#v1）"), summaries.get(0));
        assertTrue(summaries.get(1).endsWith("（文件 compare.md#v2）"), summaries.get(1));
    }

    // ---------------------------------------------------------------- 多审回修（2026-12-04，第 1 / 4 席）

    @Test
    void writesDoNotGoThroughJunctionsOrSymlinks(@TempDir Path base) throws Exception {
        // 多审第 4 席 S4-06：符号链接那条用例在本机从来没有执行过（没有建链权限，被跳过）。
        // 目录联接不需要权限，Windows 上一定跑得到；Linux / macOS 走符号链接
        Path outside = base.resolve("outside");
        Files.createDirectories(sessionDir(base));
        Files.createDirectories(outside);
        Files.writeString(outside.resolve("existing.txt"), "untouched\n");
        Path link = WorkspaceTestLinks.dir(sessionDir(base).resolve("escape"), outside);
        try {
            JsonNode fresh = parse(tools(base).writeFile("escape/x.md", "x"));           // 链接后面新建
            JsonNode existing = parse(tools(base).writeFile("escape/existing.txt", "x")); // 覆盖链接后面已有的文件

            assertFalse(fresh.path("ok").asBoolean(), "链接指向会话文件夹外必须拒: " + fresh);
            assertFalse(existing.path("ok").asBoolean(), "已有的也不许: " + existing);
            try (Stream<Path> files = Files.list(outside)) {
                assertEquals(List.of("existing.txt"), files.map(p -> p.getFileName().toString()).toList(),
                    "链接指向的外部目录里不许多出文件");
            }
            assertEquals("untouched\n", Files.readString(outside.resolve("existing.txt")), "外面的文件不许被改");
        } finally {
            Files.delete(link);
        }
    }

    @Test
    void aListingFailureIsReportedNotDisguisedAsAnEmptyList(@TempDir Path base) throws Exception {
        // 多审第 1 席 S1-04：盘上读不出来的时候 list_files 不能回「还没有文件」（模型会以为文件丢了再去重写）
        WorkspaceStore broken = new WorkspaceStore(base, TENANT, USER, THREAD) {
            @Override
            public java.util.List<com.smartdock.assistant.engine.workspace.WorkspaceFile> list() {
                throw new com.smartdock.assistant.engine.workspace.WorkspaceFileException(500, "列文件失败：盘上读不出来，请稍后再试");
            }
        };

        JsonNode out = parse(tools(base, broken).listFiles());

        assertFalse(out.path("ok").asBoolean(), out.toString());
        assertEquals("SYSTEM", out.path("errorType").asText());
        assertEquals("列文件失败：盘上读不出来，请稍后再试", rejectMsg(out), "把存储层的人话原样带给模型");
    }

    @Test
    void listingAnEmptySessionCreatesNothingOnDisk(@TempDir Path base) throws Exception {
        // 「助手列过也算访问」不能顺手把空会话的目录建出来：从没写过文件的会话，盘上不该长出文件夹
        JsonNode out = parse(tools(base).listFiles());

        assertTrue(out.path("ok").asBoolean(), out.toString());
        assertEquals(0, out.path("files").size());
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, THREAD)), "列目录不建目录");
        assertFalse(Files.exists(WorkspacePaths.userRoot(base, TENANT, USER)), "连上级目录也不建");
    }

    private static WorkspaceWriteTools tools(Path base, WorkspaceStore store) {
        return new WorkspaceWriteTools(new ToolIdentity(USER, TENANT, ToolIdentity.LEVEL_MEMBER, null), store);
    }

    /** W3c（运行环境板裁定 10）：.zip 是压缩包（二进制）——写 / 改碰它给 ARCHIVE_NOT_TEXT 那句；.py 照常能写能改 */
    @Test
    void zipIsNotWritableAsTextButPyIs(@TempDir Path base) throws Exception {
        WorkspaceWriteTools t = tools(base);

        JsonNode py = parse(t.writeFile("script.py", "print('你好')\n"));
        assertTrue(py.path("ok").asBoolean(), ".py 能写: " + py);
        JsonNode pyEdit = parse(t.editFile("script.py", "print('你好')", "print('再见')"));
        assertTrue(pyEdit.path("ok").asBoolean(), ".py 能改: " + pyEdit);

        for (String p : new String[] {"包.zip", "a/b.zip"}) {
            JsonNode write = parse(t.writeFile(p, "text"));
            assertFalse(write.path("ok").asBoolean(), ".zip 不许当纯文本写: " + p);
            assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT, rejectMsg(write), p + " → " + write);
            JsonNode edit = parse(t.editFile(p, "a", "b"));
            assertFalse(edit.path("ok").asBoolean(), ".zip 不许当纯文本改: " + p);
            assertEquals(WorkspacePaths.ARCHIVE_NOT_TEXT, rejectMsg(edit), p + " → " + edit);
        }
        Files.createDirectories(sessionDir(base));
        try (Stream<Path> files = Files.walk(sessionDir(base))) {
            assertTrue(files.filter(Files::isRegularFile).allMatch((f) -> f.getFileName().toString().endsWith(".py")),
                "被拒的 .zip 一个都不落盘");
        }
    }
}
