package com.smartdock.assistant.service;

import com.smartdock.assistant.engine.workspace.WorkspaceJanitor;
import com.smartdock.assistant.engine.workspace.WorkspaceTrashLedger;
import com.smartdock.assistant.mapper.AssistantActionMapper;
import com.smartdock.assistant.mapper.AssistantAttachmentMapper;
import com.smartdock.assistant.mapper.AssistantCompactionMapper;
import com.smartdock.assistant.mapper.AssistantConversationMapper;
import com.smartdock.assistant.mapper.AssistantExpertTeamRunMapper;
import com.smartdock.assistant.mapper.AssistantMessageMapper;
import com.smartdock.assistant.mapper.AssistantRunIssueMapper;
import com.smartdock.assistant.mapper.AssistantRunMapper;
import com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.mapper.AssistantSubagentEventMapper;
import com.smartdock.assistant.mapper.AssistantSubagentRunMapper;
import com.smartdock.assistant.mapper.AssistantWebSearchLogMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.mapper.AssistantUserPrefMapper;
import com.smartdock.assistant.mapper.AutomationMapper;
import com.smartdock.assistant.mapper.AutomationRunMapper;
import com.smartdock.assistant.support.SubagentLimits;
import com.smartdock.mission.mapper.NoticeMapper;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.utils.SpringUtils;
import org.dromara.common.redis.utils.RedisUtils;
import org.dromara.common.tenant.helper.TenantHelper;
import org.redisson.client.codec.StringCodec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;

