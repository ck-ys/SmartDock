import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * Q8 消息编辑 + 会话分享的接线守卫（板 20261227-agent-vs-zcode-board.html Q8 ★ 方案 1，工作包 E）。
 * 纯逻辑各自有单测（editState.test.ts / share/shareState.test.ts）；这里守的是「真的接上了」：
 * 编辑态挂在共享状态机上、底栏 / 消息流 / 工作台三处接线、分享浮层与管理页、公开只读页路由。
 * 读源码一律先归一化行尾（仓库里 CRLF / LF 混着，不归一化会让断言在不同检出方式下忽红忽绿）。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../..');

function read(...parts: string[]): string {
  return fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8').replace(/\r\n/g, '\n');
}

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from, `找不到 ${start}`).toBeGreaterThanOrEqual(0);
  expect(to, `找不到 ${end}`).toBeGreaterThan(from);
  return source.slice(from, to);
}

const AS = 'src/components/Assistant';

describe('Q8 编辑：状态机（useAssistant）', () => {
  const src = read(AS, 'useAssistant.ts');

  it('回合记录消息表 id、状态挂编辑态会话', () => {
    const turn = fnBody(src, 'export interface AssistantTurn {', 'export interface AssistantState {');
    expect(turn).toContain('msgId?: string | number | null;');
    const state = fnBody(src, 'export interface AssistantState {', 'export interface UseAssistantOptions');
    expect(state).toContain('editing: EditSession | null;');
    // 七个纯函数 + 类型都从纯模块进来（不另抄一份逻辑）
    expect(src).toMatch(
      /import \{[^}]*\bcanSubmitEdit\b[^}]*\bcutHistoryForEdit\b[^}]*\bcutTurnsForEdit\b[^}]*\beditErrorMessage\b[^}]*\bloadedConfigOfTurn\b[^}]*\bmatchEditTarget\b[^}]*\bworkspaceRewindOption\b[^}]*\btype EditSession\b[^}]*\} from '\.\/editState';/
    );
  });

  it('历史回放把用户消息行 id 挂到回合上（编辑要用真实消息表 id，不能用前端回合号）', () => {
    const rebuild = fnBody(src, 'function rebuildFromHistory(', 'function earliestHistoryId(');
    expect(rebuild).toContain("cur.msgId = m.id ?? null;");
  });

  it('beginEdit / cancelEdit / submitEdit 三个入口都导出给宿主', () => {
    const ret = fnBody(src, '\n  return {\n    state,\n', '    historyRef: history');
    for (const name of ['beginEdit', 'cancelEdit', 'submitEdit']) {
      expect(ret, `返回对象缺 ${name}`).toContain(`    ${name},\n`);
    }
    expect(src).toContain('async function beginEdit(');
    expect(src).toContain('function cancelEdit(');
    expect(src).toContain('async function submitEdit(');
  });

  it('beginEdit：发送中 / 加载中 / 待确认 / 非最后一轮 / 正在回答 都不许进编辑；进入时暂存草稿', () => {
    const body = fnBody(src, 'async function beginEdit(', 'function cancelEdit(');
    expect(body).toContain('if (state.sending || state.opening) return false;');
    expect(body).toContain('if (pendingHitlTurn()) return false;');
    expect(body).toContain('if (cutTurnsForEdit(state.turns, turn.id) === null) return false;');
    expect(body).toContain("const running = state.turns.at(-1);");
    expect(body).toMatch(/running\.phase === '(thinking|acting|writing|waiting)'/);
    expect(body).toContain('draftStash: bindings.getDraft?.() ??');
    expect(body).toContain('rewindPreflight(');
    // Q8 审阅回修 D-04：原消息附件与回合记录的配置一并载入编辑态（不是只存个数量 / 硬编码 null）
    expect(body).toContain('originalAttachments: (turn.attachments ?? []).slice(),');
    expect(body).toContain('loadedConfig: loadedConfigOfTurn(turn)');
  });

  it('cancelEdit 退出编辑态并交还暂存草稿；切会话 / 新会话走的 resetForNewSession 清编辑态', () => {
    const cancel = fnBody(src, 'function cancelEdit(', 'async function submitEdit(');
    expect(cancel).toContain('const stash = state.editing?.draftStash ??');
    expect(cancel).toContain('state.editing = null;');
    const reset = fnBody(src, 'function resetForNewSession(', 'function setAutoLevel(');
    expect(reset).toContain('state.editing = null;');
  });

  it('submitEdit：空文本且无附件不发；后端失败留在编辑态并给出原因；成功才切掉旧回合', () => {
    const body = fnBody(src, 'async function submitEdit(', 'function consumeQueue(');
    expect(body).toContain('if (!canSubmitEdit({ text: q, attachmentCount: attachments?.length ?? 0 })) return { ok: false, stash:');    expect(body).toContain('await rewindConversation(');
    expect(body).toContain("edit.submitError = editErrorMessage(e)");
    expect(body).toContain('cutTurnsForEdit(state.turns,');
    expect(body).toContain('cutHistoryForEdit(history)');
    expect(body).toContain('cutHistoryForEdit(rawHistory).kept');
    expect(body).toMatch(/await rewindConversation\(edit\.conversationId, edit\.messageId, edit\.workspaceMode\)/);
    // 审阅回修 P2-4：回退在途切走 / 重开会话后晚到的成功响应不得再切回合、发消息
    expect(body).toContain('const gen = convGen;');
    const afterRewind = fnBody(body, 'await rewindConversation(', 'const cut = cutTurnsForEdit(');
    expect(afterRewind).toContain('if (gen !== convGen || state.editing !== edit)');
  });
});

