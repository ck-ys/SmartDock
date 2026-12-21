package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 记忆自动整理批次出参（P3-2，2026-12-20；形状照计划 §8.5 冻结契约）。
 *
 * <p>{@code GET /assistant/memory/consolidation/list} 返回本人最近 20 批；{@code changes_json}
 * 为空的批次（PLANNED / FAILED）三组给空数组、{@code summaryText} 给空串。</p>
 */
@Data
public class AssistantMemoryConsolidationVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Long id;
    private String triggerReason;
    private String mode;
    private String status;
    private Date createdAt;
    private Date appliedAt;
    private Date restoredAt;
    private List<MergeVo> merges = new ArrayList<>();
    private List<ArchivedVo> archived = new ArrayList<>();
    private List<RuleDedupVo> ruleDedup = new ArrayList<>();
    private String summaryText;

    /** 一组并入：保留条 + 整理前/后的 5 个文字字段 + 被并入的条目 */
    @Data
    public static class MergeVo implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Long keeperId;
        private String keeperTitle;
        private BeforeAfter before = new BeforeAfter();
        private BeforeAfter after = new BeforeAfter();
        private List<AbsorbedVo> absorbed = new ArrayList<>();
    }

    /** 5 个文字字段（整理前 before / 整理后 after 共用形状） */
    @Data
    public static class BeforeAfter implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private String title;
        private String summary;
        private String content;
        private String why;
        private String appliesWhen;
    }

    /** 被并入（转 SUPERSEDED）的一条 */
    @Data
    public static class AbsorbedVo implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Long id;
        private String title;
        private String content;
    }

    /** 归档（转 ARCHIVED）的一条 */
    @Data
    public static class ArchivedVo implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Long id;
        private String title;
    }

    /** 规则去重一组：保留条 + 被替代（转 SUPERSEDED）的条目 */
    @Data
    public static class RuleDedupVo implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Long keeperId;
        private String keeperTitle;
        private List<GoneVo> gone = new ArrayList<>();
    }

    /** 规则去重里被替代的一条 */
    @Data
    public static class GoneVo implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Long id;
        private String content;
    }
}
