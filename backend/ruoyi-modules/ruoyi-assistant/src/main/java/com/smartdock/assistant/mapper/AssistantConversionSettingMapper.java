package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantConversionSetting;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 转换运行时运营开关（全局一行，tenant_id=000000）。绕过租户插件：这是平台级设置，
 * 读写都显式带 000000，不随登录租户变化（与 AssistantRuntimeSettingMapper 同纪律）。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantConversionSettingMapper extends BaseMapper<AssistantConversionSetting> {

    @Select("SELECT * FROM assistant_conversion_setting WHERE tenant_id='000000' LIMIT 1")
    AssistantConversionSetting selectGlobal();

    @Insert("INSERT INTO assistant_conversion_setting (id, tenant_id, paused, update_by, update_time)"
        + " VALUES (#{id}, '000000', #{paused}, #{userId}, CURRENT_TIMESTAMP)"
        + " ON CONFLICT (tenant_id) DO UPDATE SET paused=excluded.paused,"
        + " update_by=excluded.update_by, update_time=CURRENT_TIMESTAMP")
    int upsertGlobal(@Param("id") Long id, @Param("paused") String paused, @Param("userId") Long userId);
}
