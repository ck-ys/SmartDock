/**
 * 作用域集成接线守卫（Q2/Q3/Q7 + 回归扫描补口）：
 * 读源码断言六类数据切换重载、原始 fetch/XHR 带头、设置页选中租户身份统一。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../..');
const read = (...parts: string[]) => fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');

describe('作用域切换六类数据重载接线', () => {
  const workspace = read('src/components/Assistant/AssistantWorkspace.vue');
  const drawer = read('src/components/Assistant/AssistantDrawer.vue');
  const composer = read('src/components/Assistant/Composer.vue');
  const turnBlock = read('src/components/Assistant/TurnBlock.vue');
  const settings = read('src/views/smartdock/agent/settings.vue');
  const mcp = read('src/components/Assistant/mcpCatalog.ts');

  it('工作台与抽屉进入即同步身份+迁移，并订阅作用域变化重载会话列表/置顶/收藏/MCP', () => {
    for (const [name, src] of [
      ['workspace', workspace],
      ['drawer', drawer]
    ] as const) {
      expect(src, name).toContain('ensureAssistantScope');
      expect(src, name).toContain('subscribeScopeChange');
      expect(src, name).toContain('initConvPins');
      expect(src, name).toContain('initFavsScope');
      expect(src, name).toContain('resetMcpCatalog');
      expect(src, name).toMatch(/loadConversations\(|loadFpConvs\(/);
    }
  });

  it('Composer 订阅作用域变化：重载技能目录/状态与配额/模型选择，清草稿作用域与提及', () => {
    expect(composer).toContain('subscribeScopeChange');
    expect(composer).toMatch(/subscribeScopeChange\(/);
    expect(composer).toContain('function handleScopeChange');
    expect(composer).toContain('resetSkillCatalog');
    expect(composer).toContain('loadSkillCatalog');
    expect(composer).toContain('refreshStatus');
    expect(composer).toContain('refreshChoice');
    expect(composer).toContain('refreshCredit');
  });

  it('MCP 目录与回合块在作用域变化后清旧映射并重拉', () => {
    expect(mcp).toContain('resetMcpCatalog');
    expect(turnBlock).toContain('subscribeScopeChange');
    expect(turnBlock).toMatch(/subscribeScopeChange\(/);
    expect(turnBlock).toContain('resetMcpCatalog');
    expect(turnBlock).toContain('ensureMcpCatalog(true)');
    expect(turnBlock).toContain('initFavsScope');
  });

  it('设置壳订阅作用域变化（含跨标签页）更新 scopeEpoch，记忆/能力面板随 epoch 重载', () => {
    expect(settings).toContain('subscribeScopeChange');
    expect(settings).toContain('scopeEpoch.value = event.epoch');
    expect(settings).toContain(':scope-epoch="scopeEpoch"');
    expect(settings).toContain('ensureAssistantScope');
    expect(settings).toContain("addEventListener('tenant-changed'");
  });
});

describe('回归扫描补口（原始请求头 / 设置页租户身份 / 旧键）', () => {
  const composer = read('src/components/Assistant/Composer.vue');
  const settings = read('src/views/smartdock/agent/settings.vue');
  const drawer = read('src/components/Assistant/AssistantDrawer.vue');
  const useAssistantSrc = read('src/components/Assistant/useAssistant.ts');

  it('aguiClient 的 /agui/run 与 attach fetch 都带 scope 头', () => {
    const agui = read('src/api/smartdock/assistant/aguiClient.ts');
    expect(agui).toContain('buildScopeHeaders');
    expect(agui).toMatch(/headers:\s*\{[\s\S]*?\.\.\.scope[A-Za-z]*Headers\(\)/);
    expect((agui.match(/\.\.\.scope[A-Za-z]*Headers\(\)/g) || []).length).toBeGreaterThanOrEqual(2);
  });

  it('Composer 两处 XHR 上传都带 scope 头', () => {
    expect((composerUploadMatches().length || 0) >= 2).toBe(true);
  });

  function composerUploadMatches(): RegExpMatchArray[] {
    const src = read('src/components/Assistant/Composer.vue');
    const out: RegExpMatchArray[] = [];
    const re = /const headers = \{ \.\.\.globalHeaders\(\)[\s\S]*?\};/g;
    let m: RegExpExecArray | null;
    while ((m = re.exec(src))) {
      out.push(m);
    }
    return out;
  }

  it('两处上传头里都包含 buildScopeHeaders 展开', () => {
    const matches = composerUploadMatches();
    expect(matches.length).toBeGreaterThanOrEqual(2);
    for (const m of matches) {
      expect(m[0]).toContain('buildScopeHeaders(');
    }
  });

  it('设置页作用域身份与 ModelSettingsPanel tenantId 取解析后的实际租户（选中租户镜像优先）', () => {
    expect(settings).toContain('identityFromUser');
    expect(settings).not.toContain('<ModelSettingsPanel :tenant-id="String(userStore.tenantId || \'\')" />');
    expect(settings).toMatch(/<ModelSettingsPanel :tenant-id="[^"]*identity\.tenantId/);
  });

  it('modelPin / annDismissed 等读写点不再拼旧 userId 键，统一走 scopedAssistantKey', () => {
    expect(composer).toContain("scopedAssistantKey('modelPin'");
    expect(composer).not.toMatch(/['"]assistant:modelPin:/);
    expect(useAssistantSrc).not.toMatch(/['"]assistant:modelPin:/);
    expect(drawer).toContain("scopedAssistantKey('annDismissed'");
    expect(drawer).not.toMatch(/`assistant:annDismissed:/);
  });

  it('conversationPins 未初始化身份前不读写旧全局 assistant:pins 键', () => {
    const pins = read('src/components/Assistant/conversationPins.ts');
    expect(pins).not.toContain("let PIN_KEY = 'assistant:pins'");
    expect(pins).toContain("if (!PIN_KEY)");
  });

  it('Composer 的 prefs 是 computed：脚本里读发送键必须经 .value（漏了的话 Ctrl+Enter 偏好永远读不到，回车就发）', () => {
    expect(composer).toMatch(/const prefs = computed\(\(\) => getAgentPrefs\(/);
    // 脚本里两处发送键判断（发送按钮提示 + 键盘处理）都要读 .value
    expect((composer.match(/prefs\.value\.sendKey/g) || []).length).toBe(2);
    expect(composer).not.toMatch(/[^\w.]prefs\.sendKey/);
  });
});
