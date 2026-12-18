import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  formatContextWindow,
  pickInitialProvider,
  providerConfigured,
  splitProviderGroups,
  useTypeText
} from './modelSettings';

describe('模型设置纯函数', () => {
  it('厂商分两组：CUSTOM 归自定义供应商，其余归预置厂商，顺序不变', () => {
    const presets = [
      { provider: 'DEEPSEEK', providerName: 'DeepSeek', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
      { provider: 'ANTHROPIC', providerName: 'Anthropic', baseUrl: '', modelName: '', apiFormat: 'ANTHROPIC_MESSAGES' },
      { provider: 'CUSTOM', providerName: '自定义', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' }
    ] as any;
    const g = splitProviderGroups(presets);
    expect(g.builtin.map((p) => p.provider)).toEqual(['DEEPSEEK', 'ANTHROPIC']);
    expect(g.custom.map((p) => p.provider)).toEqual(['CUSTOM']);
  });

  it('上下文窗口格式化：0/空=未设置，K/M 档可读', () => {
    expect(formatContextWindow(null)).toBe('未设置上下文');
    expect(formatContextWindow(0)).toBe('未设置上下文');
    expect(formatContextWindow(8192)).toBe('8K 上下文');
    expect(formatContextWindow(128000)).toBe('128K 上下文');
    expect(formatContextWindow(1000000)).toBe('1M 上下文');
  });

  it('已接入判据：启用钥匙数 > 0 或模型行带接入/掩码', () => {
    expect(providerConfigured('DEEPSEEK', [], { DEEPSEEK: 1 })).toBe(true);
    expect(providerConfigured('DEEPSEEK', [], { DEEPSEEK: 0 })).toBe(false);
    expect(providerConfigured('DEEPSEEK', [{ provider: 'DEEPSEEK', accessConfigured: true } as any])).toBe(true);
    expect(providerConfigured('DEEPSEEK', [{ provider: 'DEEPSEEK', apiKey: '****' } as any])).toBe(true);
    expect(providerConfigured('DEEPSEEK', [{ provider: 'QWEN', accessConfigured: true } as any])).toBe(false);
  });

  it('初始选中：优先已有模型的厂商，再 DEEPSEEK，再第一家', () => {
    const presets = [{ provider: 'QWEN' }, { provider: 'DEEPSEEK' }] as any[];
    expect(pickInitialProvider(presets, [{ provider: 'QWEN' } as any])).toBe('QWEN');
    expect(pickInitialProvider(presets, [])).toBe('DEEPSEEK');
    expect(pickInitialProvider([{ provider: 'QWEN' }] as any[], [])).toBe('QWEN');
  });

  it('使用类型标签：CHAT=AI 调用，EMBEDDING=向量化', () => {
    expect(useTypeText('CHAT')).toBe('AI 调用');
    expect(useTypeText('EMBEDDING')).toBe('向量化');
    expect(useTypeText(undefined)).toBe('AI 调用');
  });
});

describe('模型设置接线（Q2-1 / K-1）', () => {
  const root = resolve(__dirname, '..');
  const settings = readFileSync(resolve(__dirname, 'settings.vue'), 'utf8');
  const panel = readFileSync(resolve(__dirname, 'ModelSettingsPanel.vue'), 'utf8');
  const card = readFileSync(resolve(root, 'ai-config/ProviderKeysCard.vue'), 'utf8');
  const workbench = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
  const composer = readFileSync(resolve(root, '../../components/Assistant/Composer.vue'), 'utf8');

  it('设置壳新增「模型设置」节并挂载同一面板', () => {
    expect(settings).toContain("type SectionKey = 'general' | 'model' | 'appearance' | 'memory' | 'security' | 'tenant'");
    // 2026-12-17（设置与作用域板 Q7）：面板跟设置页解析后的实际租户走——平台管理员 = 选中租户镜像，不再直接读 userStore.tenantId
    expect(settings).toContain('<ModelSettingsPanel :tenant-id="identity.tenantId" />');
    expect(settings).toContain('data-set-row="model-settings"');
  });

  it('面板复用共用钥匙列表卡与现有 /ai-config 接口', () => {
    expect(panel).toContain("import ProviderKeysCard from '@/views/smartdock/ai-config/ProviderKeysCard.vue'");
    expect(panel).toContain('<ProviderKeysCard');
    expect(panel).toContain('probeAiModels');
    expect(card).toContain('listAiProviderAccessKeys');
  });

  it('工作台缺模型与「管理模型」都回企业后台 /tenant/ai-config（设置页只留个人设置）', () => {
    expect(workbench).toContain("void router.push('/tenant/ai-config')");
    expect(workbench).not.toContain("void router.push('/agent/settings?s=model')");
    expect(composer).toContain("void router.push('/tenant/ai-config')");
    expect(composer).not.toContain("void router.push('/agent/settings?s=model')");
  });

  it('普通成员只读、写操作按 api 权限提前禁用；Solo/Shared 非 owner 一律禁用', () => {
    expect(card).toContain("const ownerGate = computed(() => deployStore.mode === 'org' || deployStore.vo?.owner === true)");
    expect(card).toMatch(/const canEdit = computed\([\s\S]{0,160}ownerGate\.value[\s\S]{0,160}smartdock:ai:edit/);
    expect(card).toMatch(/const canDelete = computed\([\s\S]{0,160}ownerGate\.value[\s\S]{0,160}smartdock:ai:remove/);
    expect(panel).toContain("if (!ownerGate.value) return false;");
    expect(panel).toContain("p.includes('smartdock:ai:add') || p.includes('smartdock:ai:edit')");
  });

  it('切换租户（tenantId 变化）重新初始化模型面板，请求代数丢弃旧租户的迟到响应', () => {
    expect(panel).toContain('let initSeq = 0;');
    expect(panel).toContain('let modelsSeq = 0;');
    expect(panel).toMatch(/watch\(\s*\(\) => props\.tenantId,\s*\(\) => \{/);
    expect(panel).toMatch(/async function loadModels\(\) \{[\s\S]{0,260}const my = \+\+modelsSeq;[\s\S]{0,500}if \(my !== modelsSeq\) return;/);
    expect(panel).toMatch(/finally \{\s*if \(my === modelsSeq\) modelsLoading\.value = false;\s*\}/);
    expect(panel).toMatch(/async function init\(\) \{[\s\S]{0,200}const my = \+\+initSeq;[\s\S]{0,700}if \(my !== initSeq\) return;/);
    expect(panel).toMatch(/finally \{\s*if \(my === initSeq\) loading\.value = false;\s*\}/);
  });
});
