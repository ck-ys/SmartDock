import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const read = (rel: string) => readFileSync(resolve(__dirname, rel), 'utf8').split(String.fromCharCode(13)).join('');
const msgFlow = read('MsgFlow.vue');
const ws = read('AssistantWorkspace.vue');

/**
 * 工单5 M390-05：打开会话页 / 新会话时欢迎语被自动滚到 120px、顶栏盖住第一行。
 * 根因是 MsgFlow 的 ResizeObserver（contentRO）与回合变化 watch 在欢迎态也执行 scrollTop = scrollHeight。
 * 这里钉住：欢迎态不自动贴底、切到新会话把 scrollTop 归零；顶栏是正常文档流且在欢迎区上方，
 * 欢迎区顶部留白 390 档 16px / 1440 档 24px。
 */
describe('会话页欢迎态初始滚动与顶栏留白（M390-05 接线守卫）', () => {
  it('MsgFlow 用 shouldStickToBottom 拦住欢迎态自动贴底；切回欢迎态/新会话把 scrollTop 设回 0', () => {
    expect(msgFlow).toContain("import { isWelcomeFlow, shouldStickToBottom } from './flowFollow';");
    const stick = msgFlow.slice(msgFlow.indexOf('function stickToBottom()'), msgFlow.indexOf('function watchContentHeight()'));
    expect(stick).toContain('shouldStickToBottom(');
    expect(stick).toContain('follow: props.follow');
    expect(stick).toContain('turnCount: props.state.turns.length');
    expect(stick).toContain('queueCount: props.state.queue.length');
    expect(stick).not.toMatch(/if \(!props\.follow\) \{\s*return;/);
    // 欢迎态归零函数：只在欢迎态写 scrollTop = 0
    expect(msgFlow).toContain('function resetWelcomeScroll()');
    const reset = msgFlow.slice(msgFlow.indexOf('function resetWelcomeScroll()'), msgFlow.indexOf('function resetWelcomeScroll()') + 400);
    expect(reset).toContain('isWelcomeFlow(props.state.turns.length, props.state.queue.length)');
    expect(reset).toContain('el.scrollTop = 0');
    // 首次挂载与换会话/回合增删后都调用归零
    const mount = msgFlow.slice(msgFlow.indexOf('onMounted(() => {\n  cardRO'), msgFlow.indexOf('onMounted(() => {\n  cardRO') + 600);
    expect(mount).toContain('resetWelcomeScroll()');
    expect(msgFlow).toMatch(
      /watch\(\s*\(\)\s*=>\s*\[props\.state\.turns\.length,\s*props\.state\.threadId\],[\s\S]{0,80}nextTick\(\(\)\s*=>\s*\{[\s\S]{0,160}resetWelcomeScroll\(\);/
    );
    // 新回合 watch：欢迎态（清空回合/新会话）直接回顶，不再走 scrollTop = scrollHeight
    const followWatch = msgFlow.slice(msgFlow.indexOf('/** 跟随滚动：新回合/打字推进时贴底'), msgFlow.indexOf('/** 秒级时钟'));
    expect(followWatch).toContain('if (isWelcomeFlow(props.state.turns.length, props.state.queue.length)) {');
    expect(followWatch).toContain('el.scrollTop = 0;');
    expect(followWatch).toContain('return;');
  });

  it('顶栏在欢迎区上方正常排布（非绝对定位覆盖）；欢迎区顶部留白 1440 = 24px、390 = 16px', () => {
    const sessionHeadAt = ws.indexOf('<div v-if="variant !== \'agent\'" class="main-hd">');
    const msgFlowAt = ws.indexOf('<msg-flow');
    expect(sessionHeadAt).toBeGreaterThan(-1);
    expect(msgFlowAt).toBeGreaterThan(sessionHeadAt);
    // 会话页（非 agent）走这个标题栏：它没有 position: absolute（只有 agent 空态才是覆盖式标题栏）
    const headBlock = ws.slice(ws.indexOf('.main-hd {'), ws.indexOf('.main-hd {') + 600);
    expect(headBlock).not.toContain('position: absolute');
    // 桌面：MsgFlow.full 内边距 24；手机（≤992）：助手会话页覆盖为 16
    expect(msgFlow).toMatch(/&\.full\s*\{[^}]*padding:\s*24px;/);
    expect(ws).toMatch(/@media \(max-width: 992px\)[\s\S]*?\.dcs-flow\.full\)\s*\{\s*margin-right:\s*0;\s*padding:\s*16px 16px 16px;/);
  });
});
