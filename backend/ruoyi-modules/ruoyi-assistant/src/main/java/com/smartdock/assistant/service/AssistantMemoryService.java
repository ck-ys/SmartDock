package com.smartdock.assistant.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantMemoryEditBo;
import com.smartdock.assistant.domain.model.AssistantMemory;
import com.smartdock.assistant.domain.model.AssistantMemoryAutoTask;
import com.smartdock.assistant.domain.model.AssistantMemoryPref;
import com.smartdock.assistant.domain.model.DigestResult;
import com.smartdock.assistant.domain.vo.AssistantMemoryOverviewVo;
import com.smartdock.assistant.engine.core.AssistantMemoryAutoLimits;
import com.smartdock.assistant.infrastructure.AssistantMemoryAutoQuota;
import com.smartdock.assistant.mapper.AssistantMemoryAutoTaskMapper;
import com.smartdock.assistant.mapper.AssistantMemoryConsolidationBatchMapper;
import com.smartdock.assistant.mapper.AssistantMemoryMapper;
import com.smartdock.assistant.mapper.AssistantMemoryPrefMapper;
import com.smartdock.assistant.support.AssistantMemoryCards;
import com.smartdock.assistant.support.AssistantMemoryConsolidationRules;
import com.smartdock.assistant.support.AssistantMemoryFacts;
import com.smartdock.assistant.support.AssistantPiiFilter;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.service.ConfigService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 助手长期记忆存储服务（批 6 题 2 案 1，2026-11-20 按表归属从 556 行旧服务拆出）。
 *
 * <p><b>边界</b>：只碰记忆自有两张表（{@code assistant_memory} /
 * {@code assistant_memory_pref}）——清单/搜索/行内编辑/删除/开关/归档/导出/清空，
 * 以及按问题相关性取数的注入摘要（30s 进程内缓存）。</p>
 *
 * <p><b>为什么摘要在这里</b>：缓存失效点 6 处（save / remove / edit / 开关 / 清空 / 归档），
 * 只有 save 一处在回合写路径（legacy 回合服务，旧→新允许）；若摘要在旧区，
 * remove/edit/开关/清空/归档 5 处都会变成新根→legacy，直接踩门禁第 8 条。</p>
 *
 * <p>写路径（save / saveReturningId / 回合统计）因要碰会话表与回合台账，留在
 * {@link com.smartdock.assistant.service.AssistantMemoryTurnService}；
 * 判定与打分等纯函数在 {@link AssistantMemoryFacts}。</p>
 *
 * <p>缓存口径：进程内 30s TTL（写后立即失效本进程；多节点部署下其它节点最迟 30s 过期——
 * 记忆注入对时效不敏感，可接受，注释钉死防误当 bug 排查）。缓存键含问题指纹；
 * 条目另存问题原文，命中时再比一次（防 hashCode 碰撞串味）；条目数封顶，写满先清过期再整体清空。</p> */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantMemoryService {

    private static final long DIGEST_TTL_MS = 30_000;
    /** 进程内缓存条目上限：正常量级（每用户几分钟内几个问题）远达不到，纯防长期机泄漏 */
    private static final int DIGEST_CACHE_MAX = 4096;
    /** 到这条线就顺手清一遍过期条目：问题原文只在缓存里留 30s，不必等到 4096 才回收 */
    private static final int DIGEST_SWEEP_AT = 256;

    private final AssistantMemoryMapper memoryMapper;
    private final AssistantMemoryPrefMapper prefMapper;
    private final AssistantPiiFilter piiFilter;
    /** 租户生效配置（概览页的租户记忆总开关，只读） */
    private final AssistantConfigService configService;

    /** 独立 ObjectMapper（纯单测不能碰 Spring 静态 JsonUtils） */
    private static final ObjectMapper OVERVIEW_MAPPER = new ObjectMapper();
    /** 概览「刚刚自动记下」回看窗口：30 分钟 */
    private static final long RECENT_AUTO_WINDOW_MS = 30L * 60_000L;
    /** 概览「刚刚自动记下」最多返回条数 */
    private static final int RECENT_AUTO_LIMIT = 20;

    /**
     * P1 自动记的概览数据源（可空 setter 注入：纯单测手工 new 维度的旧构造无需改动，
     * 未注入时概览的 P1 字段保持 P0 占位空值）。
     */
    private AssistantMemoryAutoTaskMapper autoTaskMapper;
    private AssistantMemoryAutoQuota autoMemoryQuota;
    /** 系统参数（每日上限读取：本租户 → 000000 → Spring 属性默认） */
    private ConfigService sysConfigService;
    /** 每日自动调用上限的 Spring 属性默认（系统参数 assistant.memory.auto.daily-limit 缺键时用，默认 60） */
    @Value("${assistant.memory.auto.daily-limit:60}")
    private int autoDailyLimit = 60;

    @Autowired(required = false)
    public void setAutoMemoryDependencies(AssistantMemoryAutoTaskMapper autoTaskMapper,
                                          AssistantMemoryAutoQuota autoMemoryQuota,
                                          ConfigService sysConfigService) {
        this.autoTaskMapper = autoTaskMapper;
        this.autoMemoryQuota = autoMemoryQuota;
        this.sysConfigService = sysConfigService;
    }

    /** 纯单测旧入口（无系统参数服务，每日上限走 Spring 属性默认） */
    public void setAutoMemoryDependencies(AssistantMemoryAutoTaskMapper autoTaskMapper,
                                          AssistantMemoryAutoQuota autoMemoryQuota) {
        setAutoMemoryDependencies(autoTaskMapper, autoMemoryQuota, null);
    }

    /**
     * P3 整理批次读取（可空 setter 注入：纯单测旧构造无需改动，未注入时概览的 P3 字段保持占位空值）。
     */
    private AssistantMemoryConsolidationBatchMapper consolidationMapper;

    @Autowired(required = false)
    public void setConsolidationMapper(AssistantMemoryConsolidationBatchMapper consolidationMapper) {
        this.consolidationMapper = consolidationMapper;
    }

    /** digest 缓存：key=tenant:user:questionHash → [0]=过期时刻, [1]=DigestResult（null=查过无命中）,
     *  [2]=问题原文, [3]=写入时代际号, [4]=写入时归档代际 */
    private final Map<String, Object[]> digestCache = new ConcurrentHashMap<>();

    /** 清单缓存（P2）：key=tenant:user → [0]=过期时刻, [1]=Catalog, [2]=写入时代际号, [3]=写入时归档代际 */
    private final Map<String, Object[]> catalogCache = new ConcurrentHashMap<>();

    /** 每用户代际号：写后失效 +1；读路径算完发现代际变了就不再回填（防 cache-aside 把旧值灌回） */
    private final Map<String, Long> digestEpoch = new ConcurrentHashMap<>();

    /** 归档跨租户批量改表，拿不到用户清单：整体代际 +1（命中/回填都先比这一代） */
    private final AtomicLong archiveEpoch = new AtomicLong();

    /** 生效中清单（新→旧；题7 主列表） */
    public List<AssistantMemory> listForUser(String tenantId, Long userId) {
        return memoryMapper.listByUserStatus(tenantId, userId, AssistantMemoryFacts.ST_ACTIVE);
    }

    /** 历史清单（题7/题8：被替代 + 已归档，合并按 id 倒序） */
    public List<AssistantMemory> listHistory(String tenantId, Long userId) {
        List<AssistantMemory> out = new ArrayList<>();
        out.addAll(memoryMapper.listByUserStatus(tenantId, userId, AssistantMemoryFacts.ST_SUPERSEDED));
        out.addAll(memoryMapper.listByUserStatus(tenantId, userId, AssistantMemoryFacts.ST_ARCHIVED));
        out.sort((a, b) -> Long.compare(b.getId(), a.getId()));
        return out;
    }

    /** 容量/条数用量（题7「3 / 50 条」只算生效中） */
    public int countActive(String tenantId, Long userId) {
        return memoryMapper.countByUser(tenantId, userId);
    }

    /** 记忆页删除（属主谓词在 SQL；删别人=影响 0 行） */
    public boolean remove(String tenantId, Long userId, Long id) {
        boolean ok = memoryMapper.deleteOwn(tenantId, userId, id) > 0;
        if (ok) {
            evictAfterCommit(tenantId, userId);
        }
        return ok;
    }

    /**
     * 记忆页行内编辑（P0-2 起收结构化入参，只有这一条编辑路径）：正文规则不变——与保存口同一套闸：
     * 先 PII 脱敏再长度截断（顺序不可反：先截会把跨边界的 18 位身份证切出 17 位前缀，正则认不出=明文落库）
     * + 空内容拒绝 + 精确去重。属主谓词在 SQL（改他人=0 行）。类型/主题键随内容在同一条 UPDATE 里重算
     * （两段写会留下「内容新、主题旧」的中间态）。
     *
     * <p>结构化 5 字段：没传（null）=不动；空串=清空；传值=先脱敏再按列宽截断后保存。
     * 标题没传时，自动生成的标题（恰好等于旧正文前 20 字）跟着新正文走，用户自己填的不动。
     * 关联编号只保留本人、当前生效、且不是这一条自己的。编辑后来源 AI/AUTO → MANUAL。</p>
     *
     * <p><b>事务红线（二轮席1 P2-6）</b>：本方法只许在<b>无外层事务</b>的调用链里用——
     * catch 掉 DuplicateKeyException 后 PG 事务已废，若被外层 {@code @Transactional} 包住，
     * 后续语句会 25P02、外层提交静默变回滚（{@code ProfileEventServiceImpl} 登记过的同款坑）。
     * 未来若要收进事务方法，须改走「REQUIRES_NEW + 重试」的保存口同款姿势。</p>
     */
    public boolean edit(String tenantId, Long userId, Long id, AssistantMemoryEditBo bo) {
        String rawContent = bo == null ? null : bo.getContent();
        String content = rawContent == null ? "" : rawContent.trim();
        if (content.isEmpty()) {
            return false;
        }
        if (content.length() > AssistantMemoryFacts.MAX_INPUT_CHARS) {
            content = content.substring(0, AssistantMemoryFacts.MAX_INPUT_CHARS);
        }
        content = piiFilter.mask(content, tenantId);
        if (content == null || content.isEmpty()) {
            return false;
        }
        if (content.length() > AssistantMemoryFacts.MAX_CONTENT) {
            content = content.substring(0, AssistantMemoryFacts.MAX_CONTENT);
        }
        AssistantMemory row = memoryMapper.selectById(id);
        if (row == null || !tenantId.equals(row.getTenantId()) || !userId.equals(row.getUserId())) {
            return false;
        }
        boolean contentChanged = !content.equals(row.getContent());
        if (contentChanged && memoryMapper.countByContent(tenantId, userId, content) > 0) {
            return false;
        }

        // 标题的贴心规则：没传标题时，自动生成的标题（恰好等于旧正文前 20 字）跟着新正文走；
        // 用户自己填过的标题不动。传空串 = 清空；传值 = 脱敏截断后保存。
        String oldTitle = row.getTitle();
        String title;
        if (bo.getTitle() == null) {
            if (oldTitle != null && oldTitle.equals(AssistantMemoryCards.titleFallback(row.getContent()))) {
                title = AssistantMemoryCards.titleFallback(content);
            } else {
                title = oldTitle;
            }
        } else {
            title = AssistantMemoryCards.cleanOptional(bo.getTitle(),
                AssistantMemoryCards.TITLE_MAX, piiFilter, tenantId);
        }
        String summary = bo.getSummary() == null ? row.getSummary()
            : AssistantMemoryCards.cleanOptional(bo.getSummary(),
                AssistantMemoryCards.SUMMARY_MAX, piiFilter, tenantId);
        String why = bo.getWhy() == null ? row.getWhy()
            : AssistantMemoryCards.cleanOptional(bo.getWhy(),
                AssistantMemoryCards.WHY_MAX, piiFilter, tenantId);
        String appliesWhen = bo.getAppliesWhen() == null ? row.getAppliesWhen()
            : AssistantMemoryCards.cleanOptional(bo.getAppliesWhen(),
                AssistantMemoryCards.APPLIES_MAX, piiFilter, tenantId);
        String relatedIds = bo.getRelatedIds() == null ? row.getRelatedIds()
            : resolveEditRelatedIds(tenantId, userId, id, bo.getRelatedIds());

        boolean changed = contentChanged
            || !Objects.equals(title, row.getTitle())
            || !Objects.equals(summary, row.getSummary())
            || !Objects.equals(why, row.getWhy())
            || !Objects.equals(appliesWhen, row.getAppliesWhen())
            || !Objects.equals(relatedIds, row.getRelatedIds());
        if (!changed) {
            return true;
        }
        // 用户手动改过正文/卡片 → 来源标 MANUAL；原本就是 MANUAL / 其它历史取值的不动（D16）。
        String source = row.getSource();
        if (AssistantMemoryCards.SOURCE_AI.equals(source) || AssistantMemoryCards.SOURCE_AUTO.equals(source)) {
            source = AssistantMemoryCards.SOURCE_MANUAL;
        }
        boolean ok;
        try {
            ok = memoryMapper.updateOwnCard(tenantId, userId, id, content,
                AssistantMemoryFacts.detectType(content), AssistantMemoryFacts.topicKeyOf(content),
                title, summary, why, appliesWhen, relatedIds, source, new Date()) > 0;
        } catch (DuplicateKeyException e) {
            // D1 唯一索引：编辑改出来的主题键与另一条生效记忆相撞——拒绝而不是 500
            return false;
        }
        if (ok) {
            evictAfterCommit(tenantId, userId);
        }
        return ok;
    }

    /** 编辑时的关联编号：只保留本人、当前生效、且不是这一条自己的编号；空 → null */
    private String resolveEditRelatedIds(String tenantId, Long userId, Long selfId, List<String> rawRelated) {
        List<Long> parsed = AssistantMemoryCards.cleanRelatedIds(
            AssistantMemoryCards.parseRelatedIds(rawRelated));
        if (parsed.isEmpty()) {
            return null;
        }
        List<AssistantMemory> owned = memoryMapper.listActiveByIds(tenantId, userId, parsed);
        Set<Long> allowed = new HashSet<>();
        if (owned != null) {
            for (AssistantMemory m : owned) {
                if (m != null && m.getId() != null) {
                    allowed.add(m.getId());
                }
            }
        }
        List<Long> kept = AssistantMemoryCards.keepAllowedRelatedIds(parsed, allowed, selfId);
        return AssistantMemoryCards.relatedIdsToJson(kept);
    }

    /** 记忆页概览（P0-2；P1-8 补值）：本人开关、条数、清单规模，及租户自动记开关/今日用量/最近 30 分钟自动记下。 */
    public AssistantMemoryOverviewVo overview(String tenantId, Long userId) {
        AssistantConfigService.EffectiveConfig cfg = configService == null ? null : configService.effective(tenantId);
        boolean tenantEnabled = cfg != null && "1".equals(cfg.memoryEnabled());
        AssistantMemoryCards.Catalog catalog = catalog(tenantId, userId);

        AssistantMemoryOverviewVo vo = new AssistantMemoryOverviewVo();
        vo.setTenantEnabled(tenantEnabled);
        vo.setUserEnabled(isUserEnabled(tenantId, userId));
        vo.setActiveCount(countActive(tenantId, userId));
        vo.setMaxCount(AssistantMemoryFacts.MAX_PER_USER);
        vo.setCatalogCount(catalog.count());
        vo.setCatalogChars(catalog.chars());
        // P1 才有：自动记开关与今日用量；依赖未注入（旧纯单测手工构造）保留 P0 占位空值
        if (autoTaskMapper != null && autoMemoryQuota != null) {
            vo.setTenantAutoEnabled(tenantEnabled && cfg != null && cfg.memoryAutoEnabled());
            vo.setAutoCallsToday((int) autoMemoryQuota.usedToday(tenantId, userId));
            vo.setAutoCallLimit(AssistantMemoryAutoLimits.read(sysConfigService, tenantId, autoDailyLimit));
            List<AssistantMemoryOverviewVo.RecentAuto> recent = new ArrayList<>();
            List<AssistantMemory> mine = memoryMapper.listByUser(tenantId, userId);
            Set<Long> aliveIds = new HashSet<>();
            if (mine != null) {
                for (AssistantMemory m : mine) {
                    if (m != null && m.getId() != null) {
                        aliveIds.add(m.getId());
                    }
                }
            }
            List<AssistantMemoryAutoTask> tasks = autoTaskMapper.listRecentDone(tenantId, userId,
                new Date(System.currentTimeMillis() - RECENT_AUTO_WINDOW_MS), RECENT_AUTO_LIMIT);
            if (tasks != null) {
                Set<Long> seen = new HashSet<>();
                for (AssistantMemoryAutoTask t : tasks) {
                    if (t == null || t.getResultJson() == null || t.getResultJson().isBlank()) {
                        continue;
                    }
                    try {
                        JsonNode root = OVERVIEW_MAPPER.readTree(t.getResultJson());
                        JsonNode saved = root == null ? null : root.get("saved");
                        if (saved == null || !saved.isArray()) {
                            continue;
                        }
                        for (JsonNode item : saved) {
                            if (item == null || !item.isObject()) {
                                continue;
                            }
                            JsonNode idNode = item.get("memoryId");
                            if (idNode == null || !idNode.canConvertToLong()) {
                                continue;
                            }
                            long memoryId = idNode.asLong();
                            if (!aliveIds.contains(memoryId) || !seen.add(memoryId)) {
                                continue;
                            }
                            AssistantMemoryOverviewVo.RecentAuto ra = new AssistantMemoryOverviewVo.RecentAuto();
                            ra.setMemoryId(memoryId);
                            JsonNode actionNode = item.get("actionId");
                            ra.setActionId(actionNode != null && actionNode.canConvertToLong()
                                ? actionNode.asLong() : null);
                            JsonNode titleNode = item.get("title");
                            ra.setTitle(titleNode != null && !titleNode.isNull() ? titleNode.asText() : null);
                            ra.setCreateTime(t.getUpdateTime());
                            recent.add(ra);
                        }
                    } catch (Exception e) {
                        log.warn("[AssistantMemory] 概览 recentAuto 解析失败 task={}: {}", t.getId(), e.getMessage());
                    }
                }
            }
            vo.setRecentAuto(recent);
        } else {
            vo.setTenantAutoEnabled(null);
            vo.setAutoCallsToday(null);
            vo.setAutoCallLimit(null);
            vo.setRecentAuto(new ArrayList<>());
        }
        AssistantMemoryOverviewVo.Consolidation consolidation = new AssistantMemoryOverviewVo.Consolidation();
        if (consolidationMapper != null) {
            consolidation.setLastAt(consolidationMapper.latestActivityAt(tenantId, userId));
            consolidation.setPendingPreviewCount(consolidationMapper.countByStatus(tenantId, userId,
                AssistantMemoryConsolidationRules.ST_PREVIEW));
        } else {
            consolidation.setLastAt(null);
            consolidation.setPendingPreviewCount(0);
        }
        vo.setConsolidation(consolidation);
        return vo;
    }

    /**
     * 生效记忆 → 清单行（按传入顺序，调用方给的是新→旧）：{@code #编号 标题｜摘要}，
     * 标题空用正文前 20 字兜底（与迁移回填同一口径）。概览的清单规模与 P2 模型侧常驻清单
     * 共用这一处，两边数出来的条数才对得上。
     */
    public List<String> catalogLines(List<AssistantMemory> active) {
        List<String> lines = new ArrayList<>();
        if (active == null) {
            return lines;
        }
        for (AssistantMemory m : active) {
            if (m == null) {
                continue;
            }
            String line = AssistantMemoryCards.catalogLine(m.getId(), m.getContent(), m.getTitle(), m.getSummary());
            if (line != null) {
                lines.add(line);
            }
        }
        return lines;
    }

    /**
     * 清单常驻（P2，2026-12-20）：全部生效记忆的「编号 + 标题 + 摘要」，30 秒进程内缓存，
     * 与摘要缓存共用失效点（保存 / 编辑 / 删除 / 开关 / 归档 / 清空后立即失效）。
     */
    public AssistantMemoryCards.Catalog catalog(String tenantId, Long userId) {
        String userKey = tenantId + ":" + userId;
        long epoch0 = digestEpoch.getOrDefault(userKey, 0L);
        long arch0 = archiveEpoch.get();
        Object[] cached = catalogCache.get(userKey);
        long now = System.currentTimeMillis();
        if (cached != null && (Long) cached[0] > now
            && Objects.equals(cached[2], epoch0) && Objects.equals(cached[3], arch0)) {
            return (AssistantMemoryCards.Catalog) cached[1];
        }
        AssistantMemoryCards.Catalog result = buildCatalog(tenantId, userId);
        // 算的过程中该用户发生过写、或期间做过归档 → 不回填，避免把写前快照盖在失效之后
        if (digestEpoch.getOrDefault(userKey, 0L) == epoch0 && archiveEpoch.get() == arch0) {
            if (catalogCache.size() >= DIGEST_SWEEP_AT) {
                sweepExpired(now);
            }
            catalogCache.put(userKey, new Object[]{now + DIGEST_TTL_MS, result, epoch0, arch0});
        }
        return result;
    }

    private AssistantMemoryCards.Catalog buildCatalog(String tenantId, Long userId) {
        if (!isUserEnabled(tenantId, userId)) {
            return AssistantMemoryCards.Catalog.empty();
        }
        List<AssistantMemory> rows = memoryMapper.listByUserStatus(
            tenantId, userId, AssistantMemoryFacts.ST_ACTIVE);
        if (rows == null || rows.isEmpty()) {
            return AssistantMemoryCards.Catalog.empty();
        }
        List<AssistantMemoryCards.CatalogEntry> entries = new ArrayList<>();
        for (AssistantMemory m : rows) {
            if (m == null || m.getId() == null) {
                continue;
            }
            String title = m.getTitle();
            if (title == null || title.isBlank()) {
                title = AssistantMemoryCards.titleFallback(m.getContent());
            }
            entries.add(new AssistantMemoryCards.CatalogEntry(m.getId(), title, m.getSummary()));
        }
        return AssistantMemoryCards.buildCatalog(entries);
    }

    /**
     * 按编号读完整卡片（只返回本人的）；只有读到的编号才回写 {@code last_used_at}
     * （清单本身不回写——避免每轮清单把归档判据刷满）。
     */
    public List<AssistantMemory> readCards(String tenantId, Long userId, List<Long> ids) {
        if (!isUserEnabled(tenantId, userId)) {
            return List.of();
        }
        List<Long> wanted = AssistantMemoryCards.cleanRelatedIds(ids);
        if (wanted.isEmpty()) {
            return List.of();
        }
        List<AssistantMemory> found = memoryMapper.listActiveByIds(tenantId, userId, wanted);
        if (found == null || found.isEmpty()) {
            return List.of();
        }
        List<AssistantMemory> out = new ArrayList<>();
        List<Long> used = new ArrayList<>();
        for (AssistantMemory m : found) {
            if (m == null || m.getId() == null) {
                continue;
            }
            // SQL 已带租户+用户双谓词；这里再校一次归属，防 mapper 被改错/单测替身漏过
            if (!tenantId.equals(m.getTenantId()) || !userId.equals(m.getUserId())) {
                continue;
            }
            out.add(m);
            used.add(m.getId());
        }
        if (!used.isEmpty()) {
            touchQuietly(tenantId, userId, used);
        }
        return out;
    }

    /**
     * 注入用摘要（题9 案1）：按当前问题给每条打分，取相关 TopK，再按字数预算截断。
     *
     * <p>无相关问题（全部 0 分）→ 返回 null，不注入。命中行回写 last_used_at（题10 归档判据）。</p>
     */
    public DigestResult digest(String tenantId, Long userId, String question) {
        String userKey = tenantId + ":" + userId;
        long epoch0 = digestEpoch.getOrDefault(userKey, 0L);
        long arch0 = archiveEpoch.get();
        String key = userKey + ":" + (question == null ? "" : question.hashCode());
        Object[] cached = digestCache.get(key);
        long now = System.currentTimeMillis();
        if (cached != null && (Long) cached[0] > now && Objects.equals(cached[2], question)
            && Objects.equals(cached[3], epoch0) && Objects.equals(cached[4], arch0)) {
            return (DigestResult) cached[1];
        }
        DigestResult result = buildDigest(tenantId, userId, question);
        if (result != null) {
            touchQuietly(tenantId, userId, result.ids());
        }
        // 算的过程中该用户发生过写、或期间做过归档 → 不回填，避免把写前快照盖在失效之后
        if (digestEpoch.getOrDefault(userKey, 0L) == epoch0 && archiveEpoch.get() == arch0) {
            if (digestCache.size() >= DIGEST_SWEEP_AT) {
                sweepExpired(now);
            }
            digestCache.put(key, new Object[]{now + DIGEST_TTL_MS, result, question, epoch0, arch0});
        }
        return result;
    }

    /** 只读摘要（批A三审 P1）：/status/context 等读接口专用——不回写 last_used_at，
     *  不污染题10 的 90 天归档判据；也不走缓存（读接口低频，直接算）。
     *  2026-11-15 三审席1/席3 P1：带本轮最后一条用户提问——与注入路径同口径打分，
     *  不相关时同样返回 null（面板据此显示「本轮没注入记忆」，而不是记忆库总量）。 */
    public DigestResult digestReadOnly(String tenantId, Long userId, String question) {
        return buildDigest(tenantId, userId, question);
    }

    /** 无问题上下文版（旧调用面保留；/status/context 已改用带 question 的重载） */
    public DigestResult digestReadOnly(String tenantId, Long userId) {
        return buildDigest(tenantId, userId, null);
    }

    private void touchQuietly(String tenantId, Long userId, List<Long> ids) {
        try {
            memoryMapper.touchUsed(tenantId, userId, ids, new Date());
        } catch (RuntimeException e) {
            // 回写失败不影响注入（归档判据退化为「一直未使用」，不会误删）
            log.warn("[AssistantMemory] last_used_at 回写失败: {}", e.getMessage());
        }
    }

    /** 兼容旧签名（无问题上下文=全量按新→旧取，行为同升级前，仅用于无法拿到问题的路径） */
    public String digest(String tenantId, Long userId) {
        DigestResult r = digest(tenantId, userId, null);
        return r == null ? null : r.text();
    }

    private DigestResult buildDigest(String tenantId, Long userId, String question) {
        if (!isUserEnabled(tenantId, userId)) {
            return null;
        }
        List<AssistantMemory> rows = memoryMapper.listByUserStatus(
            tenantId, userId, AssistantMemoryFacts.ST_ACTIVE);
        if (rows.isEmpty()) {
            return null;
        }
        List<AssistantMemory> ranked;
        if (question == null || question.isBlank()) {
            ranked = rows; // 无问题上下文：保持旧口径（新→旧）
        } else {
            List<Scored> scored = new ArrayList<>();
            for (AssistantMemory r : rows) {
                int s = AssistantMemoryFacts.scoreOf(r.getContent(), question);
                if (s > 0) {
                    scored.add(new Scored(r, s));
                }
            }
            if (scored.isEmpty()) {
                return null; // 题9：没有相关的不注入
            }
            scored.sort((a, b) -> b.score != a.score ? Integer.compare(b.score, a.score)
                : Long.compare(b.row.getId(), a.row.getId()));
            ranked = new ArrayList<>();
            for (Scored s : scored) {
                if (ranked.size() >= AssistantMemoryFacts.MAX_DIGEST_ITEMS) {
                    break;
                }
                ranked.add(s.row);
            }
        }

        List<String> contents = new ArrayList<>();
        List<Long> rankedIds = new ArrayList<>();
        for (AssistantMemory r : ranked) {
            contents.add(r.getContent());
            rankedIds.add(r.getId());
        }
        return AssistantMemoryFacts.joinWithBudget(contents, rankedIds, AssistantMemoryFacts.MAX_DIGEST_CHARS);
    }

    /** 本人开关（题10）：缺行=默认开启；租户总闸在装配期判，不在这里 */
    public boolean isUserEnabled(String tenantId, Long userId) {
        AssistantMemoryPref pref = prefMapper.selectOwn(tenantId, userId);
        return pref == null || !"0".equals(pref.getEnabled());
    }

    /** 设本人开关（题10）；返回是否开启 */
    public boolean setUserEnabled(String tenantId, Long userId, boolean enabled) {
        prefMapper.upsertOwn(com.baomidou.mybatisplus.core.toolkit.IdWorker.getId(),
            tenantId, userId, enabled ? "1" : "0", new Date());
        evictAfterCommit(tenantId, userId);
        return enabled;
    }

    /** 归档扫描（题10）：90 天没被注入过的 ACTIVE 条 → ARCHIVED；返回条数 */
    public int archiveStale() {
        Date before = AssistantMemoryFacts.archiveBefore(new Date(), AssistantMemoryFacts.ARCHIVE_DAYS);
        int n = memoryMapper.archiveStale(before, new Date());
        if (n > 0) {
            // 跨租户扫描拿不到受影响用户清单，直接整体清空（条目有上限，成本可忽略）；
            // 先升整体代际，让清空瞬间还在算的旧快照放弃回填
            archiveEpoch.incrementAndGet();
            digestCache.clear();
            catalogCache.clear();
            log.info("[AssistantMemory] 归档 {} 条 90 天未使用的记忆", n);
        }
        return n;
    }

    /** 清空本人全部（题10；含历史），返回删除行数；同时清掉自动记任务与整理批次，防清空后批次仍带旧正文或等待位再写回 */
    public int clearAll(String tenantId, Long userId) {
        int n = memoryMapper.clearAllOwn(tenantId, userId);
        if (autoTaskMapper != null) {
            autoTaskMapper.purgeUser(tenantId, userId);
        }
        if (consolidationMapper != null) {
            consolidationMapper.purgeUser(tenantId, userId);
        }
        evictAfterCommit(tenantId, userId);
        return n;
    }

    /** 写后立即失效本进程缓存（该用户全部问题指纹）+ 代际号 +1（让飞行中的旧快照放弃回填） */
    private void evict(String tenantId, Long userId) {
        String userKey = tenantId + ":" + userId;
        digestEpoch.merge(userKey, 1L, Long::sum);
        String prefix = userKey + ":";
        digestCache.keySet().removeIf(k -> k.startsWith(prefix));
        catalogCache.remove(userKey);
    }

    /** 事务内调用时推迟到提交后失效——提交前失效会被另一个读请求用「还没提交的旧行」重新灌满缓存 */
    private void evictAfterCommit(String tenantId, Long userId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evict(tenantId, userId);
                }
            });
        } else {
            evict(tenantId, userId);
        }
    }

    /** 写满上限时先清过期条目；清完仍满则整体清空（宁可再生，不让 Map 无限长） */
    private void sweepExpired(long now) {
        digestCache.entrySet().removeIf(e -> (Long) e.getValue()[0] <= now);
        catalogCache.entrySet().removeIf(e -> (Long) e.getValue()[0] <= now);
        if (digestCache.size() >= DIGEST_CACHE_MAX || catalogCache.size() >= DIGEST_CACHE_MAX) {
            archiveEpoch.incrementAndGet(); // 整体清空同样要挡回填
            digestCache.clear();
            catalogCache.clear();
        }
    }

    /**
     * 供回合写路径调用（旧→新允许）：save 落库后让本服务立即丢弃该用户摘要缓存，
     * 否则新存的记忆最迟 30s 才出现在注入里。事务内与 edit/remove 同口径，推迟到提交后。
     */
    public void invalidateDigestCache(String tenantId, Long userId) {
        evictAfterCommit(tenantId, userId);
    }

    /** 仅供单测/工具：暴露当前缓存大小（排查「改了不生效」时确认缓存行为） */
    public int cacheSize() {
        return digestCache.size() + catalogCache.size();
    }

    /** 测试辅助：清空缓存（代际一并重置，防上一用例的飞行中结果串到下一用例） */
    public void clearCacheForTest() {
        digestCache.clear();
        catalogCache.clear();
        digestEpoch.clear();
        archiveEpoch.incrementAndGet();
    }

    /** 导出用（题10）：全部条目按 id 倒序（含状态） */
    public List<AssistantMemory> exportRows(String tenantId, Long userId) {
        List<AssistantMemory> rows = new ArrayList<>(memoryMapper.listByUser(tenantId, userId));
        rows.sort((a, b) -> Long.compare(b.getId(), a.getId()));
        return rows.isEmpty() ? Collections.emptyList() : rows;
    }

    private record Scored(AssistantMemory row, int score) {
    }
}
