import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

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

describe('设置页左栏两组（个人 / 智能体，2026-12-17 三张板并行 Q1-1 / Q7-1）', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');

  it('顶部不再有三段作用域切换或作用域后缀；只留一个轻量进入企业后台按钮', () => {
    const template = settings.slice(0, settings.indexOf('</main>'));
    expect(template).not.toContain('set-scope-seg');
    expect(template).not.toContain('set-scope-btn');
    expect(template).not.toContain('role="tablist"');
    expect(template).not.toContain('v-for="s in scopeOptions"');
    expect(template).not.toContain('set-grp-scope');
    expect(template).not.toContain('set-navfoot');
    expect(template).toContain('class="set-enter-backend"');
    expect(template).toContain('v-if="canEnterBackend"');
    expect(template).toContain('@click="goEnterpriseBackend"');
    expect(template).toContain('进入企业后台');
  });

  it('左栏分「个人 / 智能体」两组，作用域徽标落在智能体项上；旧管理入口不再渲染在设置页', () => {
    expect(settings).toContain('const navGroups = computed<SettingsNavGroupView[]>');
    expect(settings).toContain('buildSettingsNavGroups({ ...actorInput.value, runtimeAccess: effectiveRuntimeAccess.value })');
    const template = settings.slice(0, settings.indexOf('</main>'));
    expect(template).not.toContain('v-for="s in scopeOptions"');
    expect(template).toContain('v-for="g in navGroups"');
    expect(template).toContain('v-for="it in g.items"');
    expect(template).toContain('<div class="set-grp">{{ g.label }}</div>');
    expect(template).toContain('v-if="it.badge" class="set-row-badge"');
    expect(template).not.toContain('v-for="it in navItems"');
    // 旧管理分节（部署形态 / 模型 / 租户 / 审计）不进入左栏，也不从部署形态拉回设置壳
    expect(settings).not.toContain("section: 'deployment'");
    expect(settings).not.toContain("to: '/agent/deployment'");
  });

  it('搜索覆盖个人四项 + 智能体四项，旧管理分节不进设置搜索', () => {
    const visible = fnBody(settings, 'const VISIBLE_SEARCH_SECTIONS = new Set([', ']);');
    for (const key of ['general', 'appearance', 'memory', 'security', 'runtime', 'skills', 'tools', 'mcp']) {
      expect(visible).toContain(`'${key}'`);
    }
    for (const key of ['deployment', 'model', 'tenant', 'audit']) {
      expect(visible).not.toContain(`'${key}'`);
    }
    expect(settings).toContain('}).filter((r) => VISIBLE_SEARCH_SECTIONS.has(r.section))');
    // 成员也能看到沙箱环境只读摘要，搜索不按 hidden 隐藏 runtime 条目
    expect(settings).toContain("effectiveRuntimeAccess.value === 'hidden' ? 'readonly' : effectiveRuntimeAccess.value");
  });

  it('清空本机缓存是手动入口：二次确认、只调 clearScope，不调保存/删除接口', () => {
    expect(settings).toContain('data-set-row="clear-local-cache"');
    expect(settings).toContain('data-action="clear-scope-cache"');
    expect(settings).toContain('清空本机缓存');
    const clear = fnBody(settings, 'async function onClearScopeCache()', '/** 分节状态跟地址');
    expect(clear).toContain('ElMessageBox.confirm(');
    expect(clear).toContain('不影响服务端数据');
    expect(clear).toContain('clearScope(identity.value, target)');
    expect(clear).not.toMatch(/delete|remove.*await|save.*\(/i);
  });

  it('记忆面板仍按 scopeEpoch 重载并登记在途取消', () => {
    expect(settings).toContain(':scope-epoch="scopeEpoch"');
    expect(settings).toContain(':key="`memory:${scope}:${scopeEpoch}`"');
    const cap = read('src/views/smartdock/agent/SettingsCapabilityPanel.vue');
    expect(cap).toContain('registerInflight(props.scope');
    expect(cap).toContain('isScopeEpochCurrent(epoch)');
    const runtime = read('src/views/smartdock/agent/runtime/SettingsRuntimePanel.vue');
    expect(runtime).toContain('registerInflight(scope');
    expect(runtime).toContain('isScopeEpochCurrent(epoch)');
  });

  it('全局请求头带 X-Active-Scope / X-Active-Tenant，平台管理员取选中租户镜像', () => {
    const request = read('src/utils/request.ts');
    expect(request).toContain('buildScopeHeaders');
    expect(request).toContain('getActiveScope');
    expect(request).toContain('readSelectedTenantMirror(uid)');
    expect(request).toContain('resolveActiveTenantForRequest');
    expect(request).toContain("config.headers['X-Active-Scope'] = scopeHeaders['X-Active-Scope']");
    expect(request).toContain("config.headers['X-Active-Tenant'] = scopeHeaders['X-Active-Tenant']");
  });
});

