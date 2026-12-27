package com.smartdock.market.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

/**
 * 扩展市场读更新日志最新版本（板 Q7 MKT-01）。
 *
 * <p>只读一条版本号：{@code dcs_changelog} 是全局表（application.yml tenant.excludes 已登记），
 * 不按租户过滤；市场 appVersion 是应用版本，取已发布版本全局最新即可，与更新日志页同一来源。</p>
 *
 * @author smartdock
 */
@Mapper
public interface MarketChangelogMapper {

    /**
     * 最新已发布更新日志的版本号（如 {@code v1.16.1}）；没有已发布版本时返回 null。
     * 版本比较口径与 ChangelogService.list 一致：按数字段倒序，同版本再按发布时间、主键倒序。
     */
    @Select("SELECT version FROM dcs_changelog"
        + " WHERE del_flag = '0' AND status = '1'"
        + " ORDER BY string_to_array(ltrim(version, 'v'), '.')::int[] DESC, publish_time DESC, log_id DESC"
        + " LIMIT 1")
    String selectLatestPublishedVersion();
}
