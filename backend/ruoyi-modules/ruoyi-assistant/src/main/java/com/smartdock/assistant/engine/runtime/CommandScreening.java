package com.smartdock.assistant.engine.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 跑脚本前的两道名单（写文件总板 v1.2 Q14-1 / 验收 A30–A31，2026-12-06）。
 *
 * <p>板上原文：「第一层白名单：只放行固定可执行文件（python / node / ls / cat / head / tail / grep /
 * wc / sort / uniq / cut / jq / file…），参数还要过校验；不在名单里的命令直接拒绝，不问用户。
 * 第二层危险名单：即使白名单里的命令，命中危险模式也硬拒绝（rm -rf /、mkfs、dd of=/dev/*、
 * shutdown/reboot、chmod -R 777 /、curl|sh、bash -i >& /dev/tcp、sudo/su 等）；按拆分后的每一段检查，
 * 防 && / ; 拼接。确认不能推翻前两层。」</p>
 *
 * <p>纯函数：不碰文件、不起进程。返回的 {@link Verdict#reason()} 直接给模型转告用户——
 * 两种拒绝要能分清：「危险命令」还是「不在白名单」。</p>
 */
public final class CommandScreening {

    /**
     * 白名单按用途分组（W3c / 运行环境板裁定 10，2026-12-08）：只此一份——{@link #WHITELIST}、拒绝话术、
     * {@code RuntimeExecTool.DESC} 都从这里拼，不再各手写一份名单（手抄两份迟早对不上）。
     * 有意<b>不收</b>：find / tar（-exec / -I / --to-command 能夹带别的命令）、env / xargs / sh / bash
     * （替别的命令开门）、curl / wget（小房间本来就断网）、chmod / chown / ln / dd。
     *
     * <p><b>这张名单只管每一段的第一个词，不是安全边界</b>（主审验收 W3c 时写明）：名单里的 python / node /
     * awk（system()）/ sed（e 命令）/ zip（-tt）自己就能在小房间里起别的进程。真正把脚本关住的是小房间的墙
     * （断网、非 root、只读根、只挂本会话的副本、限内存限进程），名单只是不让模型顺手写出明显越界的命令。</p>
     */
    record Group(String label, List<String> commands) {
    }

    static final List<Group> GROUPS = List.of(
        new Group("写脚本", List.of("python", "python3", "node")),
        new Group("文档转换", List.of("soffice", "libreoffice", "pandoc", "pdftotext", "pdfinfo", "pdftoppm")),
        new Group("压缩包", List.of("zip", "unzip")),
        new Group("文件整理", List.of("mkdir", "cp", "mv", "touch", "rm", "rmdir")),
        new Group("看文本", List.of("ls", "cat", "head", "tail", "grep", "wc", "sort", "uniq", "cut", "jq", "file",
            "awk", "sed", "tr", "paste", "column", "md5sum", "sha256sum", "diff", "comm", "basename", "dirname",
            "echo", "printf")));

    /** 白名单 = 五组合起来的集合（从 GROUPS 拼，不手写第二份） */
    static final Set<String> WHITELIST = GROUPS.stream()
        .flatMap(g -> g.commands().stream())
        .collect(Collectors.toUnmodifiableSet());

    /**
     * 按组分段念白名单（一处写、两处用）：{@code python / python3 / node（写脚本）、soffice / …（文档转换）、…}。
     * 拒绝话术与工具说明（DESC）念的都是这一串；全 41 条都要念到。
     */
    public static String whitelistByGroups() {
        return GROUPS.stream()
            .map(g -> String.join(" / ", g.commands()) + "（" + g.label() + "）")
            .collect(Collectors.joining("、"));
    }

    /** 危险模式（第二层）：命中就硬拒绝，连确认卡都不出 */
    private static final List<Pattern> DANGER = List.of(
        // rm 带递归旗子删根目录 / 家目录 / 通配：旗子连着写（-rf、-fr）、拆开写（-r -f、-f -r）、
        // 长写法（--recursive --force）都算——「至少一个旗子带 r、目标在旗子后面」这一种形状
        Pattern.compile("(?i)(^|[;&|\\s])rm\\s+(-[a-z-]+\\s+)*-[a-z-]*r[a-z-]*\\s+(-[a-z-]+\\s+)*(/|~|/\\*|\\*)(\\s|$)"),
        // 格式化 / 直接写块设备
        Pattern.compile("(?i)\\bmkfs(\\.|\\s)"),
        Pattern.compile("(?i)\\bdd\\b[^;|&\\n]*\\bof=/dev/"),
        // 关机 / 重启
        Pattern.compile("(?i)(^|[;&|]\\s*)(shutdown|reboot|halt|poweroff)(\\s|$)"),
        // 把根目录权限全放开
        Pattern.compile("(?i)\\bchmod\\s+(-[a-z]+\\s+)*777\\s+/"),
        // 下载完直接交给 shell
        Pattern.compile("(?i)\\b(curl|wget)\\b[^|;&\\n]*\\|\\s*(ba|z|k)?sh"),
        // 反弹 shell
        Pattern.compile("(?i)/dev/(tcp|udp)/"),
        // 提权
        Pattern.compile("(?i)(^|[;&|]\\s*)(sudo|su)(\\s|$)"),
        // fork 炸弹
        Pattern.compile(":\\s*\\(\\s*\\)\\s*\\{"),
        // 往整块盘上写
        Pattern.compile("(?i)>\\s*/dev/(sd|hd|nvme|disk|vd)"),
        // 命令替换：白名单按「第一段可执行文件」判，$(...) / 反引号能把任意命令塞进来
        Pattern.compile("\\$\\s*\\("),
        Pattern.compile("`"));

