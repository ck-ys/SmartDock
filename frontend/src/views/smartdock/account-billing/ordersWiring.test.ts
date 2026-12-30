/**
 * 接线守卫（Q4-1 商业化 P0）：
 * 充值订单页「申请（金额 + 凭证号）→ 确认入账」拆成 add/confirm 两个接口；
 * confirm 按钮按 smartdock:payment-order:confirm 显隐并带二次确认；
 * 自托管默认隐藏套餐/直充入口；旧钱包订单页跳新页。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8');
const ordersTab = read('components/OrdersTab.vue');
const overview = read('components/OverviewTab.vue');
const oldOrders = read('../wallet-payment-order/index.vue');
const creditPage = read('../ai-credit/index.vue');
const api = read('../../../api/smartdock/wallet-payment-order/index.ts');

describe('充值订单页签 · add / confirm 接线', () => {
  it('用 addWalletPaymentOrder 提交申请，不再用旧 create 即时入账', () => {
    expect(ordersTab).toContain('addWalletPaymentOrder');
    expect(ordersTab).not.toContain('createWalletPaymentOrder');
    expect(ordersTab).toContain('buildOrderApplyPayload(');
    expect(api).toContain('addWalletPaymentOrder');
    expect(api).not.toContain('createWalletPaymentOrder');
  });
  it('凭证号字段必填 + 人话校验，历史订单可展示凭证号', () => {
    expect(ordersTab).toContain('voucherNo');
    expect(ordersTab).toContain('validateVoucherNo');
    expect(ordersTab).toContain('凭证号');
    expect(ordersTab).toContain('备注');
  });
  it('确认入账按钮按 smartdock:payment-order:confirm 显隐，点击前二次确认', () => {
    expect(ordersTab).toContain("v-hasPermi=\"['smartdock:payment-order:confirm']\"");
    expect(ordersTab).toContain('onConfirm');
    expect(ordersTab).toMatch(/async \(row: WalletPaymentOrderVO\) => \{[\s\S]{0,500}\$modal\.confirm\([\s\S]{0,260}confirmWalletPaymentOrder\(row\.orderId\)/);
    expect(ordersTab).toContain('confirmWalletPaymentOrder(row.orderId)');
  });
  it('当前页越界时夹回末页再读，避免空态与总数并存', () => {
    expect(ordersTab).toContain('const lastPage = Math.max(1, Math.ceil(total.value / (queryParams.pageSize || 10)));');
    expect(ordersTab).toMatch(/queryParams\.pageNum > lastPage[\s\S]{0,120}queryParams\.pageNum = lastPage/);
  });
  it('关闭按钮仍按 smartdock:payment-order:close 显隐', () => {
    expect(ordersTab).toContain("v-hasPermi=\"['smartdock:payment-order:close']\"");
  });
  it('申请入口文案不再叫直充，空态不再引导去账户总览直接点充值', () => {
    expect(ordersTab).toContain('申请充值');
    expect(ordersTab).not.toContain('在「账户总览」页签直接点「充值」');
  });
  it('申请充值弹窗改从钱包下拉选择，沿用现有钱包数据，不再手填钱包 ID', () => {
    expect(ordersTab).toContain('listTenantWallet');
    expect(ordersTab).toContain('walletOptionLabel');
    expect(ordersTab).toMatch(/<el-form-item label="钱包" prop="walletId">[\s\S]{0,320}<el-select/);
    expect(ordersTab).not.toContain('目标钱包ID（数字，可直接粘贴）');
    expect(ordersTab).not.toContain('placeholder="目标钱包ID');
  });
  it('钱包下拉加载全部分页并在失败时给出重试入口，不把失败静默成空列表', () => {
    expect(ordersTab).toContain('walletError');
    expect(ordersTab).toContain('钱包列表暂时读不到');
    expect(ordersTab).not.toContain('listTenantWallet({ pageNum: 1, pageSize: 100 })');
    expect(ordersTab).toMatch(/for \(let pageNum = 1; pageNum <= 1000; pageNum\+\+\)[\s\S]{0,260}listTenantWallet\(\{ pageNum, pageSize: WALLET_PAGE_SIZE \}\)/);
  });
  it('0 条订单不出 4 张 0 指标卡（指标由 buildOrderMetrics 产出）', () => {
    expect(ordersTab).toContain('buildOrderMetrics(');
    expect(ordersTab).not.toContain("label: '订单总数'");
  });
});

describe('账户总览 · 直充/购买入口可见性', () => {
  it('直充按钮保留 smartdock:wallet:recharge 权限门，并受自托管商用入口开关控制', () => {
    expect(overview).toContain("v-hasPermi=\"['smartdock:wallet:recharge']\"");
    expect(overview).toContain('showCommercial');
    expect(overview).toContain('canShowCommercialEntry');
    expect(overview).toContain("import { canShowCommercialEntry } from '@/utils/commercialEntry'");
  });
  it('没有直充权限但有订单权限时给出「申请充值」入口，跳订单页签', () => {
    expect(overview).toContain('permOrders');
    expect(overview).toContain("checkPermi(['smartdock:payment-order:list'])");
    expect(overview).toContain('申请充值');
    expect(overview).toMatch(/router\.push\(\{ path: '\/tenant\/account-billing', query: \{ tab: 'orders' \} \}\)/);
  });
  it('套餐购买入口自托管默认隐藏', () => {
    expect(overview).toMatch(/v-if="showCommercial"[^>]*@click="goCredit"/);
  });
});

describe('积分套餐页与旧钱包订单页', () => {
  it('套餐与加油包购买/续费/升档/加油包按钮按权限与在售状态控制（按板 Q5-1，不再受自托管商用开关隐藏）', () => {
    expect(creditPage).not.toContain('canShowCommercialEntry');
    expect(creditPage).not.toContain('showCommercial');
    expect(creditPage).toContain("v-hasPermi=\"['smartdock:aicredit:subscribe']\"");
    expect(creditPage).toMatch(/v-hasPermi="\['smartdock:aicredit:subscribe'\]"[\s\S]{0,300}openBuyDialog\(p, 'buy'\)/);
    expect(creditPage).toContain('v-if="canUpgrade(p)"');
    expect(creditPage).toContain('v-if="canGoRecharge"');
  });
  it('旧钱包订单页仍可达时跳转新页签', () => {
    expect(oldOrders).toContain("path: '/tenant/account-billing'");
    expect(oldOrders).toContain("tab: 'orders'");
  });
});
