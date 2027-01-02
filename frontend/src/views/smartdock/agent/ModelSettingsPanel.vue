<template>
  <section class="msp" aria-label="模型设置">
    <template v-if="!canViewConfig">
      <div v-if="roLoading || loading" class="msp-state">正在读取可用模型…</div>
      <div v-else-if="roError" class="msp-state msp-err">
        <span>可用模型暂时打不开：{{ roError }}</span>
        <el-button size="small" @click="init">重试</el-button>
      </div>
      <div v-else class="msp-ro">
        <div v-if="!availableModels.length" class="msp-ro-empty">还没有可用模型，请联系管理员。</div>
        <template v-if="availableModels.length">
          <div class="msp-list">
            <div v-for="row in availableModels" :key="String(row.configId)" class="msp-row">
              <div class="msp-row-main">
                <b class="msp-mname" :title="row.modelName">{{ row.modelName }}</b>
                <span class="msp-ro-provider">{{ row.providerName || row.provider }}</span>
              </div>
              <span class="msp-pill" :class="{ pos: row.free }">{{ row.free ? '免费' : '按量' }}</span>
              <span v-if="row.defaultModel" class="msp-pill on">默认</span>
            </div>
          </div>
        </template>
      </div>
    </template>
    <template v-else>
    <div v-if="loading && !presets.length" class="msp-state">正在读取模型与厂商…</div>
    <div v-else-if="loadError" class="msp-state msp-err">
      <span>模型设置暂时打不开：{{ loadError }}</span>
      <el-button size="small" @click="init">重试</el-button>
    </div>
    <div v-else class="msp-body">
      <!-- 左栏：预置厂商 / 自定义供应商两组（带真标 + 单状态点=已接入）；窄屏退化成下拉选择器 -->
      <aside class="msp-nav" aria-label="模型厂商">
        <div class="msp-search">
          <el-input v-model="vendorKeyword" size="small" clearable placeholder="搜索厂商…" aria-label="搜索厂商" />
        </div>
        <div class="msp-nav-mobile">
          <el-select
            :model-value="activeProvider"
            filterable
            placeholder="选择厂商"
            aria-label="选择厂商"
            no-data-text="没有匹配的厂商"
            class="msp-vendor-select"
            @change="selectVendor"
          >
            <el-option v-for="p in navOptions" :key="p.provider" :label="p.configured ? `${p.providerName} · 已接入` : p.providerName" :value="p.provider" />
          </el-select>
        </div>
        <div class="msp-nav-list">
          <div v-if="!navOptions.length" class="msp-nav-empty">没有匹配的厂商</div>
          <template v-else>
            <template v-if="filteredGroups.builtin.length || !vendorKeyword.trim()">
              <div class="msp-grp">预置厂商</div>
              <button
                v-for="p in filteredGroups.builtin"
                :key="p.provider"
                type="button"
                class="msp-vendor"
                :class="{ on: activeProvider === p.provider }"
                :aria-current="activeProvider === p.provider ? 'true' : undefined"
                @click="activeProvider = p.provider"
              >
                <ProviderLogo :provider="p.provider" :size="20" />
                <span class="msp-vname">{{ p.providerName }}</span>
                <span
                  class="msp-dot"
                  :class="{ on: p.configured }"
                  role="img"
                  :title="p.configured ? '已接入' : '未接入'"
                  :aria-label="p.configured ? '已接入' : '未接入'"
                />
              </button>
            </template>
            <template v-if="filteredGroups.custom.length || !vendorKeyword.trim()">
              <div class="msp-grp">自定义供应商</div>
              <button
                v-for="p in filteredGroups.custom"
                :key="p.provider"
                type="button"
                class="msp-vendor"
                :class="{ on: activeProvider === p.provider }"
                :aria-current="activeProvider === p.provider ? 'true' : undefined"
                @click="activeProvider = p.provider"
              >
                <ProviderLogo :provider="p.provider" :size="20" />
                <span class="msp-vname">{{ p.providerName }}</span>
                <span
                  class="msp-dot"
                  :class="{ on: p.configured }"
                  role="img"
                  :title="p.configured ? '已接入' : '未接入'"
                  :aria-label="p.configured ? '已接入' : '未接入'"
                />
              </button>
            </template>
            <div v-if="!groups.custom.length && !vendorKeyword.trim()" class="msp-nav-note">没有自定义供应商</div>
          </template>
        </div>
      </aside>

      <!-- 右栏：厂商详情 + 多钥匙列表卡（与后台共用） + 模型列表 -->
      <div v-if="activePreset" class="msp-detail">
        <div class="msp-head">
          <ProviderLogo :provider="activeProvider" :size="40" />
          <div class="msp-head-main">
            <div class="msp-title">
              <b>{{ activePreset.providerName }}</b>
              <span class="msp-pill" :class="{ on: isConfigured(activeProvider) }">
                {{ isConfigured(activeProvider) ? '已接入' : '未接入' }}
              </span>
            </div>
            <div class="msp-url">{{ activeBaseUrl || '尚未设置接口地址' }}</div>
          </div>
        </div>

        <ProviderKeysCard
          v-if="canWrite"
          :tenant-id="props.tenantId"
          :provider="activeProvider"
          compact
          @loaded="onKeysLoaded"
          @changed="onKeysChanged"
        />

        <div class="msp-models">
          <div class="msp-models-head">
            <div class="msp-models-title">
              <b>模型</b>
              <span class="msp-count">{{ activeModels.length }} 个</span>
            </div>
            <div class="msp-models-acts">
              <el-tooltip
                v-if="canTestConnection"
                :content="activeModels.length ? '对当前厂商的模型逐个发起真实连通检测' : '当前厂商还没有模型，添加后再测试'"
                placement="top"
              >
                <span>
                  <el-button size="small" :disabled="!activeModels.length" :loading="healthCheckLoading" @click="openHealthCheck()">测试连接</el-button>
                </span>
              </el-tooltip>
              <el-tooltip :content="applyTip('从厂商接口拉回可用模型列表')" placement="top">
                <span>
                  <el-button size="small" :disabled="!canApplyModels" :loading="pull.loading" @click="openPull">拉取模型</el-button>
                </span>
              </el-tooltip>
              <el-tooltip :content="applyTip('手动填一个模型名（可先拉取再选）')" placement="top">
                <span>
                  <el-button size="small" type="primary" plain :disabled="!canApplyModels" @click="openAddModel">添加模型</el-button>
                </span>
              </el-tooltip>
            </div>
          </div>

          <div v-if="modelsLoading && !models.length" class="msp-empty">正在读取模型…</div>
          <div v-else-if="!activeModels.length" class="msp-empty">
            {{
              activeEnabledKeys > 0
                ? '还没有模型：点「拉取模型」从厂商取回可用列表，或「添加模型」手动填写。'
                : canWrite
                  ? '还没有模型：先在上方 API 钥匙卡里添加一把启用的钥匙，再拉取或添加模型。'
                  : '还没有模型：当前账号只能查看，请联系管理员或负责人在后台添加。'
            }}
          </div>
          <div v-else class="msp-list">
            <div v-for="row in activeModels" :key="String(row.configId)" class="msp-row" :class="{ off: row.enabled !== '1' }">
              <div class="msp-row-main">
                <b class="msp-mname" :title="row.modelName">{{ row.modelName }}</b>
                <span class="msp-pill muted">{{ useTypeText(row.useType) }}</span>
                <span v-if="row.enabled !== '1'" class="msp-pill">已停用</span>
                <span
                  v-if="healthResultOf(row)"
                  class="msp-health"
                  :class="healthResultOf(row)?.tone"
                  :title="healthResultOf(row)?.title"
                >{{ healthResultOf(row)?.text }}</span>
                <el-button
                  v-if="healthResultOf(row)?.tone === 'fail'"
                  link
                  type="primary"
                  class="msp-health-retry"
                  :disabled="healthCheckLoading"
                  @click="openHealthCheck([row])"
                >重试</el-button>
              </div>
              <span class="msp-ctx">{{ formatContextWindow(row.contextWindow) }}</span>
              <div class="msp-row-acts">
                <el-tooltip content="编辑模型" placement="top">
                  <el-button link type="primary" icon="Edit" :disabled="!canWrite" :aria-label="`编辑 ${row.modelName}`" @click="openEditModel(row)" />
                </el-tooltip>
                <el-tooltip content="删除模型" placement="top">
                  <el-button
                    link
                    type="danger"
                    icon="Delete"
                    :disabled="!canWrite || deletingId === row.configId"
                    :aria-label="`删除 ${row.modelName}`"
                    @click="onDeleteModel(row)"
                  />
                </el-tooltip>
                <el-tooltip :content="canWrite ? (row.enabled === '1' ? '停用（立即不可调）' : '恢复可用') : '仅负责人可改'" placement="top">
                  <span>
                    <el-switch
                      :model-value="row.enabled === '1'"
                      size="small"
                      :disabled="!canWrite || togglingId === row.configId"
                      :aria-label="`${row.modelName} 启停开关`"
                      @change="(v) => onToggleModel(row, v === true)"
                    />
                  </span>
                </el-tooltip>
              </div>
            </div>
          </div>

          <p class="msp-foot">保存后立即生效。</p>
        </div>
      </div>
    </div>

    <!-- 添加 / 编辑模型 -->
    <el-dialog
      v-model="modelDialog.visible"
      :title="modelDialog.mode === 'add' ? `添加模型 · ${activePreset?.providerName || ''}` : '编辑模型'"
      width="520px"
      append-to-body
      :close-on-click-modal="false"
    >
      <el-form ref="modelFormRef" :model="modelForm" :rules="modelRules" label-position="top">
        <el-form-item label="模型名称" prop="modelName">
          <el-input v-model="modelForm.modelName" placeholder="如 deepseek-chat / claude-sonnet-5-5" maxlength="120" @blur="onModelNameBlur" />
        </el-form-item>
        <el-form-item label="使用类型">
          <el-radio-group v-model="modelForm.useType">
            <el-radio value="CHAT">AI 调用</el-radio>
            <el-radio value="EMBEDDING">向量化</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item label="接口格式">
          <el-select v-model="modelForm.apiFormat" style="width: 100%">
            <el-option v-for="f in formats" :key="f.value" :label="f.label" :value="f.value" />
          </el-select>
        </el-form-item>
        <el-row :gutter="16">
          <el-col :span="12">
            <el-form-item label="上下文窗口（tokens）">
              <el-input-number v-model="modelForm.contextWindow" :min="0" :step="1024" controls-position="right" style="width: 100%" placeholder="可留空" />
            </el-form-item>
          </el-col>
          <el-col :span="12">
            <el-form-item label="最大输出 tokens（可选）">
              <el-input-number v-model="modelForm.maxTokens" :min="0" :step="512" controls-position="right" style="width: 100%" placeholder="留空=模型默认" />
            </el-form-item>
          </el-col>
        </el-row>
        <p class="msp-dialog-hint">钥匙与接口地址沿用上方 API 钥匙（{{ activeBaseUrl || '未设置' }}），不用在这里重填。</p>
      </el-form>
      <template #footer>
        <el-button @click="modelDialog.visible = false">取 消</el-button>
        <el-button type="primary" :loading="modelDialog.saving" @click="saveModel">保 存</el-button>
      </template>
    </el-dialog>

      <!-- 拉取模型 -->
      <el-dialog
        v-model="pull.visible"
        :title="`拉取模型 · ${pull.providerName || activePreset?.providerName || ''}`"
        width="560px"
        append-to-body
        :before-close="stopPull"
      >
        <div v-if="pull.loading" class="msp-empty">正在向厂商获取模型列表…</div>
        <div v-else-if="pull.error" class="msp-state msp-err">
          <span>{{ pull.error }}</span>
          <el-button size="small" @click="fetchPullModels">重试</el-button>
        </div>
        <template v-else>
          <div class="msp-pull-bar">
            <span>共 {{ pull.models.length }} 个，已添加 {{ existingModelNames.size }} 个；勾选要新增的模型</span>
            <div>
              <el-button
                link
                type="primary"
                :disabled="!!pull.progress || !selectablePull.length"
                @click="pull.selected = selectablePull.map((m) => m.modelId)"
                >全选可添加</el-button
              >
              <el-button link :disabled="!!pull.progress || !pull.selected.length" @click="pull.selected = []">取消全选</el-button>
            </div>
          </div>
          <div v-if="!pull.models.length" class="msp-empty">厂商返回了空列表——确认钥匙有效，或手动「添加模型」。</div>
          <div v-else class="msp-pull-list">
            <label v-for="m in pull.models" :key="m.modelId" class="msp-pull-row" :class="{ added: existingModelNames.has(m.modelId) }">
              <el-checkbox
                :model-value="pull.selected.includes(m.modelId)"
                :disabled="!!pull.progress || unavailable(m.modelId)"
                @change="(v) => togglePull(m.modelId, v === true)"
              />
              <span class="msp-pull-name" :title="m.modelId">{{ m.modelId }}</span>
              <span v-if="m.free === true" class="msp-pill pos">免费</span>
              <span v-if="existingModelNames.has(m.modelId)" class="msp-pill">已添加</span>
            </label>
          </div>
          <div v-if="pull.progress" class="msp-pull-progress" role="status">
            <b class="msp-pull-progress-title">{{ pull.providerName }} · 正在添加 {{ pull.progress.currentModel }}</b>
            <span class="msp-pull-progress-desc"
              >停止后，已发出的 {{ pull.progress.sent }} 项会继续，剩余 {{ pull.progress.remaining }} 项不再添加。</span
            >
          </div>
        </template>
        <template #footer>
          <template v-if="pull.progress">
            <el-button @click="stopPull">停止后续添加</el-button>
          </template>
          <template v-else>
            <el-button @click="stopPull">取 消</el-button>
            <el-button type="primary" :disabled="!canAddPulled || !pull.selected.length" @click="addPulledModels">
              添加所选（{{ pull.selected.length }}）
            </el-button>
          </template>
        </template>
      </el-dialog>
    </template>
  </section>
