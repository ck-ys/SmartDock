<template>
  <div :class="embedded ? 'retention-embed' : 'dcs-ops-page retention-page'" data-retention-content>
    <OperationsPageHeader
      v-if="!embedded"
      title="数据保留说明"
      subtitle="消息、会话、写操作审计与工作区保留多久、到期怎么清理、如何导出或删除我的数据。便于内部审计与追溯，不构成合规认证。"
    >
      <template #actions>
        <el-button :icon="Refresh" :loading="loading" @click="loadPolicy">刷新</el-button>
      </template>
    </OperationsPageHeader>
    <div v-else class="retention-embed-bar">
      <span>保留多久、到期怎么清理，以及导出或删除我的数据。</span>
      <el-button size="small" :loading="loading" @click="loadPolicy">刷新</el-button>
    </div>

    <el-card shadow="never" class="retention-card">
      <div v-if="loading" class="retention-state">正在读取保留说明…</div>
      <div v-else-if="loadError" class="retention-state">
        <p class="ui-error">保留说明暂时读不到，点「重试」再试。</p>
        <el-button size="small" @click="loadPolicy">重试</el-button>
      </div>
      <template v-else>
        <div class="ui-kpi-strip retention-strip">
          <div v-for="item in policyView.items" :key="item.key" class="ui-kpi">
            <span class="ui-kpi__label">{{ item.label }}</span>
            <strong class="ui-kpi__value">{{ item.value }}</strong>
            <span class="ui-kpi__hint">{{ item.desc }}</span>
          </div>
        </div>
        <p v-if="!policyView.complete" class="retention-warn">部分保留口径后端未返回，已按 -- 显示；请管理员核对后端策略接口。</p>
        <ul class="retention-notes">
          <li v-for="note in policyView.notes" :key="note">{{ note }}</li>
        </ul>
        <p class="retention-disclaimer">{{ policyView.disclaimer }}</p>
      </template>
    </el-card>

    <el-card shadow="never" class="retention-card">
      <template #header>
        <span class="retention-title">我的数据</span>
      </template>
      <p class="retention-hint">
        个人数据按「仅本人」归属：管理员在租户作用域也只能看自己的会话、记忆与文件。导出与删除都会记入审计；删除后个人内容不可恢复，财务与审计记录匿名保留。
      </p>
      <div class="retention-actions">
        <el-button type="primary" plain :loading="exporting" @click="onExportMyData">导出我的数据</el-button>
        <el-button type="danger" plain :loading="deleting" @click="onDeleteMyData">删除我的数据</el-button>
      </div>
      <p v-if="deleteError" class="ui-error">删除我的数据失败，请稍后再试。</p>
    </el-card>
  </div>
</template>

<script setup lang="ts">
/**
 * 数据保留说明页（Q20-1，落点 views/smartdock/assistant/retention/index.vue）。
 *
 * 入口与路由：
 * - 菜单 12081：baseline/02_reference.sql 与 migration/2026-12-17_settings_scope_lifecycle_scope_wallet.sql，
 *   component = `smartdock/assistant/retention/index`，权限 `smartdock:assistant:use`（全员可读）；
 * - 路由常量 `ASSISTANT_RETENTION_PATH` = `/ai/assistant-retention`（router/index.ts:27）；
 * - 工作台设置页 `agent/settings.vue` 的 `openRetentionPage` 提供跳转入口。
 */
import { Refresh } from '@element-plus/icons-vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import {
  getAssistantRetentionPolicy,
  exportMyAssistantData,
  deleteMyAssistantData,
  type AssistantRetentionPolicyVO
} from '@/api/smartdock/assistant/retention';
import { buildRetentionPolicyView } from './retentionView';

defineOptions({ name: 'AssistantRetention' });

/** embedded=true 供工作台设置壳内抽屉复用：不重复渲染页头，只渲染说明与「我的数据」卡 */
defineProps<{ embedded?: boolean }>();

const loading = ref(false);
const loadError = ref(false);
const policy = ref<AssistantRetentionPolicyVO | null>(null);
const policyView = computed(() => buildRetentionPolicyView(policy.value));

const exporting = ref(false);
const deleting = ref(false);
const deleteError = ref(false);

const loadPolicy = async () => {
  loading.value = true;
  loadError.value = false;
  try {
    const res: any = await getAssistantRetentionPolicy();
    const data = res?.data ?? res ?? null;
    policy.value = data && typeof data === 'object' ? data : null;
    loadError.value = !policy.value;
  } catch {
    policy.value = null;
    loadError.value = true;
  } finally {
    loading.value = false;
  }
};

const onExportMyData = async () => {
  exporting.value = true;
  try {
    await exportMyAssistantData();
  } catch {
    ElMessage.error('导出我的数据失败，请稍后再试');
  } finally {
    exporting.value = false;
  }
};

const onDeleteMyData = async () => {
  try {
    await ElMessageBox.confirm(
      '删除我的数据？个人会话、消息、记忆、偏好、附件与通知将按清理清单处理且不可恢复；财务与审计记录匿名保留。操作会记入审计。',
      '删除我的数据',
      { confirmButtonText: '确认删除', cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  deleting.value = true;
  deleteError.value = false;
  try {
    await deleteMyAssistantData();
    ElMessage.success('删除我的数据请求已完成，处理结果会记入审计');
  } catch {
    deleteError.value = true;
    ElMessage.error('删除我的数据失败，请稍后再试');
  } finally {
    deleting.value = false;
  }
};

onMounted(loadPolicy);
</script>

<style scoped>
.retention-embed {
  min-width: 0;
}
.retention-embed-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
  color: var(--app-muted);
  font-size: 13px;
}
.retention-card {
  margin-bottom: 12px;
  min-width: 0;
}
.retention-card :deep(.el-card__body) {
  padding: 16px;
}
.retention-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  padding: 8px 0;
  color: var(--app-muted);
  font-size: 13px;
}
.retention-state .ui-error {
  margin: 0;
}
.retention-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--app-text);
}
.retention-strip {
  margin-top: 0;
}
.retention-warn {
  margin: 12px 0 0;
  font-size: 12px;
  color: var(--app-faint);
}
.retention-notes {
  margin: 12px 0 0;
  padding-left: 18px;
  color: var(--app-muted);
  font-size: 13px;
  line-height: 22px;
}
.retention-disclaimer {
  margin: 10px 0 0;
  padding: 8px 12px;
  border: 1px solid var(--app-rule);
  border-radius: 8px;
  background: var(--app-surface);
  color: var(--app-muted);
  font-size: 12px;
  line-height: 20px;
}
.retention-hint {
  margin: 0 0 12px;
  color: var(--app-muted);
  font-size: 13px;
  line-height: 22px;
}
.retention-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
</style>
