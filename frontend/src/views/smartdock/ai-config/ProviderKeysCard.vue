<template>
  <div class="pkc" :class="{ 'pkc-compact': compact }">
    <div class="pkc-head">
      <div class="pkc-head-l">
        <b>API 钥匙</b>
        <span class="pkc-badge">{{ summaryText }}</span>
      </div>
      <div class="pkc-head-r">
        <el-button v-if="keys.length" size="small" :loading="balanceLoading" :disabled="!canEdit" @click="refreshBalances">查余额</el-button>
        <el-button v-if="canEdit" size="small" type="primary" plain icon="Plus" @click="openAdd">添加钥匙</el-button>
      </div>
    </div>

    <div v-if="loading && !keys.length" class="pkc-empty">正在读取钥匙…</div>
    <div v-else-if="error" class="pkc-empty pkc-err">
      <span>钥匙列表暂时取不到：{{ error }}</span>
      <el-button link type="primary" @click="load">重试</el-button>
    </div>
    <div v-else-if="!keys.length" class="pkc-empty">
      <span>还没有钥匙。{{ canEdit ? '添加一把后即可调用该厂商模型。' : '请负责人添加。' }}</span>
    </div>
    <div v-else class="pkc-list">
      <div v-for="row in keys" :key="row.id" class="pkc-row" :class="{ off: row.enabled === '0' }">
        <el-tooltip :content="toggleTip(row)" placement="top">
          <span class="pkc-switch">
            <el-switch
              :model-value="row.enabled !== '0'"
              size="small"
              :disabled="!canEdit || switchingId === row.id"
              :aria-label="`${row.label || '钥匙'} 启停开关`"
              @change="(v) => onToggle(row, v === true)"
            />
          </span>
        </el-tooltip>
        <span class="pkc-label">
          <b>{{ row.label || '未命名' }}</b>
          <span v-if="row.primary" class="pkc-pill blue">主钥匙</span>
          <span v-if="row.enabled === '0'" class="pkc-pill">已停用</span>
        </span>
        <code class="pkc-mask">{{ row.apiKeyMask || '****' }}</code>
        <span class="pkc-bal">{{ balanceText(row) }}</span>
        <span class="pkc-st" :class="{ off: row.enabled === '0' || row.balanceStatus === 'FAILED' }">{{ statusText(row) }}</span>
        <span class="pkc-acts">
          <el-tooltip content="编辑钥匙" placement="top">
            <el-button link type="primary" icon="Edit" :disabled="!canEdit" :aria-label="`编辑 ${row.label || '钥匙'}`" @click="openEdit(row)" />
          </el-tooltip>
          <el-tooltip :content="deleteTip(row)" placement="top">
            <el-button
              link
              type="danger"
              icon="Delete"
              :disabled="!canDelete || isLastEnabled(row)"
              :aria-label="`删除 ${row.label || '钥匙'}`"
              @click="onDelete(row)"
            />
          </el-tooltip>
        </span>
      </div>
    </div>

    <div class="pkc-foot">
      多把钥匙自动轮询 · 失败/限流自动冷却切下一把 · 余额耗尽自动跳过 · 最后一把启用中的钥匙不能删除或停用 · 只有负责人可改
    </div>

    <el-drawer v-model="drawer.visible" :title="drawer.title" size="480px" append-to-body class="ai-key-drawer">
      <el-form ref="formRef" :model="form" :rules="rules" label-position="top">
        <el-form-item label="标签">
          <el-input v-model="form.label" placeholder="如「生产主号 / 备用账号」，留空自动编号" maxlength="40" />
        </el-form-item>
        <el-form-item label="接口地址" prop="baseUrl">
          <el-input v-model="form.baseUrl" :placeholder="baseUrlPlaceholder" :disabled="provider !== 'CUSTOM' && !!presetBaseUrl" />
          <div class="pkc-hint">{{ baseUrlHint }}</div>
        </el-form-item>
        <el-form-item label="接口格式">
          <el-select v-model="form.apiFormat" style="width: 100%">
            <el-option v-for="f in formats" :key="f.value" :label="f.label" :value="f.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="API Key" prop="apiKey">
          <el-input v-model="form.apiKey" type="password" show-password autocomplete="new-password" :placeholder="editing ? '留空=沿用当前密钥' : '新增钥匙必须填写 API Key'" />
          <div v-if="editingMask" class="pkc-hint">当前密钥：{{ editingMask }}</div>
        </el-form-item>
        <el-form-item label="控制台链接">
          <el-input v-model="form.consoleUrl" placeholder="可选：厂商控制台直达链接（充值/查用量）" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark" type="textarea" :rows="2" placeholder="可选" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="drawer.visible = false">取 消</el-button>
        <el-button type="primary" :loading="saving" @click="save">保 存</el-button>
      </template>
    </el-drawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 厂商钥匙列表卡（2026-12-16 业务走向板 Q2 附 K-1）：
 * 工作台设置壳「模型设置」右栏与企业后台「AI 模型与钥匙」厂商详情共用同一个组件、
 * 同一组 /ai-config/access* 接口、同一张 ai_provider_access 多行表——两页天然同步。
 *
 * 权限：写操作后端 @OwnerOnly + smartdock:ai:edit/remove，前端按同一权限串提前禁用/隐藏；
 * 「最后一把启用中的钥匙不能删除或停用」后端 409 兜底，前端提前禁用并写明原因。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { useUserStore } from '@/store/modules/user';
