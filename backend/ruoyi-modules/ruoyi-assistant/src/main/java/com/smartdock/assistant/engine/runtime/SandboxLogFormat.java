package com.smartdock.assistant.engine.runtime;

/**
 * C4-1：沙箱执行失败 / 完成路径的结构化日志行（固定 key=value，便于按 jobId / sandboxId 检索）。
 *
 * <p>只接受 id、路线、布尔 / 数字和稳定错误类别；值里的空白与控制字符会被压成下划线、超长截断，
 * 防止换行注入。调用方不得把命令内容、输出正文、凭据或主机路径传进来的字段（这里也只接收这些键）。</p>
 */
public final class SandboxLogFormat {

    private static final int MAX_VALUE_CHARS = 96;

    private SandboxLogFormat() {
    }

    public static String execLine(String event, String sandboxId, String jobId, String route, boolean ok,
                                  Integer exitCode, boolean timedOut, long durationMs, int outputFiles,
                                  String errorCategory) {
        return "event=" + clean(event, "unknown")
            + " sandboxId=" + clean(sandboxId, "-")
            + " jobId=" + clean(jobId, "-")
            + " route=" + clean(route, "-")
            + " ok=" + ok
            + " exitCode=" + (exitCode == null ? "-" : exitCode)
            + " timedOut=" + timedOut
            + " durationMs=" + Math.max(0L, durationMs)
            + " outputFiles=" + Math.max(0, outputFiles)
            + " error=" + clean(errorCategory, "NONE");
    }

    private static String clean(String raw, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return fallback;
        }
        StringBuilder out = new StringBuilder(Math.min(trimmed.length(), MAX_VALUE_CHARS));
        int limit = Math.min(trimmed.length(), MAX_VALUE_CHARS);
        boolean lastUnderscore = false;
        for (int i = 0; i < limit; i++) {
            char c = trimmed.charAt(i);
            boolean unsafe = Character.isWhitespace(c) || c < 0x20 || c == 0x7f;
            if (unsafe) {
                if (!lastUnderscore && out.length() > 0) {
                    out.append('_');
                }
                lastUnderscore = true;
            } else {
                out.append(c);
                lastUnderscore = false;
            }
        }
        if (out.length() > 0 && out.charAt(out.length() - 1) == '_') {
            out.setLength(out.length() - 1);
        }
        return out.length() == 0 ? fallback : out.toString();
    }
}
