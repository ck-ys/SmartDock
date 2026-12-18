import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../../..');
const read = (...parts: string[]) => fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');

describe('设置页工具分节原生列表（Q3-1：只读，不可单独启停）', () => {
  const skeleton = read('src/views/smartdock/agent/SettingsAgentCapabilitySkeleton.vue');
  const toolList = read('src/views/smartdock/agent/settingsCapability/SettingsToolList.vue');

  it('明确写「工具不可单独启停，只受接口权限与租户开关控制」，无开关与写接口', () => {
    expect(skeleton).toContain('工具不可单独启停，只受接口权限与租户开关控制');
    expect(skeleton).toContain('getAssistantToolCatalog()');
    expect(skeleton).toContain('normalizeToolCatalog(payload)');
    expect(toolList).toContain('工具不可单独启停，只受接口权限与租户开关控制');
    for (const banned of ['el-switch', 'toggleAssistant', 'saveAssistant', 'deleteAssistant', 'importAssistant', 'saveAssistantSkill']) {
      expect(toolList).not.toContain(banned);
    }
    // 管理员也没有启停口子：工具分节不接任何写 API
    expect(skeleton).not.toContain('saveAssistantToolGate');
  });

  it('行与详情抽屉覆盖状态/风险/说明/谁能用/调用次数（延续批次 1 的状态与风险映射）', () => {
    expect(toolList).toContain("import CapabilityRow from './CapabilityRow.vue';");
    expect(toolList).toContain("import CapabilityDetailDrawer from './CapabilityDetailDrawer.vue';");
    expect(toolList).toContain('toolStatusClass(row.status)');
    expect(toolList).toContain('toolRiskText(row.riskLevel)');
    expect(toolList).toContain('toolRiskClass(row.riskLevel)');
    expect(toolList).toContain('row.statusText');
    expect(toolList).toContain('row.userDesc');
    expect(toolList).toContain('row.whoCanUse');
    expect(toolList).toContain('detail.calls');
    expect(toolList).toContain('近 90 天调用');
    expect(toolList).toContain('CapabilityDetailDrawer');
    expect(toolList).toContain('openDetail(row)');
  });
});
