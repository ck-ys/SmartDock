/**
 * Q15（2026-12-15 拍板）消息级技能提及：$ / ¥ / ￥ 在行首或空白后触发，
 * 只列 available && enabled 的技能；选中后删除触发词、由输入区 chip 展示并随消息上行 mentionedSkillIds。
 * 纯函数无 DOM 依赖，Composer 只做事件接线与请求拼接。
 */
export interface MentionSkill {
  id: string;
  name: string;
  desc?: string;
  available?: boolean;
  enabled?: boolean;
  disabledReason?: string;
}

export interface SkillTrigger {
  start: number;
  end: number;
  trigger: '$' | '¥' | '￥';
  query: string;
}

export const MAX_MENTIONS_PER_MESSAGE = 5;

const TRIGGER_CHARS = ['$', '¥', '￥'];

/** 输入法组合态（候选未上屏）：不弹面板，避免中文输入法把 ￥ 半成品当触发 */
export function isImeComposing(e: { isComposing?: boolean; keyCode?: number }): boolean {
  return e.isComposing === true || e.keyCode === 229;
}

/** 取光标前最后一个空白后的 token；仅当 token 以 $ / ¥ / ￥ 开头且位于行首或空白后时触发 */
export function detectSkillTrigger(text: string, caret: number): SkillTrigger | null {
  if (!text) {
    return null;
  }
  const pos = Math.max(0, Math.min(text.length, caret));
  const before = text.slice(0, pos);
  let start = pos;
  while (start > 0 && !/\s/.test(before[start - 1])) {
    start -= 1;
  }
  // 触发词后不允许出现空白（否则已输入完成，面板应关闭）
  const token = before.slice(start);
  if (!token || !TRIGGER_CHARS.includes(token[0])) {
    return null;
  }
  if (/\s/.test(token)) {
    return null;
  }
  return {
    start,
    end: pos,
    trigger: token[0] as SkillTrigger['trigger'],
    query: token.slice(1)
  };
}

/** 缺省字段（旧后端/静态兜底）按可用处理；只有明确不可用或停用才剔除 */
export function isSkillUsable(s: { available?: boolean; enabled?: boolean }): boolean {
  return s.available !== false && s.enabled !== false;
}

export function filterMentionSkills<T extends MentionSkill>(skills: T[], query: string): T[] {
  const kw = query.trim().toLowerCase();
  return skills.filter((s) => {
    if (!s || typeof s.id !== 'string' || !s.id || !isSkillUsable(s)) {
      return false;
    }
    if (!kw) {
      return true;
    }
    return `${s.name ?? ''} ${s.id} ${s.desc ?? ''}`.toLowerCase().includes(kw);
  });
}

/** 选中技能后删掉触发词 token；紧贴后文时补一个空格避免粘连 */
export function applySkillMention(text: string, trigger: SkillTrigger): { text: string; caret: number } {
  const before = text.slice(0, trigger.start);
  const after = text.slice(trigger.end);
  if (after && !/^\s/.test(after)) {
    return { text: before + ' ' + after, caret: before.length };
  }
  return { text: before + after, caret: before.length };
}

/** 一条消息最多 5 个技能，去重保序 */
export function addMentionId(ids: string[], id: string): string[] {
  if (!id || ids.includes(id)) {
    return ids.slice();
  }
  if (ids.length >= MAX_MENTIONS_PER_MESSAGE) {
    return ids.slice();
  }
  return [...ids, id];
}

export function removeMentionId(ids: string[], id: string): string[] {
  return ids.filter((x) => x !== id);
}

/** 请求契约：消息级技能 ID 列表；空列表不上行字段（下一条消息不继承） */
export function mentionFwd(ids: string[]): { mentionedSkillIds?: string[] } {
  if (!ids.length) {
    return {};
  }
  return { mentionedSkillIds: ids.slice(0, MAX_MENTIONS_PER_MESSAGE) };
}
