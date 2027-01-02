import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { buildSettingsNavGroups } from './settingsNavGroups';

/**
 * 2026-12-19 设置页手机档 v2（拍板 Q1-1 / Q2-1 / Q3-1 / Q4-1 / Q5-1）接线守卫；
 * 2026-12-25 Q8-1 改为两行顶栏；
 * 2026-12-28 UI 审查 Q6-1：顶栏「展开侧栏」图标按钮改为带文字「更多 ▾」（同一抽屉），分节条右端渐隐遮罩 + 滚到末尾 at-end；
 * 1) 只允许 @media (max-width: 640px) 生效；641–992 与 1440 桌面不动；
 * 2) <640 第一行 返回 / 标题「设置」/ 进入企业后台 36px 图标钮 + 「更多 ▾」按钮，第二行文字分节条独立横滑 + 当前分节自动滚入；
 * 3) 搜索弹层手机档输入 16px、结果行触控 ≥44、隐藏键盘提示底栏；
 * 4) 子智能体列表 / 行为面板的 ZCode 规格与真实文案；
 * 5) 源码里「旧双继承默认标签」不再出现、只读原句与错误 / 加载 / 空态文案保留。
 *
 * 这些是接线与静态规格断言；真正的媒体查询效果由 Playwright 390 / 641 / 1440 DOM 断言复核。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../..');

const SUPER = {
  userId: 1,
  roles: ['superadmin'],
  permissions: ['*:*:*']
};

function read(...parts: string[]): string {
  return fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');
}

function styleOf(sfc: string): string {
  const m = sfc.match(/<style[^>]*>([\s\S]*?)<\/style>\s*$/);
  expect(m).not.toBeNull();
  return m![1];
}

function templateOf(sfc: string): string {
  const scriptStart = sfc.indexOf('<script');
  const end = sfc.lastIndexOf('</template>', scriptStart);
  expect(scriptStart).toBeGreaterThan(0);
  expect(end).toBeGreaterThan(0);
  return sfc.slice(0, end);
}

function mobileBlock(style: string): string {
  const marker = style.lastIndexOf('@media (max-width: 640px)');
  expect(marker).toBeGreaterThanOrEqual(0);
  return style.slice(marker);
}

describe('设置页手机档 v2 · 顶栏与导航（Q1-1 / Q2-1）', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');
  const template = templateOf(settings);
  const style = styleOf(settings);
  const mobile = mobileBlock(style);

  it('模板在顶栏内新增 <640 专用两行工具条：第一行返回 + 标题 + 企业后台图标钮 + 「更多 ▾」按钮；第二行纯文字分节条 + 全部侧栏', () => {
    expect(template).toContain('class="set-mobile-bar"');
    expect(template).toContain('class="set-mh-row"');
    // 按钮逐颗钉死在模板行上：删掉任一颗仍会被其它位置的文字蒙混过关
    expect(template).toContain('<button type="button" class="set-mh-back" aria-label="返回工作台" @click="backToWorkbench">');
    expect(template).toContain('<span class="set-mh-title">设置</span>');
    expect(template).toContain('class="set-mh-btn"');
    expect(template).toContain('aria-label="进入企业后台"');
    expect(template).toContain('title="进入企业后台"');
    expect(template).toContain('class="set-mh-btn set-mh-more"');
    expect(template).toContain("mobileNavOpen ? '收起设置分节' : '更多设置分节'");
    expect(template).toContain('aria-controls="set-mnav-panel"');
    expect(template).toContain('@click="toggleMobileNav"');
    expect(template).toContain('class="set-mnav-wrap"');
    expect(template).toContain(':class="{ \'at-end\': mobileNavAtEnd }"');
    expect(template).toContain('class="set-mnav-scroll"');
    expect(template).toContain('class="set-mnav-track"');
    expect(template).toContain('class="set-mnav-item"');
    // 分节条纯文字、无图标、无分隔符（Q8-1：每个分节看起来像一套）
    expect(template).not.toContain('class="set-mnav-sep"');
    const navBlock = template.slice(template.indexOf('class="set-mnav-scroll"'), template.indexOf('</nav>', template.indexOf('class="set-mnav-scroll"')));
    expect(navBlock).not.toContain('<IconSpan');
    expect(navBlock).not.toContain('set-mnav-group');
    // 旧搜索图标钮 / 文字企业后台按钮已从手机顶栏移除
    expect(template).not.toContain('class="set-mobile-enter"');
    expect(template).not.toContain('class="set-mobile-icon');
    // 第二枚图标钮展开全部设置分节侧栏
    expect(template).toContain('v-if="mobileNavOpen" class="set-mnav-mask"');
    expect(template).toContain('@click.self="closeMobileNav()"');
    expect(template).toContain('id="set-mnav-panel"');
    expect(template).toContain('ref="mobileNavPanelRef"');
    expect(template).toContain('@keydown="onMobileNavKeydown"');
    expect(template).toContain('ref="mobileNavBtnRef"');
    expect(template).toContain('class="set-mnav-search"');
    expect(template).toContain('aria-label="搜索设置"');
    expect(template).toContain('@click="openSearchFromMobile"');
    expect(template).toContain('class="set-mnav-pclose"'.replace('pclose', 'close'));
    expect(template).toContain('class="set-mnav-pitem"');
    expect(template).toContain('ref="mobileNavRef"');
  });

  it('Q6-1：顶栏「展开侧栏」图标按钮改为带文字「更多 ▾」，仍打开同一抽屉（不新增第二入口、顶栏不加搜索）', () => {
    const barStart = template.indexOf('class="set-mobile-bar"');
    const bar = template.slice(barStart, template.indexOf('</header>', barStart));
    const moreStart = bar.lastIndexOf('<button', bar.indexOf('ref="mobileNavBtnRef"'));
    const moreEnd = bar.indexOf('</button>', moreStart);
    const moreBtn = bar.slice(moreStart, moreEnd);
    expect(moreBtn).toContain('class="set-mh-btn set-mh-more"');
    expect(moreBtn).toContain('更多 ▾');
    expect(moreBtn).not.toContain('panel-left');
    expect(moreBtn).toContain(':aria-label="mobileNavOpen ? \'收起设置分节\' : \'更多设置分节\'"');
    expect(moreBtn).toContain(':title="mobileNavOpen ? \'收起设置分节\' : \'更多设置分节\'"');
    expect(moreBtn).toContain(':aria-expanded="mobileNavOpen ? \'true\' : \'false\'"');
    expect(moreBtn).toContain('aria-controls="set-mnav-panel"');
    expect(moreBtn).toContain('@click="toggleMobileNav"');
    // 同一抽屉：面板 id 与开启钮 ref 都只有一份；顶栏不出现搜索入口
    expect(template.match(/id="set-mnav-panel"/g)).toHaveLength(1);
    expect(template.match(/ref="mobileNavBtnRef"/g)).toHaveLength(1);
    expect(bar).not.toContain('name="search"');
    expect(bar).not.toContain('搜索设置');
    // 点击开启钮 → toggleMobileNav 置 mobileNavOpen=true → 同一 #set-mnav-panel 渲染
    const toggle = settings.slice(settings.indexOf('function toggleMobileNav()'), settings.indexOf('/** 手机侧栏内键盘'));
    expect(toggle).toContain('if (mobileNavOpen.value) closeMobileNav();');
    expect(toggle).toContain('else mobileNavOpen.value = true;');
    expect(template).toMatch(/<aside\s+id="set-mnav-panel"/);
  });

  it('Q6-1 + Q3-1：抽屉列出 navGroups 全部可见条目（管理员当前 20 入口 = 13 分节 + 7 外链，含管理组 6 个外链）与搜索入口', () => {
    const drawerStart = template.indexOf('id="set-mnav-panel"');
    const drawer = template.slice(drawerStart, template.indexOf('</aside>', drawerStart));
    expect(drawer).toContain('class="set-mnav-search"');
    expect(drawer).toContain('aria-label="搜索设置"');
    expect(drawer).toContain('v-for="g in navGroups"');
    expect(drawer).toContain('v-for="it in g.items"');
    expect(drawer).toContain('v-show="it.ready !== false"');
    expect(drawer).toContain('class="set-mnav-pitem"');
    // 抽屉与顶栏分节条共用同一 navGroups（buildSettingsNavGroups 输出）
    expect(settings).toContain('buildSettingsNavGroups({');
    expect(settings).toContain('runtimeAccess: effectiveRuntimeAccess.value,');
    const visible = buildSettingsNavGroups({ ...SUPER, mode: 'org', runtimeAccess: 'edit' })
      .flatMap((g) => g.items)
      .filter((it) => it.ready !== false);
    expect(visible).toHaveLength(20);
    expect(visible.filter((it) => it.to)).toHaveLength(7);
    expect(visible.filter((it) => it.section)).toHaveLength(13);
  });

  it('顶栏只在 <640 分成两行（第一行 48 + 第二行 44）；桌面与 641–992 保持原样（手机条默认隐藏）', () => {
    expect(style).toMatch(/\.set-mobile-bar\s*\{[^}]*display:\s*none/);
    expect(mobile).toMatch(/\.set-top\s*\{[^}]*height:\s*auto/);
    expect(mobile).toMatch(/\.set-top\s*\{[^}]*flex-direction:\s*column/);
    expect(mobile).toMatch(/\.set-mobile-bar\s*\{[^}]*display:\s*flex/);
    expect(mobile).toMatch(/\.set-mobile-bar\s*\{[^}]*flex-direction:\s*column/);
    expect(mobile).toMatch(/\.set-mobile-bar\s*\{[^}]*min-width:\s*0/);
    expect(mobile).toMatch(/\.set-mh-row\s*\{[^}]*height:\s*48px/);
    expect(mobile).toMatch(/\.set-mh-row\s*\{[^}]*min-width:\s*0/);
    expect(mobile).toMatch(/\.set-mh-btn\s*\{[^}]*width:\s*36px/);
    expect(mobile).toMatch(/\.set-mh-btn\s*\{[^}]*height:\s*36px/);
    expect(mobile).toMatch(/\.set-mh-more\s*\{[^}]*width:\s*auto/);
    expect(mobile).toMatch(/\.set-mh-more\s*\{[^}]*min-width:\s*52px/);
    expect(mobile).toMatch(/\.set-mh-more\s*\{[^}]*white-space:\s*nowrap/);
    expect(mobile).toMatch(/\.set-mh-more\s*\{[^}]*height:\s*36px/);
    expect(mobile).toMatch(/\.set-mnav-wrap\s*\{[^}]*position:\s*relative/);
    expect(mobile).toMatch(/\.set-mnav-wrap\s*\{[^}]*width:\s*100%/);
    expect(mobile).toMatch(/\.set-mnav-wrap\s*\{[^}]*min-width:\s*0/);
    expect(mobile).toMatch(/\.set-mnav-scroll\s*\{[^}]*height:\s*44px/);
    expect(mobile).toMatch(/\.set-mnav-scroll\s*\{[^}]*min-width:\s*0/);
    expect(mobile).toMatch(/\.set-mnav-scroll\s*\{[^}]*width:\s*100%/);
    expect(mobile).toMatch(/\.set-nav\s*\{[^}]*display:\s*none/);
    expect(mobile).toMatch(/\.set-main\s*\{[^}]*border:\s*0/);
    // 旧 992 换行导航墙的规则仍在（641–992 走它），本批不删也不改
    expect(style.slice(0, style.lastIndexOf('@media (max-width: 640px)'))).toContain('@media (max-width: 992px)');
  });

  it('Q6-1：分节条右端渐隐遮罩用设计令牌/背景色，滚到最右 at-end 后消失且不遮最后一项', () => {
    expect(mobile).toMatch(/\.set-mnav-wrap::after\s*\{[^}]*position:\s*absolute/);
    expect(mobile).toMatch(/\.set-mnav-wrap::after\s*\{[^}]*right:\s*0/);
    expect(mobile).toMatch(/\.set-mnav-wrap::after\s*\{[^}]*pointer-events:\s*none/);
    expect(mobile).toMatch(/\.set-mnav-wrap::after\s*\{[^}]*background:\s*linear-gradient\([^}]*var\(--app-frame, var\(--app-ground\)\)/);
    expect(mobile).toMatch(/\.set-mnav-wrap::after\s*\{[^}]*opacity:\s*1/);
    expect(mobile).toMatch(/\.set-mnav-wrap\.at-end::after\s*\{[^}]*opacity:\s*0/);
    // 滚动状态纯函数判定（含 1px 容差）接线
    expect(settings).toContain('const mobileNavAtEnd = ref(false);');
    expect(settings).toContain('function syncMobileNavFade()');
    expect(settings).toContain('function onMobileNavScroll()');
    expect(settings).toContain('isMobileNavAtEnd(scroller.scrollLeft, scroller.clientWidth, scroller.scrollWidth)');
    expect(settings).toMatch(/mobileNavRef\.value\?\.addEventListener\('scroll', onMobileNavScroll, \{ passive: true \}\)/);
    expect(settings).toMatch(/mobileNavRef\.value\?\.removeEventListener\('scroll', onMobileNavScroll\)/);
    // 初始化 / 切分节 / 关闭抽屉后仍同步当前分节与渐隐
    expect(settings).toMatch(/function scrollMobileNavToActive\(\)[\s\S]{0,240}syncMobileNavFade\(\)/);
    expect(settings).toMatch(/function closeMobileNav\(restoreFocus = true\)[\s\S]{0,300}scrollMobileNavToActive/);
    expect(settings).toMatch(/onMounted\(\(\) => \{[\s\S]{0,700}scrollMobileNavToActive/);
  });

  it('Q6-1：只改手机档顶栏/分节条；桌面设置左栏模板与桌面样式不动', () => {
    const desktopNavStart = template.indexOf('<aside class="set-nav"');
    const desktopNavEnd = template.indexOf('</aside>', desktopNavStart);
    expect(desktopNavStart).toBeGreaterThan(0);
    const desktopNav = template.slice(desktopNavStart, desktopNavEnd);
    expect(desktopNav).toContain('<button class="set-back" type="button" @click="backToWorkbench">');
    expect(desktopNav).toContain('class="set-search"');
    expect(desktopNav).toContain('class="set-nav-group"');
    expect(desktopNav).toContain('class="set-row"');
    expect(desktopNav).toContain('<IconSpan :name="it.icon" :size="16" />');
    expect(desktopNav).toContain('@click="onNavClick(it)"');
    const desktopStyle = style.slice(0, style.lastIndexOf('@media (max-width: 640px)'));
    expect(desktopStyle).not.toContain('.set-mh-more');
    expect(desktopStyle).not.toContain('.set-mnav-wrap');
  });

  it('横滑分节条不换行、当前项自动滚入可见区；当前项 2px 下划线；侧栏抽屉可开可关', () => {
    expect(mobile).toMatch(/\.set-mnav-scroll\s*\{[^}]*overflow-x:\s*auto/);
    expect(mobile).toMatch(/\.set-mnav-track\s*\{[^}]*white-space:\s*nowrap/);
    expect(mobile).toMatch(/\.set-mnav-item\s*\{[^}]*height:\s*44px/);
    expect(mobile).toMatch(/\.set-mnav-item\.on::after\s*\{[^}]*height:\s*2px/);
    expect(settings).toContain('const mobileNavRef = ref<HTMLElement | null>(null);');
    expect(settings).toContain('const mobileNavOpen = ref(false);');
    expect(settings).toContain('function toggleMobileNav()');
    expect(settings).toContain('function scrollMobileNavToActive()');
    expect(settings).toContain("scroller.querySelector<HTMLElement>('.set-mnav-item.on')");
    expect(settings).toMatch(/watch\(section,[\s\S]{0,180}scrollMobileNavToActive/);
    // 已可见不跳；跨断点进入手机档也要重算（横竖屏 / 响应式切换）
    expect(settings).toContain('if (ar.left >= sr.left + 8 && ar.right <= sr.right - 8) return;');
    expect(settings).toContain("window.matchMedia('(max-width: 640px)')");
    expect(settings).toMatch(/mobileMq\?\.removeEventListener\?\.\('change', onMobileBreakpointChange\)/);
    // 抽屉：遮罩关闭 / Esc 关闭 / 选分节自动收起；每个分节 44px 触控高
    expect(mobile).toMatch(/\.set-mnav-mask\s*\{[^}]*position:\s*fixed/);
    expect(mobile).toMatch(/\.set-mnav-mask\s*\{[^}]*display:\s*flex/);
    expect(mobile).toMatch(/\.set-mnav-panel\s*\{[^}]*width:\s*min\(296px, 84vw\)/);
    expect(mobile).toMatch(/\.set-mnav-pitem\s*\{[^}]*min-height:\s*44px/);
    expect(settings).toMatch(/function onNavClick[\s\S]{0,80}mobileNavOpen\.value = false/);
    expect(settings).toMatch(/function onSearchHotkey[\s\S]{0,160}closeMobileNav\(\)/);
  });

  it('手机侧栏焦点与搜索入口：打开聚焦首项、Tab 锁在抽屉内、Esc 收起并还焦点给开启钮、>640 自动关；抽屉内可开搜索', () => {
    expect(settings).toContain('function closeMobileNav(restoreFocus = true)');
    expect(settings).toMatch(/function closeMobileNav\(restoreFocus = true\)[\s\S]{0,260}mobileNavBtnRef\.value\?\.focus\(\)/);
    expect(settings).toMatch(/function toggleMobileNav\(\)[\s\S]{0,160}closeMobileNav\(\)/);
    expect(settings).toMatch(/watch\(mobileNavOpen, \(open\) => \{[\s\S]{0,220}mobileNavPanelRef\.value\?\.querySelector<HTMLElement>\('button:not\(\[disabled\]\)'\)\?\.focus\(\)/);
    expect(settings).toMatch(/function onMobileNavKeydown\(e: KeyboardEvent\)[\s\S]*?e\.key === 'Escape'[\s\S]*?closeMobileNav\(\)/);
    expect(settings).toContain("if (active === first || !active || !panel.contains(active))");
    expect(settings).toContain("else if (active === last || !active || !panel.contains(active))");
    expect(settings).toMatch(/function onMobileBreakpointChange\(\)[\s\S]{0,220}if \(mobileMq && !mobileMq\.matches\) closeMobileNav\(false\)/);
    // 2026-12-26 活体审查 P2：手机侧栏开搜索后 Esc 关闭，焦点必须还回顶栏「更多 ▾」钮，不丢 BODY
    expect(settings).toMatch(/let searchReturnFocus: HTMLElement \| null = null;/);
    expect(settings).toMatch(/function openSearchFromMobile\(\) \{\s*const returnTo = mobileNavBtnRef\.value;\s*closeMobileNav\(false\);\s*openSearch\(returnTo\);/);
    const close = settings.slice(settings.indexOf('function closeSearch('), settings.indexOf('function openSearchFromMobile('));
    expect(close).toContain('if (!restoreFocus) return;');
    expect(close).toMatch(/nextTick\([\s\S]*if \(target\?\.isConnected\) target\.focus\(\)/);
    expect(close).toContain('mobileNavBtnRef.value?.focus()');
    expect(settings).toContain("aria-label=\"搜索设置\" @click=\"openSearchFromMobile\"");
    expect(mobile).toMatch(/\.set-mnav-search\s*\{[^}]*min-height:\s*44px/);
    expect(mobile).toMatch(/\.set-mnav-search\s*\{[^}]*display:\s*flex/);
  });

  it('11 个设置分节标题统一：26px 标题（窄屏 20px）+ 14px 说明', () => {
    expect(style).toMatch(/\.gen-head\s*\{[\s\S]{0,80}h1\s*\{[^}]*font-size:\s*26px/);
    expect(style).toMatch(/\.gen-head\s*\{[\s\S]{0,220}p\s*\{[^}]*font-size:\s*14px/);
    const sa = read('src/views/smartdock/agent/settingsCapability/SettingsSubagentList.vue');
    expect(styleOf(sa)).toMatch(/\.sa-hd-top\s*\{[\s\S]{0,220}h1\s*\{[^}]*font-size:\s*26px/);
    const bp = read('src/views/smartdock/agent/settingsCapability/SettingsBehaviorPanel.vue');
    expect(styleOf(bp)).toMatch(/\.bp-hd-top\s*\{[\s\S]{0,220}h1\s*\{[^}]*font-size:\s*26px/);
    expect(styleOf(bp)).toMatch(/\.bp-desc\s*\{[^}]*font-size:\s*14px/);
    const sk = read('src/views/smartdock/agent/SettingsAgentCapabilitySkeleton.vue');
    expect(styleOf(sk)).toMatch(/\.sk-hd\s*\{[\s\S]{0,220}h1\s*\{[^}]*font-size:\s*26px/);
    expect(styleOf(sk)).toMatch(/\.sk-desc\s*\{[^}]*font-size:\s*14px/);
    const kp = read('src/views/smartdock/agent/knowledge/KnowledgePanel.vue');
    expect(styleOf(kp)).toMatch(/\.kp-head\s*\{[\s\S]{0,220}h1\s*\{[^}]*font-size:\s*26px/);
    expect(styleOf(kp)).toMatch(/\.kp-head\s*\{[\s\S]{0,320}p\s*\{[^}]*font-size:\s*14px/);
  });

  it('搜索弹层手机档：输入 16px（iOS 防放大）、结果行 ≥44、隐藏键盘提示底栏', () => {
    expect(mobile).toMatch(/\.ss-input\s*\{[^}]*font-size:\s*calc\(var\(--dcs-font-base\) \+ 3px\)/);
    expect(mobile).toMatch(/\.ss-it\s*\{[^}]*min-height:\s*44px/);
    expect(mobile).toMatch(/\.ss-foot\s*\{[^}]*display:\s*none/);
    expect(mobile).toMatch(/\.ss-esc::after\s*\{[^}]*inset:\s*-6px/);
    expect(template).toContain('class="ss-foot"');
    expect(template).toContain('↑↓ 选择 · Enter 打开 · Esc 关闭');
  });
});

describe('设置页手机档 v2 · 子智能体列表（Q3-1 / Q4-1 / Q5-1）', () => {
  const list = read('src/views/smartdock/agent/settingsCapability/SettingsSubagentList.vue');
  const tpl = templateOf(list);
  const style = styleOf(list);
  const mobile = mobileBlock(style);

  it('头部：标题行 + 右上新建；搜索框全宽 38px 带搜索图标；分组头保留标题 + 计数', () => {
    expect(tpl).toContain('class="sa-search-field"');
    expect(tpl).toContain('class="sa-search-ico"');
    expect(mobile).toMatch(/\.sa-new-btn\s*\{[^}]*position:\s*absolute/);
    expect(mobile).toMatch(/\.sa-new-btn\s*\{[^}]*(?<![\w-])height:\s*34px/);
    expect(mobile).toMatch(/\.sa-search-field\s*\{[^}]*(?<![\w-])height:\s*38px/);
    expect(mobile).toMatch(/\.sa-search-field\s*\{[^}]*display:\s*flex/);
    expect(mobile).toMatch(/\.sa-search-input\s*\{[^}]*border:\s*0/);
    expect(mobile).toMatch(/\.sa-group-title\s*\{[^}]*font-size:\s*var\(--dcs-font-base\)/);
    // 分组头拆两个 span 后，计数前的空格必须用 &nbsp;：flex item 行首普通空格会被裁掉，桌面会少一个空格（像素对照抓到）
    expect(tpl.match(/<span class="sa-group-count">&nbsp;· /g)).toHaveLength(2);
    expect(style).toMatch(/\.sa-search-field\s*\{\s*display:\s*contents/);
    expect(style).toMatch(/\.sa-search-ico\s*\{\s*display:\s*none/);
    // 手机档必须把搜索图标与字段行显式亮出来，否则删掉 640 覆盖也全绿（一致性审计 P2-2）
    expect(mobile).toMatch(/\.sa-search-ico\s*\{[^}]*display:\s*inline-flex/);
    // iOS Safari 输入 <16px 会聚焦放大：仅在 iOS（-webkit-touch-callout）抬到 16px
    expect(mobile).toMatch(/@supports \(-webkit-touch-callout: none\)[\s\S]{0,160}\.sa-search-input\s*\{[^}]*font-size:\s*calc\(var\(--dcs-font-base\) \+ 3px\)/);
  });

  it('列表：共享 surface 容器 + 发丝线；36px 中性头像；14 名称；12 描边工具徽标；12 两行说明', () => {
    expect(mobile).toMatch(/\.sa-list\s*\{[^}]*background:\s*var\(--color-surface/);
    expect(mobile).toMatch(/\.sa-list\s*\{[^}]*border-radius:\s*var\(--dcs-radius-lg\)/);
    expect(mobile).toMatch(/\.sa-row\s*\{\s*display:\s*grid/);
    expect(mobile).toMatch(/\.sa-row-hit\s*\{[^}]*grid-template-columns:\s*36px/);
    expect(mobile).toMatch(/\.sa-avatar\s*\{[^}]*(?<![\w-])width:\s*36px/);
    expect(mobile).toMatch(/\.sa-avatar\s*\{[^}]*background:\s*var\(--app-ground\)/);
    expect(mobile).toMatch(/\.sa-name\s*\{[^}]*font-size:\s*var\(--dcs-font-lg\)/);
    expect(mobile).toMatch(/\.sa-tag\s*\{[^}]*border:\s*1px solid/);
    expect(mobile).toMatch(/\.sa-tag\s*\{[^}]*background:\s*transparent/);
    expect(mobile).toMatch(/\.sa-desc-line\s*\{[^}]*line-clamp:\s*2|\.sa-desc-line\s*\{[^}]*-webkit-line-clamp:\s*2/);
  });

  it('「继承默认」不再双标签：手机档一行带字段名「模型 … · 推理档 …」；桌面行内下拉保留', () => {
    expect(tpl).toContain('class="sa-mobile-meta"');
    expect(tpl).toContain('模型');
    expect(tpl).toContain('推理档');
    expect(tpl).not.toMatch(/<span class="sa-mobile-meta">\s*<span class="sa-tag">/);
    expect(tpl).toContain('class="sa-select sa-model-select"');
    expect(tpl).toContain('class="sa-select sa-tier-select"');
    expect(mobile).toMatch(/\.sa-controls \.sa-select,[\s\S]{0,80}display:\s*none/);
    expect(mobile).toMatch(/\.sa-mobile-meta\s*\{[^}]*font-size:\s*var\(--dcs-font-xs\)/);
    // 基础 display:none -> 手机档 display:flex；模型字段可收缩省略，推理档不许被挤掉
    expect(style).toMatch(/\.sa-mobile-meta\s*\{[^}]*display:\s*none/);
    expect(mobile).toMatch(/\.sa-mobile-meta\s*\{[^}]*display:\s*flex/);
    expect(mobile).toMatch(/\.sa-mobile-meta > span:first-child\s*\{[^}]*flex:\s*0 1 auto/);
    expect(mobile).toMatch(/\.sa-mobile-meta > span:first-child\s*\{[^}]*text-overflow:\s*ellipsis/);
    expect(mobile).toMatch(/\.sa-mobile-meta > span:last-child\s*\{[^}]*flex:\s*none/);
    // 具体「模型 继承默认 · 推理档 继承默认」逐字断言由组件测试覆盖（settingsCapability/SettingsSubagentList.test.ts）
  });

  it('开关 32×18 + 44 热区；状态虚线框 / 浅红条；只读原句与源码文案逐字保留', () => {
    expect(mobile).toMatch(/\.sa-switch\s*\{[^}]*(?<![\w-])width:\s*44px/);
    expect(mobile).toMatch(/\.sa-switch\s*\{[^}]*(?<![\w-])height:\s*44px/);
    expect(mobile).toMatch(/\.sa-switch::before[\s\S]{0,120}(?<![\w-])width:\s*32px/);
    expect(mobile).toMatch(/\.sa-switch::before[\s\S]{0,120}(?<![\w-])height:\s*18px/);
    expect(mobile).toMatch(/\.sa-retry\s*\{[^}]*min-width:\s*44px/);
    expect(mobile).toMatch(/\.sa-retry\s*\{[^}]*min-height:\s*44px/);
    expect(mobile).toMatch(/\.sa-state\s*\{[^}]*border:\s*1px dashed/);
    expect(mobile).toMatch(/\.sa-state\s*\{[^}]*padding:\s*36px 16px/);
    expect(mobile).toMatch(/\.sa-state\s*\{[^}]*text-align:\s*center/);
    expect(mobile).toMatch(/\.sa-error\s*\{[^}]*border-radius:\s*var\(--dcs-radius-md\)/);
    expect(mobile).toMatch(/\.sa-error\s*\{[^}]*background:\s*var\(--color-destructive-surface/);
    // 源码文案逐字保留（Q1-①：只读说明改为仅成员可见的新句，管理员不显示）
    expect(tpl).toContain('正在读取子智能体清单…');
    expect(tpl).toContain('子智能体清单没读出来');
    expect(tpl).toContain('没有匹配「{{ query.trim() }}」的子智能体。');
    expect(tpl).toContain('当前为只读：可以查看清单与说明，不能新建或修改。');
    expect(tpl).toContain('v-if="!canManage" class="sa-readonly-note"');
    expect(tpl).not.toContain('普通成员打开这一页只读：能看清单与说明，不能新建、编辑工具或改提示词。');
    expect(tpl).toContain('＋ 新建子智能体');
    // 成员只读：隐藏新建 / 开关禁用
    expect(tpl).toContain('v-if="canManage" type="button" class="sa-new-btn"');
    expect(tpl).toContain(':disabled="!canManage || rowBusy[rowKey(row)] === true"');
  });
});

describe('设置页手机档 v2 · 行为与工具（proto 2）', () => {
  const panel = read('src/views/smartdock/agent/settingsCapability/SettingsBehaviorPanel.vue');
  const mobile = mobileBlock(styleOf(panel));

  it('<640 用 ZCode 分组白卡 + 发丝线行 + 32×18 开关热区；文案与权限判断不变', () => {
    expect(mobile).toMatch(/\.bp-card\s*\{[^}]*border-radius:\s*var\(--dcs-radius-lg\)/);
    expect(mobile).toMatch(/\.bp-card\s*\{[^}]*background:\s*var\(--color-card/);
    expect(mobile).toMatch(/\.bp-card-title\s*\{[^}]*font-size:\s*var\(--dcs-font-lg\)/);
    expect(mobile).toMatch(/\.bp-card-title\s*\{[^}]*border-bottom:\s*1px solid/);
    expect(mobile).toMatch(/\.bp-switch\s*\{[^}]*(?<![\w-])width:\s*44px/);
    expect(mobile).toMatch(/\.bp-switch\s*\{[^}]*(?<![\w-])height:\s*44px/);
    expect(mobile).toMatch(/\.bp-switch::before[\s\S]{0,120}(?<![\w-])width:\s*32px/);
    expect(mobile).toMatch(/\.bp-switch::before[\s\S]{0,120}(?<![\w-])height:\s*18px/);
    expect(mobile).toMatch(/\.bp-retry\s*\{[^}]*min-width:\s*44px/);
    expect(mobile).toMatch(/\.bp-usage-retry\s*\{[^}]*min-width:\s*44px/);
    expect(mobile).toMatch(/\.bp-desc\s*\{[^}]*font-size:\s*14px/);
    expect(mobile).toMatch(/\.bp-usage-main\s*\{[^}]*font-size:\s*var\(--dcs-font-xl\)/);
    const tpl = templateOf(panel);
    expect(tpl).toContain('子智能体总在后台运行');
    expect(tpl).toContain('联网搜索用量（只读）');
    expect(tpl).toContain('密钥与每日额度修改仍在企业后台，本页只读。');
    expect(tpl).toContain('当前账号只读；修改行为开关请联系管理员。');
  });
});

describe('设置页 · 外观 5 张工作台主题卡（2026-12-26 五套主题补全 C5）', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');
  const template = templateOf(settings);
  const style = styleOf(settings);
  const mobile = mobileBlock(style);
  const start = template.indexOf("section === 'appearance'");
  const end = template.indexOf('</section>', start);
  const appearance = template.slice(start, end);

  it('头部固定文案 + 5 张主题卡 radiogroup：按契约绑定 WORKBENCH_THEME_OPTIONS / workbenchTheme / setWorkbenchTheme', () => {
    expect(appearance).toContain('<h1>外观</h1>');
    expect(appearance).toContain('<p>工作台提供 5 套外观主题，切换后立即生效；只影响智能体工作台，企业后台与登录页不跟随。</p>');
    expect(appearance).toContain('role="radiogroup" aria-label="工作台主题"');
    expect(appearance).toContain('v-for="item in WORKBENCH_THEME_OPTIONS"');
    expect(appearance).toContain(
      '<button type="button" role="radio" :aria-checked="workbenchTheme === item.value" :class="{ on: workbenchTheme === item.value }" :data-ws-theme-option="item.value" @click="setWorkbenchTheme(item.value)">'
    );
    // 预览三槽全部走 item.preview，settings.vue 源码不写字面色值
    expect(appearance).toContain('item.preview.bg');
    expect(appearance).toContain('item.preview.shell');
    expect(appearance).toContain('item.preview.card');
    expect(appearance).toContain('{{ item.label }}');
    expect(appearance).toContain('<p class="gen-foot">主题选择只保存在本机浏览器，不写入账号。</p>');
  });

  it('旧主题三选一已整体下线：不再引用 THEME_MODE_OPTIONS / themeMode / setThemeMode，搜索锚点保留', () => {
    expect(settings).not.toContain('THEME_MODE_OPTIONS');
    expect(settings).not.toContain('themeMode');
    expect(settings).not.toContain('setThemeMode');
    expect(template).not.toContain('工作台固定 ZCode 配色');
    expect(template).not.toContain('主题可选跟随系统、浅色或深色');
    expect(appearance).toContain('data-set-row="theme-mode"');
  });

  it('脚本接线：从 appearancePresets 引入 WORKBENCH_THEME_OPTIONS，经 settingsStore.workbenchTheme 读写', () => {
    expect(settings).toContain("import { WORKBENCH_THEME_OPTIONS } from './appearancePresets';");
    expect(settings).toContain("import type { WorkbenchTheme } from '@/utils/theme';");
    expect(settings).toContain('const workbenchTheme = computed(() => settingsStore.workbenchTheme);');
    expect(settings).toContain('function setWorkbenchTheme(theme: WorkbenchTheme) {');
    expect(settings).toContain('settingsStore.setWorkbenchTheme(theme);');
  });

  it('样式：桌面一行 5 列网格、390 手机档两列且不横向溢出；只走令牌', () => {
    expect(style).toMatch(/\.ws-theme-grid\s*\{[^}]*display:\s*grid/);
    expect(style).toMatch(/\.ws-theme-grid\s*\{[^}]*grid-template-columns:\s*repeat\(5,\s*minmax\(0,\s*1fr\)\)/);
    expect(mobile).toMatch(/\.ws-theme-grid\s*\{[^}]*grid-template-columns:\s*repeat\(2,\s*minmax\(0,\s*1fr\)\)/);
    expect(style).toMatch(/\.ws-theme-grid\s*>\s*button\s*\{[^}]*min-width:\s*0/);
    expect(style).toMatch(/\.ws-theme-grid\s*>\s*button\.on\s*\{[^}]*border-color:\s*var\(--/);
    expect(style).not.toContain('theme-seg');
  });
});
