import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const row = read('StatusCapsuleRow.vue');
const esc = read('assistantEsc.ts');

function fnBody(src: string, name: string): string {
  const asyncAt = src.indexOf(`async function ${name}(`);
  const syncAt = src.indexOf(`function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

/**
 * Q10-02：Esc 分层——生成中按 Esc 先关胶囊浮层 / 顶栏菜单，不落到 stop；
 * 胶囊自己的 document 监听必须 preventDefault，宿主 onPageEsc 必须尊重 defaultPrevented。
 */
describe('Q10-02 Esc 分层接线守卫', () => {
  it('GLM54 P2-7 命令面板在最上层：paletteOpen 置首，Workspace 把面板开关交进去并能关掉', () => {
    expect(esc).toContain('paletteOpen?: boolean');
    expect(esc).toContain("'palette'");
    const at = esc.indexOf('if (ctx.paletteOpen)');
    expect(at).toBeGreaterThan(-1);
    expect(at).toBeLessThan(esc.indexOf('if (ctx.renaming)'));
    const body = fnBody(ws, 'onPageEsc');
    expect(body).toContain('paletteOpen: paletteOpen.value');
    expect(body).toContain("case 'palette'");
    expect(body).toContain('paletteOpen.value = false');
  });

  it('assistantEsc 上下文带 capsuleOpen 且排在 stop 之前', () => {
    expect(esc).toContain('capsule');
    expect(esc).toContain('capsuleOpen?: boolean');
    const at = esc.indexOf('if (ctx.capsuleOpen)');
    expect(at).toBeGreaterThan(-1);
    expect(at).toBeLessThan(esc.indexOf('if (ctx.sending)'));
  });

  it('Workspace onPageEsc 先看 defaultPrevented，并把胶囊状态交给 resolveEscAction + 有 capsule 落点', () => {
    const body = fnBody(ws, 'onPageEsc');
    expect(body).toContain('e.defaultPrevented');
    expect(body.indexOf('e.defaultPrevented')).toBeLessThan(body.indexOf('resolveEscAction({'));
    expect(body).toContain('capsuleOpen:');
    expect(body).toContain("case 'capsule'");
    expect(body).toContain('escClosePop');
    expect(body).toContain('more-menu');
    expect(body).toContain('e.preventDefault()');
  });

  it('StatusCapsuleRow：Escape 时 preventDefault + stopPropagation 并关闭回焦触发按钮；暴露 hasOpenPop/escClosePop', () => {
    const key = fnBody(row, 'onDocKey');
    expect(key).toContain('e.preventDefault()');
    expect(key).toContain('e.stopPropagation()');
    expect(row).toContain('function escClosePop');
    expect(row).toContain('function hasOpenPop');
    expect(row).toContain('defineExpose');
    expect(row).toContain('hasOpenPop');
    expect(row).toContain('escClosePop');
    expect(row).toContain('focus()');
    expect(row).toContain('data-cap-id');
  });
});
