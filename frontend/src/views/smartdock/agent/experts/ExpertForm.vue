<template>
  <form ref="formRef" class="ef-form" @submit.prevent>
    <header class="ef-head">
      <button type="button" class="ef-back" aria-label="返回专家列表" @click="emit('cancel')">
        <IconSpan name="arrow-left" :size="16" />
      </button>
      <div class="ef-head-tx">
        <h2 class="ef-title">{{ detail ? '编辑专家' : '新建专家' }}</h2>
        <p class="ef-head-sub">
          <template v-if="detail">{{ detail.name }}<template v-if="statusText"> · {{ statusText }}</template></template>
          <template v-else>保存草稿后可继续编辑，提交审核通过后向同事共享</template>
        </p>
      </div>
      <ExpertAvatar class="ef-av" :name="form.name" :color="form.color" :icon="form.icon" :size="28" />
    </header>

    <p v-if="showPendingNotice" class="ef-notice" role="status">保存后会回到待审核，审核通过前大家暂时用不了这位专家</p>

    <div class="ef-layout">
    <div class="ef-body">
      <section class="ef-sec" aria-labelledby="ef-sec-basic">
        <div class="ef-sec-hd">
          <h3 id="ef-sec-basic">基本信息</h3>
          <p>名称、头像、标签和示例问法</p>
        </div>

        <div class="ef-grid ef-grid-2">
      <div class="ef-field">
        <label class="ef-label" for="ef-name">名称</label>
        <input id="ef-name" v-model="form.name" class="ef-input" :class="{ 'is-invalid': !!errors.name }" data-field="name" type="text" maxlength="30" placeholder="专家名称（必填，≤30 字）" :disabled="readonly" />
        <p v-if="errors.name" class="ef-err" data-field="name">{{ errors.name }}</p>
      </div>

      <div class="ef-field">
        <label class="ef-label" for="ef-category">分类</label>
        <input
          id="ef-category"
          v-model="form.category"
          class="ef-input"
          :class="{ 'is-invalid': !!errors.category }"
          data-field="category"
          type="text"
          list="ef-category-list"
          maxlength="32"
          placeholder="选择已有分类或输入新分类（≤32 字）"
          :disabled="readonly"
        />
        <datalist id="ef-category-list">
          <option v-for="c in categories" :key="c" :value="c" />
        </datalist>
        <p v-if="errors.category" class="ef-err" data-field="category">{{ errors.category }}</p>
      </div>
    </div>

    <div class="ef-field">
      <span class="ef-label">头像</span>
      <div class="ef-avatar-row">
        <ExpertAvatar :name="form.name" :color="form.color" :icon="form.icon" :size="36" />
        <div class="ef-avatar-tx">
          <b class="ef-avatar-title">{{ iconLabel || '未选择（默认色块 + 名字首字）' }}</b>
          <span class="ef-avatar-hint">不选图标时显示色块 + 名字首字</span>
        </div>
        <div class="ef-avatar-ops">
          <button type="button" class="ef-avatar-btn ef-icon-pick" :disabled="readonly" @click="iconPickerOpen = true">
            <IconSpan name="image" :size="13" />
            选择图标
          </button>
          <button type="button" class="ef-avatar-btn ef-icon-reset" :disabled="readonly || !iconLabel" @click="resetExpertIcon">恢复默认</button>
        </div>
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
          :disabled="readonly"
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
        :disabled="readonly"
        @keydown.enter.prevent="onTagEnter"
      />
      <div v-if="form.tags.length" class="ef-tags" aria-label="已添加标签">
        <span v-for="t in form.tags" :key="t" class="ef-tag">
          {{ t }}
          <button type="button" class="ef-tag-x" :aria-label="`移除标签 ${t}`" :disabled="readonly" @click="removeTag(t)">×</button>
        </span>
      </div>
      <p v-if="errors.tags || tagError" class="ef-err" data-field="tags">{{ errors.tags || tagError }}</p>
    </div>

        <div class="ef-grid ef-grid-2">
          <div class="ef-field">
            <label class="ef-label" for="ef-quick">示例问法</label>
            <textarea
              id="ef-quick"
              v-model="form.quickPrompts"
              class="ef-textarea"
              :class="{ 'is-invalid': !!errors.quickPrompts }"
              data-field="quickPrompts"
              rows="4"
              placeholder="每行一条，最多 5 条"
              :disabled="readonly"
            ></textarea>
            <p v-if="errors.quickPrompts" class="ef-err" data-field="quickPrompts">{{ errors.quickPrompts }}</p>
          </div>

          <div class="ef-field">
            <label class="ef-label" for="ef-desc">简介</label>
            <textarea id="ef-desc" v-model="form.description" class="ef-textarea" :class="{ 'is-invalid': !!errors.description }" data-field="description" rows="2" maxlength="120" placeholder="一句话说清这位专家做什么（≤120 字）" :disabled="readonly"></textarea>
            <p v-if="errors.description" class="ef-err" data-field="description">{{ errors.description }}</p>
          </div>
        </div>
      </section>

      <section class="ef-sec" aria-labelledby="ef-sec-persona">
        <div class="ef-sec-hd">
          <h3 id="ef-sec-persona">人设与能力</h3>
          <p>角色边界与运行方式</p>
        </div>

        <div class="ef-field">
          <label class="ef-label" for="ef-system">人设</label>
      <textarea
        id="ef-system"
        v-model="form.systemPrompt"
        class="ef-textarea ef-system"
        :class="{ 'is-invalid': !!errors.systemPrompt }"
        data-field="systemPrompt"
        rows="8"
        maxlength="4000"
        placeholder="写清角色、边界与输出要求（必填，≤4000 字）"
        :disabled="readonly"
      ></textarea>
      <div class="ef-system-foot">
        <span class="ef-count">{{ form.systemPrompt.length }} / 4000 字</span>
        <span v-if="templateFilled" class="ef-tpl-note">· 已按四段模板填入</span>
      </div>
      <p v-if="errors.systemPrompt" class="ef-err" data-field="systemPrompt">{{ errors.systemPrompt }}</p>
    </div>

        <div class="ef-grid ef-grid-2">
          <div class="ef-field">
            <label class="ef-label" for="ef-model">模型</label>
            <select id="ef-model" v-model="form.modelConfigId" class="ef-input ef-model" :disabled="readonly">
              <option value="">继承默认</option>
              <option v-for="m in modelOptions" :key="String(m.configId)" :value="String(m.configId)">{{ m.label || m.modelName }}</option>
              <option v-if="modelFallback" :value="form.modelConfigId">{{ modelFallback }}</option>
            </select>
          </div>
          <div class="ef-field">
            <label class="ef-label" for="ef-tier">推理档位</label>
            <select id="ef-tier" v-model="form.thinkTier" class="ef-input ef-tier" :disabled="readonly">
              <option value="">继承默认</option>
              <option v-for="t in THINK_TIER_OPTIONS" :key="t.value" :value="t.value">{{ t.label }}</option>
            </select>
          </div>
        </div>

        <div class="ef-field">
          <label class="ef-label" for="ef-tools">工具</label>
          <select id="ef-tools" v-model="form.toolsMode" class="ef-input ef-tools-mode" :disabled="readonly">
            <option value="all">全部工具</option>
            <option value="readonly">仅只读</option>
            <option value="custom">自定义白名单</option>
          </select>
        </div>

        <div v-if="form.toolsMode === 'custom'" class="ef-field">
          <span class="ef-label">自定义工具白名单</span>
          <div class="ef-tool-list">
            <label v-for="tool in toolOptions" :key="tool.name" class="ef-tool-check" :class="{ on: form.allowedTools.includes(tool.name) }">
              <input type="checkbox" :checked="form.allowedTools.includes(tool.name)" :disabled="readonly" @change="toggleTool(tool.name)" />
              <code>{{ tool.name }}</code>
              <span>{{ tool.label }}</span>
            </label>
          </div>
          <p v-if="errors.allowedTools" class="ef-err" data-field="allowedTools">{{ errors.allowedTools }}</p>
        </div>

        <p v-if="saveError" class="ef-error" role="alert">{{ saveError }}</p>
      </section>

      <section class="ef-sec ef-kb-sec" aria-labelledby="ef-sec-kb">
        <div class="ef-sec-hd">
          <h3 id="ef-sec-kb">知识来源</h3>
          <p>让这位专家在回答前查指定的知识库</p>
        </div>

        <div
          v-if="cautiousExpert && cautiousKbEnforced"
          class="ef-kb-cautious"
          data-cautious-kb
          :data-cautious-kb-ok="cautiousKbOk ? 'true' : 'false'"
        >
          <b>审慎专家知识库要求</b>
          <p>
            需绑定知识库并选择「不回答并提示稍后重试」
            <span class="ef-kb-cautious-state">{{ cautiousKbOk ? '已满足' : '尚未满足' }}</span>
          </p>
        </div>
        <p
          v-else-if="cautiousExpert && !cautiousKbEnforced"
          class="ef-kb-cautious ef-kb-cautious-legacy"
          data-cautious-legacy
        >
          存量审慎专家暂不强制执行：升级并绑定知识库后强制生效。
        </p>

        <p v-if="readonly" class="ef-kb-readonly" data-kb-readonly>{{ kbReadonlySummary }}</p>

        <template v-else>
          <p v-if="kbConnectionLoading" class="ef-kb-state" data-kb-state="loading">正在读取知识库配置…</p>

          <div v-else-if="kbConnectionError" class="ef-kb-state ef-kb-error" role="alert">
            <span>{{ kbConnectionError }}</span>
            <button type="button" class="ef-avatar-btn ef-kb-retry" @click="loadKb">重试</button>
          </div>

          <p v-else-if="!kbConfigured" class="ef-kb-state" data-kb-state="unconfigured">管理员尚未配置知识库</p>

          <template v-else>
            <label class="ef-kb-toggle">
              <input v-model="form.kb.enabled" type="checkbox" data-field="kbEnabled" />
              <span>启用知识来源</span>
            </label>

            <div v-if="form.kb.enabled" class="ef-kb-fields">
              <div class="ef-field">
                <label class="ef-label" for="ef-kb-connection">连接</label>
                <select
                  id="ef-kb-connection"
                  v-model="form.kb.connectionId"
                  class="ef-input ef-kb-connection"
                  data-field="kbConnectionId"
                >
                  <option value="">请选择连接</option>
                  <option v-if="kbConnection" :value="kbConnection.id">{{ kbConnectionText }}</option>
                </select>
                <p v-if="errors.kbConnectionId" class="ef-err" data-field="kbConnectionId">{{ errors.kbConnectionId }}</p>
              </div>

              <div class="ef-field">
                <span class="ef-label">可查询的知识库</span>
                <p v-if="kbListLoading" class="ef-kb-state" data-kb-state="list-loading">正在读取可用知识库…</p>
                <div v-else-if="kbListError" class="ef-kb-state ef-kb-error" role="alert">
                  <span>{{ kbListError }}</span>
                  <button type="button" class="ef-avatar-btn ef-kb-list-retry" @click="loadKbList">重试</button>
                </div>
                <p v-else-if="visibleKbList.length === 0" class="ef-kb-state" data-kb-state="list-empty">暂无可用的知识库，请联系管理员</p>
                <div v-else class="ef-kb-list">
                  <label
                    v-for="kb in visibleKbList"
                    :key="kb.id"
                    class="ef-kb-check"
                    :class="{ on: form.kb.kbIds.includes(kb.id) }"
                  >
                    <input
                      type="checkbox"
                      :checked="form.kb.kbIds.includes(kb.id)"
                      :data-kb-id="kb.id"
                      data-field="kbIds"
                      @change="toggleKb(kb.id)"
                    />
                    <span class="ef-kb-name">{{ kb.name }}</span>
                    <span v-if="kb.documentCount !== null" class="ef-kb-count">{{ kb.documentCount }} 份</span>
                  </label>
                </div>
                <p v-if="errors.kbIds" class="ef-err" data-field="kbIds">{{ errors.kbIds }}</p>
              </div>

              <div class="ef-grid ef-grid-3">
                <div class="ef-field">
                  <label class="ef-label" for="ef-kb-topk">每次最多取</label>
                  <input
                    id="ef-kb-topk"
                    v-model="form.kb.topK"
                    class="ef-input"
                    data-field="kbTopK"
                    type="number"
                    min="1"
                    max="10"
                    step="1"
                  />
                  <p v-if="errors.kbTopK" class="ef-err" data-field="kbTopK">{{ errors.kbTopK }}</p>
                </div>
                <div class="ef-field">
                  <label class="ef-label" for="ef-kb-threshold">相似度门槛</label>
                  <input
                    id="ef-kb-threshold"
                    v-model="form.kb.scoreThreshold"
                    class="ef-input"
                    data-field="kbScoreThreshold"
                    type="number"
                    min="0"
                    max="1"
                    step="0.05"
                  />
                  <p v-if="errors.kbScoreThreshold" class="ef-err" data-field="kbScoreThreshold">{{ errors.kbScoreThreshold }}</p>
                </div>
                <div class="ef-field">
                  <label class="ef-label" for="ef-kb-policy">故障策略</label>
                  <select id="ef-kb-policy" v-model="form.kb.failurePolicy" class="ef-input" data-field="kbFailurePolicy">
                    <option value="DEGRADE">知识库不可用时继续回答并说明</option>
                    <option value="BLOCK">不回答并提示稍后重试</option>
                  </select>
                  <p v-if="errors.kbFailurePolicy" class="ef-err" data-field="kbFailurePolicy">{{ errors.kbFailurePolicy }}</p>
                </div>
              </div>
            </div>
          </template>
        </template>
        <p v-if="kbConfigured && !readonly" class="ef-kb-note" data-kb-note>
          <b>审核与生效</b>
          知识来源会随专家一起进入审核：已共享的专家修改后回到待审核，审核通过后新配置才生效。
        </p>
      </section>
    </div>

      <aside v-if="!readonly" class="ef-tpl" aria-label="人设四段模板">
        <div class="ef-tpl-card">
          <div class="ef-tpl-hd">
            <h3>人设四段模板</h3>
            <p>照着填，比对着空白框发呆快得多</p>
          </div>
          <ol class="ef-tpl-list">
            <li><b>① 你是谁</b><span>你的角色与专业背景</span></li>
            <li><b>② 做什么</b><span>负责处理哪类任务</span></li>
            <li><b>③ 边界</b><span>哪些情况先别下结论</span></li>
            <li><b>④ 输出</b><span>格式、长度与语气</span></li>
          </ol>
          <button type="button" class="ef-tpl-fill" :disabled="readonly" @click="fillTemplate">
            <IconSpan name="pencil" :size="13" /> 填入四段模板
          </button>
        </div>
      </aside>
    </div>

    <footer class="ef-foot">
      <p class="ef-foot-hint">草稿保存后可继续编辑，提交后进入待审核</p>
      <div class="ef-foot-ops">
        <button type="button" class="ef-btn ef-cancel" :disabled="busy" @click="emit('cancel')">取消</button>
        <template v-if="!readonly">
          <button type="button" class="ef-btn ef-save" :disabled="busy" @click="onSave(false)">{{ busy ? '保存中…' : '保存草稿' }}</button>
          <button type="button" class="ef-btn ef-submit" :disabled="busy" @click="onSave(true)">保存并提交审核</button>
        </template>
      </div>
    </footer>

    <ProjectIconPicker
      v-model:visible="iconPickerOpen"
      :folder="iconPickerFolder"
      :apply-icon="applyExpertIcon"
      @applied="onIconApplied"
    />
  </form>
