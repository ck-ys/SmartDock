package org.dromara.test.assistant;

import org.dromara.common.log.annotation.Log;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.PutMapping;
import com.smartdock.assistant.controller.AssistantUserPrefController;
import com.smartdock.assistant.domain.bo.AssistantUserPrefBo;

import java.lang.reflect.Method;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 操作日志参数守卫：回答偏好是用户自由文本，不写进 sys_oper_log.oper_param。
 */
@Tag("local")
class AssistantUserPrefLogGuardTest {

    @Test
    void changesUseADistinctUrlSoOldServersRejectThem() throws Exception {
        Method save = AssistantUserPrefController.class.getMethod("save", AssistantUserPrefBo.class);
        String[] paths = save.getAnnotation(PutMapping.class).value();
        assertTrue(Arrays.asList(paths).contains("/changes"));
        assertTrue(Arrays.asList(paths).contains(""));
    }

    @Test
    void answerPreferenceIsExcludedFromOperLogParams() throws Exception {
        Method save = AssistantUserPrefController.class.getMethod("save", AssistantUserPrefBo.class);
        Log log = save.getAnnotation(Log.class);
        assertNotNull(log);
        assertTrue(log.isSaveRequestData());
        assertTrue(Arrays.asList(log.excludeParamNames()).contains("answerPreference"));
        assertFalse(Arrays.asList(log.excludeParamNames()).contains("sendKey"), "其余常规开关仍照旧记录");
    }
}
