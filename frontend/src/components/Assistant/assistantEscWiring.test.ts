import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
const ws = read('AssistantWorkspace.vue');
const drawer = read('AssistantDrawer.vue');
const composer = read('Composer.vue');

function fnBody(src: string, name: string): string {
  const asyncAt = src.indexOf(`async function ${name}(`);
  const syncAt = src.indexOf(`function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

/** B3 Esc 分层接线守卫：工作台/抽屉共用 resolveEscAction，输入框聚焦不再提前 return */
describe('B3 Esc 停止与提示一致：两宿主共用 resolveEscAction', () => {
  it('两宿主都 import 并调用 resolveEscAction', () => {
    for (const [name, src] of [
      ['AssistantWorkspace.vue', ws],
      ['AssistantDrawer.vue', drawer]
    ] as const) {
      expect(src, name).toMatch(/from ['"](?:@\/components\/Assistant\/|\.\/)assistantEsc['"]/);
      expect(src, name).toContain('const action = resolveEscAction({');
    }
  });

  it('工作台不再因为焦点在输入框就提前 return；各层动作 + fallback stop 都有落点', () => {
    const esc = fnBody(ws, 'onPageEsc');
    // 修前：`if (t && (t.tagName === 'INPUT' || ...)) return;` 把输入框内 Esc 直接吞掉；修后只记录上下文、不提前返回
    expect(esc).not.toMatch(/if \(t && \(t\.tagName === 'INPUT' \|\| t\.tagName === 'TEXTAREA' \|\| t\.isContentEditable\)\) \{\s*return;/);
    expect(esc).toContain('inputFocused:');
    for (const token of ["case 'cancel-rename'", "case 'pending-ask'", "case 'help'", "case 'task-filter'", "case 'more-menu'", "case 'side'", "case 'composer-pop'", "case 'gate'", "case 'stop'"]) {
      expect(esc, token).toContain(token);
    }
    expect(esc).toContain('findVisibleHitlDock()');
    expect(esc).toContain('composerRef.value?.hasOpenPop?.()');
    expect(esc).toContain('composerRef.value?.escClosePop()');
    expect(esc).toContain('onStop()');
  });

  it('抽屉 Esc 同样走分层：pendingAsk/help/菜单/弹层/gate/stop 顺序由纯函数裁决', () => {
    const key = fnBody(drawer, 'onKeydown');
    expect(key).toContain('resolveEscAction({');
    expect(key).toContain('renaming:');
    expect(key).toContain('pendingAsk:');
    expect(key).toContain('helpOpen:');
    expect(key).toContain('taskMenuOpen:');
    expect(key).toContain('sessionMenuOpen:');
    expect(key).toContain('composerPopOpen:');
    expect(key).toContain('gateOpen:');
    expect(key).toContain('sending:');
    for (const token of ["case 'pending-ask'", "case 'help'", "case 'task-menu'", "case 'session-menu'", "case 'composer-pop'", "case 'gate'", "case 'stop'"]) {
      expect(key, token).toContain(token);
    }
    expect(key).toContain('composerRef.value?.escClosePop()');
    expect(key).toContain('onStop()');
  });

  it('Composer：命令弹层 Esc 吞事件；hasOpenPop/escClosePop 覆盖命令、弹层、风险确认', () => {
    expect(composer).toContain('function hasOpenPop()');
    expect(composer).toContain('hasOpenPop,');
    expect(composer).toContain('function escClosePop(): boolean');
    expect(composer).toContain('if (cmd.open)');
    const esc = fnBody(composer, 'escClosePop');
    expect(esc).toContain('closeCmd()');
    expect(esc).toContain('providerMenuOpen');
    expect(esc).toContain('fullRiskOpen');
    const key = fnBody(composer, 'onKey');
    expect(key).toMatch(/e\.key === 'Escape'[\s\S]{0,180}e\.preventDefault\(\);[\s\S]{0,180}e\.stopPropagation\(\);[\s\S]{0,120}closeCmd\(\)/);
  });

  it('DSFlash D-20：上下文明细展开纳入 hasOpenPop / escClosePop，Esc 先收起明细再关环卡', () => {
    const has = fnBody(composer, 'hasOpenPop');
    expect(has).toContain('ctxDetailOpen.value');
    const esc = fnBody(composer, 'escClosePop');
    expect(esc).toContain('if (ctxDetailOpen.value)');
    expect(esc).toContain('ctxDetailOpen.value = false;');
    expect(esc.indexOf('if (ctxDetailOpen.value)')).toBeLessThan(esc.indexOf('if (ringCardOpen.value)'));
  });

  it('保留 Q2 已改的模型管理跳转（不碰计费关闭文案）', () => {
    expect(composer).toContain("void router.push('/tenant/ai-config')");
    expect(composer).toContain('BILLING_CLOSED_HINT');
  });
});
