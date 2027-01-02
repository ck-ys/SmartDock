<template>
  <div class="cap-list-wrap">
    <p class="cap-note">
      <template v-if="canEditSkills">
        可启停已安装技能、导入外部技能或新建技能；改动保存后会刷新清单。
      </template>
      <template v-else-if="canManage">
        当前账号可查看技能清单，但没有「技能编辑」权限；启停、导入与新建请联系有权限的管理员。
      </template>
      <template v-else>只读查看技能清单与说明；需要调整请联系管理员。</template>
    </p>

    <section v-for="g in groups" :key="g.key" class="cap-group" :aria-label="g.title">
      <h2 class="cap-group-title">
        {{ g.title }}
        <span class="cap-group-count">{{ g.key === 'general' ? `${g.rows.length} 个` : g.rows.length }}</span>
      </h2>
      <p v-if="g.key === 'general'" class="cap-group-desc">来自 MIT 许可的开源技能，随应用版本升级；不能改正文，只能停用和调最低角色。</p>
      <ul class="cap-list">
        <CapabilityRow
          v-for="row in visibleRows(g)"
          :key="row.key"
          :title="row.name"
          :code="row.id"
          :version="skillVersionTag(row.version)"
          :desc="row.summary || skillDescText(row.description)"
          :meta="`来源：${row.sourceLabel || '未标注'} · 谁能用：${skillRoleText(row.minRole)}`"
          icon="sparkles"
          @open="openDetail(row)"
        >
          <template #tags>
            <CapabilityTag
              v-if="isSkillStopped({ installed: row.installed, enabled: displayEnabled(row) })"
              text="停用"
              tone="is-off"
            />
            <CapabilityTag :text="skillStatusView(row).text" :tone="skillStatusView(row).cls" />
            <CapabilityTag
              v-for="tag in skillFlagTags(row)"
              :key="tag.text"
              :text="tag.text"
              :tone="tag.cls"
            />
          </template>
          <template #extra>
            <p v-if="row.installed && !row.available && row.disabledReason" class="cap-row-note">
              暂不可用原因：{{ row.disabledReason }}
            </p>
            <p v-if="rowErrors[row.key]" class="cap-row-error" role="alert">{{ rowErrors[row.key] }}</p>
          </template>
          <template #actions>
            <el-switch
              v-if="canEditSkills && row.toggleMode !== 'none'"
              size="small"
              :model-value="displayEnabled(row)"
              :loading="optimisticBusy[row.key] === true"
              :aria-label="`启用 ${row.name}`"
              @change="(v: boolean | string | number) => onToggle(row, v)"
            />
            <span v-else-if="row.toggleBlockedReason" class="cap-ro">{{ row.toggleBlockedReason }}</span>
            <el-button size="small" text @click.stop="openDetail(row)">详情</el-button>
          </template>
        </CapabilityRow>
      </ul>
      <div v-if="g.key === 'general'" class="cap-group-foot">
        <span class="cap-group-note">只读 · 升级由应用版本带来，无需逐个安装</span>
        <button
          v-if="g.rows.length > GENERAL_PREVIEW_COUNT"
          type="button"
          class="cap-group-more"
          :aria-expanded="generalExpanded ? 'true' : 'false'"
          @click="generalExpanded = !generalExpanded"
        >
          {{ generalExpanded ? '收起' : `查看其余 ${g.rows.length - GENERAL_PREVIEW_COUNT} 个 ›` }}
        </button>
      </div>
    </section>

    <!-- 技能详情：成员只读可见；正文按需读取，默认收进「查看技能正文」，不把整篇说明书塞进列表 -->
    <CapabilityDetailDrawer v-model="detailOpen" :title="detail ? detail.name : '技能详情'">
      <template v-if="detail">
        <div v-if="!detail.available" class="cap-detail-reason" role="note">
          <CapabilityTag text="暂不可用" tone="is-warn" />
          <span class="cap-detail-reason-text">{{ detail.disabledReason || '需开启依赖的业务模块' }}</span>
        </div>
        <div v-if="detailTags.length" class="cap-detail-meta">
          <CapabilityTag v-for="tag in detailTags" :key="tag.text" :text="tag.text" :tone="tag.cls" />
        </div>
        <dl class="cap-dl">
          <div>
            <dt>用途</dt>
            <dd>{{ detail.summary || skillDescText(detail.description) }}</dd>
          </div>
          <div>
            <dt>开放对象</dt>
            <dd>{{ skillOpenToText(detail.minRole) }}</dd>
          </div>
          <div>
            <dt>技能标识</dt>
            <dd>{{ detail.id }}</dd>
          </div>
          <div>
            <dt>来源</dt>
            <dd>{{ detail.sourceLabel || '未标注' }}</dd>
          </div>
        </dl>
        <div class="cap-detail-block">
          <button
            type="button"
            class="cap-detail-toggle"
            :aria-expanded="detailBodyOpen ? 'true' : 'false'"
            aria-controls="cap-skill-detail-body"
            @click="detailBodyOpen = !detailBodyOpen"
          >
            <IconSpan :name="detailBodyOpen ? 'chevron-down' : 'chevron-right'" :size="12" aria-hidden="true" />
            {{ detailBodyOpen ? '收起技能正文' : '查看技能正文' }}
          </button>
          <div v-show="detailBodyOpen" id="cap-skill-detail-body" class="cap-detail-body">
            <p v-if="!detail.installed" class="cap-state">技能尚未安装，安装后这里会展示正文；可先让管理员导入或在技能库中安装。</p>
            <p v-else-if="detailLoading" class="cap-state">正在读取技能正文…</p>
            <div v-else-if="detailError" class="cap-error" role="alert">
              <p>{{ detailError }}</p>
              <el-button size="small" @click="loadDetailBody(detail)">重试</el-button>
            </div>
            <pre v-else class="cap-body">{{ detailBody || '这个技能还没有填写正文。' }}</pre>
          </div>
        </div>
      </template>
      <template #footer>
        <div v-if="detail && canEditSkills && detail.toggleMode !== 'none'" class="cap-dw-actions">
          <span class="cap-ro">{{ displayEnabled(detail) ? '已启用' : '已停用' }}</span>
          <el-switch
            size="small"
            :model-value="displayEnabled(detail)"
            :loading="optimisticBusy[detail.key] === true"
            :aria-label="`启用 ${detail.name}`"
            @change="(v: boolean | string | number) => onToggle(detail, v)"
          />
        </div>
      </template>
    </CapabilityDetailDrawer>

    <!-- 导入外部技能（粘贴 SKILL.md / 声明式清单；≤ 200KB） -->
    <CapabilityDetailDrawer v-model="importOpen" title="导入外部技能">
      <div class="cap-form">
        <div class="cap-field">
          <span class="cap-label">来源</span>
          <el-select v-model="importForm.source" size="small" placeholder="选择来源" style="width: 100%">
            <el-option label="外部粘贴（SKILL.md / 声明式清单）" value="external" />
            <el-option
              v-for="s in sources"
              :key="s.sourceId"
              :label="`${s.name}（${s.sourceId}）`"
              :value="s.sourceId"
              :disabled="!s.enabled || !s.allowed"
            />
          </el-select>
        </div>
        <div class="cap-field">
          <span class="cap-label">技能标识</span>
          <el-input v-model="importForm.skillId" size="small" placeholder="小写英文 / 数字 / 中划线，如 weekly-report" />
        </div>
        <div class="cap-field">
          <span class="cap-label">技能名</span>
          <el-input v-model="importForm.name" size="small" maxlength="32" placeholder="≤ 32 字" />
        </div>
        <div class="cap-field">
          <span class="cap-label">一句话说明</span>
          <el-input v-model="importForm.description" size="small" placeholder="助手判断何时用它的唯一依据" />
        </div>
        <div class="cap-field">
          <span class="cap-label">SKILL.md 正文 / 声明式清单（≤ 200KB）</span>
          <el-input
            v-model="importForm.content"
            type="textarea"
            :rows="8"
            placeholder="粘贴 SKILL.md 或声明式清单 JSON，内容不超过 200KB"
          />
        </div>
        <p class="cap-hint">含脚本或连接外部服务的技能导入后会进入管理员审批，不会直接启用。</p>
        <div v-if="importError" class="cap-error" role="alert"><p>{{ importError }}</p></div>
        <div v-if="importResult" class="cap-result" :class="importResult.ok ? 'is-ok' : 'is-bad'">
          <b>{{ importResult.text }}</b>
        </div>
      </div>
      <template #footer>
        <div class="cap-dw-actions">
          <el-button size="small" :disabled="importBusy" @click="importOpen = false">取消</el-button>
          <el-button size="small" type="primary" :loading="importBusy" @click="submitImport">导入</el-button>
        </div>
      </template>
    </CapabilityDetailDrawer>

    <!-- 新建技能（仅管理员 + skill:edit 可用） -->
    <CapabilityDetailDrawer v-model="createOpen" title="新建技能">
      <div class="cap-form">
        <div class="cap-field">
          <span class="cap-label">技能标识</span>
          <el-input v-model="createForm.skillId" size="small" placeholder="小写英文 / 数字 / 中划线，如 weekly-report" />
        </div>
        <div class="cap-field">
          <span class="cap-label">技能名</span>
          <el-input v-model="createForm.displayName" size="small" maxlength="32" placeholder="≤ 32 字" />
        </div>
        <div class="cap-field">
          <span class="cap-label">一句话说明</span>
          <el-input v-model="createForm.description" size="small" placeholder="助手判断何时用它的唯一依据" />
        </div>
        <div class="cap-field">
          <span class="cap-label">谁能用</span>
          <el-select v-model="createForm.minRole" size="small" style="width: 100%">
            <el-option label="成员可用" value="member" />
            <el-option label="发布人可用" value="publisher" />
            <el-option label="仅管理员" value="admin" />
          </el-select>
        </div>
        <div class="cap-field">
          <span class="cap-label">正文（≤ 2 万字）</span>
          <el-input
            v-model="createForm.body"
            type="textarea"
            :rows="10"
            placeholder="写清什么时候用、分几步做、注意什么"
          />
        </div>
        <div v-if="createError" class="cap-error" role="alert"><p>{{ createError }}</p></div>
      </div>
      <template #footer>
        <div class="cap-dw-actions">
          <el-button size="small" :disabled="createBusy" @click="createOpen = false">取消</el-button>
          <el-button size="small" type="primary" :loading="createBusy" @click="submitCreate">保存</el-button>
        </div>
      </template>
    </CapabilityDetailDrawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 设置页「技能」分节原生清单（2026-12-18 大批次 2 · Q3-1 / Q7-1）。
 * 数据源由宿主骨架合并：技能目录 + 技能库可安装/已安装 + 管理员在线列表；
 * 写操作按后端真实权限落地：
 * - 技能库已安装项启停 → toggleAssistantSkillLibrary（页面权限含 skill:edit）
 * - 内置/在线技能启停 → saveAssistantSkillAdmin({ disabled: 0|1 })
 * - 外部导入 → importAssistantSkillLibrary（策略开关 + skill:edit）
 * - 新建 → saveAssistantSkillAdmin（skill:edit）
 * 成员只读：不渲染写按钮与开关，详情通过 getAssistantSkillDetailView 只读可见。
 */