describe('个人设置分节与回退后的独立路由', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');

  it('个人页保留常规 / 外观 / 记忆 / 账号与安全；路由只接受个人四项与智能体四项，其余旧地址落「常规」', () => {
    expect(settings).toContain('<MemoryPage />');
    expect(settings).toContain('<ResetPwd embedded @close="pwdOpen = false" />');
    expect(settings).toContain('data-set-row="theme-mode"');
    expect(settings).toContain('data-set-row="data-retention"');
    // 路由同步只接受个人四项 + 智能体四项（resolveSettingsRouteSection），旧管理分节/未知值一律落「常规」
    expect(settings).toContain('const next = resolveSettingsRouteSection(rawS)');
    expect(settings).toContain("scope.value = 'personal'");
  });

  it('/agent/deployment 保持独立页；/agent/caps 保留旧组件并在 beforeEnter 把 skills/tools/mcp 重定向到设置页', () => {
    const router = read('src/router/index.ts');
    expect(router).toContain("import { legacySettingsRedirect } from './settingsRedirects'");
    expect(router).toMatch(/path: 'deployment',\s*component: \(\) => import\('@\/views\/smartdock\/agent\/deployment\/index\.vue'\)/);
    expect(router).toMatch(/path: 'caps',\s*component: \(\) => import\('@\/views\/smartdock\/assistant\/caps\/index\.vue'\)/);
    expect(router).toContain("beforeEnter: (to) => legacySettingsRedirect('/agent/caps', to.query) ?? true");
    expect(router).not.toMatch(/path: 'deployment',\s*redirect: \(to\) => legacySettingsRedirect/);
    expect(router).not.toMatch(/path: 'caps',\s*redirect: \(to\) => legacySettingsRedirect/);
  });

  it('设置页不再保留未用的 SECTION_KEYS 常量（类型别名供模型接线守卫保留）', () => {
    expect(settings).not.toContain('const SECTION_KEYS');
    expect(settings).toContain("type SectionKey = 'general' | 'model' | 'appearance' | 'memory' | 'security' | 'tenant'");
  });
});

describe('左栏作用域徽标尺寸与列对齐（第 2 轮视觉 P1 回修）', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');
  const badge = fnBody(settings, '.set-row-badge {', '.set-row-badge + .set-ext');
  it('徽标显式写 18px 行高，避免继承 aside 32px 行高把外框撑到 36px 与邻行重叠', () => {
    expect(badge).toContain('line-height: 18px;');
  });
  it('带外链图标的行徽标与其它行右缘一致（flex gap 8 - 4 + 14px 图标 = 18px 右侧留白）', () => {
    expect(badge).toContain('margin-right: 18px;');
    expect(settings).toMatch(/\.set-row-badge:has\(\+ \.set-ext\) \{\s*margin-right: 0;\s*\}/);
    expect(settings).toMatch(/\.set-row-badge \+ \.set-ext \{\s*margin-left: -4px;\s*\}/);
  });
});
