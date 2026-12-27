import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/**
 * Q6 会话删除 / 归档管理页接线守卫（2026-12-27）：
 * 页面与工作台里的动作没有浏览器夹具，改这里读源码钉住调用点与顺序。
 */
const HERE = resolve(__dirname);
const read = (rel: string) => readFileSync(resolve(HERE, rel), 'utf8');
const workspace = read('AssistantWorkspace.vue');
const api = read('../../api/smartdock/assistant/index.ts');
const router = read('../../router/index.ts');
const agentNav = read('../../views/smartdock/agent/agentNav.ts');
const page = read('../../views/smartdock/agent/archive/index.vue');

describe('Q6 会话删除 · 工作台接线', () => {
  it('删除只出现在「更多」菜单与归档管理页（会话行悬停不放删除），单条删除先确认（含标题）再调删除 API', () => {
    // 板 Q6 ★ 只写了「会话菜单加删除」；行内悬停删除按钮是板外元素，钉死不许复活
    expect(workspace).not.toContain('@click.stop="deleteConv(c)"');
    expect(workspace).not.toMatch(/<span class="c-ops">[\s\S]{0,900}?title="删除"/);
    expect(workspace).toContain('@click="moreDelete"');
    const moreAt = workspace.indexOf('@click="moreDelete"');
    expect(workspace.slice(moreAt - 60, moreAt)).toContain('role="menuitem"');
    const at = workspace.indexOf('async function deleteConv');
    expect(at).toBeGreaterThan(-1);
    const fn = workspace.slice(at, workspace.indexOf('\n}', at));
    const confirmAt = fn.indexOf('ElMessageBox.confirm');
    const delAt = fn.indexOf('deleteConversation(c.id)');
    expect(confirmAt).toBeGreaterThan(-1);
    expect(delAt).toBeGreaterThan(confirmAt);
    expect(fn).toContain('deleteConversationConfirm(');
  });

  it('归档区有「归档管理」入口，路由 /agent/archive 指向归档页，子页名已登记', () => {
    expect(workspace).toContain('class="ag-archive-link"');
    expect(workspace).toContain("router.push('/agent/archive')");
    expect(router).toContain("path: 'archive'");
    expect(router).toContain('@/views/smartdock/agent/archive/index.vue');
    expect(agentNav).toContain("ARCHIVE_PATH = '/agent/archive'");
    expect(agentNav).toContain("return '归档管理'");
  });
});

describe('Q6 API 约定（子计划 §5）', () => {
  it('listConversations 支持 keyword / sort，类型声明含 archivedAt', () => {
    expect(api).toMatch(/keyword\?: string;/);
    expect(api).toMatch(/sort\?:/);
    expect(api).toMatch(/archivedDesc/);
    expect(api).toMatch(/archivedAt\?: string \| null;/);
  });

  it('Q6 四个新函数按契约路径与 body 追加在文件末尾分节', () => {
    expect(api).toContain('/* ===== Q6 会话管理 ===== */');
    expect(api).toContain('export function deleteConversation(');
    expect(api).toContain('/assistant/conversation/${conversationId}/delete');
    expect(api).toContain('export function batchRestoreConversations(');
    expect(api).toContain("url: '/assistant/conversation/batch-restore'");
    expect(api).toContain('export function batchDeleteConversations(');
    expect(api).toContain("url: '/assistant/conversation/batch-delete'");
    expect(api).toContain('export function deleteAllArchivedConversations(');
    expect(api).toContain("url: '/assistant/conversation/delete-all-archived'");
    expect(api).toContain('data: { ids }');
  });
});

