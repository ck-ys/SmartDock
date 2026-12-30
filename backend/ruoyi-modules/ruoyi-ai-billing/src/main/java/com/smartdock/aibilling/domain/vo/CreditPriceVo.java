package com.smartdock.aibilling.domain.vo;

import lombok.Data;

import java.io.Serial;
import java.io.Serializable;

/**
 * 积分价（整数积分 / 百万 token + 标准轮积分：输入 2 万 + 输出 800 token）。
 *
 * @author smartdock
 */
@Data
public class CreditPriceVo implements Serializable {

    @Serial
    private static final long serialVersionUID = 1L;

    /** 输入 积分/百万 token */
    private Long input;

    /** 缓存输入 积分/百万 token */
    private Long cachedInput;

    /** 输出 积分/百万 token */
    private Long output;

    /** 标准轮积分（输入 20,000 + 输出 800 token） */
    private Long roundCredits;
}
