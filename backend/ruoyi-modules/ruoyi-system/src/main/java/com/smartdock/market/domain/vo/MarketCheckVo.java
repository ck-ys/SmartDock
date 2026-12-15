package com.smartdock.market.domain.vo;

import lombok.Data;

import java.util.Date;

/**
 * 「检查更新」出参（平台转向 B6）：字段名前后端共用，别改。
 *
 * @author smartdock
 */
@Data
public class MarketCheckVo {

    /** 重灌官方源后，我已装的扩展里有几个来源侧新版本 */
    private int updates;

    /** 本次检查时间 */
    private Date checkedAt;
}
