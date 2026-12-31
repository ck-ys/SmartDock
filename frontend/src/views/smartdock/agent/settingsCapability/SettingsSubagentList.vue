<template>
  <div class="sa-page">
    <header class="sa-hd">
      <div class="sa-hd-top">
        <h1>子智能体</h1>
      </div>
    </header>

    <!-- 列表视图 -->
    <template v-if="!editorOpen">
      <div class="sa-bar">
        <div class="sa-search-field">
          <IconSpan name="search" :size="15" class="sa-search-ico" />
          <input v-model="query" class="sa-search-input" type="search" placeholder="搜索子智能体…" aria-label="搜索子智能体" autocomplete="off" />
        </div>
        <button v-if="canManage" type="button" class="sa-new-btn" @click="openCreate">＋ 新建子智能体</button>
      </div>

      <p v-if="optionsNotice" class="sa-note">{{ optionsNotice }}</p>

      <div v-if="loading && !loaded" class="sa-state">正在读取子智能体清单…</div>
      <div v-else-if="error" class="sa-error" role="alert">
        <b>子智能体清单没读出来</b>
        <p>{{ error }}</p>
        <button type="button" class="sa-retry" @click="load">重试</button>
      </div>
      <p v-else-if="loaded && totalCount === 0" class="sa-state">
        <template v-if="canManage">还没有子智能体，点「＋ 新建子智能体」建一个。</template>
        <template v-else>还没有可用的子智能体，请联系管理员配置。</template>
      </p>
      <p v-else-if="loaded && filteredTotal === 0" class="sa-state">没有匹配「{{ query.trim() }}」的子智能体。</p>
      <template v-else-if="loaded">
        <section v-if="filtered.custom.length" class="sa-group" aria-label="本租户自定义">
          <h2 class="sa-group-title"><span class="sa-group-name">本租户自定义</span><span class="sa-group-count">&nbsp;· {{ filtered.custom.length }}</span></h2>
          <div class="sa-col-head" aria-hidden="true">
            <span>子智能体</span>
            <span>模型</span>
            <span>推理档</span>
            <span>启用</span>
          </div>
          <ul class="sa-list">
            <li v-for="row in filtered.custom" :key="String(row.id)" class="sa-row" :data-slug="row.slug">
              <button type="button" class="sa-row-hit" @click="openEdit(row)">
                <span class="sa-avatar" :style="{ '--sa-color': safeSubagentColor(row.color) }" aria-hidden="true">
                  {{ subagentInitial(row.name) }}
                </span>
                <span class="sa-main">
                  <span class="sa-top">
                    <b class="sa-name">{{ row.name }}</b>
                    <span class="sa-tag">{{ toolSummaryLabel(row) }}</span>
                  </span>
                  <span class="sa-desc-line">{{ row.description || '暂无说明' }}</span>
                  <span class="sa-mobile-meta">
                    <span><span class="sa-meta-label">模型</span>&nbsp;{{ modelOptionLabel(displayModelValue(row), row.modelName, models) }}</span>
                    <span class="sa-meta-sep" aria-hidden="true">&nbsp;·&nbsp;</span>
                    <span><span class="sa-meta-label">推理档</span>&nbsp;{{ thinkTierLabel(displayTierValue(row)) }}</span>
                  </span>
                </span>
              </button>
              <div class="sa-controls">
                <select
                  class="sa-select sa-model-select"
                  :value="displayModelValue(row)"
                  :disabled="!canManage || rowBusy[rowKey(row)] === true"
                  :aria-label="`${row.name} 模型`"
                  @change="onModelChange(row, $event)"
                >
                  <option value="">继承默认</option>
                  <option v-for="m in models" :key="String(m.configId)" :value="String(m.configId)">
                    {{ m.label || m.modelName }}
                  </option>
                  <option v-if="unlistedModel(row)" :value="String(row.modelConfigId)">
                    {{ modelOptionLabel(row.modelConfigId, row.modelName, []) }}
                  </option>
                </select>
                <select
                  class="sa-select sa-tier-select"
                  :value="displayTierValue(row)"
                  :disabled="!canManage || rowBusy[rowKey(row)] === true"
                  :aria-label="`${row.name} 推理档`"
                  @change="onTierChange(row, $event)"
                >
                  <option value="">继承默认</option>
                  <option v-for="t in THINK_TIER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</option>
                </select>
                <button
                  type="button"
                  class="sa-switch"
                  role="switch"
                  :aria-checked="displayEnabled(row) ? 'true' : 'false'"
                  :aria-label="`启用 ${row.name}`"
                  :disabled="!canManage || rowBusy[rowKey(row)] === true"
                  @click="onToggleRow(row)"
                >
                  <span class="sa-knob"></span>
                  <span class="sa-sr">{{ displayEnabled(row) ? '已启用' : '已停用' }}</span>
                </button>
                <button
                  v-if="canManage && !row.builtin"
                  type="button"
                  class="sa-row-del"
                  :disabled="rowBusy[rowKey(row)] === true"
                  :aria-label="`删除 ${row.name}`"
                  @click="onDeleteRow(row)"
                >
                  删除
                </button>
              </div>
              <p v-if="rowErrors[rowKey(row)]" class="sa-row-error" role="alert">{{ rowErrors[rowKey(row)] }}</p>
            </li>
          </ul>
        </section>

        <section v-if="filtered.builtin.length" class="sa-group" aria-label="内置子智能体">
          <h2 class="sa-group-title"><span class="sa-group-name">内置子智能体</span><span class="sa-group-count">&nbsp;· {{ filtered.builtin.length }}</span></h2>
          <div class="sa-col-head" aria-hidden="true">
            <span>子智能体</span>
            <span>模型</span>
            <span>推理档</span>
            <span>启用</span>
          </div>
          <ul class="sa-list">
            <li v-for="row in filtered.builtin" :key="String(row.id)" class="sa-row" :data-slug="row.slug">
              <button type="button" class="sa-row-hit" @click="openEdit(row)">
                <span class="sa-avatar" :style="{ '--sa-color': safeSubagentColor(row.color) }" aria-hidden="true">
                  {{ subagentInitial(row.name) }}
                </span>
                <span class="sa-main">
                  <span class="sa-top">
                    <b class="sa-name">{{ row.name }}</b>
                    <span class="sa-tag">{{ toolSummaryLabel(row) }}</span>
                  </span>
                  <span class="sa-desc-line">{{ row.description || '暂无说明' }}</span>
                  <span class="sa-mobile-meta">
                    <span><span class="sa-meta-label">模型</span>&nbsp;{{ modelOptionLabel(displayModelValue(row), row.modelName, models) }}</span>
                    <span class="sa-meta-sep" aria-hidden="true">&nbsp;·&nbsp;</span>
                    <span><span class="sa-meta-label">推理档</span>&nbsp;{{ thinkTierLabel(displayTierValue(row)) }}</span>
                  </span>
                </span>
              </button>
              <div class="sa-controls">
                <select
                  class="sa-select sa-model-select"
                  :value="displayModelValue(row)"
                  :disabled="!canManage || rowBusy[rowKey(row)] === true"
                  :aria-label="`${row.name} 模型`"
                  @change="onModelChange(row, $event)"
                >
                  <option value="">继承默认</option>
                  <option v-for="m in models" :key="String(m.configId)" :value="String(m.configId)">
                    {{ m.label || m.modelName }}
                  </option>
                  <option v-if="unlistedModel(row)" :value="String(row.modelConfigId)">
                    {{ modelOptionLabel(row.modelConfigId, row.modelName, []) }}
                  </option>
                </select>
                <select
                  class="sa-select sa-tier-select"
                  :value="displayTierValue(row)"
                  :disabled="!canManage || rowBusy[rowKey(row)] === true"
                  :aria-label="`${row.name} 推理档`"
                  @change="onTierChange(row, $event)"
                >
                  <option value="">继承默认</option>
                  <option v-for="t in THINK_TIER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</option>
                </select>
                <button
                  type="button"
                  class="sa-switch"
                  role="switch"
                  :aria-checked="displayEnabled(row) ? 'true' : 'false'"
                  :aria-label="`启用 ${row.name}`"
                  :disabled="!canManage || rowBusy[rowKey(row)] === true"
                  @click="onToggleRow(row)"
                >
                  <span class="sa-knob"></span>
                  <span class="sa-sr">{{ displayEnabled(row) ? '已启用' : '已停用' }}</span>
                </button>
              </div>
              <p v-if="rowErrors[rowKey(row)]" class="sa-row-error" role="alert">{{ rowErrors[rowKey(row)] }}</p>
            </li>
          </ul>
        </section>
        <p class="sa-inherit-note">『继承默认』= 跟随全局模型与推理档设置<span v-if="canManage" class="sa-inherit-admin">；要单独指定，直接在下拉里选</span>。</p>
      </template>

      <p v-if="!canManage" class="sa-readonly-note">当前为只读：可以查看清单与说明，不能新建或修改。</p>
    </template>

    <!-- 同页编辑表单（新建 / 编辑共用；内置仅模型/推理档/启用可改） -->
    <div v-else class="sa-form-view">
      <div class="sa-form-head">
        <div class="sa-form-crumb">
          子智能体 <span aria-hidden="true">›</span>
          {{ editorMode === 'create' ? '新建子智能体' : `${canManage ? '编辑' : '查看'}：${editingDef?.name || ''}` }}
        </div>
        <div v-if="canManage" class="sa-enabled-row">
          <span class="sa-label">启用</span>
          <button
            type="button"
            class="sa-switch sa-enabled-switch"
            role="switch"
            :aria-checked="form.enabled ? 'true' : 'false'"
            aria-label="启用子智能体"
            :disabled="formBusy"
            @click="form.enabled = !form.enabled"
          >
            <span class="sa-knob"></span>
            <span class="sa-sr">{{ form.enabled ? '已启用' : '已停用' }}</span>
          </button>
        </div>
      </div>

      <p v-if="isBuiltin" class="sa-builtin-note">
        {{ canManage ? '内置子智能体只能修改模型、推理档和启用状态；名称、颜色、描述、工具、系统提示词与注入项目约定不可改。' : '内置子智能体由管理员维护，这里只能查看。' }}
      </p>

      <div class="sa-form-grid">
        <label class="sa-field">
          <span class="sa-label">名称</span>
          <input v-model="form.name" class="sa-input sa-name-input" type="text" maxlength="40" placeholder="1–40 个字" :disabled="locked" />
        </label>
        <div class="sa-field">
          <span class="sa-label">颜色</span>
          <div class="sa-colors" role="radiogroup" aria-label="颜色">
            <button
              v-for="opt in SUBAGENT_COLOR_OPTIONS"
              :key="opt.value"
              type="button"
              class="sa-color-opt"
              role="radio"
              :aria-checked="form.color === opt.value ? 'true' : 'false'"
              :aria-label="`颜色 ${opt.label}`"
              :class="{ on: form.color === opt.value }"
              :style="{ '--sa-color': opt.value }"
              :disabled="locked"
              @click="selectColor(opt.value)"
            >
              {{ opt.label }}
            </button>
          </div>
        </div>
        <label class="sa-field">
          <span class="sa-label">模型</span>
          <select v-model="form.modelConfigId" class="sa-select sa-form-model" :disabled="!canManage">
            <option value="">继承默认</option>
            <option v-for="m in models" :key="String(m.configId)" :value="String(m.configId)">
              {{ m.label || m.modelName }}
            </option>
            <option v-if="formFallbackModel" :value="formFallbackModel.configId">{{ formFallbackModel.label }}</option>
          </select>
        </label>
        <label class="sa-field">
          <span class="sa-label">推理档</span>
          <select v-model="form.thinkTier" class="sa-select sa-form-tier" :disabled="!canManage">
            <option value="">继承默认</option>
            <option v-for="t in THINK_TIER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</option>
          </select>
        </label>
      </div>

      <label v-if="!locked" class="sa-field">
        <span class="sa-label">描述 <span class="sa-label-hint">给主助手看的简短说明（决定什么时候叫它）</span></span>
        <input
          v-model="form.description"
          class="sa-input sa-desc-input"
          type="text"
          maxlength="1024"
          placeholder="用一句话说清它负责什么"
        />
      </label>
      <div v-else class="sa-field">
        <span class="sa-label">描述 <span class="sa-label-hint">给主助手看的简短说明（决定什么时候叫它）</span></span>
        <p class="sa-desc-readonly">{{ form.description }}</p>
      </div>

      <div class="sa-field">
        <span class="sa-label">可用工具</span>
        <select v-model="form.toolsMode" class="sa-select sa-tools-mode" :disabled="locked" aria-label="可用工具模式">
          <option v-for="m in TOOLS_MODE_OPTIONS" :key="m.value" :value="m.value">{{ m.label }}</option>
        </select>
        <p v-if="form.toolsMode === 'all'" class="sa-hint">全部工具 = 主助手能用的工具里，允许子智能体用的那些（只减不增；execute 等脚本工具不会给子智能体用）。</p>
        <div v-else class="sa-tool-list">
          <label v-for="tool in toolOptions" :key="tool.name" class="sa-tool-check" :class="{ on: form.allowedTools.includes(tool.name) }">
            <input type="checkbox" :checked="form.allowedTools.includes(tool.name)" :disabled="locked" @change="onToggleTool(tool.name)" />
            <code>{{ tool.name }}</code>
            <span>{{ tool.label }}</span>
          </label>
        </div>
      </div>

      <label class="sa-field">
        <span class="sa-label">系统提示词</span>
        <textarea
          v-model="form.systemPrompt"
          class="sa-textarea sa-prompt-input"
          rows="5"
          maxlength="8000"
          :placeholder="canManage ? '写清角色、边界与输出要求（≤ 8000 字）' : undefined"
          :disabled="locked"
        ></textarea>
        <p v-if="!canManage" class="sa-hint">系统提示词正文仅管理员可见。</p>
      </label>

      <div class="sa-inject-row">
        <div class="sa-inject-main">
          <b>注入项目约定（AGENTS.md）</b>
          <span class="sa-hint">把当前项目约定快照带进子会话；默认关闭。</span>
        </div>
        <button
          type="button"
          class="sa-switch sa-conventions-switch"
          role="switch"
          :aria-checked="form.injectConventions ? 'true' : 'false'"
          aria-label="注入项目约定（AGENTS.md）"
          :disabled="locked"
          @click="form.injectConventions = !form.injectConventions"
        >
          <span class="sa-knob"></span>
          <span class="sa-sr">{{ form.injectConventions ? '已开启' : '已关闭' }}</span>
        </button>
      </div>

      <p v-if="formError" class="sa-form-error" role="alert">{{ formError }}</p>

      <div class="sa-form-foot">
        <button
          v-if="canManage && editorMode === 'edit' && editingDef && !editingDef.builtin"
          type="button"
          class="sa-form-del"
          :disabled="formBusy"
          @click="onDeleteFromForm"
        >
          删除
        </button>
        <span class="sa-form-spacer"></span>
        <button type="button" class="sa-cancel" :disabled="formBusy" @click="closeEditor">
          {{ canManage ? '取消' : '返回列表' }}
        </button>
        <button v-if="canManage" type="button" class="sa-save" :disabled="formBusy" @click="submitForm">
          {{ formBusy ? '保存中…' : '保存' }}
        </button>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 设置页「子智能体」分节（2026-12-19 子智能体 + 联网搜索批 Q2/Q5）。
 *
 * - 列表：搜索 + 分组（本租户自定义 / 内置）+ 行内模型 / 推理档 / 启停 / 删除（二次确认）；
 * - 同页编辑表单：名称、颜色 5 选、模型、推理档、描述、可用工具（全部/自定义清单）、
 *   系统提示词、注入项目约定（AGENTS.md）、启用；无试跑按钮；
 * - 内置行仅模型 / 推理档 / 启用可改，其余字段禁用并说明；自定义可增改停删；
 * - 成员只读：隐藏新建 / 删除 / 保存，输入与开关禁用（不显示顶部角色/作用域徽标）；
 * - 保存成功 toast「已保存，下一次派活生效」；保存 / 删除 / 开关失败给人话错误；
 * - 打开时并行加载 defs + options；写操作全部走 `@/api/smartdock/assistant/subagent`。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import {
  createSubagentDef,
  deleteSubagentDef,
  getSubagentDefs,
  getSubagentOptions,
  overrideSubagentDef,
  toggleSubagentDef,
  updateSubagentDef,
  type SubagentDefVo,
  type SubagentOptionsVo,
  type SubagentThinkTier
} from '@/api/smartdock/assistant/subagent';
import type { ScopeKey } from '@/utils/scopeContext';
import {
  SUBAGENT_COLOR_OPTIONS,
  THINK_TIER_OPTIONS,
  TOOLS_MODE_OPTIONS,
  buildSubagentDefBo,
  emptySubagentForm,
  filterSubagentDefs,
  modelOptionLabel,
  normalizeSubagentDefs,
  normalizeSubagentOptions,
  resolveToolOptions,
  safeSubagentColor,
  subagentDefToForm,
  subagentInitial,
  thinkTierLabel,
  toggleToolSelection,
  toolSummaryLabel,
  validateSubagentDefForm,
  type SubagentDefForm
} from './subagentSettings';

