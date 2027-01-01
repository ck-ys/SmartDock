/**
 * Q4.24 积分定价页去掉开发备注 + Q8.7 「余额兜底」改名（与服务规则页「余额兜底策略」区分）。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.24 积分定价页开发备注清零', () => {
  it('不再出现本批只展示 / 分母是 0 / 基准模型是免费档', () => {
    expect(page).not.toContain('本批只展示');
    expect(page).not.toContain('不改扣费');
    expect(page).not.toContain('分母是 0');
    expect(page).not.toContain('基准模型是免费档');
  });
});

describe('Q8.7 积分页余额兜底改名', () => {
  it('积分页不再使用「余额兜底」，改称「自动扣余额」', () => {
    expect(page).not.toContain('余额兜底');
    expect(page).toContain('自动扣余额');
  });
});

describe('2026-12-31 定价优化批 D04 / D13 / Q1 / Q4 客户页文案', () => {
  it('D04 折扣按「折 + 百分比」双写，不再把百分比当折数', () => {
    expect(page).not.toContain('91 折');
    expect(page).toContain('${zhe} 折（${percent}%）');
  });

  it('D13 用户可见旧称清零：每周一 0 点 / 积分套餐 / 自动切换为钱包', () => {
    expect(page).not.toContain('每周一');
    expect(page).not.toContain('积分套餐');
    expect(page).not.toContain('自动切换为钱包');
  });

  it('到期提示按实际开关和购买权限展示，额度用尽单独说明', () => {
    expect(page).toContain('{{ expiredAlertText(fallbackEnabled, canSubscribe) }}');
    expect(page).toContain('{{ expiredHeroHint(fallbackEnabled, canSubscribe) }}');
    expect(page).not.toContain('请自行开启「自动扣余额」');
    expect(page).toContain('quotaExhaustedHint');
    expect(page).toContain('这是额度用完，不是套餐到期');
    // 接线守卫：函数必须真的渲染到页面上，不能只定义不接线
    expect(page).toContain('const quotaHint = computed(');
    expect(page).toContain('sub-quota-hint');
    expect(page).toContain('{{ quotaHint }}');
    expect(page).not.toContain('自动切换为钱包按量计费');
  });

  it('Q4 加油包 12 个月有效期：过期失效、冻结恢复未过期部分、周额度每 7 天清零', () => {
    for (const token of ['自购买起 12 个月有效', '过期未用失效', '恢复未过期部分', '套餐周额度每 7 天清零']) {
      expect(page).toContain(token);
    }
    expect(page).not.toContain('积分不过期');
    expect(page).not.toContain('到期冻结');
  });
});
