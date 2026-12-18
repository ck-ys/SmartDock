import { afterEach, describe, expect, it } from 'vitest';
import {
  ATTACH_ACCEPT,
  ATTACH_SUFFIXES,
  UPLOAD_TIMEOUT_MS,
  capsuleStatusText,
  claimAttachmentSlot,
  classifyUploadError,
  createCapsules,
  draftConversationSucceeded,
  failCapsule,
  isUploadsBusy,
  patchCapsule,
  validateAttachmentFile,
  xhrUpload,
  type UploadCapsule
} from './attachmentQueue';

const MB = 1024 * 1024;

class FakeXhr {
  static instances: FakeXhr[] = [];
  timeout = 0;
  status = 0;
  responseText = '';
  upload: { onprogress?: (e: { lengthComputable: boolean; loaded: number; total: number }) => void } = {};
  onerror: (() => void) | null = null;
  ontimeout: (() => void) | null = null;
  onabort: (() => void) | null = null;
  onload: (() => void) | null = null;
  aborted = false;
  openedUrl = '';
  sentBody: unknown = null;
  constructor() {
    FakeXhr.instances.push(this);
  }
  open(_method: string, url: string) {
    this.openedUrl = url;
  }
  setRequestHeader() {
    /* noop */
  }
  send(body: unknown) {
    this.sentBody = body;
  }
  abort() {
    this.aborted = true;
    this.onabort?.();
  }
  finish(status: number, responseText: string) {
    this.status = status;
    this.responseText = responseText;
    this.onload?.();
  }
  triggerTimeout() {
    this.ontimeout?.();
  }
}

const originalXhr = (globalThis as unknown as { XMLHttpRequest?: unknown }).XMLHttpRequest;

function installFakeXhr() {
  (globalThis as unknown as { XMLHttpRequest?: unknown }).XMLHttpRequest = FakeXhr;
  FakeXhr.instances = [];
}

afterEach(() => {
  const g = globalThis as unknown as { XMLHttpRequest?: unknown };
  if (originalXhr === undefined) {
    delete g.XMLHttpRequest;
  } else {
    g.XMLHttpRequest = originalXhr;
  }
  FakeXhr.instances = [];
});

