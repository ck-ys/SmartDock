import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';
import { isAgentPath, pathWithinBase } from './workspaceNav';

/**
 * 首帧内联主题脚本守卫（2026-12-26 五套主题审查 P1/P2-1）。
 *
 * `frontend/index.html` 的内联脚本跑在入口 bundle 之前，必须和 `utils/theme.ts` 同口径：
 * - /agent 内按 app-ws-theme 决定 html.dark（orig-dark 才深色），并提前挂色板 / 主题属性；
 * - 其它页面只按旧全局明暗键（app-theme-mode / useDarkKey），不被工作台主题污染；
 * - 新键缺失时按旧偏好迁移（旧 dark → orig-dark），非法新键按 orig-light；
 * - 部署前缀先剥掉再判（与 workspaceNav.ts 的 pathWithinBase 同口径），`/agentX` 这种前缀相似的路径不算工作台；
 * - 根路径 `/` 冷启动：有登录令牌 + 显式选过主题时先按工作台画（最后落在别处由路由同步纠正）。
 *
 * 这里直接把 index.html 里的真实脚本抠出来，用假的 localStorage / document 跑，
 * 不复制一份实现，避免测试和首帧脚本各写各的。期望值都按产品口径手写，不引用被测实现。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const HTML = fs.readFileSync(path.join(HERE, '../../index.html'), 'utf8');
const MATCH = HTML.match(/<script>\s*(\(function \(\) \{[\s\S]*?\}\)\(\);)\s*<\/script>/);
/** 登录令牌在本机的键名（与 utils/auth.ts 同一个值，下面有用例钉住两处一致） */
const AUTH_SRC = fs.readFileSync(path.join(HERE, '../utils/auth.ts'), 'utf8');

type Storage = Record<string, string>;

/**
 * 跑一遍首帧脚本。Vite 构建时会把 index.html 里的 %BASE_URL% 换成部署前缀（VITE_APP_CONTEXT_PATH），
 * 这里照同样的办法代入后再跑——传 '/' 等于本仓现在的根路径部署。
 */
function runFirstPaint(pathname: string, storage: Storage = {}, systemDark = false, base = '/') {
  expect(MATCH, 'index.html 里找不到首帧内联主题脚本').not.toBeNull();
  const code = MATCH![1].replace(/%BASE_URL%/g, base);
  const classes: string[] = [];
  const attrs: Record<string, string> = {};
  vm.runInNewContext(
    code,
    {
      localStorage: {
        getItem: (k: string) => (k in storage ? storage[k] : null)
      },
      window: {
        matchMedia: () => ({ matches: systemDark })
      },
      document: {
        documentElement: {
          classList: { add: (cls: string) => classes.push(cls) },
          setAttribute: (k: string, v: string) => {
            attrs[k] = v;
          }
        }
      },
      location: { pathname }
    },
    { filename: 'index.html-inline-theme.js' }
  );
  return { dark: classes.includes('dark'), attrs };
}

const AGENT_LIGHT = { dark: false, attrs: { 'data-palette': 'zcode', 'data-ws-theme': 'orig-light' } };
const AGENT_DARK = { dark: true, attrs: { 'data-palette': 'zcode', 'data-ws-theme': 'orig-dark' } };

describe('首帧内联脚本：/agent 按 app-ws-theme 决定明暗与属性', () => {
  it('无任何存储：/agent 首帧 = 原版浅色，挂 zcode + orig-light', () => {
    expect(runFirstPaint('/agent')).toEqual(AGENT_LIGHT);
  });

  it('新键 orig-dark + 全局浅色：/agent 首帧直接深色，不再先白后黑', () => {
    expect(runFirstPaint('/agent', { 'app-ws-theme': 'orig-dark', 'app-theme-mode': 'light' })).toEqual(AGENT_DARK);
  });

  it('新键 scheme-1 + 全局深色：/agent 首帧浅色，不再先黑后白', () => {
    expect(runFirstPaint('/agent/settings', { 'app-ws-theme': 'scheme-1', 'app-theme-mode': 'dark' })).toEqual({
      dark: false,
      attrs: { 'data-palette': 'zcode', 'data-ws-theme': 'scheme-1' }
    });
  });

  it('新键缺失：旧 app-theme-mode=dark 迁到 orig-dark', () => {
    expect(runFirstPaint('/agent', { 'app-theme-mode': 'dark' })).toEqual(AGENT_DARK);
  });

  it('新键缺失：只有旧 useDarkKey=dark 也迁到 orig-dark', () => {
    expect(runFirstPaint('/agent', { useDarkKey: 'dark' })).toEqual(AGENT_DARK);
  });

  it('新键缺失且旧偏好是 system：按浅色迁移（迁移只认显式 dark）', () => {
    expect(runFirstPaint('/agent', { 'app-theme-mode': 'system' }, true)).toEqual(AGENT_LIGHT);
  });

  it('非法新键：回 orig-light，不按旧深色迁移', () => {
    expect(runFirstPaint('/agent', { 'app-ws-theme': 'bogus', 'app-theme-mode': 'dark' })).toEqual(AGENT_LIGHT);
  });
});

