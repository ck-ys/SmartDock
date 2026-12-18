import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  canOperateQuotaUnlimited,
  quotaUnlimitedErrorMessage,
  unlimitedConfirmText,
  unlimitedStateText,
  unlimitedTraceText
} from './quotaUnlimited';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const PAGE = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
const API = fs.readFileSync(path.resolve(HERE, '../../../../api/smartdock/assistant/index.ts'), 'utf8');

/**
 * Q21「无限」指定成员入口（2026-12-16）：
 * 仅 owner / 平台管理员可开，只免按人每日回合与积分上限，仍照常记账扣费并受租户钱闸、
 * 钱包冻结与安全刹车约束；开启二次确认、审计留痕、可撤销，默认关闭。
 */
describe('Q21 无限额度纯逻辑', () => {
  it('只有 owner / 平台管理员且具备配额编辑权限才显示按钮（前端只做展示线索）', () => {
    expect(canOperateQuotaUnlimited({ roles: ['superadmin'], permissions: ['*:*:*'] })).toBe(true);
    expect(canOperateQuotaUnlimited({ roles: ['owner'], permissions: ['*:*:*'], userId: 2 })).toBe(true);
    expect(
      canOperateQuotaUnlimited({
        roles: ['platform_admin'],
        permissions: ['smartdock:assistant:quota:edit', 'smartdock:usage:platform']
      })
    ).toBe(true);
    expect(
      canOperateQuotaUnlimited({ roles: ['superadmin'], permissions: ['smartdock:assistant:quota:edit'] })
    ).toBe(true);
    expect(
      canOperateQuotaUnlimited({ roles: ['admin'], permissions: ['smartdock:assistant:quota:edit'], userId: 1 })
    ).toBe(true);
    expect(
      canOperateQuotaUnlimited({
        roles: ['admin'],
        permissions: ['smartdock:assistant:config', 'smartdock:assistant:quota:edit']
      })
    ).toBe(false);
    expect(canOperateQuotaUnlimited({ roles: ['member'], permissions: ['smartdock:assistant:config'] })).toBe(false);
    expect(
      canOperateQuotaUnlimited({ roles: ['superadmin'], permissions: ['smartdock:assistant:config'] })
    ).toBe(false);
    expect(
      canOperateQuotaUnlimited({ roles: ['platform_admin'], permissions: ['smartdock:usage:platform'] })
    ).toBe(false);
    expect(canOperateQuotaUnlimited(null)).toBe(false);
  });

  it('开启二次确认文案说清：只免按人上限、仍照常记账、受租户钱闸/冻结/安全刹车约束、记审计且可撤销', () => {
    const text = unlimitedConfirmText('张三');
    expect(text).toContain('张三');
    for (const piece of [
      '只免按人每日回合/积分上限',
      '照常记账扣费',
      '租户周池',
      '加油包',
      '钱包',
      '日预算',
      '钱包冻结',
      '安全刹车',
      '审计',
      '可随时在本行撤销'
    ]) {
      expect(text).toContain(piece);
    }
  });

  it('状态与留痕文案：默认未开启；已设时显示操作人、时间与已记审计', () => {
    expect(unlimitedStateText({ unlimited: false })).toBe('未开启');
    expect(unlimitedStateText({})).toBe('未开启');
    expect(unlimitedStateText({ unlimited: true })).toBe('已设无限');
    expect(unlimitedTraceText({ unlimited: false, unlimitedBy: 9, unlimitedAt: '2026-12-16T08:30:00' })).toBe('');
    const trace = unlimitedTraceText({ unlimited: true, unlimitedBy: 9, unlimitedAt: '2026-12-16T08:30:00' });
    expect(trace).toContain('已设无限');
    expect(trace).toContain('操作人 #9');
    expect(trace).toContain('2026-12-16 08:30');
    expect(trace).toContain('已记审计');
    const missing = unlimitedTraceText({ unlimited: true, unlimitedBy: null, unlimitedAt: null });
    expect(missing).toContain('操作人未记录');
    expect(missing).toContain('时间未记录');
  });

  it('失败优先展示后端 403/400 人话消息，网络类英文错误回落人话兜底', () => {
    expect(quotaUnlimitedErrorMessage({ msg: '仅 owner 或平台管理员可设置无限额度' }, '开启失败')).toBe(
      '仅 owner 或平台管理员可设置无限额度'
    );
    expect(
      quotaUnlimitedErrorMessage({ response: { data: { msg: '仅 owner 或平台管理员可设置无限额度' } } }, '开启失败')
    ).toBe('仅 owner 或平台管理员可设置无限额度');
    expect(quotaUnlimitedErrorMessage(null, '开启无限额度失败，请稍后再试')).toBe('开启无限额度失败，请稍后再试');
    expect(quotaUnlimitedErrorMessage(new Error('Request failed with status code 500'), '撤销无限额度失败，请稍后再试')).toBe(
      '撤销无限额度失败，请稍后再试'
    );
  });
});

