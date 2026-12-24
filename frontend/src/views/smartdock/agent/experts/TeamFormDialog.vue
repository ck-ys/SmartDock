<template>
  <el-dialog
    v-model="visible"
    :title="isEdit ? '编辑专家团' : '新建专家团'"
    width="720px"
    append-to-body
    class="et-dialog"
    :close-on-click-modal="!saving"
    :close-on-press-escape="!saving"
    :show-close="!saving"
  >
    <div class="et-form-body">
      <p v-if="loadingExperts" class="et-form-loading" role="status">
        <IconSpan name="loader-circle" :size="14" class="et-spin" /> 正在加载可选专家…
      </p>
      <div v-if="expertsError" class="et-form-banner" role="alert">
        <span>{{ expertsError }}</span>
        <button type="button" class="et-link-btn" @click="loadExperts">重试</button>
      </div>

      <div class="et-form-grid">
        <label class="et-field" for="et-team-name">
          <span class="et-label">名称</span>
          <input
            id="et-team-name"
            v-model="name"
            class="et-input"
            type="text"
            :maxlength="TEAM_NAME_MAX"
            placeholder="专家团名称（必填，≤40 字）"
            :disabled="saving"
          />
        </label>
        <label class="et-field" for="et-team-desc">
          <span class="et-label">简介（可选）</span>
          <input
            id="et-team-desc"
            v-model="description"
            class="et-input"
            type="text"
            :maxlength="TEAM_DESC_MAX"
            placeholder="一句话说明这个团做什么（≤160 字）"
            :disabled="saving"
          />
        </label>
      </div>

      <div class="et-field">
        <label class="et-label" for="et-team-lead">主理人</label>
        <select
          id="et-team-lead"
          v-model="leadExpertId"
          class="et-select"
          aria-label="选择主理人"
          :disabled="saving || loadingExperts || !!expertsError"
        >
          <option value="" disabled>请选择主理人</option>
          <option v-for="e in leadOptionsList" :key="e.id" :value="e.id">{{ e.name }}</option>
          <option v-if="leadFallback" :value="leadFallback.id" disabled>
            {{ leadFallback.name }}（{{ leadFallback.unavailableReason || '已停用' }}）
          </option>
        </select>
      </div>

      <div class="et-field">
        <div class="et-members-hd">
          <span class="et-label">成员 {{ selectedIds.length }} / {{ TEAM_MEMBER_MAX }}</span>
          <select
            :key="'add-' + selectedIds.length"
            v-model="addDraft"
            class="et-select et-add-select"
            aria-label="添加成员"
            :disabled="saving || loadingExperts || !!expertsError || selectedIds.length >= TEAM_MEMBER_MAX"
            @change="onAddMember"
          >
            <option value="" disabled>+ 添加成员</option>
            <option v-for="e in addableList" :key="e.id" :value="e.id" :disabled="!e.available">
              {{ memberOptionLabel(e) }}
            </option>
          </select>
        </div>
        <ul v-if="selectedMembers.length" class="et-member-list">
          <li v-for="m in selectedMembers" :key="m.id" class="et-member-row" :data-expert-id="m.id">
            <ExpertAvatar :name="m.name" :color="m.color" :icon="m.icon" :size="28" />
            <div class="et-member-tx">
              <div class="et-member-top">
                <b class="et-member-name" :title="m.name">{{ m.name }}</b>
                <span v-if="m.category" class="et-member-cat">{{ m.category }}</span>
                <span v-if="!m.available" class="et-tag-warn">{{ m.unavailableReason || '已停用' }}</span>
              </div>
              <p class="et-member-sum">{{ memberSummary(m) }}</p>
            </div>
            <button
              type="button"
              class="et-member-x"
              :aria-label="`移除成员 ${m.name}`"
              :disabled="saving"
              @click="removeMember(m.id)"
            >
              <IconSpan name="x" :size="14" />
            </button>
          </li>
        </ul>
        <p v-else class="et-members-empty">至少添加 1 位成员</p>
      </div>

      <p class="et-note">
        <IconSpan name="info" :size="14" />
        <span>保留自己已审核的专家配置，主理人不能加权</span>
      </p>
      <p v-if="errorText" class="et-form-error" role="alert">{{ errorText }}</p>
    </div>

    <template #footer>
      <button type="button" class="et-btn" :disabled="saving" @click="visible = false">取消</button>
      <button
        type="button"
        class="et-btn et-btn-primary"
        :disabled="saving || loadingExperts || !!expertsError"
        @click="onSave"
      >
        {{ saving ? '保存中…' : '保存专家团' }}
      </button>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 新建 / 编辑专家团弹窗（2026-12-24 第三期 Q1-1 / Q4-1 / Q8-1）：
 * 字段：名称（必填 ≤40）、简介（≤160，可空）、主理人（单选，仅可用专家）、成员（1–4 位）。
 * 每位已选成员一行「模型 · 工具 N · 知识库」摘要（null 显示「—」）；底部说明「保留自己已审核的专家配置，主理人不能加权」。
 * 管理员在成员下拉里能看到停用项但禁用并标「已停用」；保存前用契约 validateTeamForm + 可用性校验拦截。
 */
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ExpertAvatar from '@/components/Assistant/ExpertAvatar.vue';
import {
  createExpertTeam,
  expertTeamErrorMessage,
  listAvailableExpertsForTeam,
  unwrapAvailableExperts,
  updateExpertTeam,
  validateTeamForm,
  type ExpertTeamAvailableExpertVo,
  type ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';
import {
  TEAM_DESC_MAX,
  TEAM_MEMBER_MAX,
  TEAM_NAME_MAX,
  addableMemberOptions,
  buildTeamBo,
  leadOptions,
  memberOptionLabel,
  memberSummary,
  teamMemberToOption,
  toTeamExpertOption,
  validateTeamExperts,
  type TeamExpertOption
} from './teamHelpers';

const props = defineProps<{
  modelValue: boolean;
  /** null = 新建；传入团 = 编辑（回填名称 / 简介 / 主理人 / 成员） */
  team?: ExpertTeamVo | null;
}>();

const emit = defineEmits<{
  'update:modelValue': [boolean];
  saved: [];
}>();

const visible = computed({
  get: () => props.modelValue,
  set: (v: boolean) => emit('update:modelValue', v)
});
const isEdit = computed(() => !!props.team);

const name = ref('');
const description = ref('');
const leadExpertId = ref('');
const selectedIds = ref<string[]>([]);
const addDraft = ref('');

const experts = ref<ExpertTeamAvailableExpertVo[]>([]);
const loadingExperts = ref(false);
const expertsError = ref('');
const saving = ref(false);
const errorText = ref('');

/** 可选专家（/available-experts 回包）→ 统一视图 */
const expertOptions = computed<TeamExpertOption[]>(() =>
  Array.isArray(experts.value) ? experts.value.map(toTeamExpertOption) : []
);

/**
 * 表单内专家视图：先用编辑前的团成员快照兜底（回填时立刻能显示名字/摘要），
 * 可选专家回包到达后用实时状态覆盖（可用性以最新为准）。
 */
const expertById = computed<Map<string, TeamExpertOption>>(() => {
  const map = new Map<string, TeamExpertOption>();
  const t = props.team;
  if (t) {
    if (t.lead) map.set(String(t.lead.expertId), teamMemberToOption(t.lead));
    for (const m of t.members ?? []) map.set(String(m.expertId), teamMemberToOption(m));
  }
  for (const e of expertOptions.value) map.set(e.id, e);
  return map;
});

function placeholderOption(id: string): TeamExpertOption {
  return {
    id,
    name: `专家 ${id}`,
    color: null,
    icon: null,
    category: null,
    available: false,
    unavailableReason: '不可用',
    modelName: null,
    toolsCount: null,
    kbName: null
  };
}

const leadOptionsList = computed(() => leadOptions(expertOptions.value));
const leadFallback = computed<TeamExpertOption | null>(() => {
  const id = String(leadExpertId.value || '');
  if (!id) return null;
  if (leadOptionsList.value.some((e) => e.id === id)) return null;
  return expertById.value.get(id) ?? placeholderOption(id);
});
const addableList = computed(() =>
  addableMemberOptions(expertOptions.value, selectedIds.value, leadExpertId.value)
);
const selectedMembers = computed<TeamExpertOption[]>(() =>
  selectedIds.value.map((id) => expertById.value.get(String(id)) ?? placeholderOption(String(id)))
);

function initForm() {
  errorText.value = '';
  saving.value = false;
  addDraft.value = '';
  if (props.team) {
    name.value = props.team.name || '';
    description.value = props.team.description || '';
    leadExpertId.value = String(props.team.leadExpertId ?? props.team.lead?.expertId ?? '');
    selectedIds.value = Array.from(new Set((props.team.members ?? []).map((m) => String(m.expertId))));
  } else {
    name.value = '';
    description.value = '';
    leadExpertId.value = '';
    selectedIds.value = [];
  }
}

async function loadExperts() {
  loadingExperts.value = true;
  expertsError.value = '';
  try {
    const res = await listAvailableExpertsForTeam();
    const data = unwrapAvailableExperts(res);
    experts.value = data.experts;
  } catch (e: unknown) {
    experts.value = [];
    expertsError.value = expertTeamErrorMessage(e, '可选专家加载失败，请重试');
  } finally {
    loadingExperts.value = false;
  }
}

function onAddMember() {
  const id = String(addDraft.value || '').trim();
  addDraft.value = '';
  if (!id || saving.value) return;
  if (selectedIds.value.length >= TEAM_MEMBER_MAX) {
    errorText.value = `成员最多 ${TEAM_MEMBER_MAX} 位`;
    return;
  }
  if (id === String(leadExpertId.value)) {
    errorText.value = '主理人不能再作为成员';
    return;
  }
  if (selectedIds.value.includes(id)) return;
  selectedIds.value = [...selectedIds.value, id];
  errorText.value = '';
}

function removeMember(id: string) {
  selectedIds.value = selectedIds.value.filter((x) => x !== id);
  errorText.value = '';
}

async function onSave() {
  if (saving.value) return;
  errorText.value = '';
  const form = {
    name: name.value,
    description: description.value,
    leadExpertId: leadExpertId.value,
    memberExpertIds: [...selectedIds.value]
  };
  const basic = validateTeamForm(form);
  if (basic) {
    errorText.value = basic;
    return;
  }
  const unavailable = validateTeamExperts(form, expertById.value);
  if (unavailable) {
    errorText.value = unavailable;
    return;
  }
  const bo = buildTeamBo(form, expertById.value);
  saving.value = true;
  try {
    if (props.team) await updateExpertTeam(String(props.team.id), bo);
    else await createExpertTeam(bo);
    ElMessage.success('专家团已保存');
    emit('saved');
    visible.value = false;
  } catch (e: unknown) {
    errorText.value = expertTeamErrorMessage(e, '保存失败，请稍后重试');
  } finally {
    saving.value = false;
  }
}

watch(
  () => props.modelValue,
  (open) => {
    if (!open) return;
    initForm();
    void loadExperts();
  },
  { immediate: true }
);
</script>

<style lang="scss" scoped>
/* 配色只用工作台令牌（--app-* / --el-color-* / --dcs-*），不写字面色值；白底、轻分隔、主按钮墨底。 */
.et-form-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}
.et-form-loading {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.et-spin {
  animation: et-rotate 1s linear infinite;
}
@keyframes et-rotate {
  to {
    transform: rotate(360deg);
  }
}
.et-form-banner,
.et-form-error {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger-light-5);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 17px;
  overflow-wrap: anywhere;
}
.et-link-btn {
  flex: none;
  margin-left: auto;
  padding: 0 4px;
  border: 0;
  background: transparent;
  color: inherit;
  font-family: inherit;
  font-size: inherit;
  text-decoration: underline;
  cursor: pointer;
}

