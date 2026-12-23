package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;

import java.util.Locale;

/**
 * 专家发布状态机纯函数（专家模式一期）。
 *
 * <pre>
 * NULL（纯派活子智能体，不参与）
 * draft ──提交──▶ pending ──通过──▶ shared ──停用──▶ disabled
 *   ▲                │  │              │                 │
 *   │                │  └─驳回(必填原因)─▶ rejected        └─启用─▶ shared（快照不变，不重审）
 *   └──────撤回───────┘                        rejected ──重新提交──▶ pending
 * shared / disabled ──编辑保存──▶ pending（成员在审核通过前用不了这位专家）
 * </pre>
 *
 * <p>非法跳转一律 409 业务异常（状态冲突）；审核 decision 非法一律 400。</p>
 */
public final class ExpertStateMachine {

    public static final String DRAFT = "draft";
    public static final String PENDING = "pending";
    public static final String SHARED = "shared";
    public static final String REJECTED = "rejected";
    public static final String DISABLED = "disabled";

    private ExpertStateMachine() {
    }

    /** 提交审核：仅 draft / rejected → pending；其余 409。 */
    public static String onSubmit(String current) {
        String c = norm(current);
        if (DRAFT.equals(c) || REJECTED.equals(c)) {
            return PENDING;
        }
        throw conflict("当前状态不能提交审核", c);
    }

    /** 撤回：仅 pending → draft；其余 409。 */
    public static String onWithdraw(String current) {
        String c = norm(current);
        if (PENDING.equals(c)) {
            return DRAFT;
        }
        throw conflict("仅待审核的专家可以撤回", c);
    }

    /** 审核：仅 pending 可审；approve → shared，reject → rejected；decision 非法 400。 */
    public static String onReview(String current, String decision) {
        String c = norm(current);
        if (!PENDING.equals(c)) {
            throw conflict("仅待审核的专家可以审核", c);
        }
        String d = decision == null ? "" : decision.trim().toLowerCase(Locale.ROOT);
        if ("approve".equals(d)) {
            return SHARED;
        }
        if ("reject".equals(d)) {
            return REJECTED;
        }
        throw new ServiceException("审核结论只能是 approve 或 reject", 400);
    }

    /**
     * 编辑保存后的状态：shared / disabled 回 pending 重审（已发布快照不动）；
     * draft / pending / rejected 保持原状态。null（纯派活）不参与。
     */
    public static String onEdit(String current) {
        String c = norm(current);
        if (SHARED.equals(c) || DISABLED.equals(c)) {
            return PENDING;
        }
        if (DRAFT.equals(c) || PENDING.equals(c) || REJECTED.equals(c)) {
            return c;
        }
        throw conflict("当前状态不能编辑", c);
    }

    /** 启停：仅 shared ↔ disabled；draft / pending / rejected 不可启用也不可停用（409）。 */
    public static String onToggle(String current, boolean enabled) {
        String c = norm(current);
        if (enabled) {
            if (DISABLED.equals(c)) {
                return SHARED;
            }
            if (SHARED.equals(c)) {
                throw already("启用");
            }
            throw conflict("仅已停用的专家可以重新启用", c);
        }
        if (SHARED.equals(c)) {
            return DISABLED;
        }
        if (DISABLED.equals(c)) {
            throw already("停用");
        }
        throw conflict("仅已发布的专家可以停用", c);
    }

    /** 可删除：仅 draft / rejected。 */
    public static boolean canDelete(String current) {
        String c = norm(current);
        return DRAFT.equals(c) || REJECTED.equals(c);
    }

    static String norm(String status) {
        return status == null ? "" : status.trim().toLowerCase(Locale.ROOT);
    }

    private static ServiceException conflict(String msg, String status) {
        return new ServiceException(msg + "（当前状态：" + label(norm(status)) + "）", 409);
    }

    /** 已经处在目标状态（多半是列表没刷新）：直接说事实，不再套「只有…才能…」的句式。 */
    private static ServiceException already(String label) {
        return new ServiceException("这位专家已经是" + label + "状态，请刷新列表", 409);
    }

    /** 状态写给人看的叫法：这句报错会原样弹给用户，所以认得的状态写中文；认不出的原样写出来方便排查，空值写「未知」。 */
    private static String label(String status) {
        if (status == null || status.isEmpty()) {
            return "未知";
        }
        return switch (status) {
            case DRAFT -> "草稿";
            case PENDING -> "待审核";
            case SHARED -> "已发布";
            case REJECTED -> "已驳回";
            case DISABLED -> "已停用";
            default -> status;
        };
    }
}
