package com.smartdock.market.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.market.domain.SysExtensionSource;

/**
 * 扩展来源 数据层（平台转向 B6）。表是平台级（tenant.excludes），无租户列。
 *
 * @author smartdock
 */
public interface SysExtensionSourceMapper extends BaseMapper<SysExtensionSource> {
}
