package com.smartdock.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import com.baomidou.lock.annotation.Lock4j;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.satoken.utils.LoginHelper;
import org.dromara.common.web.core.BaseController;
import com.smartdock.domain.AiCreditLedger;
import com.smartdock.domain.AiCreditPlan;
import com.smartdock.domain.AiCreditSubscription;
import com.smartdock.domain.bo.AiCreditPlanBo;
import com.smartdock.aibilling.domain.bo.StandardRoundCostBo;
import com.smartdock.aibilling.domain.vo.AiOverviewMetricsVo;
import com.smartdock.aibilling.domain.vo.PriceNoteVo;
import com.smartdock.aibilling.domain.vo.StandardRoundCostVo;
import com.smartdock.aibilling.service.BillingMetricsService;
import com.smartdock.aibilling.service.IAiModelRateService;
import com.smartdock.aibilling.service.PricingCenterService;
import com.smartdock.service.IAiCreditService;
import com.smartdock.shared.module.web.ModuleEndpoint;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * AI 积分套餐 Controller（五需求批 R5，2026-10-13）。
 *
 * <p>管理端：套餐页用 aicredit:*，账户总览的本周指标与钱包兜底开关用 smartdock:wallet:*；
 * 均作用于当前登录租户。用户端（smartdock:assistant:use）：助手输入框积分 pill 的余额快照与近十条消耗，
 * 只回积分语言不回金额（产品口径：积分，1 积分=1 分钱）。</p>
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/ai-credit")
@ModuleEndpoint("billing")
public class AiCreditController extends BaseController {

    private final IAiCreditService creditService;
    private final BillingMetricsService metricsService;
    private final PermissionService permissionService;
    /** 模型倍率展示（2026-12-17 模型倍率板 Q1-1）：平台标准轮成本 */
    private final IAiModelRateService modelRateService;
    /** 2026-12-30 定价中心 Q5：客户页「价格说明」（只读、无成本/利润） */
    private final PricingCenterService pricingCenterService;

    /**
     * 账户总览四张本周卡（计费运营闭环 Q2）：套餐消耗 / 钱包兜底 / 充值 / 调用。
     * 口径=自然周（周一 00:00 GMT+8），与套餐滚动 7 天不同；前端卡片标注「自然周」。
     */
    @SaCheckPermission("smartdock:wallet:list")
    @GetMapping("/overview-metrics")
    public R<AiOverviewMetricsVo> overviewMetrics() {
        return R.ok(metricsService.overview(LoginHelper.getTenantId()));
    }

