package com.smartdock.aibilling.service;

import cn.hutool.core.util.StrUtil;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.smartdock.domain.TenantWallet;
import com.smartdock.domain.WalletPaymentOrder;
import com.smartdock.domain.bo.WalletPaymentOrderAddBo;
import com.smartdock.domain.vo.WalletPaymentOrderVo;
import com.smartdock.mapper.TenantWalletMapper;
import com.smartdock.mapper.WalletPaymentOrderMapper;
import com.smartdock.service.support.TenantWalletService;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.core.service.PermissionService;
import org.dromara.common.mybatis.core.page.PageQuery;
import org.dromara.common.mybatis.core.page.TableDataInfo;
import org.dromara.common.satoken.utils.LoginHelper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Q4-1 商业化 P0-1：充值订单「申请（金额+凭证）→ owner/平台管理员确认入账」。
 *
 * <p>安全边界：</p>
 * <ul>
 *   <li>申请（{@link #add}）只创建 PENDING 订单，绝不改余额、绝不置 PAID；租户管理员只能为本租户钱包申请。</li>
 *   <li>确认（{@link #confirm}）只允许平台管理员/部署 owner（{@link PermissionService#isPlatformAdmin}），
 *       租户管理员即使拿到权限串也不能确认自己或别租户的订单。</li>
 *   <li>状态只允许 PENDING→PAID 一次；条件更新 affected=0 时回读，已是 PAID 则幂等返回，
 *       不重复入账；CLOSED/FAILED/REFUNDED 一律 409。</li>
 *   <li>列表/关闭按租户收窄：非平台管理员仅本租户，跨租户 403。</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class WalletPaymentOrderService {

    private static final String STATUS_PENDING = "PENDING";
    private static final String STATUS_PAID = "PAID";

    private final WalletPaymentOrderMapper orderMapper;
    private final TenantWalletMapper walletMapper;
    private final TenantWalletService walletService;
    private final PermissionService permissionService;

    /** 分页查询：非平台管理员强制本租户；平台管理员可按 tenantId 过滤或看全平台。 */
    public TableDataInfo<WalletPaymentOrderVo> list(PageQuery pageQuery, String tenantId,
                                                     Long walletId, String status) {
        Long userId = requireUserId();
        String currentTenant = LoginHelper.getTenantId();
        boolean platform = isPlatformAdmin(userId);
        String requestedTenant = StrUtil.trimToNull(tenantId);
        LambdaQueryWrapper<WalletPaymentOrder> wrapper = new LambdaQueryWrapper<>();
        if (platform) {
            if (requestedTenant != null) {
                wrapper.eq(WalletPaymentOrder::getTenantId, requestedTenant);
            }
        } else {
            if (requestedTenant != null && !requestedTenant.equals(currentTenant)) {
                throw new ServiceException("无权查看其它租户的充值订单", 403);
            }
            if (StrUtil.isBlank(currentTenant)) {
                throw new ServiceException("租户上下文缺失，无法查看充值订单", 403);
            }
            wrapper.eq(WalletPaymentOrder::getTenantId, currentTenant);
        }
        if (walletId != null) {
            wrapper.eq(WalletPaymentOrder::getWalletId, walletId);
        }
        if (StrUtil.isNotBlank(status)) {
            wrapper.eq(WalletPaymentOrder::getStatus, status.trim());
        }
        wrapper.orderByDesc(WalletPaymentOrder::getCreateTime);
        Page<WalletPaymentOrderVo> page = orderMapper.selectVoPage(pageQuery.build(), wrapper);
        return TableDataInfo.build(page);
    }

    /**
     * 提交充值申请：只创建 PENDING 订单（金额 + 凭证 + 备注），不碰钱包余额。
     */
    @Transactional(rollbackFor = Exception.class)
    public WalletPaymentOrderVo add(WalletPaymentOrderAddBo bo) {
        Long userId = requireUserId();
        if (bo == null) {
            throw new ServiceException("充值申请不能为空", 400);
        }
        if (bo.getWalletId() == null) {
            throw new ServiceException("请填写要充值的目标钱包 ID", 400);
        }
        validateAmount(bo.getAmount());
        String voucherNo = StrUtil.trim(bo.getVoucherNo());
        if (StrUtil.isBlank(voucherNo)) {
            throw new ServiceException("请填写付款凭证号（转账回单号或流水号）", 400);
        }
        if (voucherNo.length() > 64) {
            throw new ServiceException("凭证号最多 64 个字", 400);
        }
        String remark = StrUtil.trimToEmpty(bo.getRemark());
        if (remark.length() > 200) {
            throw new ServiceException("备注最多 200 个字", 400);
        }
        TenantWallet wallet = walletMapper.selectById(bo.getWalletId());
        if (wallet == null || "1".equals(wallet.getDelFlag())) {
            throw new ServiceException("钱包不存在", 404);
        }
        String currentTenant = LoginHelper.getTenantId();
        if (!isPlatformAdmin(userId)) {
            if (StrUtil.isBlank(currentTenant) || !currentTenant.equals(wallet.getTenantId())) {
                throw new ServiceException("无权为其它租户钱包提交充值申请", 403);
            }
        }
        // 03C P0 #7：同一租户同一付款凭证只能提交一笔未删除申请（并发由 (tenant_id,voucher_no)
        // 部分唯一索引兜底，DB 异常在下面转 409 人话）；逻辑删除行不参与查重
        Long duplicate = orderMapper.selectCount(new LambdaQueryWrapper<WalletPaymentOrder>()
            .eq(WalletPaymentOrder::getTenantId, wallet.getTenantId())
            .eq(WalletPaymentOrder::getVoucherNo, voucherNo));
        if (duplicate != null && duplicate > 0) {
            throw new ServiceException("该付款凭证已提交过充值申请，请勿重复提交（凭证号: " + voucherNo + "）", 409);
        }

        WalletPaymentOrder order = new WalletPaymentOrder();
        order.setTenantId(wallet.getTenantId());
        order.setWalletId(wallet.getWalletId());
        order.setOrderNo("WPO" + System.currentTimeMillis()
            + UUID.randomUUID().toString().substring(0, 6).toUpperCase());
        order.setChannel(StrUtil.blankToDefault(StrUtil.trim(bo.getChannel()), "MANUAL"));
        order.setAmount(bo.getAmount());
        order.setCurrency(StrUtil.blankToDefault(wallet.getCurrency(), "CNY"));
        order.setStatus(STATUS_PENDING);
        order.setIdempotencyKey(order.getOrderNo());
        order.setOperatorId(userId);
        order.setVoucherNo(voucherNo);
        order.setRemark(StrUtil.blankToDefault(remark, null));
        try {
            orderMapper.insert(order);
        } catch (DuplicateKeyException e) {
            // 并发同凭证双写：预查都未命中，唯一索引拦下败者，转 409 人话且事务回滚
            throw new ServiceException("该付款凭证已提交过充值申请，请勿重复提交（凭证号: " + voucherNo + "）", 409);
        }
        return orderMapper.selectVoById(order.getOrderId());
    }

    /**
     * 确认充值入账：仅平台管理员/owner；PENDING→PAID 只成功一次，重复/并发确认幂等。
     */
    @Transactional(rollbackFor = Exception.class)
    public WalletPaymentOrderVo confirm(Long orderId) {
        Long userId = requireUserId();
        if (!isPlatformAdmin(userId)) {
            throw new ServiceException("仅平台管理员或部署负责人可以确认充值入账", 403);
        }
        if (orderId == null) {
            throw new ServiceException("订单ID不能为空", 400);
        }
        WalletPaymentOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new ServiceException("订单不存在", 404);
        }
        if (STATUS_PAID.equals(order.getStatus())) {
            return orderMapper.selectVoById(orderId);
        }
        if (!STATUS_PENDING.equals(order.getStatus())) {
            throw new ServiceException("仅待支付订单可确认入账，当前状态: " + order.getStatus(), 409);
        }
        // 03C P0 #7：确认前复核订单金额精度与目标钱包状态/归属；不通过不推进状态、不入账
        validateAmount(order.getAmount());
        TenantWallet wallet = walletMapper.selectById(order.getWalletId());
        if (wallet == null || "1".equals(wallet.getDelFlag())) {
            throw new ServiceException("订单关联的钱包不存在", 404);
        }
        if (StrUtil.isBlank(order.getTenantId()) || !order.getTenantId().equals(wallet.getTenantId())) {
            throw new ServiceException("订单与钱包租户不一致，拒绝入账", 403);
        }
        if (!"ACTIVE".equals(wallet.getStatus())) {
            String state = "FROZEN".equals(wallet.getStatus()) ? "已冻结"
                : ("DISABLED".equals(wallet.getStatus()) ? "已停用" : "状态异常");
            throw new ServiceException("钱包" + state + "，不能确认充值入账", 409);
        }
        int affected = orderMapper.confirmPending(orderId, userId);
        if (affected == 0) {
            // 并发/重复确认：只有条件更新命中者入账，其余回读已 PAID 幂等返回
            WalletPaymentOrder fresh = orderMapper.selectById(orderId);
            if (fresh == null) {
                throw new ServiceException("订单不存在", 404);
            }
            if (STATUS_PAID.equals(fresh.getStatus())) {
                return orderMapper.selectVoById(orderId);
            }
            throw new ServiceException("订单状态已变更，无法确认入账", 409);
        }
        walletService.rechargeForConfirmedOrder(order.getWalletId(), order.getTenantId(),
            order.getAmount(), "充值订单入账:" + order.getOrderNo(), "order:" + orderId, userId);
        return orderMapper.selectVoById(orderId);
    }

    /**
     * 关闭待支付订单：非平台管理员仅可关闭本租户订单。
     */
    @Transactional(rollbackFor = Exception.class)
    public void close(Long orderId) {
        Long userId = requireUserId();
        if (orderId == null) {
            throw new ServiceException("订单ID不能为空", 400);
        }
        WalletPaymentOrder order = orderMapper.selectById(orderId);
        if (order == null) {
            throw new ServiceException("订单不存在", 404);
        }
        String currentTenant = LoginHelper.getTenantId();
        if (!isPlatformAdmin(userId)) {
            if (StrUtil.isBlank(currentTenant) || !currentTenant.equals(order.getTenantId())) {
                throw new ServiceException("无权操作其它租户的充值订单", 403);
            }
        }
        if (!STATUS_PENDING.equals(order.getStatus())) {
            throw new ServiceException("仅待支付订单可关闭", 409);
        }
        int affected = orderMapper.closePending(orderId);
        if (affected == 0) {
            throw new ServiceException("订单状态已变更，无法关闭", 409);
        }
    }

    private Long requireUserId() {
        Long userId = LoginHelper.getUserId();
        if (userId == null) {
            throw new ServiceException("未登录", 401);
        }
        return userId;
    }

    /** 金额校验：正数、最多 4 位小数、整数位不超过 10（对齐 tenant_wallet numeric(14,4)） */
    private static void validateAmount(BigDecimal amount) {
        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ServiceException("充值金额必须大于0", 400);
        }
        BigDecimal normalized = amount.stripTrailingZeros();
        if (normalized.scale() > 4) {
            throw new ServiceException("充值金额最多 4 位小数", 400);
        }
        if (normalized.precision() - normalized.scale() > 10) {
            throw new ServiceException("充值金额过大（超过字段上限 9999999999.9999）", 400);
        }
    }

    private boolean isPlatformAdmin(Long userId) {
        return Boolean.TRUE.equals(permissionService.isPlatformAdmin(userId));
    }
}
