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

describe('设置页左栏分组（2026-12-17 Q1-1/Q7-1；2026-12-26 Q4-1 恢复「工作区 → 模型设置」；2026-12-31 Q3-1 管理员首组补回「管理」6 个企业后台外链入口）', () => {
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

  it('左栏经 buildSettingsNavGroups 渲染分组（Q3-1 有意变更：管理员首组为管理组，个人/工作区/智能体三组保留），不渲染作用域徽标；旧管理分节 deployment 不渲染在设置页；模块目录已加载时传入 billing 开关', () => {
    expect(settings).toContain('const navGroups = computed<SettingsNavGroupView[]>');
    expect(settings).toContain('buildSettingsNavGroups({');
    expect(settings).toContain('runtimeAccess: effectiveRuntimeAccess.value,');
    expect(settings).toContain("moduleEnabled: moduleStore.loaded ? { billing: moduleStore.isEnabled('billing') } : undefined");
    expect(settings).toContain("import { useModuleStore } from '@/store/modules/module';");
    expect(settings).toContain('if (!moduleStore.loaded) void moduleStore.fetch();');
    const template = settings.slice(0, settings.indexOf('</main>'));
    expect(template).not.toContain('v-for="s in scopeOptions"');
    expect(template).toContain('v-for="g in navGroups"');
    expect(template).toContain('v-for="it in g.items"');
    expect(template).toContain('<div class="set-grp">{{ g.label }}</div>');
    expect(template).not.toContain('set-row-badge');
    expect(template).not.toContain('it.badge');
    expect(settings).not.toContain('.set-row-badge');
    expect(template).not.toContain('v-for="it in navItems"');
    // Q3-1：管理组 6 项都是 to 外链，沿用桌面左栏的通用外链标记与 onNavClick → goTenantLink 跳转接线
    expect(template).toContain('v-if="it.to" class="set-ext"');
    expect(settings).toMatch(/function onNavClick\(it: SettingsNavItem\)[\s\S]{0,160}if \(it\.to\)[\s\S]{0,80}goTenantLink\(it\.to\)/);
    // 旧管理分节 deployment 不进左栏（model 已于 Q4-1 经工作区组恢复）
    expect(settings).not.toContain("section: 'deployment'");
    expect(settings).not.toContain("to: '/agent/deployment'");
  });

  it('搜索覆盖个人项 + 模型设置（Q4-1 恢复）+ 智能体项，deployment/tenant/audit 不进设置搜索', () => {
    const visible = fnBody(settings, 'const VISIBLE_SEARCH_SECTIONS = new Set([', ']);');
    for (const key of ['general', 'model', 'appearance', 'memory', 'security', 'data', 'runtime', 'skills', 'tools', 'mcp']) {
      expect(visible).toContain(`'${key}'`);
    }
    for (const key of ['deployment', 'tenant', 'audit']) {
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

  it('个人页保留常规 / 外观 / 记忆 / 账号与安全；路由接受个人项 + 模型（Q4-1）+ 智能体项，其余旧地址落「常规」', () => {
    expect(settings).toContain('<MemoryPage />');
    expect(settings).toContain('<ResetPwd embedded @close="pwdOpen = false" />');
    expect(settings).toContain('data-set-row="theme-mode"');
    expect(settings).toContain('data-set-row="data-retention"');
    // 路由同步经 resolveSettingsRouteSection（含 Q4-1 恢复的 model），其余旧管理分节/未知值落「常规」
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

  it('设置页不再保留未用的 SECTION_KEYS 常量与旧 SectionKey 类型（统一用 SettingsSectionKey）', () => {
    expect(settings).not.toContain('const SECTION_KEYS');
    expect(settings).not.toContain('type SectionKey =');
  });

  it('Q4-1：model 分节直接挂载 ModelSettingsPanel（不按 canManageModels 隐藏），移除「由管理员管理」假占位', () => {
    const modelSection = fnBody(settings, `<section v-else-if="section === 'model'"`, `<!-- ============ 租户管理`);
    expect(modelSection).toContain('data-set-row="model-settings"');
    expect(modelSection).toContain('<h1>模型设置</h1>');
    expect(modelSection).toContain('<ModelSettingsPanel :tenant-id="identity.tenantId" />');
    expect(modelSection).not.toContain('v-if="canManageModels"');
    expect(modelSection).not.toContain('由管理员管理');
    expect(modelSection).toContain("canManageModels ? '维护可用模型与厂商配置。'");
    expect(modelSection).toContain('查看当前可用模型；需要调整请联系管理员。');
    expect(settings).not.toContain("if (key === 'model' && !canManageModels.value) return false;");
    expect(settings).toContain('进入企业后台');
  });
});

describe('左栏不显示作用域徽标（2026-12-19 用户打回，沿用 2026-12-17 只留个人设置结论）', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');
  const nav = read('src/views/smartdock/agent/settingsNavGroups.ts');
  it('设置页模板与样式不再有作用域徽标，导航数据也不带 badge', () => {
    expect(settings).not.toContain('set-row-badge');
    expect(settings).not.toContain('it.badge');
    expect(nav).not.toMatch(/badge:\s*'/);
    expect(nav).toContain('badge: undefined');
  });
});
