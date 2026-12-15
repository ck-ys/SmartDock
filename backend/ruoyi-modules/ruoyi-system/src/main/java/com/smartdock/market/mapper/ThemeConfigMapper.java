package com.smartdock.market.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.dromara.system.domain.SysConfig;

import java.util.Date;

/**
 * 主题色板的租户配置行 数据层（平台转向 B6）。
 *
 * <p>为什么不用 SysConfigMapper + 租户插件：主题处理器是「显式收 tenantId」的
 * 处理器契约（不赌线程上的租户上下文），而绕开租户插件只有
 * {@code @InterceptorIgnore} + SQL 自带租户条件一条正路——给框架的 SysConfigMapper
 * 加注解会波及全表读写，所以这四个显式租户语句收在市场自己的 mapper 里，
 * SQL 一律 {@code #{}} 参数绑定。</p>
 *
 * @author smartdock
 */
@InterceptorIgnore(tenantLine = "true")
public interface ThemeConfigMapper {

    @Select("select config_id, tenant_id, config_name, config_key, config_value, config_type, "
        + "create_time, update_time from sys_config "
        + "where tenant_id = #{tenantId} and config_key = #{configKey}")
    SysConfig selectTenantConfig(@Param("tenantId") String tenantId, @Param("configKey") String configKey);

    @Insert("insert into sys_config (config_id, tenant_id, config_name, config_key, config_value, "
        + "config_type, create_time, update_time) values "
        + "(#{id}, #{tenantId}, #{name}, #{configKey}, #{value}, 'N', #{now}, #{now})")
    int insertTenantConfig(@Param("id") Long id, @Param("tenantId") String tenantId,
                           @Param("name") String name, @Param("configKey") String configKey,
                           @Param("value") String value, @Param("now") Date now);

    @Update("update sys_config set config_value = #{value}, update_time = #{now} "
        + "where tenant_id = #{tenantId} and config_key = #{configKey}")
    int updateTenantConfigValue(@Param("value") String value, @Param("tenantId") String tenantId,
                                @Param("configKey") String configKey, @Param("now") Date now);

    @Delete("delete from sys_config where tenant_id = #{tenantId} and config_key = #{configKey}")
    int deleteTenantConfig(@Param("tenantId") String tenantId, @Param("configKey") String configKey);
}
