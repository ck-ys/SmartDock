/**
 * 2026-12-31 定价优化批 D15：AI 配置页旧的「厂商倍率」框改名「展示用倍率（不参与扣费）」，
 * 删掉「最终倍率 = 厂商倍率 × 模型倍率」这种与实际计费相反的表述（实际扣费按三层倍率只取一层）。
 * 不删功能、不动保存逻辑。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const page = readFileSync(resolve(__dirname, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('D15 旧「厂商倍率」框改名展示用倍率', () => {
  it('页面上不再出现旧称「厂商倍率」', () => {
    expect(page).not.toContain('厂商倍率');
  });

  it('输入框改名「展示用倍率（不参与扣费）」并写清只取一层', () => {
    expect(page).toContain('展示用倍率（不参与扣费）');
    expect(page).toContain('仅作展示，实际扣费按定价中心的三层倍率只取一层');
    expect(page).not.toContain('最终倍率 = 厂商倍率');
  });

  it('不删功能、不动保存逻辑：读取与保存入口仍在', () => {
    expect(page).toContain('getAiProviderRate');
    expect(page).toContain('saveAiProviderRate');
    expect(page).toContain('onSaveProviderRate');
    expect(page).toContain('providerMultiplier: value');
  });
});
