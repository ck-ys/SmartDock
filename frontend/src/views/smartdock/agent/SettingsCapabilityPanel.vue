<template>
  <div class="cap-panel" :data-set-row="anchorId">
    <!-- 技能：可编辑复用 SkillLibrary；成员看只读目录（平台能力可见，改找管理员）；专家包页签成员只读也可见 -->
    <template v-if="section === 'skills'">
      <div class="cap-skill-tabs" role="tablist" aria-label="技能">
        <button
          type="button"
          role="tab"
          class="cap-skill-tab"
          :class="{ 'is-on': skillTab === 'library' }"
          :style="tabStyle(skillTab === 'library')"
          :aria-selected="skillTab === 'library' ? 'true' : 'false'"
          @click="skillTab = 'library'"
        >
          {{ libraryTabText }}
        </button>
        <button
          type="button"
          role="tab"
          class="cap-skill-tab"
          :class="{ 'is-on': skillTab === 'package' }"
          :style="tabStyle(skillTab === 'package')"
          :aria-selected="skillTab === 'package' ? 'true' : 'false'"
          @click="skillTab = 'package'"
        >
          {{ packageTabText }}
        </button>
      </div>
      <template v-if="skillTab === 'library'">
        <SkillLibrary v-if="editableSkills" ref="skillLib" :key="`skills:${scope}:${scopeEpoch}`" :workspace-mode="true" :draft-key="draftKey" @count="onSkillCount" />
        <section v-else class="cap-card" aria-label="技能">
        <header class="cap-head">
          <h2>技能</h2>
          <span class="cap-badge">只读</span>
        </header>
        <p class="cap-desc">助手按需取用的操作手册；个人与团队·公司作用域下平台内置能力全开，租户「停用 / 仅管理员」仍是硬底线。</p>
        <div v-if="skillsLoading" class="cap-state">正在读取技能目录…</div>
        <div v-else-if="skillsError" class="cap-state cap-error" role="alert">
          <b>技能目录没读出来</b>
          <p>{{ skillsError }}</p>
          <el-button size="small" @click="loadReadSkills">重试</el-button>
        </div>
        <div v-else-if="!skills.length" class="cap-state">
          {{ scope === 'company' ? '公司还没有共享的能力，请联系管理员' : '还没有可用的技能' }}
        </div>
        <ul v-else class="cap-list">
          <li v-for="s in skills" :key="s.id" class="cap-row" :class="{ 'is-selected': readSkillId === s.id }">
            <button
              type="button"
              class="cap-row-btn"
              :aria-pressed="readSkillId === s.id ? 'true' : 'false'"
              @click="openReadSkill(s.id)"
            >
              <div class="cap-row-main">
                <b>{{ s.name }}</b>
                <code>{{ s.id }}</code>
                <span v-if="!s.available" class="cap-tag cap-tag-warn">暂不可用 · {{ s.disabledReason }}</span>
                <span v-else class="cap-tag">可用</span>
                <p>{{ s.summary || s.desc || '暂无说明' }}</p>
              </div>
            </button>
          </li>
        </ul>
        <article v-if="readSkill" class="cap-detail" :data-skill-id="readSkill.id">
          <header class="cap-head">
            <b class="cap-detail-name">{{ readSkill.name }}</b>
            <code>{{ readSkill.id }}</code>
            <span v-if="!readSkill.available" class="cap-tag cap-tag-warn">暂不可用 · {{ readSkill.disabledReason }}</span>
            <span v-else class="cap-tag">可用</span>
          </header>
          <p class="cap-desc">{{ readSkill.summary || readSkill.desc || '暂无说明' }}</p>
          <pre v-if="readSkill.body" class="cap-body">{{ readSkill.body }}</pre>
          <p v-else class="cap-state">这个技能还没写正文。</p>
        </article>
      </section>
      </template>
      <div v-show="skillTab === 'package'" class="cap-card">
        <ExpertPackagePanel :key="`expert-package:${scope}:${scopeEpoch}`" :can-manage="canEditSkills" @switch-to-skills="skillTab = 'library'" @count="packageCount = $event" />
      </div>
    </template>

    <!-- 工具：只读清单，按作用域刷新；不重新实现权限与租户开关 -->
    <section v-else-if="section === 'tools'" class="cap-card" aria-label="工具">
      <header class="cap-head">
        <h2>工具</h2>
        <span class="cap-badge">{{ scopeLabel }}</span>
      </header>
      <p class="cap-desc">
        每一轮助手能拿到的工具与权限。个人 / 团队·公司作用域下平台内置能力全开，但租户停用 / 仅管理员与业务菜单权限仍生效。
      </p>
      <div v-if="toolsLoading" class="cap-state">正在读取工具清单…</div>
      <div v-else-if="toolsError" class="cap-state cap-error" role="alert">
        <b>工具清单没读出来</b>
        <p>{{ toolsError }}</p>
        <el-button size="small" @click="loadTools">重试</el-button>
      </div>
      <div v-else-if="!tools.length" class="cap-state">
        {{ scope === 'company' ? '公司还没有共享的能力，请联系管理员' : '当前作用域暂无可用工具' }}
      </div>
      <ul v-else class="cap-list">
        <li v-for="t in tools" :key="t.key" class="cap-row">
          <div class="cap-row-main">
            <b>{{ t.displayName }}</b>
            <code>{{ t.key }}</code>
            <span class="cap-tag" :class="toolClass(t.status)">{{ t.statusText }}</span>
            <p>{{ t.userDesc || '暂无说明' }} · {{ t.whoCanUse }}</p>
          </div>
        </li>
      </ul>
    </section>

    <!-- MCP：复用现有 MCP 面板（自带管理员/成员视角），按作用域重挂载重新取数 -->
    <McpPanel v-else-if="section === 'mcp'" :key="`mcp:${scope}:${scopeEpoch}`" />

    <!-- 审计：仅 canAudit 显示具体数据 -->
    <section v-else-if="section === 'audit'" class="cap-card" aria-label="审计">
      <header class="cap-head">
        <h2>审计</h2>
        <span class="cap-badge">{{ scopeLabel }}</span>
      </header>
      <div v-if="!canAudit" class="cap-state">当前账号没有审计查看权限；需要查看请联系管理员。</div>
      <template v-else>
        <p class="cap-desc">写操作审计与外部服务调用日志；只读展示最近记录，完整筛选与导出在企业后台审计页。</p>
        <div v-if="auditLoading" class="cap-state">正在读取审计记录…</div>
        <div v-else-if="auditError" class="cap-state cap-error" role="alert">
          <b>审计记录没读出来</b>
          <p>{{ auditError }}</p>
          <el-button size="small" @click="loadAudit">重试</el-button>
        </div>
        <template v-else>
          <div class="cap-sub">
            <h3>写操作审计</h3>
            <p v-if="!actionRows.length" class="cap-state">暂无写操作审计记录</p>
            <ul v-else class="cap-list">
              <li v-for="r in actionRows" :key="String(r.id)" class="cap-row">
                <div class="cap-row-main">
                  <b>{{ r.toolName || '未知工具' }}</b>
                  <span class="cap-tag">{{ r.status || '—' }}</span>
                  <span class="cap-meta">{{ r.userName || '—' }} · {{ r.createTime || '—' }}</span>
                  <p>{{ r.resultSummary || '无结果摘要' }}</p>
                </div>
              </li>
            </ul>
          </div>
          <div class="cap-sub">
            <h3>外部服务调用日志</h3>
            <p v-if="!callRows.length" class="cap-state">暂无外部服务调用记录</p>
            <ul v-else class="cap-list">
              <li v-for="r in callRows" :key="String(r.id)" class="cap-row">
                <div class="cap-row-main">
                  <b>{{ r.serverName }}{{ r.toolName ? ' · ' + r.toolName : '' }}</b>
                  <span class="cap-tag">{{ r.status || '—' }}</span>
                  <span class="cap-meta">{{ r.action }} · {{ r.createTime || '—' }}</span>
                  <p v-if="r.errorMsg">{{ r.errorMsg }}</p>
                </div>
              </li>
            </ul>
          </div>
        </template>
      </template>
    </section>
  </div>
