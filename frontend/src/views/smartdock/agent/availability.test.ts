/**
 * 平台转向 Q6（默认装「所见即能用」）· 技能/模板可用性与开启引导纯函数测试。
 *
 * 口径：
 * - 后端 /assistant/skills 与 /assistant/automations/templates 新增 available / disabledReason / moduleKey / requiredModules；
 *   不可用项不隐藏，标灰并显示原因；旧后端缺字段按可用处理（不回归）；
 * - 一键开启只允许 canEdit 的人调写接口；成员/只读用户绝不调；
 * - 可用按钮决定是否调用写接口与刷新目录，全部收在纯函数里，便于单测。
 */
import { describe, expect, it, vi } from 'vitest';
import {
  DEFAULT_UNAVAILABLE_REASON,
  availabilityOf,
  enableRequiredModules,
  enableGuideText,
  isModuleBlocked,
  normalizeSkillCatalog,
  normalizeSkillDetail,
  unavailableDetailText
} from './availability';

describe('技能可用性归一化', () => {
  it('后端字段原样保留：available=false 带原因与 moduleKey', () => {
    expect(availabilityOf({ available: false, disabledReason: '需开启任务模块（含画像）', moduleKey: 'mission' })).toEqual({
      available: false,
      disabledReason: '需开启任务模块（含画像）',
      moduleKey: 'mission'
    });
  });

  it('旧后端缺 available 按可用处理；available=true 时清空残留原因', () => {
    expect(availabilityOf({})).toEqual({ available: true, disabledReason: '', moduleKey: '' });
    expect(availabilityOf({ available: true, disabledReason: '残留' }).disabledReason).toBe('');
    expect(availabilityOf(null).available).toBe(true);
    expect(availabilityOf(undefined).available).toBe(true);
  });

  it('标灰但后端没给原因时给默认人话原因', () => {
    expect(availabilityOf({ available: false }).disabledReason).toBe(DEFAULT_UNAVAILABLE_REASON);
    expect(availabilityOf({ available: false, disabledReason: '  ' }).disabledReason).toBe(DEFAULT_UNAVAILABLE_REASON);
  });

  it('normalizeSkillCatalog 保留不可用技能（不隐藏）并补齐可用字段', () => {
    const rows = normalizeSkillCatalog([
      { id: 'core', name: '核心', desc: 'd', minRole: 'member' },
      {
        id: 'task',
        name: '任务',
        desc: 'd',
        minRole: 'publisher',
        available: false,
        disabledReason: '需开启任务模块（含画像）',
        moduleKey: 'mission'
      }
    ]);
    expect(rows.map((r) => r.id)).toEqual(['core', 'task']);
    expect(rows[0]).toMatchObject({ id: 'core', available: true, disabledReason: '', moduleKey: '' });
    expect(rows[1]).toEqual({
      id: 'task',
      name: '任务',
      desc: 'd',
      summary: '',
      minRole: 'publisher',
      available: false,
      disabledReason: '需开启任务模块（含画像）',
      moduleKey: 'mission',
      version: ''
    });
    expect(normalizeSkillCatalog(null)).toEqual([]);
    expect(normalizeSkillCatalog('bad')).toEqual([]);
  });

  it('normalizeSkillCatalog 保留 generalBuiltin / general_builtin（字段缺失时对象形状不变）', () => {
    const rows = normalizeSkillCatalog([
      { id: 'g1', name: '通用一', desc: 'd', minRole: 'member', generalBuiltin: true },
      { id: 'g2', name: '通用二', desc: 'd', minRole: 'member', general_builtin: true },
      { id: 'plain', name: '普通', desc: 'd', minRole: 'member' }
    ]);
    expect(rows[0].generalBuiltin).toBe(true);
    expect(rows[1].generalBuiltin).toBe(true);
    expect(rows[2].generalBuiltin).toBeUndefined();
    expect(rows[2]).toEqual({
      id: 'plain',
      name: '普通',
      desc: 'd',
      summary: '',
      minRole: 'member',
      available: true,
      disabledReason: '',
      moduleKey: '',
      version: ''
    });
  });

  it('normalizeSkillCatalog / normalizeSkillDetail 透传 summary 并去空白，缺省给空串', () => {
    const [a, b] = normalizeSkillCatalog([
      { id: 'xlsx', name: '表格（Excel）', desc: 'English', summary: '  读写表格  ', minRole: 'member' },
      { id: 'plain', name: '普通', desc: 'd', minRole: 'member' }
    ]);
    expect(a.summary).toBe('读写表格');
    expect(b.summary).toBe('');
    expect(
      normalizeSkillDetail({
        id: 'xlsx',
        name: '表格（Excel）',
        desc: 'English',
        summary: ' 读写表格 ',
        minRole: 'member',
        body: 'b'
      })?.summary
    ).toBe('读写表格');
    expect(
      normalizeSkillDetail({ id: 'plain', name: '普通', desc: 'd', minRole: 'member', body: 'b' })?.summary
    ).toBe('');
  });

  it('只有依赖关闭模块的不可用才算模块阻塞；文档技能缺运行环境不算', () => {
    expect(isModuleBlocked({ available: false, disabledReason: '需开启任务模块（含画像）', moduleKey: 'mission' })).toBe(true);
    expect(
      isModuleBlocked({
        available: false,
        disabledReason: '需要运行环境（管理员开启运行环境并检测通过后才可用）',
        moduleKey: ''
      })
    ).toBe(false);
    expect(isModuleBlocked({ available: true, moduleKey: 'mission' })).toBe(false);
    expect(isModuleBlocked(null)).toBe(false);
  });

  it('normalizeSkillDetail 保留可用性字段，旧后端缺字段按可用', () => {
    expect(
      normalizeSkillDetail({
        id: 'mission-daily',
        name: '每日任务',
        desc: 'd',
        minRole: 'member',
        body: 'b',
        available: false,
        disabledReason: '需开启任务模块（含画像）',
        moduleKey: 'mission'
      })
    ).toMatchObject({ available: false, disabledReason: '需开启任务模块（含画像）', moduleKey: 'mission' });
    expect(normalizeSkillDetail({ id: 'weekly-report', name: '写周报', desc: 'd', minRole: 'member', body: 'b' })).toMatchObject({
      id: 'weekly-report',
      available: true,
      disabledReason: ''
    });
    expect(normalizeSkillDetail(null)).toBeNull();
  });
});