import { useDeploymentStore } from '@/store/modules/deployment';
import {
  addAiProviderAccessKey,
  changeAiKeyStatus,
  deleteAiKey,
  listAiApiFormats,
  listAiProviderAccessKeys,
  listAiProviderPresets,
  refreshAllAiKeyBalances,
  updateAiProviderAccess
} from '@/api/smartdock/ai';
import type { AiApiFormatVO, AiProviderPresetVO } from '@/api/smartdock/ai';
import type { AiProviderAccessForm, AiProviderAccessVO } from '@/api/smartdock/ai/types';

const props = withDefaults(defineProps<{ tenantId: string; provider: string; compact?: boolean }>(), {
  compact: false
});
const emit = defineEmits<{ (e: 'changed'): void; (e: 'loaded', keys: AiProviderAccessVO[]): void }>();

const userStore = useUserStore();
const deployStore = useDeploymentStore();
// Q2：钥匙写接口全部 @OwnerOnly——Solo/Shared 仅 owner，Org 走角色权限。
const ownerGate = computed(() => deployStore.mode === 'org' || deployStore.vo?.owner === true);
const perms = computed(() => userStore.permissions || []);
const canEdit = computed(
  () => ownerGate.value && (perms.value.includes('*:*:*') || perms.value.includes('smartdock:ai:edit'))
);
/** 删除归 ai:remove（后端 @OwnerOnly + ai:remove）；只有编辑权时不放出删除按钮 */
const canDelete = computed(
  () => ownerGate.value && (perms.value.includes('*:*:*') || perms.value.includes('smartdock:ai:remove'))
);

const keys = ref<AiProviderAccessVO[]>([]);
const loading = ref(false);
const error = ref('');
const switchingId = ref<string | number | null>(null);
const balanceLoading = ref(false);

const enabledCount = computed(() => keys.value.filter((k) => k.enabled !== '0').length);
const summaryText = computed(() => (keys.value.length ? `${keys.value.length} 把 · ${enabledCount.value} 启用` : '未配置'));

