import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { SERVED_EXT, SERVED_HINT } from './sessionFolderUpload';

/**
 * 前端上传白名单与后端可服务类型的对账门禁（预览页重做回修 W5，2026-12-08；W3c 起四个集合 ＋ 那句人话）。
 *
 * 为什么要有这个文件：后端 `WorkspacePaths` 的可服务类型 = ALLOWED_EXTENSIONS（纯文本）
 * ∪ DOCUMENT_EXTENSIONS（文档）∪ IMAGE_EXTENSIONS（图片）∪ ARCHIVE_EXTENSIONS（压缩包，W3c），
 * 前端 `SERVED_EXT` 少了图片时，用户根本传不了图片（图片预览 / 放大层那条链路走不进去），
 * 而且没有任何现有测试会红。
 * 这份测试用 fs 读后端源码，把四个 `Set.of(...)` 解析出来取并集，和前端排序后逐项对；
 * 再把后端那句 SERVED_HINT 按它的拼法算出来，和前端手写的 `SERVED_HINT` 逐字对——
 * 前后端以后谁改了不同步就红（照 `tokens.test.ts` 的 fs 读仓内文件写法）。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(HERE, '../../../..');
const WORKSPACE_PATHS = path.join(
  REPO_ROOT,
  'backend',
  'ruoyi-modules',
  'ruoyi-assistant',
  'src',
  'main',
  'java',
  'com',
  'smartdock',
  'assistant',
  'engine',
  'workspace',
  'WorkspacePaths.java'
);

/** 从后端源码里抠一个 `Set.of("a", "b", ...)` 的成员（引号内的字面量） */
function parseSetOf(source: string, field: string): string[] {
  const m = source.match(new RegExp(`${field}\\s*=\\s*Set\\.of\\(([^)]*)\\)`));
  if (!m) {
    throw new Error(`WorkspacePaths.java 里找不到 ${field} 的 Set.of(...)（后端结构变了就同步改这里）`);
  }
  return Array.from(m[1].matchAll(/"([^"]+)"/g), (s) => s[1]);
}

const SET_FIELDS = ['ALLOWED_EXTENSIONS', 'DOCUMENT_EXTENSIONS', 'IMAGE_EXTENSIONS', 'ARCHIVE_EXTENSIONS'];

/**
 * 把后端那句 SERVED_HINT 按它的拼法算出来。后端是拿字符串字面量和 `String.join(" / ", sorted(某集合))` 拼的：
 * 这里照源码里的先后顺序，把每个 join 换成「那个集合排序后用同一串连起来」，剩下的字面量首尾相接。
 * 后端换了措辞、换了集合、换了分隔串，算出来的就跟前端手写的那句对不上。
 */
function evalHintFromSource(source: string): string {
  const decl = source.match(/String\s+SERVED_HINT\s*=\s*([\s\S]*?);\r?\n/);
  if (!decl) {
    throw new Error('WorkspacePaths.java 里找不到 SERVED_HINT 的声明（后端结构变了就同步改这里）');
  }
  const sets: Record<string, string[]> = {};
  for (const field of SET_FIELDS) {
    sets[field] = parseSetOf(source, field);
  }
  const withJoins = decl[1].replace(/String\.join\("([^"]*)",\s*sorted\((\w+)\)\)/g, (_m, sep: string, name: string) => {
    if (!sets[name]) {
      throw new Error(`SERVED_HINT 里拼了不认识的集合 ${name}（把它加进 SET_FIELDS）`);
    }
    return JSON.stringify([...sets[name]].sort().join(sep));
  });
  return Array.from(withJoins.matchAll(/"((?:[^"\\]|\\.)*)"/g), (m) => m[1]).join('');
}

describe('servedExtGuard：前端 SERVED_EXT 与后端 WorkspacePaths 对账', () => {
  it('SERVED_EXT 与后端四个扩展名集合的并集排序后逐项相等', () => {
    const source = fs.readFileSync(WORKSPACE_PATHS, 'utf8');
    const backend = [...new Set(SET_FIELDS.flatMap((field) => parseSetOf(source, field)))].sort();
    const frontend = [...new Set(SERVED_EXT)].sort();
    expect(
      frontend,
      `后端可服务类型 = ${backend.join(', ')}；前端 SERVED_EXT = ${frontend.join(', ')}（谁改了白名单不同步，就把另一边一起改）`
    ).toEqual(backend);
    expect(backend).toContain('py');
    expect(backend).toContain('zip');
  });

  it('前端 SERVED_HINT 与后端那句逐字一致（后端的措辞 / 集合 / 分隔串任一改了而前端没跟，就红）', () => {
    const fromBackend = evalHintFromSource(fs.readFileSync(WORKSPACE_PATHS, 'utf8'));
    expect(fromBackend.length, '后端那句要真的算出内容，不能是空串').toBeGreaterThan(20);
    expect(SERVED_HINT, `后端：${fromBackend}\n前端：${SERVED_HINT}`).toBe(fromBackend);
  });
});
