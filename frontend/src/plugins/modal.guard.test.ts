// @vitest-environment jsdom
/**
 * 直接调用 ElMessageBox.confirm 的页面也要防回车误删（2026-12-27 多审 P1 回修）：
 * installDangerConfirmGuard 在 Element Plus 入口加固，危险确认强制 autofocus=false、
 * sd-msgbox-danger 红字红边，并保留调用方自己的按钮文案。
 */
import { describe, expect, it, vi } from 'vitest';
import { ElMessageBox } from 'element-plus';
import { installDangerConfirmGuard } from './modal';

describe('ElMessageBox.confirm 全局危险确认加固', () => {
  it('危险确认注入防误触选项；普通确认原样透传', async () => {
    const original = vi.fn().mockResolvedValue('confirm');
    (ElMessageBox as any).confirm = original;
    installDangerConfirmGuard();

    await (ElMessageBox as any).confirm('确认删除钥匙「主号」？删除后不可恢复。', '删除钥匙', { type: 'warning' });
    const dangerOpts = original.mock.calls[0][2];
    expect(dangerOpts.autofocus).toBe(false);
    expect(dangerOpts.confirmButtonClass).toContain('sd-msgbox-danger');
    expect(dangerOpts.confirmButtonText).toBe('确认删除');
    expect(dangerOpts.type).toBe('warning');

    await (ElMessageBox as any).confirm('确认删除规则「登录失败」？', '删除确认', {
      type: 'warning',
      confirmButtonText: '删掉它',
      confirmButtonClass: 'el-button--danger'
    });
    const customOpts = original.mock.calls[1][2];
    expect(customOpts.autofocus).toBe(false);
    expect(customOpts.confirmButtonText).toBe('删掉它');
    expect(customOpts.confirmButtonClass).toContain('el-button--danger');
    expect(customOpts.confirmButtonClass).toContain('sd-msgbox-danger');

    const plainOpts = { type: 'warning', confirmButtonText: '确定' };
    await (ElMessageBox as any).confirm('确认发布该任务？', '提示', plainOpts);
    expect(original.mock.calls[2][2]).toBe(plainOpts);
  });
});
