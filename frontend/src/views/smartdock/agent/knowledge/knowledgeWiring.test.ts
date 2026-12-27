/**
 * WP4A 接线守卫：知识库设置分节（设置 › 智能体 › 知识库）。
 *
 * 守四件事：
 * 1) API 客户端走统一 request 封装、端点与 WP2 契约一致；
 * 2) 设置壳 / 左栏 / 搜索把「知识库」当第 7 个智能体分节接上，且只保留知识库相关最小改动；
 * 3) 面板只用授权的可见元素来源（无自动同步开关、无作用域徽标、无权限串、无表名字段）；
 * 4) 页面具备加载 / 失败 / 空 / 成员只读 / 四态与轮询清理接线。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../../..');
const AGENT = path.resolve(HERE, '..');

function read(abs: string): string {
  return fs.readFileSync(abs, 'utf8');
}

describe('knowledge.ts：统一请求封装与契约端点', () => {
  const api = read(path.join(FRONTEND, 'src/api/smartdock/assistant/knowledge.ts'));

  it('走 @/utils/request，不裸用 axios；根路径 /assistant/knowledge', () => {
    expect(api).toContain("import request from '@/utils/request';");
    expect(api).toContain("const ROOT = '/assistant/knowledge';");
    expect(api).not.toMatch(/from 'axios'|axios\./);
  });

  it('导出工单点名的类型与函数，端点齐全且带 silent', () => {
    for (const name of [
      'export interface KbProviderVo',
      'export interface KbConnectionVo',
      'export interface KbKnowledgeBaseVo',
      'export interface KbDocumentVo',
      'export interface KbBinding',
      'export async function listKbProviders',
      'export async function getKbConnection',
      'export async function saveKbConnection',
      'export async function testKbConnection',
      'export async function listKbKnowledgeBases',
      'export async function listKbDocuments',
      'export async function uploadKbDocument',
      'export async function retryKbDocument',
      'export async function deleteKbDocument'
    ]) {
      expect(api).toContain(name);
    }
    expect(api).toContain('`${ROOT}/providers`');
    expect(api).toContain('`${ROOT}/connection`');
    expect(api).toContain('`${ROOT}/connection/test`');
    expect(api).toContain('`${ROOT}/knowledge-bases`');
    expect(api).toContain('`${ROOT}/documents`');
    expect(api).toContain('`${ROOT}/documents/${encodeURIComponent(String(id))}/retry`');
    expect(api).toContain('`${ROOT}/documents/${encodeURIComponent(String(id))}`');
    expect(api).toContain('repeatSubmit: false');
    expect(api).toContain('PRIVATE_NETWORK_CONFIRM_REQUIRED');
    expect(api).toContain('const SILENT = { silent: true } as const;');
    expect((api.match(/custom: \{ \.\.\.SILENT \}/g) ?? []).length).toBeGreaterThanOrEqual(9);
  });
});

describe('KnowledgePanel.vue：来源合规、状态齐全、轮询可清理', () => {
  const panel = read(path.join(HERE, 'KnowledgePanel.vue'));
  const tpl = panel.slice(0, panel.lastIndexOf('</template>'));
  const panelCode = panel.replace(/\/\*[\s\S]*?\*\//g, '').replace(/<!--[\s\S]*?-->/g, '');

  it('API 走 knowledge.ts，不直接裸请求；无手写权限串', () => {
    expect(panel).toContain("from '@/api/smartdock/assistant/knowledge'");
    expect(panel).toContain("from './knowledgeView'");
    for (const fn of [
      'listKbProviders',
      'getKbConnection',
      'saveKbConnection',
      'testKbConnection',
      'listKbKnowledgeBases',
      'listKbDocuments',
      'uploadKbDocument',
      'retryKbDocument',
      'deleteKbDocument'
    ]) {
      expect(panel).toContain(fn);
    }
    expect(panel).not.toMatch(/from 'axios'|axios\./);
    expect(panelCode).not.toContain('smartdock:');
    expect(panelCode).not.toContain('v-hasPermi');
  });

  it('可见元素全部来自板面：工作台 / 折叠连接条 / 高级设置 / 空态 / 成员只读 / 状态条', () => {
    for (const text of [
      '按知识库整理文档；专家只能使用你勾选允许的知识库。',
      '知识库',
      '勾选允许专家使用；点一行看文档',
      '允许范围有未保存修改',
      '连接设置',
      '展开修改',
      '知识库类型',
      '切换',
      '服务地址',
      'API Key',
      '高级设置',
      '连接名称',
      '工作空间（可选）',
      '保存前先测试；密钥保存后只回显掩码',
      '测试连接',
      '取消',
      '保存',
      '还没有连接知识库',
      '＋ 配置连接',
      '仅管理员可修改知识库连接与密钥',
      '连接信息',
      '只读摘要',
      '文档 ·',
      '把 PDF / Word / Markdown 拖到这里',
      '上传到「',
      '还没有知识库'
    ]) {
      expect(tpl).toContain(text);
    }
    expect(panel).toContain('ElMessageBox.confirm');
    expect(panel).toContain('isPrivateNetworkConfirmRequired');
    expect(panel).toContain('kbUploadErrorMessage');
    expect(panel).toContain('kbErrorMessage');
  });

  it('不加未授权界面：无自动同步开关 / 作用域徽标 / 表名字段 / RAGFlow 专用表单', () => {
    for (const banned of ['自动同步', '同步开关', '租户级', '平台级', '作用域', 'kb_connection', 'kb_document', 'RAGFlow 配置', 'ragflowBaseUrl']) {
      expect(panel).not.toContain(banned);
    }
    expect(panel).not.toContain('v-model="form.autoSync"');
  });

  it('写操作全部受 canManage 控制；成员走只读摘要与只读文档表，不渲染禁用表单', () => {
    expect(panel).toMatch(/canWrite\s*=\s*computed\(\(\)\s*=>\s*props\.canManage\s*===\s*true\)/);
    expect(tpl).toContain('v-else-if="!canWrite"');
    expect(tpl).toContain('class="kp-summary"');
    expect(tpl).toContain('仅管理员可修改知识库连接与密钥；你可以查看文档');
    expect(tpl).toContain('<td class="kp-doc-ops"><span>—</span></td>');
    expect(tpl).toContain('v-if="canWrite"');
    // 成员分支不得出现连接输入 / 上传 / 删除按钮
    const memberBranch = tpl.slice(tpl.indexOf('v-else-if="!canWrite"'), tpl.indexOf('<!-- 管理员：工作台'));
    expect(memberBranch).not.toContain('kp-input');
    expect(memberBranch).not.toContain('kp-upload-btn');
    expect(memberBranch).not.toContain('kp-doc-del');
    expect(memberBranch).not.toContain('kp-fold');
  });

  it('Q2 显式当前库与上传目标：不猜 pickUploadKbId，勾选不切库', () => {
    const view = read(path.join(HERE, 'knowledgeView.ts'));
    expect(view).not.toContain('pickUploadKbId');
    expect(view).toContain('resolveCurrentKbId');
    expect(view).toContain('uploadTargetKbId');
    expect(panel).toContain('uploadTargetKbId(');
    expect(panel).toContain('uploadKbDocument(kbId');
    expect(panel).toContain('listKbDocuments(id)');
    expect(panel).toContain('@click.stop');
    expect(tpl).toContain('上传到「${currentKb.name}」');
    expect(tpl).toContain('上传会进入这个库');
  });

  it('Q4 测试票据与状态失效：带 testTicket、未重测二次确认、单状态条', () => {
    expect(panel).toContain('testTicket');
    expect(panel).toContain('saveNeedsConfirm(');
    expect(panel).toContain('connectionFingerprint(');
    expect(panel).toContain('resolveConnectionUiStatus(');
    expect(panel).toContain('connectionBannerView(');
    expect(panel).toContain('还没测试通过');
    expect(read(path.join(HERE, 'knowledgeView.ts'))).toContain('保存前请重新测试');
    expect(tpl).toContain('kp-statusbar');
  });

  it('Q5 未配置空态只给说明与配置入口；Q1/Q3 连接设置默认折叠在底部', () => {
    const empty = tpl.slice(tpl.indexOf('class="kp-empty-card"'), tpl.indexOf('<!-- 成员只读'));
    expect(empty).toContain('还没有连接知识库');
    expect(empty).toContain('＋ 配置连接');
    expect(empty).not.toContain('kp-select');
    expect(empty).not.toContain('kp-input');
    expect(tpl).toContain('v-if="conn && !creating && !connExpanded"');
    expect(tpl).toContain('class="kp-fold"');
  });

  it('状态与轮询：测试中防重复、可见性监听、卸载清理', () => {
    expect(panel).toContain("shouldPollDocuments(");
    expect(panel).toContain('KB_DOCUMENT_POLL_INTERVAL_MS');
    expect(panel).toContain("'visibilitychange'");
    expect(panel).toContain('onBeforeUnmount');
    expect(panel).toContain('clearTimeout');
    expect(panel).toContain('if (testing.value || !canWrite.value) return;');
    expect(panel).toContain('if (!canWrite.value || uploading.value) return;');
  });
});

describe('设置壳接线：第 7 个智能体分节「知识库」', () => {
  it('settingsNavGroups：类型 / 顺序 / 标签 / 图标 / 权限口径（assistant:config）', () => {
    const nav = read(path.join(AGENT, 'settingsNavGroups.ts'));
    expect(nav).toContain(
      "export type AgentSettingsSection = 'subagents' | 'behavior' | 'skills' | 'tools' | 'mcp' | 'knowledge' | 'runtime';"
    );
    expect(nav).toMatch(
      /export const AGENT_SETTINGS_SECTIONS: readonly AgentSettingsSection\[\] = \['subagents', 'behavior', 'skills', 'tools', 'mcp', 'knowledge', 'runtime'\];/
    );
    expect(nav).toMatch(/if \(section === 'knowledge'\) return canConfig;/);
    expect(nav).toContain("label: '知识库'");
    expect(nav).toContain("icon: 'book'");
    expect(nav).toMatch(/key: 'knowledge',\s*label: '知识库',\s*icon: 'book',\s*scope: 'personal',\s*section: 'knowledge',\s*readOnly/);
  });

  it('settingsScope：knowledge 进 SettingsSectionKey / ALL_SETTINGS_SECTIONS / COMPANY_SECTIONS', () => {
    const scope = read(path.join(AGENT, 'settingsScope.ts'));
    expect(scope).toContain("| 'knowledge'");
    expect(scope).toMatch(/ALL_SETTINGS_SECTIONS: readonly SettingsSectionKey\[\] = \[[\s\S]*?'mcp',\s*'knowledge',\s*'audit'/);
    expect(scope).toMatch(/COMPANY_SECTIONS = new Set<SettingsSectionKey>\(\[[^\]]*'mcp',\s*'knowledge'/);
  });

  it('settingsSearch：知识库条目与标签、锚点 cap-knowledge', () => {
    const search = read(path.join(AGENT, 'settingsSearch.ts'));
    expect(search).toContain("| 'knowledge'");
    expect(search).toContain("knowledge: '知识库'");
    expect(search).toMatch(/id: 'cap-knowledge',\s*section: 'knowledge'/);
  });

  it('settings.vue：导入并渲染 KnowledgePanel、权限与搜索白名单、保留既有未提交样式改动', () => {
    const settings = read(path.join(AGENT, 'settings.vue'));
    expect(settings).toContain("import KnowledgePanel from './knowledge/KnowledgePanel.vue';");
    expect(settings).toContain("knowledge: '知识库'");
    expect(settings).toContain("section === 'knowledge'");
    expect(settings).toContain('<KnowledgePanel');
    expect(settings).toContain(':scope="scope"');
    expect(settings).toContain(':scope-epoch="scopeEpoch"');
    expect(settings).toContain(':can-manage="canManageKnowledge"');
    expect(settings).toContain("canManageAgentSection('knowledge'");
    expect(settings).toContain('data-set-row="cap-knowledge"');
    const visible = settings.slice(
      settings.indexOf('const VISIBLE_SEARCH_SECTIONS = new Set(['),
      settings.indexOf(']);', settings.indexOf('const VISIBLE_SEARCH_SECTIONS = new Set(['))
    );
    expect(visible).toContain("'knowledge'");
    // 2026-12-22 既有未提交改动（常规类分节内容列收在 1040）不能被覆盖
    expect(settings).toContain('max-width: 1040px;');
  });
});

describe('KnowledgePanel.vue：390 手机档无横向溢出关键样式守卫', () => {
  const panel = read(path.join(HERE, 'KnowledgePanel.vue'));
  const style = panel.slice(panel.indexOf('<style'));

  function braceBlock(src: string, head: string): string {
    const at = src.indexOf(head);
    if (at < 0) throw new Error(`找不到样式块：${head}`);
    const open = src.indexOf('{', at);
    let depth = 0;
    for (let i = open; i < src.length; i++) {
      if (src[i] === '{') depth++;
      else if (src[i] === '}') {
        depth--;
        if (depth === 0) return src.slice(open + 1, i);
      }
    }
    throw new Error(`括号不配对：${head}`);
  }

  it('页面 / 栅格 / 表格 / 文件名截断具备防溢出规则', () => {
    const page = braceBlock(style, '.kp-page {');
    expect(page).toMatch(/min-width:\s*0/);
    expect(page).toMatch(/box-sizing:\s*border-box/);
    expect(page).toMatch(/overflow:\s*auto/);

    const work = braceBlock(style, '.kp-work {');
    expect(work).toMatch(/grid-template-columns:\s*250px\s+minmax\(0,\s*1fr\)/);
    expect(work).toMatch(/min-width:\s*0/);

    const table = braceBlock(style, '.kp-doc-table {');
    expect(table).toMatch(/table-layout:\s*fixed/);

    const name = braceBlock(style, '.kp-doc-name {');
    expect(name).toMatch(/overflow:\s*hidden/);
    expect(name).toMatch(/text-overflow:\s*ellipsis/);
    expect(name).toMatch(/white-space:\s*nowrap/);

    const kbName = braceBlock(style, '.kp-kb-name {');
    expect(kbName).toMatch(/overflow:\s*hidden/);
    expect(kbName).toMatch(/text-overflow:\s*ellipsis/);
    expect(kbName).toMatch(/white-space:\s*nowrap/);
  });

  it('900 / 640 两档媒体查询单列化，关键点按目标不小于 44px', () => {
    const m900 = braceBlock(style, '@media (max-width: 900px) {');
    expect(m900).toMatch(/\.kp-work\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\)/);

    const m640 = braceBlock(style, '@media (max-width: 640px) {');
    expect(m640).toMatch(/\.kp-page\s*\{[^}]*padding:\s*16px 14px 24px/);
    expect(m640).toMatch(/\.kp-card,\s*\.kp-summary\s*\{[^}]*padding:\s*14px/);
    expect(m640).toMatch(/\.kp-fields\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\)/);
    expect(m640).toMatch(/\.kp-btn,\s*\.kp-input,\s*\.kp-select\s*\{[^}]*min-height:\s*44px/);
    expect(m640).toMatch(/\.kp-kb-row,\s*\.kp-kb-check-wrap\s*\{[^}]*min-height:\s*44px/);
    expect(m640).toMatch(/\.kp-doc-ops button\s*\{[^}]*min-height:\s*44px/);
    expect(m640).toMatch(/\.kp-status-action\s*\{[^}]*min-height:\s*44px/);
    expect(m640).toMatch(/\.kp-doc-head\s*\{[^}]*flex-wrap:\s*wrap/);
  });
});