</template>

<script setup lang="ts">
/**
 * 工作台设置壳「模型设置」分节内容（2026-12-16 业务走向板 Q2-1 / Q2 附 K-1）。
 *
 * - 左栏两组：预置厂商 / 自定义供应商；右栏厂商详情（与后台共用 ProviderKeysCard + 模型列表）。
 * - 读写走现有 /ai-config 接口；写接口后端 @OwnerOnly + smartdock:ai:*。
 *   普通成员只读走 /ai-config/available（agentws:workspace:use / ai-config:query / ai:list 任一），
 *   不碰 /list、presets 或钥匙接口。
 * - 模型列表四等分信息：名称/类型、上下文窗口、编辑/删除、启停开关；拉取与添加都复用现有探测/保存接口。
 * - 保存即生效，不重启；每个失败都给明确回执，不谎报全成功。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { useUserStore } from '@/store/modules/user';
import { useDeploymentStore } from '@/store/modules/deployment';
import ProviderLogo from '@/components/ProviderLogo.vue';
import ProviderKeysCard from '@/views/smartdock/ai-config/ProviderKeysCard.vue';
import {
  addAiConfig,
  delAiConfig,
  healthCheckAiConfigs,
  listAiApiFormats,
  listAiConfig,
  listAvailableAiModels,
  listAiProviderPresets,
  matchAiCapability,
  probeAiModels,
  updateAiConfig
} from '@/api/smartdock/ai';
import type { AiConfigAvailableVo, AiConfigForm, AiConfigVO, AiModelVO, AiProviderAccessVO, AiProviderPresetVO, AiTestResultVO } from '@/api/smartdock/ai/types';
import {
  buildProviderNav,
  canTestAiConnection,
  failedHealthResultsByConfigId,
  filterProviderNav,
  formatContextWindow,
  healthResultView,
  mapHealthResultsByConfigId,
  pickInitialProvider,
  providerConfigured,
  resolveFilteredActiveProvider,
  useTypeText
} from './modelSettings';
import type { HealthResultView } from './modelSettings';

/** 为 UI 小弹窗留一份同库类型（AiApiFormatVO 未从 index 再导出时也不至于 any） */
interface FormatOpt {
  value: string;
  label: string;
}