const props = defineProps<{
  scope?: ScopeKey;
  scopeEpoch?: number;
  canEdit?: boolean;
}>();

const canManage = computed(() => props.canEdit === true);

const loading = ref(false);
const loaded = ref(false);
const error = ref('');
const optionsNotice = ref('');
const query = ref('');
const defs = ref<{ custom: SubagentDefVo[]; builtin: SubagentDefVo[] }>({ custom: [], builtin: [] });
const options = ref<SubagentOptionsVo>({ models: [], tools: [] });

const models = computed(() => options.value.models);
const toolOptions = computed(() => resolveToolOptions(options.value.tools));

const filtered = computed(() => filterSubagentDefs(defs.value.custom, defs.value.builtin, query.value));
const totalCount = computed(() => defs.value.custom.length + defs.value.builtin.length);
const filteredTotal = computed(() => filtered.value.custom.length + filtered.value.builtin.length);

const rowBusy = reactive<Record<string, boolean>>({});
const rowErrors = reactive<Record<string, string>>({});
const rowEnabledOverrides = reactive<Record<string, boolean>>({});
const rowModelOverrides = reactive<Record<string, string>>({});
const rowTierOverrides = reactive<Record<string, SubagentThinkTier | ''>>({});

function rowKey(row: SubagentDefVo): string {
  return String(row.id);
}

