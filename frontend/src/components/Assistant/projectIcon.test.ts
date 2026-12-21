import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  EMOJI_GROUPS,
  LUCIDE_ICONS,
  LUCIDE_KEYS,
  PROJECT_ICON_ERROR,
  classifyProjectIcon,
  clearSelection,
  filterEmojiGroups,
  initialSelection,
  isValidProjectEmoji,
  normalizeProjectIcon,
  restoreDefaultPlan,
  searchEmoji,
  searchLucideIcons
} from './projectIcon';

/**
 * 项目图标纯函数（Q7-1 / 契约 §3.6 / §5.3）：
 * 1) 与后端 AssistantFolderService.LUCIDE_WHITELIST 的 73 key 集合同步；
 * 2) normalizeProjectIcon 与后端 normalizeIcon 同口径的校验向量；
 * 3) 中文关键词 + 英文 key 搜索；
 * 4) 清空 / 恢复默认 / 初始选择的纯逻辑。
 */

const HERE = path.dirname(fileURLToPath(import.meta.url));
const REPO_ROOT = path.resolve(HERE, '../../../..');
const BACKEND_SERVICE = path.join(
  REPO_ROOT,
  'backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/service/AssistantFolderService.java'
);
const PROJECT_ICON_VUE = path.join(HERE, 'ProjectIcon.vue');
const PICKER_VUE = path.join(HERE, 'ProjectIconPicker.vue');

describe('Lucide 白名单与后端同步（73 key，大小写敏感）', () => {
  it('前端 LUCIDE_KEYS 与后端 LUCIDE_WHITELIST 集合相等，必须含 hammer，无重复', () => {
    const source = fs.readFileSync(BACKEND_SERVICE, 'utf8');
    const block = source.match(/LUCIDE_WHITELIST\s*=\s*Set\.of\(([\s\S]*?)\)\s*;/);
    expect(block, '后端 AssistantFolderService.LUCIDE_WHITELIST 找不到').not.toBeNull();
    const backendKeys = Array.from(block![1].matchAll(/"([^"]+)"/g)).map((m) => m[1]);
    expect(backendKeys.length).toBe(73);
    expect(new Set(backendKeys).size).toBe(73);
    expect(LUCIDE_KEYS.length).toBe(73);
    expect(new Set(LUCIDE_KEYS).size).toBe(73);
    expect([...LUCIDE_KEYS].sort()).toEqual([...backendKeys].sort());
    expect(LUCIDE_KEYS).toContain('hammer');
  });

  it('ProjectIcon.vue 的 key → 组件映射覆盖全部 73 个白名单 key，且只引入这 73 个图标', () => {
    const source = fs.readFileSync(PROJECT_ICON_VUE, 'utf8');
    const importBlock = source.match(/import\s*\{([^}]*)\}\s*from\s*'lucide-vue-next'/);
    expect(importBlock, 'ProjectIcon.vue 应从 lucide-vue-next 静态命名导入').not.toBeNull();
    const imported = importBlock![1]
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
    expect(imported.length).toBe(73);

    const mapBlock = source.match(/const LUCIDE_COMPONENTS[^=]*=\s*\{([\s\S]*?)\n\};/);
    expect(mapBlock, 'ProjectIcon.vue 应有 LUCIDE_COMPONENTS 静态映射').not.toBeNull();
    const entries = Array.from(mapBlock![1].matchAll(/^\s*(?:'([^']+)'|([a-z0-9-]+)):\s*(\w+),?\s*$/gm)).map((m) => ({
      key: m[1] ?? m[2],
      comp: m[3]
    }));
    expect(entries.length).toBe(73);
    expect(entries.map((e) => e.key).sort()).toEqual([...LUCIDE_KEYS].sort());
    for (const entry of entries) {
      expect(imported, `${entry.key} 映射的组件 ${entry.comp} 未从 lucide-vue-next 导入`).toContain(entry.comp);
    }
  });

  it('ProjectIcon.vue / ProjectIconPicker.vue 不用 v-html 渲染图标，弹框具备 dialog 语义', () => {
    const iconSrc = fs.readFileSync(PROJECT_ICON_VUE, 'utf8');
    const pickerSrc = fs.readFileSync(PICKER_VUE, 'utf8');
    expect(iconSrc).not.toMatch(/\bv-html\s*=/);
    expect(pickerSrc).not.toMatch(/\bv-html\s*=/);
    expect(pickerSrc).toContain('role="dialog"');
    expect(pickerSrc).toContain('aria-modal="true"');
    expect(pickerSrc).toContain('placeholder="搜索图标..."');
    expect(pickerSrc).toContain('aria-pressed');
    expect(pickerSrc).toContain('@click.self="onCancel"');
  });
});

