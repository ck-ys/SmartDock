package com.smartdock.service.support;

import com.smartdock.mapper.WalletAlertStateMapper;
import com.smartdock.mapper.WalletAlertRecipientMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 对账告警发布单测(批C 2026-09-24, glm53 P1-1/P2-4 补; 批2 2026-09-25 Q6:A/Q7-⑨ 刷新;
 * 2026-12-29 Q6.3 去重键改内容摘要):
 * ① 默认租户超管直收(事件字段契约+noticeType字面量+内容摘要去重键，键内无日期);
 * ② 无 admin 角色用户的租户(如 900001 仅普通用户)降级平台超管: 通知挂 000000 租户+内容标注真实租户,
 *    去重键仍按真实业务租户(降级收件不影响按差异去重);
 * ③ 发布失败吞异常不外抛(定时链路不中断);
 * ④ 同内容同键、内容变化换键(状态变化才重发)。
 *
 * @author smartdock
 */
@ExtendWith(MockitoExtension.class)
class WalletAlertServicePublishReconcileUnitTest {

    @Mock
    private WalletAlertStateMapper alertStateMapper;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private WalletAlertRecipientMapper recipientMapper;

    private WalletAlertService service() {
        return new WalletAlertService(alertStateMapper, eventPublisher, recipientMapper);
    }

    @Test
    @Tag("dev")
    void defaultTenantSuperAdminReceivesDirectly() {
        when(recipientMapper.selectTenantAdminUserIds(eq("000000"))).thenReturn(List.of(1L));

        service().publishReconcileAlert("000000", "钱包对账发现新差异", "明细", Map.of("k", 1));

        ArgumentCaptor<WalletAlertEvent> captor = ArgumentCaptor.forClass(WalletAlertEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        WalletAlertEvent event = captor.getValue();
        assertThat(event.getTenantId()).isEqualTo("000000");
        assertThat(event.getRecipientUserIds()).containsExactly(1L);
        assertThat(event.getNoticeType()).isEqualTo("WALLET_RECONCILE_MISMATCH");
        assertThat(event.getRefUrl()).isEqualTo("/tenant/tenant-wallet");
        assertThat(event.getContent()).isEqualTo("明细");
        // Q6.3: 按标题+正文摘要去重（无日期），同一差异内容只告一次
        assertThat(event.getBusinessDedupKey()).matches("walletReconcile:000000:[0-9a-f]{16}");
    }

    @Test
    @Tag("dev")
    void tenantWithoutAdminFallsBackToPlatformSuperAdmin() {
        // glm53 P1-1(批C): 900001 无 admin 角色用户, 原逻辑跳过=无人接收;
        // 批2 Q7-⑨ 根治后口径: sys_user_role 真角色解析, 空→降级收件人=平台超管1,
        // 通知挂 000000(超管查询上下文), 内容前缀标注真实租户; 去重键用真实租户
        when(recipientMapper.selectTenantAdminUserIds(eq("900001"))).thenReturn(List.of());

        service().publishReconcileAlert("900001", "钱包对账发现新差异", "明细", Map.of());

        ArgumentCaptor<WalletAlertEvent> captor = ArgumentCaptor.forClass(WalletAlertEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        WalletAlertEvent event = captor.getValue();
        assertThat(event.getTenantId()).isEqualTo("000000");
        assertThat(event.getRecipientUserIds()).containsExactly(1L);
        assertThat(event.getContent()).startsWith("【租户 900001】明细");
        assertThat(event.getBusinessDedupKey()).matches("walletReconcile:900001:[0-9a-f]{16}");
    }

    @Test
    @Tag("dev")
    void 同内容同去重键_内容变化换键_键内不含日期() {
        when(recipientMapper.selectTenantAdminUserIds(eq("000000"))).thenReturn(List.of(1L));
        WalletAlertService svc = service();
        svc.publishReconcileAlert("000000", "钱包对账发现新差异", "差异：余额 1 元", Map.of());
        svc.publishReconcileAlert("000000", "钱包对账发现新差异", "差异：余额 1 元", Map.of());
        svc.publishReconcileAlert("000000", "钱包对账发现新差异", "差异：余额 2 元", Map.of());

        ArgumentCaptor<WalletAlertEvent> captor = ArgumentCaptor.forClass(WalletAlertEvent.class);
        verify(eventPublisher, times(3)).publishEvent(captor.capture());
        List<WalletAlertEvent> events = captor.getAllValues();
        // 同一内容（同一天或跨天）键稳定 → 下游 notice 唯一索引跳过，同一键不重复落库
        assertThat(events.get(1).getBusinessDedupKey()).isEqualTo(events.get(0).getBusinessDedupKey());
        assertThat(events.get(0).getBusinessDedupKey()).matches("walletReconcile:000000:[0-9a-f]{16}");
        // 差异内容变化（状态变了）→ 换键才能再次提醒
        assertThat(events.get(2).getBusinessDedupKey()).isNotEqualTo(events.get(0).getBusinessDedupKey());
    }

    @Test
    @Tag("dev")
    void publishFailureIsSwallowedNotThrown() {
        when(recipientMapper.selectTenantAdminUserIds(eq("000000"))).thenReturn(List.of(1L));
        doThrow(new RuntimeException("outbox down")).when(eventPublisher).publishEvent(any(WalletAlertEvent.class));

        assertThatCode(() -> service().publishReconcileAlert("000000", "t", "c", Map.of()))
            .doesNotThrowAnyException();
    }
}
