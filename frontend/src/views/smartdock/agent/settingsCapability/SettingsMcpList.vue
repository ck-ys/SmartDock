<template>
  <div class="cap-list-wrap">
    <p class="cap-note">
      <template v-if="canManage">平台级配置：可注册、启停、编辑或删除外部服务；保存后立即生效。</template>
      <template v-else>外部服务由平台管理员统一配置；成员只读查看状态、读写权限与带来的工具。若列表为空，说明平台还没有开放外部服务给你。</template>
    </p>

    <ul class="cap-list">
      <CapabilityRow
        v-for="row in rows"
        :key="row.key"
        :title="row.title"
        :code="row.serverName"
        :desc="row.desc || '暂无说明'"
        :meta="row.meta"
        icon="globe"
        @open="openDetail(row)"
      >
        <template #tags>
          <CapabilityTag :text="row.statusText" :tone="row.statusClass" />
          <CapabilityTag :text="row.transportLabel" tone="is-off" />
          <CapabilityTag :text="row.readOnlyLabel" tone="is-off" />
        </template>
        <template #extra>
          <p v-if="!row.admin && row.tools.length" class="cap-row-note">
            带来的工具：{{ row.tools.join('、') }}
          </p>
          <p v-if="rowErrors[row.key]" class="cap-row-error" role="alert">{{ rowErrors[row.key] }}</p>
        </template>
        <template #actions>
          <el-switch
            v-if="canManage"
            size="small"
            :model-value="displayEnabled(row)"
            :loading="busyKeys[row.key] === true"
            :aria-label="`启用 ${row.title}`"
            @change="(v: boolean | string | number) => onToggle(row, v)"
          />
          <el-button v-if="canManage" size="small" text :disabled="busyKeys[row.key] === true" @click.stop="openEdit(row)">编辑</el-button>
          <el-button size="small" text @click.stop="openDetail(row)">详情</el-button>
        </template>
      </CapabilityRow>
    </ul>

    <!-- 详情抽屉：成员只读可见；管理员可在此继续编辑/删除 -->
    <CapabilityDetailDrawer v-model="detailOpen" :title="detail ? detail.title : '外部服务详情'">
      <template v-for="row in detailList" :key="row.key">
        <div class="cap-detail-meta">
          <CapabilityTag :text="row.statusText" :tone="row.statusClass" />
          <CapabilityTag :text="row.transportLabel" tone="is-off" />
          <CapabilityTag :text="row.readOnlyLabel" tone="is-off" />
        </div>
        <dl class="cap-dl">
          <div><dt>服务名</dt><dd>{{ row.serverName }}</dd></div>
          <div><dt>说明</dt><dd>{{ row.desc || '暂无说明' }}</dd></div>
          <div v-if="row.admin"><dt>脚本 / 地址</dt><dd class="cap-break">{{ row.cmdFull || '未填写' }}</dd></div>
          <div v-if="row.admin"><dt>请求头键名</dt><dd class="cap-break">{{ row.headerKeys || '未配置' }}</dd></div>
          <div v-if="row.admin"><dt>请求头说明</dt><dd>只展示请求头键名，值不会回显。</dd></div>
          <div v-if="row.admin"><dt>备注</dt><dd>{{ row.remark || '无' }}</dd></div>
          <div v-else><dt>能用的人</dt><dd>{{ row.whoCanUse || '—' }}</dd></div>
          <div v-if="!row.admin">
            <dt>带来的工具</dt>
            <dd>{{ row.tools.length ? row.tools.join('、') : '还没有调用过；第一次用过之后这里会列出工具名' }}</dd>
          </div>
        </dl>
        <div v-if="row.admin" class="cap-detail-block">
          <h3>带来的工具</h3>
          <p v-if="row.tools.length">{{ row.tools.join('、') }}</p>
          <p v-else>还没有调用过；第一次用过之后这里会列出工具名</p>
        </div>
      </template>
      <template #footer>
        <div v-if="detail && canManage && detail.admin" class="cap-dw-actions">
          <el-button size="small" @click="openEdit(detail)">编辑</el-button>
          <el-button size="small" type="danger" plain @click="onDelete(detail)">删除</el-button>
        </div>
      </template>
    </CapabilityDetailDrawer>

    <!-- 注册 / 编辑外部服务（仅平台管理员） -->
    <CapabilityDetailDrawer v-model="formOpen" :title="form.id ? '编辑外部服务' : '注册外部服务'">
      <div class="cap-form">
        <div class="cap-field">
          <span class="cap-label">服务名（小写字母开头，3-30 位小写字母 / 数字 / 下划线）</span>
          <el-input v-model="form.serverName" size="small" :disabled="!!form.id" placeholder="如 weather_demo" />
        </div>
        <div class="cap-field">
          <span class="cap-label">显示名</span>
          <el-input v-model="form.displayName" size="small" maxlength="100" placeholder="如：天气查询（试点）" />
        </div>
        <div class="cap-field">
          <span class="cap-label">传输类型</span>
          <el-select v-model="form.transportType" size="small" style="width: 100%" :disabled="!!form.id">
            <el-option label="本地脚本（STDIO）" value="STDIO" />
            <el-option label="网络服务（Streamable HTTP）" value="STREAMABLE_HTTP" />
            <el-option label="网络服务（SSE）" value="SSE" />
          </el-select>
        </div>
        <template v-if="form.transportType === 'STDIO'">
          <div class="cap-field">
            <span class="cap-label">脚本参数（JSON 数组，命令固定 node）</span>
            <el-input v-model="form.argsJson" size="small" placeholder='JSON 数组，如 ["D:/.../weather-server.mjs"]' />
          </div>
        </template>
        <template v-else>
          <div class="cap-field">
            <span class="cap-label">服务地址</span>
            <el-input v-model="form.url" size="small" placeholder="http://127.0.0.1:3000/mcp（host 须在白名单）" />
          </div>
          <div class="cap-field">
            <span class="cap-label">请求头（JSON，仅提交不落明文展示）</span>
            <el-input v-model="form.headers" size="small" placeholder='JSON，如 {"Authorization":"Bearer ..."}；编辑时留空保持原值' />
          </div>
        </template>
        <div class="cap-field">
          <span class="cap-label">备注</span>
          <el-input v-model="form.remark" type="textarea" :rows="2" maxlength="255" placeholder="给管理员看的说明" />
        </div>
        <div class="cap-field cap-field-inline">
          <span class="cap-label">启用</span>
          <el-switch v-model="form.enabledBool" />
        </div>
        <p class="cap-hint">请求头键名由服务端回显、值加密存储且不会回显：编辑时留空 = 保持原有配置，填 <code>{}</code> 可清空。</p>
        <div v-if="formError" class="cap-error" role="alert"><p>{{ formError }}</p></div>
      </div>
      <template #footer>
        <div class="cap-dw-actions">
          <el-button size="small" :disabled="formBusy" @click="formOpen = false">取消</el-button>
          <el-button size="small" type="primary" :loading="formBusy" @click="submitForm">保存</el-button>
        </div>
      </template>
    </CapabilityDetailDrawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 设置页「MCP」分节原生清单（2026-12-18 大批次 2 · Q3-1 / Q7-1）。
 * - 平台管理员（superadmin + assistant:config）：全量清单（含停用）→ 启停乐观回滚、注册/编辑抽屉、删除二次确认；
 * - 成员：listAssistantMcpMembers 只读清单，不渲染开关与注册入口；
 * - 请求头永远只回键名，前端不回显、不打印明文。
 */
