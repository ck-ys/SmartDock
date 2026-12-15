package com.smartdock.market.domain.vo;

import lombok.Data;

import java.util.Date;

/**
 * 扩展来源（平台转向 B6）：字段名前后端共用，别改。
 *
 * @author smartdock
 */
@Data
public class MarketSourceVo {

    private Long id;

    private String sourceKey;

    private String name;

    /** OFFICIAL / CUSTOM */
    private String kind;

    /** true=内置官方源（不可删） */
    private Boolean builtin;

    /** 该来源名下的目录条目数（含已下架的） */
    private int extensionCount;

    /** 来源最后更新时间（取来源行的 updateTime） */
    private Date updatedAt;
}
