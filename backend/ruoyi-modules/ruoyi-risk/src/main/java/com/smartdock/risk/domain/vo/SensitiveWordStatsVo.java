package com.smartdock.risk.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 敏感词库全量统计 VO(2026-08-23 词库管理页统计卡数据源)。
 *
 * <p>口径=当前租户未删除词条<b>全量</b>计数(旧前端实现只统计当前页, 有误导性)。</p>
 *
 * <p>Q5.8（2026-12-29）：聊天入口暂停后，{@code enabled} 与动作统计 {@code actionMask/actionBlock/actionReview}
 * 只统计<b>当前生效规则</b>（已启用且场景含 FORM 或 FILE）；{@code total} 仍为全部词条（含暂停的聊天词）。</p>
 *
 * @author smartdock
 */
@Data
public class SensitiveWordStatsVo implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /** 词条总数（含已暂停的聊天词） */
    private long total;
    /** 当前生效规则数（启用且场景含表单/文件；聊天词暂停不计入） */
    private long enabled;
    /** 当前生效规则中动作=MASK(替换) 的规则数 */
    private long actionMask;
    /** 当前生效规则中动作=BLOCK(阻断) 的规则数（观察模式下命中只记录） */
    private long actionBlock;
    /** 当前生效规则中动作=REVIEW(转人工复核) 的规则数 */
    private long actionReview;
}
