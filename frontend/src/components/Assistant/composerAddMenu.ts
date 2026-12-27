/**
 * Q10-14 输入区 + 面板「文件 / 会话」段候选整理纯函数。
 * 数据源：filePanel.state.files（当前会话文件）与 listConversations（最近会话）；
 * 文件按相对路径排序去重最多 10 条；会话排除当前会话、按最近消息时间降序（同时间按创建时间降序）最多 8 条。
 */

export interface AddFileInput {
  path: string;
  version?: number | null;
}

export interface AddFileRow {
  path: string;
  label: string;
  version: number | null;
}

export interface AddConversationInput {
  id?: string | number;
  threadId?: string;
  title?: string | null;
  lastMessageTime?: string | null;
  createTime?: string | null;
}

export interface AddConversationRow {
  threadId: string;
  id?: string | number;
  title: string;
  lastMessageTime: string;
}

function baseName(path: string): string {
  const parts = String(path || '').split(/[\\/]/).filter(Boolean);
  return parts[parts.length - 1] || String(path || '');
}

export function fileAddRows(files: AddFileInput[], max = 10): AddFileRow[] {
  const seen = new Map<string, AddFileRow>();
  for (const f of files ?? []) {
    const path = String(f?.path ?? '').trim();
    if (!path || seen.has(path)) continue;
    const version = typeof f?.version === 'number' && f.version > 0 ? f.version : null;
    seen.set(path, { path, label: baseName(path), version });
  }
  return Array.from(seen.values())
    .sort((a, b) => a.path.localeCompare(b.path))
    .slice(0, Math.max(0, max));
}

function timeValue(s: string | null | undefined): number {
  const raw = String(s ?? '').trim();
  if (!raw) return 0;
  const t = Date.parse(raw.replace(' ', 'T'));
  return Number.isFinite(t) ? t : 0;
}

export function conversationAddRows(
  list: AddConversationInput[],
  currentThreadId?: string | null,
  max = 8
): AddConversationRow[] {
  const current = String(currentThreadId ?? '').trim();
  const out: AddConversationRow[] = [];
  for (const c of list ?? []) {
    const threadId = String(c?.threadId ?? '').trim();
    if (!threadId || (current && threadId === current)) continue;
    const title = String(c?.title ?? '').trim() || '未命名会话';
    out.push({
      threadId,
      id: c.id,
      title,
      lastMessageTime: String(c?.lastMessageTime ?? '')
    });
  }
  out.sort((a, b) => {
    const byMsg = timeValue(b.lastMessageTime) - timeValue(a.lastMessageTime);
    if (byMsg !== 0) return byMsg;
    const byCreate = timeValue(findCreate(list, b.threadId)) - timeValue(findCreate(list, a.threadId));
    if (byCreate !== 0) return byCreate;
    return a.title.localeCompare(b.title);
  });
  return out.slice(0, Math.max(0, max));
}

function findCreate(list: AddConversationInput[], threadId: string): string {
  const hit = (list ?? []).find((c) => String(c?.threadId ?? '').trim() === threadId);
  return String(hit?.createTime ?? '');
}
