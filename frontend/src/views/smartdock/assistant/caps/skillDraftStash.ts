/**
 * 技能编辑器「没保存的编辑」暂存（设置与作用域板 Q3-1：切走不弹窗、切回还在）。
 *
 * 设置壳里切作用域会把技能编辑器整个重挂载（列表要按新作用域重新取数），切分节会把它卸载，
 * 正在编辑的表单会跟着没掉。板上拍的是「切走不弹窗、各作用域数据各存各的、切回自动回到上次现场」，
 * 所以这里不弹窗：卸载时按「谁 + 哪个作用域」把表单暂存到内存，重挂载后取回来接着编。
 *
 * - key 约定 `skills:<tenantId>:<userId>:<scope>`：最后一段是作用域，前面是当前登录人。
 * - 只放内存、不进 localStorage：刷新页面就没了（刷新前由编辑器自己的 beforeunload 提醒兜底）。
 * - 一换人登录（key 的登录人段变了），上一个人留下的暂存整批清掉，不会被下一个人取到。
 */

export interface SkillEditorForm {
  skillId: string;
  displayName: string;
  description: string;
  minRole: 'member' | 'publisher' | 'admin';
  body: string;
  disabled: boolean;
}

export interface SkillEditorDraft {
  form: SkillEditorForm;
  /** 暂存那一刻的「干净基线」：取回后表单快照仍不等于它，所以照样算没保存，保存按钮可点 */
  baseline: string;
  newMode: boolean;
}

const stash = new Map<string, SkillEditorDraft>();

/** 卸载时该不该暂存：宿主开了（给了 key）+ 表单有没保存的改动 + 不是用户刚点了「离开并丢弃」的那一份 */
export function shouldStashSkillDraft(input: {
  key: string;
  dirty: boolean;
  snapshot: string;
  discardedSnapshot: string;
}): boolean {
  return !!input.key && input.dirty && input.snapshot !== input.discardedSnapshot;
}

/** 取回后该不该恢复：新建技能的草稿直接恢复；改已有技能的，要那一条还在列表里（别处删了就不恢复） */
export function isSkillDraftAlive(draft: SkillEditorDraft, existingSkillIds: readonly string[]): boolean {
  if (draft.newMode) return true;
  return existingSkillIds.includes(draft.form.skillId.trim());
}

/** 去掉最后一段（作用域）= 当前登录人，后面带冒号方便做前缀匹配 */
function ownerPrefixOf(key: string): string {
  return `${key.slice(0, key.lastIndexOf(':'))}:`;
}

/** 存一份没保存的编辑；同 key 覆盖。空 key 等于宿主没开这个功能，什么都不做 */
export function stashSkillDraft(key: string, draft: SkillEditorDraft): void {
  if (!key) return;
  const owner = ownerPrefixOf(key);
  for (const k of [...stash.keys()]) {
    if (!k.startsWith(owner)) stash.delete(k);
  }
  stash.set(key, { form: { ...draft.form }, baseline: draft.baseline, newMode: draft.newMode });
}

/** 取回并清掉（只恢复一次，之后刷新列表不会重复恢复）；没有或不该恢复的返回 null */
export function takeSkillDraft(key: string, existingSkillIds: readonly string[] = []): SkillEditorDraft | null {
  if (!key) return null;
  const hit = stash.get(key);
  if (!hit) return null;
  stash.delete(key);
  if (!isSkillDraftAlive(hit, existingSkillIds)) return null;
  return { form: { ...hit.form }, baseline: hit.baseline, newMode: hit.newMode };
}

export function hasSkillDraft(key: string): boolean {
  return !!key && stash.has(key);
}

/** 「清空本机缓存」用：只丢当前作用域那一份，别的格子不动 */
export function dropSkillDraft(key: string): void {
  if (key) stash.delete(key);
}

export function clearSkillDrafts(): void {
  stash.clear();
}

/** 当前暂存条数（测试与排障用） */
export function skillDraftCount(): number {
  return stash.size;
}
