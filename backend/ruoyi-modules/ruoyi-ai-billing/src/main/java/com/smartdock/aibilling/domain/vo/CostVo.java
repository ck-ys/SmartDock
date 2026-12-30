package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;
import java.math.BigDecimal;

/**
 * 模型成本价（CNY / 百万 token；未取整精度）。
 *
 * <p>入参（改成本价）与出参（参考价 / 当前成本）共用：cachedInput 为空表示同 input。</p>
 *
 * @author smartdock
 */
@Data
public class CostVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 输入 元/百万 token */
    private BigDecimal input;

    /** 缓存输入 元/百万 token（空=同输入） */
    private BigDecimal cachedInput;

    /** 输出 元/百万 token */
    private BigDecimal output;
}
