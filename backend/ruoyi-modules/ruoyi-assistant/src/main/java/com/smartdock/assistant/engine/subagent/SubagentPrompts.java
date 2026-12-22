package com.smartdock.assistant.engine.subagent;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

/**
 * 子体系统提示词拼装（执行计划 §5.1）：def.systemPrompt + 固定边界说明 + 可选父会话 AGENTS.md。
 * AGENTS.md 最多注入 4KB（读文件最多 4KB、按 UTF-8 字符边界截断；文件不存在/读不到直接忽略）。
 */
public final class SubagentPrompts {

    static final int CONVENTIONS_MAX_BYTES = 4096;
    private static final String CONVENTIONS_FILE = "AGENTS.md";
    static final String BOUNDARY_MARK = "【子智能体执行边界】";

    private SubagentPrompts() {
    }

    /** 纯函数拼装：basePrompt 可为空；conventions 为空不追加（普通子体，边界文案按「这个会话」） */
    public static String compose(String basePrompt, String slug, String conventionsText) {
        return compose(basePrompt, slug, conventionsText, false);
    }

    /**
     * 同 {@link #compose(String, String, String)}，另带父工作区是否项目共享（项目工作区批次，P1-4）：
     * 项目子体文件计入项目 50MB（文案「这个项目」），普通子体独立 50MB（文案「这个会话」）。
     */
    public static String compose(String basePrompt, String slug, String conventionsText, boolean parentProjectScope) {
        StringBuilder sb = new StringBuilder();
        if (basePrompt != null && !basePrompt.isBlank()) {
            sb.append(basePrompt.trim()).append("\n\n");
        }
        sb.append(boundary(slug, parentProjectScope));
        if (conventionsText != null && !conventionsText.isBlank()) {
            String clipped = truncateToBytes(conventionsText.trim(), CONVENTIONS_MAX_BYTES);
            sb.append("\n\n## 父会话工作约定（AGENTS.md，只读，最多 4KB）\n").append(clipped);
        }
        return sb.toString();
    }

    static String boundary(String slug) {
        return boundary(slug, false);
    }

    /**
     * 子智能体边界文案（不再写死旧相对路径 subagents/&lt;slug&gt;/：新布局是
     * &lt;工作区&gt;/subagents/&lt;父任务号&gt;/&lt;slug&gt;，写死会误导模型并暴露父目录结构）。
     * 配额主语按 {@code parentProjectScope} 区分「这个项目」/「这个会话」。
     */
    static String boundary(String slug, boolean parentProjectScope) {
        String quotaScope = parentProjectScope ? "这个项目" : "这个会话";
        return BOUNDARY_MARK + "\n"
            + "你是一次性执行任务的子智能体，只完成交给你的这一件事：\n"
            + "1. 不能向用户提问，不能请求确认，不能派生其他子智能体（没有派活工具）。\n"
            + "2. 只能使用已提供给你的工具——工具范围默认比父会话只减不增；不要臆造不存在的工具。\n"
            + "3. 你的工作区是父会话工作区下独立的子目录（仅你能读写），所有读、写、改、列文件都只在这个子目录内；"
            + "不能访问父会话或其它子智能体的文件；你写出的文件计入" + quotaScope + "的 50 MB 配额。\n"
            + "4. 改动文件会留下版本并生成文件改动事件；写文件/改文件前先用 read_file 读一遍（需要改已有文件时）。\n"
            + "5. 任务完成后用简短中文给出结果摘要；不要输出与任务无关的寒暄。";
    }

    /**
     * 读父会话文件夹里的 AGENTS.md（只认普通文件、不跟符号链接，最多 4KB）；没有/读失败回 null。
     * @param parentSessionDir 父会话文件夹（不是子体文件夹）
     */
    public static String readConventions(Path parentSessionDir) {
        if (parentSessionDir == null) {
            return null;
        }
        Path file = parentSessionDir.resolve(CONVENTIONS_FILE);
        try {
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || Files.isSymbolicLink(file)) {
                return null;
            }
            byte[] head = new byte[CONVENTIONS_MAX_BYTES];
            int read = 0;
            try (InputStream in = Files.newInputStream(file)) {
                while (read < head.length) {
                    int n = in.read(head, read, head.length - read);
                    if (n < 0) {
                        break;
                    }
                    read += n;
                }
            }
            if (read <= 0) {
                return null;
            }
            int cut = utf8CompleteLength(head, read);
            String text = new String(head, 0, cut, StandardCharsets.UTF_8);
            return text.isBlank() ? null : text;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /**
     * 主会话注入口径（专家模式一期）：去首尾空白后按 UTF-8 字符边界截到 4KB；空/空白返回 null。
     * 与子体 {@link #compose} 的截断同一套 {@link #truncateToBytes}，两处口径不漂移。
     */
    public static String clipConventions(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        return truncateToBytes(text.trim(), CONVENTIONS_MAX_BYTES);
    }

    static String truncateToBytes(String s, int maxBytes) {
        if (s == null || s.isEmpty()) {
            return s;
        }
        if (maxBytes <= 0) {
            return "";
        }
        byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
        if (bytes.length <= maxBytes) {
            return s;
        }
        int cut = utf8CompleteLength(bytes, maxBytes);
        return new String(bytes, 0, cut, StandardCharsets.UTF_8);
    }

    /**
     * 从 0 向上数到不超过 {@code limit} 的完整 UTF-8 字符边界（返回边界前的字节数）：
     * 只保留能完整放下的字符，既不会切出半截 U+FFFD，也不会多退一个已放得下的完整字符。
     */
    static int utf8CompleteLength(byte[] bytes, int limit) {
        int i = 0;
        while (i < limit) {
            int b = bytes[i] & 0xFF;
            int len;
            if (b < 0x80) {
                len = 1;
            } else if ((b & 0xE0) == 0xC0) {
                len = 2;
            } else if ((b & 0xF0) == 0xE0) {
                len = 3;
            } else if ((b & 0xF8) == 0xF0) {
                len = 4;
            } else {
                i++;
                continue; // 孤立续字节/非法首字节按单字节，交给 String 解码器兜底
            }
            if (i + len > limit) {
                break;
            }
            boolean complete = true;
            for (int k = 1; k < len; k++) {
                if ((bytes[i + k] & 0xC0) != 0x80) {
                    complete = false;
                    break;
                }
            }
            if (!complete) {
                i++;
                continue;
            }
            i += len;
        }
        return i;
    }
}
