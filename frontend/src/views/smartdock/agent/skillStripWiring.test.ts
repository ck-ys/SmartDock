import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 「模块开关后跟着重读」的接线守卫（平台转向 STEP 3 · Q5 技能条随模块隐藏，2026-12-14）
 *
 * 技能目录接口 /assistant/skills 在后端已按模块状态过滤（关闭模块的技能不下发）。
 * 但界面只在挂载时读一次：别的标签页（或本页停留期间）有人关了模块，本页的技能条、
 * 左栏「技能 N」计数都不动，要刷新才对——「关了还在」正是模块闸最忌讳的假象。
 * 这里钉住两处都登记了跟随；行为断言在 skillStrip.test.ts / useModuleChange.test.ts。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8');

describe('技能条 / 左栏计数跟着模块开关重读', () => {
  it('工作台首页的技能条走 useSkillStrip，并登记了跟随', () => {
    const source = read('./index.vue');
    expect(source).toContain('useSkillStrip()');
    expect(source).toContain('followModuleChanges()');
  });

  it('首页不再自己拼三路技能请求——两条路各读各的，改一处漏一处', () => {
    const source = read('./index.vue');
    expect(source).not.toMatch(/getAssistantSkillCatalog\(/);
    expect(source).not.toMatch(/getAssistantRecentSkills\(/);
  });

  it('左栏计数登记了跟随（技能 N 随模块开关变）', () => {
    const source = read('./AgentSideNav.vue');
    expect(source).toContain('useOnModuleChange(loadCounts)');
  });
});
