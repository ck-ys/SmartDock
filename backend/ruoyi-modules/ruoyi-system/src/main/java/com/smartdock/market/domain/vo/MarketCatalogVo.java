package com.smartdock.market.domain.vo;

import lombok.Data;

import java.util.List;

/**
 * 目录页聚合出参（平台转向 B6）：字段名前后端共用（工单 §4），别改。
 *
 * @author smartdock
 */
@Data
public class MarketCatalogVo {

    /** 当前应用版本（兼容性判断的基准） */
    private String appVersion;

    private List<MarketSourceVo> sources;

    private List<MarketItemVo> items;
}
