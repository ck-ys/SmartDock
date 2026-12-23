package com.smartdock.assistant.support;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 专家包扫描结论条目（二期之三 · WP2）。
 *
 * <p>等级：{@code hard}=整包拒收；{@code warn}=标红展示但不阻断（脚本 / hooks / MCP /
 * 未知字段 / 多余二进制）；{@code info}=提示。消息与位置永不回显疑似密钥或隐藏内容原文。</p>
 */
public record ExpertPackageFinding(String code, String severity, String path, String message) {

    public static final String SEVERITY_HARD = "hard";
    public static final String SEVERITY_WARN = "warn";
    public static final String SEVERITY_INFO = "info";

    public static ExpertPackageFinding hard(String code, String path, String message) {
        return new ExpertPackageFinding(code, SEVERITY_HARD, path, message);
    }

    public static ExpertPackageFinding warn(String code, String path, String message) {
        return new ExpertPackageFinding(code, SEVERITY_WARN, path, message);
    }

    public static ExpertPackageFinding info(String code, String path, String message) {
        return new ExpertPackageFinding(code, SEVERITY_INFO, path, message);
    }

    public boolean isHard() {
        return SEVERITY_HARD.equals(severity);
    }

    public boolean isWarn() {
        return SEVERITY_WARN.equals(severity);
    }

    /**
     * 对外 / 落库路径脱敏：绝对路径、盘符、反斜杠与含 .. 的路径只留最后一段文件名，
     * 控制字符剥除，最长 240 字——避免上传者本机目录路径进入流水、接口和操作日志。
     */
    public static String safePath(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.replaceAll("[\\p{Cntrl}]", "").trim();
        boolean suspicious = raw.indexOf('\\') >= 0
            || text.startsWith("/")
            || text.matches("^[A-Za-z]:.*")
            || text.contains("..");
        if (suspicious) {
            int slash = Math.max(text.lastIndexOf('/'), text.lastIndexOf('\\'));
            text = slash >= 0 ? text.substring(slash + 1) : text;
        }
        return text.length() > 240 ? text.substring(0, 240) : text;
    }

    /** 存储 / 接口返回用的脱敏 Map（字段固定）。 */
    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("severity", severity);
        out.put("path", safePath(path));
        out.put("message", message);
        return out;
    }
}
