/**
 * 接线守卫（平台转向 STEP 3）：没接入模型时，工作台进门页要换成引导、不给空输入框。
 * 读源码钉住：工作区积木有 noModel 开关且真的收起输入框；进门页读状态、按状态换内容。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
const workspace = readFileSync(resolve(__dirname, '../../../components/Assistant/AssistantWorkspace.vue'), 'utf8');
const guide = readFileSync(resolve(__dirname, 'NoModelGuide.vue'), 'utf8');

describe('工作区积木的 noModel 开关', () => {
  it('声明了 prop', () => {
    expect(workspace).toContain('noModel?: boolean');
  });
  it('输入框的显示条件带上了它（没模型就不出现空输入框）', () => {
    expect(workspace).toMatch(/<composer\s+v-show="!props\.noModel && !askCard/);
  });
});

describe('工作台进门页按模型状态换内容', () => {
  it('读 /assistant/status 并用 modelGateOf 归类', () => {
    expect(page).toContain('getAssistantStatus(');
    expect(page).toContain('modelGateOf(');
  });
  it('/assistant/status 用全仓统一的 unwrap 解包（R 包装与裸 payload 都认，形状变化不静默退化为 unknown）', () => {
    expect(page).toContain('unwrap<{ enabled?: boolean; modelConfigured?: boolean | null }>(await getAssistantStatus())');
  });
  it('「去接入模型」按模型写权限判，不再按部署形态 owner / 左栏管理组猜', () => {
    expect(page).toContain('canConfigureModels(userStore.permissions)');
    expect(page).not.toContain("visibleManage(mode, ctx).includes('models')");
    expect(page).not.toContain('useDeploymentStore');
  });
  it('noModel 传给工作区积木', () => {
    expect(page).toContain(':no-model="noModel"');
  });
  it('没模型：标题区换成引导，技能条不渲染', () => {
    expect(page).toContain('<NoModelGuide');
    expect(page).toMatch(/<div v-if="!noModel" class="ag-dcol">/);
  });
});

describe('会话页（打开着旧会话）没接入模型', () => {
  it('工作区积木在输入框的原位留一个说明槽：只在「没模型 + 不是空态」时渲染', () => {
    expect(workspace).toMatch(/<div v-if="props\.noModel && !agEmpty" class="no-model-host">\s*<slot name="no-model" \/>\s*<\/div>/);
  });
  it('进门页往这个槽里放紧凑版引导', () => {
    expect(page).toMatch(/<template #no-model>[\s\S]{0,400}<NoModelGuide v-if="noModel" compact/);
  });
  it('引导组件有紧凑形态：一句说明 + 同一组按钮，不画三步大卡', () => {
    expect(guide).toContain('compact?: boolean');
    expect(guide).toMatch(/<div v-if="compact" class="nmg-compact" role="status">/);
    expect(guide).toContain('NO_MODEL_THREAD_SUB');
    expect(guide).toMatch(/<div v-else class="nmg">/);
  });
});
