import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const src = fs.readFileSync(path.resolve(HERE, 'Composer.vue'), 'utf8').replace(/\r\n/g, '\n');

function fnBody(name: string): string {
  const syncAt = src.indexOf(`function ${name}(`);
  const asyncAt = src.indexOf(`async function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

/** Q10-05：附件 / 引用按会话保留（切走再回来还在，不再静默清空） */
describe('Q10-05 附件与引用按会话保留守卫', () => {
  it('有按会话分的槽位存储，切换时先存旧槽再恢复新槽', () => {
    expect(src).toContain('convSlots');
    expect(src).toContain('capsuleOwners');
    expect(src).toContain('function saveCurrentSlot');
    expect(src).toContain('function slotOf');
    const watchers = src.slice(
      src.indexOf('/* Q10-05：切会话不再清空附件'),
      src.indexOf('/* 我的常用')
    );
    expect(watchers).toContain('saveCurrentSlot');
    expect(watchers).toContain('restoreSlot');
  });

  it('threadId 切换不再清空 / 中止当前胶囊，也不清空 fileQuotes，而是恢复该会话槽位', () => {
    const at = src.indexOf('/* Q10-05：切会话不再清空附件');
    expect(at).toBeGreaterThan(-1);
    const watcher = src.slice(at, src.indexOf('/* 我的常用', at));
    expect(watcher).not.toContain('abortCapsuleUpload');
    expect(watcher).not.toContain('uploadCapsules.value = []');
    expect(watcher).toContain('restoreSlot');
    expect(fnBody('restoreSlot')).toContain('slot.uploadCapsules');
    expect(fnBody('restoreSlot')).toContain('slot.fileQuotes');
    expect(fnBody('restoreSlot')).toContain('slot.attachments');
    // 旧的 fileQuotes 独立清空 watcher 已移除
    expect(src).not.toMatch(/watch\(\s*\(\) => props\.state\.threadId,\s*\(\) => \{\s*fileQuotes\.value = \[\];\s*\}\s*\);/);
  });

  it('在途上传按所属会话槽位落状态 / 判存活 / 刷新附件，不写到新会话', () => {
    expect(fnBody('patchCap')).toContain('capsuleOwners');
    expect(fnBody('patchCap')).not.toContain('uploadCapsules.value = patchCapsule(uploadCapsules.value');
    expect(fnBody('capsuleAlive')).toContain('capsuleOwners');
    expect(fnBody('runCapsule')).toContain('ownerKey');
    expect(fnBody('runCapsule')).toContain('refreshAttachmentsForSlot');
    expect(src).toContain('function refreshAttachmentsForSlot');
  });
});
