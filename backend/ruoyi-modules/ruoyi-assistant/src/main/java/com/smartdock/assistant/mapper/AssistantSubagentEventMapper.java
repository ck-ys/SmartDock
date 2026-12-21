package com.smartdock.assistant.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.smartdock.assistant.domain.model.AssistantSubagentEvent;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 子会话完整事件流 Mapper（WP-A，2026-12-19）。
 *
 * <p>按 {@code seq} 递增存表；REST 轮询按 {@code afterSeq} 增量拉取。{@code payload_json}
 * 是 jsonb 列，写入走 {@code ::jsonb}；所有 SQL 显式带 {@code tenant_id} 谓词。</p>
 */
@InterceptorIgnore(tenantLine = "true")
public interface AssistantSubagentEventMapper extends BaseMapper<AssistantSubagentEvent> {

    /** 追加一条事件（(subagent_run_id, seq) 唯一索引兜底；冲突由运行器重取 seq 重试） */
    @Insert("INSERT INTO assistant_subagent_event"
        + " (id, tenant_id, user_id, parent_thread_id, subagent_run_id, seq, type, payload_json, create_time)"
        + " VALUES (#{e.id}, #{e.tenantId}, #{e.userId}, #{e.parentThreadId}, #{e.subagentRunId},"
        + " #{e.seq}, #{e.type}, #{e.payloadJson}::jsonb, CURRENT_TIMESTAMP)")
    int insertEvent(@Param("e") AssistantSubagentEvent event);

    /** 当前最大事件序号（0=尚无事件；运行器/停止直写终态事件取下一 seq 用） */
    @Select("SELECT COALESCE(MAX(seq), 0) FROM assistant_subagent_event"
        + " WHERE tenant_id = #{tenantId} AND subagent_run_id = #{runId}")
    int maxSeq(@Param("tenantId") String tenantId, @Param("runId") String runId);

    /** 增量拉取：seq > afterSeq 的最多 limit 条，按 seq 升序 */
    @Select("SELECT * FROM assistant_subagent_event"
        + " WHERE tenant_id = #{tenantId} AND parent_thread_id = #{parentThreadId}"
        + " AND subagent_run_id = #{runId} AND seq > #{afterSeq}"
        + " ORDER BY seq ASC LIMIT #{limit}")
    List<AssistantSubagentEvent> selectAfterSeq(@Param("tenantId") String tenantId,
                                                @Param("parentThreadId") String parentThreadId,
                                                @Param("runId") String runId,
                                                @Param("afterSeq") int afterSeq,
                                                @Param("limit") int limit);

    /** 最后 limit 条（seq 升序返回；单查详情「含事件最后 500 条」） */
    @Select("SELECT * FROM ("
        + "SELECT * FROM assistant_subagent_event"
        + " WHERE tenant_id = #{tenantId} AND parent_thread_id = #{parentThreadId}"
        + " AND subagent_run_id = #{runId}"
        + " ORDER BY seq DESC LIMIT #{limit}"
        + ") t ORDER BY seq ASC")
    List<AssistantSubagentEvent> selectLatestByRun(@Param("tenantId") String tenantId,
                                                   @Param("parentThreadId") String parentThreadId,
                                                   @Param("runId") String runId,
                                                   @Param("limit") int limit);

    /** 目录组装每 run 最多保留的最近事件数（按 seq 倒序窗口）；单页 run 最多 200 个，一次最多 1 万条窗口内有界 */
    int ASSEMBLY_EVENTS_PER_RUN_LIMIT = 50;

