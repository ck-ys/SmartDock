/**
 * 接线守卫（2026-12-15 业务走向板 Q2 附 K-1）：
 * 企业后台「AI 模型与钥匙」厂商详情内联共用钥匙列表卡，头部钥匙汇总改成文字徽标，
 * 撤掉跳页签的「管理钥匙」按钮；模型新增/编辑弹窗里的管理钥匙入口保留不动。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const card = readFileSync(resolve(__dirname, 'ProviderKeysCard.vue'), 'utf8');
const panel = readFileSync(resolve(__dirname, '../agent/ModelSettingsPanel.vue'), 'utf8');

describe('厂商详情内联共用钥匙列表卡', () => {
  it('引入并挂载 ProviderKeysCard，租户/厂商取自当前厂商组，变化后走刷新回调', () => {
    expect(page).toContain("import ProviderKeysCard from './ProviderKeysCard.vue'");
    expect(page).toMatch(
      /<ProviderKeysCard\s+v-if="activeGroupKeysTenantId && activeGroup\.provider"\s+:tenant-id="activeGroupKeysTenantId"\s+:provider="activeGroup\.provider"\s+@changed="onProviderKeysChanged"\s*\/>/
    );
  });

  it('页面头部不再有跳页签的「管理钥匙」按钮，但模型弹窗里的管理钥匙入口保留', () => {
    expect(page).not.toContain('openAccessDialog(activeGroup.models[0])');
    expect(page).toContain('@click="openAccessDialog()"');
  });

  it('钥匙变化后刷新本租户本厂角标并重拉列表', () => {
    expect(page).toMatch(/async function onProviderKeysChanged\(\)[\s\S]{0,400}refreshKeyBadge\(tid, g\.provider\)/);
    expect(page).toMatch(/async function onProviderKeysChanged\(\)[\s\S]{0,400}await getList\(\)/);
  });
});

describe('厂商头部钥匙汇总与标题', () => {
  it('头部显示文字徽标：N 把钥匙 · M 启用 · 主钥匙 xxx', () => {
    expect(page).toContain('activeGroupKeySummary');
    expect(page).toContain('把钥匙');
    expect(page).toContain('主钥匙');
    expect(page).not.toContain('{{ activeKeyBadge.text }}');
  });

  it('删掉了错误的「全厂一个账户，模型卡不再逐个显示」', () => {
    expect(page).not.toContain('全厂一个账户，模型卡不再逐个显示');
    expect(page).not.toContain('同厂模型共用同一账户');
  });

  it('页面标题统一成「AI 模型与钥匙」', () => {
    expect(page).toContain('title="AI 模型与钥匙"');
    expect(page).not.toContain('title="AI 模型配置"');
  });

  it('租户取法：同厂跨租户优先当前登录租户，否则取首个模型租户，取不到时兜底当前租户且空租户不渲染', () => {
    expect(page).toMatch(/const activeGroupKeysTenantId = computed\(\(\) => \{[\s\S]{0,600}myTenantId\.value[\s\S]{0,300}tenants\.includes\(mine\) \? mine : tenants\[0\]/);
    expect(page).toMatch(/<ProviderKeysCard\s+v-if="activeGroupKeysTenantId && activeGroup\.provider"/);
  });
});

describe('Q2 共用钥匙卡与模型设置面板守卫', () => {
  it('最后一把启用的钥匙前端提前拦住停用与删除并给出人话原因', () => {
    expect(card).toContain('isLastEnabled(row)');
    expect(card).toContain('最后一把启用的钥匙不能停用');
    expect(card).toContain('最后一把启用的钥匙不能删除');
    expect(card).toContain('ElMessage.warning');
    expect(card).toContain('canEdit');
    expect(card).toContain('canDelete');
  });

  it('模型设置面板复用共用钥匙卡与现有模型接口，保存/删除/启停都给出明确反馈', () => {
    expect(panel).toContain('ProviderKeysCard');
    expect(panel).toContain('probeAiModels');
    expect(panel).toContain('addAiConfig');
    expect(panel).toContain('updateAiConfig');
    expect(panel).toContain('delAiConfig');
    expect(panel).toContain('formatContextWindow');
    expect(panel).toContain('仅负责人');
    expect(panel).toContain('ElMessage.error');
  });

  it('钥匙列表加载加请求序号：旧租户/旧厂商的迟到响应不覆盖 keys，也不提前置 loading=false', () => {
    expect(card).toContain('let loadSeq = 0;');
    const loadFn = card.slice(card.indexOf('async function load()'), card.indexOf('async function onToggle'));
    expect(loadFn).toContain('const seq = ++loadSeq;');
    expect(loadFn).toContain('if (seq !== loadSeq) return;');
    expect(loadFn).toContain('if (seq === loadSeq) loading.value = false;');
  });
});