function isLastEnabled(row: AiProviderAccessVO) {
  return row.enabled !== '0' && enabledCount.value <= 1;
}
function toggleTip(row: AiProviderAccessVO) {
  if (!canEdit.value) return '只有负责人可改';
  if (row.enabled !== '0' && isLastEnabled(row)) return '最后一把启用中的钥匙不能删除或停用';
  return row.enabled === '0' ? '启用这把钥匙' : '停用这把钥匙';
}
function deleteTip(row: AiProviderAccessVO) {
  if (!canDelete.value) return '当前账号没有删除钥匙的权限';
  if (isLastEnabled(row)) return '最后一把启用中的钥匙不能删除或停用';
  return '删除钥匙';
}
function balanceText(row: AiProviderAccessVO) {
  if (row.balanceAmount == null || row.balanceAmount === '') return '--';
  const n = Number(row.balanceAmount);
  if (Number.isNaN(n)) return '--';
  return `${row.balanceCurrency || 'CNY'} ${n.toFixed(2)}`;
}
function statusText(row: AiProviderAccessVO) {
  if (row.enabled === '0') return '已停用';
  if (row.balanceStatus === 'FAILED') return '查询失败';
  return '正常';
}

let loadSeq = 0;

async function load() {
  if (!props.tenantId || !props.provider) return;
  const seq = ++loadSeq;
  loading.value = true;
  error.value = '';
  try {
    const res: any = await listAiProviderAccessKeys({ tenantId: props.tenantId, provider: props.provider as any });
    if (seq !== loadSeq) return;
    keys.value = (res?.data ?? []) as AiProviderAccessVO[];
    emit('loaded', keys.value);
  } catch (e: any) {
    if (seq !== loadSeq) return;
    keys.value = [];
    error.value = e?.message || '请求失败';
    emit('loaded', []);
  } finally {
    if (seq === loadSeq) loading.value = false;
  }
}

async function onToggle(row: AiProviderAccessVO, nextOn: boolean) {
  if (!canEdit.value || row.id == null) return;
  if (!nextOn && isLastEnabled(row)) {
    ElMessage.warning('最后一把启用中的钥匙不能删除或停用；如要替换，请先添加新钥匙');
    return;
  }
  switchingId.value = row.id;
  try {
    await changeAiKeyStatus(row.id, nextOn ? '1' : '0');
    ElMessage.success(nextOn ? '已启用' : '已停用');
    await load();
    emit('changed');
  } catch (e: any) {
    ElMessage.error(e?.message || '操作失败，已恢复原状态');
    await load();
  } finally {
    switchingId.value = null;
  }
}

async function onDelete(row: AiProviderAccessVO) {
  if (!canDelete.value || row.id == null) return;
  if (isLastEnabled(row)) {
    ElMessage.warning('最后一把启用中的钥匙不能删除或停用');
    return;
  }
  try {
    await ElMessageBox.confirm(`确认删除钥匙「${row.label || '未命名'}」？删除后不可恢复。`, '删除钥匙', { type: 'warning' });
  } catch {
    return;
  }
  try {
    await deleteAiKey(row.id);
    ElMessage.success('已删除');
    await load();
    emit('changed');
  } catch (e: any) {
    ElMessage.error(e?.message || '删除失败');
  }
}

async function refreshBalances() {
  if (!canEdit.value || balanceLoading.value) return;
  balanceLoading.value = true;
  try {
    const res: any = await refreshAllAiKeyBalances({ tenantId: props.tenantId, provider: props.provider });
    const rows = (res?.data ?? []) as AiProviderAccessVO[];
    if (rows.length) keys.value = rows;
    else await load();
    ElMessage.success('余额已刷新');
  } catch (e: any) {
    ElMessage.error(e?.message || '查余额失败');
  } finally {
    balanceLoading.value = false;
  }
}

