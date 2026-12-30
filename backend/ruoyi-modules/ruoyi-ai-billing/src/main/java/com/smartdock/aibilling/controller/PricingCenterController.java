package com.smartdock.aibilling.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.smartdock.aibilling.domain.bo.PricingChangeBo;
import com.smartdock.aibilling.domain.bo.PricingPendingCancelBo;
import com.smartdock.aibilling.domain.bo.PricingPlanStatusBo;
import com.smartdock.aibilling.domain.bo.PricingPublishBo;
import com.smartdock.aibilling.domain.vo.ChangeLogVo;
import com.smartdock.aibilling.domain.vo.PlanProfitVo;
import com.smartdock.aibilling.domain.vo.PricingCenterOverviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangePreviewVo;
import com.smartdock.aibilling.domain.vo.PricingChangeSaveVo;
import com.smartdock.aibilling.domain.vo.PricingPublishDiffVo;
import com.smartdock.aibilling.service.PricingCenterService;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.shared.module.web.ModuleEndpoint;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.web.core.BaseController;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 定价中心 Controller（2026-12-30 定价中心计划 §3.2）。
 *
 * <p>只注入 {@link PricingCenterService}；读接口 {@code smartdock:pricing:view}，
 * 写接口 {@code smartdock:pricing:manage}；平台管理员硬闸在 service 层（非平台管理员 403）。
 * 出参全部强类型 VO，不用 {@code R<Map<String,Object>>}。</p>
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/pricing-center")
@ModuleEndpoint("billing")
public class PricingCenterController extends BaseController {

    private final PricingCenterService pricingCenterService;

    /** 定价中心总览（参考价 + 三层倍率 + 成本 + 套餐双利润 + 待生效预约 + 最近留痕） */
    @SaCheckPermission("smartdock:pricing:view")
    @GetMapping("/overview")
    public R<PricingCenterOverviewVo> overview() {
        return R.ok(pricingCenterService.overview());
    }

    /** 定价变更影响预览（不落库） */
    @SaCheckPermission("smartdock:pricing:manage")
    @PostMapping("/preview")
    public R<PricingChangePreviewVo> preview(@RequestBody PricingChangeBo bo) {
        return R.ok(pricingCenterService.preview(bo));
    }

    /** 保存定价变更（立即生效 / 预约生效） */
    @SaCheckPermission("smartdock:pricing:manage")
    @PostMapping("/save")
    public R<PricingChangeSaveVo> save(@RequestBody PricingChangeBo bo) {
        return R.ok(pricingCenterService.save(bo));
    }

    /** 发布当前租户显式积分价：confirm=false 只看差异，true 覆盖 */
    @SaCheckPermission("smartdock:pricing:manage")
    @PostMapping("/publish")
    public R<PricingPublishDiffVo> publish(@RequestBody(required = false) PricingPublishBo bo) {
        return R.ok(pricingCenterService.publish(bo));
    }

    /** 变更记录（sys_oper_log title=定价中心，按时间倒序） */
    @SaCheckPermission("smartdock:pricing:manage")
    @GetMapping("/change-logs")
    public R<List<ChangeLogVo>> changeLogs(@RequestParam(required = false, defaultValue = "20") int limit) {
        return R.ok(pricingCenterService.changeLogs(limit));
    }

    /** 取消预约变更 */
    @SaCheckPermission("smartdock:pricing:manage")
    @PostMapping("/pending/cancel")
    public R<Void> cancelPending(@RequestBody PricingPendingCancelBo bo) {
        pricingCenterService.cancelPending(bo);
        return R.ok();
    }

    /** 套餐保存（委托既有套餐服务，返回含双利润） */
    @SaCheckPermission("smartdock:pricing:manage")
    @PostMapping("/plan/save")
    public R<PlanProfitVo> savePlan(@RequestBody @jakarta.validation.Valid AiCreditPlanBo bo) {
        return R.ok(pricingCenterService.savePlan(bo));
    }

    /** 套餐上下架（返回含双利润） */
    @SaCheckPermission("smartdock:pricing:manage")
    @PostMapping("/plan/change-status")
    public R<PlanProfitVo> changePlanStatus(@RequestBody PricingPlanStatusBo bo) {
        return R.ok(pricingCenterService.changePlanStatus(bo));
    }
}
