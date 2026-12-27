package com.smartdock.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 工作台「模型设置」普通成员只读可用模型视图（2026-12-26 企业后台/菜单拍板 Q4-1）。
 *
 * <p>只保留展示白名单字段；不携带 API Key/掩码、接口地址、价格细项、租户或接入状态，
 * 避免把管理端 {@link AiConfigVo} 的敏感字段带到成员接口。</p>
 *
 * @author smartdock
 */
@Data
public class AiConfigAvailableVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 配置ID */
    private Long configId;

    /** 模型厂商（AiProvider 枚举值） */
    private String provider;

    /** 厂商显示名 */
    private String providerName;

    /** 模型名称 */
    private String modelName;

    /** 是否免费档（按次计费且单价为 0） */
    private Boolean free;

    /** 是否当前用途默认模型 */
    private Boolean defaultModel;
}