describe('Q6 归档管理页', () => {
  it('搜索 / 排序 / 项目筛选走会话列表接口，带 ARCHIVED、keyword、sort', () => {
    expect(page).toContain('listConversations(');
    expect(page).toContain("status: 'ARCHIVED'");
    expect(page).toContain('keyword');
    expect(page).toContain('sort: sort.value');
    expect(page).toContain('params.folderId');
    expect(page).toContain('搜索已归档的会话');
  });

  it('多选与批量操作接线：勾选走纯函数、底部有批量恢复 / 批量删除 / 已选计数', () => {
    expect(page).toContain('toggleArchiveSelection(');
    expect(page).toContain('pruneArchiveSelection(');
    expect(page).toContain('批量恢复');
    expect(page).toContain('批量删除');
    expect(page).toContain('已选 {{ selectedCount }} 项');
    expect(page).toContain('@click="onBatchRestore"');
    expect(page).toContain('@click="onBatchDelete"');
    expect(page).toContain('batchRestoreConversations(');
    expect(page).toContain('batchDeleteConversations(');
  });

  it('删除（单条 / 批量 / 删除全部）都先弹确认，文案来自纯函数（写清标题 / 条数）', () => {
    expect(page).toContain('deleteConversationConfirm(');
    expect(page).toContain('batchDeleteConfirm(');
    expect(page).toContain('deleteAllArchivedConfirm(');
    const confirmFnAt = page.indexOf('function confirmDialog');
    expect(confirmFnAt).toBeGreaterThan(-1);
    const confirmFn = page.slice(confirmFnAt, page.indexOf('\n}', confirmFnAt));
    expect(confirmFn).toContain('ElMessageBox.confirm');

    const oneAt = page.indexOf('async function onDelete(');
    const oneFn = page.slice(oneAt, page.indexOf('\n}', oneAt));
    expect(oneFn.indexOf('confirmDialog(')).toBeGreaterThan(-1);
    expect(oneFn.indexOf('deleteConversation(')).toBeGreaterThan(oneFn.indexOf('confirmDialog('));

    const batchAt = page.indexOf('async function onBatchDelete');
    const batchFn = page.slice(batchAt, page.indexOf('\n}', batchAt));
    expect(batchFn.indexOf('confirmDialog(')).toBeGreaterThan(-1);
    expect(batchFn.indexOf('batchDeleteConversations(')).toBeGreaterThan(batchFn.indexOf('confirmDialog('));

    const allAt = page.indexOf('async function onDeleteAll');
    const allFn = page.slice(allAt, page.indexOf('\n}', allAt));
    expect(allFn.indexOf('confirmDialog(')).toBeGreaterThan(-1);
    expect(allFn.indexOf('deleteAllArchivedConversations(')).toBeGreaterThan(allFn.indexOf('confirmDialog('));
  });

  it('页面具备加载 / 失败 / 空三态', () => {
    expect(page).toContain('正在读取已归档的会话');
    expect(page).toContain('归档会话没读出来');
    expect(page).toContain('重试');
    expect(page).toContain('archiveEmptyText(');
  });
});


describe('契约 P2-4 / P2-6：归档页 / 分享面板权限与可空类型', () => {
  it('归档页与分享面板按 smartdock:assistant:use 守卫（只持 workspace 的自定义角色不再打开撞 403）', () => {
    expect(page).toContain('canUseConversationManage(perms)');
    expect(page).not.toContain("perms.includes('agentws:workspace:use')");
    expect(page).toContain("router.replace('/403')");
    const shares = readFileSync(resolve(HERE, '../../views/smartdock/agent/share/MySharesPanel.vue'), 'utf8');
    expect(shares).toContain('canUseConversationManage(userStore.permissions)');
    expect(shares).toContain('当前账号没有使用 AI 助手的权限——分享记录需要该权限。');
    expect(shares).toContain('if (allowed.value) {');
  });

  it('纯函数权限组合：只 workspace 不放行；workspace + assistant:use / 仅 assistant:use / 超管放行', () => {
    const cm = readFileSync(resolve(HERE, 'conversationManagement.ts'), 'utf8');
    expect(cm).toContain("list.includes('smartdock:assistant:use')");
    expect(cm).toContain("list.includes('*:*:*')");
    expect(cm).not.toContain("list.includes('agentws:workspace:use')");
  });
});

describe('DSFlash D-19：归档页加载更多 / 兜底项目名 / 未归项目筛选范围', () => {
  it('加载更多是真按钮（Enter / Space 均可），不再用 div role=button 只绑 Enter', () => {
    expect(page).not.toContain('@keydown.enter="loadMore"');
    expect(page).not.toContain('class="arc-more" role="button"');
    expect(page).toMatch(/<button[^>]*type="button"[^>]*class="arc-more"[^>]*@click="loadMore"/);
    expect(page).toContain(':disabled="loadingMore"');
    const css = page.slice(page.indexOf('.arc-more {'));
    expect(css).toContain('border: 0;');
    expect(css).toContain('background: transparent;');
    expect(css).toContain('font-family: inherit;');
    expect(css).toContain(':focus-visible');
  });

  it('未知 folderId 的兜底名改为「未命名项目」，下拉不再出现「项目：项目」', () => {
    expect(page).toContain("seen.set(id, '未命名项目')");
    expect(page).not.toContain("seen.set(id, '项目')");
    const cm = readFileSync(resolve(HERE, 'conversationManagement.ts'), 'utf8');
    expect(cm).toContain("folderNames[id] || '未命名项目'");
  });

  it('未归项目只筛已载入分页：有更多时提示范围，空结果也能继续加载更多', () => {
    expect(page).toContain('const noneFilterHint = computed(');
    expect(page).toContain('projectFilter.value !== ARCHIVE_FILTER_NONE || !hasMore.value');
    expect(page).toContain('「未归项目」只在已加载的');
    const emptyBranch = page.slice(page.indexOf('shownRows.length === 0'), page.indexOf('<template v-else>'));
    expect(emptyBranch).toContain('noneFilterHint');
    expect(emptyBranch).toContain('class="arc-more"');
    expect(emptyBranch).toContain('@click="loadMore"');
    const listBranch = page.slice(page.indexOf('<ul class="arc-list"'), page.indexOf('<footer class="arc-batch">'));
    expect(listBranch).toContain('noneFilterHint');
  });
});
