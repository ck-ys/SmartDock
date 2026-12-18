import { describe, expect, it } from 'vitest';
import {
  CAP_HARD_LINE_NOTE,
  CAP_TIER_LABEL,
  CAP_TIER_OPTIONS,
  buildCapGatePayload,
  capTierLabel,
  capTierOf,
  defaultCapTier,
  isCapTier,
  setCapTier,
  type CapGateRowLike,
  type CapTier
} from './capGate';

/**
 * 能力权限简化（Q8-1 / Q19-1）：每行三档「成员可用 / 仅管理员 / 停用」。
 * 高危默认仅管理员；个人 / 团队·公司平台能力全开但不能越过租户「停用 / 仅管理员」硬底线。
 */
const row = (patch: Partial<CapGateRowLike> = {}): CapGateRowLike => ({
  toolNames: ['web_search'],
  builtinLevel: 0,
  riskLevel: 'low',
  locked: false,
  override: null,
  ...patch
});

describe('三档开关默认值与文案', () => {
  it('只有三档文字：成员可用 / 仅管理员 / 停用', () => {
    expect(CAP_TIER_OPTIONS.map((o) => o.key)).toEqual(['member', 'admin', 'off']);
    expect(CAP_TIER_OPTIONS.map((o) => o.label)).toEqual(['成员可用', '仅管理员', '停用']);
    expect(CAP_TIER_LABEL).toEqual({ member: '成员可用', admin: '仅管理员', off: '停用' });
    expect(capTierLabel('member')).toBe('成员可用');
    expect(capTierLabel('admin')).toBe('仅管理员');
    expect(capTierLabel('off')).toBe('停用');
  });

  it('高危默认仅管理员；低/中危默认成员可用；代码强制项固定仅管理员', () => {
    expect(defaultCapTier(row({ riskLevel: 'high' }))).toBe('admin');
    expect(defaultCapTier(row({ riskLevel: 'mid' }))).toBe('member');
    expect(defaultCapTier(row({ riskLevel: 'low' }))).toBe('member');
    expect(defaultCapTier(row({ riskLevel: 'low', locked: true }))).toBe('admin');
    expect(defaultCapTier(row({ riskLevel: 'mid', builtinLevel: 2 }))).toBe('admin');
  });

  it('isCapTier 只认三档', () => {
    expect(isCapTier('member')).toBe(true);
    expect(isCapTier('admin')).toBe(true);
    expect(isCapTier('off')).toBe(true);
    expect(isCapTier('publisher')).toBe(false);
    expect(isCapTier('')).toBe(false);
    expect(isCapTier(null)).toBe(false);
  });

  it('硬底线文案写清个人/团队·公司全开不越过租户停用/仅管理员', () => {
    expect(CAP_HARD_LINE_NOTE).toContain('个人 / 团队·公司');
    expect(CAP_HARD_LINE_NOTE).toContain('平台内置能力全开');
    expect(CAP_HARD_LINE_NOTE).toContain('不能越过租户「停用 / 仅管理员」硬底线');
    expect(CAP_HARD_LINE_NOTE).toContain('业务工具仍由角色菜单权限控制');
    expect(CAP_HARD_LINE_NOTE).toContain('关闭模块仍不可用');
  });
});

describe('草稿与保存口径', () => {
  it('capTierOf 有覆盖读覆盖，没有覆盖读默认（高危默认仅管理员）', () => {
    const high = row({ toolNames: ['exec'], riskLevel: 'high' });
    expect(capTierOf(high, {})).toBe('admin');
    expect(capTierOf(high, { exec: 'member' })).toBe('member');
    expect(capTierOf(high, { exec: 'off' })).toBe('off');
    expect(capTierOf(row({ riskLevel: 'low' }), {})).toBe('member');
  });

  it('setCapTier 不改原草稿；选回默认会删覆盖键，多工具名共进退', () => {
    const r = row({ toolNames: ['a', 'b'], riskLevel: 'low' });
    const draft: Record<string, string> = {};
    const next = setCapTier(draft, r, 'admin');
    expect(draft).toEqual({});
    expect(next).toEqual({ a: 'admin', b: 'admin' });
    expect(setCapTier(next, r, 'member')).toEqual({});
    const high = row({ toolNames: ['h'], riskLevel: 'high' });
    expect(setCapTier({}, high, 'member')).toEqual({ h: 'member' });
    expect(setCapTier({ h: 'member' }, high, 'admin')).toEqual({});
  });

  it('buildCapGatePayload：高危默认仅管理员显式落库；锁定项不发；差异项按草稿写', () => {
    const rows: CapGateRowLike[] = [
      row({ toolNames: ['low'], riskLevel: 'low' }),
      row({ toolNames: ['high'], riskLevel: 'high' }),
      row({ toolNames: ['locked'], riskLevel: 'low', locked: true }),
      row({ toolNames: ['skill:x'], riskLevel: 'mid' })
    ];
    const payload = buildCapGatePayload(rows, { 'skill:x': 'off', high: 'member' });
    expect(payload).toEqual({ high: 'member', 'skill:x': 'off' });
    const untouched = buildCapGatePayload(rows, {});
    expect(untouched).toEqual({ high: 'admin' });
  });
});
