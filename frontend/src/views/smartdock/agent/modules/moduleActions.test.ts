import fs from 'node:fs';
import path from 'node:path';
import { describe, expect, it } from 'vitest';
import type { ModuleKey, ModuleRestorePoint, ModuleVo } from '@/api/smartdock/module';
import {
  MODULE_DEFAULT_DESC,
  breakerOff,
  buildCascadeCloseDialog,
  buildCascadeOpenDialog,
  buildCloseAllDialog,
  buildMinimalDialog,
  buildRestoreDialog,
  canViewAudit,
  canGoUseModule,
  hasReachableRoute,
  closeOrder,
  defaultReason,
  degradedBy,
  extraBadges,
  openOrder,
  REASON_QUICK_CLOSE,
  REASON_QUICK_OPEN,
  requestText,
  statusBadge
} from './moduleActions';
import { MODULE_ORDER } from '@/api/smartdock/module/moduleMeta';

const KEYS: ModuleKey[] = ['profile', 'billing', 'risk', 'mission', 'file_security'];

function makeModule(key: ModuleKey, enabled: boolean, over: Partial<ModuleVo> = {}): ModuleVo {
  return {
    moduleKey: key,
    label: key,
    description: '',
    enabled,
    dependsOn: key === 'mission' ? ['profile'] : key === 'file_security' ? ['risk'] : [],
    dependents: key === 'profile' ? ['mission'] : key === 'risk' ? ['file_security'] : [],
    optionalIntegrations: [],
    entryPath: `/biz/${key}`,
    canDisable: !enabled,
    disableBlockedBy: [],
    ...over
  };
}

function catalogOf(modules: ModuleVo[]) {
  return { modules };
}

function allOpen(): ModuleVo[] {
  return KEYS.map((key) => makeModule(key, true));
}

describe('moduleActions 排序', () => {
  it('closeOrder 先下游后上游；openOrder 反过来', () => {
    const keys: ModuleKey[] = ['profile', 'mission', 'file_security'];
    expect(closeOrder(keys)).toEqual(['file_security', 'mission', 'profile']);
    expect(openOrder(keys)).toEqual(['profile', 'mission', 'file_security']);
    expect(closeOrder(['billing', 'risk'])).toEqual(['risk', 'billing']);
    expect(openOrder(['billing', 'risk'])).toEqual(['billing', 'risk']);
  });
});

describe('buildCloseAllDialog', () => {
  it('全开：五个按依赖倒序列出，确认关闭 5 个', () => {
    const dlg = buildCloseAllDialog(catalogOf(allOpen()));
    expect(dlg.title).toBe('关闭全部业务？');
    expect(dlg.items.map((it) => it.key)).toEqual(['file_security', 'mission', 'risk', 'billing', 'profile']);
    expect(dlg.items[0].note).toBe('先关：审查闸仍生效');
    expect(dlg.items[1].note).toBe('硬依赖画像');
    expect(dlg.items[2].note).toBe('');
    expect(dlg.items[3].note).toBe('用量照记·计费暂停');
    expect(dlg.items[4].note).toBe('保留期清理暂停');
    expect(dlg.confirmText).toBe('确认关闭 5 个');
    expect(dlg.message).toContain('不删表、不删授权');
  });

  it('只开计费：只列出计费一个', () => {
    const modules = KEYS.map((key) => makeModule(key, key === 'billing'));
    const dlg = buildCloseAllDialog(catalogOf(modules));
    expect(dlg.items.map((it) => it.key)).toEqual(['billing']);
    expect(dlg.confirmText).toBe('确认关闭 1 个');
  });

  it('0/5 没有可关的模块：空列表、确认关闭 0 个（页面按钮此时禁用）', () => {
    const modules = KEYS.map((key) => makeModule(key, false));
    const dlg = buildCloseAllDialog(catalogOf(modules));
    expect(dlg.items).toEqual([]);
    expect(dlg.confirmText).toBe('确认关闭 0 个');
  });
});