function resolveErrorMessage(err: unknown, fallback: string): string {
  if (typeof err === 'string' && err.trim()) return err.trim();
  if (err && typeof err === 'object') {
    const e = err as {
      message?: unknown;
      msg?: unknown;
      response?: { data?: { msg?: unknown } };
    };
    const backendMsg = e.response?.data?.msg;
    if (typeof backendMsg === 'string' && backendMsg.trim()) return backendMsg.trim();
    if (typeof e.msg === 'string' && e.msg.trim()) return e.msg.trim();
    if (typeof e.message === 'string' && e.message.trim()) return e.message.trim();
  }
  return fallback;
}

/* ---------- 数据加载（打开时并行 defs + options） ---------- */

let loadSeq = 0;
let alive = true;

async function load() {
  const my = ++loadSeq;
  loading.value = true;
  error.value = '';
  optionsNotice.value = '';
  try {
    const [defsResult, optionsResult] = await Promise.allSettled([getSubagentDefs(), getSubagentOptions()]);
    if (!alive || my !== loadSeq) return;
    if (defsResult.status === 'rejected') {
      throw defsResult.reason ?? new Error('子智能体清单读取失败');
    }
    defs.value = normalizeSubagentDefs(defsResult.value);
    if (optionsResult.status === 'fulfilled') {
      options.value = normalizeSubagentOptions(optionsResult.value);
    } else {
      options.value = { models: [], tools: [] };
      optionsNotice.value = '模型选项没读出来，模型下拉只显示继承默认；工具清单使用默认安全带清单。';
    }
    for (const key of Object.keys(rowErrors)) delete rowErrors[key];
    for (const key of Object.keys(rowEnabledOverrides)) delete rowEnabledOverrides[key];
    for (const key of Object.keys(rowModelOverrides)) delete rowModelOverrides[key];
    for (const key of Object.keys(rowTierOverrides)) delete rowTierOverrides[key];
    loaded.value = true;
  } catch (e) {
    if (!alive || my !== loadSeq) return;
    loaded.value = false;
    error.value = resolveErrorMessage(e, '子智能体清单读取失败，请稍后重试');
  } finally {
    if (alive && my === loadSeq) loading.value = false;
  }
}

