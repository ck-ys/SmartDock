package com.smartdock.controller;

import cn.dev33.satoken.annotation.SaCheckPermission;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.domain.R;
import org.dromara.common.idempotent.annotation.RepeatSubmit;
import org.dromara.common.log.annotation.Log;
import org.dromara.common.log.enums.BusinessType;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.web.core.BaseController;
import com.smartdock.aibilling.service.WalletPaymentOrderService;
import com.smartdock.domain.bo.WalletPaymentOrderAddBo;
import com.smartdock.domain.vo.WalletPaymentOrderVo;
import com.smartdock.shared.module.web.ModuleEndpoint;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 钱包充值订单 Controller（Q4-1 商业化 P0-1）。
 *
 * <p>流程改为「申请（金额+凭证）→ owner/平台管理员确认入账」：</p>
 * <ul>
 *   <li>{@code POST /add}：租户管理员/平台管理员提交 PENDING 申请，只落单不入账；</li>
 *   <li>{@code POST /{orderId}/confirm}：仅 owner/平台管理员确认，PENDING→PAID 并幂等入账；</li>
 *   <li>{@code GET /list}、{@code POST /{orderId}/close}：按角色收窄租户范围。</li>
 * </ul>
 *
 * <p>旧即时入账 {@code /create} 已移除；服务端不再提供绕过确认直接加余额的入口。</p>
 *
 * @author smartdock
 */
@Validated
@RequiredArgsConstructor
@RestController
@RequestMapping("/wallet-payment-order")
@ModuleEndpoint("billing")
public class WalletPaymentOrderController extends BaseController {

    private final WalletPaymentOrderService orderService;

    /**
     * 分页查询（非平台管理员仅本租户；平台管理员可按 tenantId 过滤）。
     */
    @SaCheckPermission("smartdock:payment-order:list")
    @GetMapping("/list")
    public TableDataInfo<WalletPaymentOrderVo> list(PageQuery pageQuery,
                                                    @RequestParam(required = false) String tenantId,
                                                    @RequestParam(required = false) Long walletId,
                                                    @RequestParam(required = false) String status) {
        return orderService.list(pageQuery, tenantId, walletId, status);
    }

    /**
     * 提交充值申请：创建 PENDING 订单，等待 owner/平台管理员确认入账。
     */
    @SaCheckPermission("smartdock:payment-order:add")
    @Log(title = "充值订单-申请", businessType = BusinessType.INSERT)
    @RepeatSubmit
    @PostMapping("/add")
    public R<WalletPaymentOrderVo> add(@Valid @RequestBody WalletPaymentOrderAddBo bo) {
        return R.ok(orderService.add(bo));
    }

    /**
     * 确认入账：仅平台管理员/owner（服务层双重校验+归属校验），PENDING→PAID 一次、幂等。
     */
    @SaCheckPermission("smartdock:payment-order:confirm")
    @Log(title = "充值订单-确认入账", businessType = BusinessType.UPDATE)
    @PostMapping("/{orderId}/confirm")
    public R<WalletPaymentOrderVo> confirm(@PathVariable Long orderId) {
        return R.ok(orderService.confirm(orderId));
    }

    /**
     * 关闭未支付订单。
     *
     * @param orderId 充值订单ID
     * @return 操作结果
     */
    @SaCheckPermission("smartdock:payment-order:close")
    @Log(title = "充值订单-关闭", businessType = BusinessType.UPDATE)
    @PostMapping("/{orderId}/close")
    public R<Void> close(@PathVariable Long orderId) {
        orderService.close(orderId);
        return R.ok();
    }
}
