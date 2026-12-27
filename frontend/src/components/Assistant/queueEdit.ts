/**
 * Q10-01 / Q10-21：编辑排队消息（编辑态暂存草稿 + 原位替换）与队列调序。
 * 纯函数：不碰 Vue、不碰网络。
 */
export interface QueueEditItem {
  text: string;
  pendingId: number;
}

export interface QueueEditState {
  /** 正在编辑的队列下标（原位替换用） */
  index: number;
  /** 目标项的 pendingId（下标漂移时按它对齐，避免改错条目） */
  pendingId: number;
  /** 目标项进入编辑态时的原文（提交前不丢） */
  text: string;
  /** 用户中间正在打的草稿（暂存起来，不入队、不自动发；取消 / 提交后原样恢复） */
  stashDraft: string;
}

export interface BeginQueueEditResult<T extends QueueEditItem> {
  /** 队列原样保留（目标项留在原位，不删也不挪） */
  queue: T[];
  editing: QueueEditState | null;
  /** 回填进输入框的文本（目标项原文）；空串=下标无效 */
  editText: string;
}

/** 进入编辑态：目标项留在队列原位，正在打的草稿暂存，不入队。 */
export function beginQueueEdit<T extends QueueEditItem>(
  queue: T[],
  index: number,
  draft = ''
): BeginQueueEditResult<T> {
  if (!Number.isInteger(index) || index < 0 || index >= queue.length) {
    return { queue, editing: null, editText: '' };
  }
  const item = queue[index];
  return {
    queue,
    editing: { index, pendingId: item.pendingId, text: item.text, stashDraft: draft ?? '' },
    editText: item.text
  };
}

export interface SubmitQueueEditResult<T extends QueueEditItem> {
  queue: T[];
  editing: null;
  /** 原草稿（交回输入框恢复） */
  restoredDraft: string;
}

/** 提交编辑：按 pendingId 优先定位、否则用原下标，原位替换文本；不落到队尾。 */
export function submitQueueEdit<T extends QueueEditItem>(
  queue: T[],
  editing: QueueEditState | null,
  newText: string
): SubmitQueueEditResult<T> {
  if (!editing) {
    return { queue, editing: null, restoredDraft: '' };
  }
  let at = queue.findIndex((x) => x.pendingId === editing.pendingId);
  if (at < 0 && editing.index >= 0 && editing.index < queue.length) {
    at = editing.index;
  }
  const next = at >= 0 ? queue.map((x, i) => (i === at ? { ...x, text: newText } : x)) : queue;
  return { queue: next, editing: null, restoredDraft: editing.stashDraft };
}

/** 取消编辑：队列不变，恢复进入编辑前暂存的草稿。 */
export function cancelQueueEdit(editing: QueueEditState | null): { restoredDraft: string } {
  return { restoredDraft: editing?.stashDraft ?? '' };
}

/** 队列调序：上移 delta=-1 / 下移 delta=1；越界原样返回。 */
export function moveQueueItem<T extends QueueEditItem>(queue: T[], index: number, delta: number): T[] {
  const target = index + delta;
  if (!Number.isInteger(index) || index < 0 || index >= queue.length || target < 0 || target >= queue.length || delta === 0) {
    return queue;
  }
  const next = queue.slice();
  const [item] = next.splice(index, 1);
  next.splice(target, 0, item);
  return next;
}