</template>

<script setup lang="ts">
/**
 * 专家页内表单（2026-12-22 工单 D）：
 * 新建 / 编辑共用；不弹对话框；校验失败逐字段红字提示且不发请求。
 * 请求体只含契约字段（不带 ownerId / publishStatus / version），编辑时才带 lockVersion。
 * 编辑已共享 / 已停用专家时顶部提示「保存后会回到待审核，审核通过前大家暂时用不了这位专家」。
 * 模型与工具选项来自现有 GET /assistant/subagent/defs/options。
 * 头像图标（2026-12-22 专家二期 Q1-1 / Q2-1 / Q3-1）：头像块可打开图标选择弹框（复用 ProjectIconPicker，
 * 不改其组件；标题沿用「项目图标 · 专家名」）；「恢复默认」清空图标（无图标时禁用）；保存时 icon 始终随请求体提交。
 * 知识来源（2026-12-23 二期之二 Q3-1 / Q6-1）：连接 / 可用知识库 / 每次最多取 / 相似度门槛 / 故障策略；
 * 启用且选库才提交 kbBinding，否则提交 null；成员只读时只展示概要、不渲染写控件。
 */
import { computed, nextTick, reactive, ref, watch } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ExpertAvatar from '@/components/Assistant/ExpertAvatar.vue';
import ProjectIconPicker from '@/components/Assistant/ProjectIconPicker.vue';
import {
  EXPERT_COLOR_OPTIONS,
  addExpertTag,
  buildExpertBo,
  createExpert,
  emptyExpertForm,
  expertAvatarBg,
  expertBadgeText,
  expertDetailToForm,
  expertIconLabel,
  expertSaveErrorMessage,
  kbBindingSummary,
  kbConnectionLabel,
  pruneKbBindingToVisible,
  normalizeKbConnection,
  normalizeKbKnowledgeBases,
  submitExpert,
  updateExpert,
  validateExpertForm,
  type ExpertDetailVo,
  type ExpertFormErrors,
  type ExpertFormModel,
  type ExpertKbConnectionView,
  type ExpertKbKnowledgeBaseView,
  type ExpertThinkTier
} from '@/api/smartdock/assistant/expert';
import { getKbConnection, listKbKnowledgeBases } from '@/api/smartdock/assistant/knowledge';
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
  /** 只读展示（成员 / 无编辑权）：不渲染可交互写控件，也不加载知识库配置 */
  readonly?: boolean;
}>();

