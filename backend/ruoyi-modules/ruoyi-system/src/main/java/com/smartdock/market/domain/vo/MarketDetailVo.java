package com.smartdock.market.domain.vo;

import lombok.Data;

import java.util.List;

/**
 * 扩展详情出参（平台转向 B6）：MarketItem 全字段 + 描述 / 更新日志 / 载荷摘要。
 * 字段名前后端共用（工单 §4），别改。
 *
 * @author smartdock
 */
@Data
public class MarketDetailVo extends MarketItemVo {

    private String description;

    private String changelog;

    private PayloadSummaryVo payloadSummary;

    /**
     * 载荷摘要（详情页只给「装了会得到什么」，不吐原始 payload）。
     */
    @Data
    public static class PayloadSummaryVo {

        /** 技能包：包内技能清单 */
        private List<SkillBriefVo> skills;

        /** 连接器：传输类型 / 地址 / 是否只读 */
        private String transportType;

        private String url;

        private String readOnly;

        /** 主题：色板名 */
        private String palette;
    }

    @Data
    public static class SkillBriefVo {

        private String skillId;

        private String name;

        private String minRole;
    }
}
