import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (p: string) => fs.readFileSync(p, 'utf8');
const COMPOSER = read(path.resolve(HERE, 'Composer.vue'));
const USE = read(path.resolve(HERE, 'useAssistant.ts'));
const API = read(path.resolve(HERE, '../../api/smartdock/assistant/index.ts'));
const scriptOf = (src: string) => src.slice(src.indexOf('<script setup'), src.indexOf('</script>'));
const templateOf = (src: string) => src.slice(0, src.indexOf('<script setup'));

describe('Q15 消息级 $ 技能 mention 接线（源码守卫）', () => {
  it('$ / ¥ / ￥ 触发全宽技能面板，只列 available && enabled；IME 组合态不误触', () => {
    const comp = scriptOf(COMPOSER);
    expect(comp).toContain('detectSkillTrigger(v, caret)');
    expect(comp).toContain('filterMentionSkills(mentionSkillCatalog.value, trig.query)');
    expect(comp).toContain('const mentionSkillCatalog = computed(() => skillCatalogForRole.value.filter((s) => isSkillUsable(s)));');
    expect(comp).toContain("cmd.mode = 'skill';");
    expect(comp).toContain("text: '__MENTION__:' + sk.id");
    expect(comp).toContain('function onCompositionStart()');
    expect(comp).toContain('if (composing) {');
    expect(comp).toContain('if (isImeComposing(e)) {');
    const tpl = templateOf(COMPOSER);
    expect(tpl).toContain('@compositionstart="onCompositionStart"');
    expect(tpl).toContain('@compositionend="onCompositionEnd"');
    // / 与 @ 优先，$ 只在 else 分支；三者互斥（skillTrigger 在 slash/at 分支清空）
    const sync = comp.slice(comp.indexOf('function syncCmd()'), comp.indexOf('function closeCmd()'));
    expect(sync).toContain("if (v.startsWith('/'))");
    expect(sync).toContain("} else if (v.startsWith('@'))");
    expect(sync).toContain('const trig = detectSkillTrigger(v, caret);');
    expect(sync.indexOf('detectSkillTrigger')).toBeGreaterThan(sync.indexOf("v.startsWith('/')"));
    expect(sync.indexOf('detectSkillTrigger')).toBeGreaterThan(sync.indexOf("v.startsWith('@')"));
    expect(sync).toMatch(/skillTrigger\.value = null;[\s\S]*?} else if \(v\.startsWith\('@'\)\)/);
  });

  it('选中后插入本条消息 chip（可多个、可移除）；/ 技能段与 $ 面板复用同一动作；Esc 关闭回焦', () => {
    const tpl = templateOf(COMPOSER);
    expect(tpl).toContain('v-if="mentionChips.length" class="mention-chips"');
    expect(tpl).toContain('v-for="sk in mentionChips"');
    expect(tpl).toContain('@click.stop="removeMentionChip(sk.id)"');
    expect(tpl).toContain('技能（仅本条消息生效）');
    const comp = scriptOf(COMPOSER);
    expect(comp).toContain('function selectMentionSkill(id: string)');
    expect(comp).toContain('applySkillMention(draft.value, skillTrigger.value)');
    expect(comp).toContain('const nextIds = addMentionId(ids, id);');
    expect(comp).toContain('function removeMentionChip(id: string)');
    expect(comp).toContain("if (it.text.startsWith('__MENTION__:'))");
    expect(comp).toMatch(/if \(it\.text\.startsWith\('__MENTION__:'\)\) \{[\s\S]*?selectMentionSkill\(id\);/);
    expect(comp).not.toContain('__SKILL__');
    const onKey = comp.slice(comp.indexOf('function onKey('), comp.indexOf('function onDrop('));
    expect(onKey).toContain('closeCmd();');
    expect(onKey).toContain('nextTick(() => taRef.value?.focus());');
    // Q15：技能面板 Tab / Space 也能插入；IME 组合态在 onKey 入口直接返回
    expect(onKey).toContain("e.key === 'Tab' || e.key === ' '");
    expect(onKey).toContain("cmd.mode === 'skill'");
    expect(onKey.indexOf('isImeComposing(e)')).toBeLessThan(onKey.indexOf('cmdPick()'));
  });

  it('请求携带 mentionedSkillIds: string[]（每条消息独立，不继承）；旧 skillId 通道与旧蓝胶囊已清', () => {
    const comp = scriptOf(COMPOSER);
    const fwd = comp.slice(comp.indexOf('function fwdProps()'), comp.indexOf('function onInput()'));
    expect(fwd).toContain('mentionFwd(mentionChips.value.map((s) => s.id))');
    const onSend = comp.slice(comp.indexOf('function onSend()'), comp.indexOf('/* / 与 @ 命令菜单'));
    expect(onSend).toContain('fwdProps()');
    expect(onSend).toContain('mentionChips.value = [];');
    expect(comp).toContain('removeLegacySkillKeys(localStorage)');
    expect(comp).not.toContain('readSkillId');
    expect(comp).not.toContain('writeSkillId');
    expect(comp).not.toContain('skillCur');
    expect(templateOf(COMPOSER)).not.toContain('skillCur');
    // useAssistant：不再读旧会话级技能，也不在任何通道注入 skillId；mentionedSkillIds 在 ...fwd 之后清洗截断
    expect(USE).not.toContain('currentSkillId');
    expect(USE).not.toContain('readSkillId');
    expect(USE).not.toMatch(/skillId\s*:/);
    const run = USE.slice(USE.indexOf('forwardedProps: {'));
    expect(run.indexOf('...fwd,')).toBeGreaterThan(-1);
    expect(run.indexOf('mentionedSkillIds: (fwd.mentionedSkillIds as string[]).slice(0, 5)')).toBeGreaterThan(
      run.indexOf('...fwd,')
    );
    // 会话类型不回退到旧会话级 skillId 字段（技能管理接口的 skillId 是另一回事）
    const conv = API.slice(API.indexOf('export interface AssistantConversation'), API.indexOf('export interface AssistantMessage'));
    expect(conv).not.toContain('skillId');
  });
});