describe('Q8 编辑：底栏（Composer）', () => {
  const src = read(AS, 'Composer.vue');

  it('编辑条：正在编辑上一条消息 + 同时重置文件（默认不勾、不可安全回退时禁用并写原因）+ 取消', () => {
    const tpl = src.slice(0, src.indexOf('<script'));
    expect(tpl).toContain('class="edit-bar"');
    expect(tpl).toContain('正在编辑上一条消息');
    expect(tpl).toContain('同时重置文件');
    expect(tpl).toContain('emit(\'edit-cancel\')');
    const bar = fnBody(tpl, 'class="edit-bar"', '</div>');
    expect(bar).toContain(':disabled="rewindOpt.disabled || edit.submitting"');
    expect(bar).toContain('v-if="rewindOpt.reason"');
    expect(bar).toContain('v-if="edit.submitError"');
    expect(src).toContain("import { canSubmitEdit, loadedConfigFields, workspaceRewindOption } from './editState';");
    expect(src).toContain('const rewindOpt = computed(() =>');
    expect(src).toContain('workspaceRewindOption({');
  });

  it('编辑缓冲（D-03 / D-04 / D-05）：进入编辑整套暂存、原消息附件/引用载入输入区、退出/切会话恢复，不覆盖原草稿', () => {
    // 原消息附件独立展示可删（不再由宿主隐式合并）
    const tpl = src.slice(0, src.indexOf('<script'));
    expect(tpl).toContain('editAttachments.length');
    expect(tpl).toContain('removeEditAttachment(');
    expect(src).toContain("import { composeSendTextWithQuotes, removeFileQuoteAt, splitLeadingFileQuotes, upsertFileQuote, type FileQuoteRef } from './fileQuote';");
    // 进入编辑：拆回引用条 + 暂存当前整套草稿（文本 / 附件 / 胶囊 / 引用 / 提及 / 思考档 / 模型 pin）
    const begin = fnBody(src, 'function beginEditInput(', 'function removeEditAttachment(');
    expect(begin).toContain('editStash = {');
    expect(begin).toContain('splitLeadingFileQuotes(text)');
    expect(begin).toContain('draft.value = parsed.text;');
    expect(begin).toContain('fileQuotes.value = parsed.quotes;');
    expect(begin).toContain('editAttachments.value =');
    expect(begin).toContain('loadedConfigFields(props.state.editing?.loadedConfig)');
    // 退出/提交后：整套放回，并把思考档 / 模型 pin 还原为进编辑前的值
    const drop = fnBody(src, 'function dropEditBufferToOrigin(', 'function restoreEditStashToOrigin(');
    expect(drop).toContain('editBufferActive = false;');
    expect(drop).toContain('writeDraft(s.identity, s.draftScope, s.text, s.scope);');
    expect(drop).toContain('thinkLevel.value = s.thinkLevel;');
    expect(drop).toContain('modelPin.value = s.modelPin;');
    expect(src).toContain('function restoreEditStashToOrigin()');
    // 编辑期间不让草稿 watcher / 槽同步 watcher / 服务端附件刷新把原草稿槽或输入区冲掉
    expect(src).toContain('if (editBufferActive) return;');
    const draftWatch = fnBody(src, "watch(draft, (v) => writeDraft(", 'watch(\n  () => [props.draftScope');
    expect(draftWatch).toMatch(/if \(editBufferActive\) return\b/);
    const refresh = fnBody(src, 'async function refreshAttachmentsForSlot(', 'async function refreshAttachments()');
    expect(refresh).toContain('!editBufferActive');
    // 切会话 / 换作用域：先退出编辑缓冲把暂存放回原会话格，不能 saveCurrentSlot 覆盖掉
    const tidWatch = fnBody(src, '  () => props.state.threadId,\n  (tid, prev) => {', '  { immediate: true }');
    expect(tidWatch).toContain('if (editBufferActive)');
    expect(tidWatch).toContain('dropEditBufferToOrigin(false)');
    const scopeChange = fnBody(src, 'function handleScopeChange()', 'const offScopeChange');
    expect(scopeChange).toContain('editBufferActive');
    expect(scopeChange).toContain('dropEditBufferToOrigin(false)');
    // 编辑态空文本 + 附件 / 引用可提交（D-05）：canSend 编辑分支走 canSubmitEdit，不再要求非空文本
    expect(src).toContain('const editCanSend = computed(() =>');
    const editCan = fnBody(src, 'const editCanSend = computed(() =>', 'const canSend = computed(');
    expect(editCan).toContain('if (!props.state.editing) return true;');
    expect(editCan).toContain('editAttachments.value.length');
    expect(editCan).toContain('canSubmitEdit({');
    const onSend = fnBody(src, 'function onSend() {', 'function clearSentDraft()');
    expect(onSend).toContain('editAttachments.value.length');
    expect(onSend).toContain('if (!q0 && !fileQuotes.value.length && editAttachmentCount === 0)');
    expect(onSend).toContain('editSubmitPending = true;');
    // 退出编辑态（取消 / 切会话重建）时非提交成功路径自动恢复暂存
    const exitWatch = fnBody(src, '  () => props.state.editing,\n  (ed) => {', '\n);');
    expect(exitWatch).toContain('if (editBufferActive && !editSubmitPending)');
    expect(exitWatch).toContain('dropEditBufferToOrigin(true)');
    // 暴露给宿主
    const expose = fnBody(src, 'defineExpose({', '});');
    expect(expose).toContain('beginEditInput');
    expect(expose).toContain('restoreEditInput');
    expect(expose).toContain('editSubmitFailed');
  });

  it('onSend 在编辑态改走 edit-submit 并直接返回，不清草稿（清不清由宿主按回退结果决定）', () => {
    const body = fnBody(src, 'function onSend() {', 'function clearSentDraft()');
    const branch = fnBody(body, 'if (props.state.editing) {', "emit('send', q,");
    expect(branch).toContain("emit('edit-submit', q,");
    expect(branch).toContain('return;');
    expect(branch).not.toContain('clearSentDraft');
  });

  it('Esc 不退出编辑（只能点「取消」）；提交中不能再发', () => {
    const onKey = fnBody(src, 'function onKey(e: KeyboardEvent) {', '\n/**');
    expect(onKey).not.toContain('edit-cancel');
    expect(onKey).not.toContain('cancelEdit');
    // 全文件只有编辑条上的「取消」按钮发 edit-cancel
    const cancelEmits = src.match(/emit\('edit-cancel'\)/g) ?? [];
    expect(cancelEmits).toHaveLength(1);
    expect(src).toContain("const editSending = computed(() => !!props.state.editing?.submitting);");
    // 编辑态：提交中不能发；空文本且无附件 / 引用不能发
    expect(src).toMatch(/!editSending\.value &&\s*canSubmitEdit\(\{\s*text: draft\.value\.trim\(\),/);
  });

  it('编辑态声明了两个事件，并暴露「发送成功后清本条、恢复暂存草稿」给宿主', () => {
    const emits = fnBody(src, 'const emit = defineEmits<{', '}>();');
    expect(emits).toContain("'edit-submit': [");
    expect(emits).toContain("'edit-cancel': [];");
    const expose = fnBody(src, 'defineExpose({', '});');
    expect(expose).toContain('finishEditSend');
  });
});

describe('Q8 编辑：消息流（MsgFlow）', () => {
  const src = read(AS, 'MsgFlow.vue');

  it('入口由宿主开关：最后一条用户消息才有「编辑」，正在编辑的那条显示「正在下方编辑」', () => {
    const props = fnBody(src, 'const props = defineProps<{', '}>();');
    expect(props).toContain('editEnabled?: boolean;');
    const emits = fnBody(src, 'const emit = defineEmits<{', '}>();');
    expect(emits).toContain("'edit-begin': [turn: AssistantTurn];");
    const tpl = src.slice(0, src.indexOf('<script'));
    expect(tpl).toContain("emit('edit-begin', turn)");
    expect(tpl).toContain('正在下方编辑');
    expect(src).toMatch(/import \{[^}]*\buserMessageActions\b[^}]*\} from '\.\/editState';/);
    expect(src).toContain('userMessageActions({');
    // 更早的消息不出编辑入口；「复制到输入框」旧能力不倒退
    expect(fnBody(tpl, 'class="me-ops"', '</div>\n        </div>')).toContain('v-if="editEnabled && meActs(ti, turn).canEdit"');
    expect(tpl).toContain('复制到输入框');
  });

  it('GLM54 P2-8：补跑轮（confirmResume）不占最后一条用户消息序号，编辑入口按可见用户回合算', () => {
    expect(src).toMatch(/import \{[^}]*\bvisibleUserTurnPosition\b[^}]*\} from '\.\/editState';/);
    const fn = fnBody(src, 'function meActs(', 'onBeforeUnmount(');
    expect(fn).toContain('visibleUserTurnPosition(props.state.turns, turn.id)');
    expect(fn).toContain('total: pos.total');
  });
});

