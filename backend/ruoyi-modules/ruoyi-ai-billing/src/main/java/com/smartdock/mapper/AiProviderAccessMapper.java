package com.smartdock.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import com.smartdock.domain.AiProviderAccess;
import com.smartdock.domain.vo.AiProviderAccessVo;

import java.util.List;

/**
 * 厂商接入层 Mapper（批B，2026-10-09）。
 *
 * @author smartdock
 */
public interface AiProviderAccessMapper extends BaseMapperPlus<AiProviderAccess, AiProviderAccessVo> {

    /**
     * 03C P1 #12：按租户+厂商锁住全部未删钥匙行（事务内行锁），
     * 供「最后一把启用钥匙」守卫在锁后重读重数，防并发双停用/删除绕过。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT id FROM ai_provider_access WHERE tenant_id = #{tenantId} AND provider = #{provider}"
        + " AND del_flag = '0' ORDER BY id FOR UPDATE")
    List<Long> lockProviderKeys(@Param("tenantId") String tenantId, @Param("provider") String provider);
}
