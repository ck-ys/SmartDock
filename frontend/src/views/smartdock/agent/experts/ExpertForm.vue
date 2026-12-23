<template>
  <form class="ef-form" @submit.prevent>
    <header class="ef-head">
      <h2 class="ef-title">{{ detail ? '编辑专家' : '新建专家' }}</h2>
      <span class="ef-av" :style="{ background: expertAvatarBg(form.color) }" aria-hidden="true">{{ expertInitial(form.name) }}</span>
    </header>

    <p v-if="showPendingNotice" class="ef-notice" role="status">保存后会回到待审核，审核通过前大家暂时用不了这位专家</p>

    <div class="ef-grid">
      <div class="ef-field">
        <label class="ef-label" for="ef-name">名称</label>
        <input id="ef-name" v-model="form.name" class="ef-input" data-field="name" type="text" maxlength="30" placeholder="专家名称（必填，≤30 字）" />
        <p v-if="errors.name" class="ef-err" data-field="name">{{ errors.name }}</p>
      </div>

      <div class="ef-field">
        <label class="ef-label" for="ef-category">分类</label>
        <input
          id="ef-category"
          v-model="form.category"
          class="ef-input"
          data-field="category"
          type="text"
          list="ef-category-list"
          maxlength="32"
          placeholder="选择已有分类或输入新分类（≤32 字）"
        />
        <datalist id="ef-category-list">
          <option v-for="c in categories" :key="c" :value="c" />
        </datalist>
        <p v-if="errors.category" class="ef-err" data-field="category">{{ errors.category }}</p>
      </div>
    </div>

    <div class="ef-field">
      <span class="ef-label">头像颜色</span>
      <div class="ef-colors" role="radiogroup" aria-label="头像颜色">
        <button
          v-for="opt in EXPERT_COLOR_OPTIONS"
          :key="opt.value"
          type="button"
          class="ef-color"
          :class="{ on: form.color === opt.value }"
          role="radio"
          :aria-checked="form.color === opt.value ? 'true' : 'false'"
          :aria-label="`颜色 ${opt.label}`"
          :style="{ background: expertAvatarBg(opt.value) }"
          @click="form.color = opt.value"
        />
      </div>
    </div>

    <div class="ef-field">
      <label class="ef-label" for="ef-tag-input">标签</label>
      <input
        id="ef-tag-input"
        v-model="tagDraft"
        class="ef-input"
        data-field="tagInput"
        type="text"
        placeholder="回车添加，最多 6 个、每个 ≤12 字"
        @keydown.enter.prevent="onTagEnter"
      />
      <div v-if="form.tags.length" class="ef-tags" aria-label="已添加标签">
        <span v-for="t in form.tags" :key="t" class="ef-tag">
          {{ t }}
          <button type="button" class="ef-tag-x" :aria-label="`移除标签 ${t}`" @click="removeTag(t)">×</button>
        </span>
      </div>
      <p v-if="errors.tags || tagError" class="ef-err" data-field="tags">{{ errors.tags || tagError }}</p>
    </div>

    <div class="ef-field">
      <label class="ef-label" for="ef-quick">示例问法</label>
      <textarea
        id="ef-quick"
        v-model="form.quickPrompts"
        class="ef-textarea"
        data-field="quickPrompts"
        rows="4"
        placeholder="每行一条，最多 5 条"
      ></textarea>
      <p v-if="errors.quickPrompts" class="ef-err" data-field="quickPrompts">{{ errors.quickPrompts }}</p>
    </div>

    <div class="ef-field">
      <label class="ef-label" for="ef-desc">简介</label>
      <textarea id="ef-desc" v-model="form.description" class="ef-textarea" data-field="description" rows="2" maxlength="120" placeholder="一句话说清这位专家做什么（≤120 字）"></textarea>
      <p v-if="errors.description" class="ef-err" data-field="description">{{ errors.description }}</p>
    </div>

    <div class="ef-field">
      <label class="ef-label" for="ef-system">人设</label>
      <textarea
        id="ef-system"
        v-model="form.systemPrompt"
        class="ef-textarea ef-system"
        data-field="systemPrompt"
        rows="8"
        maxlength="4000"
        placeholder="写清角色、边界与输出要求（必填，≤4000 字）"
      ></textarea>
      <p v-if="errors.systemPrompt" class="ef-err" data-field="systemPrompt">{{ errors.systemPrompt }}</p>
    </div>

    <div class="ef-grid">
      <div class="ef-field">
        <label class="ef-label" for="ef-model">模型</label>
        <select id="ef-model" v-model="form.modelConfigId" class="ef-input ef-model">
          <option value="">继承默认</option>
          <option v-for="m in modelOptions" :key="String(m.configId)" :value="String(m.configId)">{{ m.label || m.modelName }}</option>
          <option v-if="modelFallback" :value="form.modelConfigId">{{ modelFallback }}</option>
        </select>
      </div>
      <div class="ef-field">
        <label class="ef-label" for="ef-tier">推理档位</label>
        <select id="ef-tier" v-model="form.thinkTier" class="ef-input ef-tier">
          <option value="">继承默认</option>
          <option v-for="t in THINK_TIER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</option>
        </select>
      </div>
      <div class="ef-field">
        <label class="ef-label" for="ef-tools">工具</label>
        <select id="ef-tools" v-model="form.toolsMode" class="ef-input ef-tools-mode">
          <option value="all">全部工具</option>
          <option value="readonly">仅只读</option>
          <option value="custom">自定义白名单</option>
        </select>
      </div>
    </div>

    <div v-if="form.toolsMode === 'custom'" class="ef-field">
      <span class="ef-label">自定义工具白名单</span>
      <div class="ef-tool-list">
        <label v-for="tool in toolOptions" :key="tool.name" class="ef-tool-check" :class="{ on: form.allowedTools.includes(tool.name) }">
          <input type="checkbox" :checked="form.allowedTools.includes(tool.name)" @change="toggleTool(tool.name)" />
          <code>{{ tool.name }}</code>
          <span>{{ tool.label }}</span>
        </label>
      </div>
      <p v-if="errors.allowedTools" class="ef-err" data-field="allowedTools">{{ errors.allowedTools }}</p>
    </div>

    <p v-if="saveError" class="ef-error" role="alert">{{ saveError }}</p>

    <footer class="ef-foot">
      <button type="button" class="ef-btn ef-cancel" :disabled="busy" @click="emit('cancel')">取消</button>
      <button type="button" class="ef-btn ef-save" :disabled="busy" @click="onSave(false)">{{ busy ? '保存中…' : '保存草稿' }}</button>
      <button type="button" class="ef-btn ef-submit" :disabled="busy" @click="onSave(true)">保存并提交审核</button>
    </footer>
  </form>
