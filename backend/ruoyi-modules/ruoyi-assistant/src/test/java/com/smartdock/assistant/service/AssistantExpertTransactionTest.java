package com.smartdock.assistant.service;

import com.smartdock.assistant.domain.bo.AssistantExpertReviewBo;
import com.smartdock.assistant.domain.model.AssistantExpertReview;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.mapper.AiConfigMapper;
import org.dromara.common.core.exception.ServiceException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.SimpleTransactionStatus;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 审核同事务的真实事务代理验证（专家模式一期）。
 *
 * <p>既有用例只断言 {@code @Transactional} 注解存在（三档证据）；这里用 Spring {@link ProxyFactory} +
 * {@link TransactionInterceptor} + 事务管理器替身跑真实代理：通过→提交；审核日志写入失败 / 通过后组装
 * 详情失败 / 受检异常 → 一律回滚（证明 {@code rollbackFor = Exception.class} 真的生效，默认只回滚运行时异常）。</p>
 */
@Tag("local")
class AssistantExpertTransactionTest {

    private static final String TENANT = "t1";
    private static final Long REVIEWER = 9L;
    private static final Long EXPERT_ID = 88L;

    private final AssistantSubagentDefMapper defMapper = mock(AssistantSubagentDefMapper.class);
    private final AssistantExpertReviewMapper reviewMapper = mock(AssistantExpertReviewMapper.class);
    private final PlatformTransactionManager txManager = mock(PlatformTransactionManager.class);
    private final TransactionStatus txStatus = new SimpleTransactionStatus();

    private AssistantExpertWriteService proxy() {
        AssistantExpertWriteService target = new AssistantExpertWriteService(
            defMapper, reviewMapper, mock(AiConfigMapper.class), null, null);
        when(txManager.getTransaction(any(TransactionDefinition.class))).thenReturn(txStatus);
        TransactionInterceptor interceptor = new TransactionInterceptor();
        interceptor.setTransactionManager(txManager);
        interceptor.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        ProxyFactory factory = new ProxyFactory(target);
        factory.setProxyTargetClass(true);
        factory.addAdvice(interceptor);
        return (AssistantExpertWriteService) factory.getProxy();
    }

    private static AssistantSubagentDef pendingRow() {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(EXPERT_ID);
        d.setTenantId(TENANT);
        d.setSlug("helper");
        d.setName("Helper");
        d.setColor("#2f5fd0");
        d.setDescription("desc");
        d.setCategory("cat");
        d.setTags("[\"t1\",\"t2\"]");
        d.setQuickPrompts("[\"q1\"]");
        d.setModelConfigId(21L);
        d.setThinkTier("deep");
        d.setToolsMode("custom");
        d.setAllowedTools("[\"read_file\"]");
        d.setSystemPrompt("你是助手");
        d.setInjectConventions("1");
        d.setEnabled("1");
        d.setBuiltin("0");
        d.setSort(0);
        d.setDelFlag("0");
        d.setPublishStatus("pending");
        d.setOwnerId(7L);
        d.setSourceKind("manual");
        d.setVersion(1);
        d.setLockVersion(5);
        return d;
    }