describe('buildCascadeCloseDialog', () => {
  it('关画像时把开着的任务一起列出，下游在前', () => {
    const modules = allOpen();
    const profile = modules.find((m) => m.moduleKey === 'profile')!;
    profile.disableBlockedBy = ['mission'];
    const dlg = buildCascadeCloseDialog(profile, catalogOf(modules));
    expect(dlg.title).toBe('关闭「用户画像与分析」？这些依赖它的模块会一起关');
    expect(dlg.items.map((it) => it.key)).toEqual(['mission', 'profile']);
    expect(dlg.confirmText).toBe('连带关闭（2 个）');
  });
});

describe('buildCascadeOpenDialog', () => {
  it('只开计费时打开任务，先补画像', () => {
    const modules = KEYS.map((key) => makeModule(key, key === 'billing'));
    const mission = modules.find((m) => m.moduleKey === 'mission')!;
    const dlg = buildCascadeOpenDialog(mission, catalogOf(modules));
    expect(dlg.title).toBe('打开「任务中心」要先打开「用户画像与分析」');
    expect(dlg.items).toEqual([{ key: 'profile', label: '用户画像与分析', note: '硬依赖，必须先开' }]);
    expect(dlg.confirmText).toBe('连带打开（1 个）');
  });
});

describe('buildRestoreDialog', () => {
  const restorePoint: ModuleRestorePoint = {
    batchId: 'b1',
    closedAt: '2026-12-14 10:00:00',
    modules: ['profile', 'risk', 'mission', 'file_security']
  };

  it('4 个恢复项按上游→下游编号，计费灰项放最后且不恢复', () => {
    const dlg = buildRestoreDialog(restorePoint);
    expect(dlg.title).toBe('恢复上次组合');
    expect(dlg.items.map((it) => it.key)).toEqual(['profile', 'risk', 'mission', 'file_security', 'billing']);
    expect(dlg.items.slice(0, 4).map((it) => it.note)).toEqual(['先开 · 任务依赖它', '文件安全依赖它', '硬依赖画像', '硬依赖风控']);
    expect(dlg.items[4]).toEqual({ key: 'billing', label: '账户与账单', note: '上次未开，不恢复', muted: true });
    expect(dlg.confirmText).toBe('恢复这 4 个');
    expect(dlg.message).toBe('恢复后菜单立即出现；计费当时没开，不会替你多开。数据与授权都保留。');
  });

  it('只关过计费：恢复 1 个，其余都是灰项', () => {
    const dlg = buildRestoreDialog({ batchId: 'b2', closedAt: '2026-12-14 11:00:00', modules: ['billing'] });
    expect(dlg.items[0].key).toBe('billing');
    expect(dlg.items[0].muted).toBeUndefined();
    expect(dlg.items.filter((it) => it.muted)).toHaveLength(4);
    expect(dlg.confirmText).toBe('恢复这 1 个');
    expect(dlg.message).toBe('恢复后菜单立即出现；画像、风控、任务、文件安全当时没开，不会替你多开。数据与授权都保留。');
  });
});

describe('buildMinimalDialog', () => {
  it('文案写死只开画像 + 任务', () => {
    const dlg = buildMinimalDialog();
    expect(dlg.message).toBe('套用后只开「画像」「任务」，其余全部关闭。');
    expect(dlg.items.map((it) => it.key)).toEqual(['profile', 'mission']);
    expect(dlg.confirmText).toBe('套用最小可用');
  });
});

describe('原因与状态文案', () => {
  it('默认原因与快捷键短语都在 2–64 字之间', () => {
    const open = defaultReason(true, '任务中心');
    const close = defaultReason(false, '任务中心');
    expect(open).toBe('需要使用这个模块');
    expect(close).toBe('暂时不用这个模块');
    for (const text of [open, close, ...REASON_QUICK_OPEN, ...REASON_QUICK_CLOSE]) {
      expect(text.length).toBeGreaterThanOrEqual(2);
      expect(text.length).toBeLessThanOrEqual(64);
    }
    expect(REASON_QUICK_OPEN).toHaveLength(3);
    expect(REASON_QUICK_CLOSE).toHaveLength(3);
  });

  it('状态徽标三种：已开启 / 已关闭 / 管理页关 · 审查开', () => {
    expect(statusBadge(makeModule('mission', true))).toBe('已开启');
    expect(statusBadge(makeModule('mission', false))).toBe('已关闭');
    expect(statusBadge(makeModule('file_security', false))).toBe('管理页关 · 审查开');
    expect(statusBadge(makeModule('file_security', true))).toBe('已开启');
  });

  it('申请话术带模块短名与申请意图', () => {
    const text = requestText('任务');
    expect(text).toContain('申请打开');
    expect(text).toContain('「任务」');
  });

  it('MODULE_ORDER 与排序函数口径一致', () => {
    expect(openOrder(MODULE_ORDER)).toEqual(['profile', 'billing', 'risk', 'mission', 'file_security']);
    expect(closeOrder(MODULE_ORDER)).toEqual(['file_security', 'mission', 'risk', 'billing', 'profile']);
  });
});

