import { describe, expect, it } from 'vitest';
import type { ModuleKey } from '@/api/smartdock/module';
import { IC } from '@/components/Assistant/icons';
import { MODULE_LABELS, MODULE_META, MODULE_ORDER, moduleMetaOf, subtitleFor } from './moduleMeta';

const KEYS: ModuleKey[] = ['profile', 'billing', 'risk', 'mission', 'file_security'];

describe('moduleMeta', () => {
  it('五个 key 齐全且顺序固定', () => {
    expect(MODULE_ORDER).toEqual(KEYS);
    expect(Object.keys(MODULE_META).sort()).toEqual([...KEYS].sort());
  });

  it('每条 meta 的 key / 展示名 / 图标 / 数字都合法', () => {
    for (const key of KEYS) {
      const meta = MODULE_META[key];
      expect(meta.moduleKey).toBe(key);
      expect(meta.label).toBe(MODULE_LABELS[key]);
      expect(meta.label.length).toBeGreaterThan(0);
      expect(meta.shortLabel.length).toBeGreaterThan(0);
      expect(meta.navLabel.length).toBeGreaterThan(0);
      expect(IC[meta.icon], `${key} 的图标 ${meta.icon} 不在 icons.ts 里`).toBeTruthy();
      for (const field of ['pages', 'tools', 'scheduledJobs', 'tables'] as const) {
        expect(Number.isInteger(meta[field]), `${key}.${field} 必须是整数`).toBe(true);
        expect(meta[field]).toBeGreaterThanOrEqual(0);
      }
      expect(meta.summary.length).toBeGreaterThan(0);
      expect(meta.closeDesc.length).toBeGreaterThan(0);
      expect(meta.retention).toContain('关闭不删表');
    }
  });

  it('可选集成不写进硬依赖，也不指向自己', () => {
    for (const key of KEYS) {
      const meta = MODULE_META[key];
      for (const opt of meta.optionalIntegrations) {
        expect(opt.moduleKey).not.toBe(key);
        expect(meta.dependsOn).not.toContain(opt.moduleKey);
        expect(opt.effect.length).toBeGreaterThan(0);
      }
    }
  });

  it('硬依赖只有两条：任务→画像、文件安全→风控', () => {
    expect(MODULE_META.profile.dependsOn).toEqual([]);
    expect(MODULE_META.billing.dependsOn).toEqual([]);
    expect(MODULE_META.risk.dependsOn).toEqual([]);
    expect(MODULE_META.mission.dependsOn).toEqual(['profile']);
    expect(MODULE_META.file_security.dependsOn).toEqual(['risk']);
  });

  it('副标题默认口径与已打开口径只换第一个词', () => {
    for (const key of KEYS) {
      const meta = MODULE_META[key];
      expect(meta.subtitle.startsWith('默认关闭')).toBe(true);
      expect(subtitleFor(meta, false)).toBe(meta.subtitle);
      expect(subtitleFor(meta, true).startsWith('已打开')).toBe(true);
      expect(subtitleFor(meta, true).slice(3)).toBe(meta.subtitle.slice(4));
    }
  });

  it('关闭全部弹框的小标签按拍板值：风控没有标签，文件安全带审查闸提醒', () => {
    expect(MODULE_META.profile.closeNote).toBe('保留期清理暂停');
    expect(MODULE_META.billing.closeNote).toBe('用量照记·计费暂停');
    expect(MODULE_META.risk.closeNote).toBe('');
    expect(MODULE_META.mission.closeNote).toBe('硬依赖画像');
    expect(MODULE_META.file_security.closeNote).toContain('审查闸');
  });

  it('能力数字是回源核对过的实数（2026-12-14），副标题里的数字与字段一致', () => {
    // 来源见 moduleMeta.ts 文件头：页面 = 基线里带本模块标签的页面菜单数（测试库与正式库两边一致，共 24）；
    // 工具 = BizToolProvider 声明数；定时任务 = 随模块跳过的 @Scheduled；表 = 表归属清单。
    // 调研期的「画像 5 页 / 风控 8 页 / 任务 5 页」是旧口径，已更正。改了业务页面 / 表归属要连这组数一起改。
    const expected = {
      profile: { pages: 7, tools: 10, scheduledJobs: 5, tables: 34 },
      billing: { pages: 5, tools: 0, scheduledJobs: 3, tables: 9 },
      risk: { pages: 7, tools: 0, scheduledJobs: 0, tables: 8 },
      mission: { pages: 4, tools: 4, scheduledJobs: 0, tables: 7 },
      file_security: { pages: 1, tools: 0, scheduledJobs: 0, tables: 3 }
    };
    let allPages = 0;
    for (const key of KEYS) {
      const meta = MODULE_META[key];
      const want = expected[key];
      expect({ pages: meta.pages, tools: meta.tools, scheduledJobs: meta.scheduledJobs, tables: meta.tables }, key).toEqual(want);
      // 计费的写法是「9 张业务表」，其余是「N 张表」：只比数字
      expect(meta.subtitle.match(/(\d+) 张(?:业务)?表/)?.[1], key).toBe(String(want.tables));
      expect(meta.subtitle.match(/(\d+) 个页面/)?.[1], key).toBe(String(want.pages));
      allPages += want.pages;
    }
    expect(allPages).toBe(24);
    expect(MODULE_META.billing.retention).toContain('8 张 AI 基础设施表');
  });

  it('moduleMetaOf 对未知 key / 空值返回 null', () => {
    expect(moduleMetaOf('profile')?.label).toBe('用户画像与分析');
    expect(moduleMetaOf('nope')).toBeNull();
    expect(moduleMetaOf(null)).toBeNull();
    expect(moduleMetaOf(undefined)).toBeNull();
  });
});
