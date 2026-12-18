package org.dromara.system.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.dromara.system.domain.SysTenant;
import org.dromara.system.domain.vo.SysTenantVo;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 租户Mapper接口
 *
 * @author Michelle.Chung
 */
public interface SysTenantMapper extends BaseMapperPlus<SysTenant, SysTenantVo> {

    /** Q20-1 状态守卫：显式租户外查单位（绕过租户插件注入，调用方自己带 tenantId） */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM sys_tenant WHERE tenant_id = #{tenantId} AND del_flag = '0'")
    SysTenantVo selectVoByTenantIdIgnoreTenant(@Param("tenantId") String tenantId);

}