</template>

<script setup lang="ts">
/**
 * 设置壳内嵌能力分节（Q4-1）：技能 / 工具 / MCP / 审计留在 /agent/settings，不离开设置壳。
 * - 技能可编辑者复用 SkillLibrary.vue（传入 workspaceMode 并按宿主需要询问未保存改动）；MCP 复用 McpPanel.vue（不改它们，用 key 随作用域重挂载重新取数）
 * - 工具 / 审计 / 只读技能在设置壳内按作用域重新加载，带加载 / 失败 / 空态与 epoch 迟到丢弃
 * - 请求头 X-Active-Scope / X-Active-Tenant 由 request.ts 全局带；后端按 activeScope 返回
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { useUserStore } from '@/store/modules/user';
import SkillLibrary from '@/views/smartdock/assistant/caps/SkillLibrary.vue';
import ExpertPackagePanel from './expertPackage/ExpertPackagePanel.vue';
import McpPanel from './mcp/McpPanel.vue';
import {
  getAssistantSkillCatalog,
  getAssistantSkillDetailView,
  getAssistantToolCatalog,
  pageAssistantActionAudit,
  pageAssistantMcpCallLog,
  type AssistantActionAuditRow,
  type AssistantMcpCallLog,
  type AssistantToolRow
} from '@/api/smartdock/assistant';
import { normalizeSkillCatalog, normalizeSkillDetail, type NormalizedSkillCatalogItem } from './availability';
import {
  currentScopeEpoch,
  isScopeEpochCurrent,
  registerInflight,
  type ScopeKey
} from '@/utils/scopeContext';

const props = defineProps<{
  section: 'skills' | 'tools' | 'mcp' | 'audit';
  scope: ScopeKey;
  scopeEpoch: number;
  /** 技能编辑器没保存的编辑按它暂存/取回（skills:<tenantId>:<userId>:<scope>）：key 随作用域变会重挂载，不暂存就静默丢 */
  draftKey?: string;
}>();