watch(
  () => [props.scope, props.scopeEpoch] as const,
  () => {
    editorMode.value = null;
    editingDef.value = null;
    formError.value = '';
    loaded.value = false;
    void load();
  }
);

onMounted(() => {
  void load();
});

onBeforeUnmount(() => {
  alive = false;
  loadSeq += 1;
});

/* ---------- 行内展示与写操作 ---------- */

function displayEnabled(row: SubagentDefVo): boolean {
  const key = rowKey(row);
  if (Object.prototype.hasOwnProperty.call(rowEnabledOverrides, key)) return rowEnabledOverrides[key];
  return row.enabled;
}

function displayModelValue(row: SubagentDefVo): string {
  const key = rowKey(row);
  if (Object.prototype.hasOwnProperty.call(rowModelOverrides, key)) return rowModelOverrides[key];
  return row.modelConfigId === null || row.modelConfigId === undefined ? '' : String(row.modelConfigId);
}

function displayTierValue(row: SubagentDefVo): SubagentThinkTier | '' {
  const key = rowKey(row);
  if (Object.prototype.hasOwnProperty.call(rowTierOverrides, key)) return rowTierOverrides[key];
  return row.thinkTier ?? '';
}

function unlistedModel(row: SubagentDefVo): boolean {
  const id = row.modelConfigId === null || row.modelConfigId === undefined ? '' : String(row.modelConfigId);
  if (!id) return false;
  return !options.value.models.some((m) => String(m.configId) === id);
}

async function onToggleRow(row: SubagentDefVo) {
  if (!canManage.value) return;
  const key = rowKey(row);
  if (rowBusy[key]) return;
  const prev = displayEnabled(row);
  const next = !prev;
  rowErrors[key] = '';
  rowEnabledOverrides[key] = next;
  rowBusy[key] = true;
  try {
    const saved = await toggleSubagentDef(row.id, next);
    row.enabled = saved?.enabled ?? next;
    delete rowEnabledOverrides[key];
  } catch (e) {
    rowEnabledOverrides[key] = prev;
    rowErrors[key] = resolveErrorMessage(e, '开关保存失败，请稍后重试');
  } finally {
    rowBusy[key] = false;
  }
}

