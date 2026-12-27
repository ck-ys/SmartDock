import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8').replace(/\r\n/g, '\n');
const ws = read('AssistantWorkspace.vue');
const layout = read('workspaceLayout.ts');
const esc = read('assistantEsc.ts');
const nav = read('../../views/smartdock/agent/AgentSideNav.vue');
const agentNav = read('../../views/smartdock/agent/agentNav.ts');

function fnBody(src: string, name: string): string {
  const syncAt = src.indexOf(`function ${name}(`);
  const asyncAt = src.indexOf(`async function ${name}(`);
  const start = asyncAt >= 0 ? asyncAt : syncAt;
  expect(start, `${name} 还在`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}', start);
  return src.slice(start, end);
}

/** 壳层 Q10-07 左栏可收起 / 拖宽 */
describe('Q10-07 左栏收起与拖宽守卫', () => {
  it('桌面左栏提供收起入口，收起后保留展开 + 新任务入口（不把恢复入口一起藏掉）', () => {
    expect(ws).toContain('class="side-collapse"');
    expect(ws).toContain('@click="collapseSide"');
    expect(ws).toContain('class="side-reopen"');
    expect(ws).toContain('@click="expandSide"');
    expect(ws).toContain('@click="onNewSession()"');
    expect(ws).toContain('v-show="variant !== \'agent\' || isMobile || !sideCollapsed"');
  });

  it('左栏拖宽手柄带 separator/aria 边界与键盘处理；264 最小与默认同边界', () => {
    expect(layout).toContain('SIDE_MIN_WIDTH = 264');
    expect(layout).toContain('SIDE_DEFAULT_WIDTH = 264');
    expect(ws).toContain('class="side-resizer"');
    expect(ws).toContain('role="separator"');
    expect(ws).toContain('aria-orientation="vertical"');
    expect(ws).toContain(':aria-valuemin="SIDE_MIN_WIDTH"');
    expect(ws).toContain(':aria-valuemax="SIDE_MAX_WIDTH"');
    expect(ws).toContain(':aria-valuenow="sideWidth"');
    expect(ws).toContain('@pointerdown="startSideResize"');
    expect(ws).toContain('@keydown="onSideResizeKey"');
    expect(ws).toContain(':style="sideStyle"');
  });

  it('拖宽用 pointermove/up 监听并持久化；键盘调宽走 resizeSideWidthByKey', () => {
    expect(ws).toContain('dragSideWidth');
    expect(fnBody(ws, 'startSideResize')).toContain("window.addEventListener('pointermove'");
    expect(fnBody(ws, 'startSideResize')).toContain("window.addEventListener('pointerup'");
    expect(fnBody(ws, 'onSideResizeKey')).toContain('resizeSideWidthByKey');
    expect(ws).toContain('SIDE_WIDTH_STORAGE_KEY');
    expect(ws).toContain('SIDE_COLLAPSED_STORAGE_KEY');
    expect(ws).toContain('localStorage.setItem(SIDE_WIDTH_STORAGE_KEY');
    expect(ws).toContain('localStorage.setItem(SIDE_COLLAPSED_STORAGE_KEY');
  });

  it('拖宽/收起只在桌面生效（手机档不写 inline width，保持抽屉宽度）', () => {
    const style = ws.slice(ws.indexOf('const sideStyle'), ws.indexOf('const sideStyle') + 400);
    expect(style).toContain('isMobile.value');
    expect(ws).toMatch(/\.side-resizer\s*\{[\s\S]*cursor:\s*col-resize/);
    expect(ws).toMatch(/\.side-reopen\s*\{/);
  });
});

/** 壳层 Q10-22 手机抽屉焦点圈定 */
describe('Q10-22 手机抽屉焦点圈定守卫', () => {
  it('aside 绑定 keydown 焦点圈定；Tab 在抽屉内循环（首尾相接 + Shift 反向）', () => {
    expect(ws).toContain('@keydown="onSideFocusKeydown"');
    const body = fnBody(ws, 'onSideFocusKeydown');
    expect(body).toContain("e.key !== 'Tab'");
    expect(body).toContain('isMobile.value');
    expect(body).toContain('sideOpen.value');
    expect(body).toContain('nextFocusIndex');
    expect(body).toContain('e.preventDefault()');
    expect(body).toContain('.focus()');
    expect(ws).toContain('sideEl.value');
    expect(ws).toContain('sideOpen = false');
  });

  it('Esc / 遮罩关闭后焦点归还历史会话入口', () => {
    expect(ws).toMatch(/document\.querySelector<HTMLElement>\('\.dcs-as-session \.side-toggle'\)\?\.focus\(\)/);
  });
});

/** 壳层 Q10-25 窄屏自动收起 */
describe('Q10-25 窄屏自动收起守卫', () => {
  it('只监听 window resize（不把自动收起塞进 mainRO 的 ResizeObserver）', () => {
    expect(ws).toContain("window.addEventListener('resize', onWindowResize)");
    expect(ws).toContain("window.removeEventListener('resize', onWindowResize)");
    const mainRO = ws.slice(ws.indexOf('mainRO = new ResizeObserver'), ws.indexOf('onBeforeUnmount', ws.indexOf('mainRO = new ResizeObserver')));
    expect(mainRO).not.toContain('collapseSidePane');
  });

  it('自动收起判定走 resolveResizeAutoCollapse；右栏收起只隐藏容器不关页签（不调用 filePanel.close）', () => {
    const body = fnBody(ws, 'onWindowResize');
    expect(body).toContain('resolveResizeAutoCollapse');
    expect(body).toContain('filePanel.state.open = false');
    expect(body).not.toContain('filePanel.close()');
    expect(body).toContain('sideCollapsed.value = true');
    // 不自动恢复：resize 处理里没有把 sideCollapsed 置回 false / filePanel.state.open 置 true
    expect(body).not.toMatch(/sideCollapsed\.value\s*=\s*false/);
    expect(body).not.toMatch(/filePanel\.state\.open\s*=\s*true/);
  });

  it('窗口放大不触发恢复（只供判断的纯函数无恢复分支）', () => {
    expect(layout).toContain('shouldAutoCollapseSidePane');
    expect(layout).toContain('shouldAutoCollapseSidebar');
    expect(layout).toContain('AUTO_COLLAPSE_SIDE_PANE_BELOW = 480');
    expect(layout).toContain('AUTO_COLLAPSE_SIDEBAR_BELOW = 360');
  });
});

/** 壳层 Q10-08 左下个人菜单 */
describe('Q10-08 左下个人菜单守卫', () => {
  it('菜单含 主题 / 语言 / 用量与成本 / 设置 / 退出登录，均走现有能力（不裸写凭据/接口）', () => {
    expect(ws).toContain('class="ag-user-menu"');
    expect(ws).toContain('aria-haspopup="menu"');
    expect(ws).toContain('>主题<');
    expect(ws).toContain('>语言<');
    expect(ws).toContain('用量与成本');
    expect(ws).toContain('退出登录');
    expect(ws).toContain('WORKBENCH_THEME_OPTIONS');
    expect(ws).toContain('settingsStore.setWorkbenchTheme');
    expect(ws).toContain('appStore.changeLanguage');
    expect(ws).toContain("'/tenant/ai-usage'");
    expect(ws).toContain('useAccountMenu');
    expect(ws).toContain('logoutAccount');
  });

  it('Esc 分层先关个人菜单（不落到 stop），点外部收起', () => {
    expect(esc).toContain("userMenuOpen?: boolean");
    expect(esc).toContain("if (ctx.userMenuOpen) return 'user-menu';");
    expect(ws).toContain("case 'user-menu':");
    expect(ws).toContain('userMenuOpen: userMenuOpen.value');
    const body = fnBody(ws, 'onDocPointerDown');
    expect(body).toContain('userMenuOpen');
    expect(body).toContain('userMenuEl');
  });
});

/** 壳层 Q10-09 手机档收管理导航 */
describe('Q10-09 手机档收管理导航守卫', () => {
  it('≤992 手机档不渲染左栏四个管理导航行（专家/自动化/能力中心/扩展市场让位给任务列表）', () => {
    expect(nav).toContain('matchMedia');
    expect(nav).toContain('max-width: 992px');
    expect(nav).toContain('shouldHideAgentNav');
    expect(nav).toContain('shouldHideAgentNav(isMobile.value)');
    expect(nav).toMatch(/v-if="rows\.length[^"]*"/);
    expect(agentNav).toContain('export function shouldHideAgentNav');
  });
});
