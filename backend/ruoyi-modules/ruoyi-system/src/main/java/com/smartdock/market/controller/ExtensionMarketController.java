package com.smartdock.market.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import cn.dev33.satoken.annotation.SaMode;
import com.smartdock.market.domain.bo.ExtensionActionBo;
import com.smartdock.market.domain.bo.ExtensionSourceAddBo;
import com.smartdock.market.domain.bo.ExtensionToggleBo;
import com.smartdock.market.domain.vo.MarketCatalogVo;
import com.smartdock.market.domain.vo.MarketCheckVo;
import com.smartdock.market.domain.vo.MarketDetailVo;
import com.smartdock.market.domain.vo.MarketSourceVo;
import com.smartdock.market.service.ExtensionMarketService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.common.web.core.BaseController;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 扩展市场（平台转向 B6，2026-12-14）：目录 / 详情 / 安装 / 启停 / 更新 / 卸载 / 检查更新 / 来源管理。
 *
 * <p>市场是核心域（不过业务模块闸，也没有 {@code @ModuleEndpoint}——注册表按包归属
 * 会把 /smartdock/market 归 core，不标也一致）。读动作要工作台入口权限；写动作按类别
 * 分权（技能包/主题=技能编辑；连接器=超管+外部服务配置，服务层再判一次）；
 * 来源管理只有超管。租户口径：动态租户优先（超管切到 A 单位就是给 A 装），兜底登录租户。</p>
 *
 * @author smartdock
 */
@RequiredArgsConstructor
@RestController
@RequestMapping("/smartdock/market")
public class ExtensionMarketController extends BaseController {

    private final ExtensionMarketService marketService;

    /** 目录 + 来源 + 我的安装态（q 搜名称/摘要/标签；kind 过滤三类） */
    @SaCheckPermission("agentws:workspace:use")
    @GetMapping("/catalog")
    public R<MarketCatalogVo> catalog(@RequestParam(required = false) String q,
                                      @RequestParam(required = false) String kind) {
        return R.ok(marketService.catalog(q, kind, currentTenant(), LoginHelper.getUserId()));
    }

    /** 单个扩展全量（描述 / 更新日志 / 载荷摘要 / 我能不能装） */
    @SaCheckPermission("agentws:workspace:use")
    @GetMapping("/detail/{extKey}")
    public R<MarketDetailVo> detail(@PathVariable String extKey) {
        return R.ok(marketService.detail(extKey, currentTenant(), LoginHelper.getUserId()));
    }

    /** 装最新兼容版本（技能包/主题=技能编辑权限；连接器=超管+外部服务配置，服务层再判） */
    @Log(title = "扩展市场", businessType = BusinessType.INSERT)
    @SaCheckPermission(value = {"smartdock:assistant:skill:edit", "smartdock:assistant:config"}, mode = SaMode.OR)
    @PostMapping("/install")
    public R<Void> install(@Valid @RequestBody ExtensionActionBo bo) {
        return R.ok(marketService.install(bo.getExtKey(), currentTenant(), LoginHelper.getUserId()));
    }

    /** 启用 / 停用（权限同安装） */
    @Log(title = "扩展市场", businessType = BusinessType.UPDATE)
    @SaCheckPermission(value = {"smartdock:assistant:skill:edit", "smartdock:assistant:config"}, mode = SaMode.OR)
    @PostMapping("/toggle")
    public R<Void> toggle(@Valid @RequestBody ExtensionToggleBo bo) {
        return R.ok(marketService.toggle(bo.getExtKey(), Boolean.TRUE.equals(bo.getEnabled()),
            currentTenant(), LoginHelper.getUserId()));
    }

    /** 更新到来源最新版（权限同安装） */
    @Log(title = "扩展市场", businessType = BusinessType.UPDATE)
    @SaCheckPermission(value = {"smartdock:assistant:skill:edit", "smartdock:assistant:config"}, mode = SaMode.OR)
    @PostMapping("/update")
    public R<Void> update(@Valid @RequestBody ExtensionActionBo bo) {
        return R.ok(marketService.update(bo.getExtKey(), currentTenant(), LoginHelper.getUserId()));
    }

    /** 卸载（保留数据：使用统计 / 调用审计不动；权限同安装） */
    @Log(title = "扩展市场", businessType = BusinessType.DELETE)
    @SaCheckPermission(value = {"smartdock:assistant:skill:edit", "smartdock:assistant:config"}, mode = SaMode.OR)
    @PostMapping("/uninstall")
    public R<Void> uninstall(@Valid @RequestBody ExtensionActionBo bo) {
        return R.ok(marketService.uninstall(bo.getExtKey(), currentTenant(), LoginHelper.getUserId()));
    }

    /** 重灌官方源并重算「有更新」 */
    @SaCheckPermission("agentws:workspace:use")
    @PostMapping("/check")
    public R<MarketCheckVo> check() {
        return R.ok(marketService.check(currentTenant(), LoginHelper.getUserId()));
    }

    /** 来源清单 */
    @SaCheckPermission("agentws:workspace:use")
    @GetMapping("/sources")
    public R<List<MarketSourceVo>> sources() {
        return R.ok(marketService.sources());
    }

    /**
     * 新增自定义源（粘贴清单 JSON，≤200KB；服务端不做 URL 抓取，零 SSRF 面；只有超管）。
     *
     * <p>R1-1：请求体是一整份清单原文，{@code @Log} 显式关掉请求参数落库——清单里本来
     * 不该有凭据（校验器会拦），但操作日志也不该再存一份清单原文。</p>
     */
    @Log(title = "扩展市场", businessType = BusinessType.INSERT, isSaveRequestData = false)
    @SaCheckPermission("smartdock:assistant:config")
    @PostMapping("/sources")
    public R<Void> addSource(@Valid @RequestBody ExtensionSourceAddBo bo) {
        return R.ok(marketService.addSource(bo, LoginHelper.getUserId()));
    }

    /** 删来源（保留已安装；官方源拒绝；只有超管） */
    @Log(title = "扩展市场", businessType = BusinessType.DELETE)
    @SaCheckPermission("smartdock:assistant:config")
    @PostMapping("/sources/{id}/delete")
    public R<Void> deleteSource(@PathVariable Long id) {
        return R.ok(marketService.deleteSource(id, LoginHelper.getUserId()));
    }

    /**
     * 当前租户口径（同 AssistantSkillAdminController）：动态租户优先（超管切单位看/改谁家
     * 就是谁家），兜底登录租户——避免超管没切单位时把安装写进 000000 全局。
     */
    private static String currentTenant() {
        String tenantId = TenantHelper.getTenantId();
        if (tenantId == null || tenantId.isBlank()) {
            tenantId = LoginHelper.getTenantId();
        }
        return tenantId == null || tenantId.isBlank() ? "000000" : tenantId;
    }
}
