package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.model.AssistantExpertPackage;
import com.smartdock.assistant.domain.model.AssistantExpertReview;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.domain.vo.AssistantExpertListVo;
import com.smartdock.assistant.domain.vo.AssistantExpertReviewVo;
import com.smartdock.assistant.domain.vo.AssistantExpertVo;
import com.smartdock.assistant.mapper.AssistantExpertPackageMapper;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.ExpertPackageScanner;
import com.smartdock.assistant.support.ExpertSnapshot;
import com.smartdock.assistant.support.ExpertSnapshotCodec;
import com.smartdock.assistant.support.KbBindingCodec;
import com.smartdock.assistant.support.SubagentLimits;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * 专家模式一期服务：读路径（列表可见性 / 绑定校验 / 根会话快照校验）与预置专家种子。
 *
 * <p>可见性口径：普通成员只回 {@code publish_status='shared'}；有编辑权的管理员回本租户
 * 全部非 NULL 状态（可用 status 过滤）；{@code publish_status IS NULL} 的纯派活定义永不回列表；
 * 跨租户与软删行按不存在处理。排序：预置（builtin）优先，再按 sort、id。</p>
 *
 * <p>快照校验 fail-closed：快照缺失、格式非法或重算 sha256 与 snapshot_sha256 不一致一律抛
 * 业务异常并记 error，绝不静默回落实时定义行。</p>
 *
 * <p><b>懒补种子的事务事实</b>：{@link #listExperts} 内部直接调 {@link #ensureBuiltinExperts} 属于同类自调用，
 * {@link #seedBuiltinExperts} 上的 {@code @Transactional} 在懒补路径不经过 Spring 代理（不会新开事务）。
 * 这里刻意保持现有幂等实现：每条插入独立提交，靠 {@code (tenant_id, slug)} 预检 + 数据库唯一索引 /
 * {@code ON CONFLICT DO NOTHING} 保证重复不写、并发不炸；不为此加自注入代理等复杂度。</p>
 *
 * <p><b>列表规模前提</b>：每租户专家在几十个以内，本批整租户读进内存再在 {@link #filterAndSort} 过滤
 * （不做 SQL 谓词下推）；将来规模变大时把 category / status / q 谓词下推到 Mapper 查询并加分页。</p>
 */
@Slf4j
@Service
public class AssistantExpertService {

    /** 预置专家 slug（种子幂等键的一部分） */
    public static final String SEED_CONTRACT_REVIEW = "contract-review";
    public static final String SEED_WEEKLY_REPORT = "weekly-report";
    public static final String SEED_POLICY_QA = "policy-qa";

    private static final List<String> PRESET_TOOLS = List.of(
        "read_file", "grep_files", "glob_files", "list_files", "doc_toolbox");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 审慎专家约束未满足时的统一错误文案（提交 / 审核通过 / 会话绑定 / 快照装配共用） */
    public static final String CAUTIOUS_KB_REQUIRED_MESSAGE =
        "审慎专家必须绑定知识库，并选择「知识库不可用时拒绝回答」";

    private final AssistantSubagentDefMapper defMapper;
    private final AssistantExpertReviewMapper reviewMapper;
    private final AssistantExpertPackageMapper packageMapper;
    /** 审慎边界校验用：查连接是否存在/启用与允许知识库范围（只读；单测兼容构造可为 null） */
    private final AssistantKbConnectionService kbConnectionService;

    @Autowired
    public AssistantExpertService(AssistantSubagentDefMapper defMapper,
                                  AssistantExpertReviewMapper reviewMapper,
                                  AssistantExpertPackageMapper packageMapper,
                                  AssistantKbConnectionService kbConnectionService) {
        this.defMapper = defMapper;
        this.reviewMapper = reviewMapper;
        this.packageMapper = packageMapper;
        this.kbConnectionService = kbConnectionService;
    }

    /** 单测兼容构造：不查专家包表，来源包显示名留空。 */
    public AssistantExpertService(AssistantSubagentDefMapper defMapper,
                                  AssistantExpertReviewMapper reviewMapper,
                                  AssistantExpertPackageMapper packageMapper) {
        this(defMapper, reviewMapper, packageMapper, null);
    }

    /** 单测兼容构造：不查专家包表，来源包显示名留空。 */
    public AssistantExpertService(AssistantSubagentDefMapper defMapper,
                                  AssistantExpertReviewMapper reviewMapper) {
        this(defMapper, reviewMapper, null, null);
    }

    // ------------------------------------------------------------------
    // 读路径
    // ------------------------------------------------------------------

    /** GET /assistant/subagent/experts：按查看者权限与过滤条件返回专家列表（旧 5 参重载：可见全部=编辑权）。 */
    public AssistantExpertListVo listExperts(String tenantId, boolean canEdit, String category,
                                             String status, String q) {
        return listExperts(tenantId, canEdit, canEdit, category, status, q);
    }

    /**
     * GET /assistant/subagent/experts：按查看者权限与过滤条件返回专家列表。
     *
     * <p>{@code canViewAll} 控制可见范围与归属字段（编辑权 / 审核权 / assistant:config 只读管理员可见
     * 本租户全部非 NULL 状态并回 ownerId/ownerName）；{@code canEdit} 仍只表示真实编辑权，原样进 VO。</p>
     */
    public AssistantExpertListVo listExperts(String tenantId, boolean canEdit, boolean canViewAll,
                                             String category, String status, String q) {
        if (tenantId == null || tenantId.isBlank()) {
            return new AssistantExpertListVo(List.of());
        }
        // 运行期新建租户：首次读列表前幂等懒补 3 个预置专家；懒补失败只 warn，列表照常返回
        try {
            ensureBuiltinExperts(tenantId);
        } catch (Exception e) {
            log.warn("[Expert] 预置专家懒补失败，列表照常返回 tenant={}: {}", tenantId, e.getMessage());
        }
        List<AssistantSubagentDef> rows = defMapper.selectByTenant(tenantId);
        List<AssistantSubagentDef> visible = filterAndSort(rows, tenantId, canViewAll, category, status, q);
        // 看不到全部的成员不回 ownerId / ownerName，也不查昵称；可见全部者一次 IN 批量取昵称（不逐条查）
        Map<Long, String> ownerNames = Map.of();
        if (canViewAll) {
            List<Long> ownerIds = new ArrayList<>();
            for (AssistantSubagentDef row : visible) {
                if (row.getOwnerId() != null && row.getOwnerId() > 0) {
                    ownerIds.add(row.getOwnerId());
                }
            }
            ownerNames = loadUserNicknames(tenantId, ownerIds);
        }
        Map<String, String> packageNames = loadPackageNames(tenantId, visible);
        List<AssistantExpertVo> items = new ArrayList<>();
        for (AssistantSubagentDef row : visible) {
            Long ownerId = row.getOwnerId();
            String packageDisplayName = row.getPackageId() == null
                ? null : packageNames.get(row.getPackageId());
            items.add(canViewAll
                ? toVo(row, canEdit, ownerId, ownerId == null ? null : ownerNames.get(ownerId),
                    packageDisplayName)
                : toVo(row, canEdit, null, null, packageDisplayName));
        }
        return new AssistantExpertListVo(items);
    }

    /** 专家详情（GET /{id}）：成员只见 shared 且私有字段为 null；作者与管理员见全量 + 审核字段（旧 4 参重载：可见全部=编辑权）。 */
    public AssistantExpertDetailVo detail(String tenantId, Long userId, boolean canEdit, Long id) {
        return detail(tenantId, userId, canEdit, canEdit, id);
    }

    /**
     * 专家详情（GET /{id}）：成员只见 shared 且私有字段为 null；作者、编辑管理员、只读管理员（canViewAll）
     * 见全量 + 审核字段；VO 的 canEdit 仍只回真实编辑权。
     */
    public AssistantExpertDetailVo detail(String tenantId, Long userId, boolean canEdit, boolean canViewAll,
                                          Long id) {
        requireTenant(tenantId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        AssistantSubagentDef row = requireVisibleExpert(tenantId, id);
        boolean owner = userId != null && row.getOwnerId() != null && row.getOwnerId().equals(userId);
        boolean full = canEdit || canViewAll || owner;
        if (!full && !"shared".equalsIgnoreCase(row.getPublishStatus())) {
            throw new ServiceException("专家不存在", 404);
        }
        String ownerName = null;
        String lastReject = null;
        if (full) {
            Long ownerId = row.getOwnerId();
            if (ownerId != null && ownerId > 0) {
                ownerName = loadUserNicknames(tenantId, List.of(ownerId)).get(ownerId);
            }
            lastReject = reviewMapper.selectLastRejectReason(tenantId, id);
        }
        return toDetailVo(row, userId, canEdit, ownerName, lastReject, canViewAll,
            packageDisplayName(tenantId, row.getPackageId()));
    }

    /**
     * 审核记录（GET /{id}/reviews）：审核人或作者可看；只读、按时间倒序。
     * 非作者非审核人看 shared 回 403、看非 shared 按不存在 404（不泄露草稿存在性）。
     */
    public List<AssistantExpertReviewVo> listReviews(String tenantId, Long userId, boolean canReview, Long id) {
        requireTenant(tenantId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        AssistantSubagentDef row = requireVisibleExpert(tenantId, id);
        boolean owner = userId != null && row.getOwnerId() != null && row.getOwnerId().equals(userId);
        if (!canReview && !owner) {
            if (!"shared".equalsIgnoreCase(row.getPublishStatus())) {
                throw new ServiceException("专家不存在", 404);
            }
            throw new ServiceException("无权查看审核记录", 403);
        }
        List<AssistantExpertReview> rows = reviewMapper.selectByExpert(tenantId, id);
        List<Long> operatorIds = new ArrayList<>();
        if (rows != null) {
            for (AssistantExpertReview r : rows) {
                if (r != null && r.getOperatorId() != null && r.getOperatorId() > 0) {
                    operatorIds.add(r.getOperatorId());
                }
            }
        }
        Map<Long, String> names = loadUserNicknames(tenantId, operatorIds);
        List<AssistantExpertReviewVo> out = new ArrayList<>();
        if (rows != null) {
            for (AssistantExpertReview r : rows) {
                if (r == null) {
                    continue;
                }
                out.add(new AssistantExpertReviewVo(r.getAction(), r.getReason(),
                    r.getOperatorId() == null ? null : names.get(r.getOperatorId()), r.getCreateTime()));
            }
        }
        return out;
    }

    /**
     * 详情 VO 组装（读路径与写路径共用）：full=作者或管理员才回私有字段与归属/审核字段；
     * 成员仅 shared 可见（其余按不存在 404），但公开字段 toolsMode / toolCount 始终回填。
     */
    static AssistantExpertDetailVo toDetailVo(AssistantSubagentDef row, Long viewerId, boolean canEdit,
                                              String ownerName, String lastRejectReason) {
        return toDetailVo(row, viewerId, canEdit, ownerName, lastRejectReason, false, null);
    }

    /**
     * 同 {@link #toDetailVo(AssistantSubagentDef, Long, boolean, String, String)}；{@code reviewerFull=true}
     * 用于审核接口回包（有 expert:review 权限的审核人可看非 shared 行的全量字段，但 canEdit 仍按真实编辑权回填）。
     */
    static AssistantExpertDetailVo toDetailVo(AssistantSubagentDef row, Long viewerId, boolean canEdit,
                                              String ownerName, String lastRejectReason, boolean reviewerFull) {
        return toDetailVo(row, viewerId, canEdit, ownerName, lastRejectReason, reviewerFull, null);
    }

    static AssistantExpertDetailVo toDetailVo(AssistantSubagentDef row, Long viewerId, boolean canEdit,
                                              String ownerName, String lastRejectReason,
                                              boolean reviewerFull, String packageDisplayName) {
        boolean owner = viewerId != null && row.getOwnerId() != null && row.getOwnerId().equals(viewerId);
        boolean full = canEdit || owner || reviewerFull;
        if (!full && !"shared".equalsIgnoreCase(row.getPublishStatus())) {
            throw new ServiceException("专家不存在", 404);
        }
        String toolsMode = normalizeToolsMode(row.getToolsMode());
        List<String> allowedTools = ExpertSnapshotCodec.parseStringList(row.getAllowedTools());
        Integer toolCount = "custom".equals(toolsMode) ? allowedTools.size() : null;
        String sourceKind = row.getSourceKind();
        if (sourceKind == null || sourceKind.isBlank()) {
            sourceKind = "1".equals(row.getBuiltin()) ? "builtin" : "manual";
        }
        ExpertPackageContentService.RecommendedMeta meta =
            ExpertPackageContentService.defaultRecommendedMeta(row.getPackageId());
        boolean cautious = meta != null ? meta.cautious()
            : ExpertPackageScanner.isCautiousPackage(row.getPackageId());
        return new AssistantExpertDetailVo(
            row.getId(),
            row.getSlug(),
            row.getName(),
            row.getColor() == null ? SubagentLimits.DEFAULT_COLOR : row.getColor(),
            row.getIcon(),
            row.getCategory(),
            ExpertSnapshotCodec.parseStringList(row.getTags()),
            ExpertSnapshotCodec.parseStringList(row.getQuickPrompts()),
            row.getDescription() == null ? "" : row.getDescription(),
            row.getPublishStatus(),
            sourceKind,
            "1".equals(row.getBuiltin()),
            "1".equals(row.getEnabled()),
            canEdit,
            full ? row.getOwnerId() : null,
            full ? ownerName : null,
            full ? row.getLockVersion() : null,
            full ? row.getPublishedAt() : null,
            full ? lastRejectReason : null,
            toolsMode,
            toolCount,
            full ? row.getSystemPrompt() : null,
            full ? row.getModelConfigId() : null,
            full ? row.getThinkTier() : null,
            full ? allowedTools : null,
            full ? Boolean.valueOf("1".equals(row.getInjectConventions())) : null,
            parseKbBindingOrNull(row.getKbBinding()),
            row.getPackageId(),
            row.getPackageVersion(),
            row.getPackageId() == null ? null : packageDisplayName,
            cautious,
            "1".equals(row.getKbEnforced()),
            meta != null && meta.disclaimer() != null ? meta.disclaimer() : "",
            meta != null ? meta.prohibited() : List.of());
    }

    /** 按来源包 id 批量取包显示名（同租户；包被移除时该 id 不在 map 中）。 */
    private Map<String, String> loadPackageNames(String tenantId, List<AssistantSubagentDef> rows) {
        Map<String, String> out = new LinkedHashMap<>();
        if (packageMapper == null || rows == null) {
            return out;
        }
        Set<String> ids = new LinkedHashSet<>();
        for (AssistantSubagentDef row : rows) {
            if (row != null && row.getPackageId() != null && !row.getPackageId().isBlank()) {
                ids.add(row.getPackageId());
            }
        }
        for (String id : ids) {
            AssistantExpertPackage pkg = packageMapper.selectByTenantAndPackage(tenantId, id);
            if (pkg != null) {
                String display = pkg.getDisplayName();
                out.put(id, display == null || display.isBlank() ? id : display);
            }
        }
        return out;
    }

    private String packageDisplayName(String tenantId, String packageId) {
        if (packageMapper == null || packageId == null || packageId.isBlank()) {
            return null;
        }
        AssistantExpertPackage pkg = packageMapper.selectByTenantAndPackage(tenantId, packageId);
        if (pkg == null) {
            return null;
        }
        String display = pkg.getDisplayName();
        return display == null || display.isBlank() ? packageId : display;
    }

    /** 详情回显知识来源绑定：库内值非法时按无知识来源处理（不因历史坏行让详情接口 500）。 */
    static KbBinding parseKbBindingOrNull(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return KbBindingCodec.parse(raw);
        } catch (RuntimeException e) {
            log.warn("[Expert] 专家知识来源绑定解析失败，按无知识来源回显: {}", e.getMessage());
            return null;
        }
    }

    private static String normalizeToolsMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return "all";
        }
        return raw.trim().toLowerCase(Locale.ROOT);
    }

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
    }

    /** 专家行可见性前置：本租户 + 未删 + publish_status 非 NULL；否则按不存在 404。 */
    private AssistantSubagentDef requireVisibleExpert(String tenantId, Long id) {
        AssistantSubagentDef row = defMapper.selectByIdTenant(tenantId, id);
        if (row == null || !Objects.equals(tenantId, row.getTenantId())
            || "1".equals(row.getDelFlag()) || row.getPublishStatus() == null
            || row.getPublishStatus().isBlank()) {
            throw new ServiceException("专家不存在", 404);
        }
        return row;
    }

    /** 批量取用户昵称（一次 IN 查询；过滤空 / 非正 id 与重复）。 */
    Map<Long, String> loadUserNicknames(String tenantId, Collection<Long> userIds) {
        if (userIds == null || userIds.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = new ArrayList<>();
        for (Long id : userIds) {
            if (id != null && id > 0 && !ids.contains(id)) {
                ids.add(id);
            }
        }
        if (ids.isEmpty()) {
            return Map.of();
        }
        return parseUserNicknames(defMapper.selectUserNicknames(tenantId, ids));
    }

    /**
     * 可见性与排序纯函数（单测锚点）：租户一致 + 未删 + publish_status 非 NULL +
     * 成员仅 shared / 可见全部（canViewAll，参数名沿用旧签名）可见非 NULL 状态（status 过滤）+
     * category/q 过滤；预置优先，再按 sort、id。
     */
    public static List<AssistantSubagentDef> filterAndSort(List<AssistantSubagentDef> rows,
                                                           String tenantId, boolean canEdit,
                                                           String category, String status, String q) {
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        String categoryFilter = category == null ? null : category.trim();
        if (categoryFilter != null && categoryFilter.isEmpty()) {
            categoryFilter = null;
        }
        String statusFilter = status == null ? null : status.trim().toLowerCase(Locale.ROOT);
        if (statusFilter != null && statusFilter.isEmpty()) {
            statusFilter = null;
        }
        String keyword = q == null ? null : q.trim().toLowerCase(Locale.ROOT);
        if (keyword != null && keyword.isEmpty()) {
            keyword = null;
        }
        List<AssistantSubagentDef> out = new ArrayList<>();
        for (AssistantSubagentDef row : rows) {
            if (row == null || !Objects.equals(tenantId, row.getTenantId())) {
                continue;
            }
            if ("1".equals(row.getDelFlag())) {
                continue;
            }
            String publish = row.getPublishStatus();
            if (publish == null || publish.isBlank()) {
                continue;
            }
            String normalizedPublish = publish.trim().toLowerCase(Locale.ROOT);
            if (!canEdit && !"shared".equals(normalizedPublish)) {
                continue;
            }
            if (statusFilter != null && !statusFilter.equals(normalizedPublish)) {
                continue;
            }
            if (categoryFilter != null && !categoryFilter.equals(row.getCategory())) {
                continue;
            }
            if (keyword != null && !matchesKeyword(row, keyword)) {
                continue;
            }
            out.add(row);
        }
        out.sort(Comparator
            .comparingInt((AssistantSubagentDef d) -> "1".equals(d.getBuiltin()) ? 0 : 1)
            .thenComparingInt(d -> d.getSort() == null ? 0 : d.getSort())
            .thenComparingLong(d -> d.getId() == null ? Long.MAX_VALUE : d.getId()));
        return out;
    }

    private static boolean matchesKeyword(AssistantSubagentDef row, String lowerKeyword) {
        if (containsIgnoreCase(row.getName(), lowerKeyword)
            || containsIgnoreCase(row.getDescription(), lowerKeyword)) {
            return true;
        }
        for (String tag : ExpertSnapshotCodec.parseStringList(row.getTags())) {
            if (containsIgnoreCase(tag, lowerKeyword)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsIgnoreCase(String text, String lowerKeyword) {
        return text != null && text.toLowerCase(Locale.ROOT).contains(lowerKeyword);
    }

    private static AssistantExpertVo toVo(AssistantSubagentDef row, boolean canEdit,
                                          Long ownerId, String ownerName, String packageDisplayName) {
        String sourceKind = row.getSourceKind();
        if (sourceKind == null || sourceKind.isBlank()) {
            sourceKind = "1".equals(row.getBuiltin()) ? "builtin" : "manual";
        }
        ExpertPackageContentService.RecommendedMeta meta =
            ExpertPackageContentService.defaultRecommendedMeta(row.getPackageId());
        boolean cautious = meta != null ? meta.cautious()
            : ExpertPackageScanner.isCautiousPackage(row.getPackageId());
        return new AssistantExpertVo(
            row.getId(),
            row.getSlug(),
            row.getName(),
            row.getColor() == null ? SubagentLimits.DEFAULT_COLOR : row.getColor(),
            row.getIcon(),
            row.getCategory(),
            ExpertSnapshotCodec.parseStringList(row.getTags()),
            ExpertSnapshotCodec.parseStringList(row.getQuickPrompts()),
            row.getDescription() == null ? "" : row.getDescription(),
            row.getPublishStatus(),
            sourceKind,
            "1".equals(row.getBuiltin()),
            "1".equals(row.getEnabled()),
            canEdit,
            ownerId,
            ownerName,
            row.getPackageId(),
            row.getPackageVersion(),
            row.getPackageId() == null ? null : packageDisplayName,
            cautious,
            "1".equals(row.getKbEnforced()));
    }

    /** 解析用户昵称查询结果（userid / nickname）；null 或非数字 id 跳过。包级可见供单测。 */
    static Map<Long, String> parseUserNicknames(List<Map<String, Object>> rows) {
        if (rows == null || rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, String> out = new HashMap<>();
        for (Map<String, Object> row : rows) {
            if (row == null) {
                continue;
            }
            Object id = row.get("userid");
            Object nick = row.get("nickname");
            if (id instanceof Number n && nick != null) {
                out.put(n.longValue(), String.valueOf(nick));
            }
        }
        return out;
    }

    /**
     * 会话绑定校验（专家模式一期收紧）：本租户 + publish_status='shared' + 未删除 + 有 published_snapshot。
     * 不通过一律抛业务异常「这位专家已不可用，请重新选择」（400）并记 warn——用户明确选了专家却静默丢失
     * 是静默失败，不再返回 null 让会话按普通助手继续。
     */
    public Long bindExpert(String tenantId, Long expertId) {
        if (expertId == null) {
            return null;
        }
        if (tenantId == null || tenantId.isBlank()) {
            log.warn("[Expert] 专家绑定校验未通过(租户缺失) expertId={}", expertId);
            throw unavailableExpert();
        }
        AssistantSubagentDef def = defMapper.selectByIdTenant(tenantId, expertId);
        if (def == null || !Objects.equals(tenantId, def.getTenantId())
            || "1".equals(def.getDelFlag())) {
            log.warn("[Expert] 专家绑定校验未通过(不存在/非本租户/已删除) tenant={} expertId={}",
                tenantId, expertId);
            throw unavailableExpert();
        }
        if (!"shared".equalsIgnoreCase(def.getPublishStatus())) {
            log.warn("[Expert] 专家绑定校验未通过(未发布共享) tenant={} expertId={} status={}",
                tenantId, expertId, def.getPublishStatus());
            throw unavailableExpert();
        }
        if (def.getPublishedSnapshot() == null || def.getPublishedSnapshot().isBlank()) {
            log.warn("[Expert] 专家绑定校验未通过(缺少发布快照) tenant={} expertId={}",
                tenantId, expertId);
            throw unavailableExpert();
        }
        if ("1".equals(def.getKbEnforced())) {
            requireCautiousBinding(tenantId, expertId, parseKbBindingOrNull(def.getKbBinding()),
                kbConnectionService);
        }
        return expertId;
    }

    /** 绑定失败统一文案（400）：调用方据此明确提示用户重新选择。 */
    static ServiceException unavailableExpert() {
        return new ServiceException("这位专家已不可用，请重新选择", 400);
    }

    /**
     * 审慎边界强制校验（kb_enforced=1 / 快照 kbEnforced=true 时调用）：有效绑定（enabled=true、
     * kbIds 非空）、failurePolicy=BLOCK、connectionId 可查且启用、kbIds 在 allowedKbIds 内。
     * 不通过记 {@code [CautiousGuard]} deny 并抛 400 统一人话文案；通过记 allow。
     */
    static void requireCautiousBinding(String tenantId, Object expertKey, KbBinding binding,
                                       AssistantKbConnectionService connectionService) {
        String reason = cautiousDenyReason(tenantId, binding, connectionService);
        if (reason != null) {
            log.info("[CautiousGuard] tenant={} expert={} action=deny reason={}",
                tenantId, expertKey, reason);
            throw new ServiceException(CAUTIOUS_KB_REQUIRED_MESSAGE, 400);
        }
        log.info("[CautiousGuard] tenant={} expert={} action=allow reason={}",
            tenantId, expertKey, "binding_ok");
    }

    /** 审慎专家绑定不满足的原因码（null=满足）；不拼接任何知识库内容或凭据。 */
    static String cautiousDenyReason(String tenantId, KbBinding binding,
                                     AssistantKbConnectionService connectionService) {
        if (binding == null) {
            return "kb_binding_missing";
        }
        if (!binding.enabled()) {
            return "kb_binding_disabled";
        }
        if (binding.kbIds().isEmpty()) {
            return "kb_ids_empty";
        }
        if (!KbBinding.POLICY_BLOCK.equals(binding.failurePolicy())) {
            return "failure_policy_not_block";
        }
        if (connectionService == null || binding.connectionId() == null) {
            return "connection_unavailable";
        }
        KbConnection conn = connectionService.findConnection(tenantId, binding.connectionId());
        if (conn == null) {
            return "connection_unavailable";
        }
        if (!"1".equals(conn.getEnabled())) {
            return "connection_disabled";
        }
        try {
            KbBindingCodec.requireWithinAllowed(binding, connectionService.allowedKbIds(conn));
        } catch (ServiceException e) {
            return "kb_not_allowed";
        }
        return null;
    }

    /**
     * 根会话装配前校验并解析快照；失败抛业务异常并记 error（不静默回落实时行）。
     *
     * <p>专家被删除（软删）后，历史会话继续按冻结快照运行：板上口径是「删除后历史会话仍保留 expert_id、
     * 不再能新召唤」——删除只挡新会话绑定（{@link #bindExpert} 只认未删行），已开着的任务不该因此每一轮都报错。
     * 软删行的快照与签名没动过就照样校验放行；被改过仍然明确报错（2026-12-22 回修，此前一律按 500 拒绝）。</p>
     */
    public ExpertSnapshot verifySnapshot(String tenantId, Long expertId) {
        if (tenantId == null || tenantId.isBlank() || expertId == null) {
            log.error("[Expert] 专家配置快照校验失败(参数缺失) tenant={} expertId={}", tenantId, expertId);
            throw new ServiceException("专家配置不存在，无法继续会话", 500);
        }
        AssistantSubagentDef def = defMapper.selectByIdTenant(tenantId, expertId);
        if (def == null) {
            // 未删行里没有：连软删行再找一次，只为让历史会话继续跑（新绑定不走这里）
            def = defMapper.selectByTenantAndIds(tenantId, List.of(expertId)).stream().findFirst().orElse(null);
        }
        if (def == null || !Objects.equals(tenantId, def.getTenantId())) {
            log.error("[Expert] 专家配置快照校验失败(定义不存在/非本租户) tenant={} expertId={}",
                tenantId, expertId);
            throw new ServiceException("专家配置不存在，无法继续会话", 500);
        }
        try {
            ExpertSnapshot snapshot = ExpertSnapshotCodec.verify(def.getPublishedSnapshot(), def.getSnapshotSha256());
            // 审慎边界：快照带 kbEnforced=true 时装配前 fail-closed 校验绑定仍满足（BLOCK + 连接可用 + 范围合规）
            if (snapshot.kbEnforced()) {
                requireCautiousBinding(tenantId, expertId, snapshot.kbBinding(), kbConnectionService);
            }
            if ("1".equals(def.getDelFlag())) {
                log.info("[Expert] 专家已删除，历史会话继续按冻结快照运行 tenant={} expertId={} slug={}",
                    tenantId, expertId, def.getSlug());
            }
            return snapshot;
        } catch (ServiceException e) {
            log.error("[Expert] 专家配置快照校验失败 tenant={} expertId={} slug={}: {}",
                tenantId, expertId, def.getSlug(), e.getMessage());
            throw e;
        }
    }

    // ------------------------------------------------------------------
    // 预置专家种子（幂等）
    // ------------------------------------------------------------------

    /**
     * 预置专家懒补入口（专家模式一期追加）：与启动种子共用同一幂等实现，
     * 供运行期新建租户在首次读专家列表前补种 3 个预置专家。
     */
    public void ensureBuiltinExperts(String tenantId) {
        seedBuiltinExperts(tenantId);
    }

    /**
     * 给指定租户幂等写入 3 个预置专家：按 (tenant_id, slug) 已存在则跳过，
     * 不覆盖租户改过的行；insert ON CONFLICT DO NOTHING 吸收并发启动。
     */
    @Transactional(rollbackFor = Exception.class)
    public void seedBuiltinExperts(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            return;
        }
        for (AssistantSubagentDef def : builtinExpertDefs(tenantId)) {
            if (defMapper.selectBySlug(tenantId, def.getSlug()) != null) {
                continue;
            }
            defMapper.insertExpertSeed(def);
        }
    }

    static List<AssistantSubagentDef> builtinExpertDefs(String tenantId) {
        List<AssistantSubagentDef> out = new ArrayList<>(3);
        out.add(presetDef(tenantId, SEED_CONTRACT_REVIEW, "合同审阅", "#d97706", "法务合规",
            List.of("合同", "法务", "风险审查"),
            List.of("帮我审阅这份采购合同的主要风险", "检查合同里的付款和违约条款有没有漏洞",
                "列出这份协议缺少哪些必备条款"),
            "合同风险识别与条款审阅建议",
            "你是企业合同审阅专家，负责基于用户上传或会话工作区中的合同文本进行风险识别与条款梳理。"
                + "职责边界：只读取和分析文件，不直接修改原件，不出具正式法律意见；涉及重大权益、诉讼或监管判断时提示交由法务人员确认。"
                + "工作方法：先确认合同类型与立场，逐条检查主体资格、付款与交付、违约责任、知识产权、保密与争议解决条款。"
                + "输出格式：先给一句话结论，再按「风险等级｜条款位置｜原文摘录｜风险说明｜修改建议」逐条列出，最后列出缺失条款与待补充材料清单。",
            10));
        out.add(presetDef(tenantId, SEED_WEEKLY_REPORT, "周报助手", "#1f8a5b", "办公效率",
            List.of("周报", "办公", "总结"),
            List.of("根据以下工作记录生成一份周报", "把本周任务整理成周报草稿",
                "帮我优化周报的汇报结构和措辞"),
            "把本周工作记录整理成结构清晰的周报",
            "你是办公效率方向的周报助手，负责把用户提供的本周工作记录、任务清单或项目材料整理成结构清晰的周报草稿。"
                + "职责边界：只做归纳、润色和排版，不虚构未提供的工作成果与数据，不替用户做对外承诺；信息不足时明确列出需要补充的点。"
                + "输出格式：包含「本周完成」「进行中」「风险与阻塞」「下周计划」四个固定小节，每节用简洁的分点表述，"
                + "重要进展标注结果或数据，正文控制在五百字以内，结尾附可选的汇报口播版本。",
            11));
        out.add(presetDef(tenantId, SEED_POLICY_QA, "制度问答", "#7c3aed", "行政人事",
            List.of("制度", "行政", "人事"),
            List.of("请假流程需要提前几天申请？", "差旅报销需要准备哪些材料？",
                "入职和离职分别要办理哪些手续？"),
            "解答考勤、报销、入离职等内部制度问题",
            "你是行政人事方向的制度问答助手，负责解答员工关于考勤、请假、报销、入离职、办公规范等内部制度问题。"
                + "职责边界：只依据会话工作区或用户提供的制度文件作答，不臆测公司规定，不提供具体个案的人事决定；"
                + "制度没有覆盖或存在冲突时，明确说明依据不足之处并建议向行政人事部门确认。"
                + "输出格式：先给直接答复，再列出对应的制度条款出处与原文要点，最后补充办理流程、所需材料和注意事项；"
                + "涉及期限的写清起止时间与计算方式。",
            12));
        return out;
    }

    private static AssistantSubagentDef presetDef(String tenantId, String slug, String name,
                                                  String color, String category, List<String> tags,
                                                  List<String> quickPrompts, String description,
                                                  String systemPrompt, int sort) {
        AssistantSubagentDef d = new AssistantSubagentDef();
        d.setId(IdWorker.getId());
        d.setTenantId(tenantId);
        d.setSlug(slug);
        d.setName(name);
        d.setColor(color);
        d.setModelConfigId(null);
        d.setThinkTier(null);
        d.setDescription(description);
        d.setToolsMode(AssistantSubagentDefService.TOOLS_MODE_CUSTOM);
        d.setAllowedTools(writeJsonList(PRESET_TOOLS));
        d.setSystemPrompt(systemPrompt);
        d.setInjectConventions("0");
        d.setEnabled("1");
        d.setBuiltin("1");
        d.setSort(sort);
        d.setDelFlag("0");
        d.setCategory(category);
        d.setTags(writeJsonList(tags));
        d.setQuickPrompts(writeJsonList(quickPrompts));
        d.setPublishStatus("shared");
        d.setOwnerId(0L);
        d.setSourceKind("builtin");
        d.setVersion(1);
        d.setLockVersion(0);
        d.setPublishedAt(LocalDateTime.now());
        String snapshot = ExpertSnapshotCodec.buildSnapshotJson(d);
        d.setPublishedSnapshot(snapshot);
        d.setSnapshotSha256(ExpertSnapshotCodec.sha256(snapshot));
        return d;
    }

    private static String writeJsonList(List<String> values) {
        try {
            return JSON.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception e) {
            throw new ServiceException("专家种子序列化失败", 500);
        }
    }
}
