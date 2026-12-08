package org.dromara.test.assistant;

import com.smartdock.assistant.engine.tools.WorkspaceReadTools;
import com.smartdock.assistant.engine.workspace.WorkspacePaths;
import com.smartdock.assistant.engine.workspace.WorkspaceStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 会话文件夹读三件（写文件总板 v1.2 Q3-2，2026-12-06：官方 FilesystemTool 上的薄壳）的契约。
 *
 * <p>守四件事：①读得到——相对路径、归档回读、分页都走官方实现；②越界一律拒（绝对路径 / .. / 符号链接 /
 * 目录联接 / 会话文件夹自己被换成链接）；③二进制文档不吐 base64，给人话；④读不到给人话，不给异常。</p>
 *
 * <p><b>与旧版（题7 案1 自研 read_file）的差别，测试范围跟着变</b>：旧版给每行加行号、按 6 万字符封顶；
 * 官方实现不加行号、一页默认 16000 个字符（最多 32000）、用 char_offset 续读。所以旧断言「带行号」
 * 「offset=5 续读提示」换成「官方分页提示 + 拼起来等于原文」。越界类断言一条没少。</p>
 *
 * <p>纯函数单测（@Tag("local")）：只碰临时目录，不依赖 Spring 与数据库。</p>
 */
@Tag("local")
class WorkspaceReadToolsTest {

    private static final String TENANT = "000000";
    private static final Long USER = 7L;
    private static final String THREAD = "th-read-tools";

    @TempDir
    Path base;

    private WorkspaceStore store;
    private WorkspaceReadTools tools;
    private Path session;

    @BeforeEach
    void setUp() {
        store = new WorkspaceStore(base, TENANT, USER, THREAD);
        tools = new WorkspaceReadTools(store);
        session = store.sessionDir();
    }

    private void put(String rel, String content) throws IOException {
        Path file = session.resolve(rel);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }

    private String read(String path, Integer offset, Integer limit, Integer charOffset, Integer maxChars) {
        return tools.readFile(path, offset, limit, charOffset, maxChars);
    }

    // ------------------------------------------------------------ ① 读得到

    @Test
    void readsARelativeFileFromTheSessionFolder() throws Exception {
        put("large_tool_results/agent-a/report.txt", "alpha\nbeta\ngamma\n");

        String out = read("large_tool_results/agent-a/report.txt", null, null, null, null);

        assertEquals("alpha\nbeta\ngamma", out.stripTrailing(), "读到正文（官方格式：不带行号）");
        assertFalse(out.contains("truncated"), "文件读完不该给续读提示: " + out);
    }

    /** 总板 STEP 1 点名要回归的那条链：超长工具结果被归档后，模型按占位提示里的路径读回来。
     *  归档文件的真实样子（官方驱逐中间件落的盘）：large_tool_results/<智能体>/<调用号>-<内容哈希>，没有扩展名。 */
    @Test
    void readsBackAnEvictedToolResultByThePathThePlaceholderGives() throws Exception {
        StringBuilder big = new StringBuilder();
        for (int i = 0; i < 3000; i++) {
            big.append("{\"row\":").append(i).append(",\"note\":\"第 ").append(i).append(" 行的中文说明\"},");
        }
        String archived = big.toString();
        String path = "large_tool_results/smartdock-assistant/call-7f3a-1b2c3d4e";
        put(path, archived);
        String hint = "[Output truncated. Continue with char_offset=";

        // 按官方分页一页一页读，直到读不完的提示消失；每页都要被字符预算封顶
        StringBuilder joined = new StringBuilder();
        String page = read(path, null, null, null, null);
        int pages = 0;
        while (true) {
            assertTrue(++pages <= 20, "分页不能没完没了");
            int at = page.indexOf(hint);
            if (at < 0) {
                joined.append(page);
                break;
            }
            assertTrue(page.length() < 17_000, "一页要被字符预算封顶，实际=" + page.length());
            // 官方在正文和续读提示之间垫了一个换行，拼回去时去掉
            assertTrue(page.charAt(at - 1) == '\n', "提示前面应当是官方垫的换行: " + page.substring(at - 5, at + 10));
            joined.append(page, 0, at - 1);
            int next = Integer.parseInt(page.substring(at + hint.length()).replaceAll("[^0-9].*", ""));
            page = read(path, null, null, next, null);
        }
        assertTrue(pages >= 3, "这么长的归档至少要分 3 页（实际 " + pages + " 页）");
        String got = joined.toString();
        int firstDiff = -1;
        for (int i = 0; i < Math.min(got.length(), archived.length()); i++) {
            if (got.charAt(i) != archived.charAt(i)) {
                firstDiff = i;
                break;
            }
        }
        final int diff = firstDiff;
        assertEquals(archived, got, () -> "各页拼起来 = 归档原文（中文按字符数接着数，不许切坏）；长度 " + got.length()
            + " vs " + archived.length() + "，第一处不同在第 " + diff + " 个字符"
            + (diff >= 0 ? "：读到「" + got.substring(Math.max(0, diff - 10), diff + 20)
                + "」原文「" + archived.substring(Math.max(0, diff - 10), diff + 20) + "」" : ""));
    }

