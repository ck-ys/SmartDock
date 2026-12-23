package com.smartdock.assistant.support;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 轻量 frontmatter 解析器（二期之三 · WP2，纯函数）。
 *
 * <p>只解析 SKILL.md / agents/*.md 顶部的简单 YAML frontmatter（{@code ---} 包裹的
 * {@code key: value} 与 {@code |}/{@code >} 块）；不引入额外 YAML 依赖，解析失败按无 frontmatter
 * 返回并由上层校验必填字段。</p>
 */
public final class ExpertPackageFrontmatter {

    private static final String DELIMITER = "---";

    private ExpertPackageFrontmatter() {
    }

    public record Parsed(Map<String, String> fields, String body, boolean hasFrontmatter) {
        public String get(String key) {
            return fields == null ? null : fields.get(key);
        }
    }

    public static Parsed parse(String content) {
        if (content == null) {
            return new Parsed(Map.of(), "", false);
        }
        String normalized = content.startsWith("\uFEFF") ? content.substring(1) : content;
        String[] lines = normalized.split("\\r?\\n", -1);
        if (lines.length == 0 || !DELIMITER.equals(lines[0].trim())) {
            return new Parsed(Map.of(), normalized.strip(), false);
        }
        int end = -1;
        for (int i = 1; i < lines.length; i++) {
            if (DELIMITER.equals(lines[i].trim())) {
                end = i;
                break;
            }
        }
        if (end < 0) {
            return new Parsed(Map.of(), normalized.strip(), false);
        }
        Map<String, String> fields = new LinkedHashMap<>();
        int i = 1;
        while (i < end) {
            String line = lines[i];
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                i++;
                continue;
            }
            int colon = line.indexOf(':');
            if (colon <= 0 || Character.isWhitespace(line.charAt(0))) {
                i++;
                continue;
            }
            String key = line.substring(0, colon).trim();
            String rawValue = line.substring(colon + 1).trim();
            if (isBlockMarker(rawValue)) {
                boolean folded = rawValue.startsWith(">");
                List<String> blockLines = new ArrayList<>();
                int j = i + 1;
                while (j < end) {
                    String next = lines[j];
                    if (!next.isEmpty() && !Character.isWhitespace(next.charAt(0))) {
                        break;
                    }
                    blockLines.add(stripIndent(next));
                    j++;
                }
                fields.put(key, joinBlock(blockLines, folded));
                i = j;
                continue;
            }
            fields.put(key, unquote(rawValue));
            i++;
        }
        StringBuilder body = new StringBuilder();
        for (int j = end + 1; j < lines.length; j++) {
            if (body.length() > 0) {
                body.append('\n');
            }
            body.append(lines[j]);
        }
        return new Parsed(fields, body.toString().strip(), true);
    }

    /** 取单行字段（不参与多行拼接时的安全兜底）。 */
    public static String scalar(String value) {
        return value == null ? null : unquote(value.trim());
    }

    private static boolean isBlockMarker(String value) {
        return "|".equals(value) || "|-".equals(value) || "|+".equals(value)
            || ">".equals(value) || ">-".equals(value) || ">+".equals(value);
    }

    private static String stripIndent(String line) {
        int i = 0;
        while (i < line.length() && (line.charAt(i) == ' ' || line.charAt(i) == '\t')) {
            i++;
        }
        return line.substring(i);
    }

    private static String joinBlock(List<String> lines, boolean folded) {
        while (!lines.isEmpty() && lines.get(lines.size() - 1).isBlank()) {
            lines.remove(lines.size() - 1);
        }
        if (folded) {
            return String.join(" ", lines.stream().map(String::trim).toList()).trim();
        }
        return String.join("\n", lines).strip();
    }

    private static String unquote(String raw) {
        if (raw == null || raw.length() < 2) {
            return raw;
        }
        char first = raw.charAt(0);
        char last = raw.charAt(raw.length() - 1);
        if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
            String inner = raw.substring(1, raw.length() - 1);
            if (first == '"') {
                inner = inner.replace("\\n", "\n").replace("\\t", "\t").replace("\\\"", "\"")
                    .replace("\\\\", "\\");
            } else {
                inner = inner.replace("''", "'");
            }
            return inner;
        }
        return raw;
    }
}
