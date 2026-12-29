<template>
  <div class="app-container dcs-ops-page tma-page">
    <OperationsPageHeader title="记忆" subtitle="租户长期记忆设置" />

    <!-- 无权限：明确说明，不读也不改租户配置（后端 smartdock:assistant:config + @OwnerOnly 兜底） -->
    <section v-if="!canConfig" class="tma-card tma-state" aria-label="无权限">
      <b>没有权限查看或修改租户记忆设置</b>
      <p>当前账号没有查看或修改租户记忆设置的权限，不能查看或修改租户长期记忆开关。</p>
      <p>如需修改请联系租户管理员；你自己的个人记忆可在工作台『设置 → 记忆』查看和修改。</p>
    </section>

    <template v-else>
      <section v-loading="loading" class="tma-card" aria-label="租户记忆设置">
        <p v-if="!ownerGate" class="tma-owner-note" role="note">当前部署下只有负责人可以修改这些配置，你当前为只读。</p>
        <p v-if="loadError" class="tma-error" role="alert">
          {{ loadError }}
          <el-button link type="primary" size="small" @click="loadConfig">重试</el-button>
        </p>
        <SettingRow title="长期记忆" desc="开启后用户偏好跨会话生效；成员在工作台『设置 → 记忆』查看和修改">
          <el-switch v-model="memoryOn" :loading="saving" :disabled="!canEdit" :title="canEdit ? '' : '仅负责人可改'" @change="onMemoryToggle" />
          <span class="tma-val">{{ memoryOn ? '已开启' : '未开启' }}</span>
        </SettingRow>
        <SettingRow
          title="回合结束后自动记"
          desc="开启后，每段有内容的对话结束后会调用模型，把值得长期记住的偏好记下来（解析失败最多再试 1 次；默认开启；长期记忆关闭时不起作用）"
        >
          <el-switch
            v-model="memoryAutoOn"
            :loading="saving"
            :disabled="!canEdit || !memoryOn || saving"
            :title="!canEdit ? '仅负责人可改' : memoryOn ? '' : '先开长期记忆'"
            @change="onMemoryAutoToggle"
          />
          <span class="tma-val">{{ !memoryOn ? '先开长期记忆' : memoryAutoOn ? '已开启' : '未开启' }}</span>
        </SettingRow>
        <SettingRow
          title="自动整理"
          desc="记忆多了以后由系统自动合并重复、归档不常用的；默认只出整理方案不改记忆（首周），可改成自动应用；长期记忆关闭时不起作用"
        >
          <el-select
            v-model="memoryConsolidateMode"
            size="small"
            style="width: 168px"
            :disabled="!canEdit || !memoryOn || saving"
            :title="!canEdit ? '仅负责人可改' : memoryOn ? '' : '先开长期记忆'"
            @change="onMemoryConsolidateChange"
          >
            <el-option label="只出不改（推荐）" value="preview" />
            <el-option label="自动应用" value="auto" />
          </el-select>
          <span class="tma-val">{{ !memoryOn ? '先开长期记忆' : memoryConsolidateMode === 'auto' ? '自动应用' : '只出不改' }}</span>
        </SettingRow>
      </section>

      <section class="tma-card tma-personal" aria-label="成员的个人记忆">
        <div class="tma-personal-tx">
          <b>成员的个人记忆</b>
          <p>成员在工作台『设置 → 记忆』查看和修改，也可以导出个人记忆</p>
        </div>
        <el-button @click="goWorkspaceMemory">去工作台设置 ↗</el-button>
      </section>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * Q5（2026-12-28 拍板 Q5 方案 1）：企业后台「记忆」= 租户长期记忆管理页（菜单 11928，/ai/memory）。
 * - 只做租户级配置，不展示成员记忆原文；个人记忆留在工作台「设置 → 记忆」（memory/index.vue 保持嵌入）。
 * - 写接口 /assistant/config/edit 后端兜底 @OwnerOnly + smartdock:assistant:config：
 *   Solo / Shared 仅 owner 可写，Org 走角色权限。
 */
