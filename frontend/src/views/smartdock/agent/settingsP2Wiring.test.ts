import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 设置壳 P2 收尾的接线守卫（交接单 §5 P2-04 / P2-05 / P2-08 / Q20 入口）。
 * 纯逻辑各自有单测（settingsRouteClamp.test.ts / memoryPrefSync.test.ts）；这里守的是「真的接上了」。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../..');

function read(...parts: string[]): string {
  return fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');
}

function fnBody(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  expect(from).toBeGreaterThanOrEqual(0);
  expect(to).toBeGreaterThan(from);
  return source.slice(from, to);
}

describe('P2-04 手输地址不能绕过分节归属', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');

  it('syncFromRoute 只接受个人四项与智能体六项，其余旧管理分节/未知值一律落「常规」', () => {
    const sync = fnBody(settings, 'function syncFromRoute(', 'watch(');
    expect(sync).toContain('const next = resolveSettingsRouteSection(rawS)');
    expect(sync).toContain("scope.value = 'personal'");
    // 管理分节不再经过设置壳的旧 clamp 接线
    expect(sync).not.toContain('clampSettingsSection(requested, {');
    expect(sync).not.toContain("next === 'audit' && !canAudit.value");
    const nav = read('src/views/smartdock/agent/settingsNavGroups.ts');
    // 2026-12-27 对齐 ZCode 板 Q8：数据与统计（data）进个人直达白名单
    expect(nav).toContain("const PERSONAL_ROUTE_SECTIONS: readonly SettingsSectionKey[] = ['general', 'appearance', 'memory', 'security', 'data']");
    expect(nav).toContain('if (PERSONAL_ROUTE_SECTIONS.includes(requested)) return requested;');
    // Q4-1 有意恢复：工作区模型设置（model）也走白名单直达，不回常规
    expect(nav).toMatch(/WORKSPACE_ROUTE_SECTIONS[^\n]*'model'/);
    expect(nav).toContain('WORKSPACE_ROUTE_SECTIONS.includes(requested)');
    expect(nav).toContain('if (isAgentSettingsSection(requested)) return requested;');
    expect(nav).toContain("return 'general';");
  });
});

describe('P2-05 设置页只留个人分节，不再依赖部署形态加载后再重算管理分节', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');

  it('直达旧管理分节地址（model / skills / deployment / runtime）一律落「常规」', () => {
    expect(settings).not.toContain('pendingRouteSync = () => syncFromRoute(rawS, rawScope)');
    expect(settings).not.toContain('if (!deployStore.loaded && next !== requested)');
    const router = read('src/router/settingsRedirects.ts');
    expect(router).not.toContain("s: 'deployment'");
    expect(router).not.toContain("s: 'skills'");
  });

  it('用户已经手动切过分节就不再按原地址重算（不把用户拽回去）', () => {
    expect(settings).toContain('pendingRouteSync = null');
    const goSection = fnBody(settings, 'function goSection(', '/** 业务走向板 Q3-1');
    expect(goSection).toContain('pendingRouteSync = null');
    const selectScope = fnBody(settings, 'function selectScope(', '/** 手动清空本机缓存');
    expect(selectScope).toContain('pendingRouteSync = null');
  });
});