describe('开启引导文案', () => {
  it('可编辑：告诉用户一键开启会打开画像+任务', () => {
    const text = enableGuideText({ canEdit: true, editHint: '', count: 2, noun: '技能' });
    expect(text).toContain('2 个技能');
    expect(text).toContain('一键开启');
    expect(text).toContain('画像 + 任务');
  });

  it('成员只读：显示找管理员开启（或后端提示），不给一键开启指引', () => {
    const member = enableGuideText({ canEdit: false, editHint: '', count: 2, noun: '模板' });
    expect(member).toContain('2 个模板');
    expect(member).toContain('找管理员开启');
    expect(member).not.toContain('一键开启');

    const hinted = enableGuideText({
      canEdit: false,
      editHint: '开关只读，由 owner 或平台管理员开启',
      count: 1,
      noun: '技能'
    });
    expect(hinted).toContain('开关只读，由 owner 或平台管理员开启');
    expect(hinted).toContain('找管理员开启');
    expect(hinted).not.toContain('一键开启');
  });

  it('详情提示含具体原因；可编辑指引上方一键开启，成员指引找管理员', () => {
    const admin = unavailableDetailText({ reason: '需开启任务模块（含画像）', canEdit: true, editHint: '' });
    expect(admin).toContain('需开启任务模块（含画像）');
    expect(admin).toContain('一键开启');

    const member = unavailableDetailText({ reason: '需开启任务模块（含画像）', canEdit: false, editHint: '' });
    expect(member).toContain('需开启任务模块（含画像）');
    expect(member).toContain('找管理员开启');
    expect(member).not.toContain('一键开启');
  });

  it('非模块原因的不可用（如缺运行环境）不引导去点一键开启', () => {
    const reason = '需要运行环境（管理员开启运行环境并检测通过后才可用）';
    const admin = unavailableDetailText({ reason, canEdit: true, editHint: '', moduleBlocked: false });
    expect(admin).toContain(reason);
    expect(admin).not.toContain('一键开启');

    const member = unavailableDetailText({ reason, canEdit: false, editHint: '', moduleBlocked: false });
    expect(member).toContain(reason);
    expect(member).not.toContain('一键开启');
  });
});