</template>

<script setup lang="ts">
/**
 * 专家页内表单（2026-12-22 工单 D）：
 * 新建 / 编辑共用；不弹对话框；校验失败逐字段红字提示且不发请求。
 * 请求体只含契约字段（不带 ownerId / publishStatus / version），编辑时才带 lockVersion。
 * 编辑已共享 / 已停用专家时顶部提示「保存后会回到待审核，审核通过前大家暂时用不了这位专家」。
 * 模型与工具选项来自现有 GET /assistant/subagent/defs/options。
 */
import { computed, reactive, ref, watch } from 'vue';
import {
  EXPERT_COLOR_OPTIONS,
  addExpertTag,
  buildExpertBo,
  createExpert,
  emptyExpertForm,
  expertAvatarBg,
  expertDetailToForm,
  expertInitial,
  expertSaveErrorMessage,
  submitExpert,
  updateExpert,
  validateExpertForm,
  type ExpertDetailVo,
  type ExpertFormErrors,
  type ExpertFormModel,
  type ExpertThinkTier
} from '@/api/smartdock/assistant/expert';
import { getSubagentOptions } from '@/api/smartdock/assistant/subagent';
import type { SubagentModelOptionVo, SubagentToolOptionVo } from '@/api/smartdock/assistant/subagent';
import {
  THINK_TIER_OPTIONS,
  resolveToolOptions,
  toggleToolSelection
} from '@/views/smartdock/agent/settingsCapability/subagentSettings';

