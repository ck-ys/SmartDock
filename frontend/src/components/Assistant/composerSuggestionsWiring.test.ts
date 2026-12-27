import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * Q2 输入区四处问法接线守卫（2026-12-27）：
 * 快捷按钮 / 灰色提示字 / `/` 列表 / `+` 快捷能力必须接同一份 composerSuggestions 清单，
 * 模块开关取自现有 module store（任务模块开着才追加任务问句），旧 CHIPS_BY_ROLE / PHINT / teacher 死键不再回来。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8').replace(/\r\n/g, '\n');
const COMPOSER = read('Composer.vue');
const template = COMPOSER.slice(0, COMPOSER.indexOf('<script'));
const script = COMPOSER.slice(COMPOSER.indexOf('<script'), COMPOSER.indexOf('<style'));

describe('Composer 四处问法接同一份清单（Q2-1）', () => {
  it('四处都从 composerSuggestions 取，不再保留旧身份词典与 teacher 死键', () => {
    expect(script).toContain("from './composerSuggestions'");
    expect(script).toContain('composerChips(missionOn.value)');
    expect(script).toContain('composerHints(missionOn.value)');
    expect(script).toContain('slashAskCommands(missionOn.value)');
    expect(script).toContain('slashPinyin(missionOn.value)');
    expect(script).toContain('quickAbilities(missionOn.value)');
    expect(script).toContain('missionModuleVisible(');
    expect(script).not.toContain('CHIPS_BY_ROLE');
    expect(script).not.toContain('PHINT');
    expect(script).not.toContain('teacher');
    expect(script).not.toContain('待办速览');
    expect(script).not.toContain('该催谁了');
    expect(script).not.toContain("'/待办'");
    expect(script).not.toContain('我今天有哪些待办');
  });

  it('模块开关用现有 module store 的 mission 状态，挂载时没读过就拉一次', () => {
    expect(script).toContain("import { useModuleStore } from '@/store/modules/module';");
    expect(script).toContain('const moduleStore = useModuleStore();');
    expect(script).toContain("moduleStore.isEnabled('mission')");
    expect(script).toMatch(/moduleStore\.loaded[\s\S]{0,80}moduleStore\.fetch\(\)/);
  });

  it('斜杠命令保留功能命令与技能列表；任务命令分组只在模块开着时出现', () => {
    expect(script).toContain('const fn = [');
    expect(script).toContain("label: '/新会话'");
    expect(script).toContain("label: '/模型'");
    expect(script).toContain("label: '/用量'");
    expect(script).toContain("label: '/说明'");
    expect(script).toContain('mentionSkillCatalog.value.map');
    // DSFlash D-10：分组头用板上用户语言「任务问句」，不写「任务模块（已启用）」
    expect(template).toContain("it.grp === 'fn' ? '功能命令' : it.grp === 'skill' ? '技能（仅本条消息生效）' : '任务问句'");
    expect(template).not.toContain('任务模块（已启用）');
    expect(template).not.toContain('/db→待办');
    expect(template).toContain('/sm→说明');
  });
});
