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
    expect(tpl).toMatch(/<td class="kp-doc-ops">\s*<span :title="row\.opsTitle \?\? undefined">—<\/span>\s*<\/td>/);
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
    expect(read(path.join(HERE, 'knowledgeView.ts'))).toContain('连接信息已改动，请重新测试。');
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

describe('Q3 知识库文档列表同源展示接线守卫（2026-12-31 专家包 / 知识库优化批）', () => {
  const api = read(path.join(FRONTEND, 'src/api/smartdock/assistant/knowledge.ts'));
  const panel = read(path.join(HERE, 'KnowledgePanel.vue'));
  const tpl = panel.slice(0, panel.lastIndexOf('</template>'));
  const view = read(path.join(HERE, 'knowledgeView.ts'));

  it('API：新增 KbDocumentListVo / origin / readOnly；listKbDocuments 返回新结构并兼容旧数组', () => {
    expect(api).toContain('export type KbDocumentOrigin');
    expect(api).toMatch(
      /export interface KbDocumentListVo\s*\{[\s\S]*?items:\s*KbDocumentVo\[\];[\s\S]*?externalUnavailable:\s*boolean;[\s\S]*?externalMessage:\s*string \| null;/
    );
    expect(api).toMatch(
      /export interface KbDocumentVo\s*\{[\s\S]*?origin:\s*KbDocumentOrigin;[\s\S]*?readOnly:\s*boolean;/
    );
    expect(api).toContain('id: string | number | null;');
    expect(api).toContain('export function unwrapKbDocumentList');
    expect(api).toMatch(/export async function listKbDocuments\([^)]*\): Promise<KbDocumentListVo>/);
  });

  it('纯函数：计数 / origin 判定 / 降级提示 / 旧响应兼容全部走 knowledgeView.ts', () => {
    for (const name of [
      'export function docOrigin',
      'export function documentOriginCounts',
      'export function documentOriginSubtitle',
      'export function externalUnavailableNotice',
      'export function normalizeDocumentListResult',
      'export const KB_EXTERNAL_DOC_HINT',
      'export const KB_EXTERNAL_UNAVAILABLE_TEXT'
    ]) {
      expect(view).toContain(name);
    }
    expect(view).toContain('非本系统上传，请到知识库服务里管理');
    expect(view).toContain('知识库服务暂不可用，下面只显示本系统上传的文档');
  });

  it('KnowledgePanel 接线：两套视图共用副标题 / 外部标签 / 只读操作提示 / 降级提示且不再挂未授权重试按钮', () => {
    expect(panel).toContain("from './knowledgeView'");
    for (const fn of [
      'docOrigin',
      'documentOriginSubtitle',
      'externalUnavailableNotice',
      'normalizeDocumentListResult',
      'KB_EXTERNAL_DOC_HINT'
    ]) {
      expect(panel).toContain(fn);
    }
    // 两套视图都渲染副标题、外部标签、降级提示
    expect((tpl.match(/kp-doc-origin-sub/g) ?? []).length).toBe(2);
    expect((tpl.match(/class="kp-doc-origin"/g) ?? []).length).toBe(2);
    expect((tpl.match(/kp-doc-external-notice/g) ?? []).length).toBe(2);
    expect(tpl).toContain('外部上传');
    expect(tpl).toContain('row.opsTitle ?? undefined');
    expect(panel).toContain('const docOriginSubtitle = computed(() => documentOriginSubtitle(docs.value));');
    expect(panel).toContain('const docExternalNotice = computed(() =>');
    // 降级提示条只做说明，不挂「重试」按钮（审查 B-08：未授权补按钮/追加句）
    expect(panel).not.toContain('@click="retryDocuments"');
    expect(panel).not.toContain('function retryDocuments');
    expect(panel).not.toContain('kp-docs-external-retry');
    // 左栏恢复后清掉降级态（审查 B-07：不能留着旧 503 提示）
    expect(panel).toContain('if (kbError.value) void loadKbs();');
    expect(tpl).toContain('role="status"');
    // 外部行不得出现删除/重试按钮：模板按 origin 区分，操作函数再守一道
    expect(tpl).toContain("row.origin !== 'EXTERNAL'");
    const retryBody = panel.slice(panel.indexOf('async function onRetry'), panel.indexOf('async function onDelete'));
    expect(retryBody).toContain("row.origin === 'EXTERNAL'");
    const deleteBody = panel.slice(panel.indexOf('async function onDelete'), panel.indexOf('/* ---------- 生命周期'));
    expect(deleteBody).toContain("row.origin === 'EXTERNAL'");
  });

  it('样式守卫：外部标签不折行、窄屏不撑破表格（新增样式只用令牌）', () => {
    const style = panel.slice(panel.indexOf('<style'));
    for (const head of ['.kp-doc-name-wrap {', '.kp-doc-name-text {', '.kp-doc-origin {', '.kp-doc-external-notice {']) {
      expect(style).toContain(head);
    }
    const origin = style.slice(style.indexOf('.kp-doc-origin {'), style.indexOf('}', style.indexOf('.kp-doc-origin {')));
    expect(origin).toMatch(/white-space:\s*nowrap/);
    expect(origin).toMatch(/flex:\s*none/);
    expect(origin).toMatch(/font-size:\s*var\(--dcs-font-xs\)/);
  });
});

describe('检索与引用区接线守卫（2026-12-28 专家、知识库与专门领域正式化 · W6-F2）', () => {
  const api = read(path.join(FRONTEND, 'src/api/smartdock/assistant/knowledge.ts'));
  const panel = read(path.join(HERE, 'KnowledgePanel.vue'));
  const view = read(path.join(HERE, 'knowledgeView.ts'));
  const sectionPath = path.join(HERE, 'KbCallLogSection.vue');
  const section = fs.existsSync(sectionPath) ? read(sectionPath) : '';
  const sectionTpl = section.slice(0, section.lastIndexOf('</template>'));
  const sectionCode = section.replace(/\/\*[\s\S]*?\*\//g, '').replace(/<!--[\s\S]*?-->/g, '');

  function blockOf(src: string, head: string): string {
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

  it('API：call-logs 端点 / 类型 / normalize / 403 识别走项目既有 businessError，不裸用 axios', () => {
    for (const name of [
      'export type KbCallLogStatus',
      'export interface KbCallLogVo',
      'export interface KbCallLogSummaryVo',
      'export interface KbCallLogPageVo',
      'export function unwrapKbCallLogPage',
      'export function buildKbCallLogParams',
      'export async function listKbCallLogs',
      'export function isKbForbiddenError'
    ]) {
      expect(api).toContain(name);
    }
    expect(api).toContain('`${ROOT}/call-logs`');
    expect(api).toContain("from '@/utils/businessError'");
    expect(api).not.toMatch(/from 'axios'|axios\./);
    // 既有导出不得被删
    expect(api).toContain('export async function listKbDocuments');
    expect(api).toContain('export async function uploadKbDocument');
  });

  it('KbCallLogSection：标题 / 说明 / 六列 / 指标 / 口径 / 状态与分页 / 权限占位全部接线', () => {
    expect(section).not.toBe('');
    for (const text of [
      '检索与引用',
      '检索日志保留 90 天 · 每条引用可追溯到文档片段',
      '时间',
      '问题',
      '知识库连接',
      '引用条数',
      '延迟',
      '结果',
      '引用命中率',
      '回答带出处的比例',
      '正在读取检索日志…',
      '还没有检索日志',
      '没有查看检索日志的权限',
      '重试',
      '上一页',
      '下一页'
    ]) {
      expect(sectionTpl).toContain(text);
    }
    expect(section).toContain('acceptance.text');
    expect(section).toContain("from '@/api/smartdock/assistant/knowledge'");
    expect(section).toContain("from './knowledgeView'");
    for (const fn of ['listKbCallLogs', 'isKbForbiddenError', 'kbErrorMessage']) {
      expect(section).toContain(fn);
    }
    expect(sectionCode).not.toMatch(/from 'axios'|axios\./);
    expect(sectionCode).not.toContain('smartdock:');
    expect(sectionCode).not.toContain('v-hasPermi');
    // 无来源的额外界面（筛选器 / 自动刷新 / 导出）不出现
    for (const extra of ['el-select', 'el-date-picker', '导出', '自动刷新', '定时刷新']) {
      expect(sectionTpl).not.toContain(extra);
    }
  });

  it('纯函数接线：状态人话 / 仅哈希 / 验收与命中率口径 / 分页', () => {
    expect(view).toContain('（仅哈希）');
    expect(view).toContain("OK: '成功'");
    expect(view).toContain("EMPTY: '无命中'");
    expect(view).toContain("DEGRADED: '降级'");
    expect(view).toContain("BLOCKED: '被拦截'");
    expect(view).toContain("ERROR: '失败'");
    expect(view).toContain('检索验收题');
    expect(view).toContain('回答带出处的比例（近 30 天命中数 ÷ 全部检索）');
    expect(view).toContain('export function callLogPageMeta');
  });

  it('KnowledgePanel：仅管理端已配置时挂载检索与引用区；成员分支不出现该区', () => {
    expect(panel).toContain("import KbCallLogSection from './KbCallLogSection.vue';");
    expect(panel).toContain('<KbCallLogSection');
    expect(panel).toContain('v-if="canWrite && conn && !creating"');
    expect(panel).toContain(':scope-epoch="scopeEpoch"');
    const memberBranch = panel.slice(panel.indexOf('v-else-if="!canWrite"'), panel.indexOf('<!-- 管理员：工作台'));
    expect(memberBranch).not.toContain('KbCallLogSection');
    // 原有工作台 / 文档 / 连接设置 / 空态继续保留
    for (const keep of ['class="kp-work"', 'class="kp-doc-table"', 'class="kp-fold"', 'class="kp-empty-card"']) {
      expect(panel).toContain(keep);
    }
  });

  it('样式守卫：390 手机档表格在容器内横向滚动，卡片不撑破页面，字号圆角走令牌', () => {
    expect(section).not.toBe('');
    const style = section.slice(section.indexOf('<style'));
    const wrap = blockOf(style, '.kbcl-table-wrap {');
    expect(wrap).toMatch(/overflow-x:\s*auto/);
    expect(wrap).toMatch(/max-width:\s*100%/);
    expect(wrap).toMatch(/min-width:\s*0/);
    const card = blockOf(style, '.kbcl-card {');
    expect(card).toMatch(/min-width:\s*0/);
    expect(card).toMatch(/box-sizing:\s*border-box/);
    const table = blockOf(style, '.kbcl-table {');
    expect(table).toMatch(/table-layout:\s*fixed/);
    const m640 = blockOf(style, '@media (max-width: 640px) {');
    expect(m640).toMatch(/\.kbcl-card\s*\{[^}]*padding:\s*14px/);
    expect(m640).toMatch(/\.kbcl-btn\s*\{[^}]*min-height:\s*44px/);
    // 无渐变辉光
    expect(style).not.toContain('gradient');
  });
});
