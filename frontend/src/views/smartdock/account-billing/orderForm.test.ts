/**
 * 充值申请表单纯函数（Q4-1 商业化 P0：申请 → owner/平台确认入账）：
 * 凭证号必填、金额必须大于 0、提交前统一去除首尾空格。
 */
import { describe, expect, it } from 'vitest';
import {
  buildOrderApplyPayload,
  validateApplyAmount,
  validateRemark,
  validateVoucherNo,
  validateWalletId
} from './orderForm';

describe('充值申请人话校验', () => {
  it('凭证号必填且有长度上限，提示说人话', () => {
    expect(validateVoucherNo('')).toContain('请填写付款凭证号');
    expect(validateVoucherNo('   ')).toContain('请填写付款凭证号');
    expect(validateVoucherNo('a'.repeat(65))).toContain('最多 64');
    expect(validateVoucherNo('TRX-20261216-001')).toBe('');
  });
  it('金额必须大于 0', () => {
    expect(validateApplyAmount('')).toBe('请填写充值金额');
    expect(validateApplyAmount(0)).toContain('大于 0');
    expect(validateApplyAmount(-5)).toContain('大于 0');
    expect(validateApplyAmount(Number.NaN)).toContain('大于 0');
    expect(validateApplyAmount(100)).toBe('');
  });
  it('钱包 ID 必填且为正整数（超长雪花 ID 按字符串校验，不丢精度）', () => {
    expect(validateWalletId('')).toContain('钱包 ID');
    expect(validateWalletId(0)).toContain('大于 0');
    expect(validateWalletId(12.5)).toContain('整数');
    expect(validateWalletId(123)).toBe('');
    expect(validateWalletId('900000000000004001')).toBe('');
    expect(validateWalletId('900000000000004001.5')).toContain('整数');
  });
  it('备注可选但最多 200 字，超长提示说人话', () => {
    expect(validateRemark('')).toBe('');
    expect(validateRemark('  ')).toBe('');
    expect(validateRemark('对公转账')).toBe('');
    expect(validateRemark('a'.repeat(201))).toContain('最多 200');
  });
});

describe('提交载荷', () => {
  it('去掉凭证号/备注首尾空格，金额转数字、钱包 ID 保持字符串，渠道缺省 MANUAL', () => {
    expect(
      buildOrderApplyPayload({
        walletId: '900000000000004001',
        amount: '100.5',
        channel: '',
        voucherNo: '  TRX-001  ',
        remark: '  对公转账  '
      })
    ).toEqual({
      walletId: '900000000000004001',
      amount: 100.5,
      channel: 'MANUAL',
      voucherNo: 'TRX-001',
      remark: '对公转账'
    });
  });
});
