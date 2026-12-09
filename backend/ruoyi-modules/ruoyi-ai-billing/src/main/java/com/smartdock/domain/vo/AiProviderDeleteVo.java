package com.smartdock.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 厂商整厂删除的影响面与结果（2026-12-09 拍板 Q3-1）。
 *
 * <p>dryRun=true 时只算不删：回该厂商在目标租户下的模型/钥匙数量，以及拦阻原因
 * （助手默认模型 / 后台任务默认模型指向待删模型）。dryRun=false 且未被拦阻时
 * 执行软删，回实际删除行数。</p>
 *
 * @author smartdock
 */
@Data
public class AiProviderDeleteVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 目标租户 */
    private String tenantId;

    /** 厂商枚举值 */
    private String provider;

    /** 厂商显示名 */
    private String providerName;

    /** 该厂商在目标租户下的模型行数（未删） */
    private Integer modelCount;

    /** 该厂商在目标租户下的钥匙行数（未删，含停用） */
    private Integer keyCount;

    /** 是否被拦阻（默认模型槽指向待删模型） */
    private Boolean blocked;

    /** 拦阻原因（人话，逐条可展示） */
    private List<String> blockers = new ArrayList<>();

    /** 实际删除的模型行数（dryRun 时为 null） */
    private Integer deletedModels;

    /** 实际删除的钥匙行数（dryRun 时为 null） */
    private Integer deletedKeys;

    /** 是否仅预检 */
    private Boolean dryRun;
}
