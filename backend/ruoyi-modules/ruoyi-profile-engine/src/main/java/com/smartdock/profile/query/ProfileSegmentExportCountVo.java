package com.smartdock.profile.query;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 分群成员导出行数预览(批12 D6-Q5)。
 *
 * <p>导出前先给前端一个真实计数，超过上限直接禁用按钮；后端导出时仍会再校验一次，
 * 防止计数与导出之间成员增长。</p>
 *
 * @author smartdock
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class ProfileSegmentExportCountVo {

    /** 本次将导出的成员行数(当前评估批次的成员数) */
    private long count;

    /** 单次导出行数上限 */
    private int limit;

    /** 是否已超过上限(前端据此禁用导出) */
    private boolean overLimit;
}
