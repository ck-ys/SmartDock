/**
 * 上传结束时页面怎么收尾（2026-12-20 阶段 4 审查的真机探针 stage4/live/review-live-2.mjs RVW-4 查出）。
 *
 * 真机上出现过：上传文件夹时点「最小化」→ 人切到另一条任务里打字 → 上传一结束，页面被换成新建的项目任务、
 * 摘要弹框盖住页面、接着打的字落进新任务的输入框。施工计划两处明文：F2-5「异步返回时若已切走，不自动打开 /
 * 不覆盖状态」、H16「上传不锁死页面，顶部提示不挡关键内容」。
 *
 * 同日补审又查出一条（真机探针 stage4/live/review-live-10.mjs）：上传 A → 最小化 → 接着上传 B，A 传完一个字不出，
 * A 里有文件失败也一个字不出——原先收尾函数第一行就是「新一轮上传一发起就整段丢弃」。现在的口径：
 *   · 弹框 / 气泡 / 焦点归最新一轮上传，旧批次不碰；
 *   · 但「传完了 / 有文件失败」的提示、项目下任务列表的刷新，每个批次结束时都要做，不管它是不是最新一轮。
 *
 * 这些判断都在 AssistantWorkspace.vue 的上传编排里，没有可单独导入的函数，这里用源码接线守卫钉住；
 * 行为本身由真机探针验证（修前红 → 修后绿）。
 *
 * 2026-12-20 第二轮审查回修改了三处口径（本文件跟着改，理由写在各条用例里）：
 *   · 结算数字挪到第一个 await 之前先记下来（刷新列表期间点「重试失败项」会把失败数清零）；
 *   · 「没拿到项目行」不再拿 200 响应里的 msg（恒为「操作成功」）当失败原因；
 *   · 自动打开新任务的判断加上「人正在等回答」「上传期间输入框里的字变了」两种情况。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

// 行尾先统一成 LF：已跟踪文件在 Windows 工作区可能是 CRLF，下面按「行首的 }」找函数结尾要认 LF
const src = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8').replace(/\r\n/g, '\n');

/** 取某个顶层函数的全文：从 `async function name(` 到行首的 `}`（函数体里的 `}` 都有缩进，不会误配） */
function fnText(name: string): string {
  const start = src.indexOf(`async function ${name}(`);
  expect(start, `AssistantWorkspace.vue 里找不到 async function ${name}(`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}\n', start);
  expect(end, `${name} 的函数体没有正常结束`).toBeGreaterThan(start);
  return src.slice(start, end + 2);
}

/**
 * 规整：去注释 → 空白压成一个空格 → 紧贴括号 / 分号 / 逗号 / 反引号的空白去掉。
 * 实际代码与期望文字都过同一个函数，所以换行与缩进怎么改都不影响逐字比对；这几个符号旁边的空白在下面的文字里没有语义。
 */