    /**
     * 永远不会自己结束的命令（板 v2.3，2026-12-09；3B·C 层「模型想常驻服务」）。
     *
     * <p>{@code python -m http.server} 与 {@code tail -f} 都在白名单里，命令本身也合法——但它们不会自己退出，
     * 结果就是跑到限时才失败：用户白等、2 个槽位之一被占住。这里提前拒绝并说清原因，不让它跑到超时才报。
     * 只认这两种最典型的形状，不做「猜这个脚本会不会循环」那种检测（误报高、收益低）。</p>
     */
    private static final List<Pattern> NEVER_ENDS = List.of(
        // 解释器选项可以插在 -m 前面（python3 -u -m … / python3 -X dev -m …），版本号写法也要认；
        // 选项后面可能还跟一个参数（-X dev），所以选项组允许「旗子 ＋ 至多一个参数」
        Pattern.compile("(?i)\\bpython3?(?:\\.\\d+)?(?:\\s+-{1,2}[A-Za-z][A-Za-z0-9-]*(?:[=\\s][^\\s;|&]+)?)*\\s+-m\\s+http\\.server\\b"),
        // tail 的 -f 可能排在别的旗子后面（tail -n 50 --follow / tail -Fn 100 / tail -100f），
        // 所以中间允许夹参数；旗子里允许数字（-100f 是合法写法）
        Pattern.compile("(?i)\\btail\\b[^;|&\\n]*(\\s-[a-zA-Z0-9]*[fF][a-zA-Z0-9]*\\b|\\s--follow\\b)"));

    /** 拆分出的每一段（引号里的分隔符不算） */
    record Segment(String text, String executable) {
    }

    public record Verdict(boolean ok, String reason, List<Segment> segments) {
    }

    private CommandScreening() {
    }