const emit = defineEmits<{
  saved: [detail: ExpertDetailVo | null];
  cancel: [];
}>();

const form = reactive<ExpertFormModel>(props.detail ? expertDetailToForm(props.detail) : emptyExpertForm());
const formRef = ref<HTMLFormElement | null>(null);
const errors = reactive<ExpertFormErrors>({});
/** 四段模板（2026-12-25 设计板 Q6 方案一）：点右侧卡片一键填入；已有内容时追加在后，不覆盖用户原稿。 */
const SYSTEM_TEMPLATE = [
  '你是……（写清角色与专业背景）。',
  '你负责……（写清处理哪类任务、面对什么输入）。',
  '边界：遇到信息不足或超出职责的情况，先说明「需人工确认」，不要猜测。',
  '输出：……（写清格式、长度与语气）。'
].join('\n');
const templateFilled = computed(() => (form.systemPrompt || '').trim() === SYSTEM_TEMPLATE);

function fillTemplate() {
  if (props.readonly) return;
  const cur = (form.systemPrompt || '').trim();
  form.systemPrompt = cur && cur !== SYSTEM_TEMPLATE ? `${cur}\n\n${SYSTEM_TEMPLATE}` : SYSTEM_TEMPLATE;
  delete errors.systemPrompt;
}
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

