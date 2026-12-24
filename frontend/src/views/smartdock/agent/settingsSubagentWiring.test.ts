import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../..');
const AGENT = HERE;
const CAPABILITY = path.join(HERE, 'settingsCapability');

function read(abs: string): string {
  return fs.readFileSync(abs, 'utf8');
}

describe('WP-D 接线守卫：设置页新分节（子智能体 / 行为与工具）', () => {
  it('API 客户端走统一 request 封装，端点与契约 §4 一致', () => {
    const api = read(path.join(FRONTEND, 'src/api/smartdock/assistant/subagent.ts'));
    expect(api).toContain("import request from '@/utils/request';");
    expect(api).toContain("const ROOT = '/assistant/subagent';");
    for (const fn of [
      'export function getSubagentDefs',
      'export function getSubagentOptions',
      'export function createSubagentDef',
      'export function updateSubagentDef',
      'export function toggleSubagentDef',
      'export function deleteSubagentDef',
      'export function overrideSubagentDef',
      'export function getSubagentBehavior',
      'export function saveSubagentBehavior'
    ]) {
      expect(api).toContain(fn);
    }
    expect(api).toContain('`${ROOT}/defs`');
    expect(api).toContain('`${ROOT}/defs/options`');
    expect(api).toContain('`${ROOT}/defs/${id}`');
    expect(api).toContain('`${ROOT}/defs/${id}/toggle`');
    expect(api).toContain('`${ROOT}/defs/${id}/override`');
    expect(api).toContain('`${ROOT}/behavior`');
    expect(api).toContain("method: 'delete'");
    expect(api).toContain("method: 'put'");
    expect(api).not.toMatch(/from 'axios'|axios\./);
  });

  it('settingsScope：新分节归 COMPANY_SECTIONS，可被 isSettingsSection / sectionScope 识别', () => {
    const scope = read(path.join(AGENT, 'settingsScope.ts'));
    expect(scope).toContain("| 'subagents'");
    expect(scope).toContain("| 'behavior'");
    expect(scope).toMatch(/const COMPANY_SECTIONS = new Set<SettingsSectionKey>\(\[[^\]]*'subagents'[^\]]*'behavior'/);
    expect(scope).toContain("'subagents'");
    expect(scope).toContain("'behavior'");
  });

  it('settingsNavGroups：六个智能体分节按 mock 顺序；写权限含 subagent:edit', () => {
    const nav = read(path.join(AGENT, 'settingsNavGroups.ts'));
    expect(nav).toContain("export type AgentSettingsSection = 'subagents' | 'behavior' | 'skills' | 'tools' | 'mcp' | 'knowledge' | 'runtime';");
    expect(nav).toMatch(/export const AGENT_SETTINGS_SECTIONS: readonly AgentSettingsSection\[\] = \[[\s\S]*?'subagents'[\s\S]*?'runtime'\s*\];/);
    expect(nav).toContain("label: '子智能体'");
    expect(nav).toContain("label: '行为与工具'");
    expect(nav).toContain('smartdock:assistant:subagent:edit');
  });

  it('settings.vue：导入新组件、扩 SECTION_LABEL 与搜索白名单、渲染两个新分节与 data-set-row 锚点', () => {
    const settings = read(path.join(AGENT, 'settings.vue'));
    expect(settings).toContain("import SettingsSubagentList from './settingsCapability/SettingsSubagentList.vue';");
    expect(settings).toContain("import SettingsBehaviorPanel from './settingsCapability/SettingsBehaviorPanel.vue';");
    expect(settings).toContain("subagents: '子智能体'");
    expect(settings).toContain("behavior: '行为与工具'");
    expect(settings).toContain("section === 'subagents'");
    expect(settings).toContain("section === 'behavior'");
    expect(settings).toContain('<SettingsSubagentList');
    expect(settings).toContain('<SettingsBehaviorPanel');
    expect(settings).toContain(':scope="scope"');
    expect(settings).toContain(':scope-epoch="scopeEpoch"');
    expect(settings).toContain(':can-edit="canManageSubagents"');
    expect(settings).toContain(':can-edit="canManageBehavior"');
    expect(settings).toContain("canManageAgentSection('subagents'");
    expect(settings).toContain("canManageAgentSection('behavior'");
    expect(settings).toContain('data-set-row="cap-subagents"');
    expect(settings).toContain('data-set-row="cap-behavior"');
    const visible = settings.slice(
      settings.indexOf('const VISIBLE_SEARCH_SECTIONS = new Set(['),
      settings.indexOf(']);', settings.indexOf('const VISIBLE_SEARCH_SECTIONS = new Set(['))
    );
    expect(visible).toContain("'subagents'");
    expect(visible).toContain("'behavior'");
  });

  it('settingsSearch：新增两条索引且锚点与分节对齐', () => {
    const search = read(path.join(AGENT, 'settingsSearch.ts'));
    expect(search).toContain("| 'subagents'");
    expect(search).toContain("| 'behavior'");
    expect(search).toMatch(/id: 'cap-subagents',\s*section: 'subagents'/);
    expect(search).toMatch(/id: 'cap-behavior',\s*section: 'behavior'/);
    expect(search).toContain("subagents: '子智能体'");
    expect(search).toContain("behavior: '行为与工具'");
  });

  it('新组件接线：子智能体列表加载 defs+options、写操作走对应接口、无顶部徽标；行为面板拉行为+status', () => {
    const list = read(path.join(CAPABILITY, 'SettingsSubagentList.vue'));
    expect(list).toContain('getSubagentDefs()');
    expect(list).toContain('getSubagentOptions()');
    expect(list).toContain('createSubagentDef(');
    expect(list).toContain('updateSubagentDef(');
    expect(list).toContain('toggleSubagentDef(');
    expect(list).toContain('deleteSubagentDef(');
    expect(list).toContain('overrideSubagentDef(');
    expect(list).toContain('已保存，下一次派活生效');
    expect(list).not.toContain('已保存，下轮新会话生效');
    expect(list).not.toContain('ZCode');
    expect(list).not.toContain('本仓');
    expect(list).not.toContain('sa-group-note');
    const listTpl = list.slice(0, list.indexOf('</template>'));
    expect(listTpl).not.toContain('class="sa-desc"');
    expect(listTpl).not.toContain('>内置</span>');
    expect(list).toContain('ElMessageBox.confirm(');
    expect(list).toContain('只读');
    expect(list).not.toContain('sa-badge');
    expect(listTpl).not.toContain('试跑');

    const behavior = read(path.join(CAPABILITY, 'SettingsBehaviorPanel.vue'));
    expect(behavior).toContain('getSubagentBehavior()');
    expect(behavior).toContain('saveSubagentBehavior(');
    expect(behavior).toContain('getAssistantStatus()');
    expect(behavior).toContain('websearchUsedToday');
    expect(behavior).toContain('websearchLimit');
    expect(behavior).toContain('子智能体总在后台运行');
    expect(behavior).toContain('联网搜索用量（只读）');
    expect(behavior).toContain('企业后台');
    expect(behavior).not.toContain('bp-badge');
    expect(behavior).not.toContain('bp-state-text');
  });
});
