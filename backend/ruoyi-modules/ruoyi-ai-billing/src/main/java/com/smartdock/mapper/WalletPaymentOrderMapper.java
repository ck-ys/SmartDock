package com.smartdock.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import com.smartdock.domain.WalletPaymentOrder;
import com.smartdock.domain.vo.WalletPaymentOrderVo;

/**
 * 钱包充值订单 Mapper。
 *
 * <p>类级关闭租户行级拦截器：订单确认/列表由服务层按角色显式收窄租户范围
 * （非平台管理员强制本租户，平台管理员可按 tenantId 过滤），避免拦截器
 * 与跨租户平台视角互相覆盖。</p>
 *
 * @author smartdock
 */
@InterceptorIgnore(tenantLine = "true")
public interface WalletPaymentOrderMapper extends BaseMapperPlus<WalletPaymentOrder, WalletPaymentOrderVo> {

    /**
     * 确认入账的条件更新：只能从 PENDING 转 PAID 一次（并发/重复确认 affected=0）。
     */
    @Update("UPDATE wallet_payment_order SET status = 'PAID', pay_time = CURRENT_TIMESTAMP, "
        + "update_by = #{operatorId}, update_time = CURRENT_TIMESTAMP "
        + "WHERE order_id = #{orderId} AND status = 'PENDING' AND del_flag = '0'")
    int confirmPending(@Param("orderId") Long orderId, @Param("operatorId") Long operatorId);

    /**
     * 关闭待支付订单的条件更新：只能从 PENDING 转 CLOSED 一次。
     */
    @Update("UPDATE wallet_payment_order SET status = 'CLOSED', update_time = CURRENT_TIMESTAMP "
        + "WHERE order_id = #{orderId} AND status = 'PENDING' AND del_flag = '0'")
    int closePending(@Param("orderId") Long orderId);
}