/** 审慎专家知识库状态提示（W6 F1；板 Q5-1）：只对审慎专家显示，非审慎不显示这些额外文案 */
const cautiousExpert = computed(() => props.detail?.cautious === true);
const cautiousKbEnforced = computed(() => props.detail?.kbEnforced === true);
const cautiousKbOk = computed(() => {
  const kb = form.kb;
  const kbIds = Array.isArray(kb.kbIds) ? kb.kbIds.filter((x) => String(x ?? '').trim() !== '') : [];
  const conn = kbConnection.value;
  const connectionId = String(kb.connectionId ?? '').trim();
  const allowed = Array.isArray(conn?.allowedKbIds) ? conn!.allowedKbIds! : [];
  const idsAllowed = conn !== null && allowed.length > 0 && kbIds.every((id) => allowed.includes(String(id)));
  return kb.enabled === true && kbIds.length > 0 && kb.failurePolicy === 'BLOCK'
    && connectionId !== '' && conn !== null && conn.id === connectionId
    && conn.enabled === true && idsAllowed;
});

const statusText = computed(() => (props.detail ? expertBadgeText(props.detail.publishStatus) : ''));

watch(
  () => props.detail,
  (d) => {
    Object.assign(form, d ? expertDetailToForm(d) : emptyExpertForm());
    createdDraft.value = null;
    clearErrors();
    tagDraft.value = '';
    tagError.value = '';
    saveError.value = '';
    if (kbConnection.value && !form.kb.connectionId) {
      form.kb.connectionId = kbConnection.value.id;
    }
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

/* ---------- 知识来源（2026-12-23 二期之二） ---------- */
const kbConnection = ref<ExpertKbConnectionView | null>(null);
const kbConnectionLoading = ref(true);
const kbConnectionError = ref('');
const kbList = ref<ExpertKbKnowledgeBaseView[]>([]);
const kbListLoading = ref(false);
const kbListError = ref('');

const kbConfigured = computed(() => kbConnection.value !== null);
const kbConnectionText = computed(() => kbConnectionLabel(kbConnection.value));
/** 只列管理员允许专家使用的知识库范围（接口未给 allowedKbIds 时按接口返回原样展示） */
const visibleKbList = computed(() => {
  const allowed = kbConnection.value?.allowedKbIds ?? null;
  if (allowed === null) return kbList.value;
  return kbList.value.filter((kb) => allowed.includes(kb.id));
});
const kbReadonlySummary = computed(() => kbBindingSummary(form.kb));
/** 知识库清单是否读取成功（成功后才按可见范围裁剪旧勾选，读取失败时不误删） */
const kbListReady = computed(
  () => kbConfigured.value && !kbConnectionLoading.value && !kbConnectionError.value && !kbListLoading.value && !kbListError.value
);

async function loadKbList() {
  kbListLoading.value = true;
  kbListError.value = '';
  try {
    const raw = await listKbKnowledgeBases();
    kbList.value = normalizeKbKnowledgeBases(raw);
  } catch (e: unknown) {
    kbList.value = [];
    kbListError.value = expertSaveErrorMessage(e, '可用知识库读取失败，请稍后重试');
  } finally {
    kbListLoading.value = false;
  }
}

async function loadKb() {
  if (props.readonly) {
    kbConnectionLoading.value = false;
    return;
  }
  kbConnectionLoading.value = true;
  kbConnectionError.value = '';
  try {
    const raw = await getKbConnection();
    kbConnection.value = normalizeKbConnection(raw);
    if (kbConnection.value) {
      if (!form.kb.connectionId) form.kb.connectionId = kbConnection.value.id;
      await loadKbList();
    } else {
      kbList.value = [];
      kbListLoading.value = false;
      kbListError.value = '';
    }
  } catch (e: unknown) {
    kbConnection.value = null;
    kbList.value = [];
    kbConnectionError.value = expertSaveErrorMessage(e, '知识库配置读取失败，请稍后重试');
  } finally {
    kbConnectionLoading.value = false;
  }
}

function toggleKb(id: string) {
  const cur = Array.isArray(form.kb.kbIds) ? form.kb.kbIds : [];
  form.kb.kbIds = cur.includes(id) ? cur.filter((x) => x !== id) : [...cur, id];
}

void loadKb();

/* ---------- 头像图标 ---------- */
const iconPickerOpen = ref(false);
const iconLabel = computed(() => expertIconLabel(form.icon));
const iconPickerFolder = computed(() => ({
  id: 0,
  name: (form.name || '').trim() || '新专家',
  icon: form.icon
}));

/** 图标弹框「应用图标 / 恢复默认」：把选中的合法值写进表单（不改 ProjectIconPicker，标题沿用「项目图标 · 专家名」） */
async function applyExpertIcon(_folderId: string | number, next: string | null): Promise<boolean> {
  form.icon = next;
  return true;
}

function onIconApplied(next: string | null) {
  form.icon = next;
  iconPickerOpen.value = false;
}

function resetExpertIcon() {
  form.icon = null;
}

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

const ERROR_FIELD_ORDER: Array<keyof ExpertFormErrors> = [
  'name',
  'category',
  'tags',
  'quickPrompts',
  'description',
  'systemPrompt',
  'kbConnectionId',
  'kbIds',
  'kbTopK',
  'kbScoreThreshold',
  'kbFailurePolicy',
  'allowedTools'
];

/** 校验失败后把光标送回第一个出错的输入框（2026-12-25 Q6：名称没填时红框 + 行内提示，光标回到名称框） */
function focusFirstError(nextErrors: ExpertFormErrors) {
  const first = ERROR_FIELD_ORDER.find((key) => !!nextErrors[key]);
  if (!first) return;
  void nextTick(() => {
    // 标签错误的展示位 data-field="tags"，真正的输入框是 data-field="tagInput"（2026-12-26 回归审查 P2-3）；
    // 其余字段的 data-field 与校验键同名
    const field = first === 'tags' ? 'tagInput' : first;
    const el = formRef.value?.querySelector<HTMLElement>(`input[data-field="${field}"], textarea[data-field="${field}"], select[data-field="${field}"]`);
    el?.focus?.();
    el?.scrollIntoView?.({ block: 'center', behavior: 'smooth' });
  });
}

async function onSave(submitAfter: boolean) {
  if (busy.value || props.readonly) return;
  clearErrors();
  saveError.value = '';
  if (form.kb.enabled && kbListReady.value) {
    form.kb = pruneKbBindingToVisible(
      form.kb,
      visibleKbList.value.map((kb) => kb.id)
    );
  }
  const nextErrors = validateExpertForm(form);
  if (Object.keys(nextErrors).length > 0) {
    Object.assign(errors, nextErrors);
    focusFirstError(nextErrors);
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
  gap: 14px;
  width: 100%;
  max-width: 1120px;
  min-width: 0;
  margin: 0 auto;
  padding: 4px 0 0;
  color: var(--app-text);
  font-size: 14px;
  line-height: 1.5;
}

.ef-head {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.ef-back {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  padding: 0;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--app-muted);
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
    color: var(--app-text);
  }
  &:focus-visible {
    outline: 2px solid var(--app-text);
    outline-offset: 1px;
  }
}
.ef-head-tx {
  flex: 1 1 auto;
  min-width: 0;
}
.ef-title {
  margin: 0;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  letter-spacing: -0.01em;
}
.ef-head-sub {
  margin: 2px 0 0;
  color: var(--app-faint);
  font-size: 13px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ef-notice {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid color-mix(in srgb, var(--el-color-warning) 32%, transparent);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
  color: var(--app-text);
  font-size: 13px;
  line-height: 1.5;
}

.ef-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 280px;
  align-items: start;
  gap: 14px;
  min-width: 0;
}
.ef-body {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}
.ef-tpl {
  position: sticky;
  top: 12px;
  min-width: 0;
}
.ef-tpl-card {
  display: flex;
  flex-direction: column;
  gap: 10px;
  padding: 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
}
.ef-tpl-hd {
  display: flex;
  flex-direction: column;
  gap: 2px;

  h3 {
    margin: 0;
    color: var(--app-text);
    font-size: 14px;
    font-weight: 600;
    line-height: 20px;
  }
  p {
    margin: 0;
    color: var(--app-faint);
    font-size: 12px;
    line-height: 17px;
  }
}
.ef-tpl-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;

  li {
    display: flex;
    flex-direction: column;
    gap: 1px;
    padding: 8px 10px;
    border: 1px solid var(--app-rule);
    border-radius: 8px;
    background: var(--app-ground);
  }
  b {
    color: var(--app-text);
    font-size: 13px;
    font-weight: 600;
    line-height: 18px;
  }
  span {
    color: var(--app-muted);
    font-size: 12px;
    line-height: 17px;
  }
}
.ef-tpl-fill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 36px;
  padding: 0 12px;
  border: 0;
  border-radius: 8px;
  background: var(--app-text);
  color: var(--app-surface);
  font-family: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;

  &:hover:not(:disabled) {
    opacity: 0.9;
  }
  &:focus-visible {
    outline: 2px solid var(--app-text);
    outline-offset: 2px;
  }
  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
.ef-system-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  color: var(--app-faint);
  font-size: 12px;
  line-height: 17px;
}
.ef-tpl-note {
  color: var(--app-muted);
}
.ef-sec {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 16px 20px 18px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
}
.ef-sec-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 10px;
  min-width: 0;

  h3 {
    margin: 0;
    color: var(--app-text);
    font-size: 15px;
    line-height: 22px;
    font-weight: 600;
  }
  p {
    margin: 0;
    color: var(--app-faint);
    font-size: 12px;
    line-height: 1.5;
  }
}

