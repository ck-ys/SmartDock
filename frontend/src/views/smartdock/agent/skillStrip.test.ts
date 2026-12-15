import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createPinia, setActivePinia } from 'pinia';
import type { ModuleKey, ModuleSwitchResult } from '@/api/smartdock/module';
import { getAssistantSkillCatalog, getAssistantSkillFailures, getAssistantRecentSkills } from '@/api/smartdock/assistant';
import { useModuleStore } from '@/store/modules/module';
import { useSkillStrip } from './skillStrip';

/**
 * 工作台技能条（Q5：技能 chips 随模块关闭隐藏，2026-12-14）。
 *
 * 三路取数与合并规则从 index.vue 搬到这里，才测得动：
 * - 两路合并：最近用过的排前（目录里已没有的丢弃），技能库补足到 4 张；
 * - 目录读不出来 ≠ 技能库是空的——三件事三句话；
 * - 模块开关后重读目录：关闭模块的技能由后端 /assistant/skills 过滤，这里只管「变了就重读」。
 */

vi.mock('@/api/smartdock/assistant', () => ({
  getAssistantSkillCatalog: vi.fn(),
  getAssistantRecentSkills: vi.fn(),
  getAssistantSkillFailures: vi.fn()
}));
// node 测试环境没有 window：module store 依赖的接口模块整块替掉，不经过 axios / request.ts
vi.mock('@/api/smartdock/module', () => ({ getModuleCatalog: vi.fn() }));

const skill = (id: string) => ({ id, name: id, desc: `desc-${id}`, minRole: 'member' as const });
const ALL = [skill('weekly-report'), skill('data-analysis'), skill('data-dedupe'), skill('task-triage'), skill('mission-daily')];
const AFTER_ALL_ON: Record<ModuleKey, boolean> = { profile: true, billing: true, risk: true, mission: true, file_security: true };
const result = (after: Partial<Record<ModuleKey, boolean>>): ModuleSwitchResult => ({ after: { ...AFTER_ALL_ON, ...after }, changed: [] });

const catalogMock = vi.mocked(getAssistantSkillCatalog);
const recentMock = vi.mocked(getAssistantRecentSkills);
const failedMock = vi.mocked(getAssistantSkillFailures);

describe('useSkillStrip', () => {
  beforeEach(() => {
    setActivePinia(createPinia());
    catalogMock.mockReset();
    recentMock.mockReset();
    failedMock.mockReset();
    catalogMock.mockResolvedValue({ data: ALL } as never);
    recentMock.mockResolvedValue({ data: [] } as never);
    failedMock.mockResolvedValue({ data: { failed: 0 } } as never);
  });

  it('读完之前是「正在读取」，读完按目录出前 4 张', async () => {
    const strip = useSkillStrip();
    expect(strip.loading.value).toBe(true);
    expect(strip.stripEmptyText.value).toContain('正在读取');
    await strip.load();
    expect(strip.loading.value).toBe(false);
    expect(strip.failed.value).toBe(false);
    expect(strip.cando.value.map((s) => s.id)).toEqual(['weekly-report', 'data-analysis', 'data-dedupe', 'task-triage']);
    // 元信息行「技能库 · N 个技能」数的是整份目录，不是 4 张卡
    expect(strip.catalog.value).toHaveLength(5);
  });

  it('最近用过的排前，目录里已经没有的丢弃，补足到 4 张', async () => {
    recentMock.mockResolvedValue({
      data: [
        { skillId: 'task-triage', useCount: 3 },
        { skillId: 'gone-skill', useCount: 9 }
      ]
    } as never);
    const strip = useSkillStrip();
    await strip.load();
    const ids = strip.cando.value.map((s) => s.id);
    expect(ids).toEqual(['task-triage', 'weekly-report', 'data-analysis', 'data-dedupe']);
    expect(strip.cando.value[0].source).toBe('recent');
  });

  it('目录读不出来 ≠ 技能库是空的：failed 态有自己的那句话', async () => {
    catalogMock.mockRejectedValue(new Error('boom'));
    const strip = useSkillStrip();
    await strip.load();
    expect(strip.failed.value).toBe(true);
    expect(strip.cando.value).toEqual([]);
    expect(strip.stripEmptyText.value).toContain('没读出来');
    expect(strip.stripEmptyText.value).not.toContain('技能库还是空的');
  });

  it('模块开关后自动重读目录（关闭模块的技能由后端过滤）', async () => {
    const strip = useSkillStrip();
    await strip.load();
    expect(catalogMock).toHaveBeenCalledTimes(1);
    expect(strip.cando.value.map((s) => s.id)).toContain('data-analysis');

    strip.followModuleChanges();
    // 关画像后后端不再下发「问数据」
    catalogMock.mockResolvedValue({ data: ALL.filter((s) => s.id !== 'data-analysis') } as never);
    useModuleStore().applyResult(result({ profile: false }));

    await vi.waitFor(() => expect(strip.catalog.value.map((s) => s.id)).not.toContain('data-analysis'));
    expect(catalogMock).toHaveBeenCalledTimes(2);
    expect(strip.cando.value.map((s) => s.id)).not.toContain('data-analysis');
  });

  it('没登记跟随就不会多读（跟随是显式的，不给所有页面白加请求）', async () => {
    const strip = useSkillStrip();
    await strip.load();
    useModuleStore().applyResult(result({ profile: false }));
    await Promise.resolve();
    expect(catalogMock).toHaveBeenCalledTimes(1);
  });

  it('取消跟随后不再重读', async () => {
    const strip = useSkillStrip();
    await strip.load();
    const off = strip.followModuleChanges();
    off();
    useModuleStore().applyResult(result({ profile: false }));
    await Promise.resolve();
    expect(catalogMock).toHaveBeenCalledTimes(1);
  });

  it('快速连开连关：两次读取交错时只认最后一次的结果（旧的慢响应不许盖回去）', async () => {
    // 第一次（旧）慢、带「问数据」；第二次（新）快、不带
    let resolveFirst: (value: unknown) => void = () => {};
    catalogMock.mockImplementationOnce(() => new Promise((resolve) => {
      resolveFirst = resolve;
    }) as never);
    const strip = useSkillStrip();
    const first = strip.load();
    catalogMock.mockResolvedValue({ data: ALL.filter((s) => s.id !== 'data-analysis') } as never);
    await strip.load();
    resolveFirst({ data: ALL });
    await first;
    expect(strip.catalog.value.map((s) => s.id)).not.toContain('data-analysis');
    expect(strip.loading.value).toBe(false);
  });
});
