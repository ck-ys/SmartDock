import { describe, expect, it } from 'vitest';
import {
  COMPOSER_SUGGESTIONS,
  composerChips,
  composerHints,
  slashAskCommands,
  slashPinyin,
  quickAbilities,
  missionModuleVisible,
  visibleSuggestions
} from './composerSuggestions';

const GENERAL_LABELS = ['帮我写份周报', '总结今天的对话', '看看有哪些技能', '整理一份文档'];
const TASK_LABELS = ['我的待办', '谁逾期了', '任务进度'];

describe('输入区四处问法唯一清单（Q2-1）', () => {
  it('通用问句固定给：快捷按钮 / 灰色提示字 / 快捷能力四处同一组', () => {
    expect(composerChips(false).map((c) => c.label)).toEqual(GENERAL_LABELS);
    expect(composerHints(false)).toEqual(GENERAL_LABELS.map((x) => `试试问：${x}`));
    expect(quickAbilities(false).map((q) => q.label)).toEqual(GENERAL_LABELS);
    // 通用问句不占 / 命令：/ 只保留功能命令与技能列表
    expect(slashAskCommands(false)).toEqual([]);
  });

  it('任务模块没开时，四处都看不到待办 / 逾期 / 进度 / 催办', () => {
    const all = JSON.stringify({
      chips: composerChips(false),
      hints: composerHints(false),
      slash: slashAskCommands(false),
      pinyin: slashPinyin(false),
      quick: quickAbilities(false)
    });
    for (const banned of ['待办', '逾期', '进度', '催办', '催谁']) {
      expect(all).not.toContain(banned);
    }
  });

  it('任务模块打开时才追加：3 个快捷按钮 + /待办 /逾期 /进度 + 2 个快捷能力', () => {
    expect(composerChips(true).map((c) => c.label)).toEqual([...GENERAL_LABELS, ...TASK_LABELS]);
    expect(slashAskCommands(true).map((c) => c.label)).toEqual(['/待办', '/逾期', '/进度']);
    expect(slashPinyin(true)).toEqual({ '/待办': 'db', '/逾期': 'yq', '/进度': 'jd' });
    expect(quickAbilities(true).map((q) => q.label)).toEqual([...GENERAL_LABELS, '待办速览', '该催谁了？']);
    // 提示字也追加任务问句（同一份清单派生）
    expect(composerHints(true).length).toBeGreaterThan(composerHints(false).length);
  });

  it('四处都从同一份 COMPOSER_SUGGESTIONS 派生（改一处四处一起变）', () => {
    const visible = visibleSuggestions(true);
    expect(visible).toEqual(COMPOSER_SUGGESTIONS.filter((s) => !s.mission || true));
    expect(composerChips(true)).toEqual(visible.filter((s) => s.chip).map((s) => ({ ...s.chip })));
    expect(composerHints(true)).toEqual(visible.filter((s) => s.hint).map((s) => s.hint));
    expect(slashAskCommands(true)).toEqual(visible.filter((s) => s.slash).map((s) => ({ ...s.slash })));
    expect(quickAbilities(true)).toEqual(visible.filter((s) => s.quick).map((s) => ({ ...s.quick })));
  });

  it('任务模块可见性：只有模块目录已读且任务模块确实打开才算', () => {
    expect(missionModuleVisible({ loaded: true, enabled: true })).toBe(true);
    expect(missionModuleVisible({ loaded: true, enabled: false })).toBe(false);
    expect(missionModuleVisible({ loaded: false, enabled: true })).toBe(false);
    expect(missionModuleVisible({ loaded: false, enabled: false })).toBe(false);
  });
});
