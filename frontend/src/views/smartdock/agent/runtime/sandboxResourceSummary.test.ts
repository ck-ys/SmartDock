import { describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  fetchSandboxResourceSummary,
  parseSandboxResourceSummary,
  RESOURCE_SUMMARY_UNAVAILABLE
} from './sandboxResourceSummary';
vi.mock('@/api/smartdock/assistant/runtime', () => ({ getSandboxConfig: vi.fn() }));
import { getSandboxConfig } from '@/api/smartdock/assistant/runtime';

const configMock = getSandboxConfig as unknown as ReturnType<typeof vi.fn>;

/**
 * 设置页「沙箱环境」管理员只读资源摘要（大批次 2 · B2-FE-RUNTIME · Q5-1 / Q2-1 / 07 STEP 3）。
 * 纯函数覆盖字段映射与缺字段；接线守卫覆盖「只有管理员调用、只读、不阻塞状态卡与试跑」。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('沙箱资源摘要字段映射（只读）', () => {
  it('按后端 ConfigVo 字段逐字映射 CPU / 内存 / 磁盘上限，不编字段；开发黑话不展示给用户', () => {
    const view = parseSandboxResourceSummary({
      cpu: 2,
      memoryMiB: 1024,
      diskWatchdogMiB: 2048,
      diskSoftLimit: true,
      diskNote: '软上限·非硬配额（Docker 后端可能忽略 resource 限制，issue #2632）',
      appliesToNewSandboxesOnly: true,
      updatedBy: 1,
      updatedAt: 1765970000000
    });
    expect(view.ok).toBe(true);
    expect(view.error).toBe('');
    expect(view.items).toEqual([
      { key: 'cpu', label: 'CPU 核数', value: '2 核' },
      { key: 'memory', label: '内存', value: '1024 MiB' },
      { key: 'disk', label: '磁盘上限', value: '2048 MiB' }
    ]);
    expect(view.diskNote).toBe('以上是软上限：容器环境可能另有更严的限制。');
    expect(view.diskNote).not.toContain('issue');
    expect(view.diskNote).not.toContain('watchdog');
    expect(view.diskNote).not.toContain('非硬配额');
    expect(view.appliesToNewOnly).toBe(true);
  });

  it('后端没给 diskNote 时不硬造说明；给了就统一换成人话', () => {
    expect(parseSandboxResourceSummary({ cpu: 1, memoryMiB: 512, diskWatchdogMiB: 1024 }).diskNote).toBe('');
    expect(
      parseSandboxResourceSummary({ cpu: 1, memoryMiB: 512, diskWatchdogMiB: 1024, diskNote: '软上限·非硬配额' }).diskNote
    ).toBe('以上是软上限：容器环境可能另有更严的限制。');
  });

  it('兼容 data 包装 / config 嵌套 / 数字字符串；缺字段不套默认值', () => {
    expect(parseSandboxResourceSummary({ data: { cpu: '4', memoryMiB: '512', diskWatchdogMiB: '1024' } })).toMatchObject({
      ok: true,
      items: [
        { key: 'cpu', value: '4 核' },
        { key: 'memory', value: '512 MiB' },
        { key: 'disk', value: '1024 MiB' }
      ]
    });
    expect(
      parseSandboxResourceSummary({ data: { config: { cpu: 1, memoryMiB: 512, diskWatchdogMiB: 1024 } } }).ok
    ).toBe(true);

    const missingMemory = parseSandboxResourceSummary({ cpu: 2, diskWatchdogMiB: 2048 });
    expect(missingMemory.ok).toBe(false);
    expect(missingMemory.items).toEqual([]);
    expect(missingMemory.error).toBe('暂时读不到资源参数');
    expect(missingMemory.error).toBe(RESOURCE_SUMMARY_UNAVAILABLE);

    expect(parseSandboxResourceSummary({ cpu: 2, memoryMiB: null, diskWatchdogMiB: 2048 }).ok).toBe(false);
    expect(parseSandboxResourceSummary({ cpu: 2, memoryMiB: 'oops', diskWatchdogMiB: 2048 }).ok).toBe(false);
    expect(parseSandboxResourceSummary(null).ok).toBe(false);
    expect(parseSandboxResourceSummary('nope').ok).toBe(false);
    expect(parseSandboxResourceSummary({}).error).toBe(RESOURCE_SUMMARY_UNAVAILABLE);
  });

  it('接口失败也返回「暂时读不到资源参数」而不是抛错（页面可显示重试）', async () => {
    // 不 mock 浏览器请求；只钉住 helper 的失败兜底与错误文案常量
    expect(typeof fetchSandboxResourceSummary).toBe('function');
    const src = fs.readFileSync(path.join(HERE, 'sandboxResourceSummary.ts'), 'utf8');
    expect(src).toContain('getSandboxConfig');
    expect(src).toContain('catch');
    expect(src).toContain('return emptySummary()');
    expect(src).toContain("RESOURCE_SUMMARY_UNAVAILABLE = '暂时读不到资源参数'");
    expect(src).not.toContain('saveSandboxConfig');
    expect(src).not.toContain('toggleRuntime');
  });

  it('实际调用：成功解析 / 缺核心字段 / 接口 reject 三条路径都收敛为只读摘要或「暂时读不到资源参数」', async () => {
    configMock.mockReset();
    configMock.mockResolvedValueOnce({ cpu: 2, memoryMiB: 1024, diskWatchdogMiB: 2048 });
    const ok = await fetchSandboxResourceSummary();
    expect(ok.ok).toBe(true);
    expect(ok.error).toBe('');
    expect(ok.items.map((i) => i.value)).toEqual(['2 核', '1024 MiB', '2048 MiB']);

    configMock.mockResolvedValueOnce({ cpu: 2 });
    const missing = await fetchSandboxResourceSummary();
    expect(missing.ok).toBe(false);
    expect(missing.error).toBe(RESOURCE_SUMMARY_UNAVAILABLE);
    expect(missing.items).toEqual([]);

    configMock.mockRejectedValueOnce(new Error('network down'));
    const failed = await fetchSandboxResourceSummary();
    expect(failed.ok).toBe(false);
    expect(failed.error).toBe(RESOURCE_SUMMARY_UNAVAILABLE);
    expect(failed.items).toEqual([]);
  });
});

describe('设置页沙箱环境资源摘要接线（Q5-1 / Q7-1）', () => {
  const sandbox = fs.readFileSync(path.join(HERE, 'SettingsSandboxPanel.vue'), 'utf8');

  it('管理员状态卡下有只读资源摘要：加载 / 失败重试 / 字段展示 / 只读说明与后台链接', () => {
    expect(sandbox).toContain("import { fetchSandboxResourceSummary, type SandboxResourceSummaryView } from './sandboxResourceSummary';");
    expect(sandbox).toContain('资源摘要');
    expect(sandbox).toContain('<b>暂时读不到资源参数</b>');
    expect(sandbox).toContain('重试');
    expect(sandbox).toContain('resource.items');
    expect(sandbox).toContain('只读摘要；总开关与资源参数在企业后台配置。');
    expect(sandbox).toContain('去企业后台管理 ↗');
    // WS-07：只读资源卡去掉「保存后」；卡片内刷新按钮全部收敛到设置页页头
    expect(sandbox).not.toContain('保存后只对新建沙箱生效');
    expect(sandbox).toContain('只对新建沙箱生效');
    expect(sandbox).not.toContain('>刷新');
    expect(sandbox).toContain('hide-refresh');
    const idxStatus = sandbox.indexOf('aria-label="沙箱状态"');
    const idxRes = sandbox.indexOf('aria-label="资源摘要"');
    const idxTrial = sandbox.indexOf('aria-label="实时监控与试跑"');
    expect(idxStatus).toBeGreaterThan(-1);
    expect(idxRes).toBeGreaterThan(idxStatus);
    expect(idxTrial).toBeGreaterThan(idxRes);
  });

  it('只有管理员分支调用资源摘要；非管理员不调 getSandboxConfig / 不显示试跑与后台链接', () => {
    const loadStart = sandbox.indexOf('async function loadResourceSummary()');
    expect(loadStart).toBeGreaterThan(-1);
    const loadFn = sandbox.slice(loadStart, sandbox.indexOf('async function loadMemberStatus()', loadStart));
    expect(loadFn).toContain("if (viewer.value !== 'admin') return;");
    expect(loadFn).toContain('fetchSandboxResourceSummary()');

    const byViewer = sandbox.slice(sandbox.indexOf('function loadByViewer()'), sandbox.indexOf('function goBackend()'));
    expect(byViewer).toMatch(/if \(viewer\.value === 'admin'\)[\s\S]*loadResourceSummary\(\)/);
    expect(byViewer).toMatch(/else[\s\S]*loadMemberStatus\(\)/);

    expect(sandbox).toContain('const viewer = computed(() => resolveSandboxViewer(props.runtimeAccess));');
    const statusFnStart = sandbox.indexOf('async function loadAdminStatus()');
    expect(sandbox.slice(statusFnStart, statusFnStart + 120)).toContain("if (viewer.value !== 'admin') return;");
    const memberFnStart = sandbox.indexOf('async function loadMemberStatus()');
    expect(sandbox.slice(memberFnStart, memberFnStart + 120)).toContain("if (viewer.value === 'admin') return;");

    const memberStart = sandbox.indexOf('v-else class="ssp-card"');
    expect(memberStart).toBeGreaterThan(-1);
    const memberBranch = sandbox.slice(memberStart, sandbox.indexOf('</template>', memberStart));
    expect(memberBranch).not.toContain('资源摘要');
    expect(memberBranch).not.toContain('fetchSandboxResourceSummary');
    expect(memberBranch).not.toContain('SandboxTrialPanel');
    expect(memberBranch).not.toContain('goBackend');
    expect(memberBranch).not.toContain('去企业后台管理');
    // 资源摘要只走只读 helper（helper 内才调用 getSandboxConfig）；设置页不得出现写/动作接口
    expect(sandbox).toContain('fetchSandboxResourceSummary');
    expect(sandbox).not.toContain('getSandboxConfig');
    expect(sandbox).not.toContain('saveSandboxConfig');
    expect(sandbox).not.toContain('toggleRuntime');
    expect(sandbox).not.toContain('el-switch');
  });
});