.et-form-grid {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr);
  gap: 10px;
  min-width: 0;
}
.et-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.et-label {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 16px;
}
.et-input,
.et-select {
  box-sizing: border-box;
  width: 100%;
  min-width: 0;
  height: 34px;
  padding: 0 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font-family: inherit;
  font-size: var(--dcs-font-base);
  outline: none;

  &:focus {
    border-color: var(--app-faint);
  }
  &:disabled {
    background: var(--app-ground);
    color: var(--app-faint);
    cursor: not-allowed;
  }
}
.et-input::placeholder {
  color: var(--el-text-color-placeholder);
}

.et-members-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}
.et-add-select {
  width: auto;
  max-width: 100%;
  flex: 0 1 auto;
  height: 30px;
  color: var(--app-muted);
}
.et-member-list {
  list-style: none;
  margin: 0;
  padding: 0;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  overflow: hidden;
}
.et-member-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 8px 10px;

  & + & {
    border-top: 1px solid var(--app-rule);
  }
}
.et-member-tx {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.et-member-top {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 6px;
  min-width: 0;
}
.et-member-name {
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  font-weight: 600;
  line-height: 18px;
  overflow-wrap: anywhere;
}
.et-member-cat {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 16px;
}
.et-tag-warn {
  display: inline-flex;
  align-items: center;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
  font-size: var(--dcs-font-xs);
  line-height: 18px;
  white-space: nowrap;
}
.et-member-sum {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 17px;
  overflow-wrap: anywhere;
}
.et-member-x {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--app-muted);
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
    color: var(--app-text);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.et-members-empty {
  margin: 0;
  padding: 10px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  text-align: center;
}

.et-note {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 17px;

  :deep(.iswap) {
    margin-top: 2px;
    color: var(--app-faint);
  }
}

.et-btn {
  box-sizing: border-box;
  height: 32px;
  padding: 0 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-muted);
  font-family: inherit;
  font-size: var(--dcs-font-base);
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
    color: var(--app-text);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.et-btn-primary {
  border-color: var(--app-text);
  background: var(--app-text);
  color: var(--app-surface);
  font-weight: 600;

  &:hover {
    background: var(--app-text);
    color: var(--app-surface);
    opacity: 0.9;
  }
}

@media (max-width: 767px) {
  .et-form-grid {
    grid-template-columns: 1fr;
  }
}
@media (max-width: 640px) {
  .et-input,
  .et-select,
  .et-btn {
    min-height: 44px;
  }
  .et-add-select {
    min-height: 44px;
  }
  .et-member-x {
    width: 44px;
    height: 44px;
  }
}
</style>

<style lang="scss">
/* el-dialog 挂到 body，scoped 选择器打不到；只给本弹窗去掉标题分隔线、收紧标题与正文间距 */
.et-dialog .el-dialog__header {
  border-bottom: 0;
  padding-bottom: 6px;
}
.et-dialog .el-dialog__body {
  padding-top: 12px;
}
@media (max-width: 640px) {
  .et-dialog .el-dialog__header {
    padding: 16px 16px 4px;
  }
  .et-dialog .el-dialog__body {
    padding: 12px 16px;
  }
  .et-dialog .el-dialog__footer {
    padding: 0 16px;
  }
}
</style>
