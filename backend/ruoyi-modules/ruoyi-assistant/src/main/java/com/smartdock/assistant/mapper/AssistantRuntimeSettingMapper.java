package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantRuntimeSetting;

/**
 * 运行环境设置（全局一行，tenant_id=000000）。绕过租户插件：
 * 这一行是平台级设置，标题/读取都在 service 里显式带 000000，不随登录租户变化。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantRuntimeSettingMapper extends BaseMapper<AssistantRuntimeSetting> {
}