/** 嵌入的 SkillLibrary 实例。设置壳内切分节 / 切作用域不弹窗，靠 draftKey 暂存取回；confirmLeave 留给需要「离开前问一句」的宿主 */
const skillLib = ref<{ confirmLeave?: () => Promise<boolean> } | null>(null);
async function confirmLeave(): Promise<boolean> {
  if (!skillLib.value?.confirmLeave) return true;
  return (await skillLib.value?.confirmLeave()) !== false;
}
defineExpose({ confirmLeave });

const userStore = useUserStore();
const route = useRoute();
const perms = computed(() => userStore.permissions);
const isSuper = computed(() => perms.value.includes('*:*:*'));
const can = (p: string) => isSuper.value || perms.value.includes(p);
const canConfig = computed(() => can('smartdock:assistant:config'));
const canEditSkills = computed(() => can('smartdock:assistant:skill:edit'));
const editableSkills = computed(() => canConfig.value && canEditSkills.value);
const canAudit = computed(() => can('smartdock:assistant:audit:query'));
const scopeLabel = computed(() => {
  if (props.scope === 'personal') return '个人';
  if (props.scope === 'company') return '团队·公司';
  return '租户';
});
const anchorId = computed(() => `cap-${props.section}`);
const skillCount = ref(0);
const skillCountKnown = ref(false);
function onSkillCount(n: number): void {
  skillCount.value = n;
  skillCountKnown.value = true;
}
/** 专家包已安装个数（由面板加载后回传；未加载 / 失败 = null，页签不显示数字） */
const packageCount = ref<number | null>(null);
/** 技能分节两个页签：技能库 / 专家包（成员只读也可见专家包；不新增导航项 / 路由 / 菜单） */
const skillTab = ref<'library' | 'package'>('library');
const skills = ref<NormalizedSkillCatalogItem[]>([]);
const readSkillId = ref('');
const readSkill = ref<ReturnType<typeof normalizeSkillDetail>>(null);
const skillsLoading = ref(false);
const skillsError = ref('');
/** 技能库页签计数：可编辑走 SkillLibrary 回传；只读走目录行数（未读出 / 失败不显示数字） */
const libraryTabText = computed(() => {
  if (editableSkills.value) return skillCountKnown.value ? `技能库 ${skillCount.value}` : '技能库';
  if (skillsLoading.value || skillsError.value) return '技能库';
  return `技能库 ${skills.value.length}`;
});
const packageTabText = computed(() =>
  packageCount.value === null ? '专家包' : `专家包 ${packageCount.value}`
);
/** 页签选中态（加粗 + 2px 主色下划线；未选中常规灰字无底色）——内联关键值便于单测拿到计算样式 */
function tabStyle(on: boolean): Record<string, string> {
  return {
    fontWeight: on ? '700' : '400',
    borderBottomWidth: '2px',
    borderBottomStyle: 'solid',
    borderBottomColor: on ? 'var(--el-color-primary)' : 'transparent',
    color: on ? 'var(--app-text)' : 'var(--app-muted)',
    background: 'transparent'
  };
}
const tools = ref<AssistantToolRow[]>([]);
const toolsLoading = ref(false);
const toolsError = ref('');
const actionRows = ref<AssistantActionAuditRow[]>([]);
const callRows = ref<AssistantMcpCallLog[]>([]);
const auditLoading = ref(false);
const auditError = ref('');

let seq = 0;
let alive = true;
const activeTracks = new Set<() => void>();