import { computed, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import { getAssistantConfig, updateAssistantConfig, type AssistantEffectiveConfig } from '@/api/smartdock/assistant';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';
import { useDeploymentStore } from '@/store/modules/deployment';
import { checkPermi } from '@/utils/permission';
import { memoryAutoOptionEnabled } from '@/views/smartdock/assistant/memory/memoryView';
import { memoryConsolidateModeOf } from '@/views/smartdock/assistant/memory/memoryView';
import SettingRow from '../admin/components/SettingRow.vue';

const router = useRouter();
const deployStore = useDeploymentStore();

const canConfig = computed(() => checkPermi(['smartdock:assistant:config']));
// OwnerOnly：Solo/Shared 仅 owner 可写；Org 走角色权限。形态未读到时先按角色权限显示，后端仍会兜底。
const ownerGate = computed(() => !deployStore.loaded || deployStore.mode === 'org' || deployStore.vo?.owner === true);
const canEdit = computed(() => canConfig.value && ownerGate.value);

const loading = ref(false);
const saving = ref(false);
const loadError = ref('');
const cfg = ref<AssistantEffectiveConfig>({
  rowPresent: false,
  enabled: false,
  dailyRoundLimitPerUser: 50,
  dailyBudgetAmount: '20',
  memoryEnabled: '0',
  compactionTriggerTokens: 0,
  digestEnabled: '0',
  memoryOptions: {}
});

async function loadConfig() {
  if (!canConfig.value) return;
  loading.value = true;
  loadError.value = '';
  try {
    const res = (await getAssistantConfig()) as unknown as { data?: { effective?: AssistantEffectiveConfig } };
    const e = res?.data?.effective ?? (res as { effective?: AssistantEffectiveConfig })?.effective;
    if (e) {
      cfg.value = e;
    }
  } catch {
    loadError.value = '配置加载失败，请稍后再试';
    ElMessage.error('配置加载失败，请稍后再试');
  } finally {
    loading.value = false;
  }
}

/* ===== 以下三行状态与保存逻辑从 assistant/admin/index.vue 原样搬来 ===== */
const memoryOn = computed({
  get: () => cfg.value.memoryEnabled === '1',
  set: (v: boolean) => {
    cfg.value.memoryEnabled = v ? '1' : '0';
  }
});
async function onMemoryToggle() {
  saving.value = true;
  try {
    await updateAssistantConfig({ memoryEnabled: cfg.value.memoryEnabled });
    ElMessage.success(memoryOn.value ? '长期记忆已开启——新会话即生效（进行中的旧会话需重开）' : '长期记忆已关闭');
  } catch {
    ElMessage.error('保存失败，请稍后再试');
    cfg.value.memoryEnabled = memoryOn.value ? '0' : '1';
  } finally {
    saving.value = false;
  }
}

const memoryAutoOn = computed({
  get: () => memoryAutoOptionEnabled(cfg.value.memoryOptions),
  set: (v: boolean) => {
    cfg.value.memoryOptions = { ...(cfg.value.memoryOptions ?? {}), auto: v ? '1' : '0' };
  }
});
async function onMemoryAutoToggle() {
  const want = memoryAutoOn.value;
  saving.value = true;
  try {
    await updateAssistantConfig({ memoryOptions: JSON.stringify({ auto: want ? '1' : '0' }) });
    cfg.value.memoryOptions = { ...(cfg.value.memoryOptions ?? {}), auto: want ? '1' : '0' };
    ElMessage.success(want ? '回合结束后自动记已开启' : '回合结束后自动记已关闭');
  } catch {
    ElMessage.error('保存失败，请稍后再试');
    cfg.value.memoryOptions = { ...(cfg.value.memoryOptions ?? {}), auto: want ? '0' : '1' };
  } finally {
    saving.value = false;
  }
}

const memoryConsolidateMode = computed({
  get: () => memoryConsolidateModeOf(cfg.value.memoryOptions),
  set: (v: string) => {
    cfg.value.memoryOptions = { ...(cfg.value.memoryOptions ?? {}), consolidate: v === 'auto' ? 'auto' : 'preview' };
  }
});
async function onMemoryConsolidateChange() {
  const want = memoryConsolidateMode.value === 'auto' ? 'auto' : 'preview';
  saving.value = true;
  try {
    await updateAssistantConfig({ memoryOptions: JSON.stringify({ consolidate: want }) });
    cfg.value.memoryOptions = { ...(cfg.value.memoryOptions ?? {}), consolidate: want };
    ElMessage.success(want === 'auto' ? '自动整理已改为自动应用' : '自动整理已改为只出不改');
  } catch {
    ElMessage.error('保存失败，请稍后再试');
    cfg.value.memoryOptions = { ...(cfg.value.memoryOptions ?? {}), consolidate: want === 'auto' ? 'preview' : 'auto' };
  } finally {
    saving.value = false;
  }
}

function goWorkspaceMemory() {
  router.push({ path: '/agent/settings', query: { s: 'memory' } });
}

onMounted(() => {
  if (canConfig.value) {
    void deployStore.fetch();
    void loadConfig();
  }
});
</script>

<style scoped>
.tma-page {
  max-width: 1080px;
}
.tma-card {
  background: var(--dcs-bg-card);
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  padding: var(--dcs-space-md) var(--dcs-space-lg);
  margin-bottom: var(--dcs-space-lg);
}
.tma-state {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-sm);
  color: var(--dcs-text-primary);
}
.tma-state b {
  font-size: var(--dcs-font-xl);
  font-weight: 600;
}
.tma-state p,
.tma-personal-tx p {
  margin: 0;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-secondary);
}
.tma-owner-note {
  margin: 0 0 var(--dcs-space-sm);
  font-size: var(--dcs-font-base);
  color: var(--dcs-color-warning);
}
.tma-error {
  margin: 0 0 var(--dcs-space-sm);
  font-size: var(--dcs-font-base);
  color: var(--dcs-color-danger);
}
.tma-val {
  font-size: var(--dcs-font-xs);
  line-height: 1.55;
  color: var(--dcs-text-secondary);
  min-width: 60px;
  text-align: right;
}
.tma-personal {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: var(--dcs-space-md);
}
.tma-personal-tx {
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-xs);
  min-width: 0;
}
.tma-personal-tx b {
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  color: var(--dcs-text-primary);
}
</style>