describe('降级与部署级熔断徽标（后端随目录下发 optionalIntegrations / breakers）', () => {
  /** 照后端注册表：画像 → 任务、计费 → 任务、风控 → 画像、文件安全 → 任务 */
  function withIntegrations(modules: ModuleVo[]): ModuleVo[] {
    const optional: Record<string, ModuleKey[]> = {
      profile: ['mission'],
      billing: ['mission'],
      risk: ['profile'],
      file_security: ['mission']
    };
    return modules.map((m) => ({ ...m, optionalIntegrations: optional[m.moduleKey] ?? [] }));
  }

  it('画像开着、任务关着：画像算「降级」，列出缺的是谁', () => {
    const modules = withIntegrations(KEYS.map((key) => makeModule(key, key === 'profile')));
    const profile = modules.find((m) => m.moduleKey === 'profile')!;

    expect(degradedBy(profile, catalogOf(modules))).toEqual(['mission']);
    expect(extraBadges(profile, catalogOf(modules))).toEqual([
      {
        text: '降级',
        tone: 'warn',
        title: '与「任务中心」的可选集成暂时不可用（对方关着）；打开后自动恢复'
      }
    ]);
  });

  it('对方也开着就不算降级；关着的模块不挂降级徽标', () => {
    const modules = withIntegrations(KEYS.map((key) => makeModule(key, key === 'profile' || key === 'mission')));
    const profile = modules.find((m) => m.moduleKey === 'profile')!;
    expect(degradedBy(profile, catalogOf(modules))).toEqual([]);
    expect(extraBadges(profile, catalogOf(modules))).toEqual([]);

    const onlyProfile = withIntegrations(KEYS.map((key) => makeModule(key, key === 'profile')));
    const billing = onlyProfile.find((m) => m.moduleKey === 'billing')!;
    expect(degradedBy(billing, catalogOf(onlyProfile)), '关着的模块照样能算出缺谁').toEqual(['mission']);
    expect(extraBadges(billing, catalogOf(onlyProfile)), '但关着的模块不挂「降级」').toEqual([]);
  });

  it('后端没下发可选集成（老版本后端）：按没有处理', () => {
    const profile = makeModule('profile', true);
    delete profile.optionalIntegrations;
    expect(extraBadges(profile, catalogOf([profile]))).toEqual([]);
    expect(extraBadges(null, null)).toEqual([]);
  });

  it('熔断项有关着的：挂「部署级熔断」并点名是哪几项', () => {
    const risk = makeModule('risk', true, {
      breakers: [
        { itemKey: 'eventCollectionEnabled', label: '事件采集', on: false },
        { itemKey: 'autoActionEnabled', label: '自动处置', on: true }
      ]
    });

    expect(breakerOff(risk).map((b) => b.itemKey)).toEqual(['eventCollectionEnabled']);
    expect(extraBadges(risk, catalogOf(withIntegrations(allOpen())))).toEqual([
      {
        text: '部署级熔断',
        tone: 'warn',
        title: '运维停了：事件采集。模块开着，但这几项功能不生效'
      }
    ]);
  });

  it('熔断项全开着不挂徽标；降级和熔断可以同时出现，降级在前', () => {
    const fine = makeModule('risk', true, { breakers: [{ itemKey: 'a', label: '甲', on: true }] });
    expect(extraBadges(fine, catalogOf(withIntegrations(allOpen())))).toEqual([]);

    const modules = withIntegrations(KEYS.map((key) => makeModule(key, key === 'risk')));
    const risk = { ...modules.find((m) => m.moduleKey === 'risk')!, breakers: [{ itemKey: 'a', label: '甲', on: false }] };
    expect(extraBadges(risk, catalogOf(modules)).map((b) => b.text)).toEqual(['降级', '部署级熔断']);
  });
});