function beginTrack() {
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const cancel = () => {
    cancelled = true;
  };
  const unregister = registerInflight(props.scope, { cancel });
  activeTracks.add(cancel);
  return {
    isCancelled: () => !alive || cancelled || !isScopeEpochCurrent(epoch),
    done: () => {
      activeTracks.delete(cancel);
      unregister();
    }
  };
}

function toolClass(status: AssistantToolRow['status']): string {
  if (status === 'ready') return 'is-ok';
  if (status === 'waiting' || status === 'admin') return 'is-warn';
  return 'is-off';
}

function deepSkillId(): string {
  const v = route.query.skill;
  return typeof v === 'string' ? v.trim() : '';
}

let skillDetailSeq = 0;
async function openReadSkill(id: string) {
  const target = String(id ?? '').trim();
  if (!target) return;
  const my = ++skillDetailSeq;
  const track = beginTrack();
  readSkillId.value = target;
  readSkill.value = null;
  try {
    const res = (await getAssistantSkillDetailView(target)) as unknown as { data?: unknown };
    if (track.isCancelled() || my !== skillDetailSeq || readSkillId.value !== target) return;
    readSkill.value = normalizeSkillDetail(res?.data ?? res);
  } catch {
    if (track.isCancelled() || my !== skillDetailSeq || readSkillId.value !== target) return;
    readSkill.value = null;
  } finally {
    track.done();
  }
}

async function loadReadSkills() {
  const my = ++seq;
  const track = beginTrack();
  skillsLoading.value = true;
  skillsError.value = '';
  try {
    const res = (await getAssistantSkillCatalog({ silent: true })) as unknown as { data?: unknown };
    if (track.isCancelled() || my !== seq) return;
    const payload = res?.data ?? res;
    skills.value = normalizeSkillCatalog(payload);
    // 深链 ?skill=id 优先（工作台标灰卡点过来要看那条的原因）；否则默认选中第一条
    const prefer = deepSkillId();
    if (prefer && skills.value.some((s) => s.id === prefer)) {
      void openReadSkill(prefer);
    } else if (!readSkillId.value && skills.value.length) {
      void openReadSkill(skills.value[0].id);
    }
  } catch (e: any) {
    if (track.isCancelled() || my !== seq) return;
    skills.value = [];
    readSkillId.value = '';
    readSkill.value = null;
    skillsError.value = String(e?.message || '技能目录读取失败');
  } finally {
    if (my === seq && !track.isCancelled()) skillsLoading.value = false;
    track.done();
  }
}

async function loadTools() {
  const my = ++seq;
  const track = beginTrack();
  toolsLoading.value = true;
  toolsError.value = '';
  try {
    const res = (await getAssistantToolCatalog()) as unknown as { data?: AssistantToolRow[] };
    if (track.isCancelled() || my !== seq) return;
    tools.value = Array.isArray(res?.data) ? res.data : Array.isArray(res as unknown) ? (res as unknown as AssistantToolRow[]) : [];
  } catch (e: any) {
    if (track.isCancelled() || my !== seq) return;
    tools.value = [];
    toolsError.value = String(e?.message || '工具清单读取失败');
  } finally {
    if (my === seq && !track.isCancelled()) toolsLoading.value = false;
    track.done();
  }
}

async function loadAudit() {
  if (!canAudit.value) return;
  const my = ++seq;
  const track = beginTrack();
  auditLoading.value = true;
  auditError.value = '';
  try {
    const [aRes, cRes] = await Promise.allSettled([
      pageAssistantActionAudit({ pageNum: 1, pageSize: 20 }),
      pageAssistantMcpCallLog({ realOnly: true, pageNum: 1, pageSize: 20 })
    ]);
    if (track.isCancelled() || my !== seq) return;
    const errors: string[] = [];
    if (aRes.status === 'fulfilled') {
      const raw = aRes.value as unknown as {
        rows?: AssistantActionAuditRow[];
        data?: { rows?: AssistantActionAuditRow[] };
      };
      actionRows.value = raw?.rows ?? raw?.data?.rows ?? [];
    } else {
      actionRows.value = [];
      errors.push('写操作审计');
    }
    if (cRes.status === 'fulfilled') {
      const raw = cRes.value as unknown as {
        rows?: AssistantMcpCallLog[];
        data?: { rows?: AssistantMcpCallLog[] };
      };
      callRows.value = raw?.rows ?? raw?.data?.rows ?? [];
    } else {
      callRows.value = [];
      errors.push('外部服务调用日志');
    }
    auditError.value = errors.length ? `${errors.join('、')}读取失败` : '';
  } catch (e: any) {
    if (track.isCancelled() || my !== seq) return;
    auditError.value = String(e?.message || '审计记录读取失败');
  } finally {
    if (my === seq && !track.isCancelled()) auditLoading.value = false;
    track.done();
  }
}

