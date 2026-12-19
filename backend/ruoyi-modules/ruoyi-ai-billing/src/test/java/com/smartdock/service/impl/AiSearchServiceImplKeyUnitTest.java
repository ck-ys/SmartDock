package com.smartdock.service.impl;

import com.smartdock.mapper.AiSearchServiceMapper;
import com.smartdock.service.IAiSearchService.PickedKey;
import com.smartdock.service.support.SearchKeyPool;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.io.IOException;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 联网搜索服务 key 显式化单测（2026-12-19 WP-C，@Tag("local")）。
 *
 * <p>锁定：{@code pickKey} 返回 keyId/source（POOL），空 provider 默认 BOCHA；
 * {@code resolveApiKey} 委托 {@code pickKey} 兼容旧行为；{@code countSearch(..., keyId)}
 * 只给显式 keyId 减包次数、为空回退池子 lastPickedId、两者皆空跳过；{@code reportSearchResult}
 * 显式 keyId 透传给池子、旧签名保持兼容；所有异常吞掉不影响本次搜索。</p>
 */
@Tag("local")
class AiSearchServiceImplKeyUnitTest {

    private static void stubIgnore(MockedStatic<TenantHelper> tenant) {
        tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
            .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
    }

    @Test
    void pickKey_委托钥匙池_显式带keyId与POOL来源_provider空默认BOCHA() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));
        when(pool.pickKey("000000", "BOCHA"))
            .thenReturn(new PickedKey("sk-pool-1", 5L, PickedKey.SOURCE_POOL));

        PickedKey picked = svc.pickKey("000000", null);
        assertThat(picked).isNotNull();
        assertThat(picked.apiKey()).isEqualTo("sk-pool-1");
        assertThat(picked.keyId()).isEqualTo(5L);
        assertThat(picked.source()).isEqualTo("POOL");
        verify(pool).pickKey("000000", "BOCHA");
    }

    @Test
    void pickKey_池空或池查询异常_返回null由调用方回落系统参数() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        AiSearchServiceImpl noPool = new AiSearchServiceImpl(mapper, null, mock(PermissionService.class));
        assertThat(noPool.pickKey("000000", "BOCHA")).isNull();

        SearchKeyPool broken = mock(SearchKeyPool.class);
        when(broken.pickKey(anyString(), anyString())).thenThrow(new RuntimeException("db down"));
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, broken, mock(PermissionService.class));
        assertThatCode(() -> assertThat(svc.pickKey("000000", "BOCHA")).isNull())
            .doesNotThrowAnyException();
    }

    @Test
    void resolveApiKey_委托pickKey返回明文key() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));
        when(pool.pickKey("000000", "BOCHA"))
            .thenReturn(new PickedKey("sk-pool-1", 5L, PickedKey.SOURCE_POOL));
        assertThat(svc.resolveApiKey("000000", "BOCHA")).isEqualTo("sk-pool-1");

        AiSearchServiceImpl noPool = new AiSearchServiceImpl(mapper, null, mock(PermissionService.class));
        assertThat(noPool.resolveApiKey("000000", "BOCHA")).isNull();
    }

    @Test
    void countSearch_显式keyId只减那一条_不回看lastPickedId() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            svc.countSearch("000000", "BOCHA", 88L);
        }
        verify(mapper).incPackUsedById(88L);
        verify(pool, never()).lastPickedId(anyString(), anyString());
    }

    @Test
    void countSearch_keyId为空回退lastPickedId_provider空默认BOCHA() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));
        when(pool.lastPickedId("000000", "BOCHA")).thenReturn(42L);
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            svc.countSearch("000000", null, null);
        }
        verify(mapper).incPackUsedById(42L);
    }

    @Test
    void countSearch_无keyId也无lastPickedId_跳过不计数() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));
        when(pool.lastPickedId("000000", "BOCHA")).thenReturn(null);
        svc.countSearch("000000", "BOCHA", null);
        verify(mapper, never()).incPackUsedById(any());
    }

    @Test
    void countSearch_计数抛异常_吞掉不影响搜索() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));
        when(mapper.incPackUsedById(88L)).thenThrow(new RuntimeException("db down"));
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class)) {
            stubIgnore(tenant);
            assertThatCode(() -> svc.countSearch("000000", "BOCHA", 88L))
                .doesNotThrowAnyException();
        }
    }

    @Test
    void reportSearchResult_显式keyId成功清冷却_失败传异常冷却() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));

        svc.reportSearchResult("000000", "BOCHA", null, 88L);
        verify(pool).reportSuccess("000000", "BOCHA", 88L);

        IOException err = new IOException("web_search upstream HTTP 429");
        svc.reportSearchResult("000000", "BOCHA", err, 88L);
        verify(pool).reportFailure("000000", "BOCHA", err, 88L);
    }

    @Test
    void reportSearchResult_旧签名兼容_回退lastPickedId路径() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        SearchKeyPool pool = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, pool, mock(PermissionService.class));
        svc.reportSearchResult("000000", "BOCHA", null);
        verify(pool).reportSuccess("000000", "BOCHA", null);

        IOException err = new IOException("HTTP 403");
        svc.reportSearchResult("000000", "BOCHA", err);
        verify(pool).reportFailure("000000", "BOCHA", err, null);
    }

    @Test
    void reportSearchResult_池回报异常_吞掉不影响搜索() {
        SearchKeyPool broken = mock(SearchKeyPool.class);
        AiSearchServiceImpl svc = new AiSearchServiceImpl(
            mock(AiSearchServiceMapper.class), broken, mock(PermissionService.class));
        org.mockito.Mockito.doThrow(new RuntimeException("boom"))
            .when(broken).reportSuccess("000000", "BOCHA", 88L);
        assertThatCode(() -> svc.reportSearchResult("000000", "BOCHA", null, 88L))
            .doesNotThrowAnyException();
    }

    @Test
    void 无钥匙池时_countSearch与reportSearchResult静默跳过() {
        AiSearchServiceImpl svc = new AiSearchServiceImpl(
            mock(AiSearchServiceMapper.class), null, mock(PermissionService.class));
        assertThatCode(() -> {
            svc.countSearch("000000", "BOCHA", 88L);
            svc.reportSearchResult("000000", "BOCHA", null, 88L);
            svc.reportSearchResult("000000", "BOCHA", new IOException("429"), 88L);
        }).doesNotThrowAnyException();
    }
}