function norm(code: string): string {
  return code
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|\s)\/\/[^\n]*$/gm, '$1')
    .replace(/\s+/g, ' ')
    .replace(/\s*([()`;,{}])\s*/g, '$1');
}

/** 从 start 起（指向函数名）取完整个调用，括号按深度配平；调用文字里的括号都是全角的，不会干扰 */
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

/** 完成提示：真机探针按「上传完成：成功 N 个 / 失败 M 个 / 跳过 K 个」找提示；红 = 有失败，蓝 = 有跳过，绿 = 全成功 */
const TOAST_HEAD = "pushToast(`「${ctx.folderName || '项目'}」上传完成：";
// 提示里的数字用前面记下来的 done / failed / skipped，不再直接读批次（第二轮回修）
const TOAST_CALL =
  "pushToast(`「${ctx.folderName || '项目'}」上传完成：成功 ${done} 个 / 失败 ${failed} 个 / 跳过 ${skipped} 个${failedPart}`, failed > 0 ? 'err' : skipped > 0 ? 'info' : 'ok')";
const SUPERSEDED_RETURN = 'if (superseded || ctx.run !== uploadRunSeq) { return; }';

/** 收尾函数从开头到完成提示之前：整段逐字对。多一个提前 return（比如「不是最新一轮就 return」）、少一个守卫、关弹框挪出「最小化」判断都会红 */
const SETTLED_HEAD =
  "async function handleUploadSettled(batch: FolderUploadBatch, ctx: UploadSettleCtx) { if (!isScopeEpochCurrent(ctx.epoch)) { return; } " +
  // 结算数字（首个失败、成功 / 失败 / 跳过数）必须赶在第一个 await 之前记下来
  'const firstFailure = batch.failures?.[0]; ' +
  "const failedPart = firstFailure ? `（${firstFailure.name ? firstFailure.name + '：' : ''}${firstFailure.reason || '上传失败'}）` : ''; " +
  'const done = batch.done; const failed = batch.failed; const skipped = batch.skipped; ' +
  'const superseded = ctx.run !== uploadRunSeq; ' +
  "if (!superseded) { upload.phase = 'settled'; if (batch.minimized === true) { closeUploadDialog(); } } " +
  'const folderId = folderKey(batch.folderId ?? ctx.folderId) ?? ctx.folderId; ' +
  'folderWorkspace.invalidateInfo(folderId); folderTreeRef.value?.invalidateFolder(folderId); ' +
  'await loadConversations(true); if (!isScopeEpochCurrent(ctx.epoch)) { return; } ' +
  'folderTreeRef.value?.invalidateFolder(folderId);';

describe('上传结束时页面怎么收尾（接线守卫）', () => {
  it('发起上传那一刻记下人在哪：当前任务号 + 新任务草稿所属的项目', () => {
    const body = fnText('onUploadConfirm');
    expect(body).toMatch(/originThreadId: state\.threadId,/);
    expect(body).toMatch(/originDraftFolderId: folderWorkspace\.draftFolderId/);
    // 这两项要进上下文对象的类型里，不能只是写了没人读
    const ctxType = src.slice(src.indexOf('interface UploadSettleCtx'), src.indexOf('\n}\n', src.indexOf('interface UploadSettleCtx')));
    expect(ctxType).toContain('originThreadId: string | null;');
    expect(ctxType).toContain('originDraftFolderId: string | null;');
  });

  it('收尾的前半段逐字对：只认「作用域变了」才整段丢弃；最小化的批次在第一个 await 之前关弹框；刷新完再核一次作用域', () => {
    const flat = norm(fnText('handleUploadSettled'));
    const toastAt = flat.indexOf(norm(TOAST_HEAD));
    expect(toastAt, 'handleUploadSettled 里没有「上传完成」这句提示').toBeGreaterThan(-1);
    expect(flat.slice(0, toastAt)).toBe(norm(SETTLED_HEAD));
    // 最小化批次关弹框必须赶在第一个 await 之前（弹框的阶段一变就会按「没最小化」画出来）
    const closeAt = flat.indexOf('closeUploadDialog()');
    const firstAwait = flat.search(/\bawait\b/);
    expect(closeAt).toBeGreaterThan(-1);
    expect(firstAwait).toBeGreaterThan(closeAt);
    // 整个函数里只关这一次弹框
    expect(flat.split('closeUploadDialog()').length - 1).toBe(1);
  });

  it('完成提示不吞：它排在「不是最新一轮就到此为止」之前，提示文字与红 / 蓝 / 绿三档也钉住', () => {
    const flat = norm(fnText('handleUploadSettled'));
    const toastAt = flat.indexOf(norm(TOAST_HEAD));
    expect(toastAt).toBeGreaterThan(-1);
    const call = callText(flat, toastAt);
    expect(call).toBe(norm(TOAST_CALL));
    // 提示这句以「;」收尾，后面紧跟「弹框 / 焦点 / 右栏归最新一轮」
    const after = flat.slice(toastAt + call.length);
    expect(after.startsWith(norm(';' + SUPERSEDED_RETURN))).toBe(true);
    // 刷新右栏、自动打开新任务都在这道判断之后
    const refreshAt = after.indexOf(norm('filePanel.refreshList({ force: true })'));
    const openAt = after.indexOf(norm('await openConversation(row, { skipDraftGuard: true, navigate: true });'));
    expect(refreshAt).toBeGreaterThan(0);
    expect(openAt).toBeGreaterThan(refreshAt);
  });

  it('创建项目失败：调用方自己弹一条提示并退回确认步骤（请求标了静默，全局不会再弹第二条；所以这里不能不弹）', () => {
    const flat = norm(fnText('onUploadConfirm'));
    const failAt = flat.indexOf(norm("pushToast(folderErrText(e, '项目创建失败，请稍后再试'), 'err');"));
    expect(failAt, 'onUploadConfirm 里没有「项目创建失败」的提示').toBeGreaterThan(-1);
    // 提示之前先把弹框退回确认步骤，用户才能改名重试；人已经另起一轮时不弹
    const head = flat.slice(0, failAt);
    expect(head.endsWith(norm("} catch (e: unknown) { if (run !== uploadRunSeq) { return; } upload.phase = 'confirm';"))).toBe(true);
  });

  it('接口没给项目行 / 项目编号：抛固定文案的业务错误（200 响应里的 msg 恒为「操作成功」，不许拿它当失败原因；普通 Error 的文字会被兜底盖掉，也不许抛）', () => {
    const flat = norm(fnText('onUploadConfirm'));
    const thrown = norm("throw new BusinessError(500, '项目创建失败');");
    expect(flat.split(thrown).length - 1, '「没拿到项目行」「没拿到项目编号」两处都要抛业务错误').toBe(2);
    // 2026-12-20 第二轮回修：原先写的是 res?.msg || '项目创建失败'——走到这个分支说明接口返回的是 200，msg 是「操作成功」
    expect(flat, '不许读成功响应里的 msg 当失败原因').not.toContain('res?.msg');
    expect(flat, '不许再抛普通 Error（它的文字会被兜底文案盖掉）').not.toContain('throw new Error(res?.msg');
    expect(norm(src), '要先把 BusinessError 引进来').toContain(norm("import { BusinessError } from '@/utils/businessError';"));
  });

  it('上传期间人切到别的任务 / 别的项目、正在等回答、或在输入框里动过字：结束时只留提示，不自动打开新任务（且只尝试一次，重试后再次结束也不拉）', () => {
    const flat = norm(fnText('handleUploadSettled'));
    // 2026-12-20 第二轮回修：判断里加了「正在等回答」「输入框里的字和发起上传时不一样」两种情况
    const guard = norm(
      "if (state.sending || (composerRef.value?.draftText ?? '') !== ctx.originDraftText || state.threadId !== ctx.originThreadId || folderWorkspace.draftFolderId !== ctx.originDraftFolderId) {"
    );
    const guardAt = flat.indexOf(guard);
    expect(guardAt, 'handleUploadSettled 里没有「人已经切走就 return」的守卫').toBeGreaterThan(-1);
    const openAt = flat.indexOf(norm('await openConversation(row, { skipDraftGuard: true, navigate: true });'));
    expect(openAt, 'handleUploadSettled 里找不到打开新任务的那一行').toBeGreaterThan(guardAt);
    // 守卫到「打开新任务」之间必须真的 return，不能只是写了个条件
    expect(flat.slice(guardAt, openAt)).toContain('return;');
    // 「只尝试一次」的标记在守卫之前就置上：切走的那次结束消耗掉这次机会
    const markAt = flat.indexOf('ctx.opened = true');
    expect(markAt).toBeGreaterThan(-1);
    expect(markAt).toBeLessThan(guardAt);
    // 打开新任务也是异步的：回来先核「还是这一轮、作用域没变」，再显示右栏文件面板
    expect(flat.slice(openAt)).toContain(
      norm(
        'await openConversation(row, { skipDraftGuard: true, navigate: true }); if (ctx.run !== uploadRunSeq || !isScopeEpochCurrent(ctx.epoch)) { return; } if (state.threadId === ctx.threadId && fpWide.value) {'
      )
    );
  });
});