describe('Q13 上传胶囊状态机与错误归类', () => {
  it('.ppt accept 与白名单一致：附件 input accept 从白名单生成，不含 .ppt', () => {
    expect(ATTACH_SUFFIXES).toEqual(['docx', 'xlsx', 'pptx', 'pdf', 'txt']);
    expect(ATTACH_ACCEPT).toBe('.docx,.xlsx,.pptx,.pdf,.txt');
    expect(ATTACH_ACCEPT).not.toContain('.ppt,');
    const bad = validateAttachmentFile({ name: '旧稿.ppt', size: 1024 });
    expect(bad).toMatchObject({ ok: false, kind: 'type' });
    expect((bad as { message: string }).message).toContain('.ppt');
  });

  it('类型与大小前置校验区分原因', () => {
    expect(validateAttachmentFile({ name: '表.xlsx', size: 1 * MB })).toEqual({ ok: true });
    expect(validateAttachmentFile({ name: '大.pdf', size: 11 * MB })).toMatchObject({ ok: false, kind: 'oversize' });
    expect(validateAttachmentFile({ name: '没扩展名', size: 10 })).toMatchObject({ ok: false, kind: 'type' });
  });

  it('四态流转：等待会话 → 上传中（百分比） → 就绪 / 失败（原因+可重试），移除即不在列表', () => {
    const wait = createCapsules([{ name: 'a.docx', size: 100 }], 'attachment', { needSession: true });
    expect(wait).toHaveLength(1);
    expect(wait[0].phase).toBe('waiting-session');
    expect(capsuleStatusText(wait[0])).toContain('等待会话');
    let list: UploadCapsule[] = patchCapsule(wait, wait[0].id, { phase: 'uploading', progress: 42 });
    expect(capsuleStatusText(list[0])).toBe('上传中 42%');
    expect(isUploadsBusy(list)).toBe(true);
    list = patchCapsule(list, list[0].id, { phase: 'ready', progress: 100 });
    expect(capsuleStatusText(list[0])).toBe('已就绪');
    expect(isUploadsBusy(list)).toBe(false);
    list = failCapsule(list, list[0].id, { status: 413, msg: '文件超过 50 MB 上限' });
    expect(list[0].phase).toBe('failed');
    expect(list[0].errorKind).toBe('oversize');
    expect(capsuleStatusText(list[0])).toContain('失败');
    // 移除即从列表消失（胶囊自带 ×）
    const removed = list.filter((c) => c.id !== list[0].id);
    expect(removed).toHaveLength(0);
  });

  it('错误区分草稿 / 无权 / 超限 / 类型 / 网络', () => {
    expect(classifyUploadError({ status: 404, msg: '草稿会话未创建' }).kind).toBe('draft');
    expect(classifyUploadError({ status: 404, msg: '会话不存在或无权访问' }).kind).toBe('unauthorized');
    expect(classifyUploadError({ status: 403, msg: '无权访问' }).kind).toBe('unauthorized');
    expect(classifyUploadError({ status: 413, msg: '超过上限' }).kind).toBe('oversize');
    expect(classifyUploadError({ msg: '不支持的扩展名 .exe' }).kind).toBe('type');
    expect(classifyUploadError({ code: 'ERR_NETWORK', message: 'Network Error' }).kind).toBe('network');
    expect(classifyUploadError(new TypeError('Failed to fetch')).kind).toBe('network');
    expect(classifyUploadError({ status: 500, msg: '未知错误' }).kind).toBe('unknown');
    expect(classifyUploadError({ status: 404, msg: '会话不存在' }).message).not.toContain('无权访问');
  });

  it('多条文件各自独立进度，忙态汇总（发送键据此禁用/排队）', () => {
    const list = createCapsules(
      [
        { name: 'a.docx', size: 100 },
        { name: 'b.pdf', size: 200 }
      ],
      'attachment',
      { needSession: false }
    );
    expect(list.map((c) => c.phase)).toEqual(['uploading', 'uploading']);
    expect(isUploadsBusy(list)).toBe(true);
    const done = patchCapsule(patchCapsule(list, list[0].id, { phase: 'ready', progress: 100 }), list[1].id, {
      phase: 'ready',
      progress: 100
    });
    expect(done.map(capsuleStatusText)).toEqual(['已就绪', '已就绪']);
    expect(isUploadsBusy(done)).toBe(false);
  });

  it('多选附件逐个领取名额：空会话一次选 4 个，前 3 个受理、第 4 个超限（不把同批兄弟算进去）', () => {
    const list = createCapsules(
      [
        { name: 'a.docx', size: 10 },
        { name: 'b.docx', size: 10 },
        { name: 'c.docx', size: 10 },
        { name: 'd.docx', size: 10 }
      ],
      'attachment',
      { needSession: false }
    );
    let current: UploadCapsule[] = list;
    const accepted: boolean[] = [];
    for (const c of list) {
      const claim = claimAttachmentSlot(current, c.id, 0, 3);
      accepted.push(claim.ok);
      current = claim.list;
    }
    expect(accepted).toEqual([true, true, true, false]);

    // 已有 2 个会话附件时，再选 2 个只受理 1 个
    const two = createCapsules(
      [
        { name: 'e.docx', size: 10 },
        { name: 'f.docx', size: 10 }
      ],
      'attachment',
      { needSession: false }
    );
    const first = claimAttachmentSlot(two, two[0].id, 2, 3);
    const second = claimAttachmentSlot(first.list, two[1].id, 2, 3);
    expect(first.ok).toBe(true);
    expect(second.ok).toBe(false);

    // 失败胶囊不占名额，可让后续胶囊继续领取
    const failed = patchCapsule(current, list[0].id, { phase: 'failed' });
    const retake = claimAttachmentSlot(failed, list[3].id, 0, 3);
    expect(retake.ok).toBe(true);
    // 名额已被后续胶囊占满时，重试旧胶囊（slotClaimed 仍为真）也必须重新校验并拒绝
    const retrying = patchCapsule(retake.list, list[0].id, { phase: 'uploading' });
    expect(claimAttachmentSlot(retrying, list[0].id, 0, 3).ok).toBe(false);
  });

  it('XHR 上传设置明确超时：超时回调触发后 reject ETIMEDOUT，不再永不 settle', async () => {
    installFakeXhr();
    const progress: number[] = [];
    const p = xhrUpload({
      url: '/resource/oss/upload',
      headers: { Authorization: 'Bearer test' },
      body: new FormData(),
      onProgress: (pct) => progress.push(pct)
    });
    const xhr = FakeXhr.instances[0];
    expect(xhr.openedUrl).toBe('/resource/oss/upload');
    expect(xhr.timeout).toBe(UPLOAD_TIMEOUT_MS);
    expect(xhr.timeout).toBeGreaterThan(0);
    xhr.upload.onprogress?.({ lengthComputable: true, loaded: 50, total: 100 });
    expect(progress).toEqual([50]);
    const rejected = expect(p).rejects.toMatchObject({ code: 'ETIMEDOUT', msg: '上传超时' });
    xhr.triggerTimeout();
    await rejected;
    expect(classifyUploadError({ code: 'ETIMEDOUT', msg: '上传超时' }).message).toContain('超时');
  });

  it('XHR 上传可中止：移除胶囊 abort 后 Promise 立即 reject，底层 xhr.abort() 被调用', async () => {
    installFakeXhr();
    const ctrl = new AbortController();
    const p = xhrUpload({
      url: '/assistant/workspace/file/upload',
      headers: { 'X-Thread-Id': 't1' },
      body: new FormData(),
      signal: ctrl.signal
    });
    const xhr = FakeXhr.instances[0];
    expect(xhr.aborted).toBe(false);
    const rejected = expect(p).rejects.toMatchObject({ code: 'ABORT_ERR' });
    ctrl.abort();
    expect(xhr.aborted).toBe(true);
    await rejected;

    const already = new AbortController();
    already.abort();
    await expect(
      xhrUpload({ url: '/x', headers: {}, body: new FormData(), signal: already.signal })
    ).rejects.toMatchObject({ code: 'ABORT_ERR' });
    expect(FakeXhr.instances).toHaveLength(1);
  });

  it('草稿会话响应必须真有会话行：code=200 但 data 空/缺行都不算成功', () => {
    expect(draftConversationSucceeded({ code: 200, data: { id: 7, threadId: 't1' } }, 't1')).toBe(true);
    expect(draftConversationSucceeded({ code: 200, data: { threadId: 't1' } }, 't1')).toBe(true);
    expect(draftConversationSucceeded({ code: 200, data: { id: 7, threadId: 'other' } }, 't1')).toBe(true);
    expect(draftConversationSucceeded({ code: 200, data: null }, 't1')).toBe(false);
    expect(draftConversationSucceeded({ code: 200, data: {} }, 't1')).toBe(false);
    expect(draftConversationSucceeded({ code: 200 }, 't1')).toBe(false);
    expect(draftConversationSucceeded({ code: 200, data: { threadId: 'other' } }, 't1')).toBe(false);
    expect(draftConversationSucceeded({ code: 500, data: { id: 7 } }, 't1')).toBe(false);
  });

  it('上传错误归类不放宽成单独 payload：普通 payload 错误不算超限，明确超限短语/413 才算', () => {
    expect(classifyUploadError({ status: 500, msg: 'invalid payload' }).kind).not.toBe('oversize');
    expect(classifyUploadError({ msg: '解析 payload 失败' }).kind).not.toBe('oversize');
    expect(classifyUploadError({ status: 413, msg: 'anything' }).kind).toBe('oversize');
    expect(classifyUploadError({ status: 400, msg: 'payload too large' }).kind).toBe('oversize');
    expect(classifyUploadError({ status: 400, msg: 'Request Entity Too Large' }).kind).toBe('oversize');
    expect(classifyUploadError({ status: 400, msg: 'entity too large' }).kind).toBe('oversize');
    expect(classifyUploadError({ status: 400, msg: '文件超过 10MB' }).kind).toBe('oversize');
  });
});
