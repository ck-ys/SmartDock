import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

/**
 * Q7 命令面板接线守卫（2026-12-27）：纯函数在 agentPalette.test.ts；
 * 这里钉住「左栏搜索行顺序 / 面板挂载 / 全局快捷键 / 复用会话列表接口」确实接上。
 */
const HERE = resolve(__dirname);
const read = (rel: string) => readFileSync(resolve(HERE, rel), 'utf8');
const workspace = read('AssistantWorkspace.vue');
const palette = read('AgentCommandPalette.vue');

const tplOf = (src: string) => src.slice(0, src.indexOf('<script setup'));
const scriptOf = (src: string) => src.slice(src.indexOf('<script setup'), src.indexOf('</script>'));

describe('Q7 左栏搜索行与面板挂载', () => {
  it('顺序：新任务 → 搜索 → 导航（专家 / 自动化 / 能力中心 / 扩展市场）；显示 搜索 与快捷键', () => {
    const tpl = tplOf(workspace);
    const newAt = tpl.indexOf('class="ag-new"');
    const searchAt = tpl.indexOf('class="ag-search"');
    const navAt = tpl.indexOf('<AgentSideNav');
    expect(newAt).toBeGreaterThan(-1);
    expect(searchAt).toBeGreaterThan(newAt);
    expect(navAt).toBeGreaterThan(searchAt);
    expect(tpl).toContain('>搜索</span>');
    expect(tpl).toContain('{{ paletteKeyLabel }}');
  });

  it('先记按键和点击，草稿确认通过才记回焦起点，迟到的会话不能抢走焦点', () => {
    const script = scriptOf(workspace);
    for (const event of ['keydown', 'pointerdown']) {
      expect(script).toContain(`document.addEventListener('${event}', cancelPaletteFocus, true)`);
      expect(script).toContain(`document.removeEventListener('${event}', cancelPaletteFocus, true)`);
    }
    expect(script).toContain('version !== paletteFocusVersion');
    expect(script).toMatch(
      /confirmDraftChange\('switch'\)[\s\S]*?const focusVersion = paletteFocusVersion;[\s\S]*?openingGuard\.commit\(mySeq\);[\s\S]*?if \(opts\.focusChat\) focusPaletteChat\(focusVersion\)/
    );
  });

  it('从手机侧栏搜索新任务后，收起侧栏不能把焦点从聊天区抢回历史按钮', () => {
    const script = scriptOf(workspace);
    const side = script.slice(script.indexOf('watch(sideOpen')).split('onMounted(')[0];
    expect(side).toContain('else if (!mainRef.value?.contains(document.activeElement))');
    expect(side).toContain("document.querySelector<HTMLElement>('.dcs-as-session .side-toggle')?.focus()");
  });

  it('面板只挂在工作台壳上，左栏搜索行 / 面板回传都能打开新任务和会话', () => {
    expect(workspace).toContain('<AgentCommandPalette');
    expect(workspace).toContain('v-if="variant === \'agent\'"');
    expect(workspace).toContain('@new-task="onPaletteNewTask"');
    expect(workspace).toContain('@open-conversation="onPaletteOpenConversation"');
    expect(workspace).toContain('paletteOpen.value = true');
  });
});

describe('Q7 命令面板', () => {
  it('全局监听 Cmd/Ctrl+K 用捕获阶段并 preventDefault（输入框聚焦时也生效）', () => {
    const script = scriptOf(palette);
    expect(script).toContain('isPaletteShortcut(');
    expect(script).toContain("window.addEventListener('keydown', onWindowKeydown, true)");
    expect(script).toContain('event.preventDefault()');
    expect(script).not.toContain('event.target');
    expect(palette).toContain('placeholder="搜索会话、命令…"');
    expect(palette).toContain('inputRef.value?.focus()');
  });

  it('命令 / 最近任务分组、空态与键盘操作都在', () => {
    expect(palette).toContain('命令');
    expect(palette).toContain('最近任务');
    expect(palette).toContain('没有匹配的会话或命令');
    expect(palette).toContain('Esc 关闭');
    expect(palette).toContain('moveActive(1)');
    expect(palette).toContain('selectActive');
  });

  it('DSFlash D-21：combobox ARIA（aria-controls / aria-activedescendant）+ 选项 id 与扁平序号一致 + 关闭还原焦点', () => {
    expect(palette).toContain('role="combobox"');
    expect(palette).toContain('aria-controls="acp-listbox"');
    expect(palette).toContain(':aria-activedescendant="activeOptionId"');
    expect(palette).toContain('id="acp-listbox"');
    expect(palette).toContain('const activeOptionId = computed(');
    expect(palette).toContain('`acp-opt-${activeIndex.value}`');
    expect(palette).toContain(`:id="'acp-opt-' + idx"`);
    expect(palette).toContain(`:id="'acp-opt-' + (activeOffset + i)"`);
    // 面板统一处理键盘，当前选项可聚焦，不用 button 的默认回车再触发一次。
    expect(palette).not.toMatch(/<button[^>]*role="option"/);
    expect(palette.match(/role="option"/g)?.length).toBe(2);
    expect(palette).toContain('document.activeElement instanceof HTMLElement');
    expect(palette).toContain('function restoreFocus()');
    expect(palette).toContain("if (target.isConnected && typeof target.focus === 'function')");
    const watchOpen = scriptOf(palette).slice(scriptOf(palette).indexOf('() => props.modelValue'));
    expect(watchOpen).toContain('restoreFocus();');
  });

  it('会话搜索复用会话列表接口（带 keyword，只列 ACTIVE），命令走纯函数按权限生成', () => {
    const script = scriptOf(palette);
    expect(script).toContain('listConversations(');
    expect(script).toContain("status: 'ACTIVE'");
    expect(script).toContain('keyword: q');
    expect(script).toContain('buildWorkspaceCommands(');
    expect(script).toContain('filterPaletteCommands(');
    expect(script).toContain('filterPaletteConversations(');
    expect(script).toContain("emit('new-task')");
    expect(script).toContain("emit('open-conversation'");
  });
});