.ef-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 12px;
  min-width: 0;
}
.ef-grid-2 {
  grid-template-columns: repeat(2, minmax(0, 1fr));
}
.ef-grid-3 {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.ef-field {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}
.ef-label {
  color: var(--app-muted);
  font-size: 13px;
  font-weight: 500;
  line-height: 1.4;
}
.ef-input,
.ef-textarea {
  width: 100%;
  min-width: 0;
  box-sizing: border-box;
  min-height: 36px;
  padding: 8px 11px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 14px;
  transition:
    border-color 0.15s,
    box-shadow 0.15s;

  &::placeholder {
    color: var(--app-faint);
  }
  &:hover {
    border-color: color-mix(in srgb, var(--app-text) 24%, transparent);
  }
  &:focus,
  &:focus-visible {
    outline: none;
    border-color: color-mix(in srgb, var(--app-text) 42%, transparent);
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--app-text) 8%, transparent);
  }
  &.is-invalid {
    border-color: var(--el-color-danger);
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--el-color-danger) 12%, transparent);
  }
}
.ef-textarea {
  resize: vertical;
  line-height: 1.6;
}
.ef-system {
  min-height: 128px;
}
.ef-grid-2 .ef-textarea {
  min-height: 96px;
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

.ef-avatar-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 12px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.ef-avatar-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1 1 140px;
  min-width: 0;
}
.ef-avatar-title {
  color: var(--app-text);
  font-size: 13px;
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ef-avatar-hint {
  color: var(--app-muted);
  font-size: 12px;
  overflow-wrap: anywhere;
}
.ef-avatar-ops {
  display: flex;
  flex: none;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 6px;
  margin-left: auto;
}
.ef-avatar-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  min-height: 32px;
  padding: 0 11px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 13px;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--app-raised);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}

