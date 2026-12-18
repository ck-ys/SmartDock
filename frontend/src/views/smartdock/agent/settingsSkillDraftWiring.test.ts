import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 设置壳里技能编辑器的「没保存的编辑」接线守卫（设置与作用域板 Q3-1 + Q4）。
 * 板上拍的是：切走不弹窗、各作用域数据各存各的、切回自动回到上次现场。
 * 设置壳切作用域 / 切分节会把 SkillLibrary 整个卸载，所以要按「谁 + 哪个作用域」暂存再取回，
 * 既不弹窗也不静默丢（2026-12-11 回归审查 P1-A1 同族：编辑中切节不能静默丢）。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../..');

function read(...parts: string[]): string {
  return fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');
}

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('设置壳内技能编辑：切作用域 / 切分节不弹窗也不丢（Q3-1）', () => {
  const lib = read('src/views/smartdock/assistant/caps/SkillLibrary.vue');
  const panel = read('src/views/smartdock/agent/SettingsCapabilityPanel.vue');
  const settings = read('src/views/smartdock/agent/settings.vue');

  it('SkillLibrary 卸载时：有没保存的编辑就按 draftKey 暂存；加载完列表后取回一次', () => {
    expect(lib).toContain("from './skillDraftStash'");
    expect(lib).toContain('draftKey?: string');
    const unmount = fnBody(lib, 'onBeforeUnmount(() => {', '});');
    expect(unmount).toContain('shouldStashSkillDraft({ key: props.draftKey ?? \'\', dirty: dirty.value, snapshot: snapshot(), discardedSnapshot })');
    expect(unmount).toContain('stashSkillDraft(props.draftKey ?? \'\',');
    expect(unmount).toContain('baseline: baseline.value');
    expect(unmount).toContain('newMode: newMode.value');
    const load = fnBody(lib, 'async function load() {', '/** 一键开启模块后重读');
    expect(load).toContain('const draft = takeSkillDraft(');
    expect(load).toContain('rows.value.map((r) => r.skillId)');
    expect(load).toContain('baseline.value = draft.baseline');
  });

  it('用户点了「离开并丢弃」（离开设置页）就不再暂存；丢弃后又改过才重新暂存', () => {
    const confirm = fnBody(lib, 'async function confirmLeaveIfDirty()', 'async function confirmOpenSkill(');
    expect(confirm).toContain('discardedSnapshot = snapshot()');
    expect(lib).toContain('onBeforeRouteLeave(');
  });

  it('能力面板把 draftKey 透传给 SkillLibrary，设置页按 tenantId:userId:scope 生成', () => {
    expect(panel).toContain('draftKey?: string');
    expect(panel).toContain(':draft-key="draftKey"');
    expect(settings).toContain(':draft-key="capDraftKey"');
    expect(settings).toContain('const capDraftKey = computed(() => `skills:${scopeKey(identity.value, scope.value)}`)');
  });

  it('切作用域 / 切分节不弹未保存确认（selectScope 另由 settingsShellWiring 守卫）', () => {
    const goSection = fnBody(settings, 'function goSection(', '/** 业务走向板 Q3-1');
    expect(goSection).not.toContain('ElMessageBox');
    expect(goSection).not.toContain('.confirm(');
    expect(goSection).not.toContain('confirmLeave');
  });

  it('「清空本机缓存」把当前作用域暂存的编辑一起丢掉，别的格子不动', () => {
    const clear = fnBody(settings, 'async function onClearScopeCache()', '/** 分节状态跟地址');
    expect(clear).toContain('dropSkillDraft(capDraftKey.value)');
    expect(settings).toContain("import { dropSkillDraft } from '@/views/smartdock/assistant/caps/skillDraftStash';");
  });
});

describe('设置壳内嵌改密与搜索收口（Q4 / Q5）', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');

  it('改密表单内嵌：点关闭只收起表单，不关整个页签', () => {
    expect(settings).toContain('<ResetPwd embedded @close="pwdOpen = false" />');
    expect(settings).not.toContain('<ResetPwd />');
  });

  it('搜索索引不再有外跳地址（旧 to 字段已删）：选中只走设置内分节，不再 router.push', () => {
    const choose = fnBody(settings, 'function chooseSearch(', 'function onSearchHotkey(');
    // 只拦 "r.to" 拦不住 "(r as unknown as { to?: string }).to" 这类改写（变异 M14 实测漏过），按属性访问与推路由两种写法一起拦
    expect(choose).not.toMatch(/\.to\b/);
    expect(choose).not.toContain('router.push(');
    expect(choose).toContain('goSection(r.section)');
    expect(read('src/views/smartdock/agent/settingsSearch.ts')).not.toContain('to?: string');
  });
});