/**
 * 助手数据清除与保留期清理（批 7 · 7C-2，2026-11-20 拍板 Q5 ★ 案 1）。
 *
 * <p><b>历史</b>：批 7（2026-11-20）从旧服务搬来 <b>七表清人与保留期清理</b>；本批（2026-12-18）在
 * {@link #purgeUser} 增加回收站台账 {@code trashLedger} 透传与 {@code WorkspaceJanitor.purgeUserFiles}
 * 工作区清理调用，已不再与旧实现逐行一致。</p>
 *
 * <p><b>两块内容</b>：</p>
 * <ol>
 *   <li><b>清人</b>（GDPR 式，{@link #purgeUser}）：一次事务删 7 张业务表；框架表
 *       {@code agentscope.agentscope_sessions} 必须<b>提交后</b>单独清（事务红线见方法注释），
 *       失败进 Redis 补偿队列由 {@code AssistantRetentionJob} 每分钟重试。</li>
 *   <li><b>保留期清理</b>（{@link #retentionSweep}）：message/issue 90 天，
 *       conversation/run/action/attachment/compaction 180 天，分批物理删。</li>
 * </ol>
 *
 * <p><b>事务红线（G2 实证，照旧）</b>：agentscope 清理绝不能进 {@code purgeUser} 的事务——
 * 该表缺失的环境上 DELETE 报 bad grammar，虽可被 try-catch 吞掉，但失败语句已把 PG 事务
 * 打成 aborted，COMMIT 静默变 ROLLBACK（PG 对 aborted 事务的 COMMIT 不抛错，只返回
 * ROLLBACK tag），七表删除全部无声回滚。故拆两步：事务内只做七表，提交后由编排方
 * （controller / job）调 {@link #purgeAgentscopeSessions}。</p>
 *
 * <p><b>不在本类</b>：会话/消息/run 的读写（→ {@link RunLedgerService} /
 * {@link MessageWriteService} / {@code query.ConversationQueryService}）；
 * 压缩审计行的写入（→ {@link MessageWriteService#appendCompactionRecord}）。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PurgeService {

    private final AssistantMessageMapper messageMapper;
    private final AssistantConversationMapper conversationMapper;
    private final AssistantRunMapper runMapper;
    private final AssistantActionMapper actionMapper;
    private final AssistantAttachmentMapper attachmentMapper;
    private final AssistantCompactionMapper compactionMapper;
    private final AssistantRunIssueMapper issueMapper;
    private final JdbcTemplate jdbcTemplate;
    private final AssistantMemoryMapper memoryMapper;
    private final AssistantMemoryPrefMapper memoryPrefMapper;
    private final AssistantMemoryAutoTaskMapper memoryAutoTaskMapper;
    private final AssistantMemoryConsolidationBatchMapper memoryConsolidationBatchMapper;
    private final AssistantUserPrefMapper userPrefMapper;
    private final NoticeMapper noticeMapper;
    private final AutomationMapper automationMapper;
    private final AutomationRunMapper automationRunMapper;
    private final WorkspaceTrashLedger trashLedger;
    /** 2026-12-19 子智能体批：子会话运行/事件/联网搜索账本 90 天清理与清人 */
    private final AssistantSubagentRunMapper subagentRunMapper;
    private final AssistantSubagentEventMapper subagentEventMapper;
    private final AssistantWebSearchLogMapper webSearchLogMapper;

    /** 个人内容分类（Q20-1）：会话/消息/记忆/偏好/附件/通知/自动化；财务与审计默认保留并匿名化 */
    static final Set<String> ALL_CATEGORIES = Set.of("messages", "conversations", "memory", "preferences",
        "attachments", "notices", "automations", "audit");

    /** 一次清理的分表计数（清理报告数据源） */
    record CleanupCounts(String mode, int messages, int conversations, int runsAnonymized,
                         int actionsAnonymized, int attachments, int compactions, int issues, int memories,
                         int memoryPrefs, int userPrefs, int notices, int automations, int automationRuns,
                         int memoryAutoTasks, int memoryBatches,
                         int subagentRuns, int subagentEvents, int webSearchLogs) {
        /** 旧 14 参构造兼容（记忆与子智能体表未接入前的测试/调用方） */
        CleanupCounts(String mode, int messages, int conversations, int runsAnonymized,
                      int actionsAnonymized, int attachments, int compactions, int issues, int memories,
                      int memoryPrefs, int userPrefs, int notices, int automations, int automationRuns) {
            this(mode, messages, conversations, runsAnonymized, actionsAnonymized, attachments, compactions,
                issues, memories, memoryPrefs, userPrefs, notices, automations, automationRuns, 0, 0, 0, 0, 0);
        }

        /** 记忆批 15 项计数构造兼容（子智能体三表未接入） */
        CleanupCounts(String mode, int messages, int conversations, int runsAnonymized,
                      int actionsAnonymized, int attachments, int compactions, int issues, int memories,
                      int memoryPrefs, int userPrefs, int notices, int automations, int automationRuns,
                      int memoryAutoTasks, int memoryBatches) {
            this(mode, messages, conversations, runsAnonymized, actionsAnonymized, attachments, compactions,
                issues, memories, memoryPrefs, userPrefs, notices, automations, automationRuns,
                memoryAutoTasks, memoryBatches, 0, 0, 0);
        }

        int total() {
            return messages + conversations + runsAnonymized + actionsAnonymized + attachments + compactions
                + issues + memories + memoryPrefs + userPrefs + notices + automations + automationRuns
                + memoryAutoTasks + memoryBatches + subagentRuns + subagentEvents + webSearchLogs;
        }
    }

    /**
     * 清除通道（spec §4.4/§15.7，GDPR 式）：清个人内容，财务与审计保留并匿名化。
     * 兼容原签名：默认清全部个人内容并匿名化审计；事务由外层调用方或本方法包裹。
     */
    @Transactional(rollbackFor = Exception.class)
    public int purgeUser(String tenantId, Long userId) {
        CleanupCounts c = purgePersonal(tenantId, userId, null);
        log.info("[AssistantPersist] 个人清除 tenant={} user={}: message={} conversation={} attachment={} "
                + "memory={} notice={} automation={} auditAnonymized={}",
            tenantId, userId, c.messages(), c.conversations(), c.attachments(), c.memories(), c.notices(),
            c.automations(), c.actionsAnonymized());
        try {
            var wm = SpringUtils.getBean(WorkspaceManager.class);
            new WorkspaceJanitor(wm.getWorkspace(), trashLedger).purgeUserFiles(tenantId, userId);
        } catch (Exception ignored) {
        }
        return c.total();
    }

    /**
     * 两栏清理（Q20-1）：个人内容按所选类别清除；写操作审计与运行/成本归属记录保留并匿名化。
     * 包级可见供同包 PersonalDataCleanupService 在自身事务内调用；public 方法清单由 Batch7cGuardTest 钉死。
     */
    CleanupCounts purgePersonal(String tenantId, Long userId, Set<String> categories) {
        Set<String> chosen = categories == null || categories.isEmpty() ? ALL_CATEGORIES : categories;
        boolean all = chosen.containsAll(ALL_CATEGORIES);
        if (chosen.contains("conversations") || chosen.contains("attachments")) {
            stopActiveSubagents(tenantId, userId);
        }
        int msgs = chosen.contains("messages") ? messageMapper.purgeUser(tenantId, userId) : 0;
        int convs = chosen.contains("conversations") ? conversationMapper.purgeUser(tenantId, userId) : 0;
        int atts = chosen.contains("attachments") ? attachmentMapper.purgeUser(tenantId, userId) : 0;
        int compacts = 0;
        int issues = 0;
        int subRuns = 0;
        int subEvents = 0;
        int searchLogs = 0;
        if (chosen.contains("conversations")) {
            compacts = compactionTableExists() ? compactionMapper.purgeUser(tenantId, userId) : 0;
            issues = issueTableExists() ? issueMapper.purgeUser(tenantId, userId) : 0;
            // 2026-12-19 子智能体：子会话属会话内容（事件先删再删运行行）；先探表防先部署后迁移窗口
            subEvents = subagentEventTableExists() ? subagentEventMapper.deleteByUser(tenantId, userId) : 0;
            subRuns = subagentRunTableExists() ? subagentRunMapper.deleteByUser(tenantId, userId) : 0;
            searchLogs = webSearchLogTableExists() ? webSearchLogMapper.deleteByUser(tenantId, userId) : 0;
            if (expertTeamRunMapper != null && subagentTableExists("assistant_expert_team_run")) {
                expertTeamRunMapper.deleteByUser(tenantId, userId);
            }
            // 项目工作区（契约 §4.3）：个人清除同步删 assistant_folder 行（先探表兼容先部署后迁移窗口）
            if (folderTableExists()) {
                jdbcTemplate.update("DELETE FROM assistant_folder WHERE tenant_id=? AND user_id=?",
                    tenantId, userId);
            }
        }
        int memories = chosen.contains("memory") ? memoryMapper.purgeUser(tenantId, userId) : 0;
        int memTasks = chosen.contains("memory") ? memoryAutoTaskMapper.purgeUser(tenantId, userId) : 0;
        int memBatches = chosen.contains("memory") ? memoryConsolidationBatchMapper.purgeUser(tenantId, userId) : 0;
        int memPrefs = chosen.contains("preferences") ? memoryPrefMapper.purgeUser(tenantId, userId) : 0;
        int userPrefs = chosen.contains("preferences") ? userPrefMapper.purgeUser(tenantId, userId) : 0;
        int notices = chosen.contains("notices") ? noticeMapper.purgeUser(tenantId, userId) : 0;
        int autos = chosen.contains("automations") ? automationMapper.purgeUser(tenantId, userId) : 0;
        int autoRuns = chosen.contains("automations") ? automationRunMapper.purgeUser(tenantId, userId) : 0;
        // Q20-1：财务与审计默认保留并匿名化（写操作审计/运行归属不能随个人清除物理删除）
        int actionsAnon = actionMapper.purgeUser(tenantId, userId);
        int runsAnon = runMapper.purgeUser(tenantId, userId);
        return new CleanupCounts("PERSONAL+AUDIT_ANON",
            msgs, convs, runsAnon, actionsAnon, atts, compacts, issues, memories, memPrefs, userPrefs,
            notices, autos, autoRuns, memTasks, memBatches, subRuns, subEvents, searchLogs);
    }

    /** 清理会话/工作区前先停本实例正在跑的子体，避免删行后子体继续写事件或重建工作区目录 */
    private void stopActiveSubagents(String tenantId, Long userId) {
        try {
            SubagentRunControl control = SpringUtils.getBean(SubagentRunControl.class);
            if (control != null) {
                control.stopByOwner(tenantId, userId);
            }
        } catch (Exception e) {
            log.warn("[AssistantPersist] 清理前停止活跃子智能体失败 tenant={} user={}: {}",
                tenantId, userId, e.toString());
        }
    }

    /** assistant_compaction 是否已建表（同事务只读探测，异常按不存在处理） */
    private boolean compactionTableExists() {
        try {
            Boolean ok = jdbcTemplate.queryForObject(
                "SELECT to_regclass('public.assistant_compaction') IS NOT NULL", Boolean.class);
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            return false;
        }
    }

    /** assistant_run_issue 是否已建表（同款先探表防御，见 compactionTableExists 注释） */
    private boolean issueTableExists() {
        try {
            Boolean ok = jdbcTemplate.queryForObject(
                "SELECT to_regclass('public.assistant_run_issue') IS NOT NULL", Boolean.class);
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            return false;
        }
    }

    private boolean subagentRunTableExists() {
        return subagentTableExists("assistant_subagent_run");
    }

    private boolean subagentEventTableExists() {
        return subagentTableExists("assistant_subagent_event");
    }

    private boolean webSearchLogTableExists() {
        return subagentTableExists("assistant_web_search_log");
    }

    /** assistant_folder 是否已建表（项目工作区表；清人同事务只读探测，异常按不存在处理） */
    private boolean folderTableExists() {
        try {
            Boolean ok = jdbcTemplate.queryForObject(
                "SELECT to_regclass('public.assistant_folder') IS NOT NULL", Boolean.class);
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            return false;
        }
    }

    /** 子智能体三表先探表防御（同上：先部署后迁移窗口里不让清人事务/每日 job 炸） */
    private AssistantExpertTeamRunMapper expertTeamRunMapper;

    @Autowired(required = false)
    void setExpertTeamRunMapper(AssistantExpertTeamRunMapper mapper) {
        this.expertTeamRunMapper = mapper;
    }

    private boolean subagentTableExists(String tableName) {
        try {
            Boolean ok = jdbcTemplate.queryForObject(
                "SELECT to_regclass('public." + tableName + "') IS NOT NULL", Boolean.class);
            return Boolean.TRUE.equals(ok);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * agentscope 官方会话清理（purgeUser 提交后调用；表缺失环境仅日志不阻塞）。
     * session_id = "userId:sessionId" 拼接（§4.4 P0 实证），userId 本身是
     * "t:{tenantId}:{uid}" 前缀形态 → LIKE 前缀精确圈定本人。
     *
     * <p>二站② AU-42：失败不再只留日志——登记进 Redis 补偿集合，由
     * {@code com.smartdock.assistant.engine.persist.AssistantRetentionJob} 每分钟重试，
     * 防「七表已删+框架表残留」的 GDPR 半清除态复活旧历史。重试成功即出队。</p>
     */
    public void purgeAgentscopeSessions(String tenantId, Long userId) {
        try {
            jdbcTemplate.update("DELETE FROM agentscope.agentscope_sessions WHERE session_id LIKE ?",
                "t:" + tenantId + ":" + userId + ":%");
        } catch (Exception e) {
            log.warn("[AssistantPersist] agentscope 会话清理失败(表缺失或仅剩框架表残留), 已入补偿队列: {}", e.getMessage());
            enqueuePurgeCompensation(tenantId, userId);
        }
    }

    /** 补偿队列键（裸键，PD-2 契约：与配额键同走 ignore） */
    static final String PURGE_COMPENSATE_KEY = "assistant:purge:compensate";

    private void enqueuePurgeCompensation(String tenantId, Long userId) {
        try {
            String entry = tenantId + ":" + userId;
            TenantHelper.ignore(() -> {
                org.redisson.api.RSet<String> queue = RedisUtils.getClient()
                    .getSet(PURGE_COMPENSATE_KEY, StringCodec.INSTANCE);
                return queue.add(entry);
            });
        } catch (Exception redisDown) {
            log.error("[AssistantPersist] 补偿登记也失败(Redis 不可用), 残留待人工核查 tenant={} user={}",
                tenantId, userId, redisDown);
        }
    }

    /**
     * 二站② AU-42：补偿重试单条（RetentionJob 每分钟调）——重跑 agentscope 清理，
     * 成功出队；仍失败留队下轮再来（表缺失环境=永久留队无害，量级=失败次数）。
     *
     * @return true=本条已清干净
     */
    public boolean retryPurgeAgentscopeSessions(String tenantId, Long userId) {
        try {
            jdbcTemplate.update("DELETE FROM agentscope.agentscope_sessions WHERE session_id LIKE ?",
                "t:" + tenantId + ":" + userId + ":%");
            return true;
        } catch (Exception e) {
            log.warn("[AssistantPersist] agentscope 补偿重试仍失败: {}", e.getMessage());
            return false;
        }
    }

    /** 二站② AU-42：补偿队列快照（RetentionJob 读；["tenantId:userId"]） */
    public Set<String> purgeCompensationQueue() {
        try {
            return TenantHelper.ignore(() -> {
                org.redisson.api.RSet<String> queue = RedisUtils.getClient()
                    .getSet(PURGE_COMPENSATE_KEY, StringCodec.INSTANCE);
                return queue.readAll();
            });
        } catch (Exception e) {
            return Set.of();
        }
    }

    /** 二站② AU-42：补偿出队（单条成功后调） */
    public void dequeuePurgeCompensation(String entry) {
        try {
            TenantHelper.ignore(() -> {
                org.redisson.api.RSet<String> queue = RedisUtils.getClient()
                    .getSet(PURGE_COMPENSATE_KEY, StringCodec.INSTANCE);
                return queue.remove(entry);
            });
        } catch (Exception ignored) {
            // 出队失败=下轮重试幂等无害
        }
    }

    /** 保留期清理（message/issue 90 天；conversation·run·action·attachment·compaction 180 天），分批物理删 */
    public void retentionSweep(int batch) {
        int total = 0;
        int n;
        do {
            n = messageMapper.deleteExpired(batch);
            total += n;
        } while (n >= batch);
        log.info("[AssistantPersist] 保留期清理 message 删除 {} 行", total);
        int convs = 0;
        do {
            n = conversationMapper.deleteExpired(batch);
            convs += n;
        } while (n >= batch);
        int runs = 0;
        do {
            n = runMapper.deleteExpired(batch);
            runs += n;
        } while (n >= batch);
        int acts = 0;
        do {
            n = actionMapper.deleteExpired(batch);
            acts += n;
        } while (n >= batch);
        // 083/ISSUE-F14-02 修：附件行纳入保留期清理（原版 deleteExpired 是死代码零调用方，
        // 表+307KB 级 parsed_text 永久累积）；与 conversation 同 180 天口径
        int atts = 0;
        do {
            n = attachmentMapper.deleteExpired(batch);
            atts += n;
        } while (n >= batch);
        // 批A 回修（三审 P1）：压缩记录纳入保留期清理（180 天口径，防审计行无界增长）。
        // 二审 P1 回修：表缺失环境（先部署后迁移）不让每日 job 整体报错
        int compacts = 0;
        if (compactionTableExists()) {
            do {
                n = compactionMapper.deleteExpired(batch);
                compacts += n;
            } while (n >= batch);
        }
        // 2026-11-11 Q1-3：问题表 90 天清理（拍板原文「加个定时清理」）——与消息表同期，
        // 先探表防「先部署后迁移」窗口炸每日 job
        int issues = 0;
        if (issueTableExists()) {
            do {
                n = issueMapper.deleteExpired(batch);
                issues += n;
            } while (n >= batch);
        }
        // 2026-12-19 子智能体批：子会话运行/事件/联网搜索账本 90 天清理（与 message/issue 同期；先探表）
        LocalDateTime subagentCutoff = LocalDateTime.now(ZoneId.of("Asia/Shanghai"))
            .minusDays(SubagentLimits.RETENTION_DAYS);
        int subEvents = 0;
        if (subagentEventTableExists()) {
            do {
                n = subagentEventMapper.deleteExpired(subagentCutoff, batch);
                subEvents += n;
            } while (n >= batch);
        }
        int subRuns = 0;
        if (subagentRunTableExists()) {
            do {
                n = subagentRunMapper.deleteExpired(subagentCutoff, batch);
                subRuns += n;
            } while (n >= batch);
        }
        int searchLogs = 0;
        if (webSearchLogTableExists()) {
            do {
                n = webSearchLogMapper.deleteExpired(subagentCutoff, batch);
                searchLogs += n;
            } while (n >= batch);
        }
        log.info("[AssistantPersist] 保留期清理 conversation={} run={} action={} attachment={} compaction={} 行(180 天) issue={} 行(90 天)",
            convs, runs, acts, atts, compacts, issues);
        int teamRuns = 0;
        if (expertTeamRunMapper != null && subagentTableExists("assistant_expert_team_run")) {
            do {
                n = expertTeamRunMapper.deleteExpired(subagentCutoff, batch);
                teamRuns += n;
            } while (n >= batch);
        }
        log.info("[AssistantPersist] 保留期清理 subagent_event={} subagent_run={} web_search_log={} 行(90 天)",
            subEvents, subRuns, searchLogs);
        log.info("[AssistantPersist] 保留期清理 expert_team_run={} 行(90 天)", teamRuns);
    }

    /** 080/ISSUE-R13-3 修配套：清人前的该用户 thread 清单（悬挂缓存/步骤缓冲按 thread
     *  键驻留内存，purgeUser 删行后控制器据此逐 thread 清缓存） */
    public List<String> threadIdsOfUser(String tenantId, Long userId) {
        return conversationMapper.threadIdsOfUser(tenantId, userId);
    }
}
