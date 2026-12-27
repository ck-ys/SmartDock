import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (p: string) => fs.readFileSync(path.resolve(HERE, p), 'utf8');
const COMPOSER = read('Composer.vue');
const WORKSPACE = read('AssistantWorkspace.vue');
const DRAWER = read('AssistantDrawer.vue');
const USE = read('useAssistant.ts');
const TURN = read('TurnBlock.vue');

describe('Q7 方案二：须知门挂起保留草稿/附件，取消不回滚，放行才清（源码守卫）', () => {
  it('Composer：宿主把消息挂进 gatePendQ 时，emit 后不清草稿/引用/胶囊，只收命令面板', () => {
    const s = COMPOSER.slice(COMPOSER.indexOf("emit('send',"));
    expect(s).toMatch(/emit\('send'[\s\S]*?if \(!props\.state\.gateDone && !!props\.state\.gatePendQ\) \{\s*closeCmd\(\);\s*return;\s*\}[\s\S]{0,80}?rememberPrompt\(q0\);\s*clearSentDraft\(\);/);
    expect(COMPOSER).toContain('function clearSentDraft()');
    expect(COMPOSER).toContain('function clearGateHeld(pendingText?: string)');
    // 2026-12-26 回修：挂起句带文件引用前缀，比较时必须用同一套拼法，否则带引用草稿被误判成已修改而不清
    expect(COMPOSER).toMatch(
      /function clearGateHeld\(pendingText\?: string\) \{\s*const current = composeSendTextWithQuotes\(draft\.value\.trim\(\), fileQuotes\.value\)\.trim\(\);\s*if \(pendingText && current !== pendingText\.trim\(\)\) \{\s*uploadCapsules\.value = \[\];\s*fileQuotes\.value = \[\];\s*return;\s*\}\s*rememberPrompt\(draft\.value\);\s*clearSentDraft\(\);/
    );
    expect(COMPOSER).not.toMatch(/if \(pendingText && draft\.value\.trim\(\) !== pendingText\.trim\(\)\)/);
    expect(COMPOSER).toMatch(/defineExpose\(\{[\s\S]*clearGateHeld/);
  });

  it('双宿主：挂起时把附件与请求标记写入共享态，放行 gateOk 带附件/戳并 clearGateHeld(pending)；取消只清挂起态并回焦点', () => {
    for (const host of [WORKSPACE, DRAWER]) {
      expect(host).toContain(
        host === WORKSPACE
          ? "import { clearGatePending, gatePending } from '@/components/Assistant/gatePending';"
          : "import { clearGatePending, gatePending } from './gatePending';"
      );
      expect(host).toMatch(/gatePending\.fwd = \{ \.\.\.fwd \};/);
      expect(host).toContain('gatePending.stamp = stamp;');
      expect(host).toMatch(/state\.gatePendQ = q;[\s\S]{0,160}gatePending\.attachments = attachments;/);
      expect(host).toContain('gatePending.clearHeld = () => composerRef.value?.clearGateHeld(q);');
      expect(host).toContain(':message="state.gatePendQ" @ok="onGateOk" @cancel="onGateCancel"');
      // 放行时保留挂起期间的 fwd 与 stamp（不能固定空戳/丢思考档位与技能）；两宿主共读同一份挂起态
      expect(host).toMatch(/function onGateOk\(\)[\s\S]*?const att = gatePending\.attachments;[\s\S]*?const heldFwd = gatePending\.fwd[\s\S]*?const clearHeld = gatePending\.clearHeld;[\s\S]*?clearGatePending\(\);[\s\S]*?gateOk\([^)]*att,\s*[^)]+\)[\s\S]*?clearHeld\?\.\(\);/);
      expect(host).toMatch(
        /function onGateCancel\(\) \{\s*state\.gatePendQ = '';\s*clearGatePending\(\);\s*void nextTick\(\(\) => composerRef\.value\?\.focus\(\)\);/
      );
      expect(host).not.toMatch(/function onGateCancel\(\) \{[\s\S]{0,260}(clearDraft|clearSentDraft|draft\.value = '')/);
      expect(host.slice(host.indexOf('function onGateCancel()'), host.indexOf('function onGateCancel()') + 320)).not.toContain('gateDone');
      // 外层 Esc 分支指向 onGateCancel（不再只清空 gatePendQ）
      expect(host).toMatch(/case 'gate':\s*\n?\s*onGateCancel\(\);\s*\n?\s*return;/);
    }
  });

  it('共享挂起态：写入与清空（跨路由后抽屉接手放行不丢请求上下文，并清源宿主草稿）', async () => {
    const { clearGatePending, gatePending } = await import('./gatePending');
    clearGatePending();
    let heldCleared = 0;
    gatePending.fwd = { expertId: 88 };
    gatePending.attachments = [{ name: '合同.pdf', size: 12 }];
    gatePending.stamp = '⚡ 快速';
    gatePending.clearHeld = () => (heldCleared += 1);
    expect(gatePending.fwd).toEqual({ expertId: 88 });
    expect(gatePending.attachments).toEqual([{ name: '合同.pdf', size: 12 }]);
    expect(gatePending.stamp).toBe('⚡ 快速');
    gatePending.clearHeld();
    expect(heldCleared).toBe(1);
    clearGatePending();
    expect(gatePending.fwd).toBeUndefined();
    expect(gatePending.attachments).toBeUndefined();
    expect(gatePending.stamp).toBe('');
    expect(gatePending.clearHeld).toBeUndefined();
  });

  it('useAssistant.gateOk 接受附件与 stamp 并随 send 一起发；取消不消费 gateDone（源码无虚构 cancelGate）', () => {
    expect(USE).toMatch(
      /function gateOk\(\s*fwd: Record<string, unknown> = \{\},\s*attachments\?: Array<\{ name: string; size\?: number \}>,\s*stamp = ''\s*\)/
    );
    expect(USE).toMatch(/function gateOk\([\s\S]*?send\(q, stamp, fwd, attachments\)/);
    expect(USE).not.toMatch(/function cancelGate\b/);
    expect(USE).toMatch(/function gateOk\([\s\S]*?state\.gateDone = true;/);
  });

  it('会话页 /ai/assistant 只留一张真模态门卡：全局抽屉的 gate-card 在会话路由/抽屉关闭时让位，工作区失活时隐藏防双门', () => {
    const drawerGate = DRAWER.match(/<gate-card[^>]*>/)?.[0] ?? '';
    expect(drawerGate).toContain('v-if="showGateInDrawer"');
    expect(drawerGate).toContain(':message="state.gatePendQ" @ok="onGateOk" @cancel="onGateCancel"');
    expect(DRAWER).toMatch(
      /const showGateInDrawer = computed\(\s*\(\) => showGate\.value && !isAssistantSessionRoute\.value && \(modelValue\.value \|\| full\.value\)\s*\);/
    );
    expect(DRAWER).toContain('gateOpen: showGateInDrawer.value,');
    expect(WORKSPACE.match(/<gate-card[^>]*>/)?.[0] ?? '').toContain('v-if="showGate"');
    // 2026-12-26 活体审查 P1：keep-alive 缓存下切到 /index 后，失活的工作区门卡必须隐藏；
    // 抽屉关着时也不弹（抽屉真展开才由抽屉接手），避免孤儿模态 + 在看不见的抽屉里把消息发出去
    expect(WORKSPACE).toContain('const workspaceActive = ref(true);');
    expect(WORKSPACE).toMatch(/onActivated\(\(\) => \{\s*workspaceActive\.value = true;/);
    expect(WORKSPACE).toMatch(/onDeactivated\(\(\) => \{\s*workspaceActive\.value = false;/);
    expect(WORKSPACE).toContain('const showGate = computed(() => workspaceActive.value && !state.gateDone && !!state.gatePendQ);');
  });

  it('Q7 操作钮热区补到 32×32（.fua-b）', () => {
    const rule = TURN.slice(TURN.indexOf('.fua-b {'));
    expect(rule).toMatch(/min-width:\s*32px;/);
    expect(rule).toMatch(/min-height:\s*32px;/);
    expect(rule).toMatch(/display:\s*inline-flex;/);
    expect(rule).toMatch(/align-items:\s*center;/);
    expect(rule).toMatch(/justify-content:\s*center;/);
  });

  it('GateCard 遮罩用深色半透明 overlay（与设置抽屉一致），不用白底 --el-mask-color', () => {
    const gate = fs.readFileSync(path.join(__dirname, 'GateCard.vue'), 'utf8');
    expect(gate).toContain('background: var(--el-overlay-color-lighter);');
    expect(gate).not.toContain('--el-mask-color');
  });
});
