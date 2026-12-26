/**
 * 2026-12-26 拍板 Q2-1 / Q3-1 纯函数测试：
 * 厂商并集（0 模型有钥匙仍保留）、钥匙状态统一口径、删除模型确认文案。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  buildDeleteModelsConfirm,
  buildDeleteModelsSuccessToast,
  buildVendorGroups,
  formatKeyCountSummary,
  formatKeysSummary,
  isKeyBalanceZero,
  keyBalanceHint,
  keyBalanceLabel,
  keyProbeDetail,
  keyProbeLabel,
  mapInBatches,
  mergeKeyResults,
  resolveKeyTenants,
  summarizeKeyProbes,
  vendorNavMetaText
} from './aiConfigPure';
import type { AiConfigVO, AiProviderAccessVO } from '@/api/smartdock/ai/types';

describe('钥匙并集的租户范围与结果合并（Q3-1 回修）', () => {
  it('resolveKeyTenants：带租户筛选只拉这一家；否则 = 我的租户 ∪ 租户清单 ∪ 当前页模型的租户', () => {
    expect(resolveKeyTenants({ queryTenant: ' 200000 ', myTenant: '000000', tenantOptionIds: ['100000'], modelTenantIds: ['200000'] })).toEqual(['200000']);
    expect(
      resolveKeyTenants({ queryTenant: '', myTenant: '000000', tenantOptionIds: ['100000', '200000'], modelTenantIds: ['300000', '100000', ''] })
    ).toEqual(['000000', '100000', '200000', '300000']);
    // 租户清单拿不到（没权限 / 请求失败）：至少不丢我的租户和当前页模型的租户
    expect(resolveKeyTenants({ queryTenant: '', myTenant: '', tenantOptionIds: [], modelTenantIds: ['100000', '100000'] })).toEqual(['100000']);
  });

  it('mergeKeyResults：全部失败 = 取不到；部分失败 = 先用取到的并标记偏少', () => {
    const rows = [{ id: 1 }] as unknown as AiProviderAccessVO[];
    expect(mergeKeyResults([])).toEqual({ rowsByTenant: {}, allFailed: false, partialFailed: false });
    expect(
      mergeKeyResults([
        { tid: 'a', ok: false, rows: [] },
        { tid: 'b', ok: false, rows: [] }
      ])
    ).toEqual({ rowsByTenant: {}, allFailed: true, partialFailed: false });
    expect(
      mergeKeyResults([
        { tid: 'a', ok: true, rows },
        { tid: 'b', ok: false, rows: [] },
        { tid: 'c', ok: true, rows: [] }
      ])
    ).toEqual({ rowsByTenant: { a: rows, c: [] }, allFailed: false, partialFailed: true });
    expect(mergeKeyResults([{ tid: 'a', ok: true, rows }])).toEqual({
      rowsByTenant: { a: rows },
      allFailed: false,
      partialFailed: false
    });
  });

  it('mapInBatches：同一时刻最多 limit 个在飞，结果顺序与输入一致', async () => {
    let inFlight = 0;
    let peak = 0;
    const out = await mapInBatches([1, 2, 3, 4, 5, 6, 7], 3, async (n) => {
      inFlight += 1;
      peak = Math.max(peak, inFlight);
      await new Promise((r) => setTimeout(r, 5));
      inFlight -= 1;
      return n * 10;
    });
    expect(out).toEqual([10, 20, 30, 40, 50, 60, 70]);
    expect(peak).toBe(3);
    expect(await mapInBatches([], 3, async (n) => n)).toEqual([]);
  });

  it('组件接线：巡检提示读 patrolHealth.value；钥匙并集按 resolveKeyTenants 拉并区分全部失败 / 部分失败；不留只写不读的勾选状态', () => {
    const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
    expect(page).toContain('patrolHealth.value[row.configId]');
    expect(page).not.toMatch(/[^.]\bpatrolHealth\[/);
    expect(page).toContain('resolveKeyTenants(');
    expect(page).toContain('mergeKeyResults(');
    expect(page).toContain('accessKeysError.value = merged.allFailed;');
    expect(page).toContain('accessKeysPartial.value = merged.partialFailed;');
    expect(page).toContain('loadKeyRowsForDeleteConfirm');
    expect(page).not.toContain('single.value = ');
  });
});

function model(partial: Partial<AiConfigVO>): AiConfigVO {
  return {
    configId: partial.configId ?? Math.random().toString(),
    tenantId: 't1',
    provider: 'OPENAI',
    baseUrl: 'https://api.example.com',
    modelName: 'gpt-test',
    ...partial
  } as AiConfigVO;
}

function key(partial: Partial<AiProviderAccessVO>): AiProviderAccessVO {
  return {
    id: partial.id ?? Math.random().toString(),
    tenantId: 't1',
    provider: 'OPENAI',
    baseUrl: 'https://api.example.com',
    ...partial
  } as AiProviderAccessVO;
}

describe('Q3-1 厂商并集', () => {
  it('有模型的厂商 ∪ 有钥匙的厂商：0 模型有钥匙的厂商保留，没模型也没钥匙的不显示', () => {
    const groups = buildVendorGroups(
      [
        model({ provider: 'OPENAI', modelName: 'gpt-4o', tenantId: 't1' }),
        model({ provider: 'OPENAI', modelName: 'gpt-4o-mini', tenantId: 't1' })
      ],
      {
        t1: [
          key({ provider: 'OPENAI', tenantId: 't1' }),
          key({ provider: 'MAGPIE', tenantId: 't1', apiKeyMask: 'sk-magp****632' })
        ]
      }
    );
    expect(groups.map((g) => g.provider)).toEqual(['OPENAI', 'MAGPIE']);
    expect(groups.find((g) => g.provider === 'OPENAI')?.models).toHaveLength(2);
    expect(vendorNavMetaText(groups.find((g) => g.provider === 'OPENAI')!)).toBe('2 个模型 · 1 把钥匙');

    const magpie = groups.find((g) => g.provider === 'MAGPIE')!;
    expect(magpie.models).toHaveLength(0);
    expect(magpie.keyCount).toBe(1);
    expect(magpie.hasKeys).toBe(true);
    expect(magpie.accessConfigured).toBe(true);
    expect(magpie.tenants).toEqual(['t1']);
    expect(vendorNavMetaText(magpie)).toBe('0 个模型 · 1 把钥匙');
  });

  it('多租户钥匙都并入同一厂商组，租户清单取模型与钥匙并集', () => {
    const groups = buildVendorGroups(
      [model({ provider: 'MAGPIE', tenantId: 't1' })],
      {
        t1: [key({ provider: 'MAGPIE', tenantId: 't1' })],
        t2: [key({ provider: 'MAGPIE', tenantId: 't2', enabled: '0' }), key({ provider: 'DEEPSEEK', tenantId: 't2' })]
      }
    );
    const magpie = groups.find((g) => g.provider === 'MAGPIE')!;
    expect(magpie.keyCount).toBe(2);
    expect(magpie.enabledKeyCount).toBe(1);
    expect(magpie.tenants).toEqual(['t1', 't2']);
    expect(groups.map((g) => g.provider)).toEqual(['MAGPIE', 'DEEPSEEK']);
  });

  it('筛选租户/厂商时只纳入对应范围；无模型无钥匙的厂商不显示', () => {
    const access = {
      t1: [key({ provider: 'MAGPIE', tenantId: 't1' }), key({ provider: 'OPENAI', tenantId: 't1' })],
      t2: [key({ provider: 'MAGPIE', tenantId: 't2' })]
    };
    const byProvider = buildVendorGroups([model({ provider: 'OPENAI' })], access, { providerFilter: 'OPENAI' });
    expect(byProvider.map((g) => g.provider)).toEqual(['OPENAI']);
    expect(byProvider[0].keyCount).toBe(1);

    const byTenant = buildVendorGroups([], access, { tenantFilter: 't2' });
    expect(byTenant.map((g) => g.provider)).toEqual(['MAGPIE']);
    expect(byTenant[0].keyCount).toBe(1);
    expect(byTenant[0].models).toHaveLength(0);
  });

  it('钥匙接口失败/未取到时降级为按模型显厂商，不分裂出假厂商', () => {
    const groups = buildVendorGroups([model({ provider: 'OPENAI', accessConfigured: true })], {});
    expect(groups).toHaveLength(1);
    expect(groups[0].provider).toBe('OPENAI');
    expect(groups[0].keyCount).toBe(0);
    expect(groups[0].accessConfigured).toBe(true);
    expect(vendorNavMetaText(groups[0])).toBe('1 个模型');
  });
});

describe('Q2-1 钥匙状态统一口径', () => {
  it('未探测不冒充正常：显示「还没探测过」，余额为空显示「—」', () => {
    const k = key({ balanceStatus: null, balanceAmount: null });
    expect(keyProbeLabel(k)).toBe('还没探测过');
    expect(keyProbeDetail(k)).toBe('还没探测过');
    expect(keyBalanceLabel(k)).toBe('—');
    expect(keyBalanceHint(k)).toBe('暂无数据');
    expect(isKeyBalanceZero(k)).toBe(false);
    const summary = summarizeKeyProbes([k]);
    expect(summary.text).not.toContain('探测正常');
    expect(summary.text).toContain('还没探测过');
    expect(summary.tone).toBe('muted');
  });

  it('只有实际 OK 才显示「探测正常」，余额空值为「—」', () => {
    const ok = key({ balanceStatus: 'OK', balanceAmount: null });
    expect(keyProbeLabel(ok)).toBe('探测正常');
    expect(keyBalanceLabel(ok)).toBe('—');
    expect(summarizeKeyProbes([ok])).toMatchObject({ text: '探测正常', tone: 'pos' });
  });

  it('失败显示失败且可重试；余额为旧值也提示可重试；百分比余额按百分比显示', () => {
    const failed = key({ balanceStatus: 'FAILED', balanceAmount: 12.5, balanceCheckedAt: '2026-12-26 08:30:00' });
    expect(keyProbeLabel(failed)).toBe('探测失败，可重试');
    expect(keyProbeDetail(failed)).toBe('探测失败，可重试 · 12-26 08:30');
    expect(keyBalanceLabel(failed)).toBe('CNY 12.50');
    expect(keyBalanceHint(failed)).toContain('可重试');
    expect(summarizeKeyProbes([failed])).toMatchObject({ text: '探测失败 1 把（可重试）', tone: 'neg' });

    const pct = key({ balanceStatus: 'OK', balanceAmount: 80, balanceCurrency: '%' });
    expect(keyBalanceLabel(pct)).toBe('剩余 80.0%');
  });

  it('厂商不支持查余额显示「暂不支持查余额」且余额「—」', () => {
    const unsupported = key({ balanceStatus: 'UNSUPPORTED', balanceAmount: 0 });
    expect(keyProbeLabel(unsupported)).toBe('暂不支持查余额');
    expect(keyProbeDetail(unsupported)).toBe('暂不支持查余额');
    expect(keyBalanceLabel(unsupported)).toBe('—');
    expect(isKeyBalanceZero(unsupported)).toBe(false);
    expect(summarizeKeyProbes([unsupported]).text).toContain('暂不支持查余额');
  });

  it('混合状态汇总逐项写清，不笼统说探测正常', () => {
    const summary = summarizeKeyProbes([
      key({ balanceStatus: 'OK' }),
      key({ balanceStatus: null })
    ]);
    expect(summary.text).toContain('探测正常 1 把');
    expect(summary.text).toContain('还没探测过 1 把');
    expect(summary.tone).toBe('muted');
  });

  it('钥匙管理摘要用同一口径：未探测不显示探测正常，失败写失败可重试', () => {
    const untested = formatKeysSummary([key({ balanceStatus: null, label: '主号', primary: true })], {
      error: false,
      allTenantsScope: true
    });
    expect(untested).toContain('主钥匙：主号');
    expect(untested).toContain('还没探测过');
    expect(untested).not.toContain('探测正常');

    const failed = formatKeysSummary([key({ balanceStatus: 'FAILED' })], { error: false, allTenantsScope: false });
    expect(failed).toContain('探测失败 1 把（可重试）');
    expect(failed).not.toContain('探测正常');

    expect(formatKeysSummary([], { error: true, allTenantsScope: false })).toBe('钥匙列表暂时取不到');
    expect(formatKeysSummary([], { error: false, allTenantsScope: false })).toBe('还没有钥匙');
  });

  it('钥匙数摘要格式统一', () => {
    expect(formatKeyCountSummary([])).toBe('还没有钥匙');
    expect(formatKeyCountSummary([key({ enabled: '1' }), key({ enabled: '0' })])).toBe('2 把钥匙 · 1 启用');
  });
});

describe('Q3-1 删除模型确认文案', () => {
  const providerName = (p: string) => (p === 'MAGPIE' ? 'Magpie' : p);

  it('删最后一个模型且还有钥匙：只删模型，厂商和 N 把钥匙保留；成功提示写清保留数量', () => {
    const result = buildDeleteModelsConfirm({
      targets: [{ configId: '2130539914990841900', modelName: 'auto/hy4flash-free', provider: 'MAGPIE' }],
      providerName,
      totalModelsByProvider: { MAGPIE: 1 },
      keyCountByProvider: { MAGPIE: 1 }
    });
    expect(result.text).toContain('auto/hy4flash-free');
    expect(result.text).toContain('Magpie');
    expect(result.text).not.toContain('2130539914990841900');
    expect(result.text).toContain('只删除模型，厂商和 1 把钥匙会保留');
    expect(result.text).toContain('删除后不可恢复');
    expect(result.lines[0]).toContain('将删除模型「auto/hy4flash-free」');
    expect(result.retainedKeys).toEqual([{ provider: 'MAGPIE', providerName: 'Magpie', keyCount: 1 }]);
    expect(buildDeleteModelsSuccessToast(result, 1)).toBe('已删除模型 · 厂商和 1 把钥匙已保留');
  });

  it('删最后一个模型且无钥匙：提示厂商会从左侧列表移除', () => {
    const result = buildDeleteModelsConfirm({
      targets: [{ configId: 1, modelName: 'only-model', provider: 'OPENAI' }],
      providerName,
      totalModelsByProvider: { OPENAI: 1 },
      keyCountByProvider: { OPENAI: 0 }
    });
    expect(result.text).toContain('不再有模型和钥匙，会从左侧厂商列表移除');
    expect(result.retainedKeys).toEqual([]);
    expect(buildDeleteModelsSuccessToast(result, 1)).toContain('已从列表移除');
  });

  it('钥匙接口取不到时不冒称「没有钥匙」：删除最后一个模型只写本次不动钥匙', () => {
    const result = buildDeleteModelsConfirm({
      targets: [{ configId: 1, modelName: 'only-model', provider: 'OPENAI' }],
      providerName,
      totalModelsByProvider: { OPENAI: 1 },
      keyCountByProvider: {},
      keysUnknown: true
    });
    expect(result.text).toContain('本次只删除模型，不会动任何钥匙');
    expect(result.text).not.toContain('不再有模型和钥匙');
    expect(result.retainedKeys).toEqual([]);
    expect(result.lastProviders).toEqual([]);
    expect(buildDeleteModelsSuccessToast(result, 1)).toBe('已删除模型');
  });

  it('删非最后一个模型：写明还剩几个；默认模型写出回退后果', () => {
    const result = buildDeleteModelsConfirm({
      targets: [{ configId: 2, modelName: 'gpt-4o', provider: 'OPENAI', isDefault: '1' }],
      providerName,
      totalModelsByProvider: { OPENAI: 3 },
      keyCountByProvider: { OPENAI: 2 }
    });
    expect(result.text).toContain('「OPENAI」删除后还剩 2 个模型');
    expect(result.text).toContain('默认模型（★）');
    expect(result.hasDefault).toBe(true);
    expect(buildDeleteModelsSuccessToast(result, 1)).toContain('已删除默认模型（★）');
  });

  it('批量删除列出名称并在最后一个时写清保留；名称过长截断并写数量', () => {
    const targets = Array.from({ length: 8 }, (_, i) => ({
      configId: i + 1,
      modelName: `model-${i + 1}`,
      provider: 'MAGPIE'
    }));
    const result = buildDeleteModelsConfirm({
      targets,
      providerName,
      totalModelsByProvider: { MAGPIE: 8 },
      keyCountByProvider: { MAGPIE: 2 }
    });
    expect(result.title).toBe('删除 8 个模型');
    expect(result.text).toContain('将删除 8 个模型：model-1（Magpie）');
    expect(result.text).toContain('等 8 个');
    expect(result.text).toContain('「Magpie」的最后一个模型也会被删掉：只删除模型，厂商和 2 把钥匙会保留');
    expect(buildDeleteModelsSuccessToast(result, 8)).toBe('已删除 8 个模型 · 厂商和 2 把钥匙已保留');
  });
});
