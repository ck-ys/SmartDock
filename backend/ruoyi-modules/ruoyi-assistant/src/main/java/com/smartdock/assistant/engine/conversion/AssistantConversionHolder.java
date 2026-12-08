package com.smartdock.assistant.engine.conversion;

import java.util.function.BooleanSupplier;

/**
 * 助手工具 → 转换服务的静态桥（Docker 转换运行时设计页第一期，2026-12-06）。
 *
 * <p>工具在 engine 层，任务单 / 租约 / 幂等在 service 层。为了不给 {@code ToolDeps}
 * 再加字段（每个构造点都要改），这里挂一个静态入口：{@code AssistantConversionService}
 * 启动时绑上自己的 submit；没绑（单测 / 转换关）时工具直接回人话「未启用」。</p>
 */
public final class AssistantConversionHolder {

    /** 工具只需要这几个字段回话 */
    public record SubmitOutcome(long taskId, String status, String message, boolean reused) {
    }

    @FunctionalInterface
    public interface Submitter {
        SubmitOutcome submit(String tenantId, Long userId, String threadId, String path, String target);
    }

    private static final Submitter NOT_BOUND = (tenantId, userId, threadId, path, target) -> {
        throw new ConversionException("DISABLED",
            "当前环境未启用文档转换，可下载原文件");
    };

    private static volatile Submitter submitter = NOT_BOUND;
    /** 转换总开关：关着时不注册工具（设计页 §08：默认关闭，没有工人就回人话） */
    private static volatile BooleanSupplier visible = () -> false;

    private AssistantConversionHolder() {
    }

    public static void bind(Submitter s) {
        submitter = s == null ? NOT_BOUND : s;
    }

    public static void bindVisible(BooleanSupplier s) {
        visible = s == null ? () -> false : s;
    }

    public static boolean visible() {
        try {
            return visible.getAsBoolean();
        } catch (RuntimeException e) {
            return false;
        }
    }

    public static SubmitOutcome submit(String tenantId, Long userId, String threadId, String path,
                                       String target) {
        return submitter.submit(tenantId, userId, threadId, path, target);
    }
}
