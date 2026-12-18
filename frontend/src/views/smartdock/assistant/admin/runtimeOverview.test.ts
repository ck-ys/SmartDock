import { describe, expect, it } from 'vitest';
import { buildRuntimeOverview, groupHardeningChecklist, resolveRuntimeSubTab } from './runtimeOverview';
import type { RuntimeVo } from '@/api/smartdock/assistant/runtime';

/**
 * 运行与存储页重做（Q4-1 / Q6-1）：健康概览一句话 + 通过/未过/已知限制分离；
 * 加固清单分三组：已通过 / 未过·已知限制（sandbox-net / sandbox-readonly）/ 待处理。
 */
const hardening = [
  { key: 'sandbox-net', label: '小房间不联网', ok: false, detail: '多出 eth0', measured: true },
  { key: 'sandbox-readonly', label: '根目录只读', ok: false, detail: '根目录可写', measured: true },
  { key: 'sandbox-uid', label: '非 root', ok: true, detail: 'uid=1000', measured: true },
  { key: 'sandbox-memory', label: '内存上限', ok: true, detail: '512MiB', measured: true },
  { key: 'sandbox-future', label: '新出现的问题', ok: false, detail: '未配置白名单', measured: true }
];

describe('加固清单三组（Q6-1）', () => {
  it('已通过 / 未过·已知限制 / 待处理；两条已知限制如实标未过但单独成组', () => {
    const groups = groupHardeningChecklist(hardening);
    expect(groups.map((g) => g.key)).toEqual(['passed', 'known', 'pending']);
    expect(groups.map((g) => g.label)).toEqual(['已通过', '未过·已知限制', '待处理']);
    expect(groups[0].rows.map((r) => r.key)).toEqual(['sandbox-uid', 'sandbox-memory']);
    expect(groups[1].rows.map((r) => r.key)).toEqual(['sandbox-net', 'sandbox-readonly']);
    expect(groups[2].rows.map((r) => r.key)).toEqual(['sandbox-future']);
    // 已知限制用中性语气，说明写清不影响运行
    expect(groups[1].tone).toBe('muted');
    expect(groups[1].note).toContain('不影响运行');
    expect(groups[2].tone).toBe('bad');
    // 未过项一条都不隐藏
    expect(groups.flatMap((g) => g.rows).length).toBe(hardening.length);
  });

  it('只有 key 完全匹配且 ok=false 才进已知限制；这两条 ok=true 时回到已通过', () => {
    const groups = groupHardeningChecklist([
      { key: 'sandbox-net', label: '小房间不联网', ok: true, detail: '已断网', measured: true },
      { key: 'sandbox-readonly', label: '根目录只读', ok: true, detail: '只读', measured: true },
      { key: 'sandbox-other', label: '其他', ok: false, detail: '待修', measured: true }
    ]);
    expect(groups[1].rows).toHaveLength(0);
    expect(groups[0].rows.map((r) => r.key)).toEqual(['sandbox-net', 'sandbox-readonly']);
    expect(groups[2].rows.map((r) => r.key)).toEqual(['sandbox-other']);
  });

  it('空 / null 也返回三组空行，页面可稳定渲染分组标题', () => {
    expect(groupHardeningChecklist(null).map((g) => g.rows.length)).toEqual([0, 0, 0]);
    expect(groupHardeningChecklist([]).map((g) => g.rows.length)).toEqual([0, 0, 0]);
  });
});

