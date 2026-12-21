/**
 * 输入区草稿保护与一次性暂存（项目工作区契约 §10，2026-12-20）。
 *
 * 纯 TypeScript，不碰 DOM / 网络：
 * - hasUnsavedDraft：判断输入区有没有「未发内容」（非空白文字，或任意待发送附件 / 胶囊）。
 * - carry：换项目时把文字临时带走，新空白草稿就绪后放回（取一次即清空）。
 * - kept：切走时选择「保留草稿」存下来，等用户回到空白新任务时手动恢复 / 丢弃。
 * carry 与 kept 分开存，互不影响；两份暂存都只认存的那个登录身份（见 DraftOwner）。
 */

export interface DraftGuardSnapshot {
  text: string;
  attachments: unknown[];
  capsules: unknown[];
}

export interface DraftGuardInput {
  text: string;
  attachments?: readonly unknown[];
  capsules?: readonly unknown[];
}

/** 有未发内容 = 输入框有非空白文字，或任意待发送附件 / 胶囊（含解析中 / 上传中 / 失败的） */
export function hasUnsavedDraft(input: DraftGuardInput): boolean {
  if (typeof input.text === 'string' && input.text.trim() !== '') {
    return true;
  }
  if ((input.attachments?.length ?? 0) > 0) {
    return true;
  }
  if ((input.capsules?.length ?? 0) > 0) {
    return true;
  }
  return false;
}

function cloneSnapshot(snapshot: DraftGuardSnapshot): DraftGuardSnapshot {
  return {
    text: snapshot.text,
    attachments: snapshot.attachments.slice(),
    capsules: snapshot.capsules.slice()
  };
}

/**
 * 暂存归属人 = 当前的登录身份（租户 + 用户号）。暂存只放在这份页面的内存里，同一个标签页换了账号登录
 * （改密成功回登录页那条路不刷新页面）内存不会清：所以存的时候记下是谁存的，取的时候只认同一个人，
 * 别人碰过就作废（2026-12-20 阶段 4 审查真机查出：下一个账号能看到并恢复上一个账号的草稿）。
 * 身份不做任何回落——租户 / 用户号都空就是「不知道是谁」，不会拿上一次登录的人顶上。
 */
export interface DraftOwner {
  tenantId?: string | number | null;
  userId?: string | number | null;
}

interface DraftSlot {
  draft: DraftGuardSnapshot | null;
  /** 存这份草稿的人（租户:用户）；没有草稿时为空串 */
  owner: string;
}

function ownerKey(owner: DraftOwner | null | undefined): string {
  return `${String(owner?.tenantId ?? '').trim()}:${String(owner?.userId ?? '').trim()}`;
}

function put(slot: DraftSlot, snapshot: DraftGuardSnapshot | null, owner: DraftOwner): void {
  slot.draft = snapshot ? cloneSnapshot(snapshot) : null;
  slot.owner = snapshot ? ownerKey(owner) : '';
}

/** 不是存草稿的那个人来取：作废、返回 null（不给看，也不留给任何人） */
function claimable(slot: DraftSlot, owner: DraftOwner | null | undefined): boolean {
  if (slot.draft && slot.owner !== ownerKey(owner)) {
    slot.draft = null;
    slot.owner = '';
    return false;
  }
  return slot.draft !== null;
}

const carrySlot: DraftSlot = { draft: null, owner: '' };
const keptSlot: DraftSlot = { draft: null, owner: '' };

/** 存入一次性暂存（换项目后自动恢复文字用）；传 null 清空 */
export function setCarry(snapshot: DraftGuardSnapshot | null, owner: DraftOwner): void {
  put(carrySlot, snapshot, owner);
}

/** 取出一次性暂存并清空；没有、或不是这个人存的，返回 null */
export function takeCarry(owner: DraftOwner): DraftGuardSnapshot | null {
  if (!claimable(carrySlot, owner)) {
    return null;
  }
  const got = carrySlot.draft as DraftGuardSnapshot;
  carrySlot.draft = null;
  carrySlot.owner = '';
  return cloneSnapshot(got);
}

/** 存入「保留草稿」暂存（等用户回空白新任务时恢复 / 丢弃）；传 null 清空 */
export function setKept(snapshot: DraftGuardSnapshot | null, owner: DraftOwner): void {
  put(keptSlot, snapshot, owner);
}

/** 取出「保留草稿」并清空；没有、或不是这个人保留的，返回 null */
export function takeKept(owner: DraftOwner): DraftGuardSnapshot | null {
  if (!claimable(keptSlot, owner)) {
    return null;
  }
  const got = keptSlot.draft as DraftGuardSnapshot;
  keptSlot.draft = null;
  keptSlot.owner = '';
  return cloneSnapshot(got);
}

/** 只看「保留草稿」暂存，不清空；没有、或不是这个人保留的，返回 null */
export function peekKept(owner: DraftOwner): DraftGuardSnapshot | null {
  if (!claimable(keptSlot, owner)) {
    return null;
  }
  return cloneSnapshot(keptSlot.draft as DraftGuardSnapshot);
}

/**
 * 恢复保留的草稿时，输入区里已经有新写的内容：两边都留，不许拿旧的盖掉新的。
 * 文字：保留的在前、新写的接在后（空一行）；附件与胶囊：保留的在前、现有的接在后。
 * 哪一边只有空白文字就不占位。调用方负责别打断正在上传的现有胶囊。
 */
export function mergeKeptDraft(kept: DraftGuardSnapshot, current: DraftGuardInput): DraftGuardSnapshot {
  const text = [kept.text, current.text]
    .map((t) => (typeof t === 'string' ? t : ''))
    .filter((t) => t.trim() !== '')
    .join('\n\n');
  return {
    text,
    attachments: [...kept.attachments, ...(current.attachments ?? [])],
    capsules: [...kept.capsules, ...(current.capsules ?? [])]
  };
}
