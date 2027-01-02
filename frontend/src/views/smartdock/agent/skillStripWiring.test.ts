import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 「模块开关后跟着重读」的接线守卫（平台转向 STEP 3 · Q5 技能条随模块隐藏，2026-12-14）
 *
 * 技能目录接口 /assistant/skills 在后端已按模块状态过滤（关闭模块的技能不下发）。
 * 但界面只在挂载时读一次：别的标签页（或本页停留期间）有人关了模块，本页的技能条不动，要刷新才对——
 * 「关了还在」正是模块闸最忌讳的假象。2026-12-15 左栏改成 ZCode 极简后不再显示技能计数，
 * 技能条是唯一取数口；这里钉住首页登记了跟随、左栏不再重复拉一份。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.join(HERE, rel), 'utf8');

describe('技能条跟着模块开关重读', () => {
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

  it('左栏不再重复拉技能目录（ZCode 极简三行不带计数）', () => {
    const source = read('./AgentSideNav.vue');
    expect(source).not.toContain('getAssistantSkillCatalog');
    expect(source).not.toContain('useOnModuleChange');
  });
});

describe('Q5-1 工作台推荐区：同组可用靠前、受限卡换「查看原因」', () => {
  it('保留推荐池原顺序，先取一批再按可用性排序，不能把受限卡挪到下一批', () => {
    const source = read('./index.vue');
    expect(source).toContain(
      "import { buildCardPool, cardBatch, nextCardOffset, hasNextCardBatch, sortAvailableFirst } from '@/components/Assistant/homeCards';"
    );
    expect(source).toMatch(/const cardPool = computed<SkillCandoRow\[]>\(\(\) =>\s*buildCardPool\(/);
    expect(source).toContain('const visibleCards = computed(() => sortAvailableFirst(cardBatch(cardPool.value, cardOffset.value)));');
  });

  it('受限卡的箭头换成「查看原因」，可用卡仍保留箭头与直达预填', () => {
    const source = read('./index.vue');
    expect(source).toMatch(/<span v-if="!s\.available" class="ag-card-more">查看原因<\/span>/);
    expect(source).toMatch(/<IconSpan v-else class="ag-card-go" name="arrow-right" :size="13" \/>/);
    expect(source).toContain('点击查看原因');
    // 原有可用卡点击直达输入框的逻辑保留
    expect(source).toContain('wsRef.value?.setDraft(sentenceOf(s));');
    expect(source).toContain('wsRef.value?.focusComposer();');
  });
});
