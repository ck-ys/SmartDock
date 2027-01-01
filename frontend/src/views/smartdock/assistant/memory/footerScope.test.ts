// @vitest-environment jsdom
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { compileStyle, parse } from '@vue/compiler-sfc';
import { expect, it } from 'vitest';

it('编译后的桌面留白只命中后台记忆页脚，不影响规则页和工作台', () => {
  const filename = resolve(__dirname, 'index.vue');
  const { styles } = parse(readFileSync(filename, 'utf8')).descriptor;
  const style = styles.find((s) => s.content.includes('.mem-foot'))!;
  const result = compileStyle({ filename, source: style.content, scoped: style.scoped, preprocessLang: 'scss', id: 'data-v-memory' });
  expect(result.errors).toEqual([]);

  // jsdom 不计算媒体查询，取出真实桌面规则，在三处 DOM 上分别验证编译后的选择器。
  const sheet = new CSSStyleSheet();
  sheet.replaceSync(result.code);
  const selectors = [...sheet.cssRules]
    .filter((rule): rule is CSSMediaRule => rule instanceof CSSMediaRule && rule.conditionText.includes('min-width: 993px'))
    .flatMap((rule) => [...rule.cssRules])
    .filter((rule): rule is CSSStyleRule => rule instanceof CSSStyleRule && rule.style.paddingRight === '72px')
    .map((rule) => rule.selectorText);
  expect(selectors).toHaveLength(1);
  const page = document.createElement('div');
  const memory = '<div class="dcs-as-memory" data-v-memory><div class="mem-foot" data-v-memory></div></div>';
  page.innerHTML = `<section class="app-main">${memory}</section><section class="app-main"><div class="risk-rules"></div></section>${memory}`;
  expect([...page.querySelectorAll(selectors[0])]).toEqual([page.querySelector('.app-main .mem-foot')]);
});
