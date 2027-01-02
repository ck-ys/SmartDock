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
    // 2026-12-17 用户要求去掉「跟随默认」行：列表只列模型行（模板一处 data-model-row）
    expect((SRC.match(/^\s*data-model-row\s*$/gm) ?? []).length).toBe(1);
    expect(SRC).not.toContain('>跟随默认<');
    expect(SRC).not.toContain('{{ defaultModelLabel }}');
    // 弹层是触发钮的兄弟节点（Q10/Q11），不再嵌在 button 里
    const wrap = SRC.slice(SRC.indexOf('<span class="combowrap">'), SRC.indexOf('</span>', SRC.indexOf('</div>', SRC.indexOf('class="autopop tpop mpop zpicker"'))));
    expect(wrap).toContain('ref="comboTriggerRef"');
    expect(wrap).toContain('ref="pickerRef"');
  });

  it('厂商入口仅鼠标指针悬停展开，触屏沿用单击', () => {
    const trigger = SRC.slice(SRC.indexOf('class="zprov"'), SRC.indexOf('class="pname"'));
    expect(trigger).toContain('@pointerenter="openProviderMenuOnHover"');
    expect(trigger).not.toContain('@mouseenter');
    expect(trigger).toContain('@click.stop="toggleProviderMenu()"');
    const hover = SRC.slice(SRC.indexOf('function openProviderMenuOnHover('), SRC.indexOf('function toggleProviderMenu('));
    expect(hover).toMatch(/if \(event.pointerType !== 'mouse'[^)]*\) \{\s*return;/);
  });

  it('模型面板展开时才把输入卡抬到项目栏上方', () => {
    expect(SRC).toMatch(/\.has-folder-bar \.box:has\(\.mpop\)\s*\{\s*z-index: 3;/);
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
    const picker = SRC.slice(SRC.indexOf('ref="pickerRef"'), SRC.indexOf('<!-- 供应商子栏'));
    expect(picker).toContain('@keydown.esc.stop.prevent="escClosePop"');
    expect(picker).not.toContain('@keydown.esc.stop.prevent="closeComboPop"');
    const esc = SRC.slice(SRC.indexOf('function escClosePop()'), SRC.indexOf('defineExpose({'));
    expect(esc).toMatch(/if \(providerMenuOpen.value\)[\s\S]*closeProviderMenu\(true\)[\s\S]*if \(comboPopOpen.value\)[\s\S]*closeComboPop\(\)/);
    expect(SRC).toContain('comboTriggerRef.value?.focus();');
    expect(SRC).toContain("querySelectorAll<HTMLElement>('[data-model-row]')");
  });

  it('思考强度仍是后端真实三档，不画 ZCode 第四档', () => {
    const think = SRC.slice(SRC.indexOf('const THINK = ['), SRC.indexOf('/** 身份化快捷 chips'));
    expect((think.match(/tier:/g) ?? []).length).toBe(3);
    expect(SRC).not.toContain("label: '最高'");
  });

  it('Q3 回退（2026-12-17）：思考强度对齐 ZCode 绿色滑杆 + 三档圆点 + 最深档气泡，无逐档 toast', () => {
    const seg = SRC.slice(SRC.indexOf('<!-- ⑤ 思考强度'), SRC.indexOf('<!-- 供应商子栏'));
    expect(seg).toContain('class="zslider"');
    expect(seg).toContain('role="slider"');
    expect(seg).toContain(':aria-valuemin="1"');
    expect(seg).toContain(':aria-valuemax="THINK.length"');
    expect(seg).toContain(':aria-valuenow="thinkLevel + 1"');
    expect(seg).toContain('v-for="(t, i) in THINK"');
    expect(seg).toContain('class="bubbles"');
    expect(seg).toContain('EFFORT_BUBBLES');
    expect(seg).not.toContain('zsegbtn');
    expect(seg).not.toContain('class="zdesc"');
    expect(SRC).toContain('const EFFORT_BUBBLES = [');
    expect(SRC).toMatch(/\.zslider\s*\{[^}]*height:\s*32px;/);
    expect(SRC).toContain('background: var(--el-color-success, #22c55e);');
    expect(SRC).toContain('background: linear-gradient(270deg, #3b82f6 0%, #22c55e 100%);');
    const setThink = SRC.slice(SRC.indexOf('function setThinkLevel('), SRC.indexOf('/* ---- 批7 Q5'));
    expect(setThink).not.toContain('pushToast');
    // 触发钮不做 transform / transition: all，也不做 hover 位移或 active 缩放
    const btool = SRC.slice(SRC.indexOf('  .btool {'), SRC.indexOf('  .combowrap {'));
    expect(btool).toContain('transition: background-color 0.15s ease, color 0.15s ease, border-color 0.15s ease;');
    expect(btool).not.toContain('transition: all');
    expect(btool).not.toContain('translateY');
    expect(btool).not.toContain('scale(');
  });

  it('Q3 回退（2026-12-17）：去掉「跟随默认」行、自适应最高 240px，默认行仍打勾且点默认行回跟随', () => {
    const list = SRC.slice(SRC.indexOf('class="zmlist"'), SRC.indexOf('class="zsep"', SRC.indexOf('class="zmlist"')));
    expect(list).not.toContain('跟随默认');
    expect(list).not.toContain('defaultModelLabel');
    expect(list).not.toContain('pickModel(null)');
    expect(list).toContain(':class="{ on: isModelOn(o) }"');
    expect(list).toContain(':aria-selected="isModelOn(o)"');
    expect(list).toContain('v-if="isModelOn(o)" class="ck2"');
    expect(list).not.toContain('dbadge');
    expect(SRC).toContain('const defaultConfigId = computed');
    expect(SRC).toContain('function isModelOn(');
    expect(SRC).toContain('if (cid && defaultConfigId.value && cid === defaultConfigId.value)');
    expect(SRC).not.toContain('canRestoreDefault');
    expect(SRC).not.toContain('isDefaultRow');
    expect(SRC).not.toContain('isRowChecked');
    expect(SRC).toMatch(/\.zmlist\s*\{[^}]*max-height:\s*240px;/);
    expect(SRC).not.toMatch(/\.zmlist\s*\{[^}]*[^-]height:\s*240px;/);
    expect(SRC).toContain('clampOpenWidth(triggerRect?.width ?? 0)');
    expect(SRC).toContain('comboLockedWidth.value = null');
  });

  it('Q12：+ 面板锚定输入容器全宽、两态分组、空组不渲染、去掉查库/假搜索', () => {
    expect(SRC).toContain('class="addpop"');
    expect(SRC).toContain(':class="{ below: addBelow }"');
    expect(SRC).toContain(':style="addPopStyle"');
    expect(SRC).toMatch(/\.addpop\s*\{[^}]*left:\s*0;[^}]*right:\s*0;/s);
    expect(SRC).toContain('const addGroups = computed<AddGroup[]>');
    expect(SRC).toContain('return groups.filter((g) => g.rows.length > 0);');
    expect(SRC).toContain('if (!draft.value.trim())');
    expect(SRC).toContain('class="askel"');
    expect(SRC).toContain('class="aempty"');
    expect(SRC).toContain('技能目录加载失败');
    expect(SRC).toContain('loadSkillCatalog()');
    expect(SRC).toContain('没有可用技能');
    expect(SRC).toContain('@keydown.esc.stop.prevent="closeAddPop(true)"');
    // 假搜索提示与查库 demo 已删
    expect(SRC).not.toContain('搜索资料');
    expect(SRC).not.toContain('查库');
    expect(SRC).not.toContain('data-add-row="web"');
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
    // 整组模型行必须在 choiceOn 的模板分支里，且分支开在真模型行 v-for 之前
    expect(list).toContain('<template v-if="choiceOn">');
    expect(list.indexOf('<template v-if="choiceOn">')).toBeLessThan(list.indexOf('v-for="o in pickerModels"'));
    expect(list).toContain('v-if="!choiceOn && defaultBadgeOn"');
    const pick = SRC.slice(SRC.indexOf('function pickModel('), SRC.indexOf('/** 输入条弹层互斥'));
    expect(pick).toContain('if (!choiceOn.value)');
    expect(pick).toContain('return;');
  });

  it('模型倍率展示（2026-12-17）：厂商行无免费/按量/按次徽标，模型行只显示最终倍率数字', () => {
    expect(SRC).not.toContain('class="pbadge"');
    expect(SRC).not.toContain('.pbadge');
    expect(SRC).not.toContain('providerBadgeOf');
    expect(SRC).not.toContain('viewProviderBadge');
    expect(SRC).not.toContain('providerToneOf');
    expect(SRC).not.toContain('viewProviderTone');
    const listStart = SRC.indexOf('class="zmlist"');
    const listEnd = SRC.indexOf('<div class="zsep" />', listStart);
    const list = SRC.slice(listStart, listEnd);
    expect(list).toContain('data-model-rate');
    expect(list).toContain('formatFinalMultiplier(o)');
    // 视觉徽标保留；最终倍率在视觉与勾选之间
    expect(list.indexOf('class="vb"')).toBeGreaterThan(-1);
    expect(list.indexOf('class="vb"')).toBeLessThan(list.indexOf('class="mrate"'));
    expect(list.indexOf('class="mrate"')).toBeLessThan(list.indexOf('class="ck2"'));
    expect(list).not.toContain('跟随默认');
    // 倍率样式只用令牌字号，且不硬编码白底
    expect(SRC).toMatch(/\.mrate\s*\{[^}]*font-size:\s*12px;/);
    expect(SRC).not.toContain('background: var(--el-color-success-light-9);');
    expect(SRC).not.toContain('background: var(--el-color-warning-light-9);');
  });

  it('失败条用 Element Plus 语义变量，深色主题不出现白底硬编码', () => {
    expect(SRC).toContain('background: var(--color-destructive-surface');
    const alert = SRC.slice(SRC.indexOf('  .zalert {'), SRC.indexOf('  .zsub {'));
    expect(alert.length).toBeGreaterThan(0);
    expect(alert).not.toContain('#fef2f2');
    expect(alert).not.toContain('#b91c1c');
  });
});