describe('表情清单完整性', () => {
  it('每个表情都能通过校验并原样存取，且含带组合符的长表情', () => {
    const values: string[] = [];
    for (const group of EMOJI_GROUPS) {
      for (const item of group.items) {
        values.push(item.value);
        const plan = normalizeProjectIcon(item.value);
        expect(plan, `${item.name} ${item.value} 应合法`).toEqual({ ok: true, value: item.value, error: null });
        expect(Array.from(item.value).length).toBeLessThanOrEqual(16);
      }
    }
    expect(new Set(values).size).toBe(values.length);
    for (const composite of ['👨‍👩‍👧‍👦', '👍🏽', '🇨🇳', '1️⃣', '🏳️‍🌈']) {
      expect(values).toContain(composite);
    }
    expect(searchEmoji('锤子').map((item) => item.value)).toContain('🔨');
  });
});

describe('normalizeProjectIcon 校验向量（与后端 normalizeIcon 同口径）', () => {
  it('null / 精确空串 → null（恢复默认文件夹图标）；空白串非法', () => {
    expect(normalizeProjectIcon(null)).toEqual({ ok: true, value: null, error: null });
    expect(normalizeProjectIcon(undefined)).toEqual({ ok: true, value: null, error: null });
    expect(normalizeProjectIcon('')).toEqual({ ok: true, value: null, error: null });
    expect(normalizeProjectIcon('  ')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat });
    expect(normalizeProjectIcon(' 😀')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat });
    expect(normalizeProjectIcon('😀 ')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat });
    expect(normalizeProjectIcon(' 😀 ')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat });
  });

  it('合法表情（含组合符长表情）原样返回，不拆不改写', () => {
    const valid = ['😀', '🔥', '⭐️', '👨‍👩‍👧‍👦', '👩‍💻', '👍🏽', '🇨🇳', '1️⃣', '1⃣', '#️⃣', '☀️', '🏳️‍🌈', '🏴󠁧󠁢󠁥󠁮󠁧󠁿'];
    for (const value of valid) {
      expect(normalizeProjectIcon(value), value).toEqual({ ok: true, value, error: null });
      expect(isValidProjectEmoji(value), value).toBe(true);
    }
  });

  it('合法 lucide 值原样返回（含 hammer 与带连字符 / 数字的 key）', () => {
    for (const value of ['lucide:hammer', 'lucide:trash-2', 'lucide:refresh-cw', 'lucide:alarm-clock', 'lucide:folder']) {
      expect(normalizeProjectIcon(value), value).toEqual({ ok: true, value, error: null });
    }
  });

  it('非法 lucide：未知 key / 大小写不符 / 空 key / 格式错 / 超长', () => {
    expect(normalizeProjectIcon('lucide:unicorn')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.lucideUnknownKey });
    expect(normalizeProjectIcon('lucide:Hammer')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.lucideBadKey });
    expect(normalizeProjectIcon('lucide:')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.lucideBadKey });
    expect(normalizeProjectIcon('lucide:hammer_x')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.lucideBadKey });
    expect(normalizeProjectIcon('lucide:' + 'a'.repeat(60))).toEqual({
      ok: false,
      value: null,
      error: PROJECT_ICON_ERROR.lucideTooLong
    });
  });

  it('超长表情：码点 >16 或整体 >64 字符都拒绝', () => {
    expect(normalizeProjectIcon('😀'.repeat(17))).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiTooLong });
    expect(normalizeProjectIcon('😀'.repeat(33))).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiTooLong });
    expect(normalizeProjectIcon('👨‍👩‍👧‍👦'.repeat(3))).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiTooLong });
  });

  it('HTML / SVG / URL / 任意串 / 孤立组合符 / 多表情无 ZWJ 一律拒绝', () => {
    const invalid = [
      '<b>x</b>',
      '<img src=x onerror=alert(1)>',
      '<svg></svg>',
      '<svg/onload=alert(1)>',
      'http://a.b',
      'https://example.com/icon.png',
      'data:image/svg+xml;base64,AAAA',
      'abc',
      '哈哈',
      'folder',
      '😀😀',
      '🇨🇳🇺🇸',
      '\uFE0F',
      '\u200D',
      '🏽',
      '\u20E3',
      '😀\u200D',
      '\u200D😀',
      '😀\u200D\u200D😀',
      '\uD83D'
    ];
    for (const value of invalid) {
      const plan = normalizeProjectIcon(value);
      expect(plan.ok, `${JSON.stringify(value)} 应非法`).toBe(false);
    }
    expect(normalizeProjectIcon('<b>x</b>')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat });
    expect(normalizeProjectIcon('<svg></svg>')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat });
    expect(normalizeProjectIcon('😀\u200D')).toEqual({ ok: false, value: null, error: PROJECT_ICON_ERROR.emojiBadFormat });
  });
});

