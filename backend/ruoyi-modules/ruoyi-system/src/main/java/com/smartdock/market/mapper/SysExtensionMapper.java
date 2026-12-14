package com.smartdock.market.mapper;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.market.domain.SysExtension;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;

/**
 * 扩展目录条目 数据层（平台转向 B6）。
 *
 * <p>表是平台级（tenant.excludes），没有租户列。payload 是 jsonb：实体读侧当字符串、
 * 写侧只有这里的定制 SQL（{@code ::jsonb} 显式收口），BaseMapper 的 insert/update
 * 因实体 NEVER 策略不会碰 payload 列。</p>
 *
 * @author smartdock
 */
public interface SysExtensionMapper extends BaseMapper<SysExtension> {

    /**
     * 按 ext_key 幂等 upsert（官方源启动灌种 / 自定义源登记共用）。
     * 冲突时更新目录字段，不动 enabled（下架状态不因重灌被翻回可用）。
     *
     * @return 1=写入（含更新），0=失败
     */
    @Insert("insert into sys_extension (id, source_id, ext_key, kind, name, summary, description, "
        + "version, min_app_version, payload, tags, changelog, enabled, create_time, update_time) values "
        + "(#{e.id}, #{e.sourceId}, #{e.extKey}, #{e.kind}, #{e.name}, #{e.summary}, #{e.description}, "
        + "#{e.version}, #{e.minAppVersion}, #{e.payload}::jsonb, #{e.tags}, #{e.changelog}, #{e.enabled}, "
        + "#{e.createTime}, #{e.updateTime}) "
        + "on conflict (ext_key) do update set source_id = excluded.source_id, kind = excluded.kind, "
        + "name = excluded.name, summary = excluded.summary, description = excluded.description, "
        + "version = excluded.version, min_app_version = excluded.min_app_version, payload = excluded.payload, "
        + "tags = excluded.tags, changelog = excluded.changelog, update_time = excluded.update_time")
    int upsert(@Param("e") SysExtension ext);

    /** 目录默认查询条件：可用条目，按写入序稳定排列 */
    static LambdaQueryWrapper<SysExtension> availableOrderById() {
        return new LambdaQueryWrapper<SysExtension>()
            .eq(SysExtension::getEnabled, SysExtension.ENABLED_YES)
            .orderByAsc(SysExtension::getId);
    }
}
