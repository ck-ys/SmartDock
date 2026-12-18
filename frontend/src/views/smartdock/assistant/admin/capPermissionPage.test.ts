import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');
const CAPS_INDEX = fs.readFileSync(path.resolve(HERE, '../caps/index.vue'), 'utf8');
const SKILL_LIBRARY = fs.readFileSync(path.resolve(HERE, '../caps/SkillLibrary.vue'), 'utf8');

/**
 * 能力权限页简化（Q8-1 / Q19-1）+ 额度页 Q21-1 的源码接线守卫。
 * 纯函数规则见 capGate.test.ts / quotaPolicy.test.ts；这里钉页面确实接上了新三档、
 * 删掉了旧矩阵语义，并且单人额度控件已下线、旧矛盾文案已清除。
 */
describe('能力权限页：三档开关替代旧矩阵（Q8-1 / Q19-1）', () => {
  it('旧多档语义与角色视图已删除', () => {
    for (const gone of [
      'LEVEL_LABEL',
      'POLICIES',
      'capOptionsFor',
      'capLevelOptions',
      'CAP_LENS',
      'capLensDim',
      'capLens',
      '按角色看',
      '一键推荐',
      'capPolicy',
      'applyPreset',
      'presetOpen',
      'capOpenGate',
      'capLensName'
    ]) {
      expect(SRC, `页面仍残留旧矩阵标识 ${gone}`).not.toContain(gone);
    }
  });

  it('管理页与能力中心/技能库 0 处出现禁词：发布人及以上 / 本租户覆盖 / 实际可调用', () => {
    const files: Array<[string, string]> = [
      ['admin/index.vue', SRC],
      ['caps/index.vue', CAPS_INDEX],
      ['caps/SkillLibrary.vue', SKILL_LIBRARY]
    ];
    for (const [name, content] of files) {
      for (const word of ['发布人及以上', '本租户覆盖', '实际可调用']) {
        expect(content, `${name} 仍出现禁词 ${word}`).not.toContain(word);
      }
    }
  });

  it('技能页角色文案走同一套三档人话标签（成员可用 / 发布人可用 / 仅管理员）', () => {
    expect(CAPS_INDEX).toContain('skillRoleLabel(');
    expect(SKILL_LIBRARY).toContain('skillRoleLabel(');
    expect(CAPS_INDEX).not.toContain("'成员及以上'");
    expect(SKILL_LIBRARY).not.toContain("'成员及以上'");
  });

  it('每行三档开关使用 capGate 纯函数，高危默认仅管理员', () => {
    expect(SRC).toContain("from './capGate'");
    expect(SRC).toContain('CAP_TIER_OPTIONS');
    expect(SRC).toContain('CAP_TIER_LABEL');
    expect(SRC).toContain('capTierOf(');
    expect(SRC).toContain('setCapTier(');
    expect(SRC).toContain('buildCapGatePayload(');
    expect(SRC).toContain('CAP_HARD_LINE_NOTE');
    expect(SRC).toContain('role="radiogroup"');
  });

  it('保留风险徽标与调用记录入口', () => {
    expect(SRC).toContain('class="risk-badge"');
    expect(SRC).toContain('RISK_LABEL');
    expect(SRC).toContain('调用记录');
  });
});

describe('额度页：个人上限控件下线，文案改 Q21-1（admin/index.vue）', () => {
  it('单人额度覆盖控件与弹窗已移除', () => {
    for (const gone of [
      'quotaLimitsDialog',
      'openQuotaLimits',
      'onSaveQuotaLimits',
      'updateAssistantQuotaLimits',
      '设置单人额度上限',
      '每日回合上限',
      '每日积分上限'
    ]) {
      expect(SRC, `单人上限控件仍残留：${gone}`).not.toContain(gone);
    }
  });

  it('旧矛盾文案已清除', () => {
    expect(SRC).not.toContain('每人每天最多花多少积分');
    expect(SRC).not.toContain('先看租户默认，再给个别用户设单人上限');
    expect(SRC).not.toContain('个别人设单人上限');
  });

  it('接入 Q21-1 文案：计费关闭 / 安全刹车 / 无限', () => {
    expect(SRC).toContain('QUOTA_POLICY_COPY');
    expect(SRC).toContain('billingOff');
    expect(SRC).toContain('safetyBrake');
    expect(SRC).toContain('unlimited');
  });
});
