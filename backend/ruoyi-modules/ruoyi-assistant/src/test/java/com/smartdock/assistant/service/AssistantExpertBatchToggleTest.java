package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantExpertBatchToggleBo;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantExpertBatchToggleVo;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.mapper.AiConfigMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 专家批量启停（专家模式一期）：逐条校验逐条执行，部分失败逐条回报、成功的已生效、
 * 不整批回滚；跨租户 id 与不存在同一原因（不泄露存在性）；入参非法 400。
 */
@Tag("local")
class AssistantExpertBatchToggleTest {

    private static final String TENANT = "t1";
    private static final Long ACTOR = 7L;

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertReviewMapper reviewMapper = mock(AssistantExpertReviewMapper.class);
    private final AssistantExpertWriteService writeService =
        new AssistantExpertWriteService(defMapper, reviewMapper, mock(AiConfigMapper.class), null, null);
    private final AssistantExpertBatchService batch = new AssistantExpertBatchService(writeService);

    private static AssistantSubagentDef row(Long id, String tenantId, String status, Long ownerId, int lock) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(id);
        d.setTenantId(tenantId);
        d.setSlug("e-" + id);
        d.setName("专家" + id);
        d.setColor("#2f5fd0");
        d.setPublishStatus(status);
        d.setEnabled("disabled".equals(status) ? "0" : "1");
        d.setOwnerId(ownerId);
        d.setBuiltin("0");
        d.setSourceKind("manual");
        d.setDelFlag("0");
        d.setVersion(1);
        d.setLockVersion(lock);
        return d;
    }

    @Test
    void 部分失败逐条回报_成功的已生效_失败后继续处理后续条目() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row(1L, TENANT, "shared", ACTOR, 1));
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(row(2L, TENANT, "draft", ACTOR, 1));
        when(defMapper.selectByIdTenant(TENANT, 3L)).thenReturn(null);
        when(defMapper.selectByIdTenant(TENANT, 4L)).thenReturn(row(4L, TENANT, "shared", 99L, 1));
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.disableExpert(any(), eq(1))).thenReturn(1);

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, false,
            new AssistantExpertBatchToggleBo(List.of(1L, 2L, 3L, 4L), false));

        assertThat(out.ok()).containsExactly("1");
        assertThat(out.failed()).hasSize(3);
        assertThat(out.failed().get(0).id()).isEqualTo(2L);
        assertThat(out.failed().get(0).reason()).isEqualTo("仅已发布的专家可以停用（当前状态：草稿）");
        assertThat(out.failed().get(1).id()).isEqualTo(3L);
        assertThat(out.failed().get(1).reason()).isEqualTo("专家不存在");
        assertThat(out.failed().get(2).id()).isEqualTo(4L);
        assertThat(out.failed().get(2).reason()).isEqualTo("专家不存在");

        // 成功的已生效：只对 id=1 执行了停用并写 disable 日志；失败条目不再写库
        verify(defMapper, times(1)).disableExpert(any(), eq(1));
        verify(defMapper, never()).disableExpert(any(), eq(2));
        verify(defMapper, never()).disableExpert(any(), eq(3));
        verify(defMapper, never()).disableExpert(any(), eq(4));
        verify(reviewMapper, times(1)).insertReview(any());
        // 失败后继续处理后续条目：4 个 id 都查过
        verify(defMapper).selectByIdTenant(TENANT, 1L);
        verify(defMapper).selectByIdTenant(TENANT, 2L);
        verify(defMapper).selectByIdTenant(TENANT, 3L);
        verify(defMapper).selectByIdTenant(TENANT, 4L);
    }

    @Test
    void 跨租户id按失败回报_与不存在同一原因不泄露存在性() {
        AssistantSubagentDef cross = row(6L, "t2", "shared", ACTOR, 1);
        when(defMapper.selectByIdTenant(TENANT, 6L)).thenReturn(cross);
        when(defMapper.selectByIdTenant(TENANT, 7L)).thenReturn(null);

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, true,
            new AssistantExpertBatchToggleBo(List.of(6L, 7L), true));

        assertThat(out.ok()).isEmpty();
        assertThat(out.failed()).hasSize(2);
        assertThat(out.failed().get(0).reason()).isEqualTo("专家不存在");
        assertThat(out.failed().get(1).reason()).isEqualTo(out.failed().get(0).reason());
        verify(defMapper, never()).enableExpert(any(), any());
        verify(reviewMapper, never()).insertReview(any());
    }

    @Test
    void 全部成功_逐条启用并回ok字符串id() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row(1L, TENANT, "disabled", ACTOR, 2));
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(row(2L, TENANT, "disabled", ACTOR, 5));
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.enableExpert(any(), eq(2))).thenReturn(1);
        when(defMapper.enableExpert(any(), eq(5))).thenReturn(1);

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, true,
            new AssistantExpertBatchToggleBo(List.of(1L, 2L), true));

        assertThat(out.ok()).containsExactly("1", "2");
        assertThat(out.failed()).isEmpty();
        verify(defMapper, times(2)).enableExpert(any(), any());
        verify(reviewMapper, times(2)).insertReview(any());
    }

    @Test
    void 入参非法400_不查库不写库() {
        List<AssistantExpertBatchToggleBo> bad = Arrays.asList(
            null,
            new AssistantExpertBatchToggleBo(null, true),
            new AssistantExpertBatchToggleBo(List.of(), true),
            new AssistantExpertBatchToggleBo(List.of(1L), null));
        for (AssistantExpertBatchToggleBo b : bad) {
            assertThatThrownBy(() -> batch.batchToggle(TENANT, ACTOR, true, b))
                .isInstanceOf(ServiceException.class)
                .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(400));
        }
        verify(defMapper, never()).selectByIdTenant(any(), any());
        verify(reviewMapper, never()).insertReview(any());
    }

    @Test
    void 非本人非管理员在批量里按不存在失败() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row(1L, TENANT, "shared", 99L, 1));

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, false,
            new AssistantExpertBatchToggleBo(List.of(1L), false));

        assertThat(out.ok()).isEmpty();
        assertThat(out.failed()).extracting(AssistantExpertBatchToggleVo.Failed::reason)
            .containsExactly("专家不存在");
        verify(defMapper, never()).disableExpert(any(), any());
    }

    // ---- 2026-12-22 补：全失败边界 / 运行时异常 / null id / 重复 id ----

    @Test
    void 重复id只执行一次_不会同一个id既在ok又在failed() {
        // 2026-12-22 深层逻辑终审 R4-P2-3：不去重时第二遍读到已停用的行，同一个 id 一边报成功一边报「已经是停用状态」
        when(defMapper.selectByIdTenant(TENANT, 5L))
            .thenReturn(row(5L, TENANT, "shared", ACTOR, 1))
            .thenReturn(row(5L, TENANT, "disabled", ACTOR, 2));
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.disableExpert(any(), eq(1))).thenReturn(1);

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, false,
            new AssistantExpertBatchToggleBo(List.of(5L, 5L, 5L), false));

        assertThat(out.ok()).containsExactly("5");
        assertThat(out.failed()).isEmpty();
        verify(defMapper, times(1)).selectByIdTenant(TENANT, 5L);
        verify(reviewMapper, times(1)).insertReview(any());
    }

    @Test
    void 全部失败边界_ok为空_failed逐条带具体原因() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(null);
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(row(2L, TENANT, "draft", ACTOR, 1));
        when(defMapper.selectByIdTenant(TENANT, 3L)).thenReturn(row(3L, TENANT, "shared", 99L, 1));

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, false,
            new AssistantExpertBatchToggleBo(List.of(1L, 2L, 3L), false));

        assertThat(out.ok()).isEmpty();
        assertThat(out.failed()).extracting(AssistantExpertBatchToggleVo.Failed::id)
            .containsExactly(1L, 2L, 3L);
        assertThat(out.failed()).extracting(AssistantExpertBatchToggleVo.Failed::reason)
            .containsExactly("专家不存在", "仅已发布的专家可以停用（当前状态：草稿）", "专家不存在");
        verify(defMapper, never()).disableExpert(any(), any());
        verify(reviewMapper, never()).insertReview(any());
    }

    @Test
    void 单条运行时异常收进failed通用文案_后续条目继续执行() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row(1L, TENANT, "shared", ACTOR, 1));
        when(defMapper.selectByIdTenant(TENANT, 2L)).thenReturn(row(2L, TENANT, "shared", ACTOR, 1));
        when(reviewMapper.insertReview(any()))
            .thenThrow(new RuntimeException("db down"))
            .thenReturn(1);
        when(defMapper.disableExpert(any(), eq(1))).thenReturn(1);

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, false,
            new AssistantExpertBatchToggleBo(List.of(1L, 2L), false));

        assertThat(out.ok()).containsExactly("2");
        assertThat(out.failed()).extracting(AssistantExpertBatchToggleVo.Failed::id)
            .containsExactly(1L);
        assertThat(out.failed().get(0).reason()).isEqualTo("操作失败，请稍后重试");
        org.mockito.ArgumentCaptor<AssistantSubagentDef> cap =
            org.mockito.ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper, times(1)).disableExpert(cap.capture(), eq(1));
        assertThat(cap.getValue().getId()).isEqualTo(2L);
        verify(reviewMapper, times(2)).insertReview(any());
    }

    @Test
    void 列表含null_id单条按400原因回报_其余照常成功() {
        when(defMapper.selectByIdTenant(TENANT, 1L)).thenReturn(row(1L, TENANT, "shared", ACTOR, 1));
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.disableExpert(any(), eq(1))).thenReturn(1);

        AssistantExpertBatchToggleVo out = batch.batchToggle(TENANT, ACTOR, false,
            new AssistantExpertBatchToggleBo(Arrays.asList(null, 1L), false));

        assertThat(out.ok()).containsExactly("1");
        assertThat(out.failed()).hasSize(1);
        assertThat(out.failed().get(0).id()).isNull();
        assertThat(out.failed().get(0).reason()).isEqualTo("专家 id 不能为空");
        verify(defMapper, times(1)).disableExpert(any(), eq(1));
    }
}
