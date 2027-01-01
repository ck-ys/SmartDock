import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import request from '@/utils/request';
import { updateAiConfig } from './index';
import type { AiConfigForm } from './types';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));

const settings: AiConfigForm = {
  configId: '2138630000000000999', tenantId: 'sample', provider: 'ZHIPU', modelName: 'glm-5.3',
  baseUrl: 'https://example.invalid', apiKey: '****', enabled: '0', useType: 'CHAT', apiFormat: 'CHAT_COMPLETIONS',
  contextWindow: 64000, maxTokens: 4096, clearMaxTokens: false, temperature: 0.7, timeoutSeconds: 45, balanceQueryEnabled: '0'
};
const prices: AiConfigForm = {
  billingMode: 'FIXED_PER_CALL', unitPricePerCall: 0, serviceFeeRate: 5, creditMultiplier: 1,
  creditPricingMode: 'FREE', creditInputPerMillion: 0, creditCachedInputPerMillion: 0, creditOutputPerMillion: 0, creditPerCall: null
};

describe('模型设置与手动定价', () => {
  beforeEach(() => vi.clearAllMocks());

  it.each([{ enabled: '1' as const }, { contextWindow: 128000, clearMaxTokens: true }])('设置操作 %o 不带回价格', async (changes) => {
    const row = { ...settings, ...prices, ...changes };
    await updateAiConfig(row, 'settings');
    expect(request).toHaveBeenCalledWith({ url: '/ai-config/edit', method: 'post', data: { ...settings, ...changes } });
    expect(row).toMatchObject(prices);
  });

  it('编辑自动免费模型时只改超时、思考档或备注，不提交价格', async () => {
    const original = { ...settings, ...prices };
    const changes = { timeoutSeconds: 90, reasoningEffort: 'high', remark: '演示' };
    await updateAiConfig({ ...original, ...changes }, original);
    expect(request).toHaveBeenCalledWith({ url: '/ai-config/edit', method: 'post', data: { ...settings, ...changes } });
  });

  it.each([
    [{ unitPricePerCall: '0.0100', serviceFeeRate: '0.00' }, { unitPricePerCall: 0.01, serviceFeeRate: 0 }],
    [{ creditPricingMode: 'TOKEN', creditInputPerMillion: '333.000000' }, { creditPricingMode: 'TOKEN', creditInputPerMillion: 333 }],
    [{ creditPricingMode: 'PER_CALL', creditPerCall: '1.2500' }, { creditPricingMode: 'PER_CALL', creditPerCall: 1.25 }]
  ] as const)('接口返回小数字符串 %o，数字框回填等值数字时只保存设置', async (wire, fields) => {
    // Jackson 把 BigDecimal 序列化为字符串，表单类型描述的是控件回填后的值。
    const original = { ...settings, ...prices, ...wire } as unknown as AiConfigForm;
    await updateAiConfig({ ...original, ...fields, timeoutSeconds: 90 }, original);
    expect(request).toHaveBeenCalledWith({ url: '/ai-config/edit', method: 'post', data: { ...settings, timeoutSeconds: 90 } });
  });

  it.each([{ creditCachedInputPerMillion: null }, { creditPerCall: 0 }, { unitPricePerCall: 0.0001 }])(
    '清空零价、将空值改为零或改动小数 %o 都是手动改价', async (changes) => {
      const original = { ...settings, ...prices };
      const edited = { ...original, ...changes };
      await updateAiConfig(edited, original);
      expect(request).toHaveBeenCalledWith(expect.objectContaining({ data: edited }));
    }
  );

  it.each([{ creditPricingMode: 'TOKEN' as const, creditInputPerMillion: 900 }, { creditPricingMode: '' as const }, { serviceFeeRate: 6 }])(
    '编辑中改动价格 %o 或清空积分价时提交完整价格', async (changes) => {
      const original = { ...settings, ...prices };
      const edited = { ...original, ...changes };
      await updateAiConfig(edited, original);
      expect(request).toHaveBeenCalledWith(expect.objectContaining({ data: edited }));
    }
  );

  it('明确手工保存免费时仍提交定价字段', async () => {
    await updateAiConfig({ ...settings, ...prices });
    expect(request).toHaveBeenCalledWith(expect.objectContaining({ data: { ...settings, ...prices } }));
  });

  it('后台启停、工作台启停和工作台编辑均按设置提交', () => {
    const source = (path: string) => readFileSync(resolve(__dirname, '../../../views/smartdock', path), 'utf8');
    const calls = (path: string) => source(path).match(/await updateAiConfig\([^;]*?,\s*'settings'\s*\)/g) ?? [];
    expect(calls('ai-config/index.vue')).toHaveLength(1);
    expect(calls('agent/ModelSettingsPanel.vue')).toHaveLength(2);
  });
});
