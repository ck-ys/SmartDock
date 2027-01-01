import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 设置页智能体六项（子智能体 / 行为与工具 / 技能 / 工具 / MCP / 沙箱环境）接线守卫（2026-12-17 三张板并行 Q1-1 / Q2-1 / Q5-1 / Q7-1；2026-12-19 子智能体批扩为六项）。
 * 纯逻辑单测见 settingsNavGroups.test.ts / sandboxRuntime.test.ts；这里守的是「真的接上了」。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../..');

function read(...parts: string[]): string {
  return fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');
}

describe('设置页左栏与六项分节接线', () => {
  const settings = read('src/views/smartdock/agent/settings.vue');

  it('左栏按 navGroups 渲染两组，六项分节各有独立 section 与搜索锚点', () => {
    expect(settings).toContain('buildSettingsNavGroups({');
    expect(settings).toContain('runtimeAccess: effectiveRuntimeAccess.value,');
    expect(settings).toContain('v-for="g in navGroups"');
    expect(settings).toContain('v-for="it in g.items"');
    expect(settings).toContain('v-else-if="section === \'runtime\'"');
    expect(settings).toContain('<SettingsSandboxPanel');
    expect(settings).toContain(':runtime-access="effectiveRuntimeAccess"');
    expect(settings).toContain(':degraded="runtimeDegraded"');
    expect(settings).toContain('v-else-if="isAgentCapabilitySection"');
    expect(settings).toContain('<SettingsAgentCapabilitySkeleton :section="agentCapSection" :scope="scope" :scope-epoch="scopeEpoch" />');
    expect(settings).toContain('data-set-row="cap-runtime"');
    expect(settings).toContain(':data-set-row="`cap-${agentCapSection}`"');
    // 旧整块运行面板与旧能力面板不再接到六项分节（旧 /agent/caps 页面代码保留不动）
    expect(settings).not.toContain('SettingsRuntimePanel');
    expect(settings).toContain("import SettingsCapabilityPanel from './SettingsCapabilityPanel.vue'");
    // ?s= 直达六项与个人四项，旧管理地址落常规
    const syncStart = settings.indexOf('function syncFromRoute(');
    expect(syncStart).toBeGreaterThan(-1);
    expect(settings.slice(syncStart, syncStart + 500)).toContain('const next = resolveSettingsRouteSection(rawS)');
  });
});

