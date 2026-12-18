import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../../..');
const read = (...parts: string[]) => fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');

describe('设置页 MCP 分节原生列表（Q3-1 / Q7-1：管理员可管、成员只读）', () => {
  const skeleton = read('src/views/smartdock/agent/SettingsAgentCapabilitySkeleton.vue');
  const mcpList = read('src/views/smartdock/agent/settingsCapability/SettingsMcpList.vue');

  it('骨架按角色取数：管理员 listAssistantMcpServers 全量（含停用）+ 工具状态，成员 listAssistantMcpMembers', () => {
    expect(skeleton).toContain('listAssistantMcpServers()');
    expect(skeleton).toContain('listAssistantMcpMembers()');
    expect(skeleton).toContain('normalizeMcpAdminRows(');
    expect(skeleton).toContain('normalizeMcpMemberRows(');
    expect(skeleton).toContain('还没有注册外部服务');
    expect(skeleton).toContain('平台还没有开放外部服务给你');
  });

  it('管理员写操作走现有接口：启停乐观回滚、注册/编辑抽屉、删除二次确认；成员只读无开关', () => {
    expect(mcpList).toContain('toggleAssistantMcpServer(row.id, next ? \'1\' : \'0\')');
    expect(mcpList).toContain('saveAssistantMcpServer(');
    expect(mcpList).toContain('deleteAssistantMcpServer(row.id)');
    expect(mcpList).toContain('buildMcpSavePayload(');
    expect(mcpList).toContain('validateMcpServerInput(');
    expect(mcpList).toContain('runOptimisticToggle({');
    expect(mcpList).toContain('ElMessageBox.confirm(');
    expect(mcpList).toContain('调用记录保留');
    expect(mcpList).toContain('if (!props.canManage) return;');
    expect(mcpList).toContain('defineExpose({ openRegister });');
    expect(mcpList).toContain('v-if="canManage"');
    expect(mcpList).toContain('@change="(v: boolean | string | number) => onToggle(row, v)"');
    expect(mcpList).toContain('rowErrors[row.key] = res.error');
  });

  it('成员只读行与详情展示状态/读写/谁能用/带来的工具；不展示 headers 明文', () => {
    expect(mcpList).toContain('row.statusText');
    expect(mcpList).toContain('row.readOnlyLabel');
    expect(mcpList).toContain('row.whoCanUse');
    expect(mcpList).toContain('row.tools');
    expect(mcpList).toContain('还没有调用过；第一次用过之后这里会列出工具名');
    expect(mcpList).toContain('headerKeys');
    expect(mcpList).toContain('值不会回显');
    expect(mcpList).not.toContain('row.headers');
    expect(mcpList).not.toContain('headers 明文');
    expect(mcpList).toContain('v-model="form.serverName"');
    expect(mcpList).toContain('v-model="form.displayName"');
    expect(mcpList).toContain('v-model="form.transportType"');
    expect(mcpList).toContain('v-model="form.argsJson"');
    expect(mcpList).toContain('v-model="form.url"');
    expect(mcpList).toContain('v-model="form.headers"');
    expect(mcpList).toContain('v-model="form.remark"');
    expect(mcpList).toContain('v-model="form.enabledBool"');
  });
});
