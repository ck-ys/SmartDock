import { computed, ref } from 'vue';
import { getAssistantSkillCatalog, getAssistantSkillFailures, getAssistantRecentSkills } from '@/api/smartdock/assistant';
import { useOnModuleChange } from '@/composables/useModuleChange';
import { isModuleBlocked, normalizeSkillCatalog } from './availability';

/**
 * 智能体工作台进门页的技能条（平台转向 STEP 3 · Q5 / Q6：技能 chips 不随模块关闭隐藏，标灰给原因，2026-12-15）。
 *
 * - 三路真实取数：/skills（技能库）∪ /skills/recent（你最近用过），每卡标出处；
 * - 模块未开的技能由后端 /assistant/skills 以 available=false + disabledReason 下发（不隐藏），
 *   这里只做归一化，不自己判模块、也不过滤不可用技能——只负责「模块开关后重读」刷新可用性；
 *   不然页面开着不动，别的标签页关了模块，这里的 chips 还是旧的（「关了还在」正是模块闸最忌讳的假象）；
 * - 旧后端缺 available 字段按可用处理（不回归）；
 * - 目录读不出来 ≠ 技能库是空的：loading / failed / 真的没有，三件事三句话。
 */
export interface SkillCatalogRow {
  id: string;
  name: string;
  desc: string;
  /** 展示用一句话摘要（后端下发；缺省空串） */
  summary?: string;
  minRole: 'member' | 'publisher' | 'admin';
  /** 依赖模块都开着=true；false 时卡片标灰并显示 disabledReason */
  available: boolean;
  disabledReason: string;
  moduleKey: string;
}

export interface SkillCandoRow extends SkillCatalogRow {
  source: 'recent' | 'catalog';
  count: number;
}

export function useSkillStrip() {
  const catalog = ref<SkillCatalogRow[]>([]);
  const recent = ref<Array<{ skillId: string; useCount: number }>>([]);
  const loading = ref(true);
  /** 目录没读出来时不能只说「技能库是空的」——那是两件事，说错了会让人去翻数据库 */
  const failed = ref(false);
  /** 技能库里坏掉被跳过的条数（0 = 全部正常，不显示任何提示） */
  const skillFailed = ref(0);
  /** 暂不可用的技能数（整份目录口径；只用于元信息「N 个暂不可用」） */
  const unavailableCount = computed(() => catalog.value.filter((s) => !s.available).length);
  /** 依赖模块没开、暂不可用的技能数（>0 时才显示模块开启引导；运行环境等其他原因不算） */
  const moduleUnavailableCount = computed(() => catalog.value.filter((s) => isModuleBlocked(s)).length);
  /** 连续两次读取交错时（快速连开连关两个模块），只认最后一次发起的那一次的结果 */
  let epoch = 0;

  /** 两路合并：最近用过的排前（技能已下架 / 不可见的丢弃），技能库补足到 4 张 */
  const cando = computed<SkillCandoRow[]>(() => {
    const byId = new Map(catalog.value.map((s) => [s.id, s]));
    const out: SkillCandoRow[] = [];
    const seen = new Set<string>();
    for (const r of recent.value) {
      const hit = byId.get(r.skillId);
      if (hit && !seen.has(hit.id)) {
        seen.add(hit.id);
        out.push({ ...hit, source: 'recent', count: r.useCount });
      }
    }
    for (const s of catalog.value) {
      if (out.length >= 4) break;
      if (!seen.has(s.id)) {
        seen.add(s.id);
        out.push({ ...s, source: 'catalog', count: 0 });
      }
    }
    return out.slice(0, 4);
  });

  /** 空态文案分三种：还在读 / 读失败 / 真的没有 */
  const stripEmptyText = computed(() => {
    if (loading.value) return '正在读取能力…';
    if (failed.value) return '能力清单没读出来——刷新页面再试；还是空的话找管理员看技能库。';
    return '技能库还是空的——管理员上架技能后，这里会自动出现。';
  });

  /** 三路并行；任何一路失败都不抛（目录失败进 failed 态，其余按空 / 0 处理） */
  async function load(): Promise<void> {
    const my = ++epoch;
    const [catRes, recRes, failRes] = await Promise.allSettled([getAssistantSkillCatalog(), getAssistantRecentSkills(), getAssistantSkillFailures()]);
    // 后发先至：这次发起之后又读过一次，丢弃这次的结果，别把新目录盖回旧的
    if (my !== epoch) return;
    catalog.value = catRes.status === 'fulfilled' ? normalizeSkillCatalog((catRes.value as unknown as { data?: unknown })?.data) : [];
    recent.value =
      recRes.status === 'fulfilled' ? ((recRes.value as unknown as { data?: Array<{ skillId: string; useCount: number }> })?.data ?? []) : [];
    failed.value = catRes.status === 'rejected';
    // 这个端点自己挂了不算「技能加载失败」，按 0 处理（目录那边已经有 failed 态兜底）
    skillFailed.value = failRes.status === 'fulfilled' ? Number((failRes.value as unknown as { data?: { failed?: number } })?.data?.failed ?? 0) || 0 : 0;
    loading.value = false;
  }

  /** 模块开关后重读目录；返回取消函数（组件作用域销毁时自动取消） */
  function followModuleChanges(): () => void {
    return useOnModuleChange(() => {
      void load();
    });
  }

  return {
    catalog,
    recent,
    loading,
    failed,
    skillFailed,
    unavailableCount,
    moduleUnavailableCount,
    cando,
    stripEmptyText,
    load,
    followModuleChanges
  };
}
