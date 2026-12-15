package com.smartdock.market.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.market.domain.SysExtensionInstall;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

/**
 * 扩展安装态 数据层（平台转向 B6）。
 *
 * <p>表是租户级，但这里整体 {@code @InterceptorIgnore(tenantLine)} + 每条 SQL / 每个
 * wrapper 显式带 tenantId 条件（同 {@code AssistantSkillMapper} 口径）：市场动作的
 * tenantId 由 controller 解析后显式传入，不赌动态租户上下文。删源保留安装的口径
 * 也落在这里——没有任何按 ext_key / source 维度的批量 delete。</p>
 *
 * @author smartdock
 */
@InterceptorIgnore(tenantLine = "true")
public interface SysExtensionInstallMapper extends BaseMapper<SysExtensionInstall> {

    /**
     * 按 (tenant_id, ext_key) 幂等 upsert：重复点安装不报错、不产生第二行。
     * 冲突时刷新版本 / 引用 / 时间，enabled 保留原值（装过再装不翻启停状态）。
     *
     * @return 1=写入（含更新）
     */
    @Insert("insert into sys_extension_install (id, tenant_id, ext_key, kind, version, enabled, ref_id, "
        + "installed_by, installed_at, update_time) values "
        + "(#{e.id}, #{e.tenantId}, #{e.extKey}, #{e.kind}, #{e.version}, #{e.enabled}, #{e.refId}, "
        + "#{e.installedBy}, #{e.installedAt}, #{e.updateTime}) "
        + "on conflict (tenant_id, ext_key) do update set kind = excluded.kind, version = excluded.version, "
        + "ref_id = excluded.ref_id, update_time = excluded.update_time")
    int upsert(@Param("e") SysExtensionInstall install);
}