describe('首帧内联脚本：企业后台 / 登录页只按旧全局明暗键', () => {
  it('/index 全局深色：首帧深色，不挂工作台属性', () => {
    expect(runFirstPaint('/index', { 'app-theme-mode': 'dark', 'app-ws-theme': 'scheme-3' })).toEqual({
      dark: true,
      attrs: {}
    });
  });

  it('/index 只有工作台 orig-dark、全局浅色：仍是浅色', () => {
    expect(runFirstPaint('/index', { 'app-ws-theme': 'orig-dark' })).toEqual({ dark: false, attrs: {} });
  });

  it('/login 全局 system 且系统深色：首帧深色', () => {
    expect(runFirstPaint('/login', { 'app-theme-mode': 'system' }, true)).toEqual({ dark: true, attrs: {} });
  });

  // 2026-12-26 第二轮审查：把判断写成 indexOf('/agent') === 0 这种「前缀相似就算」的写法，这里必须变红
  it('/agentX、/agent-other、/agentx/settings 只是前缀相似：不算工作台，不挂属性', () => {
    const storage = { 'app-ws-theme': 'scheme-2', 'app-theme-mode': 'dark' };
    expect(runFirstPaint('/agentX', storage)).toEqual({ dark: true, attrs: {} });
    expect(runFirstPaint('/agent-other', storage)).toEqual({ dark: true, attrs: {} });
    expect(runFirstPaint('/agentx/settings', storage)).toEqual({ dark: true, attrs: {} });
    expect(runFirstPaint('/AG/agent', storage)).toEqual({ dark: true, attrs: {} });
  });

  it('/agent/ 带尾斜杠仍算工作台', () => {
    expect(runFirstPaint('/agent/', { 'app-ws-theme': 'orig-dark' })).toEqual(AGENT_DARK);
  });
});

