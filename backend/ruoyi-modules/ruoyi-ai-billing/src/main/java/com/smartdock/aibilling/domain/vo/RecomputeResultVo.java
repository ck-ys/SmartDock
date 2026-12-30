package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * 逐租户重算摘要。
 *
 * @author smartdock
 */
@Data
public class RecomputeResultVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 参与重算的租户数 */
    private Integer tenants;

    /** 已更新行数 */
    private Integer updated;

    /** 跳过行数（缺成本 / 失败） */
    private Integer skipped;

    /** 重算失败的租户数（区别于缺成本跳过；预约应用据此决定是否保留 pending 重试） */
    private Integer failed = 0;

    private List<String> warnings = new ArrayList<>();
}
