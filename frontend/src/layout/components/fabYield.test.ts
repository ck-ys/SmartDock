import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  FAB_CONTENT_GAP,
  FAB_EDGE_OFFSET,
  FAB_SIZE_DESKTOP,
  FAB_SIZE_MOBILE,
  fabOccupiedHeight,
  fabReserveHeight,
  needsFabReserve
} from './fabYield';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const APP_MAIN = fs.readFileSync(path.join(HERE, 'AppMain.vue'), 'utf8');
const FLOATING = fs.readFileSync(path.join(HERE, '../../components/Assistant/FloatingBall.vue'), 'utf8');
const ASSISTANT = fs.readFileSync(path.join(HERE, '../../components/Assistant/index.vue'), 'utf8');

/**
 * 工单5 BALL-01：悬浮球固定右下压住内容最后一行右侧（登录日志访问时间、我的消息操作列、390 右缘按钮）。
 * 壳层内容区（AppMain）在末尾预留「球位 + 16px 安全间距」：桌面 56+24+16=96，手机 60+24+16=100(+safe)。
 * 滚到底时最后一行底边在球顶之上，矩形不相交；/ai/assistant 会话页球自己隐藏，不留白。
 */
describe('悬浮球让位纯函数（BALL-01）', () => {
  it('球占位高度与 FloatingBall 默认尺寸/边距一致：桌面 56+24=80，手机 60+24=84', () => {
    expect(FAB_SIZE_DESKTOP).toBe(56);
    expect(FAB_SIZE_MOBILE).toBe(60);
    expect(FAB_EDGE_OFFSET).toBe(24);
    expect(FAB_CONTENT_GAP).toBe(16);
    expect(fabOccupiedHeight(false)).toBe(80);
    expect(fabOccupiedHeight(true)).toBe(84);
    expect(fabReserveHeight(false)).toBe(96);
    expect(fabReserveHeight(true)).toBe(100);
    // 留白必须严格大于球占位：滚到底时末行底边 <= 视口高 − 留白 < 视口高 − 球占位 = 球顶
    expect(fabReserveHeight(false)).toBeGreaterThan(fabOccupiedHeight(false));
    expect(fabReserveHeight(true)).toBeGreaterThan(fabOccupiedHeight(true));
    expect(fabReserveHeight(false) - fabOccupiedHeight(false)).toBe(16);
    expect(fabReserveHeight(true) - fabOccupiedHeight(true)).toBe(16);
  });

  it('needsFabReserve：普通后台页留位；/ai/assistant* 与 /agent 球隐藏，不留白', () => {
    expect(needsFabReserve('/index')).toBe(true);
    expect(needsFabReserve('/smartdock/my-notice')).toBe(true);
    expect(needsFabReserve('/system/logininfor')).toBe(true);
    expect(needsFabReserve('/smartdock/my-notice?x=1')).toBe(true);
    expect(needsFabReserve('/ai/assistant')).toBe(false);
    expect(needsFabReserve('/ai/assistant?from=agent')).toBe(false);
    expect(needsFabReserve('/ai/assistant/')).toBe(false);
    expect(needsFabReserve('/ai/assistant-admin')).toBe(false);
    expect(needsFabReserve('/agent')).toBe(false);
    expect(needsFabReserve('/agent/settings')).toBe(false);
  });
});

describe('AppMain 悬浮球让位接线（BALL-01）', () => {
  it('AppMain 末尾加留白元素，高度消费 --app-fab-yield + 16 间距；球隐藏的会话页不渲染', () => {
    expect(APP_MAIN).toContain("import { needsFabReserve } from './fabYield';");
    expect(APP_MAIN).toContain('const fabSpace = computed(() => needsFabReserve(route.path));');
    expect(APP_MAIN).toContain('<div v-if="fabSpace" class="app-main-fab-space" aria-hidden="true" />');
    expect(APP_MAIN).toMatch(/\.app-main-fab-space\s*\{[^}]*height:\s*calc\(var\(--app-fab-yield,\s*80px\)\s*\+\s*var\(--dcs-space-lg,\s*16px\)\);/);
    expect(APP_MAIN).toContain('pointer-events: none;');
  });

  it('让位量与悬浮球/壳层令牌对得上：--app-fab-yield 80px（桌面）/ 84px+safe（手机），FloatingBall 默认 bottom 24', () => {
    expect(FLOATING).toContain('bottom: `calc(${pos.value.y}px + env(safe-area-inset-bottom, 0px))`');
    expect(FLOATING).toContain('width: 56px;');
    const sidebarScss = fs.readFileSync(path.join(HERE, '../../assets/styles/sidebar.scss'), 'utf8');
    expect(sidebarScss).toMatch(/--app-fab-yield:\s*80px;/);
    expect(sidebarScss).toMatch(/--app-fab-yield:\s*calc\(84px \+ env\(safe-area-inset-bottom,\s*0px\)\);/);
    // 球在 /ai/assistant* 和 /agent 隐藏，与 needsFabReserve 的口径一致
    expect(ASSISTANT).toContain("!route.path.startsWith('/ai/assistant') && route.path !== '/agent'");
  });
});
