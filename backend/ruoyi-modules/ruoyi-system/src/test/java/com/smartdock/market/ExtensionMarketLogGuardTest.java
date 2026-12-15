package com.smartdock.market;

import com.smartdock.market.controller.ExtensionMarketController;
import com.smartdock.market.domain.bo.ExtensionSourceAddBo;
import org.dromara.common.log.annotation.Log;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * ExtensionMarketLogGuardTest（平台转向 B6，R1-1）：操作日志不该存来源清单原文。
 *
 * <p>新增来源的请求体是一整份清单 JSON。清单里本来就不该有凭据（校验器会拦），但
 * 操作日志切面默认会把请求体整段写进 {@code sys_oper_log.oper_param}——能少存一份就
 * 少存一份，所以 {@code addSource} 的 {@code @Log} 必须显式关掉请求参数落库。</p>
 *
 * @author smartdock
 */
@Tag("local")
class ExtensionMarketLogGuardTest {

    @Test
    void 新增来源不把请求体写进操作日志() throws Exception {
        Method addSource = ExtensionMarketController.class.getMethod("addSource", ExtensionSourceAddBo.class);
        Log log = addSource.getAnnotation(Log.class);
        assertNotNull(log, "addSource 要有 @Log（来源新增是写动作，要留审计）");
        assertFalse(log.isSaveRequestData(),
            "清单原文不能进 sys_oper_log.oper_param：@Log 要写 isSaveRequestData = false");
    }
}
