import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));

/**
 * 写文件拍板板（2026-12-04）Q14-1 / 验收行 8：恢复也是一次写入，必须先弹确认框。
 *
 * 这条只做源码顺序守卫（恢复逻辑挂在 AssistantWorkspace，整页不便在单测里起）：
 * 从 onFpRestore 里删掉确认框、或把确认框挪到写回之后，都会红。真正的弹框行为
 * 由活体验收行 8 的截图作证。
 */
describe('恢复成这版：先确认再写回', () => {
  it('onFpRestore 里 ElMessageBox.confirm 出现在 restoreWorkspaceFile 之前', () => {
    const src = fs.readFileSync(path.resolve(HERE, 'AssistantWorkspace.vue'), 'utf8');
    const start = src.indexOf('async function onFpRestore');
    expect(start, 'onFpRestore 还在').toBeGreaterThan(-1);
    const fn = src.slice(start, src.indexOf('\n}', start));
    const confirmAt = fn.indexOf('ElMessageBox.confirm');
    const writeAt = fn.indexOf('restoreWorkspaceFile');
    expect(confirmAt, '恢复前有确认框').toBeGreaterThan(-1);
    expect(writeAt, '确认之后才写回').toBeGreaterThan(confirmAt);
  });
});