async function applyOverride(row: SubagentDefVo, nextModel: string, nextTier: SubagentThinkTier | ''): Promise<boolean> {
  const key = rowKey(row);
  const prevModel = displayModelValue(row);
  const prevTier = displayTierValue(row);
  if (nextModel === prevModel && nextTier === prevTier) return true;
  rowErrors[key] = '';
  rowModelOverrides[key] = nextModel;
  rowTierOverrides[key] = nextTier;
  rowBusy[key] = true;
  try {
    const saved = await overrideSubagentDef(row.id, {
      modelConfigId: nextModel === '' ? null : nextModel,
      thinkTier: nextTier === '' ? null : nextTier
    });
    row.modelConfigId = saved?.modelConfigId ?? (nextModel === '' ? null : nextModel);
    row.thinkTier = saved?.thinkTier ?? (nextTier === '' ? null : nextTier);
    delete rowModelOverrides[key];
    delete rowTierOverrides[key];
    return true;
  } catch (e) {
    rowModelOverrides[key] = prevModel;
    rowTierOverrides[key] = prevTier;
    rowErrors[key] = resolveErrorMessage(e, '模型 / 推理档保存失败，请稍后重试');
    return false;
  } finally {
    rowBusy[key] = false;
  }
}

async function onModelChange(row: SubagentDefVo, ev: Event) {
  const target = ev.target as HTMLSelectElement;
  if (!canManage.value || rowBusy[rowKey(row)]) {
    target.value = displayModelValue(row);
    return;
  }
  const prev = displayModelValue(row);
  const next = target.value;
  const ok = await applyOverride(row, next, displayTierValue(row));
  if (!ok) target.value = prev;
}

async function onTierChange(row: SubagentDefVo, ev: Event) {
  const target = ev.target as HTMLSelectElement;
  if (!canManage.value || rowBusy[rowKey(row)]) {
    target.value = displayTierValue(row);
    return;
  }
  const prev = displayTierValue(row);
  const raw = target.value;
  const next: SubagentThinkTier | '' = raw === 'fast' || raw === 'balanced' || raw === 'deep' ? raw : '';
  const ok = await applyOverride(row, displayModelValue(row), next);
  if (!ok) target.value = prev;
}

async function confirmAndDelete(row: SubagentDefVo, fromForm: boolean) {
  if (!canManage.value || row.builtin) return;
  try {
    await ElMessageBox.confirm(`确定删除子智能体「${row.name}」吗？删除后主助手将不能再派它干活，保存的配置不可恢复。`, '删除子智能体', {
      type: 'warning',
      confirmButtonText: '删除',
      cancelButtonText: '取消'
    });
  } catch {
    return;
  }
  const key = rowKey(row);
  if (fromForm) formError.value = '';
  else rowErrors[key] = '';
  if (fromForm) formBusy.value = true;
  else rowBusy[key] = true;
  try {
    await deleteSubagentDef(row.id);
    ElMessage.success(`已删除「${row.name}」`);
    if (fromForm) closeEditor();
    await load();
  } catch (e) {
    const msg = resolveErrorMessage(e, '删除失败，请稍后重试');
    if (fromForm) formError.value = msg;
    else rowErrors[key] = msg;
  } finally {
    if (fromForm) formBusy.value = false;
    else rowBusy[key] = false;
  }
}

function onDeleteRow(row: SubagentDefVo) {
  void confirmAndDelete(row, false);
}

function onDeleteFromForm() {
  if (editingDef.value) void confirmAndDelete(editingDef.value, true);
}

/* ---------- 同页编辑表单 ---------- */

const editorMode = ref<'create' | 'edit' | null>(null);
const editingDef = ref<SubagentDefVo | null>(null);
const formBusy = ref(false);
const formError = ref('');
const form = reactive<SubagentDefForm>(emptySubagentForm());

const editorOpen = computed(() => editorMode.value !== null);
const isBuiltin = computed(() => editorMode.value === 'edit' && editingDef.value?.builtin === true);
const locked = computed(() => !canManage.value || isBuiltin.value);
const formFallbackModel = computed(() => {
  const id = form.modelConfigId;
  if (!id) return null;
  if (options.value.models.some((m) => String(m.configId) === id)) return null;
  return { configId: id, label: modelOptionLabel(id, editingDef.value?.modelName ?? null, []) };
});

function openCreate() {
  if (!canManage.value) return;
  editorMode.value = 'create';
  editingDef.value = null;
  Object.assign(form, emptySubagentForm());
  form.allowedTools = [];
  formError.value = '';
  formBusy.value = false;
}

function openEdit(row: SubagentDefVo) {
  editorMode.value = 'edit';
  editingDef.value = row;
  Object.assign(form, subagentDefToForm(row));
  form.allowedTools = [...row.allowedTools];
  formError.value = '';
  formBusy.value = false;
}

function closeEditor() {
  editorMode.value = null;
  editingDef.value = null;
  formError.value = '';
  formBusy.value = false;
}

function selectColor(value: string) {
  if (locked.value) return;
  form.color = value;
}

function onToggleTool(toolName: string) {
  if (locked.value) return;
  form.allowedTools = toggleToolSelection(form.allowedTools, toolName);
}

async function submitForm() {
  if (!canManage.value || formBusy.value) return;
  const validation = validateSubagentDefForm(form, editingDef.value);
  if (validation) {
    formError.value = validation;
    return;
  }
  formBusy.value = true;
  formError.value = '';
  try {
    const bo = buildSubagentDefBo(form, editingDef.value);
    if (editingDef.value) {
      await updateSubagentDef(editingDef.value.id, bo);
    } else {
      await createSubagentDef(bo);
    }
    ElMessage.success('已保存，下一次派活生效');
    closeEditor();
    await load();
  } catch (e) {
    formError.value = resolveErrorMessage(e, '保存失败，请稍后重试');
  } finally {
    formBusy.value = false;
  }
}
</script>

