import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  applyMetricsFailure,
  DEFAULT_SANDBOX_CONFIG,
  diskSourceText,
  formatMetricTime,
  METRICS_POLL_INTERVAL_MS,
  normalizeSandboxConfig,
  normalizeSandboxMetrics,
  parseSandboxMetrics,
  resolveRuntimeDegraded,
  shouldPollMetrics,
  validateSandboxConfig
} from './runtimePanel';

const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('沙箱指标磁盘来源展示（WS-07 回归）', () => {
  it('后端内部词 watchdog 不直接上页面，换成工作区定时采样；其它原值照旧', () => {
    expect(diskSourceText('workspace-watchdog-sample')).toBe('工作区定时采样');
    expect(diskSourceText('')).toBe('');
    expect(diskSourceText('workspace-scan')).toBe('workspace-scan');
  });
});

describe('Q17 沙箱配置字段与校验', () => {
  it('按固定契约解析 config；兼容嵌套 data / 常见别名 / Mi 后缀', () => {
    expect(DEFAULT_SANDBOX_CONFIG).toEqual({ cpu: 1, memoryMiB: 512, diskWatchdogMiB: 1024 });
    expect(normalizeSandboxConfig({ cpu: 2, memoryMiB: 1024, diskWatchdogMiB: 2048 })).toEqual({
      cpu: 2,
      memoryMiB: 1024,
      diskWatchdogMiB: 2048
    });
    expect(normalizeSandboxConfig({ data: { cpu: '4', memoryMiB: 2048, diskWatchdogMiB: 4096 } })).toEqual({
      cpu: 4,
      memoryMiB: 2048,
      diskWatchdogMiB: 4096
    });
    expect(
      normalizeSandboxConfig({ data: { cpuCores: '2', memory: '1Gi', scriptDiskLimitMb: '1536' } })
    ).toEqual({ cpu: 2, memoryMiB: 1024, diskWatchdogMiB: 1536 });
    expect(normalizeSandboxConfig({ data: { config: { cpu: 3, memoryLimitMiB: '768', diskSoftLimitMiB: 1000 } } })).toEqual({
      cpu: 3,
      memoryMiB: 768,
      diskWatchdogMiB: 1000
    });
    expect(normalizeSandboxConfig(null)).toEqual(DEFAULT_SANDBOX_CONFIG);
  });

  it('保存校验：CPU / 内存 / 磁盘软上限出界给中文错误；正常值通过', () => {
    const ok = validateSandboxConfig({ cpu: 2, memoryMiB: 1024, diskWatchdogMiB: 2048 });
    expect(ok.ok).toBe(true);
    expect(ok.errors).toEqual([]);
    expect(ok.value).toEqual({ cpu: 2, memoryMiB: 1024, diskWatchdogMiB: 2048 });

    const zeroCpu = validateSandboxConfig({ cpu: 0, memoryMiB: 1024, diskWatchdogMiB: 2048 });
    expect(zeroCpu.ok).toBe(false);
    expect(zeroCpu.errors.some((e) => e.includes('CPU'))).toBe(true);

    const badMem = validateSandboxConfig({ cpu: 1, memoryMiB: 64, diskWatchdogMiB: 1024 });
    expect(badMem.ok).toBe(false);
    expect(badMem.errors.some((e) => e.includes('内存'))).toBe(true);

    const badDisk = validateSandboxConfig({ cpu: 1, memoryMiB: 512, diskWatchdogMiB: 10 });
    expect(badDisk.ok).toBe(false);
    expect(badDisk.errors.some((e) => e.includes('磁盘'))).toBe(true);

    const floatCpu = validateSandboxConfig({ cpu: 1.5, memoryMiB: 512, diskWatchdogMiB: 1024 });
    expect(floatCpu.ok).toBe(false);
  });

  it('Ki/KiB 换算为 MiB（/1024），Gi/GiB 仍 *1024；配置/指标/校验三条路径同口径', () => {
    expect(normalizeSandboxConfig({ memoryMiB: '2048Ki', diskWatchdogMiB: '1048576KiB' })).toEqual({
      cpu: DEFAULT_SANDBOX_CONFIG.cpu,
      memoryMiB: 2,
      diskWatchdogMiB: 1024
    });
    expect(normalizeSandboxConfig({ memory: '512KiB' }).memoryMiB).toBe(0.5);
    expect(normalizeSandboxConfig({ memory: '1Ki' }).memoryMiB).toBeCloseTo(1 / 1024, 10);
    expect(normalizeSandboxConfig({ memory: '1Gi' }).memoryMiB).toBe(1024);
    expect(normalizeSandboxConfig({ diskWatchdogMiB: '2GiB' }).diskWatchdogMiB).toBe(2048);
    const rows = normalizeSandboxMetrics([
      { sandboxId: 'sbx-k', memoryTotalInMiB: '1024Ki', memoryUsedInMiB: '512KiB', diskUsedMiB: '2048Ki' }
    ]);
    expect(rows[0].memoryTotalInMiB).toBe(1);
    expect(rows[0].memoryUsedInMiB).toBe(0.5);
    expect(rows[0].diskUsedMiB).toBe(2);
    const bad = validateSandboxConfig({ cpu: 1, memoryMiB: '1024Ki', diskWatchdogMiB: '128Mi' });
    expect(bad.ok).toBe(false);
    expect(bad.errors.some((e) => e.includes('内存'))).toBe(true);
  });
});

