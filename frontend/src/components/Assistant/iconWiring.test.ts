/**
 * 图标接线板 v1.4（2026-12-18）Q1–Q8 接线守卫：每个改动位置都接到统一入口 fileIconUrl / folderIconUrl，
 * 不再使用 ▤ / A / M / MD / TS 字符方块或通用 file 图标占位。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');

describe('图标接线板 Q1–Q8：统一走 fileIconUrl / folderIconUrl', () => {
  it('fileIcon.ts 暴露 folderIconUrl（文件夹图标单独入口）', () => {
    const src = read('fileIcon.ts');
    expect(src).toContain('export function folderIconUrl()');
    expect(src).toContain("urlOf('folder')");
  });

  it('Q1 审查列表两处 A/M 字母方块已移除，改为 16px 文件图标', () => {
    const fp = read('FilePanel.vue');
    expect(fp).not.toContain('fp-rrow-badge');
    expect(fp).not.toContain("row.created === true ? 'A' : row.created === false ? 'M' : '?'");
    expect(fp.match(/class="fp-rrow-icon" :src="fileIconUrl\(row\.path\)"/g)?.length).toBe(2);
  });

  it('Q2 审查详情顶栏路径前加 14px 文件图标', () => {
    const fp = read('FilePanel.vue');
    expect(fp).toContain('<img class="fp-rhead-ic" :src="fileIconUrl(reviewFile.file.path)"');
    expect(fp).toMatch(/\.fp-rhead-ic \{[\s\S]{0,120}width: 14px;[\s\S]{0,60}height: 14px;/);
  });

  it('Q3 文件树目录行用橙色文件夹、文件行按后缀用文件图标', () => {
    const fp = read('FilePanel.vue');
    expect(fp).toContain('<img class="fp-item-ic" :src="folderIconUrl()"');
    expect(fp).toContain('<img class="fp-item-ic" :src="fileIconUrl(node.path)"');
    expect(fp).toMatch(/\.fp-item-ic \{[\s\S]{0,120}width: 16px;[\s\S]{0,60}height: 16px;/);
  });

  it('Q4 文件页签与清单标题两处 ▤ 换成 14px 文稿图标', () => {
    const fp = read('FilePanel.vue');
    expect(fp).not.toContain('>▤<');
    expect(fp).toContain('<img class="fp-ic" :src="fileIconUrl(\'document\')" alt="" aria-hidden="true" /> 文件');
    expect(fp).toContain('<img v-else class="fp-ic" :src="fileIconUrl(\'document\')" alt="" aria-hidden="true" />');
    expect(fp).toMatch(/\.fp-ic \{[\s\S]{0,120}width: 14px;[\s\S]{0,60}height: 14px;/);
  });

  it('Q5 会话顶栏文件夹图标换成 ZCode 橙色文件夹（子页与普通会话两处）', () => {
    const ws = read('AssistantWorkspace.vue');
    expect(ws.match(/<img class="main-hd-ico" :src="folderIconUrl\(\)"/g)?.length).toBe(2);
    expect(ws).not.toContain('<IconSpan name="folder" :size="16" class="main-hd-ico" />');
    expect(ws).toMatch(/\.main-hd-ico \{[\s\S]{0,140}width: 16px;[\s\S]{0,60}height: 16px;/);
  });

  it('Q6 本轮改动标题图标与展开行字母方块换成文件图标', () => {
    const tb = read('TurnBlock.vue');
    expect(tb).toContain('<span class="tfc-ic"><img :src="fileIconUrl(\'document\')"');
    expect(tb).toContain('<img class="tfc-icon" :src="fileIconUrl(f.path)"');
    expect(tb).not.toContain('class="tfc-badge"');
    expect(tb).not.toContain('fileBadge(extOf(f.path))');
    expect(tb).toMatch(/\.tfc-icon \{[\s\S]{0,100}width: 16px;[\s\S]{0,50}height: 16px;/);
  });

  it('Q7 正文引用的文件卡片左侧按后缀换文件图标（22px）', () => {
    const tb = read('TurnBlock.vue');
    expect(tb).toContain('<span class="fr-ic"><img :src="fileIconUrl(f.path)"');
    expect(tb).not.toContain('<span class="fr-ic"><IconSpan name="file"');
    expect(tb).toMatch(/\.fr-ic \{[\s\S]{0,400}img \{[\s\S]{0,80}width: 22px;[\s\S]{0,40}height: 22px;/);
  });

  it('Q8 输入框引用胶囊路径前补 13px 文件图标', () => {
    const comp = read('Composer.vue');
    expect(comp).toContain('<img class="fqicon" :src="fileIconUrl(q.path)"');
    expect(comp).toContain("import { fileIconUrl } from './fileIcon';");
    expect(comp).toMatch(/\.fqicon \{[\s\S]{0,100}width: 13px;[\s\S]{0,50}height: 13px;/);
  });
});