describe('顶部健康概览（Q4-1）', () => {
  const readyRt = (over: Partial<RuntimeVo> = {}): RuntimeVo =>
    ({
      enabled: true,
      ready: true,
      status: 'READY',
      statusText: '运行正常',
      lastCheckAt: 1765970000000,
      runId: 'run-1',
      steps: [],
      hint: null,
      hintKind: null,
      hintLines: null,
      installs: [],
      docsHint: '',
      hardening,
      ...over
    }) as RuntimeVo;

  it('可用 / 未开启 / 异常 / 读取失败一句话 + 最近检测时间 + 通过未过与已知限制分离', () => {
    const ok = buildRuntimeOverview(readyRt(), {});
    expect(ok.headline).toBe('可用');
    expect(ok.tone).toBe('ok');
    expect(ok.lastCheckText).toMatch(/\d{4}-\d{2}-\d{2} \d{2}:\d{2}/);
    expect(ok.passedCount).toBe(2);
    expect(ok.knownCount).toBe(2);
    expect(ok.pendingCount).toBe(1);
    expect(ok.countsText).toContain('已通过 2');
    expect(ok.countsText).toContain('已知限制 2');
    expect(ok.countsText).toContain('待处理 1');

    const disabled = buildRuntimeOverview(readyRt({ enabled: false, ready: false, statusText: '未开启' }), {});
    expect(disabled.headline).toBe('未开启');
    expect(disabled.tone).toBe('muted');

    const abnormal = buildRuntimeOverview(readyRt({ ready: false, statusText: '探针失败' }), {});
    expect(abnormal.headline).toBe('异常');
    expect(abnormal.tone).toBe('bad');
    expect(abnormal.summary).toContain('探针失败');

    const loading = buildRuntimeOverview(null, { loading: true });
    expect(loading.headline).toBe('正在检测');
    expect(loading.lastCheckText).toBe('尚未检测');

    const failed = buildRuntimeOverview(null, { error: true });
    expect(failed.headline).toBe('读取失败');
    expect(failed.tone).toBe('bad');

    const never = buildRuntimeOverview(null, {});
    expect(never.headline).toBe('还没检测过');
  });

  it('没有加固数据时不编数字', () => {
    const ov = buildRuntimeOverview(readyRt({ hardening: [] }), {});
    expect(ov.countsText).toContain('还没有加固检测数据');
    expect(ov.passedCount).toBe(0);
    expect(ov.knownCount).toBe(0);
    expect(ov.pendingCount).toBe(0);
  });
});

describe('加固清单与没测（measured===false 不冒充通过或失败）', () => {
  it('没测的项不冒充通过或失败：归待处理但单独标没测，不计入已通过 / 未过 / 待处理', () => {
    const rows = [
      { key: 'sandbox-net', label: '小房间不联网', ok: false, detail: '没量：运行环境没打开', measured: false },
      { key: 'sandbox-uid', label: '非 root', ok: true, detail: '没量', measured: false },
      { key: 'sandbox-memory', label: '内存上限', ok: true, detail: '512MiB', measured: true },
      { key: 'sandbox-other', label: '新问题', ok: false, detail: '坏', measured: true }
    ];
    const groups = groupHardeningChecklist(rows);
    expect(groups.map((g) => g.key)).toEqual(['passed', 'known', 'pending']);
    expect(groups[0].rows.map((r) => r.key)).toEqual(['sandbox-memory']);
    expect(groups[1].rows).toHaveLength(0);
    expect(groups[2].rows.map((r) => r.key)).toEqual(['sandbox-net', 'sandbox-uid', 'sandbox-other']);
    expect(groups[2].unmeasuredCount).toBe(2);

    const ov = buildRuntimeOverview({ hardening: rows } as RuntimeVo, {});
    expect(ov.passedCount).toBe(1);
    expect(ov.knownCount).toBe(0);
    expect(ov.pendingCount).toBe(1);
    expect(ov.unmeasuredCount).toBe(2);
    expect(ov.totalCount).toBe(4);
    expect(ov.countsText).toContain('已通过 1');
    expect(ov.countsText).toContain('未过 1');
    expect(ov.countsText).toContain('待处理 1');
    expect(ov.countsText).toContain('没测 2');
    expect(ov.countsText).not.toContain('已知限制');
  });

  it('旧后端没下发 measured 时按 ok 分组，不落进没测', () => {
    const ov = buildRuntimeOverview(
      {
        hardening: [
          { key: 'a', label: 'A', ok: true, detail: '' },
          { key: 'b', label: 'B', ok: false, detail: '' }
        ]
      } as RuntimeVo,
      {}
    );
    expect(ov.passedCount).toBe(1);
    expect(ov.pendingCount).toBe(1);
    expect(ov.unmeasuredCount).toBe(0);
    expect(ov.countsText).not.toContain('没测');
  });
});

describe('页签与旧链接兼容（Q4-1）', () => {
  it('旧 ?tab=files 落 storage；#adm-storage 落 storage；默认 runtime', () => {
    expect(resolveRuntimeSubTab({ section: 'storage' })).toBe('storage');
    expect(resolveRuntimeSubTab({ hash: '#adm-storage' })).toBe('storage');
    expect(resolveRuntimeSubTab({ query: { sub: 'storage' } })).toBe('storage');
    expect(resolveRuntimeSubTab({})).toBe('runtime');
    expect(resolveRuntimeSubTab({ query: { sub: 'runtime' } })).toBe('runtime');
  });
});
