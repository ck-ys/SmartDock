package com.smartdock.assistant.engine.workspace;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 助手会话工作区路径规则（写文件拍板板 2026-12-04，Q1 / Q2 / Q8）。
 *
 * <p>布局：会话文件在 {@code <工作区根>/s/<租户>/<用户>/<会话>/}（与驱逐归档同一棵树，{@code read_file}
 * 的根就是它）；留底在 {@code <工作区根>/backup/<租户>/<用户>/<会话>/}，<b>在会话文件夹外面</b>——
 * 这样写工具按路径怎么拼都够不到留底。</p>
 *
 * <p>本类只做两件事：拼目录（{@code safeSegment} 与工厂同口径，单一真源）和校路径（防线 ②）。
 * 校验失败一律抛 {@link WorkspaceFileException#badRequest(String)}（接口层 400，工具层转人话 JSON）。</p>
 */
public final class WorkspacePaths {

    /** 会话文件根（与驱逐归档同一个 s 树） */
    public static final String SESSION_DIR = "s";
    /** 留底根（会话文件夹外的兄弟目录） */
    public static final String BACKUP_DIR = "backup";
    /** 回收站根（会话文件整理 Q1，2026-12-17）：会话可见目录外的兄弟目录，不列、不计数、不算配额 */
    public static final String TRASH_DIR = "trash";
    /** 框架驱逐中间件的落盘目录：属于系统，不列、不写、读接口也拒 */
    public static final String RESERVED_DIR = "large_tool_results";
    /** 子智能体工作区子目录（项目工作区批次，2026-12-20）：{@code <工作区>/subagents/<父任务号>/<slug>/} */
    public static final String SUBAGENT_DIR = "subagents";
    /** 子智能体 slug 口径（与计划 §3.1 的校验正则同源）：小写字母数字开头，后接字母数字/_/-，总长 1-48 */
    public static final Pattern SUBAGENT_SLUG = Pattern.compile("^[a-z0-9][a-z0-9_-]{0,47}$");
    /** 能写 / 能读的纯文本类型（Q9 防线 ⑤；W3c 裁定 10 加 py：用户上传的脚本能存、能当文本读 / 写 / 改） */
    public static final Set<String> ALLOWED_EXTENSIONS = Set.of("md", "csv", "json", "py", "txt");
    /**
     * 文档类型（写文件总板 v1.2 Q1-2 / Q6-1）：能上传、能另存、能下载预览；
     * 不能当纯文本写、不能当纯文本读——要动它走文档工具箱（另存一个新文件）。
     */
    public static final Set<String> DOCUMENT_EXTENSIONS = Set.of("xlsx", "docx", "pptx", "ppt", "pdf");
    /**
     * 图片类型（预览页重做 Q8-3，2026-12-07）：能上传、能下载、能在右栏和放大层按图显示；
     * <b>不能当纯文本写 / 读</b>（二进制），助手要动它只能另存一张新图。
     *
     * <p>只收浏览器原生能显示的三种：{@code png / jpg / jpeg}。{@code svg} 有意不收——
     * SVG 里可以带 {@code <script>}，当附件下载没问题，但只要哪天有人在页面里内联它就多一条
     * 注入面；本仓的图片预览只认位图。</p>
     */
    public static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg");
    /**
     * 压缩包类型（W3c / 运行环境板裁定 10，2026-12-08）：能上传、能下载、脚本产出的能交回；
     * <b>不能当纯文本写 / 改 / 读</b>（二进制）——要打包 / 解包让助手跑脚本（zip / unzip，或 python 的 zipfile）。
     *
     * <p>先只认 {@code zip}（板上 B.3 明确不做 rar / 7z / tar.gz，要加再说）。</p>
     */
    public static final Set<String> ARCHIVE_EXTENSIONS = Set.of("zip");
    /** 会话文件夹认的全部类型 = 纯文本 ＋ 文档 ＋ 图片 ＋ 压缩包 */
    public static final Set<String> SERVED_EXTENSIONS;
    /** 类型不符时的两句人话：纯文本写 / 全类型。名单从集合拼（Set 遍历顺序不定：排序后再拼，句子才稳定） */
    private static final String TEXT_ONLY_HINT = "只支持纯文本文件（" + String.join(" / ", sorted(ALLOWED_EXTENSIONS)) + "）";
    private static final String SERVED_HINT =
        "只支持纯文本（" + String.join(" / ", sorted(ALLOWED_EXTENSIONS)) + "）、文档（"
            + String.join(" / ", sorted(DOCUMENT_EXTENSIONS)) + "）、图片（"
            + String.join(" / ", sorted(IMAGE_EXTENSIONS)) + "）和压缩包（"
            + String.join(" / ", sorted(ARCHIVE_EXTENSIONS)) + "）";
    /** 用纯文本的写 / 改去碰文档：明说该走文档工具箱（别让人以为是文件名写错了） */
    public static final String DOCUMENT_NOT_TEXT =
        "Excel / Word / PPT / PDF 是文档，不能当纯文本写或改；要处理它请用 doc_toolbox（改完另存一个新文件）";
    /** 用纯文本的写 / 改去碰图片：说清图片是二进制 */
    public static final String IMAGE_NOT_TEXT =
        "图片是二进制文件，不能当纯文本写或改；要换图请另存一个新的图片文件";
    /** 用纯文本的写 / 改去碰压缩包（W3c）：说清它是二进制、指到脚本那条路 */
    public static final String ARCHIVE_NOT_TEXT =
        String.join(" / ", sorted(ARCHIVE_EXTENSIONS))
            + " 是压缩包（二进制），不能当纯文本写或改；要打包 / 解包请让助手跑脚本（zip / unzip，或 python 的 zipfile）";

    static {
        Set<String> all = new HashSet<>(ALLOWED_EXTENSIONS);
        all.addAll(DOCUMENT_EXTENSIONS);
        all.addAll(IMAGE_EXTENSIONS);
        all.addAll(ARCHIVE_EXTENSIONS);
        SERVED_EXTENSIONS = Collections.unmodifiableSet(all);
    }
    /** Windows 保留设备名（写成 CON.md 这类文件在 Windows 上会直接失败，先拒） */
    private static final Set<String> WINDOWS_RESERVED = Set.of(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");
    private static final int MAX_SEGMENT = 80;
    /** 超长的段：留前这么多位可读的前缀，其余用摘要代替（前缀 ＋ ~ ＋ 31 位十六进制 = 80） */
    private static final int LONG_HEAD = 48;
    private static final int MAX_DEPTH = 3;
    private static final int MAX_TOTAL = 200;

    private WorkspacePaths() {
    }

    /** 会话文件目录：{@code s/<租户>/<用户>/<会话>} */
    public static Path sessionDir(Path base, String tenantId, Long userId, String threadId) {
        return base.resolve(SESSION_DIR).resolve(safeSegment(tenantId))
            .resolve(String.valueOf(userId == null ? 0L : userId)).resolve(safeSegment(threadId));
    }

    /** 子智能体 slug 合法性（与 WP-A 定义服务校验同一正则；合法才允许拿来做目录段） */
    public static boolean isValidSubagentSlug(String slug) {
        return slug != null && SUBAGENT_SLUG.matcher(slug).matches();
    }

    /**
     * 子智能体会话文件目录（项目工作区批次）：{@code s/<租户>/<用户>/<工作区>/subagents/<父任务号>/<slug>}。
     *
     * <p>为什么要多一层父任务号：项目里多条任务共享同一个 {@code parentWorkspaceKey}，
     * 同项目两条任务派同名 slug 时若只按 slug 拼目录会互串文件；父任务号单独一段即天然隔离。
     * 父任务号可能含 {@code .} 等非 [A-Za-z0-9_-] 字符，需过一次 {@link #safeSegment(String)}；
     * 外层 {@code sessionDir} 已对 {@code parentWorkspaceKey} 转义一次，这里传原始 key，不二次转义。</p>
     */
    public static Path subagentSessionDir(Path base, String tenantId, Long userId,
                                          String parentWorkspaceKey, String parentThreadId, String slug) {
        requireSlug(slug);
        if (parentThreadId == null || parentThreadId.isBlank()) {
            throw new IllegalArgumentException("父会话标识不能为空");
        }
        return sessionDir(base, tenantId, userId, parentWorkspaceKey)
            .resolve(SUBAGENT_DIR).resolve(safeSegment(parentThreadId)).resolve(slug);
    }

    /** 子智能体留底目录：{@code backup/<租户>/<用户>/<工作区>/subagents/<父任务号>/<slug>} */
    public static Path subagentBackupDir(Path base, String tenantId, Long userId,
                                         String parentWorkspaceKey, String parentThreadId, String slug) {
        requireSlug(slug);
        if (parentThreadId == null || parentThreadId.isBlank()) {
            throw new IllegalArgumentException("父会话标识不能为空");
        }
        return backupDir(base, tenantId, userId, parentWorkspaceKey)
            .resolve(SUBAGENT_DIR).resolve(safeSegment(parentThreadId)).resolve(slug);
    }

    /**
     * 旧 5 参重载：委托 {@code parentWorkspaceKey=parentThreadId}（兼容旧调用 / 旧测试编译）。
     * 落盘路径已是新布局 {@code <parent>/subagents/<safe(parent)>/<slug>}，旧断言需同步更新。
     */
    public static Path subagentSessionDir(Path base, String tenantId, Long userId, String parentThreadId, String slug) {
        return subagentSessionDir(base, tenantId, userId, parentThreadId, parentThreadId, slug);
    }

    /** 旧 5 参重载：委托 {@code parentWorkspaceKey=parentThreadId}（落盘路径为新布局） */
    public static Path subagentBackupDir(Path base, String tenantId, Long userId, String parentThreadId, String slug) {
        return subagentBackupDir(base, tenantId, userId, parentThreadId, parentThreadId, slug);
    }

    private static void requireSlug(String slug) {
        if (!isValidSubagentSlug(slug)) {
            throw new IllegalArgumentException("子智能体标识不合法：" + slug);
        }
    }

    /** 留底目录：{@code backup/<租户>/<用户>/<会话>}（会话文件夹外面） */
    public static Path backupDir(Path base, String tenantId, Long userId, String threadId) {
        return base.resolve(BACKUP_DIR).resolve(safeSegment(tenantId))
            .resolve(String.valueOf(userId == null ? 0L : userId)).resolve(safeSegment(threadId));
    }

    /** 本用户全部会话文件的根（配额按用户统计用） */
    public static Path userRoot(Path base, String tenantId, Long userId) {
        return base.resolve(SESSION_DIR).resolve(safeSegment(tenantId)).resolve(String.valueOf(userId == null ? 0L : userId));
    }

    /** 本用户全部留底的根（配额按用户统计用） */
    public static Path userBackupRoot(Path base, String tenantId, Long userId) {
        return base.resolve(BACKUP_DIR).resolve(safeSegment(tenantId)).resolve(String.valueOf(userId == null ? 0L : userId));
    }

    /** 会话回收站目录：{@code trash/<租户>/<用户>/<会话>}（会话可见目录之外） */
    public static Path trashDir(Path base, String tenantId, Long userId, String threadId) {
        return base.resolve(TRASH_DIR).resolve(safeSegment(tenantId))
            .resolve(String.valueOf(userId == null ? 0L : userId)).resolve(safeSegment(threadId));
    }

    /** 回收站单条目录：{@code trash/<租户>/<用户>/<会话>/<trashKey>}（trashKey 是 UUID 字符串，净化后原样） */
    public static Path trashItemDir(Path base, String tenantId, Long userId, String threadId, String trashKey) {
        return trashDir(base, tenantId, userId, threadId).resolve(safeSegment(trashKey));
    }

    /** 本用户全部回收站的根（个人数据清除 / 统计按用户归并用） */
    public static Path userTrashRoot(Path base, String tenantId, Long userId) {
        return base.resolve(TRASH_DIR).resolve(safeSegment(tenantId)).resolve(String.valueOf(userId == null ? 0L : userId));
    }

    /**
     * 路径段净化（多审二轮第 3 席 S3-5：不许撞车）：字母、数字、{@code _-} 原样留；别的字符一律编成
     * 「{@code ~}＋六位十六进制」（{@code ~} 自己也编）——两个不同的号永远映射到两个不同的目录名。
     * 固定六位是有讲究的：字母数字本身就是十六进制字符，变长的编码会和后面的原样字符连成一串、分不清。
     * 空段给 anon。编码后超过 80 个字符的，取前 48 个字符＋{@code ~}＋整段的 SHA-256 前 31 位：
     * 长号只在后面几位不同时也不会撞。纯数字的租户号、uuid 会话号原样（现有目录和锁的键不变）。
     */
    public static String safeSegment(String raw) {
        if (raw == null || raw.isBlank()) {
            return "anon";
        }
        StringBuilder encoded = new StringBuilder(raw.length() + 16);
        raw.codePoints().forEach(cp -> {
            if ((cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') || (cp >= '0' && cp <= '9')
                || cp == '_' || cp == '-') {
                encoded.appendCodePoint(cp);
            } else {
                encoded.append('~');
                String hex = Integer.toHexString(cp);
                for (int i = hex.length(); i < 6; i++) {
                    encoded.append('0');
                }
                encoded.append(hex);
            }
        });
        if (encoded.length() <= MAX_SEGMENT) {
            return encoded.toString();
        }
        return encoded.substring(0, LONG_HEAD) + "~" + sha256Hex(encoded.toString()).substring(0, MAX_SEGMENT - LONG_HEAD - 1);
    }

    private static String sha256Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("JDK 缺 SHA-256", e);
        }
    }

    /**
     * 从「会话文件夹」反推工作区根（{@code s/<租户>/<用户>/<会话>} 往上四层）。
     * 工厂里拿到的是会话文件夹，而留底要用根；层数不够时原样返回（测试里传 {@code .} 也安全）。
     */
    public static Path baseOf(Path threadWorkspace) {
        Path p = threadWorkspace.toAbsolutePath().normalize();
        for (int i = 0; i < 4 && p.getParent() != null; i++) {
            p = p.getParent();
        }
        return p;
    }

    /** 写工具用（write_file / edit_file）：校验并返回规范化后的相对路径（正斜杠）。只收纯文本。 */
    public static String normalizeWritePath(String raw) {
        return normalize(raw, ALLOWED_EXTENSIONS, TEXT_ONLY_HINT);
    }

    /** 只读接口 / 列版本 / 下载 / 恢复用：纯文本和文档都收。缺扩展名等照样拒。 */
    public static String normalizeReadPath(String raw) {
        return normalize(raw, SERVED_EXTENSIONS, SERVED_HINT);
    }

    /** 上传用（网页端往会话文件夹里传文件）：纯文本和文档都收，字节原样落盘。 */
    public static String normalizeUploadPath(String raw) {
        return normalize(raw, SERVED_EXTENSIONS, SERVED_HINT);
    }

    /**
     * 网页端上传的文件名：用户电脑上的名字不归我们管，所以<b>能修的就修、修不了的才拒</b>
     * （写文件总板 v1.2 Q13-1，2026-12-06）。
     *
     * <ul>
     *   <li>文件名里不许带目录（浏览器给的 {@code File.name} 本来就只有文件名；带了说明客户端在拼路径，
     *       这种直接拒，不猜它想去哪）；</li>
     *   <li>不许出现的字符换成 {@code _}（而不是整次拒绝——用户控制不了自己的文件名）；</li>
     *   <li>隐藏文件名去掉开头的点、首尾的空格和点去掉；Windows 保留设备名（NUL.txt 之类）前面加 {@code _}；</li>
     *   <li>太长就截前缀、<b>后缀保住</b>（否则落盘失败或者变成另一种文件）；</li>
     *   <li><b>扩展名不对不静默改</b>：改了就变成「帮你把 .zip 改名成 .xlsx」，用户会以为能读。
     *       这种只有拒绝一条路，话里说清认哪些。</li>
     * </ul>
     *
     * @throws WorkspaceFileException 400 类型不对 / 名字清理完是空的
     */
    public static String uploadName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw WorkspaceFileException.badRequest("上传的文件没有名字");
        }
        String s = raw.trim();
        if (s.indexOf('/') >= 0 || s.indexOf('\\') >= 0) {
            throw WorkspaceFileException.badRequest("上传的文件名不能带目录（只传文件名，文件会落到本会话文件夹里）");
        }
        String name = s;
        int dot = name.lastIndexOf('.');
        String ext = dot <= 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (ext.isEmpty() || !SERVED_EXTENSIONS.contains(ext)) {
            throw WorkspaceFileException.badRequest(SERVED_HINT
                + (ext.isEmpty() ? "（文件名要带扩展名）" : "，不能传 ." + ext));
        }
        StringBuilder clean = new StringBuilder(name.length());
        name.substring(0, dot).codePoints().forEach(cp -> {
            boolean keep = (cp >= 'A' && cp <= 'Z') || (cp >= 'a' && cp <= 'z') || (cp >= '0' && cp <= '9')
                || Character.isLetter(cp) || cp == ' ' || cp == '_' || cp == '-' || cp == '(' || cp == ')'
                || cp == '.';
            clean.appendCodePoint(keep ? cp : '_');
        });
        String stem = clean.toString().replaceAll("^[\\s.]+", "").replaceAll("[\\s.]+$", "");
        if (stem.isEmpty()) {
            throw WorkspaceFileException.badRequest("上传的文件名清理之后是空的：换一个有名字的文件");
        }
        if (WINDOWS_RESERVED.contains(stem.trim().toUpperCase(Locale.ROOT))) {
            stem = "_" + stem;
        }
        int maxStem = MAX_SEGMENT - ext.length() - 1;
        if (stem.length() > maxStem) {
            int cut = maxStem;
            if (Character.isLowSurrogate(stem.charAt(cut))) {
                cut--;
            }
            stem = stem.substring(0, cut);
        }
        return normalizeUploadPath(stem + "." + ext);
    }

    /** 文档工具箱另存用：只收文档白名单里的类型。 */
    public static String normalizeDocumentPath(String raw) {
        return normalize(raw, DOCUMENT_EXTENSIONS,
            "另存出来的必须是 " + String.join(" / ", sorted(DOCUMENT_EXTENSIONS)) + " 文档之一");
    }

    /**
     * 文件或目录通用路径（会话文件整理 Q1，2026-12-17：改名 / 移动 / 删除的 {@code path} 入参）。
     * 规则与读写同一套（相对路径、最多三层、拒绝 {@code ..} / 绝对路径 / 系统保留名 / 非法段），
     * 但不查扩展名——目录没有扩展名；文件扩展名是否认得出由 {@code list()} 的白名单决定（改名时另校）。
     */
    public static String normalizeAnyPath(String raw) {
        if (raw == null || raw.isBlank()) {
            throw WorkspaceFileException.badRequest("文件路径不能为空");
        }
        String s = raw.trim().replace('\\', '/');
        if (s.startsWith("/") || s.matches("^[A-Za-z]:.*")) {
            throw WorkspaceFileException.badRequest("只能操作本会话文件夹里的文件，不能用绝对路径");
        }
        String[] parts = s.split("/", -1);
        List<String> segments = new ArrayList<>();
        for (String part : parts) {
            if ("..".equals(part)) {
                throw WorkspaceFileException.badRequest("路径里不能带 ..（不能跑到会话文件夹外面）");
            }
            segments.add(part);
        }
        if (segments.size() > MAX_DEPTH) {
            throw WorkspaceFileException.badRequest("文件名不合法：最多三层目录（a/b/c.txt）");
        }
        String first = segments.get(0);
        if (first.equalsIgnoreCase(RESERVED_DIR)) {
            throw WorkspaceFileException.badRequest(RESERVED_DIR + " 是系统目录，不能操作，也不会出现在文件清单里");
        }
        for (String seg : segments) {
            checkSegment(seg);
        }
        if (s.length() > MAX_TOTAL) {
            throw WorkspaceFileException.badRequest("文件名不合法：整条路径超过 " + MAX_TOTAL + " 个字符");
        }
        return String.join("/", segments);
    }

    /**
     * 目录路径（新建文件夹的 {@code path}、移动的 {@code targetDir}）：在通用规则上再限目录层数 ≤ 2
     * （与 {@link WorkspaceDirs#MAX_DIR_DEPTH} 一致；超了回 422 {@link WorkspaceDirs#DIR_LIMIT_MESSAGE}，
     * 不是路径拼法的 400——两层门说的是两件事）。
     */
    public static String normalizeDirPath(String raw) {
        if (raw == null || raw.isBlank()) {
            throw WorkspaceFileException.badRequest("文件夹路径不能为空");
        }
        String s = raw.trim().replace('\\', '/');
        if (s.startsWith("/") || s.matches("^[A-Za-z]:.*")) {
            throw WorkspaceFileException.badRequest("只能操作本会话文件夹里的文件，不能用绝对路径");
        }
        String[] parts = s.split("/", -1);
        List<String> segments = new ArrayList<>();
        for (String part : parts) {
            if ("..".equals(part)) {
                throw WorkspaceFileException.badRequest("路径里不能带 ..（不能跑到会话文件夹外面）");
            }
            segments.add(part);
        }
        if (segments.size() > WorkspaceDirs.MAX_DIR_DEPTH) {
            throw new WorkspaceFileException(422, WorkspaceDirs.DIR_LIMIT_MESSAGE);
        }
        String first = segments.get(0);
        if (first.equalsIgnoreCase(RESERVED_DIR)) {
            throw WorkspaceFileException.badRequest(RESERVED_DIR + " 是系统目录，不能操作，也不会出现在文件清单里");
        }
        for (String seg : segments) {
            checkSegment(seg);
        }
        if (s.length() > MAX_TOTAL) {
            throw WorkspaceFileException.badRequest("文件名不合法：整条路径超过 " + MAX_TOTAL + " 个字符");
        }
        return String.join("/", segments);
    }

    /**
     * 改名 / 移动后的新名字（单段，不带目录）：拒绝 {@code /}、{@code \}、{@code .}、{@code ..} 与系统保留名；
     * 文件还得是会话认得的类型（否则改完在清单里看不见它了，等于弄丢）。
     */
    public static String normalizeRenameName(String raw, boolean isDir) {
        if (raw == null || raw.isBlank()) {
            throw WorkspaceFileException.badRequest("新名字不能为空");
        }
        String name = raw.trim();
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0) {
            throw WorkspaceFileException.badRequest("新名字只能是一个名字，不能带目录（/ 或 \\）");
        }
        if (".".equals(name) || "..".equals(name) || name.contains("..")) {
            throw WorkspaceFileException.badRequest("新名字不合法：不能带 ..");
        }
        if (isDir && name.equalsIgnoreCase(RESERVED_DIR)) {
            throw WorkspaceFileException.badRequest(RESERVED_DIR + " 是系统目录，不能叫这个名字");
        }
        checkSegment(name);
        if (!isDir) {
            int dot = name.lastIndexOf('.');
            String ext = dot <= 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (ext.isEmpty() || !SERVED_EXTENSIONS.contains(ext)) {
                throw WorkspaceFileException.badRequest("新名字" + SERVED_HINT
                    + (ext.isEmpty() ? "（文件名要带扩展名）" : "，不能是 ." + ext));
            }
        }
        return name;
    }

    /** 按扩展名认文档（纯路径判断，不碰盘） */
    public static boolean isDocument(String path) {
        return hasExtIn(path, DOCUMENT_EXTENSIONS);
    }

    /** 按扩展名认图片（预览页重做 Q8-3）：png / jpg / jpeg */
    public static boolean isImage(String path) {
        return hasExtIn(path, IMAGE_EXTENSIONS);
    }

    /** 按扩展名认压缩包（W3c 裁定 10）：zip（写法照 isImage） */
    public static boolean isArchive(String path) {
        return hasExtIn(path, ARCHIVE_EXTENSIONS);
    }

    /** 扩展名集合排序成稳定的串（Set 遍历顺序不定；hint / 名单从集合拼时先排） */
    private static List<String> sorted(Set<String> exts) {
        return exts.stream().sorted().toList();
    }

    private static boolean hasExtIn(String path, Set<String> exts) {
        if (path == null) {
            return false;
        }
        String name = fileName(path);
        int dot = name.lastIndexOf('.');
        return dot > 0 && exts.contains(name.substring(dot + 1).toLowerCase(Locale.ROOT));
    }

    /** 路径里的文件名（下载时写 Content-Disposition 用）。 */
    public static String fileName(String path) {
        int slash = path == null ? -1 : path.lastIndexOf('/');
        return slash < 0 ? String.valueOf(path) : path.substring(slash + 1);
    }

    private static String normalize(String raw, Set<String> allowed, String hint) {
        if (raw == null || raw.isBlank()) {
            throw WorkspaceFileException.badRequest("文件路径不能为空");
        }
        String s = raw.trim().replace('\\', '/');
        if (s.startsWith("/") || s.matches("^[A-Za-z]:.*")) {
            throw WorkspaceFileException.badRequest("只能写本会话文件夹里的文件，不能用绝对路径");
        }
        String[] parts = s.split("/", -1);
        List<String> segments = new ArrayList<>();
        for (String part : parts) {
            if ("..".equals(part)) {
                throw WorkspaceFileException.badRequest("路径里不能带 ..（不能跑到会话文件夹外面）");
            }
            segments.add(part);
        }
        if (segments.size() > MAX_DEPTH) {
            throw WorkspaceFileException.badRequest("文件名不合法：最多三层目录（a/b/c.txt）");
        }
        // 扩展名先查（x. / x / x.md.html 一律按「不支持的类型」回话，别让用户以为是文件名错）
        String name = segments.get(segments.size() - 1);
        int dot = name.lastIndexOf('.');
        String ext = dot <= 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        if (ext.isEmpty() || !allowed.contains(ext)) {
            if (allowed == ALLOWED_EXTENSIONS) {
                if (DOCUMENT_EXTENSIONS.contains(ext)) {
                    throw WorkspaceFileException.badRequest(DOCUMENT_NOT_TEXT);
                }
                if (IMAGE_EXTENSIONS.contains(ext)) {
                    throw WorkspaceFileException.badRequest(IMAGE_NOT_TEXT);
                }
                if (ARCHIVE_EXTENSIONS.contains(ext)) {
                    throw WorkspaceFileException.badRequest(ARCHIVE_NOT_TEXT);
                }
            }
            throw WorkspaceFileException.badRequest(hint
                + (ext.isEmpty() ? "（文件名要带扩展名）" : "，不能写 ." + ext));
        }
        String first = segments.get(0);
        if (first.equalsIgnoreCase(RESERVED_DIR)) {
            throw WorkspaceFileException.badRequest(RESERVED_DIR + " 是系统目录，不能往里写，也不会出现在文件清单里");
        }
        for (String seg : segments) {
            checkSegment(seg);
        }
        if (s.length() > MAX_TOTAL) {
            throw WorkspaceFileException.badRequest("文件名不合法：整条路径超过 " + MAX_TOTAL + " 个字符");
        }
        return String.join("/", segments);
    }

    private static void checkSegment(String seg) {
        if (seg.isEmpty()) {
            throw WorkspaceFileException.badRequest("文件名不合法：路径里不能有空段");
        }
        if (".".equals(seg)) {
            throw WorkspaceFileException.badRequest("文件名不合法：不能带 . 段");
        }
        String trimmed = seg.trim();
        if (!trimmed.equals(seg)) {
            throw WorkspaceFileException.badRequest("文件名不合法：首尾不能是空格（" + seg + "）");
        }
        if (seg.startsWith(".") || seg.endsWith(".")) {
            throw WorkspaceFileException.badRequest("文件名不合法：不能以 . 开头或结尾（" + seg + "）");
        }
        if (seg.contains("..")) {
            throw WorkspaceFileException.badRequest("文件名不合法：不能有连续两个点（" + seg + "）");
        }
        if (seg.length() > MAX_SEGMENT) {
            throw WorkspaceFileException.badRequest("文件名不合法：每一段最多 " + MAX_SEGMENT + " 个字符（" + seg + "）");
        }
        for (int i = 0; i < seg.length(); i++) {
            char c = seg.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == ' ' || c == '_' || c == '-' || c == '(' || c == ')' || c == '.')) {
                throw WorkspaceFileException.badRequest("文件名不合法：只能有字母、数字、空格和 _-().（" + seg + "）");
            }
        }
        int dot = seg.indexOf('.');
        // 设备名和扩展名之间夹着空格的（NUL .txt）Windows 也按设备名处理、落盘失败：先去掉空格再比
        String stem = (dot < 0 ? seg : seg.substring(0, dot)).trim().toUpperCase(Locale.ROOT);
        if (WINDOWS_RESERVED.contains(stem)) {
            throw WorkspaceFileException.badRequest("文件名不合法：" + seg + " 是 Windows 保留设备名");
        }
    }
}