describe('canViewAudit 开关记录入口', () => {
  it('后端两个条件都查：能改开关 且 带权限点', () => {
    expect(canViewAudit({ canEdit: true, hasEditPermission: true })).toBe(true);
    expect(canViewAudit({ canEdit: false, hasEditPermission: true }), '带权限点但不是 owner / 平台管理员：后端会拒').toBe(false);
    expect(canViewAudit({ canEdit: true, hasEditPermission: false }), '是 owner 但角色没带权限点：后端也会拒').toBe(false);
    expect(canViewAudit({ canEdit: false, hasEditPermission: false })).toBe(false);
    expect(canViewAudit(null)).toBe(false);
    expect(canViewAudit(undefined)).toBe(false);
  });
});

describe('Q1.1 去使用按钮按当前账号可达路由收放', () => {
  const adminRoutes = [
    { path: '/insight', children: [{ path: '/insight/profile' }] },
    { path: '/smartdock/audit' }
  ];
  const memberRoutes = [{ path: '/smartdock/todo' }];

  it('hasReachableRoute 识别嵌套相对/绝对子路由与精确路径，不靠 matched 猜测', () => {
    const nested = [{ path: '/insight', children: [{ path: 'profile' }] }];
    expect(hasReachableRoute(nested, '/insight/profile')).toBe(true);
    expect(hasReachableRoute(nested, '/insight/profile-detail')).toBe(false);
    expect(hasReachableRoute([], '/insight/profile')).toBe(false);
  });

  it('成员 5 个入口均不可达：全部不渲染「去使用」；管理员可达时正常显示', () => {
    const entries = [
      '/insight/profile',
      '/tenant/account-billing',
      '/risk/dashboard',
      '/smartdock/mission',
      '/risk/file-review'
    ];
    const paths = [...entries.map((path) => ({ path })), { path: '/smartdock/mission' }];
    expect(entries.filter((p) => hasReachableRoute(memberRoutes, p))).toEqual([]);
    for (const entryPath of entries) {
      const m = { ...makeModule('profile', true), entryPath };
      expect(canGoUseModule(m, memberRoutes)).toBe(false);
      expect(canGoUseModule(m, paths)).toBe(true);
    }
  });

  it('模块关闭或入口为空时一律不显示「去使用」；源码模板确实接了 canUse', () => {
    const m = makeModule('profile', false, { entryPath: '/insight/profile' });
    expect(canGoUseModule(m, adminRoutes)).toBe(false);
    expect(canGoUseModule(makeModule('profile', true, { entryPath: '' }), adminRoutes)).toBe(false);
    const vue = fs.readFileSync(path.join(__dirname, 'index.vue'), 'utf8');
    expect(vue).toMatch(/<button v-if="canUse\(m\)"[^>]*>去使用<\/button>/);
  });
});

describe('Q5.12 业务模块默认态表述与真实行为一致', () => {
  it('新装默认全关、老库升级按原有授权开启；不再写「默认全关」一刀切或「老库默认全开」', async () => {
    expect(MODULE_DEFAULT_DESC).toContain('新装默认全关');
    expect(MODULE_DEFAULT_DESC).toContain('老库升级');
    expect(MODULE_DEFAULT_DESC).not.toContain('默认全部开着');
    const { START_GUIDE_STEPS } = await import('../startGuide');
    expect(START_GUIDE_STEPS[0].desc).toContain('新装默认全关');
    expect(START_GUIDE_STEPS[0].desc).not.toContain('默认全关，随时可再关');
    const vue = fs.readFileSync(path.join(__dirname, 'index.vue'), 'utf8');
    expect(vue).toContain('MODULE_DEFAULT_DESC');
    expect(vue).not.toContain('老库升级后默认全部开着');
  });
});