    @Test
    void paginatesWithOffsetAndLimit() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 20; i++) {
            sb.append("line-").append(i).append('\n');
        }
        put("big.txt", sb.toString());

        String first = read("big.txt", 0, 5, null, null);
        assertEquals("line-1\nline-2\nline-3\nline-4\nline-5", first, "offset=0、limit=5 只读前 5 行");

        String second = read("big.txt", 5, 5, null, null);
        assertTrue(second.contains("line-6") && second.contains("line-10"), second);
        assertFalse(second.contains("line-5\n") || second.startsWith("line-5"), "第二页从第 6 行起: " + second);

        String beyond = read("big.txt", 100, 5, null, null);
        assertTrue(beyond.contains("读取失败") || beyond.contains("exceeds"), "越界 offset 给人话: " + beyond);
    }

    // ------------------------------------------------------------ ② 越界一律拒

    @Test
    void rejectsEscapesAndInvalidTargets() throws Exception {
        put("sub/ok.txt", "ok");
        Files.writeString(base.getParent().resolve("outside-read-test.txt"), "secret", StandardCharsets.UTF_8);

        assertTrue(read("../outside-read-test.txt", null, null, null, null).contains("越出"), ".. 逃逸必须拒");
        assertTrue(read("C:\\Windows\\win.ini", null, null, null, null).contains("绝对路径"), "Windows 盘符绝对路径必须拒");
        assertTrue(read("//server/share/x.txt", null, null, null, null).contains("绝对路径"), "UNC 路径必须拒");
        assertTrue(read("", null, null, null, null).contains("不能为空"), "空 path 给人话");
        assertTrue(read("sub", null, null, null, null).contains("不是文件"), "目录不给读");
        assertTrue(read("nope.txt", null, null, null, null).contains("读取失败"), "不存在给人话");
        assertTrue(read("sub\\ok.txt", null, null, null, null).contains("ok"), "反斜杠路径归一后可读");
    }

    /** 官方实现是「沙箱模式」：/etc/passwd 的意思是「会话文件夹根下的 etc/passwd」——不是去读本机的 /etc/passwd。
     *  搜内容 / 找文件回给模型的路径就是这种写法，所以这里不能拒，要照沙箱口径落到会话文件夹里。 */
    @Test
    void aPosixStylePathMeansTheSessionFolderRootNotTheHost() throws Exception {
        put("sub/ok.txt", "ok-inside");

        String host = read("/etc/passwd", null, null, null, null);
        assertTrue(host.contains("读取失败"), "会话文件夹里没有 etc/passwd：按不存在回: " + host);
        assertFalse(host.contains("root:"), "绝不能读到本机的 /etc/passwd");

        assertEquals("ok-inside", read("/sub/ok.txt", null, null, null, null), "/ 开头 = 会话文件夹根下的路径");
    }

    @Test
    void rejectsAFileLinkThatLeadsOutside() throws Exception {
        Path outside = base.getParent().resolve("read-link-target.txt");
        Files.writeString(outside, "secret-via-link", StandardCharsets.UTF_8);
        try {
            Files.createSymbolicLink(session.resolve("link.txt"), outside);
        } catch (Exception e) {
            // Windows 非开发者模式没有建符号链接的权限：跳过（越界主闸另由目录联接用例守）
            return;
        }
        String out = read("link.txt", null, null, null, null);
        assertTrue(out.contains("越出"), "符号链接指向会话文件夹外必须拒: " + out);
        assertFalse(out.contains("secret-via-link"));
    }

    /** 多审二轮第 1 席第 2 条 / 第 3 席第 3 条：会话文件夹自己被换成目录联接，助手侧 read_file 也要拒 */
    @Test
    void refusesWhenTheSessionFolderItselfWasSwappedForALink(@TempDir Path elsewhere) throws Exception {
        Files.writeString(elsewhere.resolve("secret.md"), "secret-through-swapped-folder", StandardCharsets.UTF_8);
        Path swapped = WorkspacePaths.sessionDir(base, TENANT, USER, "th-swapped-folder");
        Files.createDirectories(swapped.getParent());
        Path link = WorkspaceTestLinks.dir(swapped, elsewhere);
        try {
            WorkspaceReadTools swappedTools = new WorkspaceReadTools(new WorkspaceStore(base, TENANT, USER, "th-swapped-folder"));
            String out = swappedTools.readFile("secret.md", null, null);
            assertFalse(out.contains("secret-through-swapped-folder"), "会话文件夹被换成了链接：不许顺着读出去: " + out);
            assertTrue(out.contains("读取失败"), "要按读不到回: " + out);
            String grep = swappedTools.grepFiles("secret", null, null, null);
            assertFalse(grep.contains("secret-through-swapped-folder"), "搜内容同样不许顺着链接读出去: " + grep);
        } finally {
            Files.delete(link);
        }
    }

    // ------------------------------------------------------------ ③ 二进制文档

    @Test
    void binaryDocumentsAreRefusedWithAHintInsteadOfBase64() throws Exception {
        put("report.xlsx", "PK\u0003\u0004fake-office-bytes-\u00ff\u00fe\u0000");
        put("slides.pptx", "PK\u0003\u0004fake");
        put("notes.pdf", "%PDF-1.7 fake");

        for (String doc : new String[] {"report.xlsx", "slides.pptx", "notes.pdf"}) {
            String out = read(doc, null, null, null, null);
            assertTrue(out.contains("二进制文档"), doc + " 要明说是二进制文档: " + out);
            assertTrue(out.contains("doc_toolbox"), doc + " 要指路到文档工具箱: " + out);
            assertFalse(out.startsWith("UEsDB"), doc + " 不许吐 base64");
        }
    }

    // ------------------------------------------------------------ ④ 超长单行

    /** 题7 三席回修 P1 仍然成立：单行超长（紧凑 JSON 常见一行几十万字符）必须按字符预算分页——
     *  不截 = 一次回读把刚驱逐的结果整份塞回上下文，驱逐机制形同虚设。 */
    @Test
    void truncatesSingleHugeLine() throws Exception {
        StringBuilder sb = new StringBuilder(200_000);
        for (int i = 0; i < 200_000; i++) {
            sb.append('a');
        }
        put("huge.json", sb.toString());

        String out = read("huge.json", null, null, null, null);

        assertTrue(out.length() <= 17_000, "输出必须被一页的字符预算封顶，实际=" + out.length());
        assertTrue(out.contains("char_offset="), "要告诉模型怎么接着读: " + out.substring(Math.max(0, out.length() - 120)));
    }

    // ------------------------------------------------------------ ⑤ 搜内容 / 找文件

    @Test
    void grepFindsTextAndGlobFindsFiles() throws Exception {
        put("a.md", "hello world\nsecond line\n");
        put("sub/b.md", "hello again\n");
        put("c.txt", "nothing here\n");

        String grep = tools.grepFiles("hello", null, null, null);
        assertTrue(grep.contains("a.md:1:hello world"), grep);
        assertTrue(grep.contains("sub/b.md:1:hello again"), grep);
        assertFalse(grep.contains("c.txt"), "没命中的文件不出现: " + grep);
        assertEquals(2, grep.split("\n").length, "两条命中各占一行: " + grep);

        assertTrue(tools.grepFiles("second", null, "*.txt", null).contains("No matches"),
            "glob 过滤：second 只在 a.md 里，按 *.txt 过滤后应当没有");
        assertTrue(tools.grepFiles("again", "sub", null, null).contains("b.md:1:hello again"), "可以指定起始目录");

        String glob = tools.globFiles("**/*.md", null, null);
        assertTrue(glob.contains("a.md") && glob.contains("sub/b.md"), glob);
        assertFalse(glob.contains("c.txt"), "找文件按通配式过滤: " + glob);
        assertTrue(tools.globFiles("*.txt", null, null).contains("c.txt"));

        assertTrue(tools.grepFiles("hello", "no-such-dir", null, null).contains("No matches"), "起始目录不存在：按没搜到回");
        assertTrue(tools.globFiles("**/*.zzz", null, null).contains("No matching files"), "找不到：明说");
    }

    @Test
    void grepAndGlobDoNotFollowALinkedSubfolderOutside() throws Exception {
        put("inside.md", "needle inside\n");
        Path outsideDir = base.getParent().resolve("read-tools-outside-dir");
        Files.createDirectories(outsideDir);
        Files.writeString(outsideDir.resolve("leak.md"), "needle leaked\n", StandardCharsets.UTF_8);
        Path link = WorkspaceTestLinks.dir(session.resolve("linked"), outsideDir);
        try {
            String grep = tools.grepFiles("needle", null, null, null);
            assertTrue(grep.contains("inside.md:1:needle inside"), grep);
            assertFalse(grep.contains("leaked"), "链接指向的目录里的内容不许被搜出来: " + grep);

            String glob = tools.globFiles("**/*.md", null, null);
            assertFalse(glob.contains("leak.md"), "链接指向的目录里的文件不许被列出来: " + glob);
        } finally {
            Files.delete(link);
        }
    }

    /** 文档进了会话文件夹之后（上传的原件、文档工具箱另存的新文件），搜内容不许把它们的内部字节当文本搜出来：
     *  命中的那一「行」是文件的内部数据——真文件里是乱码，还会把别的命中挤出那份封顶的输出。文档归 doc_toolbox 读。
     *  两种文档各放一个：没压缩文字的 PDF、带没压缩条目的 Excel（「另存为」可能留没压缩的共享字符串表）。 */
    @Test
    void grepDoesNotReturnMatchesFromInsideDocuments() throws Exception {
        put("合同说明.pdf", "%PDF-1.4\n1 0 obj\n<< /Length 24 >>\nstream\nBT (合同金额 100) Tj ET\nendstream\nendobj\n%%EOF\n");
        putStored("报表.xlsx", "xl/sharedStrings.xml", "<sst><si><t>合同金额</t></si></sst>");
        put("纪要.md", "会上提到合同金额\n");

        String grep = tools.grepFiles("合同金额", null, null, null);
        assertTrue(grep.contains("纪要.md:1:会上提到合同金额"), "文本文件照常搜得到: " + grep);
        assertFalse(grep.contains(".pdf"), "PDF 里的命中不吐: " + grep);
        assertFalse(grep.contains(".xlsx"), "Excel 里的命中不吐: " + grep);
        assertEquals(1, grep.split("\n").length, "只该有纪要那一条: " + grep);

        // 起始路径直接指到一份文档上：同样按没搜到回
        assertTrue(tools.grepFiles("合同金额", "合同说明.pdf", null, null).contains("No matches"),
            "文档上搜不到文本文件的命中: " + tools.grepFiles("合同金额", "合同说明.pdf", null, null));
    }

    /** 官方把整份输出封在 16000 个字符内；一条命中行自己就超过这个数时，它只回「显示 0 条」——
     *  模型一条都拿不到，还被引导去「缩小范围」。单行几万字符在本仓是既定场景（见上面 truncatesSingleHugeLine）。
     *  所以每条命中只回命中处前后各一小段。
     *  夹具里不放英文双引号：官方走 ripgrep 那条路时解析输出不处理转义，行里一有双引号就被截断
     *  （上游缺陷，2026-12-06 实测；线上镜像没装 ripgrep 不受影响）——这里考的是本仓的裁窗，不替它背书。 */
    @Test
    void grepStillGivesTheMatchWhenOneLineIsHuge() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 1500; i++) {
            sb.append("第").append(i).append("行;备注=填充;");
        }
        String head = sb.toString();
        assertTrue(head.length() * 2 > 16_000, "夹具本身要超过官方的输出上限才是这道题: " + head.length());
        put("dump.log", head + "needle-in-the-middle" + head);

        String grep = tools.grepFiles("needle-in-the-middle", null, null, null);
        assertTrue(grep.contains("dump.log:1:"), "要回这一条命中: " + grep);
        assertTrue(grep.contains("needle-in-the-middle"), "命中处要在: " + grep);
        assertTrue(grep.length() < 2_000, "只回命中处前后一小段，实际回了 " + grep.length() + " 个字符");
        assertFalse(grep.contains("showing 0 of"), "不许是「显示 0 条」: " + grep);
    }

    /** 起始路径给的是「一个文件」时就只搜这个文件。官方走纯 Java 那条路时实际搜的是它所在的整个目录
     *  （LocalFilesystem.javaSearch：起始路径不是目录就把它的上级目录当根），走 ripgrep 那条路才只搜这个文件——
     *  两条路结果不一样，这里按工具说明的口径收口。 */
    @Test
    void grepOnASingleFileSearchesOnlyThatFile() throws Exception {
        put("a.md", "hello one\n");
        put("b.md", "hello two\n");

        String grep = tools.grepFiles("hello", "b.md", null, null);
        assertTrue(grep.contains("b.md:1:hello two"), "指定的那个文件要搜: " + grep);
        assertFalse(grep.contains("a.md"), "同一个目录里的别的文件不许被捎带搜出来: " + grep);
    }

    /**
     * 写一个带「没压缩条目」的 zip（STORED），里面的文字按原样摆在文件字节里——并且<b>整份文件的字节都是合法 UTF-8</b>。
     * 官方的纯 Java 搜索是按 UTF-8 把文件整份读出来再逐行找的，读到不合法的字节就把这个文件整个跳过
     * （普通 Excel 是压缩过的，必然读不出来）。夹具要是也被跳过，「Excel 里的命中不吐」那条断言就永远是真的、
     * 拆掉防线也不红（2026-12-06 变异 M7b 实测活下来的就是它）。所以时间钉死（月 / 时的高位会超过 0x7F）、
     * 内容加空格调到校验码 4 个字节都小于 0x80，最后自己核一遍前提。
     */
    private void putStored(String rel, String entry, String content) throws IOException {
        byte[] data = content.getBytes(StandardCharsets.UTF_8);
        CRC32 crc = new CRC32();
        for (int pad = 0; ; pad++) {
            crc.reset();
            crc.update(data);
            if ((crc.getValue() & 0x80808080L) == 0) {
                break;
            }
            data = (content + " ".repeat(pad + 1)).getBytes(StandardCharsets.UTF_8);
        }
        assertTrue(data.length < 128, "条目要短：大小的字节也得小于 0x80，实际 " + data.length);
        try (ZipOutputStream zout = new ZipOutputStream(Files.newOutputStream(session.resolve(rel)))) {
            ZipEntry e = new ZipEntry(entry);
            e.setMethod(ZipEntry.STORED);
            e.setSize(data.length);
            e.setCrc(crc.getValue());
            e.setTime(java.time.LocalDateTime.of(2026, 1, 5, 10, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
            zout.putNextEntry(e);
            zout.write(data);
            zout.closeEntry();
        }
        byte[] all = Files.readAllBytes(session.resolve(rel));
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
            .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            .decode(java.nio.ByteBuffer.wrap(all));
        assertTrue(Files.readAllLines(session.resolve(rel), StandardCharsets.UTF_8).stream().anyMatch(l -> l.contains(content)),
            "夹具前提：官方的纯 Java 搜索得能从这份 Excel 里读到那句话，否则上面的断言是空话");
    }

    // ------------------------------------------------------------ ⑥ 读也算访问

    @Test
    void readingCountsAsAccessToTheSessionFolder() throws Exception {
        put("a.md", "content\n");
        Files.setLastModifiedTime(session, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis() - 86_400_000L));

        read("a.md", null, null, null, null);

        long age = System.currentTimeMillis() - Files.getLastModifiedTime(session).toMillis();
        assertTrue(age < 60_000L, "读过之后会话文件夹的时间要拨到现在（30 天清理才不会误清），实际隔了 " + age + " 毫秒");
    }

    @Test
    void aConversationThatNeverWroteAnythingReadsAsNotFound() {
        WorkspaceReadTools fresh = new WorkspaceReadTools(new WorkspaceStore(base, TENANT, USER, "th-never-written"));
        assertTrue(fresh.readFile("a.md", null, null).contains("读取失败"), "没写过文件的会话：读什么都是不存在");
        assertFalse(Files.exists(WorkspacePaths.sessionDir(base, TENANT, USER, "th-never-written")), "读不许把会话文件夹建出来");
    }

    /**
     * W3c（运行环境板裁定 10，2026-12-08）：{@code .py} 进会话文件夹后，read_file / grep 当纯文本照常用；
     * {@code .zip} 在官方后缀表里本来就是 binary——read_file 给人话（本仓的 BINARY_HINT）、grep 不去搜它。
     * 官方 grep 按 UTF-8 整份读、读不出的文件整个跳过：真 zip 的压缩字节必不合法，等于自动不搜。
     */
    @Test
    void pyIsSearchedAsTextButZipIsBinaryForBothReadAndGrep() throws Exception {
        put("脚本.py", "print('你好')\n");
        putStored("打包.zip", "answer.txt", "greppable-secret");   // STORED：字节里明文摆着，前提自检保证官方搜索读得到

        // .py：读 / 搜照常
        assertTrue(read("脚本.py", null, null, null, null).contains("print('你好')"), ".py 当纯文本读");
        assertTrue(tools.grepFiles("print", "脚本.py", null, null).contains("脚本.py"), ".py 能被 grep");

        // .zip：read_file 走本仓的二进制话术（不给 base64）
        String zipRead = read("打包.zip", null, null, null, null);
        assertTrue(zipRead.contains("读取失败"), ".zip 不给正文: " + zipRead);
        assertTrue(zipRead.contains("二进制文档"), "要说清是二进制: " + zipRead);

        // .zip：grep 不去搜它（STORED 夹具的明文不吐出来）
        String zipGrep = tools.grepFiles("greppable-secret", "打包.zip", null, null);
        assertFalse(zipGrep.contains("打包.zip"), "grep 不许把 .zip 当文本搜: " + zipGrep);
    }
}
