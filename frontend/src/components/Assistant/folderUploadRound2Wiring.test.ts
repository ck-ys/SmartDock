/**
 * 上传编排第二轮审查回修（2026-12-20）的接线守卫。
 *
 * 语义审查席查出一批「主流程走通、边角上静默出错」的问题，主代理亲读代码逐条确认成立：
 *   · 换账号 / 切作用域只重置了项目列表：创建到一半的弹框永远停在「正在创建项目…」、最小化的进度胶囊一直挂着、
 *     没传完的批次换个账号接着发、失败时留用的任务编号带到下一个账号；
 *   · 追加到已有项目时点「开始上传」要先查任务号，这一会儿点取消 / Esc 照样开始上传，主按钮还能重复点；
 *   · 上传结束自动打开新任务时只看「人还在不在原地」：人正在等回答（会先弹「中断生成」的确认）、
 *     或者上传期间在输入框里打了字（后面的字落进新任务），照样把人拉走；
 *   · 上传弹框开着按 Esc，页面自己的处理先一步停掉生成 / 关掉侧栏；
 *   · 上一批留下的「最小化」状态传给新打开的确认弹框（Esc 不灵、不聚焦）；取消新弹框后旧进度胶囊消失；
 *     回到旧胶囊后旧批次传完没人收尾（胶囊永远「上传中」）、标题与「重试失败项」还认着后来那一轮（真机查出）；
 *   · 结算数字在「刷新列表」之后才读：刷新期间点了「重试失败项」，提示就说成「失败 0 个」；
 *   · 「没拿到项目行」时拿 200 响应里的「操作成功」当失败原因；
 *   · 项目下任务改名失败弹两条提示；
 *   · 同一项目上一批还在传又发起一批：直接中止上一批，没传完的文件既不再传也不提示；
 *   · 选了空文件夹 / 在浏览器二次确认里点了取消，没有作废上一轮。
 *
 * 这些判断都在 AssistantWorkspace.vue 的上传编排与 folderUploadStore.ts 里，这里读源码钉住；
 * 状态机部分另有真跑的行为测试（folderUploadStore.test.ts），页面行为由真机探针验证。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

// 行尾先统一成 LF：已跟踪文件在 Windows 工作区可能是 CRLF，下面按「行首的 }」找函数结尾要认 LF
const ws = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8').replace(/\r\n/g, '\n');
const store = readFileSync(resolve(__dirname, 'folderUploadStore.ts'), 'utf8').replace(/\r\n/g, '\n');
const api = readFileSync(resolve(__dirname, '../../api/smartdock/assistant/index.ts'), 'utf8').replace(/\r\n/g, '\n');

/** 取某个顶层函数的全文：从 `async function name(` 或 `function name(` 到行首的 `}` */
function fnText(name: string): string {
  let start = ws.indexOf(`async function ${name}(`);
  if (start === -1) {
    start = ws.indexOf(`function ${name}(`);
  }
  expect(start, `AssistantWorkspace.vue 里找不到函数 ${name}(`).toBeGreaterThan(-1);
  const end = ws.indexOf('\n}\n', start);
  expect(end, `${name} 的函数体没有正常结束`).toBeGreaterThan(start);
  return ws.slice(start, end + 2);
}