function loadBySection() {
  if (props.section === 'skills' && !editableSkills.value) void loadReadSkills();
  else if (props.section === 'tools') void loadTools();
  else if (props.section === 'audit') void loadAudit();
}

onMounted(loadBySection);
onBeforeUnmount(() => {
  alive = false;
  for (const cancel of activeTracks) cancel();
  activeTracks.clear();
});
watch(
  () => [props.section, props.scope, props.scopeEpoch] as const,
  () => {
    seq += 1;
    skillDetailSeq += 1;
    // 切作用域/分节先清空上一作用域数据与错误，避免旧列表闪留
    skills.value = [];
    readSkillId.value = '';
    readSkill.value = null;
    tools.value = [];
    actionRows.value = [];
    callRows.value = [];
    skillsError.value = '';
    toolsError.value = '';
    auditError.value = '';
    skillsLoading.value = false;
    toolsLoading.value = false;
    auditLoading.value = false;
    skillTab.value = 'library';
    packageCount.value = null;
    skillCountKnown.value = false;
    loadBySection();
  }
);
watch(
  () => route.query.skill,
  (v) => {
    const id = typeof v === 'string' ? v.trim() : '';
    if (!id || props.section !== 'skills' || editableSkills.value) return;
    if (skills.value.some((s) => s.id === id)) void openReadSkill(id);
  }
);
</script>

<style scoped lang="scss">
.cap-panel {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
  min-height: 0;
  overflow: auto;
}
.cap-skill-tabs {
  display: flex;
  flex-wrap: nowrap;
  flex: none;
  gap: 16px;
  min-width: 0;
  padding: 12px 16px 0;
}
.cap-skill-tab {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 32px;
  padding: 0;
  border: 0;
  border-bottom: 2px solid transparent;
  border-radius: var(--dcs-radius-xs);
  background: transparent;
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  font-family: inherit;
  font-weight: 400;
  line-height: 1.2;
  white-space: nowrap;
  cursor: pointer;

  &.is-on {
    border-bottom-color: var(--el-color-primary);
    color: var(--app-text);
    font-weight: 600;
  }
}
.cap-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 16px;
  color: var(--app-text);
  font-size: 13px;
}
.cap-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;

  h2 {
    margin: 0;
    font-size: 20px;
    font-weight: 600;
    color: var(--app-text);
  }
}
.cap-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: 12px;
  white-space: nowrap;
}
.cap-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.cap-state {
  margin: 0;
  padding: 12px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.cap-error {
  border-color: var(--el-color-danger);
  color: var(--app-text);
}
.cap-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.cap-row {
  padding: 10px;
  border: 1px solid var(--app-rule);
  border-radius: 8px;
  background: var(--app-ground);
  min-width: 0;

  &.is-selected {
    border-color: var(--el-color-primary);
  }
}
.cap-row-btn {
  display: block;
  width: 100%;
  padding: 0;
  border: 0;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
.cap-detail {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 12px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-ground);
}
.cap-detail-name {
  color: var(--app-text);
  font-size: 15px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.cap-body {
  margin: 0;
  color: var(--app-muted);
  font-size: 12px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.cap-row-main {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  min-width: 0;

  b {
    font-size: 13px;
    font-weight: 600;
    color: var(--app-text);
    overflow-wrap: anywhere;
  }
  code {
    color: var(--app-muted);
    font-size: 12px;
    overflow-wrap: anywhere;
  }
  p {
    flex-basis: 100%;
    margin: 2px 0 0;
    color: var(--app-muted);
    font-size: 12px;
    overflow-wrap: anywhere;
  }
}
.cap-tag {
  display: inline-flex;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: 4px;
  color: var(--app-muted);
  font-size: 12px;
  white-space: nowrap;

  &.is-ok {
    border-color: var(--el-color-success);
    color: var(--el-color-success);
  }
  &.is-warn,
  &.cap-tag-warn {
    border-color: var(--el-color-warning);
    color: var(--el-color-warning);
  }
  &.is-off {
    color: var(--app-faint);
  }
}
.cap-meta {
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.cap-sub {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding-top: 4px;

  h3 {
    margin: 0;
    font-size: 15px;
    font-weight: 600;
    color: var(--app-text);
  }
}
@media (max-width: 640px) {
  .cap-skill-tab {
    min-height: 44px;
    min-width: 44px;
  }
  .cap-row-btn {
    min-height: 44px;
  }
}
</style>
