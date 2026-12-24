package com.smartdock.assistant.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import cn.dev33.satoken.stp.StpUtil;
import com.smartdock.assistant.domain.bo.AssistantSubagentBehaviorBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentDefBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentOverrideBo;
import com.smartdock.assistant.domain.bo.AssistantSubagentToggleBo;
import com.smartdock.assistant.domain.vo.AssistantExpertListVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentBehaviorVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefListVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDefVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentDirectoryVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentEventsVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentOptionsVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentRunVo;
import com.smartdock.assistant.domain.vo.AssistantSubagentStopVo;
import com.smartdock.assistant.service.AssistantConfigService;
import com.smartdock.assistant.service.AssistantExpertService;
import com.smartdock.assistant.service.AssistantSubagentDefService;
import com.smartdock.assistant.service.AssistantSubagentQueryService;
import com.smartdock.assistant.service.AssistantSubagentRunService;
import com.smartdock.assistant.support.PlatformAdminResolver;
import com.smartdock.assistant.support.SubagentLimits;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 子智能体定义 / 行为开关 / 运行目录 / 事件 / 停止接口（WP-A，执行计划 §4，2026-12-19）。
 *
 * <p>路径统一前缀 {@code /assistant/subagent}：</p>
 * <ul>
 *   <li>定义读（{@code smartdock:assistant:use}）：{@code GET /defs}、{@code GET /defs/options}；
 *       写（{@code smartdock:assistant:subagent:edit}）：{@code POST /defs}、{@code PUT /defs/{id}}、
 *       {@code POST /defs/{id}/toggle}、{@code PUT /defs/{id}/override}、{@code DELETE /defs/{id}}。</li>
 *   <li>行为与工具：{@code GET /behavior}（use）、{@code PUT /behavior}
 *       （subagent:edit 或 assistant:config）。</li>
 *   <li>运行：{@code GET /runs}（目录/runId 单查）、{@code GET /runs/{runId}}（等价单查）、
 *       {@code GET /runs/{runId}/events}、{@code POST /runs/{runId}/stop}（均 use；stop 幂等）。</li>
 *   <li>专家列表（专家模式一期）：{@code GET /experts}（use；详情与写路径在 {@link AssistantExpertController}）。</li>
 * </ul>
 *
 * <p>控制器只做参数/权限门卫；租户取「动态优先」（{@link TenantHelper#getTenantId()}）
 * 兜底登录租户（{@link LoginHelper#getTenantId()}）；归属校验与业务校验全在服务层。</p>
 */
@Tag(name = "助手子智能体", description = "子智能体定义、行为开关、运行目录/事件/停止")
@RestController
@RequestMapping("/assistant/subagent")
@RequiredArgsConstructor
public class AssistantSubagentController extends BaseController {

    private final AssistantSubagentDefService defService;
    private final AssistantSubagentQueryService queryService;
    private final AssistantSubagentRunService runService;
    private final AssistantConfigService configService;
    private final PlatformAdminResolver platformAdminResolver;

    /** 专家读路径服务（必须注入——缺了这个 bean 启动就失败，免得用户选了专家却静默按普通会话跑；用 setter 而不用构造器，是为了既有单测的构造器调用不变） */
    private AssistantExpertService expertService;

    @org.springframework.beans.factory.annotation.Autowired
    void setExpertService(AssistantExpertService expertService) {
        this.expertService = expertService;
    }

    /** 租户：动态优先，兜底登录租户（protected 供单测覆写） */
    protected String currentTenantId() {
        String tenantId = null;
        try {
            tenantId = TenantHelper.getTenantId();
        } catch (Exception ignored) {
            tenantId = null;
        }
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = LoginHelper.getTenantId();
        }
        if (tenantId == null || tenantId.isBlank()) {
            throw new ServiceException("当前登录租户无效", 403);
        }
        return tenantId;
    }

    /** 当前登录用户（protected 供单测覆写） */
    protected Long currentUserId() {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        return userId;
    }

    /** canEdit = 平台管理员 || smartdock:assistant:subagent:edit（与定义写端点同口径） */
    protected boolean canEdit(Long userId) {
        if (userId == null) {
            return false;
        }
        try {
            if (platformAdminResolver.isPlatformAdmin(userId)) {
                return true;
            }
        } catch (Exception ignored) {
            // 判定失败按「无平台超管」继续看权限串
        }
        try {
            return StpUtil.hasPermission("smartdock:assistant:subagent:edit");
        } catch (Throwable t) {
            return false;
        }
    }

    /** 行为开关可写 = 定义编辑权限，或 assistant:config 配置权限（与 PUT /behavior 注解同口径） */
    protected boolean canEditBehavior(Long userId) {
        if (canEdit(userId)) {
            return true;
        }
        try {
            return StpUtil.hasPermission("smartdock:assistant:config");
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 可见全部专家 = 编辑权 || 审核权 || assistant:config（企业后台只读管理员可看本租户全部专家，
     * 但不具备编辑权；平台管理员已在 canEdit 内）。判定异常按无权处理。
     */
    protected boolean canViewAll(Long userId) {
        if (userId == null) {
            return false;
        }
        if (canEdit(userId)) {
            return true;
        }
        try {
            return StpUtil.hasPermission("smartdock:assistant:expert:review")
                || StpUtil.hasPermission("smartdock:assistant:config");
        } catch (Throwable t) {
            return false;
        }
    }

    // ------------------------------------------------------------------
    // 定义（§4.1 / §4.2）
    // ------------------------------------------------------------------

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/defs")
    public R<AssistantSubagentDefListVo> defs() {
        Long userId = currentUserId();
        return R.ok(defService.list(currentTenantId(), canEdit(userId)));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/defs/options")
    public R<AssistantSubagentOptionsVo> options() {
        return R.ok(defService.options(currentTenantId()));
    }

    /**
     * 专家列表（专家模式一期）：成员只回 shared；可见全部者（编辑权 / 审核权 / assistant:config）
     * 回本租户全部非 NULL 状态，可用 category / status / q 过滤（q 匹配名称/简介/标签）。
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/experts")
    public R<AssistantExpertListVo> experts(
        @RequestParam(value = "category", required = false) String category,
        @RequestParam(value = "status", required = false) String status,
        @RequestParam(value = "q", required = false) String q) {
        Long userId = currentUserId();
        return R.ok(expertService.listExperts(currentTenantId(), canEdit(userId), canViewAll(userId),
            category, status, q));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "子智能体定义-新建", businessType = BusinessType.INSERT)
    @PostMapping("/defs")
    public R<AssistantSubagentDefVo> create(@RequestBody AssistantSubagentDefBo bo) {
        return R.ok(defService.create(currentTenantId(), currentUserId(), bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "子智能体定义-修改", businessType = BusinessType.UPDATE)
    @PutMapping("/defs/{id}")
    public R<AssistantSubagentDefVo> update(@PathVariable Long id,
                                            @RequestBody AssistantSubagentDefBo bo) {
        return R.ok(defService.update(currentTenantId(), currentUserId(), id, bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "子智能体定义-启停", businessType = BusinessType.UPDATE)
    @PostMapping("/defs/{id}/toggle")
    public R<AssistantSubagentDefVo> toggle(@PathVariable Long id,
                                            @RequestBody AssistantSubagentToggleBo bo) {
        return R.ok(defService.toggle(currentTenantId(), currentUserId(), id, bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "子智能体定义-模型覆盖", businessType = BusinessType.UPDATE)
    @PutMapping("/defs/{id}/override")
    public R<AssistantSubagentDefVo> override(@PathVariable Long id,
                                              @RequestBody AssistantSubagentOverrideBo bo) {
        return R.ok(defService.override(currentTenantId(), currentUserId(), id, bo));
    }

    @SaCheckPermission("smartdock:assistant:subagent:edit")
    @Log(title = "子智能体定义-删除", businessType = BusinessType.DELETE)
    @DeleteMapping("/defs/{id}")
    public R<Void> delete(@PathVariable Long id) {
        defService.delete(currentTenantId(), currentUserId(), id);
        return R.ok();
    }

    // ------------------------------------------------------------------
    // 行为与工具（§4.3）
    // ------------------------------------------------------------------

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/behavior")
    public R<AssistantSubagentBehaviorVo> behavior() {
        return R.ok(behaviorVo());
    }

    @SaCheckPermission(value = {"smartdock:assistant:subagent:edit", "smartdock:assistant:config"}, mode = SaMode.OR)
    @Log(title = "子智能体行为-修改", businessType = BusinessType.UPDATE)
    @PutMapping("/behavior")
    public R<AssistantSubagentBehaviorVo> saveBehavior(@RequestBody AssistantSubagentBehaviorBo bo) {
        if (bo == null || bo.alwaysBackground() == null) {
            throw new ServiceException("alwaysBackground 不能为空", 400);
        }
        configService.updateSubagentAlwaysBackground(currentTenantId(), bo.alwaysBackground());
        return R.ok(behaviorVo());
    }

    private AssistantSubagentBehaviorVo behaviorVo() {
        Long userId = currentUserId();
        AssistantConfigService.EffectiveConfig cfg = configService.effective(currentTenantId());
        return new AssistantSubagentBehaviorVo(
            cfg.subagentAlwaysBackground(),
            canEditBehavior(userId),
            new AssistantSubagentBehaviorVo.Limits(
                SubagentLimits.WEB_SEARCH_PER_TURN,
                SubagentLimits.WEB_SEARCH_PER_SESSION,
                SubagentLimits.WEB_SEARCH_CACHE_MINUTES,
                cfg.websearchLimitPerUser()));
    }

    // ------------------------------------------------------------------
    // 运行 / 目录 / 事件 / 停止（§4.4）
    // ------------------------------------------------------------------

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/runs")
    public R<AssistantSubagentDirectoryVo> runs(
        @RequestParam(value = "threadId", required = false) String threadId,
        @RequestParam(value = "group", required = false) String group,
        @RequestParam(value = "page", required = false) Integer page,
        @RequestParam(value = "pageSize", required = false) Integer pageSize,
        @RequestParam(value = "runId", required = false) String runId,
        @RequestParam(value = "teamRunId", required = false) Long teamRunId) {
        if (teamRunId == null) {
            return R.ok(queryService.directory(currentTenantId(), currentUserId(), threadId, group,
                page == null ? 1 : page, pageSize == null ? SubagentLimits.DEFAULT_PAGE_SIZE : pageSize, runId));
        }
        return R.ok(queryService.directory(currentTenantId(), currentUserId(), threadId, group,
            page == null ? 1 : page, pageSize == null ? SubagentLimits.DEFAULT_PAGE_SIZE : pageSize,
            runId, teamRunId));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/runs/{runId}")
    public R<AssistantSubagentRunVo> runDetail(
        @PathVariable String runId,
        @RequestParam(value = "threadId", required = false) String threadId) {
        return R.ok(queryService.detail(currentTenantId(), currentUserId(), threadId, runId));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/runs/{runId}/events")
    public R<AssistantSubagentEventsVo> runEvents(
        @PathVariable String runId,
        @RequestParam(value = "threadId", required = false) String threadId,
        @RequestParam(value = "afterSeq", required = false) Long afterSeq,
        @RequestParam(value = "limit", required = false) Integer limit) {
        return R.ok(queryService.events(currentTenantId(), currentUserId(), threadId, runId,
            afterSeq == null ? 0L : afterSeq, limit == null ? SubagentLimits.DEFAULT_EVENTS_LIMIT : limit));
    }

    @SaCheckPermission("smartdock:assistant:use")
    @RepeatSubmit
    @Log(title = "子智能体-停止", businessType = BusinessType.OTHER)
    @PostMapping("/runs/{runId}/stop")
    public R<AssistantSubagentStopVo> stopRun(
        @PathVariable String runId,
        @RequestParam(value = "threadId", required = false) String threadId) {
        return R.ok(runService.stop(currentTenantId(), currentUserId(), threadId, runId));
    }
}