/** 规整：去注释 → 空白压成一个空格 → 紧贴括号 / 分号 / 逗号 / 反引号的空白去掉（实际代码与期望文字过同一个函数） */
function norm(code: string): string {
  return code
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|\s)\/\/[^\n]*$/gm, '$1')
    .replace(/\s+/g, ' ')
    .replace(/\s*([()`;,{}])\s*/g, '$1');
}

/** 从 start 起（指向函数名）取完整个调用，括号按深度配平 */
function callText(flat: string, start: number): string {
  let depth = 0;
  for (let i = flat.indexOf('(', start); i < flat.length; i++) {
    if (flat[i] === '(') {
      depth += 1;
    } else if (flat[i] === ')') {
      depth -= 1;
      if (depth === 0) {
        return flat.slice(start, i + 1);
      }
    }
  }
  throw new Error('调用文字的括号没有配平');
}

describe('换了作用域 / 账号 / 租户：上一个身份的上传一律作废', () => {
  const ABORT_BODY =
    "function abortUploadForScopeChange() { uploadRunSeq += 1; pendingFolderTaskId = ''; pendingUploadFolderId = null; " +
    "upload.visible = false; upload.plan = null; upload.nameTruncated = false; upload.usedBytes = 0; upload.threadId = ''; " +
    "upload.phase = 'confirm'; folderUploadStore.dismissAll(); uploadRounds.clear(); }";

  it('作废函数逐字对：上传轮次 +1、待复用的任务编号清掉、弹框关掉并复位、所有批次中止并清掉', () => {
    expect(norm(fnText('abortUploadForScopeChange'))).toBe(norm(ABORT_BODY));
  });

  it('切作用域（handleScopeChange）与换账号 / 换租户（syncScopeFromStore）两处都先作废上传、再重置项目列表；全文件恰好这两处调用', () => {
    for (const name of ['handleScopeChange', 'syncScopeFromStore']) {
      const flat = norm(fnText(name));
      expect(
        flat.indexOf(norm("if (props.variant === 'agent') { abortUploadForScopeChange(); folderWorkspace.reset();")),
        `${name} 里没有「先作废上传、再重置项目列表」`
      ).toBeGreaterThan(-1);
    }
    // 挂载时的那一次加载不换身份，不许调它
    expect(norm(ws).split('abortUploadForScopeChange();').length - 1).toBe(2);
    expect(fnText('handleScopeChange')).not.toContain('dismissAll');
  });
});

describe('确认弹框上的取消与重复点击', () => {
  it('确认态点取消 / Esc / 点遮罩 = 这一轮作废（上传轮次 +1）：「查任务号」晚回来也不再开始上传', () => {
    expect(norm(fnText('onUploadCancel'))).toBe(
      norm("function onUploadCancel() { if (upload.phase !== 'confirm') { return; } uploadRunSeq += 1; closeUploadDialog(); }")
    );
  });

  it('追加确认时查任务号的那一会儿挡住重复点击；查完先核「还是这一轮、作用域没变」再开始', () => {
    const flat = norm(fnText('onUploadConfirm'));
    expect(
      flat.startsWith(norm("async function onUploadConfirm(name: string) { if (upload.phase !== 'confirm' || uploadConfirmBusy) { return; }"))
    ).toBe(true);
    expect(flat).toContain(
      norm(
        "uploadConfirmBusy = true; try { threadId = await firstFolderThreadId(folderId); } finally { uploadConfirmBusy = false; } " +
          'if (run !== uploadRunSeq || !isScopeEpochCurrent(epoch)) { return; }'
      )
    );
    // 置忙只包住这一次查询：查完必须放开，否则下一次确认永远进不来
    expect(flat.split('uploadConfirmBusy = true;').length - 1).toBe(1);
    expect(flat.split('uploadConfirmBusy = false;').length - 1).toBe(1);
  });

  it('选了空文件夹 / 在浏览器的二次确认里点了取消：同样作废上一轮', () => {
    const fn = fnText('onFolderDirChange');
    const zero = /if \(files\.length === 0\) \{([\s\S]*?)\n  \}/.exec(fn);
    expect(zero, '找不到 files.length === 0 分支').toBeTruthy();
    expect(norm(zero![1])).toContain(norm('openEmptyUploadDialog(targetId); uploadRunSeq += 1; return;'));
  });
});

describe('上传结束要不要自动打开新任务', () => {
  const GUARD =
    "if (state.sending || (composerRef.value?.draftText ?? '') !== ctx.originDraftText || state.threadId !== ctx.originThreadId || " +
    'folderWorkspace.draftFolderId !== ctx.originDraftFolderId) { return; }';

  it('发起上传那一刻记下输入框里已有什么字（进上下文对象的类型）', () => {
    const flat = norm(fnText('onUploadConfirm'));
    expect(flat).toContain(norm("originDraftText: composerRef.value?.draftText ?? ''"));
    const at = norm(ws).indexOf('interface UploadSettleCtx');
    const ctxType = norm(ws).slice(at, norm(ws).indexOf('}', norm(ws).indexOf('originDraftFolderId', at)));
    expect(ctxType).toContain('originDraftText: string;');
  });

  it('人正在等回答、或上传期间输入框里的字变了：只留提示，不自动打开（判断在「打开新任务」之前）', () => {
    const flat = norm(fnText('handleUploadSettled'));
    const guardAt = flat.indexOf(norm(GUARD));
    expect(guardAt, 'handleUploadSettled 里没有「生成中 / 输入框动过字 / 人已切走就不打开」的判断').toBeGreaterThan(-1);
    const openAt = flat.indexOf(norm('await openConversation(row, { skipDraftGuard: true, navigate: true });'));
    expect(openAt).toBeGreaterThan(guardAt);
    // 「只尝试一次」的标记仍在判断之前
    expect(flat.indexOf('ctx.opened = true')).toBeLessThan(guardAt);
  });
});

describe('最小化状态与进度胶囊', () => {
  /** closeUploadDialog 里「回到在传批次的进度胶囊」那一段（逐字）：交回那一轮 → 换回上传中 */
  const RESUME_BLOCK = norm(
    "if (upload.phase === 'confirm' && folderUploadStore.resumeMinimizedInflight()) { const inflight = folderUploadStore.current; " +
      'const round = inflight ? uploadRounds.get(folderUploadKey(inflight.folderId, inflight.threadId)) : undefined; ' +
      'if (round) { uploadRunSeq += 1; round.run = uploadRunSeq; upload.mode = round.mode; upload.targetFolderId = round.folderId; ' +
      "upload.targetName = round.folderName; upload.threadId = round.threadId; upload.phase = 'uploading'; upload.visible = true; } }"
  );

  it('「最小化」只在上传阶段、且当前批次确实最小化时才传给弹框：上一批留下的最小化状态不许让新打开的确认弹框失去 Esc 与聚焦', () => {
    expect(ws).toContain(':minimized="uploadDialogMinimized"');
    expect(ws).not.toContain(':minimized="uploadMinimized"');
    const from = ws.indexOf('const uploadDialogMinimized = computed(');
    expect(from, '找不到 uploadDialogMinimized 的定义').toBeGreaterThan(-1);
    const to = ws.indexOf('const uploadDialogModal = computed(', from);
    expect(to).toBeGreaterThan(from);
    expect(norm(ws.slice(from, to))).toBe(norm("const uploadDialogMinimized = computed(() => upload.phase === 'uploading' && uploadMinimized.value);"));
  });

  it('关掉后来打开的弹框时，还有项目在后台传着（之前最小化的）就回到它的进度胶囊；回胶囊之后焦点照样接回输入框', () => {
    const flat = norm(fnText('closeUploadDialog'));
    const resumeAt = flat.indexOf(RESUME_BLOCK);
    expect(resumeAt, 'closeUploadDialog 里没有「回到在传批次的进度胶囊」').toBeGreaterThan(-1);
    expect(flat.slice(resumeAt)).toContain('composerRef.value?.focus?.();');
  });

  it('回到胶囊 = 弹框交回那一轮上传管：给它换一个新的轮次号，标题与「重试失败项」认的项目跟着换回来；认不出是哪一轮就不接', () => {
    // 2026-12-20 真机查出：只把阶段改回「上传中」不够——上一批传完时收尾仍判「弹框归新一轮」，胶囊永远停在「上传中 n/n」；
    // 标题还是后来那一轮的，「重试失败项」按后来那一轮的项目去找批次，点了没反应
    const flat = norm(fnText('closeUploadDialog'));
    const at = flat.indexOf(RESUME_BLOCK);
    expect(at, 'closeUploadDialog 里的「回到进度胶囊」必须连「交回那一轮」一起做').toBeGreaterThan(-1);
    // 「换回上传中」只许出现在「认出了那一轮」的分支里：整段逐字对过了，这里再钉全文件没有第二处绕过它
    expect(flat.split("upload.phase = 'uploading';").length - 1).toBe(1);
    expect(norm(ws)).toContain(norm('const uploadRounds = new Map<string, UploadSettleCtx>();'));
  });

  it('每一批发起上传前先登记「这一批归哪一轮」（按批次键，同项目后发起的盖前面的），登记排在发起上传之前', () => {
    const flat = norm(fnText('onUploadConfirm'));
    const setAt = flat.indexOf(norm('uploadRounds.set(folderUploadKey(folderId, threadId), ctx);'));
    expect(setAt, 'onUploadConfirm 里没有登记这一轮').toBeGreaterThan(-1);
    expect(setAt).toBeGreaterThan(flat.indexOf(norm("originDraftText: composerRef.value?.draftText ?? '' }")));
    expect(setAt).toBeLessThan(flat.indexOf('folderUploadStore.startUpload('));
    // 换了作用域 / 账号：批次全没了，登记也清（见「作废函数逐字对」）
    expect(norm(fnText('abortUploadForScopeChange'))).toContain('uploadRounds.clear();');
  });
});

describe('完成提示用的数字', () => {
  it('结算数字在第一个 await 之前先记下来，提示只用记下的数', () => {
    const flat = norm(fnText('handleUploadSettled'));
    const firstAwait = flat.search(/\bawait\b/);
    for (const line of [
      'const firstFailure = batch.failures?.[0];',
      'const failedPart = firstFailure',
      'const done = batch.done;',
      'const failed = batch.failed;',
      'const skipped = batch.skipped;'
    ]) {
      const at = flat.indexOf(line);
      expect(at, `handleUploadSettled 里没有「${line}」`).toBeGreaterThan(-1);
      expect(at, `「${line}」必须排在第一个 await 之前`).toBeLessThan(firstAwait);
    }
    expect(flat).toContain(norm('上传完成：成功 ${done} 个 / 失败 ${failed} 个 / 跳过 ${skipped} 个'));
    expect(flat).toContain(norm("failed > 0 ? 'err' : skipped > 0 ? 'info' : 'ok'"));
    for (const late of ['${batch.done}', '${batch.failed}', '${batch.skipped}']) {
      expect(flat, `提示文字不许等刷新完再读批次里的数（${late}）`).not.toContain(norm(late));
    }
  });

  it('接口没给项目行 / 项目编号：提示用固定文案，不拿 200 响应里的「操作成功」当失败原因', () => {
    const flat = norm(fnText('onUploadConfirm'));
    expect(flat, 'onUploadConfirm 里不该再读成功响应的 msg').not.toContain('res?.msg');
    expect(flat.split(norm("throw new BusinessError(500, '项目创建失败');")).length - 1, '两处都要抛固定文案的业务错误').toBe(2);
  });
});

describe('页面自己的 Esc 处理给上传弹框让位', () => {
  it('弹框整块开在页面上（没最小化成胶囊）时直接返回，排在所有页面动作之前；「是否整块开着」与传给弹框的最小化状态同源', () => {
    const flat = norm(fnText('onPageEsc'));
    const letGo = norm('if (uploadDialogModal.value) { return; }');
    const letGoAt = flat.indexOf(letGo);
    expect(letGoAt, 'onPageEsc 里没有「上传弹框开着就让开」').toBeGreaterThan(-1);
    expect(letGoAt).toBeLessThan(flat.indexOf('resolveEscAction('));
    // 两处判断必须同源：页面按「整块开着」让位，弹框按它的反面画成胶囊；各写各的就会出现「弹框没最小化、页面却不让位」
    expect(norm(ws)).toContain(norm('const uploadDialogModal = computed(() => upload.visible && !uploadDialogMinimized.value);'));
    expect(norm(ws).split('uploadDialogModal.value').length - 1).toBe(1);
    expect(norm(ws)).not.toContain('!uploadMinimized.value)');
  });
});

describe('项目下任务改名与同项目批次排队', () => {
  it('项目下的任务改名：请求标静默，失败只弹一条（后端原因或固定文案）', () => {
    expect(norm(fnText('onRenameFolderTask'))).toBe(
      norm(
        'async function onRenameFolderTask(payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo }, title: string) { ' +
          'try { await renameConversation(payload.task.id, title, { silent: true }); folderTreeRef.value?.invalidateFolder(payload.folder.id); ' +
          "void loadConversations(true); } catch (e: unknown) { pushToast(folderErrText(e, '重命名失败，请稍后再试'), 'err'); } }"
      )
    );
    // 接口封装：只有显式传 silent 才静默，别的调用方（左栏会话改名等）行为不变
    expect(norm(api)).toContain(
      norm(
        'export function renameConversation(conversationId: number | string, title: string, opts?: { silent?: boolean }) { ' +
          'return request({ url: `/assistant/conversation/${conversationId}/title`, method: \'post\', data: { title }, ' +
          'custom: opts?.silent ? { silent: true } : undefined }); }'
      )
    );
  });

  it('同一项目上一批还在传：新一批排在它后面等、不掐掉上一批；等的过程中换了账号 / 作用域就不再开始', () => {
    const flat = norm(fnText('onUploadConfirm'));
    const call = callText(flat, flat.indexOf('folderUploadStore.startUpload('));
    expect(call).toContain(norm('abandoned: () => !isScopeEpochCurrent(epoch)'));
    expect(call).toContain(norm('onSettled:'));
    const machine = norm(store);
    expect(machine).toContain(norm('while (previous && isInFlight(state.batches[key])) {'));
    expect(machine).toContain(norm('opts.abandoned?.()'));
  });
});
