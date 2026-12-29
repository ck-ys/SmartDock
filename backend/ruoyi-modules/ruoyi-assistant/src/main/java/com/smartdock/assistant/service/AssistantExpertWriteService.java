package com.smartdock.assistant.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.IdWorker;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdock.assistant.domain.bo.AssistantExpertBo;
import com.smartdock.assistant.domain.bo.AssistantExpertReviewBo;
import com.smartdock.assistant.domain.model.AssistantExpertReview;
import com.smartdock.assistant.domain.model.AssistantSubagentDef;
import com.smartdock.assistant.domain.model.KbBinding;
import com.smartdock.assistant.domain.model.KbConnection;
import com.smartdock.assistant.domain.vo.AssistantExpertDetailVo;
import com.smartdock.assistant.mapper.AssistantExpertReviewMapper;
import com.smartdock.assistant.mapper.AssistantSubagentDefMapper;
import com.smartdock.assistant.support.ExpertSnapshotCodec;
import com.smartdock.assistant.support.ExpertStateMachine;
import com.smartdock.assistant.support.KbBindingCodec;
import com.smartdock.assistant.support.SubagentLimits;
import com.smartdock.domain.AiConfig;
import com.smartdock.mapper.AiConfigMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 专家写路径服务（专家模式一期）：新建 / 编辑 / 提交 / 撤回 / 审核（通过时冻结快照）/ 启停 / 删除。
 *
 * <p><b>权限与归属</b>：新建 / 编辑 / 提交 / 撤回 / 删除 / 启停 / 批量启停由控制器
 * {@code @SaCheckPermission("smartdock:assistant:subagent:edit")} 把门；服务层再按「管理员（canEdit）或作者本人」
 * 校验，非本人非管理员一律按不存在 404（不泄露存在性）；跨租户 / 软删 / 纯派活（publish_status IS NULL）同样按不存在。
 * <b>审核是例外</b>：由 {@code smartdock:assistant:expert:review} 把门，不做作者归属校验（审核人看的不是自己的东西），
 * 只要求专家当前是 pending。预置专家（builtin='1'）只有管理员能改、可启停、不可删。</p>
 *
 * <p><b>状态与乐观锁</b>：状态跳转全部走 {@link ExpertStateMachine}；编辑、提交、撤回、审核、启停都带
 * {@code lock_version = 期望值} 的 CAS 条件更新，0 行即 409 冲突。编辑 shared / disabled 专家后回
 * pending 重审，已发布快照字段（published_snapshot / snapshot_sha256 / version / published_at）原样不动。</p>
 *
 * <p><b>审核同事务</b>：六个状态动作（提交 / 撤回 / 通过 / 驳回 / 启用 / 停用）各在 {@code assistant_expert_review}
 * 追加一行，且<b>先写审核日志再条件更新</b>——编辑与删除按设计不写审核记录（编辑保存只让已发布 / 已停用
 * 的专家回 pending 重审；删除只针对草稿 / 已驳回的专家）。
 * 日志写失败直接抛出，状态更新不会发生；条件更新 0 行抛 409 时整个事务回滚连同刚写的日志。方法上的
 * {@code @Transactional(rollbackFor = Exception.class)} 覆盖全部写操作。审核通过时用
 * {@link ExpertSnapshotCodec#buildSnapshotJson} 生成固定字段顺序的规范 JSON 并算 sha256 冻结快照。</p>
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AssistantExpertWriteService {

    private static final int NAME_MAX = 30;
    private static final int CATEGORY_MAX = 32;
    private static final int TAGS_MAX = 6;
    private static final int TAG_MAX = 12;
    private static final int QUICK_PROMPTS_MAX = 5;
    private static final int DESCRIPTION_MAX = 120;
    private static final int SYSTEM_PROMPT_MAX = 4000;
    private static final int REJECT_REASON_MAX = 500;
    /** 头像颜色：# 加六位十六进制（存小写；前端表单的 8 个预设色块都在这个范围内） */
    private static final Pattern COLOR_PATTERN = Pattern.compile("#[0-9a-f]{6}");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ObjectMapper INPUT_JSON = new ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** 纯派活内置子智能体 slug 与预置专家 slug：新建/改名不允许占用（否则种子幂等键会撞） */
    private static final List<String> RESERVED_SLUGS = List.of(
        AssistantSubagentDefService.BUILTIN_GENERAL_PURPOSE,
        AssistantSubagentDefService.BUILTIN_EXPLORE,
        AssistantExpertService.SEED_CONTRACT_REVIEW,
        AssistantExpertService.SEED_WEEKLY_REPORT,
        AssistantExpertService.SEED_POLICY_QA);

    private final AssistantSubagentDefMapper defMapper;
    private final AssistantExpertReviewMapper reviewMapper;
    private final AiConfigMapper aiConfigMapper;
    /** 知识来源绑定校验（WP2 服务，只读查询连接 / 允许库范围，不触碰凭据明文） */
    private final AssistantKbConnectionService kbConnectionService;
    private final AssistantKbProviderRegistry kbProviderRegistry;

    // ------------------------------------------------------------------
    // 新建 POST /
    // ------------------------------------------------------------------

    /**
     * 新建专家：服务端固定写 owner_id=当前用户、source_kind='manual'、version=1、publish_status='draft'、
     * lock_version=0、enabled='1'、builtin='0'（不信请求体）；slug 由名称生成，租户内唯一，冲突 409。
     */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo create(String tenantId, Long userId, boolean canEdit, AssistantExpertBo bo) {
        requireTenant(tenantId);
        requireActor(userId);
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        String name = normalizeName(bo.name());
        String category = normalizeCategory(bo.category());
        List<String> tags = normalizeTags(bo.tags());
        List<String> quickPrompts = normalizeQuickPrompts(bo.quickPrompts());
        String description = normalizeDescription(bo.description());
        String systemPrompt = normalizeSystemPrompt(bo.systemPrompt());
        validateModelConfig(tenantId, bo.modelConfigId());
        String thinkTier = AssistantSubagentDefService.normalizeThinkTier(bo.thinkTier());
        String toolsMode = normalizeToolsMode(bo.toolsMode(), AssistantSubagentDefService.TOOLS_MODE_ALL);
        List<String> allowedTools = AssistantSubagentDefService.TOOLS_MODE_CUSTOM.equals(toolsMode)
            ? AssistantSubagentDefService.normalizeExpertAllowedTools(bo.allowedTools()) : List.of();
        String inject = flagOf(bo.injectConventions(), false);
        String color = normalizeColor(bo.color());
        String icon = AssistantFolderService.normalizeIcon(bo.icon());
        String kbBinding = normalizeKbBinding(tenantId, bo.kbBinding());
        String slug = resolveSlugForCreate(tenantId, name);

        AssistantSubagentDef def = new AssistantSubagentDef();
        def.setId(IdWorker.getId());
        def.setTenantId(tenantId);
        def.setSlug(slug);
        def.setName(name);
        def.setColor(color == null ? SubagentLimits.DEFAULT_COLOR : color);
        def.setIcon(icon);
        def.setKbBinding(kbBinding);
        def.setCategory(category);
        def.setTags(writeJsonList(tags));
        def.setQuickPrompts(writeJsonList(quickPrompts));
        def.setDescription(description);
        def.setSystemPrompt(systemPrompt);
        def.setModelConfigId(bo.modelConfigId());
        def.setThinkTier(thinkTier);
        def.setToolsMode(toolsMode);
        def.setAllowedTools(writeJsonList(allowedTools));
        def.setInjectConventions(inject);
        // 以下字段只由服务端写入（请求体里即便带了也会被忽略）
        def.setOwnerId(userId);
        def.setSourceKind("manual");
        def.setVersion(1);
        def.setPublishStatus(ExpertStateMachine.DRAFT);
        def.setLockVersion(0);
        def.setEnabled("1");
        def.setBuiltin("0");
        def.setSort(0);
        def.setDelFlag("0");
        def.setCreateBy(userId);
        def.setUpdateBy(userId);
        int rows;
        try {
            rows = defMapper.insertExpert(def);
        } catch (DuplicateKeyException dup) {
            throw slugConflict(slug);
        }
        if (rows == 0) {
            throw slugConflict(slug);
        }
        log.info("[Expert] 新建专家 tenant={} user={} id={} slug={}", tenantId, userId, def.getId(), slug);
        return toDetail(def, tenantId, userId, canEdit);
    }

    // ------------------------------------------------------------------
    // 编辑 PUT /{id}
    // ------------------------------------------------------------------

    /**
     * 编辑保存：非本人非管理员按不存在 404；shared / disabled 保存后回 pending（已发布快照不动）；
     * lock_version 条件更新，过期或 0 行回 409；预置专家只有管理员能改且 slug 保持稳定。
     */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo update(String tenantId, Long userId, boolean canEdit, Long id,
                                          AssistantExpertBo bo) {
        return update(tenantId, userId, canEdit, id, bo, true, true);
    }

    /**
     * 编辑保存（原始 JSON 入口）：按是否存在 icon / kbBinding 键区分「未提供」（保留原值）与
     * 「显式 null」（清空）。解析放在服务层，避免 Controller 直接依赖 Jackson ObjectMapper。
     */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo updateFromJson(String tenantId, Long userId, boolean canEdit, Long id,
                                                  JsonNode raw) {
        if (raw == null || raw.isNull() || !raw.isObject()) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        AssistantExpertBo bo;
        try {
            bo = INPUT_JSON.treeToValue(raw, AssistantExpertBo.class);
        } catch (Exception e) {
            throw new ServiceException("请求内容格式非法", 400);
        }
        return update(tenantId, userId, canEdit, id, bo, raw.has("icon"), raw.has("kbBinding"));
    }

    /**
     * 编辑保存（带字段存在标记）：icon / kbBinding 未随请求提供时保留旧值，显式提供（含 null）才按整值覆盖/清空，
     * 防止旧缓存前端或不带新字段的调用方编辑时静默抹掉已配置图标与知识来源。
     */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo update(String tenantId, Long userId, boolean canEdit, Long id,
                                          AssistantExpertBo bo, boolean iconPresent, boolean kbBindingPresent) {
        requireTenant(tenantId);
        requireActor(userId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        AssistantSubagentDef existing = requireOwnedExpert(tenantId, userId, canEdit, id);
        if (bo.lockVersion() == null) {
            throw new ServiceException("缺少乐观锁版本，请刷新后重试", 400);
        }
        int expectedLock = lockOf(existing);
        if (!Objects.equals(bo.lockVersion(), expectedLock)) {
            throw conflict();
        }
        String name = normalizeName(bo.name());
        String category = normalizeCategory(bo.category());
        List<String> tags = normalizeTags(bo.tags());
        List<String> quickPrompts = normalizeQuickPrompts(bo.quickPrompts());
        String description = normalizeDescription(bo.description());
        String systemPrompt = normalizeSystemPrompt(bo.systemPrompt());
        validateModelConfig(tenantId, bo.modelConfigId());
        String thinkTier = AssistantSubagentDefService.normalizeThinkTier(bo.thinkTier());
        String fallbackMode = existing.getToolsMode() == null
            ? AssistantSubagentDefService.TOOLS_MODE_ALL : existing.getToolsMode();
        String toolsMode = normalizeToolsMode(bo.toolsMode(), fallbackMode);
        List<String> allowedTools = AssistantSubagentDefService.TOOLS_MODE_CUSTOM.equals(toolsMode)
            ? AssistantSubagentDefService.normalizeExpertAllowedTools(bo.allowedTools()) : List.of();
        String inject = bo.injectConventions() == null
            ? ("1".equals(existing.getInjectConventions()) ? "1" : "0")
            : flagOf(bo.injectConventions(), false);
        // 头像颜色：带了就用带的（转小写），没带保留原色
        String color = normalizeColor(bo.color());
        // 图标：请求带了字段才整值覆盖（null / 空串 = 清空）；没带保留旧值
        String icon = iconPresent ? AssistantFolderService.normalizeIcon(bo.icon()) : existing.getIcon();
        // 知识来源：带了字段才按 null / enabled=false / kbIds 空清空；没带保留旧绑定
        String kbBinding = kbBindingPresent
            ? normalizeKbBinding(tenantId, bo.kbBinding()) : existing.getKbBinding();
        String fallbackColor = existing.getColor() == null
            ? SubagentLimits.DEFAULT_COLOR : existing.getColor();
        String slug = resolveSlugForUpdate(tenantId, existing, name);
        // 旧状态先留一份：下面会把内存行改成新状态，日志里新旧两个值都要打（2026-12-22 数据面审查席）
        String previousStatus = existing.getPublishStatus();
        String nextStatus = ExpertStateMachine.onEdit(existing.getPublishStatus());

        AssistantSubagentDef def = new AssistantSubagentDef();
        def.setId(existing.getId());
        def.setTenantId(tenantId);
        def.setSlug(slug);
        def.setName(name);
        def.setColor(color == null ? fallbackColor : color);
        def.setIcon(icon);
        def.setKbBinding(kbBinding);
        if ("pending".equalsIgnoreCase(nextStatus) && !"pending".equalsIgnoreCase(previousStatus)) {
            // 已发布/停用专家保存后转待审核等于重新提交：先过审慎知识库门卫（深度审查 P1-1）
            def.setKbEnforced(existing.getKbEnforced());
            enforceCautiousOnPublish(tenantId, def);
        }
        def.setModelConfigId(bo.modelConfigId());
        def.setThinkTier(thinkTier);
        def.setDescription(description);
        def.setCategory(category);
        def.setTags(writeJsonList(tags));
        def.setQuickPrompts(writeJsonList(quickPrompts));
        def.setToolsMode(toolsMode);
        def.setAllowedTools(writeJsonList(allowedTools));
        def.setSystemPrompt(systemPrompt);
        def.setInjectConventions(inject);
        def.setPublishStatus(nextStatus);
        def.setEnabled(existing.getEnabled());
        def.setBuiltin(existing.getBuiltin());
        // 只读字段随行带出供内存回包/日志使用；updateExpert SQL 不更新这几列（已发布快照与版本不动）
        def.setVersion(existing.getVersion());
        def.setPublishedSnapshot(existing.getPublishedSnapshot());
        def.setSnapshotSha256(existing.getSnapshotSha256());
        def.setPublishedAt(existing.getPublishedAt());
        def.setLockVersion(expectedLock + 1);
        def.setUpdateBy(userId);
        int rows;
        try {
            rows = defMapper.updateExpert(def, expectedLock);
        } catch (DuplicateKeyException dup) {
            throw slugConflict(slug);
        }
        if (rows == 0) {
            throw conflict();
        }
        // 合并内存行用于返回详情（快照 / 版本 / 发布时间 / 启用状态 / 归属沿用原行）
        existing.setSlug(slug);
        existing.setName(name);
        existing.setColor(def.getColor());
        existing.setIcon(icon);
        existing.setKbBinding(kbBinding);
        existing.setCategory(category);
        existing.setTags(def.getTags());
        existing.setQuickPrompts(def.getQuickPrompts());
        existing.setDescription(description);
        existing.setSystemPrompt(systemPrompt);
        existing.setModelConfigId(def.getModelConfigId());
        existing.setThinkTier(thinkTier);
        existing.setToolsMode(toolsMode);
        existing.setAllowedTools(def.getAllowedTools());
        existing.setInjectConventions(inject);
        existing.setPublishStatus(nextStatus);
        existing.setLockVersion(expectedLock + 1);
        existing.setUpdateBy(userId);
        log.info("[Expert] 编辑专家 tenant={} user={} id={} status={}->{}",
            tenantId, userId, id, previousStatus, nextStatus);
        return toDetail(existing, tenantId, userId, canEdit);
    }

    // ------------------------------------------------------------------
    // 提交 / 撤回
    // ------------------------------------------------------------------

    /** 提交审核：仅 draft / rejected → pending；本人或管理员。 */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo submit(String tenantId, Long userId, boolean canEdit, Long id) {
        requireTenant(tenantId);
        requireActor(userId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        AssistantSubagentDef existing = requireOwnedExpert(tenantId, userId, canEdit, id);
        String next = ExpertStateMachine.onSubmit(existing.getPublishStatus());
        enforceCautiousOnPublish(tenantId, existing);
        int expectedLock = lockOf(existing);
        appendReview(tenantId, id, "submit", null, userId, null);
        int rows = defMapper.submitExpert(transitionDef(existing, next, expectedLock, userId), expectedLock);
        if (rows == 0) {
            throw conflict();
        }
        applyTransition(existing, next, expectedLock + 1);
        return toDetail(existing, tenantId, userId, canEdit);
    }

    /** 撤回：仅 pending → draft；本人或管理员。 */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo withdraw(String tenantId, Long userId, boolean canEdit, Long id) {
        requireTenant(tenantId);
        requireActor(userId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        AssistantSubagentDef existing = requireOwnedExpert(tenantId, userId, canEdit, id);
        String next = ExpertStateMachine.onWithdraw(existing.getPublishStatus());
        int expectedLock = lockOf(existing);
        appendReview(tenantId, id, "withdraw", null, userId, null);
        int rows = defMapper.withdrawExpert(transitionDef(existing, next, expectedLock, userId), expectedLock);
        if (rows == 0) {
            throw conflict();
        }
        applyTransition(existing, next, expectedLock + 1);
        return toDetail(existing, tenantId, userId, canEdit);
    }

    // ------------------------------------------------------------------
    // 审核 POST /{id}/review
    // ------------------------------------------------------------------

    /** 审核（无编辑权上下文的便捷重载，供单测直调；事务入口见 5 参重载）。 */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo review(String tenantId, Long reviewerId, Long id, AssistantExpertReviewBo bo) {
        return review(tenantId, reviewerId, false, id, bo);
    }

    /**
     * 审核：仅 pending 可审；驳回必填原因（≤500 字）；通过时同一事务冻结快照（固定字段集 → 规范 JSON →
     * sha256）、写 published_at、publish_status='shared'、enabled='1'、version+1；任一步失败整体回滚。
     */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo review(String tenantId, Long reviewerId, boolean canEdit, Long id,
                                          AssistantExpertReviewBo bo) {
        requireTenant(tenantId);
        requireActor(reviewerId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        if (bo == null) {
            throw new ServiceException("请求内容不能为空", 400);
        }
        AssistantSubagentDef existing = requireExpert(tenantId, id);
        String decision = bo.decision() == null ? "" : bo.decision().trim().toLowerCase(Locale.ROOT);
        if (!"approve".equals(decision) && !"reject".equals(decision)) {
            throw new ServiceException("审核结论只能是 approve 或 reject", 400);
        }
        String reason = bo.reason() == null ? null : bo.reason().trim();
        if ("reject".equals(decision)) {
            if (reason == null || reason.isEmpty()) {
                throw new ServiceException("驳回必须填写原因", 400);
            }
            if (reason.length() > REJECT_REASON_MAX) {
                throw new ServiceException("驳回原因最多 " + REJECT_REASON_MAX + " 个字", 400);
            }
        } else {
            reason = null;
        }
        if (bo.lockVersion() == null) {
            throw new ServiceException("缺少乐观锁版本，请刷新后重试", 400);
        }
        int expectedLock = lockOf(existing);
        if (!Objects.equals(bo.lockVersion(), expectedLock)) {
            throw conflict();
        }
        String next = ExpertStateMachine.onReview(existing.getPublishStatus(), decision);
        AssistantSubagentDef def = transitionDef(existing, next, expectedLock, reviewerId);
        String sha = null;
        boolean approve = "approve".equals(decision);
        if (approve) {
            enforceCautiousOnPublish(tenantId, existing);
            // 冻结快照：固定字段集规范 JSON + sha256（复用上一席 ExpertSnapshotCodec，不另写一套）
            String snapshotJson = ExpertSnapshotCodec.buildSnapshotJson(existing);
            sha = ExpertSnapshotCodec.sha256(ExpertSnapshotCodec.canonicalize(snapshotJson));
            def.setPublishedSnapshot(snapshotJson);
            def.setSnapshotSha256(sha);
            def.setPublishedAt(LocalDateTime.now());
            def.setVersion((existing.getVersion() == null ? 1 : existing.getVersion()) + 1);
            def.setEnabled("1");
        }
        // 审核日志先写：写失败直接抛出，状态更新不会发生（同事务回滚）
        appendReview(tenantId, id, decision, reason, reviewerId, sha);
        int rows = approve
            ? defMapper.approveExpert(def, expectedLock)
            : defMapper.rejectExpert(def, expectedLock);
        if (rows == 0) {
            throw conflict();
        }
        applyTransition(existing, next, expectedLock + 1);
        if (approve) {
            existing.setPublishedSnapshot(def.getPublishedSnapshot());
            existing.setSnapshotSha256(def.getSnapshotSha256());
            existing.setPublishedAt(def.getPublishedAt());
            existing.setVersion(def.getVersion());
            existing.setEnabled("1");
        }
        log.info("[Expert] 审核 tenant={} reviewer={} id={} decision={} version={}",
            tenantId, reviewerId, id, decision, existing.getVersion());
        // 审核人按权限可看全量字段（审核后行可能已非 shared，仍须回全量详情给审核界面）
        return toDetail(existing, tenantId, reviewerId, canEdit, true);
    }

    // ------------------------------------------------------------------
    // 启停 POST /{id}/toggle
    // ------------------------------------------------------------------

    /** 启停：仅 shared ↔ disabled；draft / pending / rejected 不可开启也不可停用（409）。 */
    @Transactional(rollbackFor = Exception.class)
    public AssistantExpertDetailVo toggle(String tenantId, Long userId, boolean canEdit, Long id, Boolean enabled) {
        requireTenant(tenantId);
        requireActor(userId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        if (enabled == null) {
            throw new ServiceException("enabled 不能为空", 400);
        }
        AssistantSubagentDef existing = requireOwnedExpert(tenantId, userId, canEdit, id);
        String next = ExpertStateMachine.onToggle(existing.getPublishStatus(), enabled);
        int expectedLock = lockOf(existing);
        appendReview(tenantId, id, enabled ? "enable" : "disable", null, userId, null);
        AssistantSubagentDef def = transitionDef(existing, next, expectedLock, userId);
        def.setEnabled(enabled ? "1" : "0");
        int rows = enabled
            ? defMapper.enableExpert(def, expectedLock)
            : defMapper.disableExpert(def, expectedLock);
        if (rows == 0) {
            throw conflict();
        }
        applyTransition(existing, next, expectedLock + 1);
        existing.setEnabled(enabled ? "1" : "0");
        return toDetail(existing, tenantId, userId, canEdit);
    }

    // ------------------------------------------------------------------
    // 删除 DELETE /{id}
    // ------------------------------------------------------------------

    /**
     * 删除：仅 draft / rejected，本人或管理员；预置不可删；软删（del_flag）。
     *
     * <p>有意不带 lock_version（2026-12-22 数据面审查席问过）：删除条件里已经限定了状态，提交审核或发布
     * 之后的行删不到；拦不住的只有「另一个人刚保存成功、这边的删除紧跟着生效」这一种交错——行是软删，
     * 数据还在，不构成丢失。</p>
     *
     * <p>删之前发布过的专家（已共享 → 改动后回到待审核 → 被驳回 → 删除），之前绑定它的历史会话不受影响：
     * {@link AssistantExpertService#verifySnapshot} 会连软删行一起找，继续按那份冻结快照跑；只是不能再被新会话选中。</p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void delete(String tenantId, Long userId, boolean canEdit, Long id) {
        requireTenant(tenantId);
        requireActor(userId);
        if (id == null) {
            throw new ServiceException("专家 id 不能为空", 400);
        }
        AssistantSubagentDef existing = requireOwnedExpert(tenantId, userId, canEdit, id);
        if ("1".equals(existing.getBuiltin())) {
            throw new ServiceException("预置专家不能删除", 400);
        }
        if (!ExpertStateMachine.canDelete(existing.getPublishStatus())) {
            throw new ServiceException("仅草稿或已驳回的专家可以删除", 409);
        }
        int rows = defMapper.softDeleteExpert(tenantId, id, userId);
        if (rows == 0) {
            throw new ServiceException("专家状态已变化，请刷新后重试", 409);
        }
        log.info("[Expert] 删除专家 tenant={} user={} id={}", tenantId, userId, id);
    }

    // ------------------------------------------------------------------
    // 内部工具
    // ------------------------------------------------------------------

    private static void requireTenant(String tenantId) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
    }

    private static void requireActor(Long userId) {
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
    }

    /** 专家行前置：本租户 + 未删 + publish_status 非 NULL；否则按不存在 404。 */
    private AssistantSubagentDef requireExpert(String tenantId, Long id) {
        AssistantSubagentDef existing = defMapper.selectByIdTenant(tenantId, id);
        if (existing == null || !Objects.equals(tenantId, existing.getTenantId())
            || "1".equals(existing.getDelFlag()) || existing.getPublishStatus() == null
            || existing.getPublishStatus().isBlank()) {
            throw new ServiceException("专家不存在", 404);
        }
        return existing;
    }

    /** 归属校验：非本人且非管理员一律按不存在 404（不泄露他人草稿存在性）。 */
    private AssistantSubagentDef requireOwnedExpert(String tenantId, Long userId, boolean canEdit, Long id) {
        AssistantSubagentDef existing = requireExpert(tenantId, id);
        if (!canEdit && !Objects.equals(existing.getOwnerId(), userId)) {
            throw new ServiceException("专家不存在", 404);
        }
        if ("1".equals(existing.getBuiltin()) && !canEdit) {
            throw new ServiceException("专家不存在", 404);
        }
        return existing;
    }

    private static int lockOf(AssistantSubagentDef row) {
        return row.getLockVersion() == null ? 0 : row.getLockVersion();
    }

    /**
     * 审慎专家边界门卫（提交审核 / 审核通过共用）：仅 kb_enforced=1 的行生效；
     * 必须已绑定有效知识来源、failurePolicy=BLOCK、连接可查启用且 kbIds 在允许范围，否则 400。
     * 存量 / 非审慎专家（kb_enforced=0 或空）不拦。
     */
    private void enforceCautiousOnPublish(String tenantId, AssistantSubagentDef row) {
        if (!"1".equals(row.getKbEnforced())) {
            return;
        }
        KbBinding binding = AssistantExpertService.parseKbBindingOrNull(row.getKbBinding());
        AssistantExpertService.requireCautiousBinding(tenantId, row.getId(), binding,
            kbConnectionService);
    }

    /** 状态跳转用的最小定义行（只带 SQL 需要更新的列；快照字段由调用方按需覆盖）。 */
    private static AssistantSubagentDef transitionDef(AssistantSubagentDef existing, String nextStatus,
                                                      int expectedLock, Long actorId) {
        AssistantSubagentDef def = new AssistantSubagentDef();
        def.setId(existing.getId());
        def.setTenantId(existing.getTenantId());
        def.setPublishStatus(nextStatus);
        def.setLockVersion(expectedLock + 1);
        def.setUpdateBy(actorId);
        def.setVersion(existing.getVersion() == null ? 1 : existing.getVersion());
        def.setEnabled(existing.getEnabled());
        def.setPublishedSnapshot(existing.getPublishedSnapshot());
        def.setSnapshotSha256(existing.getSnapshotSha256());
        def.setPublishedAt(existing.getPublishedAt());
        return def;
    }

    private static void applyTransition(AssistantSubagentDef row, String nextStatus, int newLock) {
        row.setPublishStatus(nextStatus);
        row.setLockVersion(newLock);
    }

    private void appendReview(String tenantId, Long expertId, String action, String reason,
                              Long operatorId, String snapshotSha256) {
        AssistantExpertReview review = new AssistantExpertReview();
        review.setId(IdWorker.getId());
        review.setTenantId(tenantId);
        review.setExpertId(expertId);
        review.setAction(action);
        review.setReason(reason);
        review.setOperatorId(operatorId);
        review.setSnapshotSha256(snapshotSha256);
        review.setCreateTime(LocalDateTime.now());
        int rows = reviewMapper.insertReview(review);
        if (rows == 0) {
            throw new ServiceException("审核记录写入失败，请重试", 500);
        }
    }

    private static ServiceException conflict() {
        return new ServiceException("专家已被其他人修改，请刷新后重试", 409);
    }

    private static ServiceException slugConflict(String slug) {
        return new ServiceException("专家标识「" + slug + "」已被占用，请更换名称", 409);
    }

    /**
     * 名字能推出什么标识：纯 ASCII 的名字按名字推（好认）；名字里只要有一个非 ASCII 字符就不推——
     * 「周报v2助手」原先会剩下 "v2" 当标识，和「合同v2助手」撞成 409「v2 已被占用，请更换名称」（2026-12-22）。
     * 推不出返回 null，由调用方决定回落随机标识还是保持原标识。
     */
    private static String slugCandidate(String name) {
        if (name == null) {
            return null;
        }
        for (int i = 0; i < name.length(); i++) {
            if (name.charAt(i) > 127) {
                return null;
            }
        }
        return AssistantSubagentDefService.suggestSlug(name);
    }

    /** 新建 slug：纯英文名按名字生成；名字推不出标识（含任何非 ASCII 字符）回落随机 agent-xxxxxx；占用或冲突一律 409。 */
    private String resolveSlugForCreate(String tenantId, String name) {
        String candidate = slugCandidate(name);
        if (candidate != null) {
            if (RESERVED_SLUGS.contains(candidate) || defMapper.selectBySlug(tenantId, candidate) != null) {
                throw slugConflict(candidate);
            }
            return candidate;
        }
        for (int i = 0; i < 5; i++) {
            String random = AssistantSubagentDefService.randomSlug();
            if (defMapper.selectBySlug(tenantId, random) == null) {
                return random;
            }
        }
        throw new ServiceException("自动生成专家标识失败，请更换名称后重试", 409);
    }

    /**
     * 编辑 slug：预置专家保持原 slug（种子幂等键不能漂移）；自定义专家名称推得出新 slug 且与原值不同时
     * 重算，占用/冲突回 409；名字推不出标识时保持原 slug 稳定。
     */
    private String resolveSlugForUpdate(String tenantId, AssistantSubagentDef existing, String name) {
        if ("1".equals(existing.getBuiltin())) {
            return existing.getSlug();
        }
        String candidate = slugCandidate(name);
        if (candidate == null || candidate.equals(existing.getSlug())) {
            return existing.getSlug();
        }
        if (RESERVED_SLUGS.contains(candidate)) {
            throw slugConflict(candidate);
        }
        AssistantSubagentDef taken = defMapper.selectBySlug(tenantId, candidate);
        if (taken != null && !Objects.equals(taken.getId(), existing.getId())) {
            throw slugConflict(candidate);
        }
        return candidate;
    }

    /**
     * 知识来源绑定校验与归一（冻结形状）：null / 非 JSON 对象 / enabled=false / kbIds 空 → 清空为 null；
     * 生效绑定必须指向本租户存在且启用的连接、provider 可用、kbIds ⊆ 连接 allowedKbIds，越界/非法一律 400。
     * 返回值是 {@link KbBindingCodec#toCanonicalJson} 的规范 JSON（固定键顺序）；不含任何地址/密钥/token。
     */
    private String normalizeKbBinding(String tenantId, JsonNode raw) {
        if (raw == null || raw.isNull()) {
            return null;
        }
        if (!raw.isObject()) {
            throw new ServiceException("知识来源配置格式非法", 400);
        }
        // 清空语义先判：enabled=false 或 kbIds=[] 时前端可能只带最小形状，不必再要求 connectionId 等字段齐全
        JsonNode enabledNode = raw.get("enabled");
        if (enabledNode != null && !enabledNode.isNull()) {
            if (!enabledNode.isBoolean()) {
                throw new ServiceException("知识来源 enabled 必须是布尔值", 400);
            }
            if (!enabledNode.asBoolean()) {
                return null;
            }
        }
        JsonNode kbIdsNode = raw.get("kbIds");
        if (kbIdsNode != null && !kbIdsNode.isNull()) {
            if (!kbIdsNode.isArray()) {
                throw new ServiceException("知识来源 kbIds 必须是字符串数组", 400);
            }
            if (kbIdsNode.isEmpty()) {
                return null;
            }
        }
        String json;
        try {
            json = JSON.writeValueAsString(raw);
        } catch (Exception e) {
            throw new ServiceException("知识来源配置格式非法", 400);
        }
        KbBinding binding = KbBindingCodec.parse(json);
        if (binding == null || !binding.effective()) {
            return null;
        }
        KbConnection conn = kbConnectionService == null ? null
            : kbConnectionService.findConnection(tenantId, binding.connectionId());
        if (conn == null) {
            throw new ServiceException("所选知识库连接不存在或已停用，请重新选择", 400);
        }
        if (!"1".equals(conn.getEnabled())) {
            throw new ServiceException("所选知识库连接已停用，请重新选择", 400);
        }
        if (kbProviderRegistry == null) {
            throw new ServiceException("知识库类型暂不可用", 400);
        }
        kbProviderRegistry.requireAvailable(conn.getProvider());
        List<String> allowed = kbConnectionService.allowedKbIds(conn);
        KbBindingCodec.requireWithinAllowed(binding, allowed);
        return KbBindingCodec.toCanonicalJson(binding);
    }

    private void validateModelConfig(String tenantId, Long modelConfigId) {
        if (modelConfigId == null) {
            return;
        }
        Long count = aiConfigMapper.selectCount(new LambdaQueryWrapper<AiConfig>()
            .eq(AiConfig::getConfigId, modelConfigId)
            .eq(AiConfig::getTenantId, tenantId)
            .eq(AiConfig::getEnabled, "1")
            .eq(AiConfig::getUseType, "CHAT"));
        if (count == null || count == 0) {
            throw new ServiceException("所选模型不是本租户可用的 AI 调用模型，请重新选择", 400);
        }
    }

    /** 详情 VO 组装：作者/管理员见全量 + 归属审核字段；昵称一次批量查询。 */
    private AssistantExpertDetailVo toDetail(AssistantSubagentDef row, String tenantId, Long userId,
                                             boolean canEdit) {
        return toDetail(row, tenantId, userId, canEdit, false);
    }

    private AssistantExpertDetailVo toDetail(AssistantSubagentDef row, String tenantId, Long userId,
                                             boolean canEdit, boolean reviewerFull) {
        String ownerName = null;
        Long ownerId = row.getOwnerId();
        if (ownerId != null && ownerId > 0) {
            ownerName = AssistantExpertService.parseUserNicknames(
                defMapper.selectUserNicknames(tenantId, List.of(ownerId))).get(ownerId);
        }
        String lastReject = row.getId() == null ? null
            : reviewMapper.selectLastRejectReason(tenantId, row.getId());
        return AssistantExpertService.toDetailVo(row, userId, canEdit, ownerName, lastReject, reviewerFull);
    }

    // ---- 入参校验（纯函数，错误一律 400） ----

    static String normalizeName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            throw new ServiceException("请填写专家名称", 400);
        }
        if (name.length() > NAME_MAX) {
            throw new ServiceException("专家名称最多 " + NAME_MAX + " 个字", 400);
        }
        return name;
    }

    static String normalizeCategory(String raw) {
        if (raw == null) {
            return null;
        }
        String category = raw.trim();
        if (category.isEmpty()) {
            return null;
        }
        if (category.length() > CATEGORY_MAX) {
            throw new ServiceException("分类最多 " + CATEGORY_MAX + " 个字", 400);
        }
        return category;
    }

    static List<String> normalizeTags(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        LinkedHashSet<String> seen = new LinkedHashSet<>();
        for (String tag : raw) {
            if (tag == null) {
                continue;
            }
            String value = tag.trim();
            if (value.isEmpty()) {
                continue;
            }
            if (value.length() > TAG_MAX) {
                throw new ServiceException("每个标签最多 " + TAG_MAX + " 个字", 400);
            }
            seen.add(value);
        }
        if (seen.size() > TAGS_MAX) {
            throw new ServiceException("标签最多 " + TAGS_MAX + " 个", 400);
        }
        return new ArrayList<>(seen);
    }

    static List<String> normalizeQuickPrompts(List<String> raw) {
        if (raw == null) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String prompt : raw) {
            if (prompt == null) {
                continue;
            }
            String value = prompt.trim();
            if (!value.isEmpty()) {
                out.add(value);
            }
        }
        if (out.size() > QUICK_PROMPTS_MAX) {
            throw new ServiceException("示例问法最多 " + QUICK_PROMPTS_MAX + " 条", 400);
        }
        return out;
    }

    static String normalizeDescription(String raw) {
        String description = raw == null ? "" : raw.trim();
        if (description.length() > DESCRIPTION_MAX) {
            throw new ServiceException("简介最多 " + DESCRIPTION_MAX + " 个字", 400);
        }
        return description;
    }

    static String normalizeSystemPrompt(String raw) {
        String prompt = raw == null ? "" : raw.trim();
        if (prompt.isEmpty()) {
            throw new ServiceException("请填写专家人设", 400);
        }
        if (prompt.length() > SYSTEM_PROMPT_MAX) {
            throw new ServiceException("人设最多 " + SYSTEM_PROMPT_MAX + " 个字", 400);
        }
        return prompt;
    }

    /** 专家工具模式：all / readonly / custom（readonly 为专家契约保留值；与子智能体两值口径不同） */
    static String normalizeToolsMode(String raw, String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String mode = raw.trim().toLowerCase(Locale.ROOT);
        if (!"all".equals(mode) && !"readonly".equals(mode) && !"custom".equals(mode)) {
            throw new ServiceException("工具模式只能是 all / readonly / custom", 400);
        }
        return mode;
    }

    /** 头像颜色：只收 #rrggbb（转小写）；空 = 不改（新建用默认色、编辑保留原色）。别的一律 400。 */
    static String normalizeColor(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String color = raw.trim().toLowerCase(Locale.ROOT);
        if (!COLOR_PATTERN.matcher(color).matches()) {
            throw new ServiceException("头像颜色必须是 # 加六位十六进制（如 #2f5fd0）", 400);
        }
        return color;
    }

    private static String flagOf(Boolean value, boolean fallback) {
        if (value == null) {
            return fallback ? "1" : "0";
        }
        return value ? "1" : "0";
    }

    private static String writeJsonList(List<String> values) {
        try {
            return JSON.writeValueAsString(values == null ? List.of() : values);
        } catch (Exception e) {
            throw new ServiceException("专家字段序列化失败", 500);
        }
    }
}