/* ---------- 新增 / 编辑抽屉（沿用 480px 钥匙抽屉） ---------- */
const presets = ref<AiProviderPresetVO[]>([]);
const formats = ref<AiApiFormatVO[]>([
  { value: 'CHAT_COMPLETIONS', label: 'Chat Completions（OpenAI 兼容）', path: '/chat/completions' },
  { value: 'ANTHROPIC_MESSAGES', label: 'Anthropic Messages（Claude 格式）', path: '/v1/messages' },
  { value: 'RESPONSES', label: 'Responses（OpenAI 新版）', path: '/responses' }
]);
const presetBaseUrl = computed(() => presets.value.find((p) => p.provider === props.provider)?.baseUrl || '');
const baseUrlPlaceholder = computed(() => presetBaseUrl.value || '请输入 OpenAI 兼容接口地址');
const baseUrlHint = computed(() => {
  if (props.provider === 'CUSTOM' || !presetBaseUrl.value) return '该厂商没有预置地址，必须填写接口地址';
  return `预置官方地址：${presetBaseUrl.value}（自动带入）`;
});
const drawer = reactive({ visible: false, title: '添加钥匙' });
const editing = ref(false);
const editingMask = ref('');
const saving = ref(false);
const formRef = ref<any>();
const form = ref<AiProviderAccessForm>({ tenantId: props.tenantId, provider: props.provider as any, baseUrl: '', apiKey: '', apiFormat: 'CHAT_COMPLETIONS', consoleUrl: '', remark: '', label: '' });
const rules = computed(() => ({
  apiKey: editing.value ? [] : [{ required: true, message: '新增钥匙必须填写 API Key', trigger: 'blur' }],
  baseUrl: props.provider === 'CUSTOM' || !presetBaseUrl.value ? [{ required: true, message: '请填写接口地址', trigger: 'blur' }] : []
}));

function openAdd() {
  editing.value = false;
  editingMask.value = '';
  form.value = {
    tenantId: props.tenantId,
    provider: props.provider as any,
    baseUrl: presetBaseUrl.value || '',
    apiKey: '',
    apiFormat: 'CHAT_COMPLETIONS',
    consoleUrl: '',
    remark: '',
    label: ''
  };
  drawer.title = '添加钥匙';
  drawer.visible = true;
}
function openEdit(row: AiProviderAccessVO) {
  editing.value = true;
  editingMask.value = row.apiKeyMask || '';
  form.value = {
    id: row.id,
    tenantId: props.tenantId,
    provider: props.provider as any,
    baseUrl: row.baseUrl || presetBaseUrl.value || '',
    apiKey: '',
    apiFormat: row.apiFormat || 'CHAT_COMPLETIONS',
    consoleUrl: row.consoleUrl || '',
    remark: row.remark || '',
    label: row.label || ''
  };
  drawer.title = `编辑钥匙 · ${row.label || row.apiKeyMask || '未命名'}`;
  drawer.visible = true;
}

async function save() {
  if (saving.value) return;
  try {
    await formRef.value?.validate();
  } catch {
    return;
  }
  saving.value = true;
  try {
    const payload: AiProviderAccessForm = { ...form.value, tenantId: props.tenantId, provider: props.provider as any };
    if (!editing.value) {
      payload.baseUrl = payload.baseUrl || presetBaseUrl.value || '';
    }
    const res: any = editing.value ? await updateAiProviderAccess(payload) : await addAiProviderAccessKey(payload);
    const n = res?.data?.affectedModelCount;
    ElMessage.success(n != null ? `已保存，新钥匙立即生效于该厂商的 ${n} 个模型` : '钥匙已保存');
    drawer.visible = false;
    await load();
    emit('changed');
  } catch (e: any) {
    // request.ts 已统一弹错；这里再给一条明确回执，不谎报成功
    ElMessage.error(e?.message || '保存失败，请检查填写内容后重试');
  } finally {
    saving.value = false;
  }
}

onMounted(async () => {
  if (!deployStore.loaded) await deployStore.fetch();
  try {
    const [p, f]: any[] = await Promise.all([listAiProviderPresets(), listAiApiFormats()]);
    presets.value = p?.data || [];
    if (f?.data?.length) formats.value = f.data;
  } catch {
    /* 预置地址取不到时仍可手填 */
  }
  await load();
});
watch(
  () => [props.tenantId, props.provider],
  () => {
    void load();
  }
);
</script>

