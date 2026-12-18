import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (p: string) => fs.readFileSync(p, 'utf8');
const WORKSPACE = read(path.resolve(HERE, 'AssistantWorkspace.vue'));
const DRAWER = read(path.resolve(HERE, 'AssistantDrawer.vue'));
const API = read(path.resolve(HERE, '../../api/smartdock/assistant/index.ts'));

const stripHtmlComments = (s: string) => s.replace(/<!--[\s\S]*?-->/g, '');
const templateOf = (src: string) => src.slice(0, src.indexOf('<script setup'));
const scriptOf = (src: string) => src.slice(src.indexOf('<script setup'), src.indexOf('</script>'));

/** Q18-1：底部动作账本整块删除；审计留后台审计页；回合过程明细仍在 TurnBlock；listActions 保留给抽屉恢复 */
/** Q18-2：成员「我的动作」入口在会话菜单，打开后 listActions({}) 只读列出本人写操作记录 */
describe('Q18 工作台底部动作账本已移除（源码守卫）', () => {
  it('AssistantWorkspace 模板不再渲染底部账本：0 个账本节点 / 0 张动作表 / 0 次动作查询', () => {
    const tpl = stripHtmlComments(templateOf(WORKSPACE));
    expect(tpl).not.toContain('act-ledger');
    expect(tpl).not.toContain('动作账本');
    expect(tpl).not.toContain('el-collapse');
    expect(tpl).not.toMatch(/assistant-action|action-ledger/);
    expect(WORKSPACE).not.toContain('.act-ledger');
    const script = scriptOf(WORKSPACE);
    expect(script).not.toContain('actions.value');
  });

  it('保留 TurnBlock 过程明细与后台审计入口，listActions API 与 AssistantDrawer 恢复逻辑不动', () => {
    expect(WORKSPACE).toContain('<msg-flow');
    expect(read(path.resolve(HERE, 'MsgFlow.vue'))).toContain('<turn-block');
    expect(API).toMatch(/export function listActions\(/);
    expect(API).toContain("url: '/assistant/action/list'");
    expect(DRAWER).toContain('listActions');
    expect(DRAWER).toMatch(/listActions\(\{\s*threadId:\s*state\.threadId\s*\}\)/);
    // 工作台加载链路里不再有底部账本查询
    const workspaceScript = scriptOf(WORKSPACE);
    expect(workspaceScript).not.toMatch(/await\s+listActions\(\{\s*threadId/);
    expect(workspaceScript).not.toMatch(/Promise\.all\([^)]*listActions/);
  });
});

describe('Q18 成员「我的动作」入口（会话菜单，本人只读）', () => {
  const tpl = stripHtmlComments(templateOf(WORKSPACE));
  const script = scriptOf(WORKSPACE);

  it('会话菜单提供「我的动作」入口，不恢复底部账本', () => {
    expect(tpl).toMatch(/<button[^>]*data-action="my-actions"[^>]*@click="openMyActions"[^>]*>\s*我的动作\s*<\/button>/);
    expect(tpl).toMatch(/role="menuitem"[^>]*@click="openMyActions"/);
    expect(tpl).not.toContain('act-ledger');
  });

  it('打开后调用现有 listActions({}) 并按本人范围列出记录，具备加载/失败/空三种状态', () => {
    expect(script).toContain('listActions');
    expect(script).toMatch(/listActions\(\{\s*\}\)/);
    expect(script).toContain('function openMyActions');
    expect(tpl).toContain('myActionsLoading');
    expect(tpl).toContain('myActionsError');
    expect(tpl).toContain('myActionsRows.length === 0');
    expect(tpl).toContain('data-action="my-actions"');
    expect(tpl).toContain('toolName');
    expect(tpl).toContain('resultSummary');
    expect(tpl).toContain('createTime');
  });

  it('显示保留期与导出说明：导出权限归管理员审计页，成员只读；不新增后端接口', () => {
    expect(tpl).toContain('data-action-retention-note');
    expect(tpl).toContain('保留期');
    expect(tpl).toContain('180 天');
    expect(tpl).toContain('管理员');
    expect(tpl).toContain('审计页');
    expect(tpl).toContain('只读');
    // 没有新增后端接口：仍调用既有 /assistant/action/list
    expect(API.match(/url: '\/assistant\/action\/list'/g)?.length || 0).toBe(1);
  });
});
