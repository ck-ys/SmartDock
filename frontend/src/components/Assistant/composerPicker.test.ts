import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'Composer.vue'), 'utf8');

/**
 * 模型选择器 Q3-1（2026-12-13 拍板：跟 ZCode 一模一样）。
 * 纯读源码钉结构：真实观感与交互在真机截图/活体验收里验，这里防「后来又把两栏/搜索/状态改回去」。
 * 三档是后端真实语义（fast/balanced/deep），ZCode 第 4 档在本仓没有独立档位——不造假档。
 */
describe('模型选择器：左模型栏 + 右供应商子栏（Q3-1）', () => {
  it('入口 pill 可回焦，弹层是 dialog 且厂商行可展开子栏', () => {
    expect(SRC).toContain('ref="comboTriggerRef"');
    expect(SRC).toContain('class="autopop tpop mpop zpicker"');
    expect(SRC).toContain('aria-haspopup="menu"');
    expect(SRC).toContain('data-model-row');
    expect(SRC).toContain('data-provider-row');
    // 只钉选择器自身的 dialog，避免别处 dialog 让断言恒真
    const picker = SRC.slice(SRC.indexOf('ref="pickerRef"'), SRC.indexOf('① 厂商行'));
    expect(picker).toContain('role="dialog"');
    // 模板里只有「跟随默认」+ v-for 两处模型行；只留在 JS 选择器字符串里不算
    expect((SRC.match(/^\s*data-model-row\s*$/gm) ?? []).length).toBe(2);
  });

  it('供应商子栏 256px，默认右侧、空间不够翻左侧，窄屏变面板内二级页', () => {
    expect(SRC).toMatch(/\.zsub\s*\{[^}]*width:\s*256px;/);
    expect(SRC).toMatch(/\.zsub\s*\{[^}]*max-height:\s*430px;/);
    expect(SRC).toMatch(/&\.side-right\s*\{[^}]*left:\s*calc\(100% \+ 8px\);/);
    expect(SRC).toMatch(/&\.side-left\s*\{[^}]*right:\s*calc\(100% \+ 8px\);/);
    expect(SRC).toMatch(/@media \(max-width: 640px\)/);
    expect(SRC).toContain("providerSide.value = spaceRight >= 276 ? 'right' : 'left';");
  });

  it('搜索只搜当前厂商，空态有「未找到匹配模型」与清空', () => {
    expect(SRC).toContain("placeholder=\"搜索模型...\"");
    expect(SRC).toContain('未找到匹配模型');
    expect(SRC).toContain('清除搜索');
    // 接了 @/modelPicker 的 filterPickerModels 才算数；纯函数单测不能替代这行接线
    expect(SRC).toMatch(/const pickerModels = computed\(\(\) => filterPickerModels\(/);
    // 旧「跨厂商平铺」口径不再出现
    expect(SRC).not.toContain('搜索态跨厂商平铺');
  });

  it('加载/失败两态：转圈、红条、重试都接在 refreshChoice 上', () => {
    expect(SRC).toContain('v-if="choiceLoading" class="zspin"');
    expect(SRC).toContain('v-if="choiceError" class="zalert"');
    expect(SRC).toContain('@click.stop="retryChoice"');
    expect(SRC).toMatch(/choiceLoading\.value = true;/);
    expect(SRC).toMatch(/choiceLoading\.value = false;/);
    expect(SRC).toMatch(/choiceError\.value = true;/);
    // 重试必须真的重拉，变成空函数也要红
    expect(SRC).toMatch(/function retryChoice\(\) \{\s*void refreshChoice\(\);/);
  });

  it('键盘：搜索框 ↓ 进列表，↑↓ 在行间移动，Esc 关闭并回焦入口', () => {
    expect(SRC).toContain('@keydown.down.stop.prevent="focusFirstModel"');
    expect(SRC).toContain('@keydown.down.stop.prevent="moveModel(1)"');
    expect(SRC).toContain('@keydown.up.stop.prevent="moveModel(-1)"');
    expect(SRC).toContain('@keydown.esc.stop.prevent="closeComboPop"');
    expect(SRC).toContain('comboTriggerRef.value?.focus();');
    expect(SRC).toContain("querySelectorAll<HTMLElement>('[data-model-row]')");
  });

  it('思考强度仍是后端真实三档，不画 ZCode 第四档', () => {
    const think = SRC.slice(SRC.indexOf('const THINK = ['), SRC.indexOf('/** 身份化快捷 chips'));
    expect((think.match(/tier:/g) ?? []).length).toBe(3);
    expect(SRC).not.toContain("label: '最高'");
    expect(SRC).toContain('本仓三档=三个圆点');
  });

  it('旧混合版的钥匙/单价行已移除（不再回潮）', () => {
    expect(SRC).not.toContain('modelPriceLine');
    expect(SRC).not.toContain('listAiProviderAccessKeys');
    expect(SRC).not.toContain('.zconn');
    expect(SRC).not.toContain('.mprice');
  });

  it('管理员关掉自选时只留只读组头：模型行不渲染、pickModel 不写 pin', () => {
    const listStart = SRC.indexOf('class="zmlist"');
    const listEnd = SRC.indexOf('<div class="zsep" />', listStart);
    const list = SRC.slice(listStart, listEnd);
    // 整组模型行必须在 choiceOn 的模板分支里，且分支开在 v-for 之前
    expect(list).toContain('<template v-if="choiceOn">');
    expect(list.indexOf('<template v-if="choiceOn">')).toBeLessThan(list.indexOf('v-for="o in pickerModels"'));
    expect(list).toContain('v-if="!choiceOn && defaultBadgeOn"');
    const pick = SRC.slice(SRC.indexOf('function pickModel('), SRC.indexOf('/** 输入条弹层互斥'));
    expect(pick).toContain('if (!choiceOn.value)');
    expect(pick).toContain('return;');
  });

  it('徽标/失败条用 Element Plus 语义变量，深色主题不出现白底硬编码', () => {
    expect(SRC).toContain('background: var(--el-color-success-light-9);');
    expect(SRC).toContain('background: var(--el-color-warning-light-9);');
    expect(SRC).toContain('background: var(--el-color-danger-light-9);');
    const badge = SRC.slice(SRC.indexOf('  .pbadge {'), SRC.indexOf('  .zprov .pchev {'));
    expect(badge.length).toBeGreaterThan(0);
    expect(badge).not.toContain('#e8f7ef');
    expect(badge).not.toContain('#fff4e5');
    const alert = SRC.slice(SRC.indexOf('  .zalert {'), SRC.indexOf('  .zsub {'));
    expect(alert.length).toBeGreaterThan(0);
    expect(alert).not.toContain('#fef2f2');
    expect(alert).not.toContain('#b91c1c');
  });
});