describe('Q17 实时指标解析与轮询/失败保留', () => {
  it('按固定契约解析 metrics 数组 / items / 单对象；缺字段保留 null，不静默为 0', () => {
    const rows = normalizeSandboxMetrics([
      {
        cpuCount: 1,
        cpuUsedPercentage: 12.5,
        memoryTotalInMiB: 512,
        memoryUsedInMiB: 186,
        timestamp: '2026-12-16T10:24:05+08:00',
        diskUsedMiB: 42,
        diskLimitMiB: 1024,
        diskSource: 'watchdog'
      },
      { cpuCount: 1, cpuUsedPercentage: 3, memoryTotalInMiB: 512, memoryUsedInMiB: 96 }
    ]);
    expect(rows.length).toBe(2);
    expect(rows[0]).toMatchObject({
      cpuCount: 1,
      cpuUsedPercentage: 12.5,
      memoryTotalInMiB: 512,
      memoryUsedInMiB: 186,
      diskUsedMiB: 42,
      diskLimitMiB: 1024,
      diskSource: 'watchdog'
    });
    expect(rows[1].diskUsedMiB).toBeNull();
    expect(rows[1].diskLimitMiB).toBeNull();
    expect(rows[1].diskSource).toBe('');

    expect(normalizeSandboxMetrics({ data: { items: rows.slice(0, 1) } })).toHaveLength(1);
    expect(normalizeSandboxMetrics({ data: { sandboxes: rows } })).toHaveLength(2);
    expect(normalizeSandboxMetrics({ data: rows[0] })).toHaveLength(1);
    expect(normalizeSandboxMetrics({ data: { items: [] } })).toEqual([]);
  });

  it('兼容后端轻微别名（cpuPercent / memoryUsedMiB / diskUsed）且提取 sandboxId', () => {
    const rows = normalizeSandboxMetrics({
      data: [
        {
          sandboxId: 'sbx-1',
          cpuPercent: 7,
          memoryTotalMiB: 512,
          memoryUsedMiB: 128,
          diskUsed: 64,
          diskLimitMb: 1024
        },
        { metrics: { cpuUsedPercentage: 9, memoryTotalInMiB: 512, memoryUsedInMiB: 100 }, sandboxId: 'sbx-2' }
      ]
    });
    expect(rows[0]).toMatchObject({
      sandboxId: 'sbx-1',
      cpuUsedPercentage: 7,
      memoryTotalInMiB: 512,
      memoryUsedInMiB: 128,
      diskUsedMiB: 64,
      diskLimitMiB: 1024
    });
    expect(rows[1]).toMatchObject({ sandboxId: 'sbx-2', cpuUsedPercentage: 9 });
  });

  it('200 错误信封保留顶层 error/configured/available 与单台 error，不静默成「无运行沙箱」', () => {
    const notConfigured = parseSandboxMetrics({
      data: {
        configured: false,
        available: false,
        items: [],
        sandboxes: [],
        sampledAt: 1700000000000,
        error: '未配置沙箱服务（assistant.runtime.sandbox-url / sandbox-api-key），实时指标不可用'
      }
    });
    expect(notConfigured.configured).toBe(false);
    expect(notConfigured.available).toBe(false);
    expect(notConfigured.items).toEqual([]);
    expect(notConfigured.error).toContain('未配置沙箱服务');

    const unavailable = parseSandboxMetrics({ data: { configured: true, available: false, items: [], error: null } });
    expect(unavailable.error).toBeTruthy();

    const perItem = parseSandboxMetrics({
      data: {
        configured: true,
        available: true,
        items: [
          { sandboxId: 'sbx-1', cpuCount: 1, cpuUsedPercentage: 12, error: null },
          { sandboxId: 'sbx-2', error: '采样超时' }
        ],
        error: null
      }
    });
    expect(perItem.error).toBe('');
    expect(perItem.items).toHaveLength(2);
    expect(perItem.items[0].error).toBe('');
    expect(perItem.items[1].error).toBe('采样超时');
    const panel = fs.readFileSync(path.join(HERE, 'SettingsRuntimePanel.vue'), 'utf8');
    expect(panel).toContain('parseSandboxMetrics');
    expect(panel).toContain('m.error');
  });

  it('5 秒轮询常量；页面隐藏或失焦暂停，聚焦可见才轮询', () => {
    expect(METRICS_POLL_INTERVAL_MS).toBe(5000);
    expect(shouldPollMetrics({ hidden: false, focused: true })).toBe(true);
    expect(shouldPollMetrics({ hidden: true, focused: true })).toBe(false);
    expect(shouldPollMetrics({ hidden: false, focused: false })).toBe(false);
  });

  it('失败保留上次值并显示错误，不清零', () => {
    const prev = normalizeSandboxMetrics([
      { cpuCount: 1, cpuUsedPercentage: 12, memoryTotalInMiB: 512, memoryUsedInMiB: 186, timestamp: 1000 }
    ]);
    const next = applyMetricsFailure(prev, new Error('network down'));
    expect(next.items).toEqual(prev);
    expect(next.error).toContain('network down');
    expect(next.items[0].memoryUsedInMiB).toBe(186);
  });

  it('降级态/功能开关：显式 prop 或 VITE_RUNTIME_PANEL_DEGRADED 为真即只读', () => {
    expect(resolveRuntimeDegraded(true, undefined)).toBe(true);
    expect(resolveRuntimeDegraded(false, 'true')).toBe(true);
    expect(resolveRuntimeDegraded(false, '1')).toBe(true);
    expect(resolveRuntimeDegraded(false, 'false')).toBe(false);
    expect(resolveRuntimeDegraded(false, undefined)).toBe(false);
  });

  it('P2-15：VITE_RUNTIME_PANEL_DEGRADED 有环境变量声明/说明，且明确没有后端自动降级判据', () => {
    const envDts = fs.readFileSync(path.join(HERE, '../../../../types/env.d.ts'), 'utf8');
    expect(envDts).toContain('VITE_RUNTIME_PANEL_DEGRADED');
    expect(envDts).toMatch(/降级/);
    const pure = fs.readFileSync(path.join(HERE, 'runtimePanel.ts'), 'utf8');
    expect(pure).toContain('没有后端自动判据');
  });

  it('采样时间可读展示（非法值显示占位而非 Invalid Date）', () => {
    expect(formatMetricTime(1000)).not.toContain('Invalid');
    expect(formatMetricTime('2026-12-16T10:24:05+08:00')).toMatch(/\d{2}:\d{2}:\d{2}/);
    expect(formatMetricTime(null)).toBe('—');
  });

  it('面板源码钉住固定契约、5 秒轮询、隐藏暂停、人话软上限文案与后台链接；刷新收敛到页头一个', () => {
    const src = fs.readFileSync(path.join(HERE, 'SettingsRuntimePanel.vue'), 'utf8');
    expect(src).toContain("getSandboxConfig");
    expect(src).toContain("saveSandboxConfig");
    expect(src).toContain("getSandboxMetrics");
    expect(src).toContain('以上是软上限');
    expect(src).not.toContain('软上限 · 非硬配额');
    expect(src).not.toContain('非硬配额');
    expect(src).not.toContain('watchdog 软上限');
    expect(src).not.toContain('issue #2632');
    expect(src).toContain('只对新建沙箱生效');
    expect(src).not.toContain('保存后只对新建沙箱生效');
    expect(src).not.toContain('手动刷新');
    expect(src).toContain('function refreshAll');
    expect(src).toContain('@click="refreshAll"');
    expect(src).toContain('visibilitychange');
    expect(src).toContain('shouldPollMetrics');
    expect(src).toContain('RUNTIME_BACKEND_PATH');
    expect(src).toContain('RUNTIME_LOG_PATH');
    expect(src).toContain('无运行沙箱');
    expect(src).toContain('applyMetricsFailure');
    const pure = fs.readFileSync(path.join(HERE, 'runtimePanel.ts'), 'utf8');
    expect(pure).toContain("RUNTIME_BACKEND_PATH = '/ai/assistant-admin?tab=runtime'");
    expect(pure).toContain("RUNTIME_LOG_PATH = '/ai/assistant-audit'");
  });

  it('WS-07 资源参数块（企业后台复用）同步去掉 watchdog / 非硬配额 / 保存后只对新建', () => {
    const form = fs.readFileSync(path.join(HERE, 'SandboxResourceForm.vue'), 'utf8');
    expect(form).toContain('磁盘上限（MiB）');
    expect(form).toContain('aria-label="磁盘上限 MiB"');
    expect(form).not.toContain('watchdog 软上限');
    expect(form).not.toContain('非硬配额');
    expect(form).toContain('以上是软上限');
    expect(form).toContain('只对新建沙箱生效');
    expect(form).not.toContain('保存后只对新建沙箱生效');
  });

  it('API 模块钉住固定后端契约路径与请求方法', () => {
    const api = fs.readFileSync(
      path.join(HERE, '../../../../api/smartdock/assistant/runtime.ts'),
      'utf8'
    );
    expect(api).toContain("url: '/assistant/runtime/sandbox/config'");
    expect(api).toContain("url: '/assistant/runtime/sandbox/metrics'");
    expect(api).toContain('export function getSandboxConfig');
    expect(api).toContain('export function saveSandboxConfig');
    expect(api).toContain('export function getSandboxMetrics');
  });
});

describe('Q17 设置壳环境与运行面板初始化并发（watch(access) × onMounted）', () => {
  it('两个入口共用同一在途初始化 Promise（single-flight），避免并发重复请求', () => {
    const src = fs.readFileSync(path.join(HERE, 'SettingsRuntimePanel.vue'), 'utf8');
    expect(src).toContain('let initPromise: Promise<void> | null = null;');
    const initFn = src.slice(src.indexOf('function initPanel('), src.indexOf('watch(\n  () => props.scopeEpoch'));
    expect(initFn).toContain('if (initPromise) return initPromise;');
    expect(initFn).toContain('initPromise = runInitPanel().finally(() => {');
    expect(initFn).toContain('initPromise = null;');
    expect(src).toMatch(/watch\(access, \(next\) => \{[\s\S]{0,300}void initPanel\(\);/);
    expect(src).toMatch(/onMounted\(\(\) => \{[\s\S]{0,300}void initPanel\(\);/);
  });
});
