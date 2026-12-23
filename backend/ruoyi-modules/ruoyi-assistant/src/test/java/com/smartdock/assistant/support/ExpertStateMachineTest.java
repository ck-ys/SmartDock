package com.smartdock.assistant.support;

import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 专家发布状态机纯函数（专家模式一期）：全部合法 / 非法跳转逐条覆盖。
 *
 * <p>状态：draft / pending / shared / rejected / disabled；NULL（纯派活子智能体）不参与。
 * 非法跳转一律 409 业务异常；decision 非法一律 400。</p>
 */
@Tag("local")
class ExpertStateMachineTest {

    private static void conflict(Runnable r) {
        assertThatThrownBy(r::run).isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
    }

    // ---- submit ----

    @Test
    void 提交_仅draft与rejected到pending() {
        assertThat(ExpertStateMachine.onSubmit("draft")).isEqualTo("pending");
        assertThat(ExpertStateMachine.onSubmit("rejected")).isEqualTo("pending");
        assertThat(ExpertStateMachine.onSubmit(" DRAFT ")).isEqualTo("pending");
    }

    @Test
    void 提交_其余状态与null一律409() {
        for (String s : new String[] {"pending", "shared", "disabled", null, "", "unknown"}) {
            conflict(() -> ExpertStateMachine.onSubmit(s));
        }
    }

    // ---- withdraw ----

    @Test
    void 撤回_仅pending到draft() {
        assertThat(ExpertStateMachine.onWithdraw("pending")).isEqualTo("draft");
    }

    @Test
    void 撤回_其余状态一律409() {
        for (String s : new String[] {"draft", "shared", "rejected", "disabled", null}) {
            conflict(() -> ExpertStateMachine.onWithdraw(s));
        }
    }

    // ---- edit ----

    @Test
    void 编辑保存_shared与disabled回pending重审() {
        assertThat(ExpertStateMachine.onEdit("shared")).isEqualTo("pending");
        assertThat(ExpertStateMachine.onEdit("disabled")).isEqualTo("pending");
    }

    @Test
    void 编辑保存_draft_pending_rejected保持原状态() {
        assertThat(ExpertStateMachine.onEdit("draft")).isEqualTo("draft");
        assertThat(ExpertStateMachine.onEdit("pending")).isEqualTo("pending");
        assertThat(ExpertStateMachine.onEdit("rejected")).isEqualTo("rejected");
    }

    @Test
    void 编辑保存_null与未知状态409() {
        conflict(() -> ExpertStateMachine.onEdit(null));
        conflict(() -> ExpertStateMachine.onEdit("unknown"));
    }

    // ---- review ----

    @Test
    void 审核_仅pending可审_approve到shared_reject到rejected() {
        assertThat(ExpertStateMachine.onReview("pending", "approve")).isEqualTo("shared");
        assertThat(ExpertStateMachine.onReview("pending", "reject")).isEqualTo("rejected");
        assertThat(ExpertStateMachine.onReview("pending", " APPROVE ")).isEqualTo("shared");
    }

    @Test
    void 审核_非pending一律409() {
        for (String s : new String[] {"draft", "shared", "rejected", "disabled", null}) {
            conflict(() -> ExpertStateMachine.onReview(s, "approve"));
            conflict(() -> ExpertStateMachine.onReview(s, "reject"));
        }
    }