<style scoped lang="scss">
.pkc {
  margin-top: 12px;
  border: 1px solid var(--el-border-color-lighter, #e4e7ed);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color, #fff);
  overflow: hidden;
  font-size: 12px;
}
.pkc-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 7px 10px;
  border-bottom: 1px solid var(--el-border-color-extra-light, #f2f3f5);
  background: var(--el-fill-color-lighter, #fafafa);
}
.pkc-head-l {
  display: flex;
  align-items: center;
  gap: 6px;
  b {
    font-size: 13px;
    color: var(--el-text-color-primary, #303133);
  }
}
.pkc-badge {
  padding: 1px 7px;
  border-radius: 999px;
  border: 1px solid var(--el-border-color, #dcdfe6);
  color: var(--el-text-color-secondary, #606266);
  font-size: var(--dcs-font-xs);
  line-height: 17px;
}
.pkc-head-r {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 6px;
}
.pkc-list {
  max-height: 168px;
  overflow-y: auto;
}
.pkc-row {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 6px 10px;
  border-bottom: 1px solid var(--el-border-color-extra-light, #f2f3f5);
  &.off {
    background: var(--el-fill-color-lighter, #fafafa);
    .pkc-label b,
    .pkc-mask,
    .pkc-bal {
      color: var(--el-text-color-placeholder, #a8abb2);
    }
  }
}
.pkc-switch {
  flex: none;
  display: inline-flex;
}
.pkc-label {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 108px;
  b {
    font-weight: 600;
    color: var(--el-text-color-primary, #303133);
    white-space: nowrap;
  }
}
.pkc-pill {
  padding: 0 5px;
  border-radius: 999px;
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  border: 1px solid var(--el-border-color, #dcdfe6);
  color: var(--el-text-color-secondary, #606266);
  white-space: nowrap;
  &.blue {
    color: var(--el-color-primary, #409eff);
    border-color: var(--el-color-primary-light-5, #b3d8ff);
    background: var(--el-color-primary-light-9, #ecf5ff);
  }
}
.pkc-mask {
  font-family: ui-monospace, Consolas, monospace;
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-regular, #606266);
  background: var(--el-fill-color, #f5f7fa);
  border-radius: 4px;
  padding: 1px 5px;
}
.pkc-bal {
  margin-left: auto;
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-primary, #303133);
  white-space: nowrap;
}
.pkc-st {
  width: 46px;
  text-align: right;
  font-size: var(--dcs-font-xs);
  color: var(--el-color-success, #67c23a);
  white-space: nowrap;
  &.off {
    color: var(--el-text-color-placeholder, #a8abb2);
  }
}
.pkc-acts {
  display: inline-flex;
  gap: 0;
  flex: none;
}
.pkc-empty {
  padding: 16px 12px;
  text-align: center;
  color: var(--el-text-color-secondary, #606266);
  font-size: 12px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
}
.pkc-err {
  color: var(--el-color-danger, #f56c6c);
}
.pkc-foot {
  padding: 6px 10px;
  font-size: var(--dcs-font-xs);
  line-height: 1.55;
  color: var(--el-text-color-secondary, #909399);
  background: var(--el-fill-color-lighter, #fafafa);
  border-top: 1px solid var(--el-border-color-extra-light, #f2f3f5);
}
.pkc-hint {
  margin-top: 3px;
  font-size: var(--dcs-font-xs);
  color: var(--el-text-color-secondary, #909399);
  line-height: 1.5;
}
/* 窄屏：钥匙行拆两行——第一行开关+标签+操作图标（固定靠右），第二行掩码+余额+状态；
   避免 390 宽度下掩码与删除图标被卡片裁切 */
@media (max-width: 640px) {
  .pkc-row {
    flex-wrap: wrap;
    row-gap: 4px;
  }
  .pkc-switch {
    order: 0;
  }
  .pkc-label {
    order: 1;
    flex: 1 1 auto;
    min-width: 0;
  }
  .pkc-acts {
    order: 2;
  }
  .pkc-mask {
    order: 3;
    max-width: 100%;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .pkc-bal {
    order: 4;
    margin-left: 0;
  }
  .pkc-st {
    order: 5;
    width: auto;
    margin-left: auto;
  }
}
</style>
