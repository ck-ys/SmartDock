import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (p: string) => fs.readFileSync(p, 'utf8');
const COMPOSER = read(path.resolve(HERE, 'Composer.vue'));
const USE = read(path.resolve(HERE, 'useAssistant.ts'));
const API = read(path.resolve(HERE, '../../api/smartdock/assistant/index.ts'));
const templateOf = (s: string) => s.slice(0, s.indexOf('<script setup'));

describe('联网搜索不做输入框开关（2026-12-19 改规：内置工具自动可用）', () => {
  it('Composer 工具栏没有「联网」按钮/开关或相关状态接线', () => {
    const tpl = templateOf(COMPOSER);
    expect(tpl).not.toContain('data-web-toggle');
    expect(tpl).not.toContain('web-toggle');
    expect(tpl).not.toContain('toggleWebSearch');
    expect(tpl).not.toMatch(/<span[^>]*>\s*联网\s*<\/span>/);
    expect(COMPOSER).not.toContain("from './webOnState'");
    expect(COMPOSER).not.toContain('webSearchButtonState');
    expect(COMPOSER).not.toContain('webSearchVisibleOn');
    expect(COMPOSER).not.toContain('readWebOnNow');
  });

  it('useAssistant 不再读取 webOnState 或显式发送 webSearchEnabled（后端缺省即默认可用）', () => {
    expect(USE).not.toContain("from './webOnState'");
    expect(USE).not.toContain('webSearchEnabled');
    expect(USE).not.toContain('currentWebOn');
  });

  it('Composer 不残留联网开关的死样式与过期注释', () => {
    expect(COMPOSER).not.toContain('arow.webrow');
    expect(COMPOSER).not.toContain('.wsw');
    expect(COMPOSER).not.toContain('web-out');
    expect(COMPOSER).not.toContain('联网钮已在 430 档让位');
    expect(COMPOSER).not.toContain('技能胶囊已挪联网旁');
    expect(COMPOSER).not.toContain('状态弹窗联网行');
  });

  it('AssistantStatus 仍保留只读用量字段（设置页用量卡与 /assistant/status 对齐）', () => {
    const status = API.slice(
      API.indexOf('export interface AssistantStatus'),
      API.indexOf('export interface AssistantConversation')
    );
    for (const f of [
      'websearchUsedToday?: number;',
      'websearchLimit?: number;',
      'websearchTurnLimit?: number;',
      'websearchSessionLimit?: number;',
      'websearchCacheMinutes?: number;',
      'websearchSessionUsed?: number;'
    ]) {
      expect(status).toContain(f);
    }
  });
});
