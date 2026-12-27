import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { FAB_PEEK_SIZE, fabDockEdge, fabPeekShift, isFabPeek } from './floatingBallPeek';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FAB = fs.readFileSync(path.join(HERE, 'FloatingBall.vue'), 'utf8');

describe('悬浮球手机贴边半收（顺手必修 7）纯函数', () => {
  it('fabDockEdge：x 是球距右边缘距离，按手机档球径 60 判定贴右/贴左，中间与非法输入为空串', () => {
    expect(FAB_PEEK_SIZE).toBe(60);
    expect(fabDockEdge(0, 390)).toBe('right');
    expect(fabDockEdge(30, 390)).toBe('right');
    expect(fabDockEdge(31, 390)).toBe('');
    expect(fabDockEdge(390 - 60, 390)).toBe('left');
    expect(fabDockEdge(390 - 60 - 30, 390)).toBe('left');
    expect(fabDockEdge(390 - 60 - 31, 390)).toBe('');
    expect(fabDockEdge(200, 390)).toBe('');
    expect(fabDockEdge(NaN, 390)).toBe('');
    expect(fabDockEdge(10, 0)).toBe('');
    expect(fabDockEdge(10, -1)).toBe('');
    // 显式传 56（桌面球径）：左判定按调用方给的球径算
    expect(fabDockEdge(1440 - 56 - 30, 1440, 30, 56)).toBe('left');
  });

  it('fabDockEdge：桌面宽屏默认位置（右边距 24）也算贴右，不影响桌面逻辑由 mobile 开关控制', () => {
    expect(fabDockEdge(24, 1440)).toBe('right');
    expect(fabDockEdge(1440 - 60 - 24, 1440)).toBe('left');
  });

  it('fabPeekShift：按手机档 60 宽算出半收位移，只露半个球身（30px）', () => {
    // 默认右边距 24：右移 30+24=54 → 球左缘 390-24-60+54=360，露 30px
    expect(fabPeekShift(24, 390)).toBe(54);
    expect(390 - 24 - 60 + fabPeekShift(24, 390)).toBe(390 - 30);
    // 贴左落点 x=390-60-24=306：左边距 24，左移 -(30+24)=-54 → 球左缘 -30，露 30px
    expect(fabPeekShift(306, 390)).toBe(-54);
    expect(390 - 306 - 60 + fabPeekShift(306, 390)).toBe(-30);
    expect(fabPeekShift(200, 390)).toBe(0);
    expect(fabPeekShift(10, 0)).toBe(0);
    // 显式 56 宽度仍可独立计算（56/2+24=52）
    expect(fabPeekShift(24, 390, 56)).toBe(52);
  });

  it('isFabPeek：仅手机 + 贴边 + 没拖动/没开菜单/没主动卡才半收', () => {
    const base = { mobile: true, dragging: false, menuOpen: false, proactive: false, edge: 'right' as const };
    expect(isFabPeek(base)).toBe(true);
    expect(isFabPeek({ ...base, edge: 'left' })).toBe(true);
    expect(isFabPeek({ ...base, mobile: false })).toBe(false);
    expect(isFabPeek({ ...base, dragging: true })).toBe(false);
    expect(isFabPeek({ ...base, menuOpen: true })).toBe(false);
    expect(isFabPeek({ ...base, proactive: true })).toBe(false);
    expect(isFabPeek({ ...base, edge: '' })).toBe(false);
  });
});

describe('悬浮球手机贴边半收（FloatingBall 接线守卫）', () => {
  it('根节点挂 is-peek/peek-left，视口 ≤640 才算手机，尺寸变化同步；球径按 ≤992 的 60/56 实算', () => {
    expect(FAB).toContain("import { FAB_PEEK_SIZE, fabDockEdge, fabPeekShift, isFabPeek } from './floatingBallPeek';");
    expect(FAB).toContain("'is-peek': peeking");
    expect(FAB).toContain("'peek-left': peeking && dockedEdge === 'left'");
    expect(FAB).toContain('window.innerWidth');
    expect(FAB).toMatch(/viewportWidth\.value\s*<=\s*640/);
    expect(FAB).toMatch(/isMobileViewport\.value\s*=\s*window\.innerWidth\s*<=\s*640/);
    expect(FAB).toContain('return viewportWidth.value <= 992 ? FAB_PEEK_SIZE : 56;');
    expect(FAB).toContain('dockedEdge = computed(() => fabDockEdge(pos.value.x, viewportWidth.value, 30, ballSize()));');
    expect(FAB).toContain('isFabPeek({');
    expect(FAB).toContain("'--fab-peek-shift': `${fabPeekShift(pos.value.x, viewportWidth.value, ballSize())}px`");
    // 贴边吸附落点与拖动夹取也用实际球径，不再写死 64/28
    expect(FAB).toContain('const cx = window.innerWidth - pos.value.x - size / 2;');
    expect(FAB).toContain('window.innerWidth - size - 24');
    expect(FAB).not.toContain('window.innerWidth - 64 - 24');
    // 2026-12-26 活体审查 P2：首屏 localStorage 夹取与 resize 夹取也按实际球径（桌面 56/窄屏 60），不留 64/60 写死
    expect(FAB).toMatch(/const saved = localStorage\.getItem\(STORAGE_KEY\);[\s\S]*?const size = ballSize\(\);[\s\S]*?window\.innerWidth - size/);
    expect(FAB).toMatch(/function onResize\(\)[\s\S]{0,240}const size = ballSize\(\);[\s\S]{0,260}window\.innerWidth - size/);
    expect(FAB).not.toContain('window.innerWidth - 64');
    expect(FAB).not.toContain('window.innerHeight - 64');
    expect(FAB).not.toMatch(/function onResize\(\)[\s\S]{0,320}FAB_PEEK_SIZE/);
  });

  it('半收按计算位移把球推出半颗（transform），仅键盘焦点可见时展开，减少动效时关闭过渡', () => {
    expect(FAB).toMatch(/&\.is-peek\s*\{\s*transform:\s*translateX\(var\(--fab-peek-shift,\s*54px\)\);/);
    expect(FAB).toMatch(/&\.is-peek:has\(:focus-visible\)\s*\{\s*transform:\s*none;/);
    expect(FAB).not.toContain('&.is-peek:focus-within');
    expect(FAB).toMatch(/transition:[^;]*transform/);
    const reduce = FAB.slice(FAB.indexOf('prefers-reduced-motion'));
    expect(reduce).toContain('.dcs-fab');
  });
});