describe('搜索：中文关键词 + 英文 key（大小写不敏感）', () => {
  it('Lucide：锤子 / hammer / 图表 / 火箭命中；空查询返回全部 73 个；无匹配返回空', () => {
    expect(searchLucideIcons('锤子').map((i) => i.key)).toContain('hammer');
    expect(searchLucideIcons('HAMMER').map((i) => i.key)).toContain('hammer');
    expect(searchLucideIcons('rocket').map((i) => i.key)).toContain('rocket');
    expect(searchLucideIcons('图表').map((i) => i.key)).toContain('trending-up');
    expect(searchLucideIcons('火箭').map((i) => i.key)).toContain('rocket');
    expect(searchLucideIcons('').length).toBe(73);
    expect(searchLucideIcons('   ').length).toBe(73);
    expect(searchLucideIcons('zzz-no-such-icon')).toEqual([]);
  });

  it('表情：锤子 / 图表 / 火箭命中；分组过滤不留空组', () => {
    expect(searchEmoji('锤子').map((i) => i.value)).toContain('🔨');
    expect(searchEmoji('图表').map((i) => i.value)).toContain('📊');
    expect(searchEmoji('火箭').map((i) => i.value)).toContain('🚀');
    const total = EMOJI_GROUPS.reduce((sum, g) => sum + g.items.length, 0);
    expect(searchEmoji('').length).toBe(total);
    expect(searchEmoji('zzz-no-such-emoji')).toEqual([]);

    const groups = filterEmojiGroups('火箭');
    expect(groups.length).toBeGreaterThan(0);
    for (const group of groups) {
      expect(group.items.length).toBeGreaterThan(0);
    }
    expect(groups.flatMap((g) => g.items.map((i) => i.value))).toContain('🚀');
    expect(filterEmojiGroups('zzz-no-such-emoji')).toEqual([]);
  });
});

describe('弹框选择：清空 / 恢复默认 / 初始选择 / 展示分类', () => {
  it('initialSelection：合法值沿用，空或非法值回退默认（null）', () => {
    expect(initialSelection(null)).toBeNull();
    expect(initialSelection('')).toBeNull();
    expect(initialSelection('lucide:hammer')).toBe('lucide:hammer');
    expect(initialSelection('👨‍👩‍👧‍👦')).toBe('👨‍👩‍👧‍👦');
    expect(initialSelection('lucide:unicorn')).toBeNull();
    expect(initialSelection('<b>x</b>')).toBeNull();
  });

  it('清空只把选择清成 null；恢复默认 = 清空后走同一校验/提交流程（value=null）', () => {
    expect(clearSelection()).toBeNull();
    expect(normalizeProjectIcon(clearSelection())).toEqual({ ok: true, value: null, error: null });
    expect(restoreDefaultPlan()).toEqual({ ok: true, value: null, error: null });
  });

  it('classifyProjectIcon：合法 lucide / 合法 emoji / 其余一律回退 default', () => {
    expect(classifyProjectIcon(null)).toEqual({ kind: 'default', value: null, key: null });
    expect(classifyProjectIcon('')).toEqual({ kind: 'default', value: null, key: null });
    expect(classifyProjectIcon('lucide:hammer')).toEqual({
      kind: 'lucide',
      value: 'lucide:hammer',
      key: 'hammer'
    });
    expect(classifyProjectIcon('👨‍👩‍👧‍👦')).toEqual({
      kind: 'emoji',
      value: '👨‍👩‍👧‍👦',
      key: null
    });
    expect(classifyProjectIcon('lucide:unicorn')).toEqual({ kind: 'default', value: null, key: null });
    expect(classifyProjectIcon('<b>x</b>')).toEqual({ kind: 'default', value: null, key: null });
  });
});