const props = defineProps<{
  detail?: ExpertDetailVo | null;
  categories?: string[];
}>();

const emit = defineEmits<{
  saved: [detail: ExpertDetailVo | null];
  cancel: [];
}>();

const form = reactive<ExpertFormModel>(props.detail ? expertDetailToForm(props.detail) : emptyExpertForm());
const errors = reactive<ExpertFormErrors>({});
const tagDraft = ref('');
const tagError = ref('');
const saveError = ref('');
const busy = ref(false);
/** 新建模式下这份表单已经建出来的草稿（2026-12-22 宿主自审）：提交那步失败后再点一次，更新它而不是再建一份 */
const createdDraft = ref<Pick<ExpertDetailVo, 'id' | 'lockVersion'> | null>(null);

const categories = computed(() => (Array.isArray(props.categories) ? props.categories : []));

const showPendingNotice = computed(() => {
  const s = props.detail?.publishStatus;
  return s === 'shared' || s === 'disabled';
});

watch(
  () => props.detail,
  (d) => {
    Object.assign(form, d ? expertDetailToForm(d) : emptyExpertForm());
    createdDraft.value = null;
    clearErrors();
    tagDraft.value = '';
    tagError.value = '';
    saveError.value = '';
  }
);

/* ---------- 选项（GET /assistant/subagent/defs/options） ---------- */
const modelOptions = ref<SubagentModelOptionVo[]>([]);
const toolOptions = ref<SubagentToolOptionVo[]>(resolveToolOptions([]));

const modelFallback = computed(() => {
  const id = form.modelConfigId;
  if (!id) return '';
  if (modelOptions.value.some((m) => String(m.configId) === id)) return '';
  return `模型 ${id}`;
});

void (async () => {
  try {
    const res = await getSubagentOptions();
    modelOptions.value = Array.isArray(res?.models) ? res.models : [];
    toolOptions.value = resolveToolOptions(res?.expertTools ?? res?.tools);
  } catch {
    modelOptions.value = [];
    toolOptions.value = resolveToolOptions([]);
  }
})();

/* ---------- 标签 / 工具 ---------- */
function onTagEnter() {
  const res = addExpertTag(form.tags, tagDraft.value);
  tagError.value = res.error;
  if (!res.error) {
    form.tags = res.tags;
    tagDraft.value = '';
  }
}

function removeTag(t: string) {
  form.tags = form.tags.filter((x) => x !== t);
}

function toggleTool(name: string) {
  form.allowedTools = toggleToolSelection(form.allowedTools, name);
}

/* ---------- 校验与提交 ---------- */
function clearErrors() {
  for (const key of Object.keys(errors) as Array<keyof ExpertFormErrors>) {
    delete errors[key];
  }
}

