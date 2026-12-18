import { beforeEach, describe, expect, it } from 'vitest';
import {
  clearSkillDrafts,
  dropSkillDraft,
  hasSkillDraft,
  isSkillDraftAlive,
  shouldStashSkillDraft,
  skillDraftCount,
  stashSkillDraft,
  takeSkillDraft
} from './skillDraftStash';

const BASELINE = '["demo","演示","","member","原文",false]';
/** 重挂载后列表里现有的技能 id：draft() 默认编辑的是 demo 这一条 */
const LIST = ['demo'];

function draft(body: string, skillId = 'demo') {
  return {
    form: { skillId, displayName: '演示', description: '', minRole: 'member' as const, body, disabled: false },
    baseline: BASELINE,
    newMode: false
  };
}

describe('技能编辑器没保存的编辑暂存（Q3-1：切走不弹窗、切回还在）', () => {
  beforeEach(() => clearSkillDrafts());

  it('按同一个 key 存取，取一次就清掉（重复刷新列表不会恢复两次）', () => {
    stashSkillDraft('skills:t1:u1:personal', draft('改了一半'));
    expect(hasSkillDraft('skills:t1:u1:personal')).toBe(true);
    const hit = takeSkillDraft('skills:t1:u1:personal', LIST);
    expect(hit?.form.body).toBe('改了一半');
    expect(hit?.baseline).toBe(BASELINE);
    expect(hit?.newMode).toBe(false);
    expect(hasSkillDraft('skills:t1:u1:personal')).toBe(false);
    expect(takeSkillDraft('skills:t1:u1:personal', LIST)).toBeNull();
  });

  it('各作用域各存各的：个人格子的编辑不会被团队·公司格子取走', () => {
    stashSkillDraft('skills:t1:u1:personal', draft('个人的改动'));
    expect(takeSkillDraft('skills:t1:u1:company', LIST)).toBeNull();
    expect(takeSkillDraft('skills:t1:u1:tenant', LIST)).toBeNull();
    expect(takeSkillDraft('skills:t1:u1:personal', LIST)?.form.body).toBe('个人的改动');
  });

  it('不同账号互相取不到；换人登录后一存，上一个人留下的暂存整批清掉', () => {
    stashSkillDraft('skills:t1:u1:personal', draft('上一个人的改动'));
    expect(takeSkillDraft('skills:t1:u2:personal', LIST)).toBeNull();
    expect(hasSkillDraft('skills:t1:u1:personal')).toBe(true);
    stashSkillDraft('skills:t1:u2:personal', draft('新登录人的改动'));
    expect(skillDraftCount()).toBe(1);
    expect(hasSkillDraft('skills:t1:u1:personal')).toBe(false);
    expect(takeSkillDraft('skills:t1:u2:personal', LIST)?.form.body).toBe('新登录人的改动');
  });

  it('只留当前登录人自己的：同一账号别的作用域的暂存不动', () => {
    stashSkillDraft('skills:t1:u1:personal', draft('A'));
    stashSkillDraft('skills:t1:u1:company', draft('B'));
    stashSkillDraft('skills:t1:u1:tenant', draft('C'));
    expect(skillDraftCount()).toBe(3);
    expect(takeSkillDraft('skills:t1:u1:company', LIST)?.form.body).toBe('B');
    expect(hasSkillDraft('skills:t1:u1:personal')).toBe(true);
    expect(hasSkillDraft('skills:t1:u1:tenant')).toBe(true);
  });

  it('存的是副本：存完再改原对象，取回的还是存进去那一刻的内容', () => {
    const d = draft('原文');
    stashSkillDraft('skills:t1:u1:personal', d);
    d.form.body = '存完以后被外面改了';
    d.baseline = '被外面改了';
    const hit = takeSkillDraft('skills:t1:u1:personal', LIST);
    expect(hit?.form.body).toBe('原文');
    expect(hit?.baseline).toBe(BASELINE);
  });

  it('「清空本机缓存」可以只丢掉当前作用域那一份，别的格子不受影响', () => {
    stashSkillDraft('skills:t1:u1:personal', draft('A'));
    stashSkillDraft('skills:t1:u1:company', draft('B'));
    dropSkillDraft('skills:t1:u1:personal');
    expect(hasSkillDraft('skills:t1:u1:personal')).toBe(false);
    expect(hasSkillDraft('skills:t1:u1:company')).toBe(true);
  });

  it('空 key 一律不存不取（宿主没给 draftKey 时等于没开这个功能）', () => {
    stashSkillDraft('', draft('A'));
    expect(skillDraftCount()).toBe(0);
    expect(takeSkillDraft('')).toBeNull();
    expect(hasSkillDraft('')).toBe(false);
  });

  it('编辑的那条技能已经不在列表里（别处删了）：取回时丢掉，不恢复', () => {
    stashSkillDraft('skills:t1:u1:personal', draft('改了一半', 'weekly-report'));
    expect(takeSkillDraft('skills:t1:u1:personal', ['demo', 'other'])).toBeNull();
    // 取过即清，不会下次又冒出来
    expect(hasSkillDraft('skills:t1:u1:personal')).toBe(false);
  });

  it('新建到一半的草稿不需要在列表里，照样恢复', () => {
    stashSkillDraft('skills:t1:u1:personal', { ...draft('# 新技能', 'brand-new'), newMode: true });
    const hit = takeSkillDraft('skills:t1:u1:personal', []);
    expect(hit?.newMode).toBe(true);
    expect(hit?.form.skillId).toBe('brand-new');
  });
});

describe('卸载时该不该暂存', () => {
  const base = { key: 'skills:t1:u1:personal', dirty: true, snapshot: '["demo","演示","","member","改了",false]', discardedSnapshot: '' };

  it('有没保存的改动就暂存', () => {
    expect(shouldStashSkillDraft(base)).toBe(true);
  });

  it('表单没改过（不脏）不暂存：干净状态回来自动选第一行即可', () => {
    expect(shouldStashSkillDraft({ ...base, dirty: false })).toBe(false);
  });

  it('宿主没给 key（旧后台）不暂存：那边本来就走路由离开前弹窗', () => {
    expect(shouldStashSkillDraft({ ...base, key: '' })).toBe(false);
  });

  it('用户刚点了「离开并丢弃」：同样内容的表单不再暂存；丢弃之后又改过才暂存', () => {
    expect(shouldStashSkillDraft({ ...base, discardedSnapshot: base.snapshot })).toBe(false);
    expect(shouldStashSkillDraft({ ...base, snapshot: `${base.snapshot}x`, discardedSnapshot: base.snapshot })).toBe(true);
  });
});

describe('取回后该不该恢复', () => {
  it('改已有技能：那一条还在列表里才恢复（skillId 两头的空格不算）', () => {
    const d = draft('改了', 'weekly-report');
    expect(isSkillDraftAlive(d, ['weekly-report', 'demo'])).toBe(true);
    expect(isSkillDraftAlive(d, ['demo'])).toBe(false);
    expect(isSkillDraftAlive({ ...d, form: { ...d.form, skillId: ' weekly-report ' } }, ['weekly-report'])).toBe(true);
  });

  it('新建到一半：列表里有没有同名都恢复', () => {
    const d = { ...draft('# 新', 'brand-new'), newMode: true };
    expect(isSkillDraftAlive(d, [])).toBe(true);
    expect(isSkillDraftAlive(d, ['brand-new'])).toBe(true);
  });
});
