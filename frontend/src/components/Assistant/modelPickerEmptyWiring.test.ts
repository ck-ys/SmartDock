import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'Composer.vue'), 'utf8').replace(/\r\n/g, '\n');
const TPL = SRC.slice(0, SRC.indexOf('<script setup'));

function fnBody(src: string, start: string, endMarker: string): string {
  const at = src.indexOf(start);
  expect(at, `missing: ${start}`).toBeGreaterThanOrEqual(0);
  const rest = src.slice(at);
  const end = rest.indexOf(endMarker);
  expect(end, `missing end marker: ${endMarker}`).toBeGreaterThan(0);
  return rest.slice(0, end);
}

/**
 * Q2-1（2026-12-31 拍板案 1）：工作台模型选择器空态 / 自选关的入口接线守卫。
 * 真机观感与交互在活体验收里验；这里读源码钉「空厂商入口已收进 choiceOn、空态卡与角色分支真的接上了」，
 * 防后来又被改回「空清单仍渲染厂商行 + 搜索」。
 */
describe('Q2-1 工作台模型选择器：空态卡与空入口收起', () => {
  it('厂商行 .zprov、其后分隔线与「模型」搜索行都在 choiceOn 模板分支内', () => {
    const zprovAt = TPL.indexOf('class="zprov"');
    expect(zprovAt).toBeGreaterThan(-1);
    // 最近的模板条件必须就是 v-if="choiceOn"，且分支覆盖 zprov 与搜索行
    const wrapAt = TPL.lastIndexOf('<template v-if="choiceOn">', zprovAt);
    expect(wrapAt).toBeGreaterThan(-1);
    const wrapEnd = TPL.indexOf('</template>', wrapAt);
    expect(wrapEnd).toBeGreaterThan(zprovAt);
    const wrap = TPL.slice(wrapAt, wrapEnd);
    expect(wrap).toContain('class="zprov"');
    expect(wrap).toContain('class="zsep"');
    expect(wrap).toContain('class="zsrow"');
    expect(wrap).toContain('placeholder="搜索模型..."');
  });

  it('choiceEmpty 判定 = 允许自选(1) 且可选清单为空', () => {
    expect(SRC).toContain(
      "const choiceEmpty = computed(() => modelChoice.value?.allowUserSwitch === '1' && (modelChoice.value?.options?.length ?? 0) === 0);"
    );
  });

  it('空态卡四句文案存在，且按 canManageModels 分管理员按钮与普通成员文案', () => {
    const cardAt = TPL.indexOf('v-if="choiceEmpty"');
    expect(cardAt).toBeGreaterThan(-1);
    const cardEnd = TPL.indexOf('<!-- ⑤ 思考强度', cardAt);
    expect(cardEnd).toBeGreaterThan(cardAt);
    const card = TPL.slice(cardAt, cardEnd);
    expect(card).toContain('暂时没有可选模型');
    expect(card).toContain('管理员设置的开放范围里没有可用模型（可能没配价或已停用）');
    // 管理员：按钮「去模型设置」；普通成员：纯文案「请联系管理员」（无按钮）
    expect(card).toContain('v-if="canManageModels"');
    expect(card).toContain('@click.stop="goModelSettings"');
    expect(card).toContain('>去模型设置<');
    const btnAt = card.indexOf('>去模型设置<');
    expect(btnAt).toBeGreaterThan(-1);
    expect(card.indexOf('v-if="canManageModels"')).toBeLessThan(btnAt);
    expect(card.indexOf('v-else', btnAt)).toBeGreaterThan(btnAt);
    expect(card.indexOf('v-else', btnAt)).toBeLessThan(card.indexOf('请联系管理员'));
    // 角色入口沿用既有权限判定（smartdock:ai:add / smartdock:ai:edit）
    expect(SRC).toContain("const canManageModels = checkPermi(['smartdock:ai:add', 'smartdock:ai:edit']);");
  });

  it('「去模型设置」先关弹层再跳 /agent/settings?s=model', () => {
    const go = fnBody(SRC, 'function goModelSettings()', '/** 滑杆点按/拖动');
    expect(go).toContain('closeComboPop();');
    expect(go).toContain("router.push('/agent/settings?s=model')");
    expect(go.indexOf('closeComboPop();')).toBeLessThan(go.indexOf("router.push('/agent/settings?s=model')"));
  });

  it('非 choiceOn 时只读默认行 .zro 保留，空态卡只在 choiceEmpty 时显示；正常交互不动', () => {
    expect(SRC).toContain('<div v-if="!choiceOn && defaultBadgeOn" class="zro">默认模型 · {{ defaultBadgeLabel }}</div>');
    const zroAt = TPL.indexOf('class="zro"');
    const cardAt = TPL.indexOf('v-if="choiceEmpty"');
    expect(zroAt).toBeGreaterThan(-1);
    expect(cardAt).toBeGreaterThan(zroAt);
    // 空态卡受 choiceEmpty（allowUserSwitch === '1'）控制；只读默认行不依赖 choiceEmpty
    expect(TPL.slice(zroAt, cardAt)).not.toContain('choiceEmpty');
    // 正常交互未被改动：厂商子菜单、思考强度滑杆、管理模型入口仍在
    expect(TPL).toContain('class="zsub"');
    expect(TPL).toContain('class="zslider"');
    expect(TPL).toContain('@click.stop="goManageModels"');
  });

  it('2027-01-01 审查回修：子栏同时受 choiceOn 约束，刷新返回空清单时收起子栏与搜索', () => {
    expect(TPL).toContain('v-if="providerMenuOpen && choiceOn"');
    const refresh = fnBody(SRC, 'async function refreshChoice()', 'function retryChoice()');
    expect(refresh).toMatch(/if \(!choiceOn\.value\) \{\s*closeProviderMenu\(\);\s*pickerQuery\.value = '';\s*\}/);
  });
});
