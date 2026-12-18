package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSandboxConfig;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;

/**
 * Q17 沙箱资源参数（平台级全局一行 tenant_id=000000）。绕过租户插件：SQL 显式带 000000。
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSandboxConfigMapper extends BaseMapper<AssistantSandboxConfig> {

    @Select("SELECT * FROM assistant_sandbox_config WHERE tenant_id = '000000' LIMIT 1")
    AssistantSandboxConfig selectGlobal();

    /** 首次保存与并发保存都走原子 upsert，避免「先查后插」双写撞唯一索引。 */
    @Insert("INSERT INTO assistant_sandbox_config"
        + " (id, tenant_id, cpu, memory_mib, disk_watchdog_mib, update_by, update_time)"
        + " VALUES (#{id}, #{tenantId}, #{cpu}, #{memoryMiB}, #{diskWatchdogMiB}, #{updateBy}, #{updateTime})"
        + " ON CONFLICT (tenant_id) DO UPDATE SET cpu = EXCLUDED.cpu,"
        + " memory_mib = EXCLUDED.memory_mib, disk_watchdog_mib = EXCLUDED.disk_watchdog_mib,"
        + " update_by = EXCLUDED.update_by, update_time = EXCLUDED.update_time")
    int upsertGlobal(AssistantSandboxConfig row);
}
