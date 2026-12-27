import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
// 词典是纯模块（node 环境直接引用）；useAssistant.ts 只读源码钉住三处 fallback 的接线
import { ACT, toolVerb } from './toolVerbs';
import { SCENE_TOOLS } from '@/views/smartdock/assistant/admin/toolScene';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'useAssistant.ts'), 'utf8').replace(/\r\n/g, '\n');

/** 工具名 → 中文动词：注册的工具必须都登记，未知工具不得英文直出。 */
const CN = /[\u4e00-\u9fff]/;
const ASCII_LETTER_OR_UNDERSCORE = /[A-Za-z_]/;

describe('ACT 工具词典与查表函数', () => {
  it('技能工具与工具名册里的注册工具都有中文名', () => {
    const registered = [...SCENE_TOOLS.map((t) => t.name), 'load_skill_through_path', 'submit_team_plan'];
    for (const name of registered) {
      expect(ACT[name], `${name} 未在 ACT 登记中文名`).toBeTruthy();
      // 中文名里可以带 PDF 这类通用缩写，但不许是把英文工具名换个写法直出
      expect(ACT[name], `${name} 的中文名必须是中文`).toMatch(CN);
      expect(ACT[name], `${name} 不得含下划线`).not.toContain('_');
      expect(ACT[name], `${name} 不得等于英文工具名`).not.toBe(name);
      expect(ACT[name], `${name} 不得是去下划线的英文工具名`).not.toBe(name.replace(/_/g, ' '));
    }
  });

  it('load_skill_through_path / view_skill →「读技能」', () => {
    expect(toolVerb('load_skill_through_path')).toBe('读技能');
    expect(toolVerb('view_skill')).toBe('读技能');
  });

  it('未知工具不直出英文，统一中文兜底', () => {
    const out = toolVerb('some_unknown_tool');
    expect(out).toMatch(CN);
    expect(out).not.toMatch(ASCII_LETTER_OR_UNDERSCORE);
    expect(out).not.toContain('some');
  });

  it('useAssistant 的三处 tool 动词 fallback 都走 toolVerb，不再 replace 下划线直出', () => {
    expect(SRC).toContain('toolVerb(String(s.name))');
    expect(SRC).toContain('toolVerb(name)');
    expect(SRC).toContain('toolVerb(dname)');
    expect(SRC).not.toContain("replace(/_/g, ' ')");
    // 词典挪成纯模块后，TurnBlock / audit / admin 仍从 useAssistant 取 ACT：转出与引用不许断
    expect(SRC).toContain("import { ACT, toolVerb } from './toolVerbs';");
    expect(SRC).toMatch(/^export \{ ACT \};$/m);
  });
});