const props = defineProps<{ tenantId: string }>();
const userStore = useUserStore();
const deployStore = useDeploymentStore();
// Q2：Solo/Shared 只有 owner 能写（@OwnerOnly，超管不豁免）；Org 走角色权限。
const ownerGate = computed(() => deployStore.mode === 'org' || deployStore.vo?.owner === true);
const canWrite = computed(() => {
  if (!ownerGate.value) return false;
  const p = userStore.permissions || [];
  return p.includes('*:*:*') || p.includes('smartdock:ai:add') || p.includes('smartdock:ai:edit');
});
// Q4：测试连接与后台 ai-config 同口径 ownerGate && smartdock:ai:list（不是 canWrite 的 add/edit）
const canTestConnection = computed(() => canTestAiConnection(ownerGate.value, userStore.permissions));
// 可看完整配置视图：能写的人，或仅持 ai:list 的负责人（可只读看模型并测试连接，写操作仍按 canWrite 禁用）
const canViewConfig = computed(() => canWrite.value || canTestConnection.value);

const loading = ref(false);
const modelsLoading = ref(false);
const loadError = ref('');
let initSeq = 0;
let modelsSeq = 0;
const presets = ref<AiProviderPresetVO[]>([]);
const models = ref<AiConfigVO[]>([]);
const availableModels = ref<AiConfigAvailableVo[]>([]);
const roLoading = ref(false);
const roError = ref('');
const formats = ref<FormatOpt[]>([
  { value: 'CHAT_COMPLETIONS', label: 'Chat Completions（OpenAI 兼容）' },
  { value: 'ANTHROPIC_MESSAGES', label: 'Anthropic Messages（Claude 格式）' },
  { value: 'RESPONSES', label: 'Responses（OpenAI 新版）' }
]);
const activeProvider = ref('');
const vendorKeyword = ref('');
const enabledKeyCount = ref<Record<string, number>>({});
const activeKeys = ref<AiProviderAccessVO[]>([]);
const healthCheckLoading = ref(false);
const healthResults = ref<Record<string, AiTestResultVO>>({});

