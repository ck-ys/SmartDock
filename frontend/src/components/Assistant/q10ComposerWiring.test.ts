/**
 * Q10-12 / Q10-13 / Q10-14 输入区接线守卫（读源码）：
 * - 长文本粘贴转附件：上限 8、@paste 拦截、文件优先、失败不写正文、胶囊显示「粘贴文本 · N 行」；
 * - ↑↓ 多步提问历史：读写 localStorage（身份/作用域/工作区）、发送成功才记、空输入或浏览态才接管；
 * - + 面板补「文件 / 会话」段：用 filePanel.state.files / listConversations，保留原分组与空组不渲染。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';

const dir = path.resolve(__dirname);
const read = (name: string) => fs.readFileSync(path.join(dir, name), 'utf8').replace(/\r\n/g, '\n');
const comp = read('Composer.vue');
const ws = read('AssistantWorkspace.vue');

function fnBody(src: string, start: string, endMarker?: string): string {
  const at = src.indexOf(start);
  expect(at, `missing: ${start}`).toBeGreaterThanOrEqual(0);
  const rest = src.slice(at);
  if (endMarker) {
    const end = rest.indexOf(endMarker);
    return end > 0 ? rest.slice(0, end) : rest;
  }
  const m = rest.match(/\n}/);
  return m && m.index !== undefined ? rest.slice(0, m.index + 2) : rest;
}

describe('Q10-12 长文本粘贴转附件接线', () => {
  it('附件上限 3 → 8；textarea 接 @paste="onPaste"；胶囊区展示粘贴文本标签', () => {
    expect(comp).toContain('const ATTACH_MAX_COUNT = 8;');
    expect(comp).toContain('@paste="onPaste"');
    expect(comp).toContain("import { buildPastedTextMeta, isLongPasteText, pastedTextChipLabel } from './pasteText';");
    // chip：粘贴文本胶囊显示「粘贴文本 · N 行」，普通文件仍走 shortName
    const tpl = comp.slice(0, comp.indexOf('<script setup'));
    expect(tpl).toContain('pastedTextChipLabel(c.name) || shortName(c.name)');
    // 标题同样用标签（不暴露机器文件名）
    expect(tpl).toContain('c.error || `${pastedTextChipLabel(c.name) || shortName(c.name)} · ${capsuleStatusText(c)}`');
  });

  it('onPaste：剪贴板带文件优先走附件；长文本拦截后转 File 入队，不改草稿，建 File 失败只提示', () => {
    const body = fnBody(comp, 'function onPaste(e: ClipboardEvent)', 'function onDrop');
    expect(body).toContain('const files = Array.from(cd.files ?? []);');
    expect(body.indexOf('files.length > 0')).toBeGreaterThanOrEqual(0);
    expect(body.indexOf('files.length > 0')).toBeLessThan(body.indexOf('isLongPasteText('));
    expect(body).toMatch(
      /enqueueCapsules\(\s*files\.map\(\(f\) => \(\{ name: f\.name, size: f\.size, file: f \}\)\),\s*'attachment'\s*\);/
    );
    expect(body).toContain('if (!isLongPasteText(text, false))');
    expect(body).toContain('e.preventDefault();');
    expect(body).toContain('buildPastedTextMeta(text, new Date())');
    expect(body).toContain('new File([text], meta.name, { type: \'text/plain\' })');
    expect(body).toContain("enqueueCapsules([{ name: file.name, size: file.size, file }], 'attachment');");
    expect(body).toContain("pushToast('长文本转附件失败");
    // 粘贴处理不碰 draft（不把长文本塞回输入框）
    expect(body).not.toMatch(/draft\.value\s*=/);
  });
});

describe('Q10-13 ↑↓ 多步提问历史接线', () => {
  it('引入纯函数模块并通过 scopedAssistantKey(身份/作用域/工作区) 读写 localStorage', () => {
    expect(comp).toContain(
      "import { PROMPT_HISTORY_MAX, appendPromptHistory, promptHistoryDown, promptHistoryUp, readPromptHistory } from './composerHistory';"
    );
    const keyFn = fnBody(comp, 'function promptHistoryStorageKey()', 'function loadPromptHistory');
    expect(keyFn).toContain("scopedAssistantKey('promptHistory'");
    expect(keyFn).toContain('identity.value');
    expect(keyFn).toContain('getActiveScope()');
    expect(keyFn).toContain('folderWorkspace.draftFolderId');
    const remember = fnBody(comp, 'function rememberPrompt(', 'function resetHistoryNav');
    expect(remember).toContain('appendPromptHistory(');
    expect(remember).toContain('localStorage.setItem(key');
    expect(comp).toContain('readPromptHistory(localStorage.getItem(');
  });

  it('发送成功才记历史；切作用域/清草稿重置浏览态', () => {
    const onSend = fnBody(comp, 'function onSend()', '/** 发送成功后的清理');
    expect(onSend).toContain('rememberPrompt(q0);');
    // 须知门挂起时不记（还没真发）
    expect(onSend.indexOf('gatePendQ')).toBeLessThan(onSend.indexOf('rememberPrompt(q0);'));
    const gate = fnBody(comp, 'function clearGateHeld(', 'function onEditSubmit');
    expect(gate).toContain('rememberPrompt(');
    const clear = fnBody(comp, 'function clearSentDraft()', '/** 须知门同意后');
    expect(clear).toContain('resetHistoryNav();');
  });

  it('键盘：空草稿或浏览态才接管 ↑；浏览态 ↓ 往回走并恢复原草稿；进入历史抛出 preventDefault', () => {
    const onKey = fnBody(comp, 'function onKey(e: KeyboardEvent)', '/** 拖入文件夹时的指路提示');
    expect(onKey).toContain('promptHistoryUp(');
    expect(onKey).toContain('promptHistoryDown(');
    expect(onKey).toContain('const browsing = historyNav.index >= 0;');
    expect(onKey).toMatch(/draft\.value === '' \|\| browsing/);
    expect(onKey).toContain('e.preventDefault();');
    // 旧的单条召回不再存在
    expect(comp).not.toContain('turns[turns.length - 1].question');
  });
});

describe('Q10-14 + 面板文件 / 会话段接线', () => {
  it('用 filePanel.state.files 与 listConversations 组装「文件」「会话」组，保留原分组与空组不渲染', () => {
    expect(comp).toContain("import { conversationAddRows, fileAddRows } from './composerAddMenu';");
    expect(comp).toContain('listConversations({ pageNum: 1, pageSize: 20, status: \'ACTIVE\' })');
    expect(comp).toContain('fileAddRows(filePanel.state.files');
    expect(comp).toContain('conversationAddRows(addConvRows.value, props.state.threadId)');
    const groups = fnBody(comp, 'const addGroups = computed<AddGroup[]>', 'function flatAddRows');
    expect(groups).toContain("groups.push({ key: 'file', label: '文件', rows: fileRows });");
    expect(groups).toContain("groups.push({ key: 'conversation', label: '会话', rows: convRows });");
    expect(groups).toContain("key: 'data'");
    expect(groups).toContain("key: 'skill'");
    expect(groups).toContain("key: 'quick'");
    expect(groups).toContain("key: 'ref'");
    expect(comp).toContain('return groups.filter((g) => g.rows.length > 0);');
    // 文件行复用现有文件引用；会话行通知宿主打开对应会话
    expect(comp).toContain('addFileQuote({ path: f.path, version: f.version })');
    expect(comp).toContain("emit('open-conversation', c.threadId)");
    expect(comp).toContain("'open-conversation': [threadId: string];");
    // 打开面板时拉会话候选（带 60s 缓存，失败不弹全局错误）
    const toggle = fnBody(comp, 'function toggleAddPop()', '/** 四项菜单');
    expect(toggle).toContain('void loadAddConversations();');
    const loader = fnBody(comp, 'async function loadAddConversations', 'function toggleAddPop');
    expect(loader).toContain('listConversations(');
    expect(loader).toContain('addConvRows.value');
  });

  it('Workspace 接住 @open-conversation：按列表/按 threadId 取行后走 openConversation', () => {
    expect(ws).toContain('@open-conversation="onOpenConversationFromAddMenu"');
    const fn = fnBody(ws, 'async function onOpenConversationFromAddMenu', '/** 右栏整体打开');
    expect(fn).toContain('openConversation(row');
    expect(fn).toContain('getConversationByThreadSilent(');
  });
});