    @Test
    void 审核通过_事务提交_快照与哈希逐字为独立期望值且审核日志同事务写入() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pendingRow());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(1);
        when(defMapper.selectUserNicknames(eq(TENANT), any())).thenReturn(List.of());
        when(reviewMapper.selectLastRejectReason(TENANT, EXPERT_ID)).thenReturn(null);
        String expectedJson = "{\"slug\":\"helper\",\"name\":\"Helper\",\"color\":\"#2f5fd0\","
            + "\"description\":\"desc\",\"category\":\"cat\",\"tags\":[\"t1\",\"t2\"],"
            + "\"quickPrompts\":[\"q1\"],\"modelConfigId\":21,\"thinkTier\":\"deep\","
            + "\"toolsMode\":\"custom\",\"allowedTools\":[\"read_file\"],"
            + "\"systemPrompt\":\"你是助手\",\"injectConventions\":\"1\"}";
        String expectedSha = "4810424c074dd2977c030d6ca675b100253c1eb594a94a5618f52e94f3d1d400";

        AssistantExpertDetailVo vo = proxy().review(TENANT, REVIEWER, false, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5));

        verify(txManager).commit(txStatus);
        verify(txManager, never()).rollback(any());
        ArgumentCaptor<AssistantSubagentDef> defCap = ArgumentCaptor.forClass(AssistantSubagentDef.class);
        verify(defMapper).approveExpert(defCap.capture(), eq(5));
        AssistantSubagentDef updated = defCap.getValue();
        assertThat(updated.getPublishStatus()).isEqualTo("shared");
        assertThat(updated.getPublishedSnapshot()).isEqualTo(expectedJson);
        assertThat(updated.getSnapshotSha256()).isEqualTo(expectedSha);
        assertThat(updated.getPublishedAt()).isNotNull();
        assertThat(updated.getVersion()).isEqualTo(2);
        assertThat(updated.getEnabled()).isEqualTo("1");
        assertThat(updated.getLockVersion()).isEqualTo(6);

        ArgumentCaptor<AssistantExpertReview> reviewCap = ArgumentCaptor.forClass(AssistantExpertReview.class);
        verify(reviewMapper).insertReview(reviewCap.capture());
        assertThat(reviewCap.getValue().getAction()).isEqualTo("approve");
        assertThat(reviewCap.getValue().getSnapshotSha256()).isEqualTo(expectedSha);
        assertThat(reviewCap.getValue().getOperatorId()).isEqualTo(REVIEWER);

        assertThat(vo.publishStatus()).isEqualTo("shared");
        assertThat(vo.lockVersion()).isEqualTo(6);
        assertThat(vo.systemPrompt()).isEqualTo("你是助手");
    }

    @Test
    void 审核日志写入抛运行时异常_事务回滚_不更新专家() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pendingRow());
        when(reviewMapper.insertReview(any())).thenThrow(new RuntimeException("review log db fail"));

        assertThatThrownBy(() -> proxy().review(TENANT, REVIEWER, false, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5)))
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("review log db fail");

        verify(txManager).rollback(txStatus);
        verify(txManager, never()).commit(any());
        verify(defMapper, never()).approveExpert(any(), any());
        verify(defMapper, never()).rejectExpert(any(), any());
    }

    @Test
    void 审核日志写入抛受检异常_因rollbackFor覆盖Exception也整体回滚() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pendingRow());
        when(reviewMapper.insertReview(any())).thenAnswer(inv -> {
            throw new Exception("checked log fail");
        });

        assertThatThrownBy(() -> proxy().review(TENANT, REVIEWER, false, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5)))
            // CGLIB 代理把方法未声明的受检异常包成 UndeclaredThrowableException，根因仍是原异常
            .hasRootCauseMessage("checked log fail");

        // 默认 @Transactional 只回滚 RuntimeException；这条能红说明 rollbackFor = Exception.class 真在拦
        verify(txManager).rollback(txStatus);
        verify(txManager, never()).commit(any());
        verify(defMapper, never()).approveExpert(any(), any());
    }

    @Test
    void 审核通过后组装详情失败_事务整体回滚() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pendingRow());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(1);
        when(defMapper.selectUserNicknames(eq(TENANT), any()))
            .thenThrow(new RuntimeException("detail boom"));

        assertThatThrownBy(() -> proxy().review(TENANT, REVIEWER, false, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5)))
            .isInstanceOf(RuntimeException.class)
            .hasMessageContaining("detail boom");

        verify(txManager).rollback(txStatus);
        verify(txManager, never()).commit(any());
    }

    @Test
    void 审核条件更新0行抛409_事务回滚且不提交() {
        when(defMapper.selectByIdTenant(TENANT, EXPERT_ID)).thenReturn(pendingRow());
        when(reviewMapper.insertReview(any())).thenReturn(1);
        when(defMapper.approveExpert(any(), eq(5))).thenReturn(0);

        assertThatThrownBy(() -> proxy().review(TENANT, REVIEWER, false, EXPERT_ID,
            new AssistantExpertReviewBo("approve", null, 5)))
            .isInstanceOf(ServiceException.class)
            .satisfies(e -> assertThat(((ServiceException) e).getCode()).isEqualTo(409));

        verify(txManager).rollback(txStatus);
        verify(txManager, never()).commit(any());
    }
}
