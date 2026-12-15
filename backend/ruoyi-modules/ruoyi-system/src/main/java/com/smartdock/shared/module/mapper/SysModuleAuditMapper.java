package com.smartdock.shared.module.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.shared.module.domain.SysModuleAudit;
import org.apache.ibatis.annotations.Insert;

/**
 * 业务模块开关审计 数据层（只增不删；与状态同事务写入）。
 *
 * @author smartdock
 */
public interface SysModuleAuditMapper extends BaseMapper<SysModuleAudit> {

    @Insert("insert into sys_module_audit (id, tenant_id, module_key, action, before_status, after_status, version, "
        + "batch_id, actor_user_id, actor_ip, reason, created_at) "
        + "values (#{id}, #{tenantId}, #{moduleKey}, #{action}, #{beforeStatus}, #{afterStatus}, #{version}, "
        + "#{batchId}, #{actorUserId}, #{actorIp}, #{reason}, clock_timestamp())")
    @InterceptorIgnore(tenantLine = "true")
    int insertRow(SysModuleAudit row);
}
