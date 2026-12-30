/**
 * 平台转向 Q6（默认装「所见即能用」）· 技能/模板可用性接线守卫。
 *
 * 纯函数 availability.ts 写好了不等于页面在用：这里读源码钉住
 * 工作台首屏 / 能力中心（只读与管理员技能库）/ 一键开启组件确实接上了标灰、原因、引导与刷新。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8');

describe('技能可用性接线', () => {
  const index = read('./index.vue');
  const strip = read('./skillStrip.ts');
  const caps = read('../assistant/caps/index.vue');
  const skillLib = read('../assistant/caps/SkillLibrary.vue');
  const guide = read('./ModuleEnableGuide.vue');
  const api = fs.readFileSync(path.resolve(HERE, '../../../api/smartdock/assistant/index.ts'), 'utf8');

  it('技能目录/详情 API 类型补齐后端 available / disabledReason / moduleKey（camelCase）', () => {
    expect(api).toContain('available?: boolean');
    expect(api).toContain('disabledReason?: string');
    expect(api).toContain('moduleKey?: string');
    expect(api).toContain('AssistantSkillCatalogItem');
  });

  it('工作台技能条归一化可用性并暴露不可用计数（不隐藏）', () => {
    expect(strip).toContain('normalizeSkillCatalog(');
    expect(strip).toContain('unavailableCount');
    expect(strip).toContain('moduleUnavailableCount');
    expect(strip).toContain('isModuleBlocked');
    expect(strip).not.toMatch(/filter\(\(s\) => s\.available\)/);
    expect(strip).not.toContain('关闭模块的技能由后端 /assistant/skills 直接过滤');
  });

  it('工作台首屏：不可用卡片标灰显示原因，点击去详情而不是预填；顶部有开启引导', () => {
    expect(index).toContain('<ModuleEnableGuide');
    expect(index).toContain('v-if="moduleUnavailableSkillCount > 0"');
    expect(index).toContain(':count="moduleUnavailableSkillCount"');
    expect(index).not.toContain(':count="unavailableSkillCount"');
    expect(index).toContain('@enabled="onSkillsEnabled"');
    expect(index).toContain("'is-unavailable': !s.available");
    expect(index).toContain('s.disabledReason');
    expect(index).toContain('暂不可用');
    expect(index).toMatch(/function pick\(s: SkillCandoRow\)[\s\S]{0,260}if \(!s\.available\)/);
    expect(index).toMatch(/router\.push\(\{ path: '\/agent\/caps', query: \{ s: 'skills', skill: s\.id \} \}\)/);
    expect(index).toMatch(/function onCardEnter\(s: SkillCandoRow\)[\s\S]{0,120}if \(!s\.available\) return;/);
  });

  it('能力中心只读技能列表/详情：标灰原因可见，点击仍打开详情，详情显示原因与开启指引', () => {
    expect(caps).toContain('<ModuleEnableGuide');
    expect(caps).toContain('v-if="moduleUnavailableReadSkillCount > 0"');
    expect(caps).toContain(':count="moduleUnavailableReadSkillCount"');
    expect(caps).not.toContain(':count="unavailableReadSkillCount"');
    expect(caps).toContain('@enabled="onReadSkillsEnabled"');
    expect(caps).toContain("'is-unavailable': !it.available");
    expect(caps).toContain('it.disabledReason');
    expect(caps).toContain('@click="openReadSkill(it.id)"');
    expect(caps).toContain('readSkillAvailability');
    expect(caps).toContain('readSkillGuide');
    expect(caps).toContain('skill-unavail');
    expect(caps).toContain('moduleBlocked: isModuleBlocked');
  });

  it('能力中心管理员技能库：列表标灰显示原因、详情给开启指引、顶部同样有引导', () => {
    expect(skillLib).toContain('getAssistantSkillCatalog({ silent: true })');
    expect(skillLib).toContain('normalizeSkillCatalog(');
    expect(skillLib).toContain("'is-unavailable': rowUnavailable(row.skillId)");
    expect(skillLib).toContain('rowDisabledReason(row.skillId)');
    expect(skillLib).toContain('activeUnavailableGuide');
    expect(skillLib).toContain('<ModuleEnableGuide');
    expect(skillLib).toContain('v-if="moduleUnavailableCount > 0"');
    expect(skillLib).toContain(':count="moduleUnavailableCount"');
    expect(skillLib).toContain('moduleBlocked: activeRow.value ? isModuleBlocked');
    expect(skillLib).toContain("route.query.skill");
  });
});

describe('一键开启组件 · 逐模块开启与 canEdit 闸', () => {
  const guide = read('./ModuleEnableGuide.vue');
  const pure = read('./availability.ts');

  it('按钮只在 canEdit 时渲染；成员文案由 enableGuideText 给出「找管理员开启」', () => {
    expect(guide).toContain('v-if="canEdit"');
    expect(guide).toContain('enableGuideText(');
    expect(guide).toContain('moduleStore.canEdit');
  });

  it('点击走 enableRequiredModules：只开缺的模块、不用 MINIMAL 关掉其它模块、落地结果、刷新目录、成功后 emit enabled', () => {
    expect(guide).toContain('enableRequiredModules(');
    expect(guide).toContain('switchModule');
    expect(guide).not.toContain('applyModulePreset');
    expect(guide).toContain('moduleStore.applyResult');
    expect(guide).toContain('moduleStore.fetch(true)');
    expect(guide).toContain("emit('enabled')");
    expect(guide).toContain('ElMessage.error(');
  });

  it('纯函数先判 canEdit：只读成员不调写接口，不刷新', () => {
    expect(pure).toContain('if (!deps.canEdit) return false;');
  });
});