const groups = computed(() => buildProviderNav(presets.value, isConfigured));
const filteredGroups = computed(() => filterProviderNav(groups.value, vendorKeyword.value));
const navOptions = computed(() => [...filteredGroups.value.builtin, ...filteredGroups.value.custom]);
const activePreset = computed(() => presets.value.find((p) => p.provider === activeProvider.value) || null);
const activeModels = computed(() => models.value.filter((m) => m.provider === activeProvider.value));
const activeEnabledKeys = computed(() => activeKeys.value.filter((k) => k.enabled !== '0').length);
const canApplyModels = computed(() => canWrite.value && activeEnabledKeys.value > 0);
const activeBaseUrl = computed(() => {
  const key = activeKeys.value.find((k) => k.enabled !== '0') || activeKeys.value[0];
  return (
    activePreset.value?.baseUrl ||
    key?.baseUrl ||
    activeModels.value.find((m) => m.baseUrl)?.baseUrl ||
    ''
  );
});
const activeApiFormat = computed(() => {
  const key = activeKeys.value.find((k) => k.enabled !== '0') || activeKeys.value[0];
  return key?.apiFormat || activePreset.value?.apiFormat || 'CHAT_COMPLETIONS';
});

function isConfigured(provider: string) {
  return providerConfigured(provider, models.value, enabledKeyCount.value);
}
function selectVendor(provider: string) {
  if (provider) activeProvider.value = provider;
}
function applyTip(what: string): string {
  if (!canWrite.value) return '仅负责人（或平台管理员）可改';
  if (activeEnabledKeys.value <= 0) return '先在上方 API 钥匙卡里添加一把启用中的钥匙';
  return what;
}

/* ---------- 测试连接（复用 POST /ai-config/health-check，不新增检测通道） ---------- */
function healthResultOf(row: AiConfigVO): HealthResultView | null {
  return healthResultView(healthResults.value[String(row.configId)]);
}

