package com.smartdock.assistant.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

/**
 * 记忆页概览出参（P0-2）：形状一次定全，P1/P3 只填值不改形状。
 */
@Data
public class AssistantMemoryOverviewVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    private Boolean tenantEnabled;
    private Boolean userEnabled;
    private Integer activeCount;
    private Integer maxCount;
    private Integer catalogCount;
    private Integer catalogChars;
    private Boolean tenantAutoEnabled;
    private Integer autoCallsToday;
    private Integer autoCallLimit;
    private List<RecentAuto> recentAuto = new ArrayList<>();
    private Consolidation consolidation = new Consolidation();

    @Data
    public static class RecentAuto implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Long memoryId;
        private Long actionId;
        private String title;
        private Date createTime;
    }

    @Data
    public static class Consolidation implements Serializable {

        @Serial
        private static final long serialVersionUID = 1L;

        private Date lastAt;
        private Integer pendingPreviewCount;
    }
}