    @Test
    void 审核_非法decision一律400() {
        for (String d : new String[] {null, "", "ok", "pass", "同意"}) {
            assertThatThrownBy(() -> ExpertStateMachine.onReview("pending", d))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
    }

    // ---- toggle ----

    @Test
    void 启停_shared停用到disabled_disabled启用回shared不重审() {
        assertThat(ExpertStateMachine.onToggle("shared", false)).isEqualTo("disabled");
        assertThat(ExpertStateMachine.onToggle("disabled", true)).isEqualTo("shared");
    }

    @Test
    void 启停_draft_pending_rejected一律拒绝_开和关都拒() {
        for (String s : new String[] {"draft", "pending", "rejected", null}) {
            conflict(() -> ExpertStateMachine.onToggle(s, true));
            conflict(() -> ExpertStateMachine.onToggle(s, false));
        }
    }

    @Test
    void 启停_重复启用或重复停用按非法跳转409() {
        conflict(() -> ExpertStateMachine.onToggle("shared", true));
        conflict(() -> ExpertStateMachine.onToggle("disabled", false));
    }

    // ---- delete ----

    @Test
    void 可删除_仅draft与rejected() {
        assertThat(ExpertStateMachine.canDelete("draft")).isTrue();
        assertThat(ExpertStateMachine.canDelete("rejected")).isTrue();
        for (String s : new String[] {"pending", "shared", "disabled", null}) {
            assertThat(ExpertStateMachine.canDelete(s)).as("status=%s", s).isFalse();
        }
    }

    // ---- 全表与文案（2026-12-22 补） ----

    /** 对给定状态执行某动作：合法返回目标状态，非法抛 409 并返回 null 之外的标记。 */
    private static String runAction(String status, String action) {
        return switch (action) {
            case "submit" -> ExpertStateMachine.onSubmit(status);
            case "withdraw" -> ExpertStateMachine.onWithdraw(status);
            case "approve" -> ExpertStateMachine.onReview(status, "approve");
            case "reject" -> ExpertStateMachine.onReview(status, "reject");
            case "enable" -> ExpertStateMachine.onToggle(status, true);
            case "disable" -> ExpertStateMachine.onToggle(status, false);
            case "edit" -> ExpertStateMachine.onEdit(status);
            default -> throw new IllegalArgumentException("未知动作: " + action);
        };
    }

    @Test
    void 全状态全动作转移表_五个状态各七个动作逐格断言() {
        // 行=当前状态，列=动作；值=合法目标状态；null=非法（必须 409）
        String[][] table = {
            // submit, withdraw, approve, reject, enable, disable, edit
            {"pending", null, null, null, null, null, "draft"},          // draft
            {null, "draft", "shared", "rejected", null, null, "pending"}, // pending
            {null, null, null, null, null, "disabled", "pending"},        // shared
            {"pending", null, null, null, null, null, "rejected"},       // rejected
            {null, null, null, null, "shared", null, "pending"},         // disabled
        };
        String[] statuses = {"draft", "pending", "shared", "rejected", "disabled"};
        String[] actions = {"submit", "withdraw", "approve", "reject", "enable", "disable", "edit"};
        for (int i = 0; i < statuses.length; i++) {
            for (int j = 0; j < actions.length; j++) {
                String status = statuses[i];
                String action = actions[j];
                String expected = table[i][j];
                if (expected == null) {
                    conflict(() -> runAction(status, action));
                } else {
                    assertThat(runAction(status, action))
                        .as("status=%s action=%s", status, action).isEqualTo(expected);
                }
            }
        }
        // 可删除是独立的布尔判定：仅 draft / rejected
        for (String status : statuses) {
            boolean deletable = "draft".equals(status) || "rejected".equals(status);
            assertThat(ExpertStateMachine.canDelete(status)).as("canDelete(%s)", status)
                .isEqualTo(deletable);
        }
    }

    @Test
    void 未知与空状态在全部动作上都是409且文案带当前状态() {
        for (String status : new String[] {null, "", "  ", "unknown"}) {
            conflict(() -> ExpertStateMachine.onSubmit(status));
            conflict(() -> ExpertStateMachine.onWithdraw(status));
            conflict(() -> ExpertStateMachine.onReview(status, "approve"));
            conflict(() -> ExpertStateMachine.onEdit(status));
            conflict(() -> ExpertStateMachine.onToggle(status, true));
            conflict(() -> ExpertStateMachine.onToggle(status, false));
            assertThat(ExpertStateMachine.canDelete(status)).isFalse();
        }
        assertThatThrownBy(() -> ExpertStateMachine.onEdit(null))
            .isInstanceOf(ServiceException.class)
            .hasMessage("当前状态不能编辑（当前状态：未知）");
        assertThatThrownBy(() -> ExpertStateMachine.onSubmit(""))
            .isInstanceOf(ServiceException.class)
            .hasMessage("当前状态不能提交审核（当前状态：未知）");
        assertThatThrownBy(() -> ExpertStateMachine.onWithdraw("unknown"))
            .isInstanceOf(ServiceException.class)
            .hasMessage("仅待审核的专家可以撤回（当前状态：unknown）");
    }

    @Test
    void 非法转移文案逐条_动作原因与当前状态固定() {
        assertThatThrownBy(() -> ExpertStateMachine.onSubmit("shared"))
            .hasMessage("当前状态不能提交审核（当前状态：已发布）");
        assertThatThrownBy(() -> ExpertStateMachine.onWithdraw("draft"))
            .hasMessage("仅待审核的专家可以撤回（当前状态：草稿）");
        assertThatThrownBy(() -> ExpertStateMachine.onReview("draft", "approve"))
            .hasMessage("仅待审核的专家可以审核（当前状态：草稿）");
        assertThatThrownBy(() -> ExpertStateMachine.onEdit("pending_x"))
            .hasMessage("当前状态不能编辑（当前状态：pending_x）");
        assertThatThrownBy(() -> ExpertStateMachine.onToggle("shared", true))
            .hasMessage("这位专家已经是启用状态，请刷新列表");
        assertThatThrownBy(() -> ExpertStateMachine.onToggle("disabled", false))
            .hasMessage("这位专家已经是停用状态，请刷新列表");
        assertThatThrownBy(() -> ExpertStateMachine.onReview("pending", "pass"))
            .isInstanceOf(ServiceException.class)
            .hasMessage("审核结论只能是 approve 或 reject")
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
    }

    @Test
    void 冲突文案里的当前状态用中文_认不出的状态原样写() {
        // 2026-12-22：这几句话会原样弹给用户（启停失败的提示、批量结果里的逐条原因），
        // 原先写的是「（当前状态：disabled）」这种代码
        assertThatThrownBy(() -> ExpertStateMachine.onSubmit("disabled"))
            .hasMessage("当前状态不能提交审核（当前状态：已停用）");
        assertThatThrownBy(() -> ExpertStateMachine.onWithdraw("shared"))
            .hasMessage("仅待审核的专家可以撤回（当前状态：已发布）");
        assertThatThrownBy(() -> ExpertStateMachine.onReview("rejected", "approve"))
            .hasMessage("仅待审核的专家可以审核（当前状态：已驳回）");
        assertThatThrownBy(() -> ExpertStateMachine.onToggle(" PENDING ", true))
            .hasMessage("仅已停用的专家可以重新启用（当前状态：待审核）");
        assertThatThrownBy(() -> ExpertStateMachine.onToggle("draft", false))
            .hasMessage("仅已发布的专家可以停用（当前状态：草稿）");
        // 认不出的状态不瞎翻译：原样写出来方便排查；空值写「未知」
        assertThatThrownBy(() -> ExpertStateMachine.onToggle("retired", false))
            .hasMessage("仅已发布的专家可以停用（当前状态：retired）");
        assertThatThrownBy(() -> ExpertStateMachine.onToggle("", true))
            .hasMessage("仅已停用的专家可以重新启用（当前状态：未知）");
        // 「已经是这个状态」两句都还是 409（大小写与首尾空白照样认得出来）
        for (Runnable r : new Runnable[] {
            () -> ExpertStateMachine.onToggle(" SHARED ", true),
            () -> ExpertStateMachine.onToggle("DISABLED", false)}) {
            assertThatThrownBy(r::run)
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));
        }
    }

    @Test
    void 状态与decision归一化_大小写与首尾空白不改变判定() {
        assertThat(ExpertStateMachine.onSubmit(" REJECTED ")).isEqualTo("pending");
        assertThat(ExpertStateMachine.onWithdraw(" PENDING ")).isEqualTo("draft");
        assertThat(ExpertStateMachine.onReview(" PENDING ", " Reject ")).isEqualTo("rejected");
        assertThat(ExpertStateMachine.onReview("pending", " APPROVE ")).isEqualTo("shared");
        assertThat(ExpertStateMachine.onEdit(" SHARED ")).isEqualTo("pending");
        assertThat(ExpertStateMachine.onEdit(" DISABLED ")).isEqualTo("pending");
        assertThat(ExpertStateMachine.onEdit(" REJECTED ")).isEqualTo("rejected");
        assertThat(ExpertStateMachine.onToggle(" SHARED ", false)).isEqualTo("disabled");
        assertThat(ExpertStateMachine.onToggle(" DISABLED ", true)).isEqualTo("shared");
        assertThat(ExpertStateMachine.canDelete(" DRAFT ")).isTrue();
        assertThat(ExpertStateMachine.canDelete(" REJECTED ")).isTrue();
    }
}
