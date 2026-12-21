package com.smartdock.service.impl;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.smartdock.domain.AiSearchService;
import com.smartdock.domain.vo.AiSearchBalanceVo;
import com.smartdock.mapper.AiSearchServiceMapper;
import com.smartdock.service.support.SearchKeyPool;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 余额查询日志脱敏单测（2026-12-19 dsflash-bugfix P2-3）：非 200 时日志只记状态码/阶段，
 * 不得把上游响应体写进日志（可能含上游响应/敏感信息，与 WebSearchTools 同口径）。
 */
@Tag("local")
class AiSearchServiceImplBalanceLogUnitTest {

    @Test
    void 余额查询非200_日志只记状态码不打印响应体() {
        AiSearchServiceMapper mapper = mock(AiSearchServiceMapper.class);
        AiSearchService row = new AiSearchService();
        row.setId(9L);
        row.setTenantId("000000");
        row.setProvider("BOCHA");
        row.setApiKey("sk-secret-key");
        row.setDelFlag("0");
        when(mapper.selectById(9L)).thenReturn(row);

        AiSearchServiceImpl svc = new AiSearchServiceImpl(mapper, mock(SearchKeyPool.class),
            mock(PermissionService.class));

        HttpRequest req = mock(HttpRequest.class);
        when(req.header(anyString(), anyString())).thenReturn(req);
        when(req.timeout(anyInt())).thenReturn(req);
        HttpResponse resp = mock(HttpResponse.class);
        when(req.execute()).thenReturn(resp);

        int[] statuses = {401, 403, 429, 500, 502};
        try (MockedStatic<TenantHelper> tenant = mockStatic(TenantHelper.class);
             MockedStatic<LoginHelper> login = mockStatic(LoginHelper.class);
             MockedStatic<HttpRequest> http = mockStatic(HttpRequest.class)) {
            tenant.when(() -> TenantHelper.ignore(any(Supplier.class)))
                .thenAnswer(inv -> ((Supplier<?>) inv.getArgument(0)).get());
            http.when(() -> HttpRequest.get(anyString())).thenReturn(req);

            for (int status : statuses) {
                String secret = "SECRET-UPSTREAM-BODY-" + status;
                when(resp.getStatus()).thenReturn(status);
                when(resp.body()).thenReturn("{\"error\":\"" + secret + "\"}");

                AiSearchBalanceVo vo;
                List<String> logs;
                Logger logger = (Logger) LoggerFactory.getLogger(AiSearchServiceImpl.class);
                ListAppender<ILoggingEvent> appender = new ListAppender<>();
                appender.start();
                logger.addAppender(appender);
                try {
                    vo = svc.refreshBalance("000000", 9L);
                } finally {
                    logger.detachAppender(appender);
                }
                logs = appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();

                assertThat(vo.getStatus()).isEqualTo("ERROR");
                assertThat(vo.getBalanceAmount()).isNull();
                assertThat(vo.getMessage()).contains("HTTP " + status);
                assertThat(logs).isNotEmpty();
                assertThat(logs).noneMatch(l -> l.contains(secret));
                assertThat(logs).noneMatch(l -> l.contains("body="));
                assertThat(logs).anyMatch(l -> l.contains("status=" + status));
            }
        }
        verify(mapper, org.mockito.Mockito.times(statuses.length))
            .updateById(any(AiSearchService.class));
    }
}