describe('API 封装：quota/unlimited 与行字段（admin 接线）', () => {
  it('AssistantQuotaRow 增加 unlimited / unlimitedBy / unlimitedAt', () => {
    const block = API.slice(API.indexOf('export interface AssistantQuotaRow'), API.indexOf('/** 用户额度分页'));
    expect(block).toMatch(/unlimited\?:\s*boolean/);
    expect(block).toMatch(/unlimitedBy\?:\s*number \| string \| null/);
    expect(block).toMatch(/unlimitedAt\?:\s*string \| null/);
  });

  it('setAssistantQuotaUnlimited 走 utils/request，POST /assistant/quota/unlimited 并带 userId/unlimited/confirm', () => {
    const idx = API.indexOf('export function setAssistantQuotaUnlimited');
    expect(idx).toBeGreaterThan(-1);
    const block = API.slice(idx, API.indexOf('\n}', idx) + 2);
    expect(block).toMatch(/userId: number \| string/);
    expect(block).toMatch(/unlimited: boolean/);
    expect(block).toMatch(/confirm: boolean/);
    expect(block).toContain("url: '/assistant/quota/unlimited'");
    expect(block).toContain("method: 'post'");
    expect(block).toContain('data: { userId, unlimited, confirm }');
  });
});

describe('管理页接线：无限额度列、二次确认、留痕与重载', () => {
  it('表格新增「无限额度」列：状态/留痕始终可见，仅可操作角色看到按钮', () => {
    expect(PAGE).toContain('setAssistantQuotaUnlimited,');
    expect(PAGE).toContain("from './quotaUnlimited'");
    expect(PAGE).toContain('canEditQuotaUnlimited');
    const start = PAGE.indexOf('label="无限额度"');
    expect(start).toBeGreaterThan(-1);
    const col = PAGE.slice(start, PAGE.indexOf('</el-table-column>', start));
    expect(col).toContain('unlimitedStateText(row)');
    expect(col).toContain('unlimitedTraceText(row)');
    expect(col).toContain('v-if="canEditQuotaUnlimited"');
    expect(col).toContain('onQuotaUnlimitedToggle(row)');
    // 非可操作角色也有可见状态文案（隐藏按钮不当作权限边界）
    expect(col.indexOf('unlimitedStateText(row)')).toBeLessThan(col.indexOf('v-if="canEditQuotaUnlimited"'));
  });

  it('开启前先 ElMessageBox.confirm；成功重载 loadQuotaPage；失败保留原状态并人话报错', () => {
    const fn = PAGE.slice(PAGE.indexOf('async function onQuotaUnlimitedToggle'), PAGE.indexOf('/* ===== 业务反馈批1015b'));
    expect(fn).toContain('ElMessageBox.confirm(');
    expect(fn).toContain('unlimitedConfirmText(');
    expect(fn).toContain('确认开启无限');
    expect(fn).toContain('setAssistantQuotaUnlimited(row.userId, true, true)');
    expect(fn).toContain('setAssistantQuotaUnlimited(row.userId, false, false)');
    expect(fn).toContain('await loadQuotaPage()');
    expect(fn).toContain('quotaUnlimitedErrorMessage(');
    expect(fn).toContain('ElMessage.error(');
    expect(fn).not.toContain('row.unlimited =');
  });

  it('顶部沿用 QUOTA_POLICY_COPY.unlimited 说明文案，不恢复旧单人覆盖控件', () => {
    expect(PAGE).toContain('QUOTA_POLICY_COPY.unlimited');
    for (const gone of ['设置单人额度上限', '每日回合上限', '每日积分上限', 'updateAssistantQuotaLimits']) {
      expect(PAGE).not.toContain(gone);
    }
  });
});
