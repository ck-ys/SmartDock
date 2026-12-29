package org.dromara.system.service.impl;

import jakarta.servlet.http.HttpServletRequest;
import org.dromara.common.core.constant.Constants;
import org.dromara.common.core.utils.ServletUtils;
import org.dromara.common.log.event.LogininforEvent;
import org.dromara.system.domain.bo.SysLogininforBo;
import org.dromara.system.mapper.SysLogininforMapper;
import org.dromara.system.service.ISysClientService;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * Q4.28（2026-12-29 缺陷审计）：登录日志落库前把内网地址与 UA 系统名转成人话。
 */
@Tag("local")
class SysLogininforRecordDisplayTest {

    private static final String WIN10_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
        + "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";

    @Test
    void 登录日志记录局域网地址与可读系统名() throws Exception {
        List<SysLogininforBo> saved = new ArrayList<>();
        SysLogininforServiceImpl service = new SysLogininforServiceImpl(
            mock(SysLogininforMapper.class), mock(ISysClientService.class)) {
            @Override
            public void insertLogininfor(SysLogininforBo bo) {
                saved.add(bo);
            }
        };

        HttpServletRequest request = mock(HttpServletRequest.class);
        when(request.getHeader("User-Agent")).thenReturn(WIN10_UA);
        when(request.getHeader("clientid")).thenReturn(null);

        LogininforEvent event = new LogininforEvent();
        event.setTenantId("000000");
        event.setUsername("tester");
        event.setStatus(Constants.LOGIN_SUCCESS);
        event.setMessage("登录成功");
        event.setRequest(request);

        try (MockedStatic<ServletUtils> servlet = mockStatic(ServletUtils.class)) {
            servlet.when(() -> ServletUtils.getClientIP(request)).thenReturn("192.168.1.20");
            service.recordLogininfor(event);
        }

        assertThat(saved).hasSize(1);
        SysLogininforBo row = saved.get(0);
        assertThat(row.getIpaddr()).isEqualTo("192.168.1.20");
        assertThat(row.getLoginLocation()).isEqualTo("局域网地址");
        assertThat(row.getOs()).isEqualTo("Windows 10 / Server 2016");
        assertThat(row.getBrowser()).isNotBlank();
        assertThat(row.getMsg()).isEqualTo("登录成功");
        assertThat(row.getStatus()).isEqualTo(Constants.SUCCESS);
    }
}
