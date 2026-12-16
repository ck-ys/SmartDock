import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { filterSettingsSearch, SETTINGS_SEARCH_INDEX } from './settingsSearch';

const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('设置页搜索索引', () => {
  it('空查询返回全部，且 id 唯一', () => {
    const all = filterSettingsSearch('   ');
    expect(all.length).toBe(SETTINGS_SEARCH_INDEX.length);
    const ids = all.map((e) => e.id);
    expect(new Set(ids).size).toBe(ids.length);
  });

  it('按标题命中并保持索引顺序', () => {
    const hits = filterSettingsSearch('发送');
    expect(hits[0].id).toBe('send-key');
    expect(hits.some((h) => h.id === 'send-key')).toBe(true);
  });

  it('按说明与关键词命中，且不区分大小写', () => {
    expect(filterSettingsSearch('动画').map((e) => e.id)).toContain('motion');
    expect(filterSettingsSearch('DARK').map((e) => e.id)).toContain('theme-mode');
    expect(filterSettingsSearch('默认密码').map((e) => e.id)).toContain('default-pwd-reminder');
    expect(filterSettingsSearch('mcp').map((e) => e.id)).toContain('cap-mcp');
    expect(filterSettingsSearch('记忆 条数').map((e) => e.id)).toContain('memory-usage');
  });

  it('无匹配返回空数组；外链条目带 to', () => {
    expect(filterSettingsSearch('不存在的设置xyz')).toEqual([]);
    const links = SETTINGS_SEARCH_INDEX.filter((e) => e.section === 'link');
    expect(links.length).toBeGreaterThan(0);
    expect(links.every((e) => typeof e.to === 'string' && e.to.startsWith('/agent/caps'))).toBe(true);
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'deployment-mode')?.to).toBe('/agent/deployment');
  });

  it('每个本页设置项在设置页里都有 data-set-row 锚点（搜索定位不许落空）', () => {
    const source = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    const pageRows = SETTINGS_SEARCH_INDEX.filter((e) => !e.to);
    const missing = pageRows.filter((e) => !source.includes(`data-set-row="${e.id}"`)).map((e) => e.id);
    expect(missing).toEqual([]);
  });

  it('部署形态在设置左栏有入口（首启向导承诺「设置 → 部署形态」）', () => {
    const source = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    expect(source).toContain("to: '/agent/deployment'");
    expect(source).toContain("label: '部署形态'");
  });

  it('搜索入口与弹层已接线（按钮 + 弹层 + 定位高亮）', () => {
    const source = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    expect(source).toContain('class="set-search"');
    expect(source).toContain('class="ss-dialog"');
    expect(source).toContain('filterSettingsSearch(searchQuery.value)');
    expect(source).toContain('data-set-row');
    expect(source).toContain("classList.add('set-found')");
  });

  it('「过程显示」开关已从模型弹层移到设置页（与工作台共用 showThink 单例）', () => {
    const settings = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    expect(settings).toContain('data-set-row="show-thinking"');
    expect(settings).toContain('assistant.setThinkShow(v)');
    expect(filterSettingsSearch('思考').map((e) => e.id)).toContain('show-thinking');
    const composer = fs.readFileSync(path.join(HERE, '../../../components/Assistant/Composer.vue'), 'utf8');
    expect(composer).not.toContain('think-show');
    expect(composer).not.toContain('class="apopt tshow"');
  });
});
