import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

import zh_CN from './zh_CN';
import en_US from './en_US';

/**
 * 守卫：源码里以字面量写死的 i18n key（$t('a.b') / t('a.b')）必须在每个语言包里都有定义。
 * createI18n 没有配 fallbackLocale / missing 处理器，vue-i18n 对缺失的 key 会原样返回 key 字符串，
 * 所以漏一个 key，界面上就会直接显示「navbar.search」这样的原文（手机档顶栏搜索图标的 tooltip 就是这样）。
 * 动态拼接的 key（t('route.' + title)、t(`login.social.${source}`)）不在本检查范围内。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..');

const LOCALES: Record<string, unknown> = { zh_CN, en_US };

// 只认「字面量是整个第一个参数」的写法，排除 `'route.' + title` 这类动态拼接
const LITERAL_KEY = /(?<![A-Za-z0-9_$])(?:\$t|t)\(\s*(['"])([A-Za-z0-9_.\-]+)\1\s*[,)]/g;

const SKIP_DIRS = new Set(['node_modules', 'dist', 'lang']);

function* sourceFiles(dir: string): Generator<string> {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      if (!SKIP_DIRS.has(entry.name)) yield* sourceFiles(full);
    } else if (/\.(vue|ts|tsx|js)$/.test(entry.name) && !/\.test\.ts$/.test(entry.name) && !entry.name.endsWith('.d.ts')) {
      yield full;
    }
  }
}

/** 按点号路径在语言包里取值；任何一层不存在就返回 undefined */
function resolveKey(table: unknown, key: string): unknown {
  return key.split('.').reduce<unknown>((node, part) => (node as Record<string, unknown> | undefined)?.[part], table);
}

function usedLiteralKeys(): Map<string, string[]> {
  const used = new Map<string, string[]>();
  for (const file of sourceFiles(SRC)) {
    fs.readFileSync(file, 'utf8')
      .split('\n')
      .forEach((line, index) => {
        for (const match of line.matchAll(LITERAL_KEY)) {
          const key = match[2];
          const where = `${path.relative(SRC, file)}:${index + 1}`;
          used.set(key, [...(used.get(key) ?? []), where]);
        }
      });
  }
  return used;
}

function missingIn(locale: string, used: Map<string, string[]>): string[] {
  return [...used]
    .filter(([key]) => resolveKey(LOCALES[locale], key) === undefined)
    .map(([key, where]) => `${key}  <- ${where[0]}` + (where.length > 1 ? ` (+${where.length - 1})` : ''));
}

describe('i18n 字面量 key 必须在每个语言包里都有定义', () => {
  const used = usedLiteralKeys();

  it('源码里确实扫到了字面量 key（防止正则或目录失效导致空跑）', () => {
    expect(used.size).toBeGreaterThan(50);
    expect(used.has('navbar.search')).toBe(true);
  });

  it('zh_CN 没有「用了但没定义」的 key', () => {
    expect(missingIn('zh_CN', used)).toEqual([]);
  });

  it('en_US 没有「用了但没定义」的 key', () => {
    expect(missingIn('en_US', used)).toEqual([]);
  });

  it('navbar.search（手机档搜索图标 tooltip）两种语言都有文案', () => {
    expect(zh_CN.navbar.search).toBe('搜索页面');
    expect(en_US.navbar.search).toBe('Search pages');
  });
});