describe('Q8 编辑 + 分享：工作台（AssistantWorkspace）', () => {
  const src = read(AS, 'AssistantWorkspace.vue');
  const tpl = src.slice(0, src.indexOf('<script'));

  it('消息流开编辑入口、底栏接 edit-submit / edit-cancel', () => {
    const flow = fnBody(tpl, '<msg-flow', '/>');
    expect(flow).toContain(':edit-enabled="editEnabled"');
    expect(flow).toContain('@edit-begin="onEditBegin"');
    const comp = fnBody(tpl, '<composer', '/>');
    expect(comp).toContain('@edit-submit="onEditSubmit"');
    expect(comp).toContain('@edit-cancel="onEditCancel"');
    expect(src).toContain('async function onEditSubmit(');
    expect(src).toContain('function onEditBegin(');
    expect(src).toContain('function onEditCancel(');
    // Q8 审阅回修 D-03 / D-04：输入框走编辑缓冲载入原消息（正文 + 附件），宿主不再隐式合并原附件
    const begin = fnBody(src, 'function onEditBegin(', 'function onEditCancel(');
    expect(begin).toContain('beginEditInput(turn.question, turn.attachments ?? [])');
    expect(begin).not.toContain('setDraft(turn.question)');
    const cancel = fnBody(src, 'function onEditCancel(', 'async function onEditSubmit(');
    expect(cancel).toContain('restoreEditInput()');
    const submit = fnBody(src, 'async function onEditSubmit(', '/* ===== Q8 会话分享');
    expect(submit).not.toContain('editingTurn');
    expect(submit).toContain('submitEdit(q, attachments ?? [])');
    expect(submit).toContain('editSubmitFailed()');
  });

  it('顶栏分享按钮 + 分享浮层（有真实会话且有回合才出）', () => {
    expect(tpl).toContain('title="分享对话"');
    expect(tpl).toContain('aria-label="分享对话"');
    expect(tpl).toContain('<share-popover');
    expect(src).toContain("import SharePopover from './share/SharePopover.vue';");
    expect(src).toContain('const shareOpen = ref(false);');
  });
});