    /**
     * 档位列表 + 当前租户订阅/用量概览（管理页首屏一次拿全）。
     * 业务批8：附消费方式 + 各档在订租户数（改价影响提示）。
     */
    @SaCheckPermission("smartdock:aicredit:list")
    @GetMapping("/plans")
    public R<Map<String, Object>> plans() {
        String tenantId = LoginHelper.getTenantId();
        Map<String, Object> data = new LinkedHashMap<>();
        // step5 P2-5：超管看全量（含下架行，弹窗可再上架）；租户管理员只见在售
        boolean superAdmin = permissionService.isPlatformAdmin(LoginHelper.getUserId());
        List<AiCreditPlan> plans = superAdmin ? creditService.plansAll() : creditService.plans();
        IAiCreditService.CreditSummary summary = creditService.summary(tenantId);
        Optional<AiCreditSubscription> active = creditService.activeSubscription(tenantId);
        // P1-6 回修（2026-12-30 预审）：旧套餐停售后在订租户仍需要当前档参与「升配差价」计算，
        // 非超管响应里补上当前生效订阅对应的档位（即使 enabled=0）
        if (!superAdmin && active.isPresent()) {
            AiCreditPlan currentPlan = creditService.planById(active.get().getPlanId());
            if (currentPlan != null) {
                boolean present = false;
                for (AiCreditPlan p : plans) {
                    if (p != null && p.getId() != null && p.getId().equals(currentPlan.getId())) {
                        present = true;
                        break;
                    }
                }
                if (!present) {
                    List<AiCreditPlan> merged = new ArrayList<>(plans);
                    merged.add(currentPlan);
                    plans = merged;
                }
            }
        }
        data.put("plans", plans);
        data.put("summary", summary);
        data.put("activeSubscription", active.orElse(null));
        // 两层账本批（Q14=1）：余额兜底开关（无行=关）+ 平台总闸状态；旧 consumeMode 不再下发
        data.put("walletFallbackEnabled", creditService.walletFallbackEnabled(tenantId));
        data.put("walletFallbackGlobalEnabled", creditService.walletFallbackGloballyEnabled());
        data.put("hasSubscription", active.isPresent());
        // 2026-12-30 定价中心 Q5：客户页顶部钱包条余额（1 积分=1 分钱，钱包买套餐扣这里）
        data.put("walletBalance", creditService.walletAvailable(tenantId));
        // 2026-12-30 定价中心 Q5：到期即停状态（客户页显示「套餐已到期，已停止套餐积分；续费后恢复」）
        data.put("subscriptionExpired", creditService.subscriptionExpired(tenantId));
        // dspro P2-3：跨租户在订计数只给超管（普通租管无权看全网档位热度）
        data.put("planActiveCounts", superAdmin ? creditService.activeTenantCountByPlan() : java.util.Map.of());
        return R.ok(data);
    }

    /**
     * 2026-12-30 定价中心 Q5：租户侧价格说明（默认倍率、最低/最高生效倍率、最近调整时间/原因、
     * 厂商/模型倍率表与规则；不含任何成本、利润、订阅人数）。
     */
    @SaCheckPermission("smartdock:aicredit:list")
    @GetMapping("/price-note")
    public R<PriceNoteVo> priceNote() {
        return R.ok(pricingCenterService.priceNote());
    }