async function openHealthCheck(targets?: AiConfigVO[]) {
  if (!canTestConnection.value || healthCheckLoading.value) return;
  const rows = targets && targets.length ? targets : activeModels.value;
  if (!rows.length) return;
  const scopeText = rows.length === 1 ? `模型「${rows[0].modelName}」` : `当前厂商的 ${rows.length} 个模型`;
  try {
    await ElMessageBox.confirm(
      `将对${scopeText}发起真实连通检测（真实 API 调用，可能耗时或产生费用），是否继续？`,
      '测试连接',
      { type: 'warning', confirmButtonText: '开始测试', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  healthCheckLoading.value = true;
  try {
    const res: any = await healthCheckAiConfigs(rows.map((m) => m.configId));
    const results = (res?.data ?? []) as AiTestResultVO[];
    healthResults.value = { ...healthResults.value, ...mapHealthResultsByConfigId(rows, results) };
  } catch (e: any) {
    const msg = e?.message || '测试连接失败，请稍后重试';
    healthResults.value = { ...healthResults.value, ...failedHealthResultsByConfigId(rows, msg) };
    ElMessage.error(msg);
  } finally {
    healthCheckLoading.value = false;
  }
}

function onKeysLoaded(rows: AiProviderAccessVO[]) {
  activeKeys.value = rows;
  const enabled = rows.filter((k) => k.enabled !== '0').length;
  enabledKeyCount.value = { ...enabledKeyCount.value, [activeProvider.value]: enabled };
}
async function onKeysChanged() {
  /* 钥匙变更后模型行的接入态/地址可能变，刷新列表；KeysCard 自己也会重拉 */
  await loadModels();
}

async function loadModels() {
  if (!props.tenantId || !canViewConfig.value) return;
  const my = ++modelsSeq;
  const tenantId = props.tenantId;
  modelsLoading.value = true;
  try {
    const res: any = await listAiConfig({ tenantId, pageNum: 1, pageSize: 200 });
    if (my !== modelsSeq) return;
    models.value = (res?.rows ?? res?.data?.rows ?? []) as AiConfigVO[];
    // 兜底补全左栏绿点：有挂载模型且接入态/行内钥匙存在的厂商也算已接入
    const counts = { ...enabledKeyCount.value };
    for (const m of models.value) {
      const key = pullKey(m.provider, m.modelName);
      if (pullReservations.value.get(key) === 'saved') pullReservations.value.delete(key);
      if (m.accessConfigured || m.apiKey === '****' || m.apiKeyMask) {
        if (!counts[m.provider]) counts[m.provider] = 1;
      }
    }
    enabledKeyCount.value = counts;
  } catch (e: any) {
    if (my !== modelsSeq) return;
    models.value = [];
    ElMessage.error(e?.message || '模型列表加载失败，请重试');
  } finally {
    if (my === modelsSeq) modelsLoading.value = false;
  }
}

/** Q4-1：普通成员只读——只调 /ai-config/available，不碰 /list、presets 或钥匙接口 */
async function loadAvailableModels() {
  const my = ++modelsSeq;
  roLoading.value = true;
  roError.value = '';
  try {
    const res = await listAvailableAiModels();
    if (my !== modelsSeq) return;
    availableModels.value = res?.data ?? [];
  } catch (e: any) {
    if (my !== modelsSeq) return;
    availableModels.value = [];
    roError.value = e?.message || '请求失败';
  } finally {
    if (my === modelsSeq) roLoading.value = false;
  }
}

async function init() {
  const my = ++initSeq;
  loading.value = true;
  loadError.value = '';
  try {
    if (!deployStore.loaded) await deployStore.fetch();
    if (my !== initSeq) return;
    if (!canViewConfig.value) {
      await loadAvailableModels();
      return;
    }
    const [presetRes, fmtRes]: any[] = await Promise.all([
      listAiProviderPresets(),
      listAiApiFormats().catch(() => null)
    ]);
    if (my !== initSeq) return;
    presets.value = (presetRes?.data ?? []) as AiProviderPresetVO[];
    if (fmtRes?.data?.length) {
      formats.value = fmtRes.data.map((f: any) => ({ value: f.value, label: f.label }));
    }
    await loadModels();
    if (my !== initSeq) return;
    if (!presets.value.some((p) => p.provider === activeProvider.value)) {
      activeProvider.value = pickInitialProvider(presets.value, models.value);
    }
    loadError.value = '';
  } catch (e: any) {
    if (my !== initSeq) return;
    loadError.value = e?.message || '请求失败';
  } finally {
    if (my === initSeq) loading.value = false;
  }
}

watch(activeProvider, () => {
  activeKeys.value = [];
  stopPull();
  modelDialog.visible = false;
  healthResults.value = {};
});

// Q4：搜索筛掉当前厂商时自动选首个匹配；无匹配保持原详情
watch([vendorKeyword, groups], () => {
  const next = resolveFilteredActiveProvider(groups.value, activeProvider.value, vendorKeyword.value);
  if (next && next !== activeProvider.value) activeProvider.value = next;
});

/** 切换租户：清空上一租户现场并重载；initSeq/modelsSeq 递增让旧租户的迟到响应作废 */
watch(
  () => props.tenantId,
  () => {
    if (!props.tenantId) return;
    modelsSeq += 1;
    models.value = [];
    availableModels.value = [];
    roError.value = '';
    activeKeys.value = [];
    enabledKeyCount.value = {};
    modelsLoading.value = false;
    modelDialog.visible = false;
    healthResults.value = {};
    void init();
  }
);

/* ---------- 模型启停 / 删除 ---------- */
const togglingId = ref<string | number | null>(null);
const deletingId = ref<string | number | null>(null);

async function onToggleModel(row: AiConfigVO, nextOn: boolean) {
  if (!canWrite.value || togglingId.value !== null) return;
  togglingId.value = row.configId;
  try {
    await updateAiConfig({ ...row, enabled: nextOn ? '1' : '0', apiKey: '****' } as AiConfigForm, 'settings');
    row.enabled = nextOn ? '1' : '0';
    ElMessage.success(nextOn ? '已恢复可用' : '已停用（立即不可调）');
  } catch (e: any) {
    ElMessage.error(e?.message || '启停失败，状态未改变');
    await loadModels();
  } finally {
    togglingId.value = null;
  }
}

async function onDeleteModel(row: AiConfigVO) {
  if (!canWrite.value || deletingId.value !== null) return;
  try {
    await ElMessageBox.confirm(
      `确认删除模型「${row.modelName}」？删除后该厂商下不再调用它，历史会话与用量不受影响。`,
      '删除模型',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  deletingId.value = row.configId;
  try {
    await delAiConfig(row.configId);
    ElMessage.success('模型已删除');
    await loadModels();
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败');
  } finally {
    deletingId.value = null;
  }
}

/* ---------- 添加 / 编辑模型 ---------- */
const modelDialog = reactive({ visible: false, mode: 'add' as 'add' | 'edit', saving: false });
const modelFormRef = ref<any>();
const editingRow = ref<AiConfigVO | null>(null);
const modelForm = reactive<{
  modelName: string;
  useType: 'CHAT' | 'EMBEDDING';
  apiFormat: string;
  contextWindow: number | undefined;
  maxTokens: number | undefined;
}>({
  modelName: '',
  useType: 'CHAT',
  apiFormat: 'CHAT_COMPLETIONS',
  contextWindow: undefined,
  maxTokens: undefined
});
const modelRules = {
  modelName: [{ required: true, message: '请填写模型名称', trigger: 'blur' }]
};

function openAddModel() {
  editingRow.value = null;
  modelForm.modelName = '';
  modelForm.useType = 'CHAT';
  modelForm.apiFormat = activeApiFormat.value;
  modelForm.contextWindow = undefined;
  modelForm.maxTokens = undefined;
  modelDialog.mode = 'add';
  modelDialog.visible = true;
}
function openEditModel(row: AiConfigVO) {
  editingRow.value = row;
  modelForm.modelName = row.modelName;
  modelForm.useType = (row.useType === 'EMBEDDING' ? 'EMBEDDING' : 'CHAT') as 'CHAT' | 'EMBEDDING';
  modelForm.apiFormat = row.apiFormat || activeApiFormat.value;
  modelForm.contextWindow = row.contextWindow != null && Number(row.contextWindow) > 0 ? Number(row.contextWindow) : undefined;
  modelForm.maxTokens = row.maxTokens != null && Number(row.maxTokens) > 0 ? Number(row.maxTokens) : undefined;
  modelDialog.mode = 'edit';
  modelDialog.visible = true;
}

async function onModelNameBlur() {
  const name = modelForm.modelName.trim();
  if (!name || !activeProvider.value) return;
  if (modelDialog.mode === 'add' && !modelForm.apiFormat) modelForm.apiFormat = activeApiFormat.value;
  try {
    const res: any = await matchAiCapability({ provider: activeProvider.value, model: name });
    if (res?.data?.contextWindow && !modelForm.contextWindow) {
      modelForm.contextWindow = Number(res.data.contextWindow);
    }
  } catch {
    /* 能力目录查不到不挡保存（上下文可手填） */
  }
}

async function saveModel() {
  if (modelDialog.saving) return;
  try {
    await modelFormRef.value?.validate();
  } catch {
    return;
  }
  const name = modelForm.modelName.trim();
  if (!name) return;
  modelDialog.saving = true;
  try {
    const ctx = modelForm.contextWindow && modelForm.contextWindow > 0 ? Number(modelForm.contextWindow) : undefined;
    const maxTok = modelForm.maxTokens && modelForm.maxTokens > 0 ? Number(modelForm.maxTokens) : undefined;
    if (modelDialog.mode === 'edit' && editingRow.value) {
      const payload: any = {
        ...editingRow.value,
        modelName: name,
        useType: modelForm.useType,
        apiFormat: modelForm.apiFormat,
        apiKey: '****',
        clearMaxTokens: maxTok == null
      };
      if (ctx !== undefined) payload.contextWindow = ctx;
      if (maxTok !== undefined) payload.maxTokens = maxTok;
      await updateAiConfig(payload as AiConfigForm, 'settings');
      ElMessage.success('模型已保存');
    } else {
      const payload: AiConfigForm = {
        tenantId: props.tenantId,
        provider: activeProvider.value as any,
        baseUrl: activeBaseUrl.value,
        apiKey: '',
        useType: modelForm.useType,
        apiFormat: modelForm.apiFormat as any,
        modelName: name,
        contextWindow: ctx,
        maxTokens: maxTok,
        enabled: '1'
      };
      await addAiConfig(payload);
      ElMessage.success('模型已添加，保存即生效');
    }
    modelDialog.visible = false;
    await loadModels();
  } catch (e: any) {
    ElMessage.error(e?.message || '保存失败，模型未变更');
  } finally {
    modelDialog.saving = false;
  }
}

/* ---------- 拉取模型 ---------- */
interface PullProgress {
  currentModel: string;
  sent: number;
  remaining: number;
}
const pull = reactive({
  visible: false,
  loading: false,
  error: '',
  models: [] as AiModelVO[],
  selected: [] as string[],
  providerName: '',
  progress: null as PullProgress | null
});
const canAddPulled = computed(() => ownerGate.value && (userStore.permissions || []).some((p) => p === '*:*:*' || p === 'smartdock:ai:add'));
// 停止后已发请求仍可返回。同一身份重新拉取时，直到列表确认入库都不能重发同一型号。
const pullReservations = ref(new Map<string, 'pending' | 'saved'>());
const pullKey = (provider: string, id: string) => JSON.stringify([provider, id]);
const existingModelNames = computed(() => new Set(activeModels.value.map((m) => m.modelName)));
const unavailable = (id: string) => existingModelNames.value.has(id) || pullReservations.value.has(pullKey(activeProvider.value, id));
const selectablePull = computed(() => pull.models.filter((m) => !unavailable(m.modelId)));

// 换弹窗只停止后续发送，换身份还要放弃旧批次的提示和列表刷新。
let pullSession = 0;
let pullIdentity = 0;
function stopPull() {
  pullSession++;
  pull.visible = false;
  pull.loading = false;
  pull.progress = null;
  pull.selected = [];
}
function invalidatePull() {
  pullIdentity++;
  // 添加已结束时，收尾的列表请求可能还没返回。
  if (modelsLoading.value) {
    modelsSeq++;
    modelsLoading.value = false;
  }
  stopPull();
  pull.models = [];
}
watch(
  [() => props.tenantId, () => userStore.userId, canAddPulled],
  ([tenant, user, allowed], [prevTenant, prevUser]) => {
    invalidatePull();
    // 同一账号临时失权后仍需防止重发。换账号或单位时，旧请求只能更新自己的记录。
    if (tenant !== prevTenant || user !== prevUser) pullReservations.value = new Map();
    else if (allowed && pullReservations.value.size) void loadModels();
  },
  { flush: 'sync' }
);

function openPull() {
  if (!canApplyModels.value || !props.tenantId || pull.visible) return;
  pull.visible = true;
  pull.models = [];
  pull.providerName = activePreset.value?.providerName || activeProvider.value;
  void fetchPullModels();
}
async function fetchPullModels() {
  if (!pull.visible || pull.loading || !canApplyModels.value) return;
  const session = ++pullSession;
  pull.loading = true;
  pull.error = '';
  pull.selected = [];
  try {
    const res = await probeAiModels({
      provider: activeProvider.value,
      baseUrl: activeBaseUrl.value,
      apiKey: '',
      tenantId: props.tenantId,
      apiFormat: activeApiFormat.value
    });
    if (session !== pullSession) return;
    pull.models = (res?.data ?? []).slice().sort((a, b) => Number(b.free === true) - Number(a.free === true));
  } catch (e: any) {
    if (session !== pullSession) return;
    pull.models = [];
    pull.error = e?.message || '拉取模型失败，请检查钥匙与接口地址';
  } finally {
    if (session === pullSession) pull.loading = false;
  }
}
function togglePull(id: string, checked: boolean) {
  if (pull.progress || unavailable(id)) return;
  if (checked) {
    if (!pull.selected.includes(id)) pull.selected.push(id);
  } else {
    pull.selected = pull.selected.filter((x) => x !== id);
  }
}
function pullFailure(e: any): string {
  if (e?.response?.data?.msg) return e.response.data.msg;
  if (e?.message === 'Network Error') return '后端接口连接异常';
  if (e?.message?.includes('timeout')) return '系统接口请求超时';
  return e?.message || '添加失败';
}
async function addPulledModels() {
  if (!pull.visible || pull.progress || !canAddPulled.value || !canApplyModels.value) return;
  const ids = [...new Set(pull.selected.filter((id) => !unavailable(id)))];
  if (!ids.length) return;
  const session = pullSession;
  const identity = pullIdentity;
  const providerName = pull.providerName;
  const source = {
    tenantId: props.tenantId,
    provider: activeProvider.value,
    baseUrl: activeBaseUrl.value,
    apiFormat: activeApiFormat.value
  };
  let sent = 0;
  const reservations = pullReservations.value;
  const failures = new Map<string, string>();
  for (const modelName of ids) {
    if (session !== pullSession) break;
    const key = pullKey(source.provider, modelName);
    reservations.set(key, 'pending');
    sent++;
    pull.progress = { currentModel: modelName, sent, remaining: ids.length - sent };
    try {
      await addAiConfig({ ...source, apiKey: '', useType: 'CHAT', modelName, enabled: '1' }, 'batch');
      reservations.set(key, 'saved');
    } catch (e: any) {
      failures.set(modelName, pullFailure(e));
    }
  }
  if (identity === pullIdentity) {
    const ok = sent - failures.size;
    const counts = `${providerName}：成功 ${ok} 个，失败 ${failures.size} 个，未发 ${ids.length - sent} 个`;
    if (failures.size) {
      const details = Array.from(failures, ([id, reason]) => `${id}：${reason}`).join('；');
      ElMessage.error(`${counts}：${details}`);
    } else if (session !== pullSession) {
      ElMessage.warning(counts);
    } else {
      ElMessage.success(`已添加 ${ok} 个模型，保存即生效`);
    }
    await loadModels();
  }
  for (const id of failures.keys()) reservations.delete(pullKey(source.provider, id));
  if (session !== pullSession) return;
  pull.progress = null;
  pull.selected = [...failures.keys()].filter((id) => !unavailable(id));
  if (!failures.size) pull.visible = false;
}

onMounted(() => {
  void init();
});
onBeforeUnmount(() => {
  invalidatePull();
  modelsSeq += 1;
  initSeq += 1;
});
</script>

<style scoped lang="scss">
.msp {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  overflow: hidden;
}
.msp-state {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 28px 24px;
  color: var(--color-foreground-subtle, var(--app-faint));
  font-size: 13px;
}
.msp-err {
  color: var(--el-color-danger, #f56c6c);
}
.msp-body {
  flex: 1;
  min-height: 0;
  display: flex;
  overflow: hidden;
}
.msp-nav {
  width: 208px;
  flex: none;
  margin: 14px 0 14px 14px;
  padding: 6px;
  overflow-y: auto;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-md);
  background: var(--color-card, var(--app-surface));
}
.msp-nav-mobile {
  display: none;
}
.msp-search {
  padding: 0 0 6px;
}
.msp-grp {
  padding: 9px 8px 4px;
  font-size: var(--dcs-font-xs);
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.msp-vendor {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 6px 8px;
  border: 0;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: var(--color-foreground-subtle, var(--app-muted));
  font: inherit;
  font-size: 13px;
  text-align: left;
  cursor: pointer;
  &:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  &.on {
    background: var(--color-selected, var(--app-active));
    color: var(--color-foreground, var(--app-text));
    font-weight: 500;
  }
  &:focus-visible {
    outline: 2px solid var(--color-foreground, var(--app-text));
    outline-offset: 1px;
  }
}
.msp-vname {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.msp-dot {
  width: 6px;
  height: 6px;
  flex: none;
  border-radius: 999px;
  background: var(--color-border, #d9d9d9);
  &.on {
    background: #3fb950;
  }
}
.msp-nav-empty {
  padding: 14px 8px;
  text-align: center;
  font-size: var(--dcs-font-xs);
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.msp-nav-note {
  padding: 6px 8px;
  font-size: var(--dcs-font-xs);
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.msp-detail {
  flex: 1;
  min-width: 0;
  overflow-y: auto;
  padding: 18px 22px 24px;
}
.msp-head {
  display: flex;
  align-items: center;
  gap: 12px;
}
.msp-head-main {
  min-width: 0;
}
.msp-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: var(--dcs-font-2xl);
  line-height: 24px;
  color: var(--color-foreground, var(--app-text));
  b {
    font-weight: 600;
  }
}
.msp-url {
  margin-top: 2px;
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--app-faint));
  word-break: break-all;
}
.msp-pill {
  display: inline-flex;
  align-items: center;
  padding: 0 7px;
  height: 20px;
  border-radius: 999px;
  border: 1px solid var(--color-border, var(--app-border));
  font-size: var(--dcs-font-xs);
  font-weight: 400;
  line-height: 18px;
  color: var(--color-foreground-subtle, var(--app-faint));
  white-space: nowrap;
  &.on,
  &.pos {
    color: #2f855a;
    border-color: #b7ebc8;
    background: #f0fbf4;

    html[data-ws-theme='orig-light'] & {
      color: #206b48;
    }
  }
  &.muted {
    color: var(--color-foreground-subtle, var(--app-faint));
  }
}
.msp-ro {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 18px 22px 24px;
}
.msp-ro-empty {
  padding: 28px 16px;
  border: 1px dashed var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-md);
  text-align: center;
  font-size: 13px;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.msp-ro-provider {
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.msp-models {
  margin-top: 16px;
}
.msp-models-head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 8px;
}
.msp-models-title {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--color-foreground, var(--app-text));
  b {
    font-weight: 600;
  }
}
.msp-count {
  font-size: var(--dcs-font-xs);
  color: var(--color-foreground-subtle, var(--app-faint));
}
.msp-models-acts {
  margin-left: auto;
  display: flex;
  gap: 6px;
}
.msp-list {
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-md);
  background: var(--color-card, var(--app-surface));
  overflow: hidden;
}
.msp-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 12px;
  &:not(:last-child) {
    border-bottom: 1px solid var(--color-border, var(--app-border));
  }
  &.off {
    background: var(--color-surface, var(--app-raised));
    .msp-mname,
    .msp-ctx {
      color: var(--color-foreground-subtle, var(--app-faint));
    }
  }
}
.msp-row-main {
  flex: 1;
  min-width: 0;
  display: flex;
  align-items: center;
  gap: 6px;
}
.msp-mname {
  font-size: 13px;
  font-weight: 500;
  color: var(--color-foreground, var(--app-text));
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.msp-ctx {
  width: 112px;
  flex: none;
  font-size: var(--dcs-font-xs);
  color: var(--color-foreground-subtle, var(--app-faint));
  text-align: right;
  white-space: nowrap;
}
.msp-row-acts {
  flex: none;
  display: flex;
  align-items: center;
  gap: 2px;
  width: 100px;
  justify-content: flex-end;
  :deep(.el-button + .el-button) {
    margin-left: 0;
  }
}
.msp-health {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: var(--dcs-font-xs);
  color: var(--color-foreground-subtle, var(--app-faint));
  &.ok {
    color: var(--el-color-success, #2f855a);
  }
  &.fail {
    color: var(--el-color-danger, #f56c6c);
  }
}
.msp-health-retry {
  flex: none;
  padding: 0;
  height: auto;
}
.msp-empty {
  padding: 18px 12px;
  border: 1px dashed var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-md);
  text-align: center;
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.msp-foot {
  margin: 10px 0 0;
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.msp-dialog-hint {
  margin: 0;
  font-size: 12px;
  line-height: 1.55;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.msp-pull-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.msp-pull-list {
  max-height: 320px;
  overflow-y: auto;
  border: 1px solid var(--el-border-color-lighter, #ebeef5);
  border-radius: 8px;
}
.msp-pull-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 10px;
  cursor: pointer;
  &:not(:last-child) {
    border-bottom: 1px solid var(--el-border-color-extra-light, #f5f6f7);
  }
  &.added {
    cursor: default;
    background: var(--el-fill-color-lighter, #fafafa);
  }
}
.msp-pull-name {
  flex: 1;
  min-width: 0;
  font-size: var(--dcs-font-md);
  font-family: ui-monospace, Consolas, monospace;
  color: var(--el-text-color-primary, #303133);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.msp-pull-progress {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: var(--dcs-radius-md);
  background: var(--color-selected, var(--app-active));
  font-size: var(--dcs-font-xs);
  line-height: 1.55;
  color: var(--color-foreground, var(--app-text));
  overflow-wrap: anywhere;
}
.msp-pull-progress-title {
  font-size: var(--dcs-font-base);
  font-weight: 600;
}
.msp-pull-progress-desc {
  color: var(--color-foreground-subtle, var(--app-faint));
}
@media (max-width: 760px) {
  .msp-body {
    flex-direction: column;
    overflow-y: auto;
  }
  .msp-nav {
    width: auto;
    margin: 10px 12px 0;
    padding: 0;
    border: 0;
    background: transparent;
    overflow: visible;
  }
  .msp-nav-mobile {
    display: block;
  }
  .msp-nav-list {
    display: none;
  }
  .msp-vendor-select {
    width: 100%;
  }
  .msp-models-head {
    flex-wrap: wrap;
  }
  .msp-models-acts {
    flex-wrap: wrap;
  }
  .msp-detail {
    overflow: visible;
    padding: 14px 12px 20px;
  }
  .msp-detail .msp-row {
    flex-wrap: wrap;
    row-gap: 4px;
  }
  .msp-detail .msp-row-main {
    flex-basis: 100%;
  }
  .msp-ctx {
    width: auto;
    flex: 1;
    text-align: left;
  }
  .msp-row-acts {
    width: auto;
  }
}
</style>