describe('Q8 分享：浮层 / 勾选面板 / 管理页 / 公开只读页', () => {
  it('分享浮层照板面：标题 / 内容 / 访问权限 / 有效期 / 敏感信息确认 + 生成后给链接', () => {
    const pop = read(AS, 'share/SharePopover.vue');
    const tpl = pop.slice(0, pop.indexOf('<script'));
    for (const text of ['分享对话', '分享标题', '分享内容', '访问权限', '有效期', '已检查，确认无敏感信息', '系统不自动检查', '生成分享链接', '浏览器查看', '复制链接']) {
      expect(tpl, `浮层缺「${text}」`).toContain(text);
    }
    // 门禁 / 拼请求体 / 链接地址 / 范围文案都走纯模块，浮层里不另写一套
    const importEnd = pop.indexOf("} from './shareState';");
    expect(importEnd).toBeGreaterThan(0);
    const shareImport = pop.slice(pop.lastIndexOf('import {', importEnd), importEnd);
    for (const name of ['canCreateShare', 'resolveShareLink', 'shareScopeLabel', 'buildShareCreatePayload']) {
      expect(shareImport, `浮层没从纯模块取 ${name}`).toContain(name);
    }
    expect(pop).toContain('createConversationShare(');
    expect(pop).toContain('listMyShares(');
    expect(pop).toContain('revokeConversationShare(');
    // Q8-S 契约 P1：回合序号以服务端权威列表为准（不再按界面数组下标推算）
    expect(pop).toContain('listConversationShareTurns(');
    expect(pop).toContain('buildShareTurnsFromServer');
    expect(pop).not.toContain('buildShareTurns(');
    expect(pop).toContain("emit('locate', hit.turnId)");
    const ws = read(AS, 'AssistantWorkspace.vue');
    expect(ws).toContain('function onShareLocate(turnId: string)');
    expect(ws).toContain('jumpToTurn(turnId)');
  });

  it('DSFlash D-17：已有有效分享可修改设置 / 停止分享（先确认）；切仅自己先确认再撤销；换链接后旧链接停止', () => {
    const pop = read(AS, 'share/SharePopover.vue');
    const tpl = pop.slice(0, pop.indexOf('<script'));
    expect(tpl).toContain('修改设置');
    expect(tpl).toContain('停止分享');
    expect(tpl).toContain('@click="startEdit"');
    expect(tpl).toContain('@click="stopShare"');
    expect(pop).toContain('ElMessageBox.confirm(');
    const stop = fnBody(pop, 'async function stopShare()', 'async function create()');
    expect(stop.indexOf('ElMessageBox.confirm(')).toBeGreaterThan(-1);
    expect(stop.indexOf('ElMessageBox.confirm(')).toBeLessThan(stop.indexOf('revokeConversationShare(row.id)'));
    const create = fnBody(pop, 'async function create()', 'function selectUrl(');
    const priv = create.slice(create.indexOf("if (permission.value === 'private')"));
    expect(priv.indexOf('ElMessageBox.confirm(')).toBeGreaterThan(-1);
    expect(priv.indexOf('ElMessageBox.confirm(')).toBeLessThan(priv.indexOf('revokeConversationShare(row.id)'));
    // 新链接生成成功后撤销旧的同会话有效链接
    const afterCreate = create.slice(create.indexOf('createConversationShare(payload)'));
    expect(afterCreate).toContain('revokeConversationShare(row.id)');
    const edit = fnBody(pop, 'function startEdit()', 'async function stopShare()');
    expect(edit).toContain('title.value = live.title');
    expect(edit).toContain('permission.value =');
    expect(edit).toContain('expiry.value = expiryDaysOf(live)');
  });

  it('勾选面板：全选 / 逐轮勾选 / 定位 / 取消 · 确认', () => {
    const picker = read(AS, 'share/ShareTurnPicker.vue');
    const tpl = picker.slice(0, picker.indexOf('<script'));
    for (const text of ['全选', '定位', '取消', '确认']) {
      expect(tpl, `勾选面板缺「${text}」`).toContain(text);
    }
    expect(picker).toContain("defineEmits<{");
    expect(picker).toContain("'locate': [index: number];");
    // 一致性 P2-10：已选 N 轮在底部操作条（与总计划一致）
    const foot = tpl.slice(tpl.indexOf('class="stp-ft"'));
    expect(foot).toContain('已选 {{ draft.length }} 轮');
    expect(tpl.slice(0, tpl.indexOf('class="stp-list"'))).not.toContain('已选');
  });

  it('管理页：停止 / 恢复 / 删除', () => {
    const panel = read('src/views/smartdock/agent/share/MySharesPanel.vue');
    for (const text of ['listMyShares(', 'revokeConversationShare(', 'restoreConversationShare(', 'deleteConversationShare(']) {
      expect(panel, `管理页缺 ${text}`).toContain(text);
    }
    expect(panel).toContain('删除');
  });

  it('设置 → 数据与统计 → 分享：分节登记 + 路由白名单 + 搜索索引', () => {
    const scope = read('src/views/smartdock/agent/settingsScope.ts');
    expect(fnBody(scope, 'export const ALL_SETTINGS_SECTIONS', '];')).toContain("'data'");
    expect(fnBody(scope, 'const personal: SettingsNavGroup', 'const tenantItems')).toMatch(
      /key: 'data',[\s\S]*?label: '数据与统计',[\s\S]*?section: 'data',/
    );
    const nav = read('src/views/smartdock/agent/settingsNavGroups.ts');
    expect(nav).toContain("'data'");
    const page = read('src/views/smartdock/agent/settings.vue');
    expect(page).toContain('<my-shares-panel');
    expect(page).toContain('分享');
  });

  it('公开只读页：/s/:token 免登可开、不收录、失效统一一句话、只有导入权限才出「导入并继续」', () => {
    const router = read('src/router/index.ts');
    expect(router).toContain("path: '/s/:token'");
    expect(router).toContain("name: 'PublicShare'");
    const perm = read('src/permission.ts');
    expect(fnBody(perm, 'const whiteList', '];')).toContain("'/s/*'");
    const page = read('src/views/smartdock/agent/share/PublicShare.vue');
    expect(page).toContain('分享链接不存在或已失效');
    expect(page).toContain('getPublicShare(');
    expect(page).toContain('publicShareCanImport(');
    expect(page).toContain('importPublicShare(');
    expect(page).toContain('noindex');
    expect(page).toContain('导入并继续');
  });

  it('GLM54 P2-6：公开分享页用静态只读模式渲染正文（无宿主委托，不能出死按钮/空占位），表格可横向滚动', () => {
    const page = read('src/views/smartdock/agent/share/PublicShare.vue');
    expect(page).toContain('renderMd(t.content, { static: true })');
    expect(page).toMatch(/:deep\(\.tbl-scroll\)\s*\{[^}]*overflow-x:\s*auto/);
  });

  it('DSFlash D-18：公开分享页已登录时导入提示不再写「登录后」', () => {
    const page = read('src/views/smartdock/agent/share/PublicShare.vue');
    expect(page).toContain('const loggedIn = ref(!!getToken());');
    expect(page).toContain("loggedIn ? '把这段对话复制成你的新会话，接着往下问；原分享不受影响。' : '登录后把这段对话复制成你的新会话，接着往下问；原分享不受影响。'");
    expect(page).toContain('loggedIn.value = !!getToken();');
  });
});