describe('enableRequiredModules：只有可编辑者才调写接口，且只开缺的模块', () => {
  it('成员/只读 canEdit=false：不调 switchModule、不写 store、不刷新', async () => {
    const switchModule = vi.fn();
    const applyResult = vi.fn();
    const refreshCatalog = vi.fn();
    const ok = await enableRequiredModules({
      canEdit: false,
      isEnabled: () => false,
      switchModule,
      applyResult,
      refreshCatalog
    });
    expect(ok).toBe(false);
    expect(switchModule).not.toHaveBeenCalled();
    expect(applyResult).not.toHaveBeenCalled();
    expect(refreshCatalog).not.toHaveBeenCalled();
  });

  it('可编辑且画像/任务都关：逐个开关（保留其它已开模块），落地结果并刷新模块目录', async () => {
    const profileResult = {
      after: { profile: true, billing: true, risk: true, mission: false, file_security: true },
      changed: []
    };
    const missionResult = {
      after: { profile: true, billing: true, risk: true, mission: true, file_security: true },
      changed: []
    };
    const calls: string[] = [];
    const switchModule = vi.fn(async (payload: { moduleKey: string }) => {
      calls.push(`switch:${payload.moduleKey}`);
      return { data: payload.moduleKey === 'profile' ? profileResult : missionResult };
    });
    const applyResult = vi.fn((result: { after: Record<string, boolean> }) => {
      calls.push(`applyResult:${result.after.mission ? 'mission' : 'profile'}`);
    });
    const refreshCatalog = vi.fn(async () => {
      calls.push('refreshCatalog');
    });
    const ok = await enableRequiredModules({
      canEdit: true,
      isEnabled: () => false,
      switchModule,
      applyResult,
      refreshCatalog
    });
    expect(ok).toBe(true);
    expect(switchModule).toHaveBeenNthCalledWith(1, {
      moduleKey: 'profile',
      status: '0',
      reason: '开启技能与自动化模板依赖的业务模块',
      cascade: true
    });
    expect(switchModule).toHaveBeenNthCalledWith(2, {
      moduleKey: 'mission',
      status: '0',
      reason: '开启技能与自动化模板依赖的业务模块',
      cascade: true
    });
    expect(applyResult).toHaveBeenCalledWith(profileResult);
    expect(applyResult).toHaveBeenCalledWith(missionResult);
    expect(refreshCatalog).toHaveBeenCalledTimes(1);
    expect(calls).toEqual(['switch:profile', 'applyResult:profile', 'switch:mission', 'applyResult:mission', 'refreshCatalog']);
  });

  it('已开着的模块不重复调开关，只刷新目录', async () => {
    const switchModule = vi.fn();
    const applyResult = vi.fn();
    const refreshCatalog = vi.fn();
    const ok = await enableRequiredModules({
      canEdit: true,
      isEnabled: () => true,
      switchModule,
      applyResult,
      refreshCatalog
    });
    expect(ok).toBe(true);
    expect(switchModule).not.toHaveBeenCalled();
    expect(applyResult).not.toHaveBeenCalled();
    expect(refreshCatalog).toHaveBeenCalledTimes(1);
  });

  it('接口没返回 data 时抛错，不伪造成功', async () => {
    const applyResult = vi.fn();
    await expect(
      enableRequiredModules({
        canEdit: true,
        isEnabled: () => false,
        switchModule: async () => ({}),
        applyResult,
        refreshCatalog: async () => {}
      })
    ).rejects.toThrow();
    expect(applyResult).not.toHaveBeenCalled();
  });
});