.ef-colors {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.ef-color {
  width: 26px;
  height: 26px;
  padding: 0;
  border: 2px solid transparent;
  border-radius: 8px;
  font-size: inherit;
  cursor: pointer;

  &.on {
    border-color: var(--app-surface);
    box-shadow: 0 0 0 2px var(--app-text);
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

.ef-kb-note {
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;

  b {
    display: block;
    margin-bottom: 2px;
    color: var(--app-text);
    font-weight: 600;
  }
}
.ef-kb-cautious {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 10px 12px;
  border: 1px solid var(--el-color-warning);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;

  b {
    font-weight: 600;
  }

  p {
    margin: 0;
  }
}
.ef-kb-cautious[data-cautious-kb-ok='true'] {
  border-color: var(--el-color-success);
  background: var(--el-color-success-light-9);
}
.ef-kb-cautious-state {
  margin-left: 4px;
  font-weight: 600;
}
.ef-kb-cautious-legacy {
  border-style: dashed;
  background: var(--app-ground);
  color: var(--app-muted);
}
.ef-kb-readonly,
.ef-kb-state {
  margin: 0;
  color: var(--app-muted);
  font-size: 13px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ef-kb-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  color: var(--el-color-danger);
}
.ef-kb-toggle {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  color: var(--app-text);
  font-size: 14px;
  cursor: pointer;

  input {
    flex: none;
    width: 16px;
    height: 16px;
    accent-color: var(--app-text);
  }
}
.ef-kb-fields {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
}
.ef-kb-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.ef-kb-check {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-surface);
  color: var(--app-text);
  font-size: 13px;
  cursor: pointer;

  input {
    flex: none;
    width: 16px;
    height: 16px;
    accent-color: var(--app-text);
  }
  &.on {
    border-color: var(--app-text);
  }
}
.ef-kb-name {
  flex: 1 1 auto;
  min-width: 0;
  overflow-wrap: anywhere;
}
.ef-kb-count {
  flex: none;
  color: var(--app-muted);
  font-size: 12px;
}

.ef-foot {
  position: sticky;
  bottom: 0;
  z-index: 2;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 16px;
  margin: 0;
  padding: 12px 0 14px;
  border-top: 1px solid var(--app-border);
  background: var(--app-ground);
}
.ef-foot-hint {
  margin: 0;
  color: var(--app-faint);
  font-size: 12px;
  line-height: 1.5;
}
.ef-foot-ops {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  margin-left: auto;
}
.ef-btn {
  min-height: 36px;
  padding: 0 14px;
  border: 1px solid var(--app-border);
  border-radius: 8px;
  background: var(--app-surface);
  color: var(--app-text);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
  transition:
    background 0.15s,
    border-color 0.15s;

  &:hover:not(:disabled) {
    background: var(--app-raised);
  }
  &:focus-visible {
    outline: 2px solid var(--app-text);
    outline-offset: 1px;
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.ef-save {
  font-weight: 500;
}
.ef-submit {
  border-color: var(--app-text);
  background: var(--app-text);
  color: var(--app-surface);
  font-weight: 600;

  &:hover:not(:disabled) {
    background: var(--app-text);
  }
}

@media (max-width: 960px) {
  .ef-layout {
    grid-template-columns: minmax(0, 1fr);
  }
  .ef-tpl {
    position: static;
    order: 2;
  }
}

@media (max-width: 640px) {
  .ef-form {
    gap: 12px;
    padding-top: 0;
  }
  .ef-head {
    gap: 8px;
  }
  .ef-back {
    width: 44px;
    height: 44px;
  }
  .ef-sec {
    padding: 14px 14px 16px;
  }
  .ef-grid-2,
  .ef-grid-3 {
    grid-template-columns: minmax(0, 1fr);
  }
  .ef-input,
  .ef-textarea,
  .ef-color,
  .ef-tool-check,
  .ef-kb-toggle,
  .ef-kb-check,
  .ef-btn,
  .ef-avatar-btn {
    min-height: 44px;
  }
  .ef-color {
    width: 44px;
    height: 44px;
  }
  .ef-avatar-ops {
    width: 100%;
    margin-left: 0;
  }
  .ef-avatar-btn {
    flex: 1 1 0;
  }
  .ef-tag {
    height: auto;
    min-height: 44px;
  }
  .ef-tag-x {
    width: 44px;
    height: 44px;
  }
  .ef-tpl-fill {
    min-height: 44px;
  }
  .ef-foot {
    padding: 10px 0 12px;
  }
  .ef-foot-hint {
    display: none;
  }
  .ef-foot-ops {
    width: 100%;
    justify-content: stretch;
  }
  .ef-btn {
    flex: 1 1 auto;
    padding: 0 10px;
    font-size: 13px;
  }
}
</style>
