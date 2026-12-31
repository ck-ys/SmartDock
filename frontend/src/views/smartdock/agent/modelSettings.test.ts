import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  buildProviderNav,
  canTestAiConnection,
  failedHealthResultsByConfigId,
  filterProviderNav,
  formatContextWindow,
  healthResultView,
  mapHealthResultsByConfigId,
  pickInitialProvider,
  providerConfigured,
  resolveFilteredActiveProvider,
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

describe('WS-11 厂商列表排序、已接入标注与自定义合并', () => {
  const presets = [
    { provider: 'DEEPSEEK', providerName: 'DeepSeek', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
    { provider: 'QWEN', providerName: '通义千问', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
    { provider: 'OPENAI', providerName: 'OpenAI', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
    { provider: 'CUSTOM', providerName: '自定义', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
    { provider: 'CUSTOM2', providerName: '自定义', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' }
  ] as any;

  it('已接入的排在同组前面并标 configured；未接入排后；组内保持原顺序', () => {
    const nav = buildProviderNav(presets, (p) => p === 'QWEN' || p === 'CUSTOM2');
    expect(nav.builtin.map((p) => p.provider)).toEqual(['QWEN', 'DEEPSEEK', 'OPENAI']);
    expect(nav.builtin.map((p) => p.configured)).toEqual([true, false, false]);
    expect(nav.custom).toHaveLength(1);
    expect(nav.custom[0].configured).toBe(true);
    expect(nav.custom[0].providerName).toBe('自定义');
  });

  it('两个同名「自定义」合并为一条并保留名称', () => {
    const nav = buildProviderNav(presets, () => false);
    expect(nav.custom).toHaveLength(1);
    expect(nav.custom[0].provider).toBe('CUSTOM');
    expect(nav.custom[0].providerName).toBe('自定义');
    const nav2 = buildProviderNav(
      [
        { provider: 'A', providerName: '自定义', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
        { provider: 'B', providerName: '自定义', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' }
      ] as any,
      () => false
    );
    expect(nav2.custom).toHaveLength(1);
    expect(nav2.custom[0].providerName).toBe('自定义');
  });

  it('面板接线：左栏与下拉用 buildProviderNav，厂商行只留单状态点（title/aria-label 已接入/未接入）', () => {
    const panelSource = readFileSync(resolve(__dirname, 'ModelSettingsPanel.vue'), 'utf8');
    expect(panelSource).toContain('buildProviderNav');
    expect(panelSource).toContain('navOptions');
    expect(panelSource).toMatch(/v-for="p in navOptions"/);
    expect(panelSource).toContain('已接入');
    expect(panelSource).toMatch(/v-for="p in filteredGroups\.builtin"[\s\S]{0,900}p\.configured/);
  });
});

describe('模型设置接线（Q2-1 / K-1）', () => {
  const root = resolve(__dirname, '..');
  const settings = readFileSync(resolve(__dirname, 'settings.vue'), 'utf8');
  const panel = readFileSync(resolve(__dirname, 'ModelSettingsPanel.vue'), 'utf8');
  const card = readFileSync(resolve(root, 'ai-config/ProviderKeysCard.vue'), 'utf8');
  const workbench = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');
  const composer = readFileSync(resolve(root, '../../components/Assistant/Composer.vue'), 'utf8');

  it('设置壳「模型设置」节对所有可进设置页用户直接挂载同一面板（Q4-1 恢复，不再给成员假占位）', () => {
    expect(settings).not.toContain('type SectionKey =');
    expect(settings).toContain('<ModelSettingsPanel :tenant-id="identity.tenantId" />');
    expect(settings).toContain('data-set-row="model-settings"');
    const modelStart = settings.indexOf(`<section v-else-if="section === 'model'"`);
    expect(modelStart).toBeGreaterThan(-1);
    const modelBlock = settings.slice(modelStart, settings.indexOf('</section>', modelStart));
    expect(modelBlock).not.toContain('v-if="canManageModels"');
    expect(modelBlock).not.toContain('由管理员管理');
  });

  it('面板复用共用钥匙列表卡与现有 /ai-config 接口', () => {
    expect(panel).toContain("import ProviderKeysCard from '@/views/smartdock/ai-config/ProviderKeysCard.vue'");
    expect(panel).toContain('<ProviderKeysCard');
    expect(panel).toContain('probeAiModels');
    expect(card).toContain('listAiProviderAccessKeys');
  });

  it('工作台缺模型与「管理模型」都回企业后台 /tenant/ai-config；2026-12-31 Q2-1 有意变更：管理员空态卡「去模型设置」回设置页模型分节', () => {
    expect(workbench).toContain("void router.push('/tenant/ai-config')");
    expect(workbench).not.toContain("void router.push('/agent/settings?s=model')");
    expect(composer).toContain("void router.push('/tenant/ai-config')");
    // Q2-1：管理模型入口仍去企业后台；新增的空态卡按钮只走 goModelSettings → /agent/settings?s=model
    const manageAt = composer.indexOf('function goManageModels()');
    expect(manageAt).toBeGreaterThan(-1);
    const manageBody = composer.slice(manageAt, composer.indexOf('\n}', manageAt));
    expect(manageBody).toContain("void router.push('/tenant/ai-config')");
    expect(manageBody).not.toContain('/agent/settings?s=model');
    const emptyAt = composer.indexOf('function goModelSettings()');
    expect(emptyAt).toBeGreaterThan(-1);
    const emptyBody = composer.slice(emptyAt, composer.indexOf('\n}', emptyAt));
    expect(emptyBody).toContain("void router.push('/agent/settings?s=model')");
    expect(composer.indexOf("router.push('/agent/settings?s=model')")).toBeGreaterThanOrEqual(emptyAt);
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

describe('Q4-1 普通成员只读模型列表接线', () => {
  const apiIndex = readFileSync(resolve(__dirname, '../../../api/smartdock/ai/index.ts'), 'utf8');
  const apiTypes = readFileSync(resolve(__dirname, '../../../api/smartdock/ai/types.ts'), 'utf8');
  const panel = readFileSync(resolve(__dirname, 'ModelSettingsPanel.vue'), 'utf8');
  const template = panel.slice(0, panel.indexOf('<script setup'));

  it('API wrapper：listAvailableAiModels 走 GET /ai-config/available；VO 只含六个展示字段', () => {
    expect(apiIndex).toContain('AiConfigAvailableVo');
    expect(apiIndex).toMatch(/export function listAvailableAiModels\(\)[\s\S]{0,200}url: `\$\{CONFIG_BASE\}\/available`, method: 'get'/);
    const voStart = apiTypes.indexOf('export interface AiConfigAvailableVo');
    expect(voStart).toBeGreaterThanOrEqual(0);
    const voBody = apiTypes.slice(voStart, apiTypes.indexOf('}', voStart));
    for (const f of ['configId', 'provider', 'providerName', 'modelName', 'free', 'defaultModel']) {
      expect(voBody).toContain(f);
    }
    for (const banned of ['apiKey', 'baseUrl', 'price', 'access']) {
      expect(voBody).not.toContain(banned);
    }
  });

  it('canViewConfig=false 走只读分支：调 listAvailableAiModels、显示名称/厂商/免费按量/默认与空态失败态，不渲染钥匙卡或写操作', () => {
    expect(template).toContain('v-if="!canViewConfig"');
    const roStart = template.indexOf('<template v-if="!canViewConfig">');
    expect(roStart).toBeGreaterThanOrEqual(0);
    const roEnd = template.indexOf('<template v-else>', roStart);
    expect(roEnd).toBeGreaterThan(roStart);
    const roBlock = template.slice(roStart, roEnd);
    expect(roBlock).not.toContain('ProviderKeysCard');
    expect(roBlock).not.toContain('baseUrl');
    expect(roBlock).not.toContain('apiKey');
    expect(roBlock).not.toContain('el-switch');
    expect(roBlock).not.toContain('openEditModel');
    expect(roBlock).not.toContain('onDeleteModel');
    expect(roBlock).not.toContain('openPull');
    expect(roBlock).not.toContain('openAddModel');
    expect(roBlock).toContain('row.modelName');
    expect(roBlock).toContain('row.providerName');
    expect(roBlock).toContain('row.free');
    expect(roBlock).toContain('row.defaultModel');
    expect(roBlock).toContain('还没有可用模型，请联系管理员。');
    expect(roBlock).toContain('roError');
    expect(roBlock).toContain('重试');
    // 钥匙卡自身也有 v-if="canWrite" 双保险
    const pkPos = template.indexOf('<ProviderKeysCard');
    expect(template.slice(pkPos, template.indexOf('/>', pkPos))).toContain('v-if="canWrite"');
  });

  it('init 在非 canViewConfig 时提前走只读请求，不请求 presets/list/formats；只读请求有迟到响应代数守卫', () => {
    const initStart = panel.indexOf('async function init() {');
    expect(initStart).toBeGreaterThanOrEqual(0);
    const initBody = panel.slice(initStart, panel.indexOf('\n}\n', initStart));
    const roGate = initBody.indexOf('if (!canViewConfig.value)');
    expect(roGate).toBeGreaterThanOrEqual(0);
    expect(initBody.indexOf('listAiProviderPresets()')).toBeGreaterThan(roGate);
    expect(initBody.indexOf('listAiApiFormats()')).toBeGreaterThan(roGate);

    const roFnStart = panel.indexOf('async function loadAvailableModels()');
    expect(roFnStart).toBeGreaterThanOrEqual(0);
    const roFn = panel.slice(roFnStart, panel.indexOf('\n}\n', roFnStart));
    expect(roFn).toContain('listAvailableAiModels()');
    expect(roFn).not.toContain('listAiConfig(');
    expect(roFn).toContain('++modelsSeq');
    expect(roFn).toContain('my !== modelsSeq');
  });
});

describe('Q4 模型设置：左栏搜索 / 单状态点 / 测试连接', () => {
  const panel = readFileSync(resolve(__dirname, 'ModelSettingsPanel.vue'), 'utf8');
  const pure = readFileSync(resolve(__dirname, 'modelSettings.ts'), 'utf8');
  const template = panel.slice(0, panel.indexOf('<script setup'));
  const presets = [
    { provider: 'DEEPSEEK', providerName: 'DeepSeek', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
    { provider: 'OPENCODE', providerName: 'OpenCode', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
    { provider: 'QWEN', providerName: '通义千问', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' },
    { provider: 'CUSTOM', providerName: '自定义', baseUrl: '', modelName: '', apiFormat: 'CHAT_COMPLETIONS' }
  ] as any;

  it('搜索筛选按 providerName / provider 不区分大小写，空关键词原样返回', () => {
    const nav = buildProviderNav(presets, () => false);
    const open = filterProviderNav(nav, 'open');
    expect(open.builtin.map((p) => p.provider)).toEqual(['OPENCODE']);
    expect(open.custom).toEqual([]);
    const deep = filterProviderNav(nav, 'DEEPSEEK');
    expect(deep.builtin.map((p) => p.provider)).toEqual(['DEEPSEEK']);
    const cn = filterProviderNav(nav, '通义');
    expect(cn.builtin.map((p) => p.provider)).toEqual(['QWEN']);
    const custom = filterProviderNav(nav, '自定义');
    expect(custom.builtin).toEqual([]);
    expect(custom.custom.map((p) => p.provider)).toEqual(['CUSTOM']);
    expect(filterProviderNav(nav, '  ').builtin).toHaveLength(3);
    const none = filterProviderNav(nav, 'zzzz');
    expect(none.builtin).toEqual([]);
    expect(none.custom).toEqual([]);
  });

  it('筛掉当前厂商时自动选首个匹配；无匹配保持原详情；关键词为空不动', () => {
    const nav = buildProviderNav(presets, () => false);
    expect(resolveFilteredActiveProvider(nav, 'DEEPSEEK', 'open')).toBe('OPENCODE');
    expect(resolveFilteredActiveProvider(nav, 'OPENCODE', 'open')).toBe('OPENCODE');
    expect(resolveFilteredActiveProvider(nav, 'DEEPSEEK', '')).toBe('DEEPSEEK');
    expect(resolveFilteredActiveProvider(nav, 'DEEPSEEK', 'zzzz')).toBe('DEEPSEEK');
  });

  it('面板接线：左栏顶部搜索框、无匹配空态、移动端 filterable select 保留', () => {
    expect(template).toContain('placeholder="搜索厂商…"');
    expect(template).toContain('v-model="vendorKeyword"');
    expect(template).toContain('filteredGroups.builtin');
    expect(template).toContain('filteredGroups.custom');
    expect(template).toContain('没有匹配的厂商');
    expect(panel).toContain('filterProviderNav(groups.value, vendorKeyword.value)');
    expect(panel).toContain('resolveFilteredActiveProvider');
    expect(template).toContain('filterable');
    expect(template).toContain('msp-nav-mobile');
  });

  it('单状态点：去掉 msp-conn-tag，两组都只留 msp-dot 且带 title 与 aria-label', () => {
    expect(template).not.toContain('msp-conn-tag');
    expect(panel).not.toContain('.msp-conn-tag');
    expect((template.match(/class="msp-dot"/g) || []).length).toBe(2);
    const builtinStart = template.indexOf('v-for="p in filteredGroups.builtin"');
    const builtinBlock = template.slice(builtinStart, template.indexOf('</button>', builtinStart));
    expect(builtinBlock).toContain(':title="p.configured ? \'已接入\' : \'未接入\'"');
    expect(builtinBlock).toContain(':aria-label="p.configured ? \'已接入\' : \'未接入\'"');
    const customStart = template.indexOf('v-for="p in filteredGroups.custom"');
    const customBlock = template.slice(customStart, template.indexOf('</button>', customStart));
    expect(customBlock).toContain(':title="p.configured ? \'已接入\' : \'未接入\'"');
    expect(customBlock).toContain(':aria-label="p.configured ? \'已接入\' : \'未接入\'"');
  });

  it('测试连接权限：ownerGate && smartdock:ai:list（不是 add/edit）；仅持 ai:list 的负责人也能看模型区并测试', () => {
    expect(canTestAiConnection(false, ['*:*:*'])).toBe(false);
    expect(canTestAiConnection(true, [])).toBe(false);
    expect(canTestAiConnection(true, ['smartdock:ai:add', 'smartdock:ai:edit'])).toBe(false);
    expect(canTestAiConnection(true, ['smartdock:ai:list'])).toBe(true);
    expect(canTestAiConnection(true, ['*:*:*'])).toBe(true);
    expect(canTestAiConnection(true, undefined)).toBe(false);
    expect(pure).toContain("p.includes('smartdock:ai:list')");
    expect(panel).toContain('canTestAiConnection(ownerGate.value, userStore.permissions)');
    expect(panel).toContain('const canViewConfig = computed(() => canWrite.value || canTestConnection.value)');
    expect(panel).toMatch(/async function loadModels\(\) \{\s*if \(!props\.tenantId \|\| !canViewConfig\.value\) return;/);
  });

  it('测试结果按 configId 对位；老后端全无 configId 才退回下标；行内文案含延迟/错误', () => {
    const models = [{ configId: 11 }, { configId: 22 }];
    const mapped = mapHealthResultsByConfigId(models, [
      { configId: 22, success: false, message: '连接超时' },
      { configId: 11, success: true, message: 'OK', latencyMs: 120 }
    ]);
    expect(mapped['11'].success).toBe(true);
    expect(mapped['22'].success).toBe(false);
    const fallback = mapHealthResultsByConfigId(models, [
      { success: true, message: 'OK', latencyMs: 10 },
      { success: false, message: 'err' }
    ]);
    expect(fallback['11'].success).toBe(true);
    expect(fallback['22'].success).toBe(false);
    expect(healthResultView({ configId: 11, success: true, message: 'OK', latencyMs: 120 })).toEqual({
      tone: 'ok',
      text: '连通 120ms',
      title: 'OK'
    });
    expect(healthResultView({ configId: 11, success: true, message: '', latencyMs: 0 })?.text).toBe('连通 0ms');
    expect(healthResultView({ configId: 11, success: false, message: '连接超时' })).toEqual({
      tone: 'fail',
      text: '失败：连接超时',
      title: '连接超时'
    });
    expect(healthResultView(null)).toBeNull();
    const failed = failedHealthResultsByConfigId(models, '请求超时');
    expect(failed['11']).toEqual({ configId: 11, success: false, message: '请求超时' });
    expect(failed['22']).toEqual({ configId: 22, success: false, message: '请求超时' });
    expect(failedHealthResultsByConfigId(models, '')['11'].message).toBe('测试连接失败');
  });

  it('面板接线：模型区测试连接按钮、无模型置灰、确认框、取消不发请求、行内结果与重试', () => {
    expect(panel).toContain('healthCheckAiConfigs');
    expect(template).toContain('测试连接');
    expect(template).toContain(':disabled="!activeModels.length"');
    expect(template).toContain(':loading="healthCheckLoading"');
    expect(template).toContain('@click="openHealthCheck()"');
    expect(template).toContain('healthResultOf(row)');
    expect(template).toContain('msp-health');
    expect(template).toContain('重试');
    expect(template).toContain('openHealthCheck([row])');
    expect(panel).toContain('healthResults.value[String(row.configId)]');
    const fnStart = panel.indexOf('async function openHealthCheck(');
    expect(fnStart).toBeGreaterThanOrEqual(0);
    const fnEnd = panel.indexOf('\n}\n', fnStart);
    const fn = panel.slice(fnStart, fnEnd);
    const confirmPos = fn.indexOf('ElMessageBox.confirm');
    const callPos = fn.indexOf('healthCheckAiConfigs(');
    expect(confirmPos).toBeGreaterThanOrEqual(0);
    expect(callPos).toBeGreaterThan(confirmPos);
    expect(fn.slice(confirmPos, callPos)).toMatch(/catch\s*\{\s*return;\s*\}/);
    expect(fn).toContain('真实 API 调用');
    expect(fn).toContain('可能耗时或产生费用');
    expect(fn).toContain('healthCheckAiConfigs(rows.map((m) => m.configId))');
    expect(fn).toContain('mapHealthResultsByConfigId(rows, results)');
    expect(fn).toContain('failedHealthResultsByConfigId(rows, msg)');
    expect(fn).toContain('ElMessage.error(msg)');
    expect(template).toContain('当前账号只能查看，请联系管理员或负责人在后台添加');
  });
});
