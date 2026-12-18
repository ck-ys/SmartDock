import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
const ws = read('AssistantWorkspace.vue');
const drawer = read('AssistantDrawer.vue');
const store = read('useAssistant.ts');
const composer = read('Composer.vue');
const msgflow = read('MsgFlow.vue');

function fnBody(src: string, name: string): string {
  const asyncAt = src.indexOf(`async function ${name}(`);
  const syncAt = src.indexOf(`function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

/** B2 加载期禁发 / 防串 threadId / 骨架 接线守卫 */
describe('B2 会话加载中：opening 守卫与加载骨架接线', () => {
  it('两个宿主都接 createOpeningGuard，并在确认之后才 begin、applyHistory 后 commit、失败时 fail', () => {
    for (const [name, src] of [
      ['AssistantWorkspace.vue', ws],
      ['AssistantDrawer.vue', drawer]
    ] as const) {
      expect(src, name).toContain('createOpeningGuard');
      expect(src, name).toMatch(/createOpeningGuard(?:<[^>]+>)?\(\{/);
    }
    const wsOpen = fnBody(ws, 'openConversation');
    expect(wsOpen).toContain('openingGuard.begin(');
    expect(wsOpen.indexOf('interruptGuard.proceed')).toBeLessThan(wsOpen.indexOf('openingGuard.begin('));
    expect(wsOpen).toContain('openingGuard.commit(mySeq)');
    expect(wsOpen).toContain('openingGuard.fail(mySeq)');
    expect(wsOpen.indexOf('applyHistory(')).toBeLessThan(wsOpen.indexOf('openingGuard.commit(mySeq)'));

    const fpOpen = fnBody(drawer, 'onFpOpen');
    expect(fpOpen).toContain('openingGuard.begin(');
    expect(fpOpen.indexOf('interruptGuard.proceed')).toBeLessThan(fpOpen.indexOf('openingGuard.begin('));
    expect(fpOpen).toContain('openingGuard.commit(mySeq)');
    expect(fpOpen).toContain('openingGuard.fail(mySeq)');
    expect(fpOpen.indexOf('applyHistory(')).toBeLessThan(fpOpen.indexOf('openingGuard.commit(mySeq)'));
  });

  it('两个宿主新建会话时取消 opening，并清掉旧的 openSeq/fpOpenSeq 改用守卫代数', () => {
    const wsNew = fnBody(ws, 'onNewSession');
    expect(wsNew).toContain('openingGuard.cancel()');
    expect(ws).not.toContain('let openSeq = 0;');
    expect(ws).toContain('openingGuard.seq');
    expect(drawer).not.toContain('let fpOpenSeq = 0;');
    expect(drawer).toContain('openingGuard.seq');
    expect(fnBody(drawer, 'guardedNewSession')).toContain('openingGuard.cancel()');
  });

  it('单例状态机加 opening：send/queueGo/queueResume 在加载期拦截，reset 清位，newSession 支持 skipStop', () => {
    expect(store).toMatch(/interface AssistantState \{[\s\S]{0,300}opening: boolean/);
    expect(store).toContain('opening: false');
    expect(store).toContain("from './assistantOpening'");
    const send = fnBody(store, 'send');
    expect(send).toContain('shouldBlockSendForOpening(state.opening)');
    expect(send.indexOf('shouldBlockSendForOpening(state.opening)')).toBeLessThan(send.indexOf('state.gateDone'));
    const reset = fnBody(store, 'resetForNewSession');
    expect(reset).toContain('state.opening = false');
    const newSession = fnBody(store, 'newSession');
    expect(newSession).toContain('skipStop');
  });

  it('两个宿主 onSend 顶部拦加载期发送；状态传给 Composer/MsgFlow', () => {
    expect(fnBody(ws, 'onSend')).toMatch(/function onSend[\s\S]{0,260}shouldBlockSendForOpening\(state\.opening\)/);
    expect(fnBody(drawer, 'onSend')).toMatch(/function onSend[\s\S]{0,260}shouldBlockSendForOpening\(state\.opening\)/);
    expect(ws).toContain(':state="state"');
    expect(drawer).toContain(':state="state"');
  });

  it('Composer：加载期禁用发送/停止态/队列快捷入口，回车/按钮/快捷发送都被拦', () => {
    expect(composer).toContain("from './assistantOpening'");
    expect(composer).toContain('const opening = computed(() => props.state.opening === true);');
    expect(composer).toMatch(/const canSend = computed\(\(\) => !opening\.value[\s\S]{0,200}draft\.value\.trim\(\)\.length > 0/);
    expect(composer).toMatch(/const stopMode = computed\(\(\) => !opening\.value[\s\S]{0,120}props\.sending/);
    const onSend = fnBody(composer, 'onSend');
    expect(onSend).toContain('shouldBlockSendForOpening(props.state.opening)');
    expect(onSend).toContain('OPENING_BLOCKED_MSG');
    const quick = fnBody(composer, 'quickSend');
    expect(quick).toContain('shouldBlockSendForOpening(props.state.opening)');
    expect(quick).toContain('OPENING_BLOCKED_MSG');
    expect(composer).toContain('if (opening.value || canSend.value || props.sending)');
    expect(composer).toContain('&& !state.opening');
    expect(composer).toContain('if (opening.value)');
  });

  it('MsgFlow：加载中显示带文字的骨架，加载完成撤下；rail/selbar 一起隐藏；样式只用令牌', () => {
    expect(msgflow).toContain('v-if="state.opening"');
    expect(msgflow).toContain('class="flow-skel"');
    expect(msgflow).toContain('正在加载会话');
    expect(msgflow).toContain('<template v-else>');
    expect(msgflow).toMatch(/v-if="railOn && !state\.opening"/);
    expect(msgflow).toMatch(/v-if="selBar && !state\.opening"/);
    expect(msgflow).toContain('.flow-skel {');
    expect(msgflow).not.toMatch(/\.flow-skel[\s\S]{0,600}font-size:\s*\d+px/);
    expect(msgflow).not.toMatch(/\.flow-skel[\s\S]{0,600}border-radius:\s*\d+px/);
  });
});
