/**
 * Q4.20 价格目录租户/币种/口径 + Q4.21 联网搜索说明 + Q5.11 非 CNY 模型状态。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { currencyLabel, isSettlementCurrency, priceStatusMeta, priceTenantLabel } from './priceCatalog';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.20 价格目录租户与币种', () => {
  it('CNY 显示人民币，其他币种显示可读名', () => {
    expect(currencyLabel('CNY')).toBe('人民币');
    expect(currencyLabel('cny')).toBe('人民币');
    expect(currencyLabel('USD')).toBe('美元');
    expect(currencyLabel('')).toBe('人民币');
    expect(currencyLabel('EUR')).toBe('EUR');
  });

  it('租户列不再裸 000000：优先名称+编号，其次当前租户/平台默认', () => {
    expect(priceTenantLabel('000000', '演示单位', '000000')).toBe('演示单位（000000）');
    expect(priceTenantLabel('000000', '', '000000')).toBe('当前租户（000000）');
    expect(priceTenantLabel('000000', '', '979000')).toBe('平台默认（000000）');
    expect(priceTenantLabel('979000', '', '979000')).toBe('当前租户（979000）');
    expect(priceTenantLabel('979000', '', '000000')).toBe('979000');
    expect(priceTenantLabel('', '', '000000')).toBe('—');
  });
});

describe('Q5.11 非 CNY 模型不参与结算', () => {
  it('只有人民币（含缺省）参与结算；USD 等币种状态显示不参与结算', () => {
    expect(isSettlementCurrency('CNY')).toBe(true);
    expect(isSettlementCurrency('')).toBe(true);
    expect(isSettlementCurrency('USD')).toBe(false);
    expect(priceStatusMeta({ currency: 'USD', enabled: '1' })).toEqual({ label: '不参与结算', tone: 'muted' });
    expect(priceStatusMeta({ currency: 'CNY', enabled: '1' })).toEqual({ label: '启用', tone: 'pos' });
    expect(priceStatusMeta({ currency: 'CNY', enabled: '0' })).toEqual({ label: '停用', tone: 'muted' });
  });
});

describe('Q4.20 / Q4.21 价格目录与联网搜索接线', () => {
  it('租户 / 币种 / 状态走纯函数，去掉开发口径与接口路径', () => {
    expect(page).toContain('priceTenantLabel(');
    expect(page).toContain('currencyLabel(row.currency)');
    expect(page).toContain('priceStatusMeta(row)');
    expect(page).not.toContain('币种非 CNY 的模型会被全系统统一拒用');
    expect(page).not.toContain('余额走官方');
    expect(page).not.toContain('GET /v1/fund/remaining');
  });
});
