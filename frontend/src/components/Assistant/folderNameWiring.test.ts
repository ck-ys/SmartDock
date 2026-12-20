/**
 * 项目名称「1-60 个字」计数口径接线守卫（阶段 4 审查 #14）。
 *
 * 后端 AssistantFolderService.normalizeName 按 Unicode 码点计数（codePointCount），
 * 前端原先按 UTF-16 单元（.length / slice(0, 60)）计数和截断：emoji、扩展区汉字在后端算 1 个字、
 * 前端算 2 个，导致 45 汉字 + 15 emoji（60 个字）被前端误拦、slice(0, 60) 还可能劈开代理对。
 * 这里读源码钉住：工作台四处都走按字计数的函数，旧写法一处都不许回来。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

// 行尾先统一成 LF：已跟踪文件在 Windows 工作区可能是 CRLF
const ws = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8').replace(/\r\n/g, '\n');
const dialog = readFileSync(resolve(__dirname, 'FolderUploadDialog.vue'), 'utf8').replace(/\r\n/g, '\n');

/** 取某个顶层函数的全文：从 `export function name(`（或 `function name(`）到行首的 `}` */
function fnText(src: string, name: string): string {
  let start = src.indexOf(`export function ${name}(`);
  if (start === -1) {
    start = src.indexOf(`function ${name}(`);
  }
  expect(start, `找不到函数 ${name}`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}\n', start);
  expect(end, `${name} 的函数体没有正常结束`).toBeGreaterThan(start);
  return src.slice(start, end + 2);
}

describe('项目名称按字计数：工作台接线守卫', () => {
  it('从 FolderUploadDialog.vue 导入 FOLDER_NAME_MAX / folderNameLength / truncateFolderName', () => {
    expect(ws).toContain(
      "import FolderUploadDialog, { FOLDER_NAME_MAX, folderNameLength, truncateFolderName } from '@/components/Assistant/FolderUploadDialog.vue';"
    );
  });

  it('四处调用都走按字计数 / 按字截断（各恰好 1 次）', () => {
    for (const line of [
      'const defaultName = truncateFolderName(dirName);',
      'upload.nameTruncated = mode === \'create\' && folderNameLength(dirName) > FOLDER_NAME_MAX;',
      'const nameLen = folderNameLength(trimmed);',
      'if (nameLen < 1 || nameLen > FOLDER_NAME_MAX) {',
      "const len = folderNameLength(String(v ?? '').trim());",
      "return (len >= 1 && len <= FOLDER_NAME_MAX) || '项目名称须为 1-60 个字';"
    ]) {
      const count = ws.split(line).length - 1;
      expect(count, `AssistantWorkspace.vue 里「${line}」应恰好出现 1 次，实际 ${count} 次`).toBe(1);
    }
  });

  it('按 UTF-16 单元计数 / 截断的旧写法一处都不许有', () => {
    for (const old of [
      'dirName.slice(0, 60)',
      'dirName.length > 60',
      'dirName.length > FOLDER_NAME_MAX',
      'trimmed.length < 1 || trimmed.length > 60',
      't.length >= 1 && t.length <= 60'
    ]) {
      expect(ws, `AssistantWorkspace.vue 里不该再有「${old}」`).not.toContain(old);
    }
  });
});

describe('项目名称按字计数：弹框校验与纯函数', () => {
  it('validateFolderName 用 folderNameLength(value) 判空和判上限，不再用 value.length', () => {
    const body = fnText(dialog, 'validateFolderName');
    expect(body.split('folderNameLength(value)').length - 1).toBe(2);
    expect(body).not.toContain('value.length');
  });

  it('folderNameLength 按码点计数；truncateFolderName 按字素簇整字截断，无 Intl.Segmenter 时退回按码点', () => {
    const lenBody = fnText(dialog, 'folderNameLength');
    expect(lenBody).toContain('return Array.from(name).length;');
    const cutBody = fnText(dialog, 'truncateFolderName');
    expect(cutBody).toContain("new Intl.Segmenter(undefined, { granularity: 'grapheme' })");
    expect(cutBody).toContain("return Array.from(name).slice(0, max).join('');");
  });
});