    /** 把引号里的内容和反斜杠转义的字符换成空格，只留「真会执行的代码」给常驻命令规则匹配 */
    static String codeOnly(String command) {
        StringBuilder out = new StringBuilder(command.length());
        char quote = 0;
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                out.append(' ');
            } else if (c == '\'' || c == '"') {
                quote = c;
                out.append(' ');
            } else if (c == '\\' && i + 1 < command.length()) {
                i++;
                out.append(' ');
            } else {
                out.append(c);
            }
        }
        return out.toString();
    }

    /** 两道名单。ok=false 时 reason 已经写好该给用户看的话。 */
    public static Verdict screen(String command) {
        if (command == null || command.isBlank()) {
            return new Verdict(false, "命令是空的——告诉用户想让它做什么，再写一条命令", List.of());
        }
        String cmd = command.trim();
        for (Pattern p : DANGER) {
            if (p.matcher(cmd).find()) {
                return new Verdict(false, "这条是危险命令（命中危险名单），已直接拒绝、没有执行、也没弹出确认卡。"
                    + "如果确实要做，请管理员在服务器上手动做", List.of());
            }
        }
        // 常驻命令只在「代码」上判：引号里的字面量不是命令（grep "tail -f" / echo "python -m http.server" 是正常用法）。
        // sh / bash 不在白名单，所以剥引号不会被 sh -c "…" 绕过去；这里只做形状识别，不是安全边界。
        String code = codeOnly(cmd);
        for (Pattern p : NEVER_ENDS) {
            if (p.matcher(code).find()) {
                return new Verdict(false, "这条命令不会自己结束（常驻服务 / 一直跟着读），这里跑不了——"
                    + "跑脚本要能跑完并把结果交回。真要起常驻服务，请管理员在服务器上配", List.of());
            }
        }
        List<Segment> segments = new ArrayList<>();
        for (String raw : split(cmd)) {
            String text = raw.trim();
            if (text.isEmpty()) {
                return new Verdict(false, "命令里有空的一段（多余的 & / && / ; / |），改一下再试", List.of());
            }
            if (hasBareParen(text)) {
                return new Verdict(false, "不在白名单：命令里带了括号（" + first(text, 60)
                    + "）——括号里还能再塞一条命令，已直接拒绝、没有执行。改成不带括号的写法", List.of());
            }
            String exe = executableOf(text);
            if (exe.isEmpty()) {
                return new Verdict(false, "看不懂这一段命令：" + first(text, 60), List.of());
            }
            if (exe.startsWith("./") || exe.contains("/") || exe.contains("..")) {
                return new Verdict(false, "不在白名单：命令用了路径写法（" + exe + "）。只能用白名单里的命令名，"
                    + "不能指到别的路径上的可执行文件", List.of());
            }
            if (exe.contains("=") || exe.startsWith("$") || exe.startsWith("(")) {
                return new Verdict(false, "不在白名单：这一段开头不是一条普通命令（" + first(exe, 40) + "）", List.of());
            }
            if (!WHITELIST.contains(exe.toLowerCase(Locale.ROOT))) {
                return new Verdict(false, "不在白名单：" + exe + "。白名单里只有 " + whitelistByGroups()
                    + "，别的命令直接拒绝、没有执行。需要别的能力请找管理员", List.of());
            }
            segments.add(new Segment(text, exe.toLowerCase(Locale.ROOT)));
        }
        return new Verdict(true, null, segments);
    }

    /**
     * 按未加引号的 {@code && & || ; | 换行} 拆分。引号里的分隔符原样保留（例如 python -c "a; b"）。
     *
     * <p>按 shell 的读法走（第二轮多审 glm54 P2-2，2026-12-06）。白名单只看「每一段的第一个词」，
     * 这里的读法和 shell 差一点，差的那一点后面就能跟一条混过白名单的命令：</p>
     * <ul>
     *   <li>反斜杠转义下一个字符：引号外 {@code \"} 是个普通的引号字符、不开引号；双引号里 {@code \"} 不收引号；
     *       单引号里反斜杠就是反斜杠。原来不看转义——{@code cat \" ; bash x.sh} 从那个引号往后全被当成引号里的内容，
     *       分号失效、bash 跟着 cat 混了过去；反过来 {@code python -c "print(\"a; b\")"} 又被误拒。</li>
     *   <li>单个 {@code &} 也是分隔符（后台运行），后面是另一条命令。紧贴尖括号的不算：{@code 2>&1}、{@code <&}、
     *       {@code &>}、{@code &>>} 都是重定向，shell 也不会在那里另起一条命令。所以 {@code 命令 &}（只后台、
     *       后面没别的）会拆出一段空的，按「空的一段」拒——在一次性的小房间里后台跑本来也没有意义。</li>
     * </ul>
     *
     * <p>不完整引号（没闭合）交给小房间里的 shell 报错——这里不猜。</p>
     */
    static List<String> split(String command) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        char quote = 0;
        for (int i = 0; i < command.length(); i++) {
            char c = command.charAt(i);
            boolean nextExists = i + 1 < command.length();
            if (quote == 0 && c == '\\' && nextExists) {
                cur.append(c).append(command.charAt(++i));
                continue;
            }
            if (quote != 0) {
                cur.append(c);
                if (quote == '"' && c == '\\' && nextExists) {
                    cur.append(command.charAt(++i));
                } else if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                cur.append(c);
                continue;
            }
            if (c == '\n' || c == ';' || c == '|' || c == '&') {
                char prev = cur.length() > 0 ? cur.charAt(cur.length() - 1) : 0;
                boolean doubled = nextExists && command.charAt(i + 1) == c;
                // 2>&1、0<&1：& 紧跟在尖括号后面；&>、&>>：& 后面紧跟 >。都是重定向，不是分隔符
                boolean redirect = c == '&' && (prev == '>' || prev == '<'
                    || (nextExists && command.charAt(i + 1) == '>'));
                if (redirect) {
                    cur.append(c);
                    continue;
                }
                out.add(cur.toString());
                cur.setLength(0);
                if (doubled) {
                    i++;
                }
                continue;
            }
            cur.append(c);
        }
        out.add(cur.toString());
        return out;
    }

    /**
     * 这一段里有没有引号外的括号：{@code (...)} 是子 shell，{@code <(...)} / {@code >(...)} 是进程替换——
     * 括号里的命令照执行，白名单却只看第一个词（{@code cat <(bash x.sh)} 的第一个词是 cat）。
     * 引号里的括号是普通字符（{@code awk '{print $1}'}、{@code python -c "print(1)"}），不算。
     */
    private static boolean hasBareParen(String segment) {
        char quote = 0;
        for (int i = 0; i < segment.length(); i++) {
            char c = segment.charAt(i);
            boolean nextExists = i + 1 < segment.length();
            if (quote == 0) {
                if (c == '\\' && nextExists) {
                    i++;
                } else if (c == '\'' || c == '"') {
                    quote = c;
                } else if (c == '(' || c == ')') {
                    return true;
                }
            } else if (quote == '"' && c == '\\' && nextExists) {
                i++;
            } else if (c == quote) {
                quote = 0;
            }
        }
        return false;
    }

    /** 一段的第一个词（引号包住的可执行文件也算）；去前导空白与引号 */
    static String executableOf(String segment) {
        String s = segment.trim();
        if (s.isEmpty()) {
            return "";
        }
        if (s.charAt(0) == '\'' || s.charAt(0) == '"') {
            char q = s.charAt(0);
            int end = s.indexOf(q, 1);
            return end > 0 ? s.substring(1, end) : s.substring(1);
        }
        int i = 0;
        while (i < s.length() && !Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return s.substring(0, i);
    }

    private static String first(String s, int max) {
        String t = s == null ? "" : s.trim();
        return t.length() <= max ? t : t.substring(0, max) + "…";
    }
}