async function onSave(submitAfter: boolean) {
  if (busy.value) return;
  clearErrors();
  saveError.value = '';
  const nextErrors = validateExpertForm(form);
  if (Object.keys(nextErrors).length > 0) {
    Object.assign(errors, nextErrors);
    return;
  }
  busy.value = true;
  try {
    const bo = buildExpertBo(form, props.detail ? props.detail.lockVersion : createdDraft.value?.lockVersion);
    // 新建模式下这份表单已经建出一份草稿（上一次「保存并提交」的提交那步失败）：再点一次是更新它，不再建第二份
    const saved = props.detail
      ? await updateExpert(props.detail.id, bo)
      : createdDraft.value
        ? await updateExpert(createdDraft.value.id, bo)
        : await createExpert(bo);
    if (!props.detail && saved && saved.id !== undefined && saved.id !== null) {
      createdDraft.value = { id: saved.id, lockVersion: saved.lockVersion };
    }
    if (!submitAfter || saved?.publishStatus === 'pending') {
      // 已共享 / 已停用的专家：保存这一步后端已经把它挪回「待审核」，再调提交会 409，直接收工
      emit('saved', saved);
      return;
    }
    const id = saved?.id ?? props.detail?.id;
    if (id === undefined || id === null) {
      saveError.value = '保存成功但未拿到专家编号，请刷新后重试';
      return;
    }
    const submitted = await submitExpert(id);
    emit('saved', submitted ?? saved ?? null);
  } catch (e: unknown) {
    saveError.value = expertSaveErrorMessage(e, '保存失败，请稍后重试');
  } finally {
    busy.value = false;
  }
}
</script>

<style lang="scss" scoped>
.ef-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);
  font-size: 13px;
  line-height: 1.5;
}

.ef-head {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.ef-title {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
}
.ef-av {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  border-radius: var(--dcs-radius-md);
  color: var(--el-color-white);
  font-size: 13px;
  font-weight: 600;
  line-height: 1;
  user-select: none;
}

.ef-notice {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-warning);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
  color: var(--app-text);
  font-size: 13px;
}

.ef-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 10px;
  min-width: 0;
}

.ef-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.ef-label {
  color: var(--app-muted);
  font-size: 12px;
  font-weight: 600;
}
.ef-input,
.ef-textarea {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 13px;

  &::placeholder {
    color: var(--app-faint);
  }
}
.ef-textarea {
  resize: vertical;
  line-height: 1.6;
}
.ef-system {
  min-height: 140px;
}
.ef-err {
  margin: 0;
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.ef-error {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--el-color-danger);
  font-size: 12px;
  overflow-wrap: anywhere;
}

.ef-colors {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.ef-color {
  width: 28px;
  height: 28px;
  padding: 0;
  border: 2px solid transparent;
  border-radius: var(--dcs-radius-md);
  font-size: inherit;
  cursor: pointer;

  &.on {
    border-color: var(--app-text);
    box-shadow: 0 0 0 2px var(--app-surface) inset;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}

.ef-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  min-width: 0;
}
.ef-tag {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  height: 22px;
  padding: 0 4px 0 8px;
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-text);
  font-size: 12px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ef-tag-x {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--app-muted);
  font-size: 12px;
  line-height: 1;
  cursor: pointer;

  &:hover {
    background: var(--app-surface);
  }
}

.ef-tool-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}
.ef-tool-check {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 4px 8px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
  color: var(--app-muted);
  font-size: 12px;
  cursor: pointer;

  code {
    color: var(--app-text);
    font-size: 12px;
    overflow-wrap: anywhere;
  }
  &.on {
    border-color: var(--app-text);
    color: var(--app-text);
  }
}

.ef-foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  padding-top: 10px;
  border-top: 1px solid var(--app-rule);
}
.ef-btn {
  min-height: 32px;
  padding: 0 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 13px;
  cursor: pointer;

  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.ef-save {
  border-color: var(--app-text);
  background: var(--app-text);
  color: var(--app-surface);
  font-weight: 600;
}
.ef-submit {
  border-color: var(--app-text);
  font-weight: 600;
}

@media (max-width: 640px) {
  .ef-input,
  .ef-textarea,
  .ef-color,
  .ef-tool-check,
  .ef-btn {
    min-height: 44px;
  }
  .ef-color {
    width: 44px;
    height: 44px;
  }
  .ef-tag {
    height: auto;
    min-height: 44px;
  }
  .ef-tag-x {
    width: 44px;
    height: 44px;
  }
}
</style>
