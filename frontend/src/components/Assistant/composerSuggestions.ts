/**
 * 输入区四处问法的唯一清单（2026-12-27 智能体工作台对齐 ZCode · Q2-1）。
 *
 * 四处共用这一份 COMPOSER_SUGGESTIONS：输入框上面的快捷按钮（chip）、输入框里的灰色提示字（hint）、
 * 打 `/` 的命令（slash）、点 `+` 的快捷能力（quick）——改一处四处一起变。
 * 通用问句固定给；任务类问句（mission: true）只在后台真的打开「任务演示」模块时追加。
 */

export interface ComposerSuggestion {
  key: string;
  /** true = 只在任务模块打开时出现，模块没开四处都看不到 */
  mission?: boolean;
  chip?: { label: string; prompt: string };
  hint?: string;
  slash?: { label: string; sub: string; text: string; icon: string; pinyin: string };
  quick?: { id: string; label: string; sub: string; tile: string; tileCls: string; send: string };
}

export const COMPOSER_SUGGESTIONS: ComposerSuggestion[] = [
  {
    key: 'weekly',
    chip: { label: '帮我写份周报', prompt: '帮我写份周报' },
    hint: '试试问：帮我写份周报',
    quick: { id: 'weekly', label: '帮我写份周报', sub: '把一周进展整理成稿', tile: '周', tileCls: 'todo', send: '帮我写份周报' }
  },
  {
    key: 'summary',
    chip: { label: '总结今天的对话', prompt: '总结今天的对话' },
    hint: '试试问：总结今天的对话',
    quick: { id: 'summary', label: '总结今天的对话', sub: '把聊过的内容收成要点', tile: '总', tileCls: 'cast', send: '总结今天的对话' }
  },
  {
    key: 'skills',
    chip: { label: '看看有哪些技能', prompt: '看看有哪些技能' },
    hint: '试试问：看看有哪些技能',
    quick: { id: 'skills', label: '看看有哪些技能', sub: '列出当前能用的技能', tile: '技', tileCls: 'todo', send: '看看有哪些技能' }
  },
  {
    key: 'doc',
    chip: { label: '整理一份文档', prompt: '整理一份文档' },
    hint: '试试问：整理一份文档',
    quick: { id: 'doc', label: '整理一份文档', sub: '把材料整理成可下载的文档', tile: '文', tileCls: 'cast', send: '整理一份文档' }
  },
  {
    key: 'todo',
    mission: true,
    chip: { label: '我的待办', prompt: '我今天有哪些待办？' },
    hint: '试试问：我有哪些待办？',
    slash: { label: '/待办', sub: '今天要处理什么', text: '我今天有哪些待办？', icon: 'clipboard', pinyin: 'db' },
    quick: { id: 'todo', label: '待办速览', sub: '今天要处理什么', tile: '办', tileCls: 'todo', send: '我的待办' }
  },
  {
    key: 'overdue',
    mission: true,
    chip: { label: '谁逾期了', prompt: '我名下的任务有谁逾期了吗？' },
    hint: '试试问：谁逾期了？',
    slash: { label: '/逾期', sub: '名下逾期情况', text: '我名下的任务有谁逾期了吗？', icon: 'alarm', pinyin: 'yq' }
  },
  {
    key: 'progress',
    mission: true,
    chip: { label: '任务进度', prompt: '我发布的任务提交进度怎么样？' },
    hint: '试试问：任务进度怎么样？',
    slash: { label: '/进度', sub: '我发布的任务进度', text: '我发布的任务提交进度怎么样？', icon: 'map-pin', pinyin: 'jd' }
  },
  {
    key: 'urge',
    mission: true,
    quick: { id: 'urge', label: '该催谁了？', sub: '按截止和未交排序，挑一个催', tile: '催', tileCls: 'urge', send: '最近哪个任务该催了？' }
  }
];

/** 任务模块是否可见：只认模块目录已读且任务模块确实打开；读不到按未开处理 */
export function missionModuleVisible(input: { loaded: boolean; enabled: boolean }): boolean {
  return input.loaded === true && input.enabled === true;
}

/** 当前可见的清单（通用 + 任务模块打开时的任务问句） */
export function visibleSuggestions(missionOn: boolean): ComposerSuggestion[] {
  return COMPOSER_SUGGESTIONS.filter((s) => !s.mission || missionOn);
}

/** 输入框上面的快捷按钮 */
export function composerChips(missionOn: boolean): Array<{ label: string; prompt: string }> {
  return visibleSuggestions(missionOn)
    .filter((s) => s.chip)
    .map((s) => ({ ...s.chip! }));
}

/** 输入框里的灰色提示字（轮换词典） */
export function composerHints(missionOn: boolean): string[] {
  return visibleSuggestions(missionOn)
    .filter((s) => s.hint)
    .map((s) => s.hint!);
}

/** `/` 命令里追加的任务问句（通用问句不占 `/`；功能命令与技能列表由 Composer 自己拼） */
export function slashAskCommands(missionOn: boolean): Array<{
  label: string;
  sub: string;
  text: string;
  icon: string;
  pinyin: string;
}> {
  return visibleSuggestions(missionOn)
    .filter((s) => s.slash)
    .map((s) => ({ ...s.slash! }));
}

/** `/` 命令的拼音首字母映射（只含任务问句，和当前可见性一致） */
export function slashPinyin(missionOn: boolean): Record<string, string> {
  const out: Record<string, string> = {};
  for (const s of visibleSuggestions(missionOn)) {
    if (s.slash) out[s.slash.label] = s.slash.pinyin;
  }
  return out;
}

/** 点 `+` 弹出的「快捷能力」 */
export function quickAbilities(missionOn: boolean): Array<{
  id: string;
  label: string;
  sub: string;
  tile: string;
  tileCls: string;
  send: string;
}> {
  return visibleSuggestions(missionOn)
    .filter((s) => s.quick)
    .map((s) => ({ ...s.quick! }));
}