    /**
     * 目录组装专用：只取 {@code todo} / {@code file_edit} 两类事件（待办 + 已编辑文件），
     * 避免把 text 增量等大流量事件拉进目录查询。
     *
     * <p><b>有界口径（PostgreSQL 窗口函数）</b>：每 run 只保留两类中的最新状态所需事件——
     * ① 最近 {@code ASSEMBLY_EVENTS_PER_RUN_LIMIT} 条（按 seq 倒序窗口）；② 最新一条 {@code todo}
     * 与每个 {@code path} 的最后一条 {@code file_edit}（{@code latest_rn = 1}，即使落在窗口外也保留）。
     * 单 run 输出 ≤ 窗口上限 + 路径数；按 runId、seq 升序返回，保持组装逻辑的新状态覆盖顺序。</p>
     */
    @Select("<script>"
        + "SELECT id, tenant_id, user_id, parent_thread_id, subagent_run_id,"
        + " seq, type, payload_json, create_time FROM ("
        + "SELECT e.*,"
        + " ROW_NUMBER() OVER (PARTITION BY e.subagent_run_id ORDER BY e.seq DESC) AS run_rn,"
        + " ROW_NUMBER() OVER ("
        + "PARTITION BY e.subagent_run_id, e.type,"
        + " CASE WHEN e.type = 'todo' THEN '' ELSE COALESCE(e.payload_json ->> 'path', '') END"
        + " ORDER BY e.seq DESC) AS latest_rn"
        + " FROM assistant_subagent_event e"
        + " WHERE e.tenant_id = #{tenantId} AND e.parent_thread_id = #{parentThreadId}"
        + " AND e.type IN ('todo','file_edit') AND e.subagent_run_id IN "
        + "<foreach collection='runIds' item='rid' open='(' separator=',' close=')'>#{rid}</foreach>"
        + ") t WHERE run_rn &lt;= " + ASSEMBLY_EVENTS_PER_RUN_LIMIT + " OR latest_rn = 1"
        + " ORDER BY subagent_run_id ASC, seq ASC"
        + "</script>")
    List<AssistantSubagentEvent> selectAssemblyEvents(@Param("tenantId") String tenantId,
                                                      @Param("parentThreadId") String parentThreadId,
                                                      @Param("runIds") List<String> runIds);

    /**
     * 目录组装专用：按 run + path 聚合全部 {@code file_edit} 事件的行差总量（不受最近 50 条
     * 窗口限制），保证 {@code editedFiles.added/removed} 与前端按全部事件累加同口径。
     * 只读聚合，不返回 diff 文本；非法/缺失数字按 0 计。
     */
    @Select("<script>"
        + "SELECT e.subagent_run_id AS subagent_run_id,"
        + " COALESCE(e.payload_json ->> 'path', '') AS path,"
        + " COALESCE(SUM(CASE WHEN (e.payload_json ->> 'added') ~ '^[0-9]+$'"
        + " THEN (e.payload_json ->> 'added')::bigint ELSE 0 END), 0) AS added,"
        + " COALESCE(SUM(CASE WHEN (e.payload_json ->> 'removed') ~ '^[0-9]+$'"
        + " THEN (e.payload_json ->> 'removed')::bigint ELSE 0 END), 0) AS removed"
        + " FROM assistant_subagent_event e"
        + " WHERE e.tenant_id = #{tenantId} AND e.parent_thread_id = #{parentThreadId}"
        + " AND e.type = 'file_edit' AND e.subagent_run_id IN "
        + "<foreach collection='runIds' item='rid' open='(' separator=',' close=')'>#{rid}</foreach>"
        + " GROUP BY e.subagent_run_id, COALESCE(e.payload_json ->> 'path', '')"
        + "</script>")
    List<FileEditTotal> selectFileEditTotals(@Param("tenantId") String tenantId,
                                              @Param("parentThreadId") String parentThreadId,
                                              @Param("runIds") List<String> runIds);

    /** 聚合查询行（MyBatis 按下划线转驼峰映射到嵌套类属性） */
    class FileEditTotal {
        private String subagentRunId;
        private String path;
        private Long added;
        private Long removed;

        public String getSubagentRunId() {
            return subagentRunId;
        }

        public void setSubagentRunId(String subagentRunId) {
            this.subagentRunId = subagentRunId;
        }

        public String getPath() {
            return path;
        }

        public void setPath(String path) {
            this.path = path;
        }

        public Long getAdded() {
            return added;
        }

        public void setAdded(Long added) {
            this.added = added;
        }

        public Long getRemoved() {
            return removed;
        }

        public void setRemoved(Long removed) {
            this.removed = removed;
        }
    }

    /** 保留期清理：90 天前事件分批物理删 */
    @Delete("DELETE FROM assistant_subagent_event WHERE id IN ("
        + "SELECT id FROM assistant_subagent_event"
        + " WHERE create_time < #{cutoff} LIMIT #{batch})")
    int deleteExpired(@Param("cutoff") LocalDateTime cutoff, @Param("batch") int batch);

    /** 清人通道：按 (tenant,user) 物理删 */
    @Delete("DELETE FROM assistant_subagent_event WHERE tenant_id = #{tenantId} AND user_id = #{userId}")
    int deleteByUser(@Param("tenantId") String tenantId, @Param("userId") Long userId);

    /** 租户注销兜底：按租户物理删 */
    @Delete("DELETE FROM assistant_subagent_event WHERE tenant_id = #{tenantId}")
    int deleteByTenant(@Param("tenantId") String tenantId);
}