import { computed, reactive, ref, watch } from 'vue';
import { ElMessageBox } from 'element-plus';
import {
  deleteAssistantMcpServer,
  saveAssistantMcpServer,
  toggleAssistantMcpServer
} from '@/api/smartdock/assistant';
import CapabilityRow from './CapabilityRow.vue';
import CapabilityTag from './CapabilityTag.vue';
import CapabilityDetailDrawer from './CapabilityDetailDrawer.vue';
import {
  buildMcpSavePayload,
  resolveErrorMessage,
  runOptimisticToggle,
  validateMcpServerInput,
  type McpListRow
} from './capabilityList';

const props = defineProps<{
  rows: McpListRow[];
  canManage: boolean;
}>();

const emit = defineEmits<{ (e: 'changed'): void }>();

type McpTransportType = 'STDIO' | 'STREAMABLE_HTTP' | 'SSE';

const rowErrors = reactive<Record<string, string>>({});
const rowOverrides = reactive<Record<string, boolean>>({});
const busyKeys = reactive<Record<string, boolean>>({});

function displayEnabled(row: McpListRow): boolean {
  if (Object.prototype.hasOwnProperty.call(rowOverrides, row.key)) return rowOverrides[row.key];
  return row.enabled;
}

async function onToggle(row: McpListRow, v: boolean | string | number) {
  if (!props.canManage) return;
  if (!row.admin) return;
  const next = v === true || v === 1 || v === '1';
  const current = displayEnabled(row);
  rowErrors[row.key] = '';
  busyKeys[row.key] = true;
  try {
    const res = await runOptimisticToggle({
      current,
      next,
      apply: (val) => {
        rowOverrides[row.key] = val;
      },
      request: async () => {
        await toggleAssistantMcpServer(row.id, next ? '1' : '0');
      },
      refresh: async () => {
        emit('changed');
      }
    });
    if (!res.ok) {
      rowErrors[row.key] = res.error;
    }
  } finally {
    busyKeys[row.key] = false;
  }
}

