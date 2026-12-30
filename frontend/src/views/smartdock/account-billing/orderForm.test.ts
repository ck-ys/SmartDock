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
  validateWalletId,
  walletOptionLabel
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
  it('钱包必选（下拉选择，不再手填），非法值提示重新选择', () => {
    expect(validateWalletId('')).toContain('请选择要充值的钱包');
    expect(validateWalletId(0)).toContain('重新选择');
    expect(validateWalletId(12.5)).toContain('重新选择');
    expect(validateWalletId(123)).toBe('');
    expect(validateWalletId('900000000000004001')).toBe('');
    expect(validateWalletId('900000000000004001.5')).toContain('重新选择');
  });
  it('钱包下拉选项显示单位名 + 钱包尾号，缺名称回退租户编号', () => {
    expect(walletOptionLabel({ walletId: '900000000000004001', tenantId: '000000', tenantName: '演示单位' })).toBe(
      '演示单位（钱包 …4001）'
    );
    expect(walletOptionLabel({ walletId: 12345, tenantId: '979000', tenantName: '' })).toBe('租户 979000（钱包 …2345）');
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