describe('工作台窄屏输入行', () => {
  const css = SRC.slice(SRC.indexOf('<style')).replace(/\/\*[\s\S]*?\*\//g, '');
  const tools = css.match(/\.brow\.workspace-tools\s*\{([\s\S]*?)\n\}/)?.[1] ?? '';

  it('只让工作台的型号给发送按钮腾出空间，其他宿主保留原有手机规则', () => {
    expect(SRC).toContain('class="brow" :class="{ \'workspace-tools\': agentWorkspace }"');
    expect(css).toMatch(/\.combowrap\s*\{[^}]*flex: 0 1 auto;[^}]*min-width: 0;/);
    expect(css).toMatch(/@media \(max-width: 640px\)\s*\{\s*\.brow:not\(\.workspace-tools\) \.combowrap\s*\{\s*flex-shrink: 0;/);
    expect(css).not.toMatch(/\.brow(?:\.workspace-tools)? \.combowrap\s*\{[^}]*flex-shrink: 0;/);
    expect(tools).toMatch(/\.combo-pill\s*\{[^}]*min-width: 0;[^}]*max-width: 100%;/);
    expect(css).toMatch(/@container \(max-width: 300px\)\s*\{\s*\.brow\.workspace-tools \.combo-pill\s*\{\s*padding-inline: 1px;\s*gap: 1px;/);
    // 文件栏拉满与 360 宽手机都可能只剩 302px，只有前者需要进一步收紧。
    expect(css).toMatch(/@container \(max-width: 320px\)\s*\{\s*\.has-fp \.brow\.workspace-tools \.combo-pill\s*\{\s*padding-inline: 1px;\s*gap: 1px;/);
  });

  it('双栏临界宽度为特殊首字留空间，不缩小发送按钮', () => {
    expect(css).toMatch(/@container \(max-width: 324px\)\s*\{\s*\.has-fp \.brow\.workspace-tools\s*\{\s*gap: 1px;/);
  });

  it('工作台缩屏时跟随可见区，离开输入区后解除监听', () => {
    expect(SRC).toContain("viewport?.addEventListener('resize', syncToolVisibility)");
    expect(SRC).toContain("viewport?.removeEventListener('resize', syncToolVisibility)");
    expect(SRC).toContain('main.scrollTop += overflow');
  });

  it('Esc 收起焦点和悬停卡片，上翻避开输入区', () => {
    expect(SRC).toContain("'ctx-dismissed': ctxDismissed");
    expect(tools).toMatch(/&\.ctx-dismissed \.ctxpop\s*\{\s*display: none;/);
    expect(tools).toContain('var(--ctx-above-input)');
    expect(SRC).toContain("rootEl.value?.querySelector('.attbar') ?? btn.closest('.box')");
    expect(SRC).toContain('anchorEl?.getBoundingClientRect().top ?? r.top');
  });

  it('型号入口保持单行，面板内可选和只读的长型号均可换行', () => {
    expect(css).toMatch(/\.bpill\.mpill \.tlabel\s*\{[^}]*text-overflow: ellipsis;[^}]*white-space: nowrap;/);
    expect(tools).toMatch(/\.zmrow \.mn,\s*\.zro\s*\{\s*white-space: normal;\s*overflow-wrap: anywhere;/);
    expect(SRC).toContain('const clip = nearestClipBox(pill)');
    expect(SRC).toContain('maxHeight: `${comboMaxHeight}px`');
    // 厂商子栏不能取消主栏滚动，否则矮屏的思考滑杆会露在面板外，误接点按。
    expect(SRC).toMatch(/class="zpicker-main" :class="\{ 'scroll-picker': agentWorkspace && comboMaxHeight < 240 \}"/);
    expect(tools).toMatch(/&\.scroll-picker\s*\{[^}]*overflow-y: auto;[^}]*\.zmlist\s*\{\s*max-height: none;/);
    expect(SRC).toContain("viewport?.addEventListener('resize', syncComboDir)");
    expect(SRC).toContain("viewport?.removeEventListener('resize', syncComboDir)");
    expect(tools).toMatch(/\.zpicker-main\s*\{[^}]*flex-direction: column;\s*> :not\(\.zmlist\)\s*\{\s*flex-shrink: 0;/);
  });

  it('加深工作台底环，保留用量前景和警示点，窄屏卡片两侧预留边距', () => {
    expect(tools).toMatch(/\.ring-btn\s*\{\s*background: var\(--color-surface-hover/);
    expect(tools).toMatch(/\.cring \.cr-bg\s*\{\s*stroke: var\(--color-foreground-subtle[^;]*;\s*opacity: 1;/);
    expect(SRC).toContain('class="cr-bg" :style="agentWorkspace && ctxHasUsage ? { opacity: 0.35 } : undefined"');
    expect(tools).not.toMatch(/\.cr-fg|\.qdot/);
    expect(SRC).toContain('class="cr-fg" :style="ringFgStyle"');
    expect(SRC).toContain('v-if="quotaBadge" class="qdot" :class="quotaBadge"');
    expect(tools).toMatch(/\.ctxpop\s*\{\s*max-width: calc\(100vw - 24px\);/);
  });
});