async function onDelete(row: McpListRow) {
  if (!props.canManage) return;
  if (!row.admin) return;
  try {
    await ElMessageBox.confirm(
      `确定删除外部服务「${row.title}」吗？删除后助手将不能再使用它带来的工具；调用记录保留，但该配置删除后不可恢复。`,
      '删除外部服务',
      { type: 'warning', confirmButtonText: '删除', cancelButtonText: '取消' }
    );
  } catch {
    return;
  }
  rowErrors[row.key] = '';
  busyKeys[row.key] = true;
  try {
    await deleteAssistantMcpServer(row.id);
    if (detail.value?.key === row.key) detailOpen.value = false;
    emit('changed');
  } catch (e) {
    rowErrors[row.key] = resolveErrorMessage(e, '删除失败，请稍后重试');
  } finally {
    busyKeys[row.key] = false;
  }
}

/* ---------- 详情抽屉（成员只读可见；管理员可编辑/删除） ---------- */

const detail = ref<McpListRow | null>(null);
const detailOpen = ref(false);
const detailList = computed<McpListRow[]>(() => (detail.value ? [detail.value] : []));

function openDetail(row: McpListRow) {
  detail.value = row;
  detailOpen.value = true;
}

/* ---------- 注册 / 编辑表单 ---------- */

const formOpen = ref(false);
const formBusy = ref(false);
const formError = ref('');
const form = reactive<{
  id: string;
  serverName: string;
  displayName: string;
  transportType: McpTransportType;
  argsJson: string;
  url: string;
  headers: string;
  remark: string;
  enabledBool: boolean;
}>({
  id: '',
  serverName: '',
  displayName: '',
  transportType: 'STDIO',
  argsJson: '',
  url: '',
  headers: '',
  remark: '',
  enabledBool: true
});

function normalizeTransport(value?: string): McpTransportType {
  if (value === 'STREAMABLE_HTTP') return 'STREAMABLE_HTTP';
  if (value === 'SSE') return 'SSE';
  return 'STDIO';
}

function resetForm(row?: McpListRow) {
  form.id = row?.id ?? '';
  form.serverName = row?.serverName ?? '';
  form.displayName = row?.displayName ?? '';
  form.transportType = normalizeTransport(row?.transportType);
  form.argsJson = row && row.transportType === 'STDIO' ? row.cmdFull || '' : '';
  form.url = row && row.transportType !== 'STDIO' ? row.cmdFull || '' : '';
  form.headers = '';
  form.remark = row?.remark ?? '';
  form.enabledBool = row ? row.enabled : true;
  formError.value = '';
}

function openRegister() {
  if (!props.canManage) return;
  resetForm();
  formOpen.value = true;
}

function openEdit(row: McpListRow) {
  if (!props.canManage) return;
  if (!row.admin) return;
  resetForm(row);
  formOpen.value = true;
}

async function submitForm() {
  if (!props.canManage) return;
  const firstError = validateMcpServerInput(form);
  if (firstError) {
    formError.value = firstError;
    return;
  }
  const payload = buildMcpSavePayload({
    id: form.id || undefined,
    serverName: form.serverName,
    displayName: form.displayName,
    transportType: form.transportType,
    argsJson: form.argsJson,
    url: form.url,
    headers: form.headers,
    remark: form.remark,
    enabled: form.enabledBool
  });
  formBusy.value = true;
  formError.value = '';
  try {
    await saveAssistantMcpServer(payload);
    formOpen.value = false;
    emit('changed');
  } catch (e) {
    formError.value = resolveErrorMessage(e, '保存外部服务失败，请稍后重试');
  } finally {
    formBusy.value = false;
  }
}

watch(
  () => props.rows,
  (rows) => {
    for (const key of Object.keys(rowOverrides)) delete rowOverrides[key];
    for (const key of Object.keys(rowErrors)) delete rowErrors[key];
    for (const key of Object.keys(busyKeys)) delete busyKeys[key];
    if (detail.value) {
      const next = rows.find((r) => r.key === detail.value?.key);
      if (next) detail.value = next;
    }
  }
);

defineExpose({ openRegister });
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
.cap-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
  border-top: 1px solid var(--app-rule);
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
.cap-break {
  word-break: break-all;
}
.cap-detail-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);

  h3 {
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-md);
    font-weight: 600;
  }
  p {
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    line-height: 1.5;
    overflow-wrap: anywhere;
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
.cap-field-inline {
  flex-direction: row;
  align-items: center;
  gap: 8px;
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

  code {
    font-size: var(--dcs-font-xs);
  }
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
}
</style>