describe('沙箱环境分节接线（Q2-1 / Q5-1 / Q7-1）', () => {
  const sandbox = read('src/views/smartdock/agent/runtime/SettingsSandboxPanel.vue');
  const trial = read('src/views/smartdock/agent/runtime/SandboxTrialPanel.vue');

  it('管理员：新状态接口优先，失败时按现有运行检测 + 实时指标降级推导', () => {
    expect(sandbox).toContain('getSandboxStatus');
    expect(sandbox).toContain('getSandboxMetrics');
    expect(sandbox).toContain('getRuntime');
    expect(sandbox).toContain('normalizeSandboxStatus(raw)');
    expect(sandbox).toContain('Promise.allSettled([getRuntime(), getSandboxMetrics()])');
    expect(sandbox).toContain('deriveSandboxStatusFromLegacy(rt, metrics)');
    expect(sandbox).toContain('fallbackUsed.value = true');
    expect(sandbox).toContain("viewer === 'admin'");
    expect(sandbox).toContain('statusView.stateText');
    expect(sandbox).toContain('statusView.lastCheckText');
    expect(sandbox).toContain('statusView.idleExplain');
  });

  it('管理员：只做日常使用（试跑/最近结果/状态），总开关与资源参数只给企业后台提示与链接；卡片刷新收敛到页头', () => {
    expect(sandbox).toContain('<SandboxTrialPanel ref="trialRef" :can-trial="true" :disabled-reason="trialDisabledReason" :scope-epoch="scopeEpoch" hide-refresh />');
    expect(sandbox).toContain('trialBlockedReasonFromStatus');
    expect(sandbox).toContain('总开关与资源参数在企业后台配置。');
    expect(sandbox).toContain('去企业后台管理 ↗');
    expect(sandbox).toContain('void router.push(RUNTIME_BACKEND_PATH)');
    expect(sandbox).toContain('<BlockedCapabilityStats ref="blockedRef" :scope-epoch="scopeEpoch" hide-refresh compact />');
    expect(sandbox).toContain('defineExpose({ refreshAll })');
    expect(sandbox).not.toContain('>刷新');
    expect(sandbox).toContain('仅管理员可见');
    expect(sandbox).not.toContain('保存后只对新建沙箱生效');
    expect(sandbox).toContain('只对新建沙箱生效');
    // 设置页不出现总开关 / 资源参数编辑接口；只读资源摘要统一经 sandboxResourceSummary.ts 读取（2026-12-18 守卫语义更新）
    expect(sandbox).not.toContain('el-switch');
    expect(sandbox).toContain('fetchSandboxResourceSummary');
    expect(sandbox).not.toContain('getSandboxConfig');
    for (const banned of ['saveSandboxConfig', 'toggleRuntime', 'checkRuntime']) {
      expect(sandbox, `设置页出现写/动作接口 ${banned}`).not.toContain(banned);
    }
    const helper = read('src/views/smartdock/agent/runtime/sandboxResourceSummary.ts');
    expect(helper).toContain('getSandboxConfig');
    expect(helper).not.toMatch(/saveSandboxConfig|toggleRuntime|checkRuntime/);
  });

  it('非管理员：只调成员安全摘要接口，拿不到时显示「由管理员管理」，不给试跑与后台链接', () => {
    expect(sandbox).toContain('getSandboxMemberStatus()');
    expect(sandbox).toContain('memberStatusView(memberStatus.value)');
    expect(sandbox).toContain('暂时拿不到安全摘要，按「由管理员管理」展示。');
    const memberStart = sandbox.indexOf('v-else class="ssp-card"');
    expect(memberStart).toBeGreaterThan(-1);
    const memberBranch = sandbox.slice(memberStart, sandbox.indexOf('</template>', memberStart));
    expect(memberBranch).toContain('memberView.title');
    expect(memberBranch).toContain('memberView.message');
    expect(memberBranch).not.toContain('SandboxTrialPanel');
    expect(memberBranch).not.toContain('goBackend');
    expect(memberBranch).not.toContain('去企业后台管理');
  });

  it('试跑面板：试跑一次 + 轮询 /metrics + 最近结果 5 条 + 失败内联展示', () => {
    expect(trial).toContain('runSandboxTrial');
    expect(trial).toContain('getSandboxMetrics');
    expect(trial).toContain('getSandboxTrialRecent');
    expect(trial).toContain('试跑一次（约 5 秒）');
    expect(trial).toContain('shouldPollTrialMetrics');
    expect(trial).toContain('TRIAL_POLL_INTERVAL_MS');
    expect(trial).toContain('METRICS_POLL_INTERVAL_MS');
    expect(trial).toContain('applyMetricsFailure');
    expect(trial).toContain('resolveTrialErrorMessage(e)');
    expect(trial).toContain('recent.value = [res, ...rest].slice(0, 5)');
    expect(trial).toContain('trialExitText(trialResult)');
    expect(trial).toContain('formatTrialDuration(trialResult.durationMs)');
    expect(trial).toContain('空闲是正常的');
    expect(trial).toContain('if (!props.canTrial) return;');
    // WS-07：嵌入设置页时卡片内不显示刷新按钮，由页头统一刷新；对外仍暴露 refresh
    expect(trial).toContain('hideRefresh');
    expect(trial).toContain('v-if="!hideRefresh"');
    expect(trial).toContain('defineExpose({ refresh })');
  });
});

describe('技能 / 工具 / MCP 原生清单宿主接线（Q3-1 / Q7-1）', () => {
  const skeleton = read('src/views/smartdock/agent/SettingsAgentCapabilitySkeleton.vue');

  it('三节共用同一套工具栏（搜索/刷新）、列表与加载/失败/空态，并沿用现有接口', () => {
    expect(skeleton).toContain('getAssistantSkillCatalog({ silent: true })');
    expect(skeleton).toContain('getAssistantToolCatalog()');
    expect(skeleton).toContain('listAssistantMcpMembers()');
    expect(skeleton).toContain('normalizeSkillCatalog(payload)');
    expect(skeleton).toContain('placeholder="`搜索${meta.title}…`"');
    expect(skeleton).toContain('class="sk-search"');
    expect(skeleton).toContain('刷新');
    expect(skeleton).toContain('正在读取');
    expect(skeleton).toContain('{{ error }}');
    expect(skeleton).toContain('没有匹配「{{ query.trim() }}」的{{ meta.title }}。');
    // 宿主骨架分发到三个原生列表组件（不再依赖历史上的「小样只读骨架」注释文字）
    expect(skeleton).toContain('<SettingsSkillList');
    expect(skeleton).toContain('<SettingsToolList');
    expect(skeleton).toContain('<SettingsMcpList');
  });

  it('权限判定走现有工具函数而不是手写；能力页头不显示作用域 / 角色徽标', () => {
    expect(skeleton).toContain("import { hasSettingsPerm, isPlatformAdminActor } from './settingsScope'");
    expect(skeleton).toContain("hasSettingsPerm(perms, 'smartdock:assistant:config')");
    expect(skeleton).toContain("hasSettingsPerm(perms, 'smartdock:assistant:skill:edit')");
    expect(skeleton).not.toContain('sk-badge');
    expect(skeleton).not.toContain('scopeBadge');
    // 宿主骨架自己只负责工具栏与三节分发；启停/保存写操作在子列表组件内，不在骨架里直接接写接口
    expect(skeleton).not.toContain('el-switch');
    expect(skeleton).not.toContain('saveAssistantSkill');
    expect(skeleton).not.toContain('updateAssistantSkill');
  });
});
