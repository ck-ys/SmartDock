import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 企业后台「运行与存储」改版接线守卫（2026-12-17 三张板并行 Q4-1 / Q6-1）。
 * 纯逻辑单测见 runtimeOverview.test.ts；这里守的是「概览 / 两个页签 / 试跑 / 加固分组真的接上了」。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../../..');

function read(...parts: string[]): string {
  return fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');
}

describe('企业后台「运行与存储」接线', () => {
  const admin = read('src/views/smartdock/assistant/admin/index.vue');

  it('顶部健康概览：优先新状态接口五态，失败降级 RuntimeVo；一句话 + 最近检测 + 已知限制分离', () => {
    expect(admin).toContain("import { checkRuntime, getRuntime, getSandboxStatus, toggleRuntime, type RuntimeVo, type SandboxStatusVo } from '@/api/smartdock/assistant/runtime'");
    expect(admin).toContain("import { normalizeSandboxStatus, trialBlockedReasonFromStatus, trialBlockedReasonFromRuntime } from '@/views/smartdock/agent/runtime/sandboxRuntime'");
    expect(admin).toContain('runtimeStatusOverview');
    expect(admin).toContain("const rtStatus = ref<SandboxStatusVo | null>(null);");
    expect(admin).toContain('async function loadSandboxStatus()');
    expect(admin).toContain('normalizeSandboxStatus(raw)');
    expect(admin).toContain('<StatusPill :tone="rtOverview.tone" :text="rtOverview.headline" />');
    expect(admin).toContain('{{ rtOverview.summary }}');
    expect(admin).toContain('最近检测：{{ rtOverview.lastCheckText }}');
    expect(admin).toContain('已知限制 {{ rtOverview.knownCount }} 条不影响运行');
    expect(admin).toContain('{{ rtOverview.fallbackNote }}');
    expect(admin).toContain('{{ rtOverview.countsText }}');
    expect(admin).toMatch(/const rtOverview = computed\(\(\) =>\s*runtimeStatusOverview\(\{/);
    expect(admin).toContain('status: rtStatus.value,');
    expect(admin).toContain('runtime: rt.value,');
  });

  it('两个页签：运行环境 / 存储与转换；存储两张卡与检测日志各归其页签', () => {
    expect(admin).toContain('<div class="rt-tabs" role="tablist" aria-label="运行与存储分区">');
    expect(admin).toContain('运行环境');
    expect(admin).toContain('存储与转换');
    expect(admin).toContain("@click=\"onRuntimeSubTab('runtime')\"");
    expect(admin).toContain("@click=\"onRuntimeSubTab('storage')\"");
    expect(admin).toContain('const rtSubTab = ref<RuntimeSubTab>(');
    expect(admin).toContain('resolveRuntimeSubTab({ section: initialTarget.section, hash: route.hash, query: route.query as Record<string, unknown> })');

    const runtimeStart = admin.indexOf('<div v-if="rtSubTab === \'runtime\'" class="rt-subpane">');
    const storageStart = admin.indexOf('<div v-if="rtSubTab === \'storage\'" class="rt-subpane">');
    expect(runtimeStart).toBeGreaterThan(-1);
    expect(storageStart).toBeGreaterThan(runtimeStart);
    const runtimePane = admin.slice(runtimeStart, storageStart);
    expect(runtimePane).toContain('title="沙箱资源参数"');
    expect(runtimePane).toContain('<SandboxResourceForm />');
    expect(runtimePane).toContain('title="实时监控与试跑"');
    expect(runtimePane).toContain('<SandboxTrialPanel :can-trial="canRuntime" :disabled-reason="rtTrialDisabledReason" />');

    const storageEnd = admin.indexOf('<!-- 折叠日志');
    expect(storageEnd).toBeGreaterThan(storageStart);
    const storagePane = admin.slice(storageStart, storageEnd);
    expect(storagePane).toContain('id="adm-conversion"');
    expect(storagePane).toContain('id="adm-storage"');
    expect(storagePane).toContain('title="会话文件"');
    expect(storagePane).not.toContain('SandboxTrialPanel');

    const logStart = admin.indexOf('title="检测日志"');
    expect(logStart).toBeGreaterThan(storageEnd);
    expect(admin.slice(logStart - 120, logStart)).toContain("rtSubTab === 'runtime'");
  });

  it('加固清单按三组展示：已知限制中性「–」+「未过」文字，没测标「没测」不冒充通过/失败，不隐藏未过项', () => {
    expect(admin).toContain("import { groupHardeningChecklist, resolveRuntimeSubTab, type RuntimeSubTab } from './runtimeOverview'");
    expect(admin).toContain('const rtHardGroups = computed(() => groupHardeningChecklist(rt.value?.hardening));');
    expect(admin).toContain('v-for="g in rtHardGroups"');
    expect(admin).toContain(":class=\"{ ok: g.key === 'passed' && h.measured !== false, none: g.key === 'known' || h.measured === false }\"");
    expect(admin).toContain("v-if=\"g.key === 'known' || h.measured === false\" class=\"rt-dot\" aria-hidden=\"true\">–</span>");
    expect(admin).toContain("v-if=\"h.measured === false\" class=\"rt-badge\">没测</span>");
    expect(admin).toContain("v-else-if=\"g.key === 'known' || g.key === 'pending'\" class=\"rt-badge\">未过</span>");
    expect(admin).toContain('{{ hardeningGlyph(h) }}');
    expect(admin).toContain('v-if="g.key === \'known\' && g.note"');
    expect(admin).toContain("v-else-if=\"g.key === 'pending'\"");
    expect(admin).toContain('g.unmeasuredCount');
    // 已知限制 / 没测的字形用中性次级文字色，不沿用未过的红
    const noneStart = admin.indexOf('.rt-step.none .rt-dot {');
    expect(noneStart).toBeGreaterThan(-1);
    const noneRule = admin.slice(noneStart, admin.indexOf('}', noneStart) + 1);
    expect(noneRule).toContain('color: var(--el-text-color-secondary);');
  });

  it('试跑前置拦截用新状态优先、RuntimeVo 兜底；企业后台自己不再套旧运行面板/自跳链接', () => {
    expect(admin).toContain("import { normalizeSandboxStatus, trialBlockedReasonFromStatus, trialBlockedReasonFromRuntime } from '@/views/smartdock/agent/runtime/sandboxRuntime'");
    expect(admin).toContain('if (rtStatus.value) return trialBlockedReasonFromStatus(rtStatus.value);');
    expect(admin).toContain('return trialBlockedReasonFromRuntime(rt.value);');
    expect(admin).not.toContain('SettingsRuntimePanel');
    expect(admin).not.toContain('去企业后台管理');
    expect(admin).not.toContain('沙箱资源与实时监控');
  });

  it('两个页签 DOM 只有 2 个内容分区；试跑只给有 canRuntime 的管理员', () => {
    expect((admin.match(/class="rt-subpane"/g) ?? []).length).toBe(2);
    expect(admin).toContain('<SandboxTrialPanel :can-trial="canRuntime" :disabled-reason="rtTrialDisabledReason" />');
    expect(admin).toContain('<div v-show="tab === \'runtime\'" v-if="canRuntime || canConfig"');
  });
});