describe('首帧内联脚本：部署前缀先剥掉再判（与 pathWithinBase 同口径）', () => {
  it('index.html 里的部署前缀用 Vite 的 %BASE_URL% 占位（构建时自动换成 VITE_APP_CONTEXT_PATH）', () => {
    expect(MATCH![1].match(/'%BASE_URL%'/g)).toHaveLength(1);
  });

  it('部署在 /admin/ 下：/admin/agent 算工作台，/admin/index、/admin/agentX、/adminX/agent 都不算', () => {
    const storage = { 'app-ws-theme': 'orig-dark' };
    expect(runFirstPaint('/admin/agent', storage, false, '/admin/')).toEqual(AGENT_DARK);
    expect(runFirstPaint('/admin/agent/experts', storage, false, '/admin/')).toEqual(AGENT_DARK);
    expect(runFirstPaint('/admin/index', storage, false, '/admin/')).toEqual({ dark: false, attrs: {} });
    expect(runFirstPaint('/admin/agentX', storage, false, '/admin/')).toEqual({ dark: false, attrs: {} });
    expect(runFirstPaint('/adminX/agent', storage, false, '/admin/')).toEqual({ dark: false, attrs: {} });
  });

  it('不带前缀的 /agent 遇到根路径部署（前缀就是 /）：照常算工作台', () => {
    expect(runFirstPaint('/agent', { 'app-ws-theme': 'orig-dark' }, false, '/')).toEqual(AGENT_DARK);
  });

  it('部署前缀的边界路径：路径恰好等于前缀、前缀带重复尾斜线，都和 pathWithinBase 判得一样（第三轮审查 P2-4 覆盖缺口）', () => {
    const storage = { 'app-ws-theme': 'orig-dark', 'app-theme-mode': 'light' };
    // 路径恰好等于部署前缀（/admin）→ 去掉前缀后是根路径 /，不是工作台：不挂工作台属性、按全局浅色画
    expect(runFirstPaint('/admin', storage, false, '/admin/')).toEqual({ dark: false, attrs: {} });
    // 前缀带重复尾斜线（构建的 base 万一写成 /admin//）：同样剥掉；/admin//agent 去掉前缀后是 //agent，不算工作台
    expect(runFirstPaint('/admin//agent', storage, false, '/admin//')).toEqual({ dark: false, attrs: {} });
    // 逐项对照 theme.ts 用的 pathWithinBase / isAgentPath：不靠手写期望，公式分叉时必红
    const cases: Array<[string, string]> = [
      ['/admin', '/admin/'],
      ['/admin/', '/admin/'],
      ['/admin/agent', '/admin/'],
      ['/admin/agent/', '/admin/'],
      ['/admin/agent/experts', '/admin/'],
      ['/admin//agent', '/admin//'],
      ['/admin//agent', '/admin/'],
      ['/adminX/agent', '/admin/'],
      ['/agent', '/'],
      ['/agent/', '/'],
      ['/agentX', '/']
    ];
    for (const [pathname, base] of cases) {
      const got = runFirstPaint(pathname, storage, false, base);
      expect(Boolean(got.attrs['data-ws-theme']), `${pathname} @ ${base}`).toBe(isAgentPath(pathWithinBase(pathname, base)));
    }
  });
});

describe('首帧内联脚本：根路径 / 冷启动的首帧猜测', () => {
  const TOKEN = 'eyJhbGciOiJIUzI1NiJ9.payload.signature';

  it('有登录令牌 + 显式选过工作台深色 + 全局浅色：首帧直接按工作台深色画，不再先亮后黑', () => {
    expect(runFirstPaint('/', { 'app-ws-theme': 'orig-dark', 'app-theme-mode': 'light', 'Admin-Token': TOKEN })).toEqual(AGENT_DARK);
  });

  it('有登录令牌 + 显式选过浅色主题 + 全局深色：首帧直接按工作台浅色画，不再先黑后亮', () => {
    expect(runFirstPaint('/', { 'app-ws-theme': 'scheme-2', 'app-theme-mode': 'dark', 'Admin-Token': TOKEN })).toEqual({
      dark: false,
      attrs: { 'data-palette': 'zcode', 'data-ws-theme': 'scheme-2' }
    });
  });

  it('没有登录令牌（会落登录页）：不猜，仍按全局明暗画、不挂工作台属性', () => {
    expect(runFirstPaint('/', { 'app-ws-theme': 'orig-dark', 'app-theme-mode': 'light' })).toEqual({ dark: false, attrs: {} });
    expect(runFirstPaint('/', { 'app-ws-theme': 'orig-dark', 'app-theme-mode': 'dark' })).toEqual({ dark: true, attrs: {} });
  });

  it('有令牌但从没显式选过主题（本机没有新键）：不猜，按全局明暗画', () => {
    expect(runFirstPaint('/', { 'app-theme-mode': 'light', 'Admin-Token': TOKEN })).toEqual({ dark: false, attrs: {} });
  });

  it('有令牌但新键是非法值：不猜，按全局明暗画', () => {
    expect(runFirstPaint('/', { 'app-ws-theme': 'bogus', 'app-theme-mode': 'dark', 'Admin-Token': TOKEN })).toEqual({
      dark: true,
      attrs: {}
    });
  });

  it('登录令牌的键名与 utils/auth.ts 里存令牌用的是同一个（两处各写各的就会永远猜不中）', () => {
    const key = AUTH_SRC.match(/const TokenKey = '([^']+)'/);
    expect(key, 'utils/auth.ts 里找不到 TokenKey 常量').not.toBeNull();
    expect(HTML).toContain(`localStorage.getItem('${key![1]}')`);
  });
});
