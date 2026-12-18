import { describe, expect, it } from 'vitest';
import {
  addMentionId,
  applySkillMention,
  detectSkillTrigger,
  filterMentionSkills,
  isImeComposing,
  mentionFwd,
  removeMentionId,
  type MentionSkill
} from './skillMention';

const SKILLS: MentionSkill[] = [
  { id: 'data-reading', name: '数据解读', desc: '把数字讲成人话', available: true, enabled: true },
  { id: 'create-mission', name: '创建任务', desc: '建任务草稿', available: false, enabled: true, disabledReason: '模块未启用' },
  { id: 'disabled-skill', name: '停用技能', desc: '停用的', available: true, enabled: false },
  { id: 'urge-wording', name: '催办话术', desc: '写催办提醒', available: true, enabled: true }
];

describe('Q15 消息级技能 $ 触发解析', () => {
  it('行首或空白后的 $ 触发，¥ / ￥ 全角半角别名同样触发，并带出已输入关键字', () => {
    expect(detectSkillTrigger('$', 1)).toMatchObject({ start: 0, end: 2 - 1, trigger: '$', query: '' });
    expect(detectSkillTrigger('$数据', 3)).toMatchObject({ start: 0, end: 3, trigger: '$', query: '数据' });
    expect(detectSkillTrigger('帮我 $催办看看', 6)).toEqual({ start: 3, end: 6, trigger: '$', query: '催办' });
    expect(detectSkillTrigger('第一行\n¥数据', 8)).toMatchObject({ start: 4, trigger: '¥', query: '数据' });
    expect(detectSkillTrigger('  ￥创', 4)).toMatchObject({ start: 2, trigger: '￥', query: '创' });
  });

  it('非行首/非空白后不触发（词中/标点后），触发词后跟空格则关闭', () => {
    expect(detectSkillTrigger('abc$def', 7)).toBeNull();
    expect(detectSkillTrigger('你好。$数据', 7)).toBeNull();
    expect(detectSkillTrigger('$数据 ', 4)).toBeNull();
    expect(detectSkillTrigger('普通文本', 4)).toBeNull();
  });

  it('输入法组合态不触发（$ / ￥ 半成品不打开面板）', () => {
    expect(isImeComposing({ isComposing: true })).toBe(true);
    expect(isImeComposing({ isComposing: false, keyCode: 229 })).toBe(true);
    expect(isImeComposing({ isComposing: false, keyCode: 13 })).toBe(false);
  });

  it('过滤只列 available && enabled 的技能，空格子串匹配名称/描述', () => {
    expect(filterMentionSkills(SKILLS, '').map((s) => s.id)).toEqual(['data-reading', 'urge-wording']);
    expect(filterMentionSkills(SKILLS, '数据').map((s) => s.id)).toEqual(['data-reading']);
    expect(filterMentionSkills(SKILLS, '任务')).toEqual([]);
    // 缺省 available/enabled 视为可用（兼容旧后端）
    expect(filterMentionSkills([{ id: 'legacy', name: '旧技能', desc: '' }], '').map((s) => s.id)).toEqual(['legacy']);
  });

  it('选中后删掉触发词与关键字，保留前后文本；一条消息可带多个可去重可移除', () => {
    const trig = detectSkillTrigger('帮我 $数据 看看', 6)!;
    expect(trig.query).toBe('数据');
    const r = applySkillMention('帮我 $数据 看看', trig);
    expect(r.text).toBe('帮我  看看');
    expect(r.caret).toBe(3);
    // 紧贴后文时补空格
    const t2 = detectSkillTrigger('$数据看板', 3)!;
    expect(applySkillMention('$数据看板', t2).text).toBe(' 看板');
    let ids: string[] = [];
    ids = addMentionId(ids, 'data-reading');
    ids = addMentionId(ids, 'urge-wording');
    ids = addMentionId(ids, 'data-reading');
    expect(ids).toEqual(['data-reading', 'urge-wording']);
    expect(removeMentionId(ids, 'data-reading')).toEqual(['urge-wording']);
    expect(mentionFwd(ids)).toEqual({ mentionedSkillIds: ['data-reading', 'urge-wording'] });
    expect(mentionFwd([])).toEqual({});
    // 每条消息最多 5 个技能，保序截断
    const many = ['a', 'b', 'c', 'd', 'e', 'f'].reduce(addMentionId, []);
    expect(many).toHaveLength(5);
  });
});