describe('P2-08 记忆「记住我的偏好」内外两个开关不再漂移', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');
  const memory = read('src/views/smartdock/assistant/memory/index.vue');

  it('设置页与记忆页都走同一个广播：任一边改成功就通知另一边', () => {
    for (const [name, src] of [
      ['settings', settings],
      ['memory', memory]
    ] as const) {
      expect(src, name).toContain("from '@/views/smartdock/assistant/memory/memoryPrefSync'");
      expect(src, name).toContain('subscribeMemoryPref(');
      expect(src, name).toContain('broadcastMemoryPref(');
    }
    const toggle = fnBody(settings, 'async function onToggleMemPref(', '/* ---------- 外观（2026-12-26 五套主题补全 C5）');
    expect(toggle).toContain('broadcastMemoryPref(');
    const memToggle = fnBody(memory, 'async function onTogglePref(', 'function startEdit(');
    expect(memToggle).toContain('broadcastMemoryPref(');
  });

  it('广播用服务端返回后的开关值；订阅侧真的写回各自的开关；离开页面退订', () => {
    const toggle = fnBody(settings, 'async function onToggleMemPref(', '/* ---------- 外观（2026-12-26 五套主题补全 C5）');
    expect(toggle).toMatch(/memPrefOn\.value = r\?\.enabled !== false;\s*\/\/[^\n]*\n\s*broadcastMemoryPref\(memPrefOn\.value\);/);
    // 2026-12-27 对齐 ZCode 工作包 B（Q3-1）：租户总开关关着时，订阅侧不许再把开关点亮（跟租户开关走）
    expect(settings).toMatch(/const offMemPrefSync = subscribeMemoryPref\(\(enabled\) => \{\s*memPrefOn\.value = memTenantEnabled\.value && enabled;\s*\}\);/);
    const settingsUnmount = fnBody(settings, 'onBeforeUnmount(() => {', '</script>');
    expect(settingsUnmount).toContain('offMemPrefSync();');

    const memToggle = fnBody(memory, 'async function onTogglePref(', 'function startEdit(');
    expect(memToggle).toMatch(/prefOn\.value = r\?\.enabled !== false;[\s\S]*?broadcastMemoryPref\(prefOn\.value\);/);
    expect(memory).toMatch(/const offMemPrefSync = subscribeMemoryPref\(\(enabled\) => \{\s*prefOn\.value = enabled;\s*\}\);/);
    expect(memory).toMatch(/onBeforeUnmount\(\(\) => \{\s*offMemPrefSync\(\);\s*\}\);/);
  });
});

describe('Q20-1 ⑤ 数据保留说明页有入口（Q2.1 改为设置壳内 560px 抽屉）', () => {
  it('设置页「账号与安全」给一行入口，在壳内抽屉打开保留说明，不跳路由甩出设置壳', () => {
    const settings = read('src/views/smartdock/agent/settings.vue');
    const row = fnBody(settings, 'data-set-row="data-retention"', '</section>');
    expect(row).toContain('我的数据保留多久');
    expect(row).toContain('@click="openRetentionPage"');
    const open = fnBody(settings, 'function openRetentionPage(', 'watch(');
    expect(open).toContain('retentionDrawerOpen.value = true');
    expect(open).not.toContain('router.push');
    expect(settings).not.toContain('ASSISTANT_RETENTION_PATH');
    expect(settings).not.toContain("router.push('/ai/assistant-retention')");
    // 壳内抽屉：560px、标题「数据保留说明」、内嵌复用 retention 说明组件、底部「知道了」、关掉仍在 security 分节
    expect(settings).toContain('v-model="retentionDrawerOpen"');
    expect(settings).toContain(`:size="retentionDrawerNarrow ? '100%' : '560px'"`);
    expect(settings).toContain("useMediaQuery('(max-width: 760px)')");
    expect(settings).toContain('title="数据保留说明"');
    expect(settings).toContain('RetentionDrawerContent');
    expect(settings).toContain('data-retention-drawer-close');
    expect(settings).toContain('知道了');
    const close = fnBody(settings, 'function closeRetentionDrawer(', 'watch(');
    expect(close).toContain('retentionDrawerOpen.value = false');
    expect(close).not.toContain('router.push');
    expect(close).not.toContain('section.value =');
  });

  it('搜索也能搜到这一行，并且能定位到它', () => {
    const search = read('src/views/smartdock/agent/settingsSearch.ts');
    expect(search).toMatch(/id: 'data-retention',\s*section: 'security',/);
    expect(read('src/views/smartdock/agent/settings.vue')).toContain('data-set-row="data-retention"');
  });
});