<style scoped lang="scss">
.sa-page {
  display: flex;
  flex-direction: column;
  gap: 10px;
  flex: 1;
  min-width: 0;
  min-height: 0;
  padding: 16px;
  overflow: auto;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.sa-hd {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.sa-hd-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;

  h1 {
    margin: 0;
    font-size: 26px;
    line-height: 34px;
    font-weight: 600;
    letter-spacing: -0.01em;
    color: var(--app-text);
  }
}
.sa-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
/* 手机档搜索框的图标外壳：桌面用 display:contents 让 input 仍按原布局参与，视觉零变化 */
.sa-search-field {
  display: contents;
}
.sa-search-ico {
  display: none;
}
.sa-search-input {
  flex: 1 1 200px;
  min-width: 0;
  max-width: 320px;
  padding: 7px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font: inherit;
  font-size: var(--dcs-font-base);

  &::placeholder {
    color: var(--app-faint);
  }
}
.sa-new-btn,
.sa-save {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  flex: none;
  padding: 7px 14px;
  border: 1px solid var(--app-text);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-text);
  color: var(--app-surface);
  font: inherit;
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  cursor: pointer;
  white-space: nowrap;

  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.sa-note {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.sa-state {
  margin: 0;
  padding: 12px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.sa-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 12px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  font-size: var(--dcs-font-xs);

  b {
    color: var(--app-text);
  }
  p {
    margin: 0;
    color: var(--app-muted);
    overflow-wrap: anywhere;
  }
}
.sa-retry,
.sa-cancel {
  padding: 5px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: var(--dcs-font-xs);
  cursor: pointer;
}
.sa-group {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.sa-group-title {
  display: flex;
  align-items: center;
  gap: 0;
  margin: 4px 0 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.sa-group-count {
  color: inherit;
  font-weight: inherit;
}
.sa-col-head {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 150px 88px 32px 40px;
  align-items: center;
  column-gap: 8px;
  min-width: 0;
  padding: 0 2px;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  line-height: 1.5;

  span:nth-child(4) {
    text-align: center;
  }
}
.sa-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
  border-top: 1px solid var(--app-rule);
}
.sa-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 150px 88px 32px 40px;
  align-items: center;
  column-gap: 8px;
  min-width: 0;
  padding: 10px 2px;
  border-bottom: 1px solid var(--app-rule);
}
.sa-row-hit {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  flex: 1 1 240px;
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:hover .sa-name,
  &:focus-visible .sa-name {
    color: var(--el-color-primary);
  }
  &:focus-visible {
    outline: 1px solid var(--el-color-primary);
    outline-offset: 2px;
    border-radius: var(--dcs-radius-sm);
  }
}
.sa-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 34px;
  height: 34px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: color-mix(in srgb, var(--sa-color, var(--app-raised)) 14%, var(--app-surface));
  color: var(--sa-color, var(--app-text));
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.sa-main {
  display: flex;
  flex-direction: column;
  gap: 3px;
  flex: 1;
  min-width: 0;
}
.sa-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.sa-name {
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.sa-tag {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sa-desc-line {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sa-mobile-meta {
  display: none;
  flex-wrap: wrap;
  gap: 4px;
  min-width: 0;
}
.sa-controls {
  display: contents;
  min-width: 0;
}
.sa-controls .sa-select {
  width: 100%;
}
.sa-select {
  max-width: 100%;
  padding: 4px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: var(--dcs-font-xs);
  min-width: 0;

  &:disabled {
    background: var(--app-ground);
    opacity: 0.7;
    cursor: not-allowed;
  }
}
.sa-model-select {
  max-width: 150px;
}
/* Q6：键盘聚焦时给输入框 / 文本域 / 下拉 / 搜索框补 2px 正文色焦点框；
   全局 index.scss 用 `outline: none !important` 屏蔽了 input/textarea，这里用同等优先级 + 更高选择器权重覆盖 */
.sa-search-input,
.sa-input,
.sa-textarea,
.sa-select {
  &:focus-visible {
    outline: 2px solid var(--app-text) !important;
    outline-offset: 2px;
  }
}
.sa-switch {
  position: relative;
  flex: none;
  width: 32px;
  height: 18px;
  padding: 0;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--app-raised);
  cursor: pointer;

  .sa-knob {
    position: absolute;
    top: 2px;
    left: 2px;
    width: 12px;
    height: 12px;
    border-radius: 999px;
    background: var(--app-muted);
    transition: transform 0.15s ease;
  }
  &[aria-checked='true'] {
    border-color: var(--app-text);
    background: var(--app-text);

    .sa-knob {
      transform: translateX(14px);
      background: var(--app-surface);
    }
  }
  &:disabled {
    opacity: 0.75;
    cursor: not-allowed;
  }
}
.sa-sr {
  position: absolute;
  width: 1px;
  height: 1px;
  overflow: hidden;
  clip-path: inset(50%);
  white-space: nowrap;
}
.sa-row-del {
  padding: 3px 6px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--el-color-danger);
  font: inherit;
  font-size: var(--dcs-font-xs);
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.sa-row-error,
.sa-form-error {
  grid-column: 1 / -1;
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sa-inherit-note {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sa-readonly-note {
  margin: 4px 0 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sa-form-view {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.sa-form-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.sa-form-crumb {
  flex: 1;
  min-width: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.sa-enabled-row {
  display: flex;
  align-items: center;
  gap: 6px;
}
.sa-builtin-note {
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
.sa-form-grid {
  display: grid;
  grid-template-columns: minmax(0, 2fr) minmax(0, 1.4fr) minmax(0, 1.2fr) minmax(0, 1.2fr);
  gap: 10px;
  min-width: 0;
}
.sa-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.sa-label {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.sa-label-hint {
  color: var(--app-faint);
  font-weight: 400;
}
.sa-input,
.sa-textarea {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: var(--dcs-font-base);

  &::placeholder {
    color: var(--app-faint);
  }
  &:disabled {
    background: var(--app-ground);
    opacity: 0.7;
    cursor: not-allowed;
  }
}
.sa-textarea {
  resize: vertical;
  line-height: 1.6;
}
.sa-desc-readonly {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  /* Q2：各行排匀，免得手机档最后一行只剩一个字（默认描述 26 个字，第一行排得下 25 个）。
     Chromium 156 实测（手机档 324px 宽、13px 字）：6 行及以内排匀，7 行起按普通排法；别的宽度 / 字号 / 内核没量过 */
  text-wrap: balance;
  opacity: 0.7;
}
.sa-colors {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}
.sa-color-opt {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  padding: 0;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: color-mix(in srgb, var(--sa-color, var(--app-raised)) 16%, var(--app-surface));
  color: var(--sa-color, var(--app-text));
  font: inherit;
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  cursor: pointer;

  &.on {
    outline: 2px solid var(--app-text);
    outline-offset: 1px;
  }
  &:disabled {
    opacity: 0.6;
    cursor: not-allowed;
  }
}
.sa-hint {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sa-tool-list {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}
.sa-tool-check {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 4px 8px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  cursor: pointer;

  code {
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
  &.on {
    border-color: var(--app-text);
    color: var(--app-text);
  }
  input:disabled + code {
    opacity: 0.7;
  }
}
.sa-inject-row {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);
}
.sa-inject-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1;
  min-width: 0;

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-base);
  }
}
.sa-form-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);
}
.sa-form-spacer {
  flex: 1;
}
.sa-form-del {
  padding: 5px 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--el-color-danger);
  font: inherit;
  font-size: var(--dcs-font-xs);
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
@media (max-width: 900px) {
  .sa-form-grid {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  }
}
@media (max-width: 640px) {
  /* 2026-12-19 设置页手机档 v2（Q3-1 / Q4-1 / Q5-1）：只在 <640 生效，641–1440 桌面不动 */
  .sa-page {
    position: relative;
    gap: 10px;
    padding: 16px 16px 18px;
    background: var(--color-background, var(--app-ground));
    overflow-x: hidden;
  }
  .sa-hd {
    gap: 4px;
  }
  .sa-hd-top {
    min-height: 34px;
    padding-right: 142px;
    align-items: center;
    flex-wrap: nowrap;
    h1 {
      color: var(--color-foreground, var(--app-text));
      font-size: var(--dcs-font-2xl);
      line-height: 28px;
      font-weight: 600;
      letter-spacing: -0.01em;
    }
  }
  .sa-bar {
    display: block;
  }
  .sa-search-field {
    display: flex;
    align-items: center;
    gap: 8px;
    width: 100%;
    height: 38px;
    min-width: 0;
    padding: 0 10px 0 11px;
    border: 1px solid var(--color-border, var(--app-border));
    border-radius: var(--dcs-radius-md);
    background: var(--color-card, var(--app-surface));
    color: var(--color-foreground-subtle, var(--app-muted));
  }
  .sa-search-ico {
    display: inline-flex;
    align-items: center;
    flex: none;
    color: var(--color-foreground-subtle, var(--app-muted));
  }
  .sa-search-input {
    display: block;
    flex: 1;
    width: 100%;
    height: 100%;
    max-width: none;
    min-width: 0;
    padding: 0;
    border: 0;
    border-radius: var(--dcs-radius-xs);
    background: transparent;
    color: var(--color-foreground, var(--app-text));
    font-size: var(--dcs-font-base);
    line-height: 20px;

    &::placeholder {
      color: var(--color-foreground-subtle, var(--app-muted));
    }
  }
  /* Q6 手机档：焦点框套住整个搜索框（外层带边框的容器，含放大镜图标）。容器看不到里层输入框的 :focus-visible
     （仓里声明支持的浏览器不许用 :has()），而文本输入框只要有焦点、浏览器就按 :focus-visible 处理，所以这里用容器的
     :focus-within 效果等价。里层输入框自己的框压掉——不然会画在无边框的输入框上、压到容器边框外（审查回修 P2-4） */
  .sa-search-field:focus-within {
    outline: 2px solid var(--app-text);
    outline-offset: 2px;
  }
  .sa-search-field .sa-search-input:focus-visible {
    outline: none !important;
  }
  /* iOS Safari 输入框 <16px 聚焦会自动放大页面；只在 iOS 上抬到 16px，保持其它手机档视觉与板面一致 */
  @supports (-webkit-touch-callout: none) {
    .sa-search-input {
      font-size: calc(var(--dcs-font-base) + 3px);
      line-height: 22px;
    }
  }
  .sa-new-btn {
    position: absolute;
    top: 16px;
    right: 16px;
    z-index: 2;
    height: 34px;
    padding: 0 12px;
    border-radius: var(--dcs-radius-md);
    font-size: var(--dcs-font-base);
    font-weight: 500;
  }
  .sa-note {
    padding: 8px 10px;
  }
  .sa-state {
    margin: 0;
    padding: 36px 16px;
    border: 1px dashed var(--color-border, var(--app-border));
    border-radius: var(--dcs-radius-lg);
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-base);
    line-height: 1.5;
    text-align: center;
  }
  .sa-error {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: start;
    column-gap: 10px;
    row-gap: 2px;
    margin: 0;
    padding: 10px 8px 10px 12px;
    border: 1px solid color-mix(in srgb, var(--color-destructive, #e03131) 30%, transparent);
    border-radius: var(--dcs-radius-md);
    background: var(--color-destructive-surface, rgb(224 49 49 / 10%));
    color: var(--color-destructive-surface-foreground, #b42020);
    font-size: var(--dcs-font-xs);

    b {
      grid-column: 1;
      grid-row: 1;
      color: inherit;
      font-size: var(--dcs-font-base);
      line-height: 1.45;
      font-weight: 600;
    }
    p {
      grid-column: 1;
      grid-row: 2;
      margin: 0;
      color: inherit;
      font-size: var(--dcs-font-xs);
      line-height: 1.5;
      opacity: 0.92;
      overflow-wrap: anywhere;
    }
  }
  .sa-retry {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    grid-column: 2;
    grid-row: 1 / span 2;
    align-self: center;
    min-width: 44px;
    min-height: 44px;
    padding: 0 8px;
    border: 0;
    border-radius: var(--dcs-radius-sm);
    background: transparent;
    color: inherit;
    font-size: var(--dcs-font-xs);
    font-weight: 500;
  }
  .sa-group {
    gap: 6px;
  }
  .sa-col-head {
    display: none;
  }
  .sa-group-title {
    margin: 4px 0 0;
    color: var(--color-foreground, var(--app-text));
    font-size: var(--dcs-font-base);
    line-height: 1.6;
    font-weight: 500;
  }
  .sa-group-count {
    color: var(--color-foreground-subtlest, var(--app-faint));
    font-weight: 400;
  }
  .sa-list {
    margin: 0;
    padding: 0;
    border-top: 0;
    border-radius: var(--dcs-radius-lg);
    background: var(--color-surface, rgb(13 13 13 / 3%));
    overflow: hidden;
  }
  .sa-row {
    display: grid;
    grid-template-columns: minmax(0, 1fr) 44px;
    align-items: center;
    gap: 0;
    padding: 0;
    border-bottom: 0;
    flex-wrap: nowrap;
    min-width: 0;
  }
  .sa-row + .sa-row {
    border-top: 1px solid var(--color-hover, rgb(13 13 13 / 5%));
  }
  .sa-row-hit {
    display: grid;
    grid-template-columns: 36px minmax(0, 1fr);
    align-items: center;
    gap: 12px;
    flex: none;
    width: 100%;
    min-height: 72px;
    padding: 12px 4px 12px 14px;
    border-radius: var(--dcs-radius-xs);
    text-align: left;

    &:hover .sa-name,
    &:focus-visible .sa-name {
      color: var(--color-foreground, var(--app-text));
    }
    &:focus-visible {
      outline: 2px solid var(--color-foreground, var(--app-text));
      outline-offset: -2px;
      border-radius: var(--dcs-radius-xs);
    }
  }
  .sa-avatar {
    width: 36px;
    height: 36px;
    border: 0;
    border-radius: var(--dcs-radius-md);
    background: var(--app-ground);
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-base);
    line-height: 1;
    font-weight: 600;
  }
  .sa-main {
    gap: 2px;
    min-width: 0;
  }
  .sa-top {
    gap: 6px;
    min-width: 0;
  }
  .sa-name {
    color: var(--color-foreground, var(--app-text));
    font-size: var(--dcs-font-lg);
    line-height: 20px;
    font-weight: 500;
    overflow-wrap: anywhere;
  }
  .sa-tag {
    display: inline-flex;
    align-items: center;
    min-height: 20px;
    max-width: 100%;
    padding: 0 6px;
    border: 1px solid var(--color-border, var(--app-border));
    border-radius: var(--dcs-radius-sm);
    background: transparent;
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-xs);
    line-height: 1.3;
    white-space: nowrap;
  }
  .sa-desc-line {
    margin-top: 2px;
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-xs);
    line-height: 1.5;
    overflow-wrap: anywhere;
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
  }
  .sa-mobile-meta {
    display: flex;
    align-items: center;
    gap: 0;
    margin-top: 3px;
    min-width: 0;
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-xs);
    line-height: 1.4;
    white-space: nowrap;
  }
  .sa-mobile-meta > span {
    min-width: 0;
  }
  /* 模型名过长时只让「模型 …」这一段省略；分隔点与「推理档 …」保持可见 */
  .sa-mobile-meta > span:first-child {
    flex: 0 1 auto;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  .sa-mobile-meta > .sa-meta-sep {
    flex: none;
  }
  .sa-mobile-meta > span:last-child {
    flex: none;
  }
  .sa-meta-sep {
    color: var(--color-foreground-subtlest, var(--app-faint));
  }
  .sa-controls {
    display: flex;
    align-items: center;
    justify-content: center;
    flex: none;
    width: 44px;
    height: 44px;
    margin: 0;
    padding: 0;
    gap: 0;
  }
  .sa-controls .sa-select,
  .sa-controls .sa-row-del {
    display: none;
  }
  .sa-switch {
    position: relative;
    flex: none;
    width: 44px;
    height: 44px;
    padding: 0;
    border: 0;
    border-radius: 999px;
    background: transparent;
    cursor: pointer;
  }
  .sa-switch::before {
    content: '';
    position: absolute;
    left: 6px;
    top: 13px;
    width: 32px;
    height: 18px;
    border-radius: 999px;
    background: color-mix(in srgb, var(--color-primary, #000000) 30%, transparent);
    transition: background-color 0.15s ease;
  }
  .sa-switch .sa-knob {
    position: absolute;
    left: 7px;
    top: 14px;
    width: 16px;
    height: 16px;
    border-radius: 999px;
    background: var(--color-primary-foreground, #ffffff);
    box-shadow: 0 1px 1px rgb(0 0 0 / 16%);
    transition: transform 0.15s ease;
  }
  .sa-switch[aria-checked='true'] {
    border-color: transparent;
    background: transparent;
  }
  .sa-switch[aria-checked='true']::before {
    background: var(--color-primary, var(--app-text));
  }
  .sa-switch[aria-checked='true'] .sa-knob {
    transform: translateX(14px);
    background: var(--color-primary-foreground, #ffffff);
  }
  .sa-switch:disabled {
    opacity: 0.75;
    cursor: not-allowed;
  }
  .sa-row-error {
    grid-column: 1 / -1;
    margin: 0;
    padding: 0 14px 10px;
  }
  .sa-inherit-admin {
    display: none;
  }
  .sa-readonly-note {
    margin: 4px 0 0;
    padding: 10px 12px;
    border-color: var(--color-border, var(--app-border));
    border-radius: var(--dcs-radius-md);
    background: var(--color-surface, var(--app-ground));
    color: var(--color-foreground-subtle, var(--app-muted));
    font-size: var(--dcs-font-xs);
    line-height: 1.55;
  }
  .sa-form-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