    /**
     * 订阅/续订某档位（旧生效行翻 0）。业务批8 Q4：默认从租户钱包扣款（余额不足 409 人话）；
     * grant=true 赠送开通不扣钱，仅超级管理员可用。订阅生效即进入积分态（按有无生效订阅推导，
     * 两层账本并存后不再二选一改写 consume_mode）。
     */
    @SaCheckPermission("smartdock:aicredit:subscribe")
    @Log(title = "AI积分-订阅档位", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/subscribe")
    public R<AiCreditSubscription> subscribe(
            @RequestParam @jakarta.validation.constraints.NotBlank(message = "套餐编码不能为空") String planCode,
            @RequestParam(required = false, defaultValue = "false") boolean grant) {
        requireSuperAdminForGrant(grant, "赠送订阅");
        return R.ok(creditService.subscribe(LoginHelper.getTenantId(), planCode, LoginHelper.getUserId(), grant));
    }

    /**
     * 购买加油包（一次性积分余额，不受 5h 窗口限制）；grant 口径同 subscribe
     */
    @SaCheckPermission("smartdock:aicredit:subscribe")
    @Log(title = "AI积分-加油包", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/boost")
    public R<Void> boost(
            @RequestParam @jakarta.validation.constraints.NotBlank(message = "套餐编码不能为空") String planCode,
            @RequestParam(required = false, defaultValue = "false") boolean grant) {
        requireSuperAdminForGrant(grant, "赠送加油包");
        creditService.boost(LoginHelper.getTenantId(), planCode, LoginHelper.getUserId(), grant);
        return R.ok();
    }

    /**
     * 两层账本批 Q13=1：套餐升配（即时生效，按剩余周期补差价）。降配 409——
     * 当前周期继续用原套餐，到期后重新选低档；已购套餐不按比例退款。
     */
    @SaCheckPermission("smartdock:aicredit:subscribe")
    @Log(title = "AI积分-套餐升配", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/change-plan")
    public R<AiCreditSubscription> changePlan(
            @RequestParam @jakarta.validation.constraints.NotBlank(message = "套餐编码不能为空") String planCode,
            @RequestParam(required = false, defaultValue = "false") boolean grant) {
        requireSuperAdminForGrant(grant, "赠送升配");
        return R.ok(creditService.changePlan(LoginHelper.getTenantId(), planCode, LoginHelper.getUserId(), grant));
    }

    /**
     * 两层账本批 Q14=1：钱包余额兜底开关状态（无行=关；平台总闸关时一律按关处理）。
     */
    @SaCheckPermission("smartdock:wallet:fallback")
    @GetMapping("/wallet-fallback")
    public R<Map<String, Object>> walletFallback() {
        String tenantId = LoginHelper.getTenantId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", creditService.walletFallbackEnabled(tenantId));
        data.put("globalEnabled", creditService.walletFallbackGloballyEnabled());
        data.put("hasSubscription", creditService.activeSubscription(tenantId).isPresent());
        return R.ok(data);
    }

    /**
     * 两层账本批 Q14=1：开/关钱包余额兜底。租户管理员自助；平台超管只能强制关，
     * 不能强制开（不替租户花钱）。变更写 ADJUST 审计流水。
     */
    @SaCheckPermission("smartdock:wallet:fallback")
    @Log(title = "AI积分-自动扣余额开关", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/wallet-fallback")
    public R<Void> setWalletFallback(@RequestParam boolean enabled) {
        if (enabled && permissionService.isPlatformAdmin(LoginHelper.getUserId())) {
            throw new ServiceException(
                "平台超级管理员只能强制关闭自动扣余额，不能替租户开启；请用租户管理员账号开启。", 403);
        }
        creditService.setWalletFallback(LoginHelper.getTenantId(), enabled, LoginHelper.getUserId());
        return R.ok();
    }

    /**
     * 档位新增/编辑（业务批8 Q4：任何参数可改；id 空=新增）。跨租户种子表，仅超管侧授权。
     */
    @SaCheckPermission("smartdock:aicredit:plan-edit")
    @Log(title = "AI积分-套餐改价", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    // D14：旧写接口跨节点互斥；三个旧接口改的是同一份全平台定价配置，共用一个锁键
    @Lock4j(name = PricingCenterService.WRITE_LOCK)
    @PostMapping("/plan/save")
    public R<AiCreditPlan> savePlan(@RequestBody @jakarta.validation.Valid AiCreditPlanBo bo) {
        // P2-6 回修（2026-12-30 预审）：即使角色被误授 plan-edit，也必须在服务入口前拦住非平台管理员
        requirePlatformAdminForPlanEdit("修改套餐");
        return R.ok(creditService.savePlan(bo, LoginHelper.getUserId()));
    }

    /** 档位上下架（enabled 1/0） */
    @SaCheckPermission("smartdock:aicredit:plan-edit")
    @Log(title = "AI积分-套餐上下架", businessType = BusinessType.UPDATE)
    // D14：旧写接口跨节点互斥（与套餐保存共用旧写锁）
    @Lock4j(name = PricingCenterService.WRITE_LOCK)
    @PostMapping("/plan/change-status")
    public R<Void> changePlanStatus(@RequestParam Long id, @RequestParam String enabled) {
        requirePlatformAdminForPlanEdit("套餐上下架");
        creditService.changePlanStatus(id, enabled, LoginHelper.getUserId());
        return R.ok();
    }

    private void requirePlatformAdminForPlanEdit(String action) {
        if (!permissionService.isPlatformAdmin(LoginHelper.getUserId())) {
            throw new ServiceException(action + "仅平台管理员可用。", 403);
        }
    }

    /** grant=true 只放超级管理员（赠送=免费开通，租户管理员自赠=资损） */
    private void requireSuperAdminForGrant(boolean grant, String action) {
        if (grant && !permissionService.isPlatformAdmin(LoginHelper.getUserId())) {
            throw new ServiceException(
                action + "仅超级管理员可用，租户管理员请走正常购买（扣租户钱包）。", 403);
        }
    }

    /**
     * 积分流水分页（业务批7 Q4 真分页；业务批8 Q6 双视角）：bizType/beginTime/endTime 可选；
     * onlyMine=true 只看本人消耗（filterUserId=登录人），userId=按人筛选（管理员全景视角）。
     * 行带 operatorName 消耗人昵称。
     */
    @SaCheckPermission("smartdock:aicredit:list")
    @GetMapping("/ledger")
    public R<org.dromara.common.mybatis.core.page.TableDataInfo<AiCreditLedger>> ledger(
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String beginTime,
            @RequestParam(required = false) String endTime,
            @RequestParam(required = false, defaultValue = "false") boolean onlyMine,
            @RequestParam(required = false) Long userId,
            org.dromara.common.mybatis.core.page.PageQuery pageQuery) {
        Long filterUserId = onlyMine ? LoginHelper.getUserId() : userId;
        return R.ok(creditService.ledgerPage(LoginHelper.getTenantId(), bizType, beginTime, endTime,
            filterUserId, pageQuery));
    }

    /** 业务批8 Q6：按人筛选下拉——近 90 天有流水的操作人（userId+昵称） */
    @SaCheckPermission("smartdock:aicredit:list")
    @GetMapping("/ledger/users")
    public R<List<Map<String, Object>>> ledgerUsers() {
        return R.ok(creditService.ledgerOperators(LoginHelper.getTenantId()));
    }

    /**
     * AI 缺口批 Q7（2026-10-14）：积分流水导出 Excel——与 /ledger 同筛选口径
     * （bizType/beginTime/endTime/onlyMine/userId），上限 1 万行。
     */
    @SaCheckPermission("smartdock:aicredit:list")
    @PostMapping("/ledger/export")
    public void exportLedger(jakarta.servlet.http.HttpServletResponse response,
            @RequestParam(required = false) String bizType,
            @RequestParam(required = false) String beginTime,
            @RequestParam(required = false) String endTime,
            @RequestParam(required = false, defaultValue = "false") boolean onlyMine,
            @RequestParam(required = false) Long userId) {
        Long filterUserId = onlyMine ? LoginHelper.getUserId() : userId;
        List<AiCreditLedger> rows = creditService.ledgerList(LoginHelper.getTenantId(),
            bizType, beginTime, endTime, filterUserId);
        List<com.smartdock.domain.vo.AiCreditLedgerExportVo> vos = new java.util.ArrayList<>(rows.size());
        for (AiCreditLedger r : rows) {
            com.smartdock.domain.vo.AiCreditLedgerExportVo vo = new com.smartdock.domain.vo.AiCreditLedgerExportVo();
            vo.setCreateTime(fmtTime(r.getCreateTime()));
            vo.setBizType(ledgerBizLabel(r.getBizType()));
            vo.setCredits("DEDUCT".equals(r.getBizType()) && r.getCredits() != null && r.getCredits() > 0
                ? "-" + r.getCredits() : String.valueOf(r.getCredits() == null ? 0 : r.getCredits()));
            vo.setWeeklyCredits(String.valueOf(r.getWeeklyCredits() == null ? 0 : r.getWeeklyCredits()));
            vo.setTankCredits(String.valueOf(r.getTankCredits() == null ? 0 : r.getTankCredits()));
            vo.setScene(r.getScene() == null ? "" : r.getScene());
            vo.setOperatorName(r.getOperatorName() == null ? "--" : r.getOperatorName());
            vo.setRemark(r.getRemark() == null ? "" : r.getRemark());
            vos.add(vo);
        }
        org.dromara.common.excel.utils.ExcelUtil.exportExcel(vos, "积分流水",
            com.smartdock.domain.vo.AiCreditLedgerExportVo.class, response);
    }

    private static String ledgerBizLabel(String bizType) {
        if (bizType == null) return "--";
        return switch (bizType) {
            case "SUBSCRIBE" -> "订阅";
            case "BOOST" -> "加油包";
            case "DEDUCT" -> "消耗";
            case "ADJUST" -> "调整";
            default -> bizType;
        };
    }

    private static String fmtTime(java.util.Date d) {
        return d == null ? "" : new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss").format(d);
    }


    /**
     * 模型倍率表（业务批8 Q2 / 额度三级管控批 Q13=1 + Q22=1）：每行拆成
     * 「相对价（给人看）」和「约积分/轮（真扣）」两个数，外加来源 auto/manual；
     * 一并返回平台系数（表头要写出来，否则两个数对不上）。
     */
    @SaCheckPermission("smartdock:aicredit:list")
    @GetMapping("/model-rates")
    public R<Map<String, Object>> modelRates() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("rows", creditService.modelRates(LoginHelper.getTenantId()));
        data.put("platformFactor", creditService.platformFactor());
        data.put("standardRoundCost", modelRateService.standardRoundCost());
        return R.ok(data);
    }

    /**
     * 平台标准轮成本查询（2026-12-17 模型倍率板 Q1-1）：默认 0.05 元/轮，
     * 一轮 = 输入 2 万 token + 输出 800 token（缓存折扣不计）。
     */
    @SaCheckPermission("smartdock:aicredit:list")
    @GetMapping("/standard-round-cost")
    public R<StandardRoundCostVo> standardRoundCost() {
        return R.ok(modelRateService.standardRoundCostInfo());
    }

    /**
     * 平台标准轮成本保存（2026-12-17 模型倍率板 Q1-1）：全平台一个值，仅超管可改。
     */
    @SaCheckPermission("smartdock:aicredit:plan-edit")
    @Log(title = "AI积分-标准轮成本", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    @PostMapping("/standard-round-cost")
    public R<Void> updateStandardRoundCost(@RequestBody @jakarta.validation.Valid StandardRoundCostBo bo) {
        if (!permissionService.isPlatformAdmin(LoginHelper.getUserId())) {
            throw new ServiceException("标准轮成本为全平台配置，仅平台管理员可改。", 403);
        }
        modelRateService.updateStandardRoundCost(bo.getStandardRoundCost());
        return R.ok();
    }

    /**
     * 改某个模型的手工系数（Q13=1：倍率表从只读变可编辑）。
     * multiplier 不传 = 恢复自动（1 也等于自动）。仅超管——改的是全租户扣分口径。
     */
    @SaCheckPermission("smartdock:aicredit:plan-edit")
    @Log(title = "AI积分-模型倍率", businessType = BusinessType.UPDATE)
    @RepeatSubmit
    // D14：旧写接口跨节点互斥（与套餐保存共用旧写锁）
    @Lock4j(name = PricingCenterService.WRITE_LOCK)
    @PostMapping("/model-rates/multiplier")
    public R<Void> updateModelMultiplier(@RequestParam Long configId,
            @RequestParam(required = false) java.math.BigDecimal multiplier) {
        // D14：补平台管理员硬闸（改的是全租户扣分口径，与套餐旧写接口同级别）
        requirePlatformAdminForPlanEdit("修改模型倍率");
        creditService.updateModelMultiplier(LoginHelper.getTenantId(), configId, multiplier);
        return R.ok();
    }

    /**
     * 用户端积分快照（助手输入框 pill）：订阅态+三本账+近十条消耗
     */
    @SaCheckPermission("smartdock:assistant:use")
    @GetMapping("/my-summary")
    public R<Map<String, Object>> mySummary() {
        String tenantId = LoginHelper.getTenantId();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("summary", creditService.summary(tenantId));
        data.put("recent", creditService.recent(tenantId, 10));
        return R.ok(data);
    }
}
