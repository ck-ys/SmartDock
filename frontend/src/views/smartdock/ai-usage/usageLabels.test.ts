/**
 * Q4.23 用量明细场景 / 错误列人话映射。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { sceneLabel, usageErrorTitle } from './usageLabels';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const page = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.23 场景列人话映射', () => {
  it('带后缀的会话场景串也映射为助手对话（第 N 轮）', () => {
    expect(sceneLabel('assist:chat:seq1:thyppmr12q')).toBe('助手对话（第 1 轮）');
    expect(sceneLabel('assist:chat:seq12:th12ab34cd')).toBe('助手对话（第 12 轮）');
    expect(sceneLabel('assist:chat:seq1|sidecar:title')).toBe('助手对话（第 1 轮） · 标题生成');
    expect(sceneLabel('sidecar:followup')).toBe('追问建议');
    expect(sceneLabel('est')).toBe('费用预估');
    expect(sceneLabel('unknown:seg')).toBe('unknown:seg');
    expect(sceneLabel('')).toBe('--');
  });
});

describe('Q4.23 错误列人话映射', () => {
  it('model stream error 改模型流式响应异常，其他错误沿用公共人话映射', () => {
    expect(usageErrorTitle('model stream error')).toBe('模型流式响应异常');
    expect(usageErrorTitle('Model Stream Error: upstream closed')).toBe('模型流式响应异常');
    expect(usageErrorTitle('429 too many requests')).toBe('请求太频繁或额度受限，稍等片刻再试');
    expect(usageErrorTitle('短错误')).toBe('短错误');
    expect(usageErrorTitle('')).toBe('');
  });

  it('页面接线：场景与错误列都走映射函数', () => {
    expect(page).toContain("from './usageLabels'");
    expect(page).toContain('usageErrorTitle(row.errorMsg)');
    expect(page).toContain(':title="usageErrorTitle(row.errorMsg)"');
    expect(page).not.toContain(':title="row.errorMsg"');
    expect(page).toContain('sceneLabel(row.scene)');
  });
});