import { computed, reactive, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { getAssistantSkillDetailView, saveAssistantSkillAdmin } from '@/api/smartdock/assistant';
import { importAssistantSkillLibrary, toggleAssistantSkillLibrary } from '@/api/smartdock/assistant/skillLibrary';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { normalizeSkillDetail } from '../availability';
import { skillDesc } from '../prefill';
import CapabilityRow from './CapabilityRow.vue';
import CapabilityTag from './CapabilityTag.vue';
import CapabilityDetailDrawer from './CapabilityDetailDrawer.vue';
import {
  canImportSkills,
  describeLibraryActionResult,
  groupSkillRows,
  isSkillStopped,
  resolveErrorMessage,
  runOptimisticToggle,
  skillFlagTags,
  skillRoleText,
  skillStatusView,
  skillVersionTag,
  unwrapApiPayload,
  validateImportSource,
  validateSkillCreateInput,
  validateSkillImportInput,
  type LibraryActionResult,
  type SkillCreateInput,
  type SkillImportInput,
  type SkillLibraryPolicyView,
  type SkillListRow,
  type SkillMinRole,
  type SkillRowGroupView,
  type SkillSourceView
} from './capabilityList';

const props = defineProps<{
  rows: SkillListRow[];
  sources: SkillSourceView[];
  policy: SkillLibraryPolicyView;
  canManage: boolean;
  canEditSkills: boolean;
}>();

const emit = defineEmits<{ (e: 'changed'): void }>();

const route = useRoute();

const groups = computed(() => groupSkillRows(props.rows));

const canImport = computed(() => canImportSkills(props.policy));

/** 内置通用技能默认只显示前 5 行，其余可展开（Q3-1 / Q8-1）；其他组不折叠 */
const GENERAL_PREVIEW_COUNT = 5;
const generalExpanded = ref(false);
function visibleRows(group: SkillRowGroupView): SkillListRow[] {
  if (group.key !== 'general' || generalExpanded.value) return group.rows;
  return group.rows.slice(0, GENERAL_PREVIEW_COUNT);
}

const rowErrors = reactive<Record<string, string>>({});
const rowOverrides = reactive<Record<string, boolean>>({});
const optimisticBusy = reactive<Record<string, boolean>>({});

function displayEnabled(row: SkillListRow): boolean {
  if (Object.prototype.hasOwnProperty.call(rowOverrides, row.key)) return rowOverrides[row.key];
  return row.enabled;
}

/** DSFlash D-13：内置技能说明是英文 SKILL.md 原文时，界面给中文兜底（数据本身不改，保存仍回传原文） */
function skillDescText(desc?: string): string {
  const d = skillDesc((desc || '').trim());
  // M1：技能描述原文「用户说「…」时，…」只留能力描述，触发词前缀不进界面（与首页技能卡同一口径）
  if (!d) return '暂无说明';
  return /use this skill/i.test(d) || !/[\u3400-\u9fff]/.test(d) ? '让助手按这个技能帮你做' : d;
}

async function onToggle(row: SkillListRow, v: boolean | string | number) {
  if (!props.canEditSkills) return;
  if (row.toggleMode === 'none') return;
  const next = v === true || v === 1 || v === '1';
  const current = displayEnabled(row);
  rowErrors[row.key] = '';
  optimisticBusy[row.key] = true;
  try {
    const res = await runOptimisticToggle({
      current,
      next,
      apply: (val) => {
        rowOverrides[row.key] = val;
      },
      request: async () => {
        if (row.toggleMode === 'library') {
          await toggleAssistantSkillLibrary({ skillId: row.id, enabled: next });
        } else {
          await saveAssistantSkillAdmin({
            skillId: row.id,
            displayName: row.name,
            description: row.description,
            minRole: row.minRole,
            body: row.adminBody,
            disabled: next ? 0 : 1
          });
        }
      },
      refresh: async () => {
        emit('changed');
      }
    });
    if (!res.ok) {
      rowErrors[row.key] = res.error;
    }
  } finally {
    optimisticBusy[row.key] = false;
  }
}

/* ---------- 详情抽屉（成员只读可见） ---------- */

const detail = ref<SkillListRow | null>(null);
const detailOpen = ref(false);
const detailBody = ref('');
const detailLoading = ref(false);
const detailError = ref('');
/** Q5-1：正文默认折叠，点「查看技能正文」再展开（原生 button，键盘可开） */
const detailBodyOpen = ref(false);
let detailSeq = 0;

/** Q5-1 详情「开放对象」短标签：只说对谁开放，不再混写「成员可用」（成员是资格，能不能用看当前条件） */
const OPEN_TO_TEXT: Record<string, string> = { member: '成员', publisher: '发布人', admin: '管理员' };
function skillOpenToText(role?: string | null): string {
  return (role && OPEN_TO_TEXT[role]) || OPEN_TO_TEXT.member;
}

/** 详情顶部标签：不可用原因已在顶部横幅讲一次，不再重复「暂不可用」；仍保留未安装 / 已停用与标记标签 */
const detailTags = computed<Array<{ text: string; cls: string }>>(() => {
  const row = detail.value;
  if (!row) return [];
  const out: Array<{ text: string; cls: string }> = [];
  if (row.available || !row.installed || !row.enabled) out.push(skillStatusView(row));
  out.push(...skillFlagTags(row));
  return out;
});

async function loadDetailBody(row: SkillListRow) {
  const my = ++detailSeq;
  detailLoading.value = true;
  detailError.value = '';
  try {
    const raw = await getAssistantSkillDetailView(row.id);
    if (my !== detailSeq) return;
    const norm = normalizeSkillDetail(unwrapApiPayload(raw));
    detailBody.value = norm?.body || '';
  } catch (e) {
    if (my !== detailSeq) return;
    detailError.value = resolveErrorMessage(e, '技能正文没读出来，请稍后重试');
  } finally {
    if (my === detailSeq) detailLoading.value = false;
  }
}

async function openDetail(row: SkillListRow) {
  detail.value = row;
  detailOpen.value = true;
  detailBody.value = '';
  detailError.value = '';
  detailBodyOpen.value = false;
  if (!row.installed) {
    detailSeq += 1;
    detailLoading.value = false;
    return;
  }
  await loadDetailBody(row);
}

/* ?skill=<id> 深链只打开一次（数据到达后再匹配） */
const deepHandled = ref(false);
watch(
  () => [route.query.skill, props.rows] as const,
  () => {
    if (deepHandled.value) return;
    const raw = route.query.skill;
    const id = typeof raw === 'string' ? raw.trim() : Array.isArray(raw) ? String(raw[0] ?? '').trim() : '';
    if (!id || !props.rows.length) return;
    const hit = props.rows.find((r) => r.id === id);
    if (!hit) return;
    deepHandled.value = true;
    void openDetail(hit);
  },
  { immediate: true }
);

/* ---------- 导入外部技能 ---------- */

const importOpen = ref(false);
const importBusy = ref(false);
const importError = ref('');
const importResult = ref<LibraryActionResult | null>(null);
const importForm = reactive<SkillImportInput>({
  source: 'external',
  content: '',
  skillId: '',
  name: '',
  description: ''
});

function resetImportForm() {
  importForm.source = 'external';
  importForm.content = '';
  importForm.skillId = '';
  importForm.name = '';
  importForm.description = '';
  importError.value = '';
  importResult.value = null;
}

function openImport() {
  if (!props.canEditSkills) return;
  if (!canImport.value) return;
  resetImportForm();
  importOpen.value = true;
}

async function submitImport() {
  if (!props.canEditSkills) return;
  if (!canImport.value) return;
  const form: SkillImportInput = { ...importForm };
  const firstError = validateSkillImportInput(form);
  if (firstError) {
    importError.value = firstError;
    return;
  }
  const sourceError = validateImportSource(form.source, props.sources, props.policy);
  if (sourceError) {
    importError.value = sourceError;
    return;
  }
  importBusy.value = true;
  importError.value = '';
  importResult.value = null;
  try {
    const raw = await importAssistantSkillLibrary(form);
    const result = describeLibraryActionResult(raw);
    importResult.value = result;
    if (!result.ok) {
      importError.value = result.text;
      return;
    }
    emit('changed');
  } catch (e) {
    const text = resolveErrorMessage(e, '导入失败，请稍后重试');
    importError.value = text;
    importResult.value = { ok: false, status: 'error', text };
  } finally {
    importBusy.value = false;
  }
}

/* ---------- 新建技能（仅管理员 + skill:edit） ---------- */

const createOpen = ref(false);
const createBusy = ref(false);
const createError = ref('');
const createForm = reactive<{
  skillId: string;
  displayName: string;
  description: string;
  minRole: SkillMinRole;
  body: string;
}>({
  skillId: '',
  displayName: '',
  description: '',
  minRole: 'member',
  body: ''
});

function resetCreateForm() {
  createForm.skillId = '';
  createForm.displayName = '';
  createForm.description = '';
  createForm.minRole = 'member';
  createForm.body = '';
  createError.value = '';
}

function openCreate() {
  if (!props.canEditSkills) return;
  resetCreateForm();
  createOpen.value = true;
}

async function submitCreate() {
  if (!props.canEditSkills) return;
  const form: SkillCreateInput = { ...createForm };
  const err = validateSkillCreateInput(form);
  if (err) {
    createError.value = err;
    return;
  }
  createBusy.value = true;
  createError.value = '';
  const minRole: SkillMinRole = form.minRole === 'admin' ? 'admin' : form.minRole === 'publisher' ? 'publisher' : 'member';
  try {
    await saveAssistantSkillAdmin({
      skillId: form.skillId.trim(),
      displayName: form.displayName.trim(),
      description: form.description.trim(),
      minRole,
      body: form.body
    });
    createOpen.value = false;
    emit('changed');
  } catch (e) {
    createError.value = resolveErrorMessage(e, '保存失败，请稍后重试');
  } finally {
    createBusy.value = false;
  }
}

watch(
  () => props.rows,
  (rows) => {
    for (const key of Object.keys(rowOverrides)) delete rowOverrides[key];
    for (const key of Object.keys(rowErrors)) delete rowErrors[key];
    for (const key of Object.keys(optimisticBusy)) delete optimisticBusy[key];
    if (detail.value) {
      const next = rows.find((r) => r.key === detail.value?.key);
      if (next) detail.value = next;
    }
  }
);

defineExpose({ openImport, openCreate });
</script>

<style scoped lang="scss">
.cap-list-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.cap-note {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-group {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.cap-group-title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 4px 0 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.cap-group-count {
  color: var(--app-faint);
  font-weight: 400;
}
.cap-group-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-group-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 8px;
  min-width: 0;
}
.cap-group-note {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-group-more {
  display: inline-flex;
  align-items: center;
  flex: none;
  padding: 2px 0;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font-size: var(--dcs-font-xs);
  font-family: inherit;
  line-height: 1.5;
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
}
.cap-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
  border-top: 1px solid var(--app-rule);
}
.cap-ro {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.cap-row-note {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.cap-row-error {
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-detail-reason {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  padding: 8px 10px;
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
}
.cap-detail-reason-text {
  flex: 1;
  min-width: 0;
  color: var(--color-warning-surface-foreground);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-detail-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.cap-dl {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  min-width: 0;

  > div {
    display: flex;
    gap: 8px;
    min-width: 0;
  }
  dt {
    flex: none;
    width: 88px;
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
  }
  dd {
    flex: 1;
    min-width: 0;
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
}
.cap-detail-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);
}
.cap-detail-toggle {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  gap: 4px;
  min-height: 32px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--app-text);
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  line-height: 1.5;
  cursor: pointer;

  &:hover {
    color: var(--el-color-primary);
  }
  &:focus-visible {
    outline: 1px solid var(--el-color-primary);
    outline-offset: 2px;
    border-radius: var(--dcs-radius-sm);
  }
}
.cap-detail-body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.cap-state {
  margin: 0;
  padding: 10px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-body {
  margin: 0;
  padding: 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}
.cap-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  padding: 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  font-size: var(--dcs-font-xs);

  p {
    margin: 0;
    color: var(--app-text);
    overflow-wrap: anywhere;
  }
}
.cap-result {
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;

  &.is-ok {
    border-color: var(--el-color-success);
    color: var(--el-color-success);
  }
  &.is-bad {
    border-color: var(--el-color-danger);
    color: var(--el-color-danger);
  }
}
.cap-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}
.cap-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.cap-label {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.cap-hint {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-dw-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
@media (max-width: 640px) {
  .cap-dl > div {
    flex-direction: column;
    gap: 2px;
  }
  .cap-dl dt {
    width: auto;
  }
  .cap-ro {
    white-space: normal;
  }
  .cap-group-more {
    min-height: 44px;
    padding: 0 2px;
  }
  .cap-detail-toggle {
    min-height: 44px;
  }
}
</style>
