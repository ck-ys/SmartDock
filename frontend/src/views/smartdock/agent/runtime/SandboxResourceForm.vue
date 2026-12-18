<template>
  <div class="srf" aria-label="沙箱资源参数">
    <div v-if="loading && !loaded" class="srf-state">正在读取资源参数…</div>
    <div v-else-if="error && !loaded" class="srf-error" role="alert">
      <b>资源参数没读出来</b>
      <p>{{ error }}</p>
      <el-button size="small" @click="loadConfig">重试</el-button>
    </div>
    <template v-else>
      <p class="srf-note">保存后只对新建沙箱生效；运行中的沙箱保持启动时配置。</p>
      <div class="srf-form">
        <label class="srf-field">
          <span>CPU（核）</span>
          <el-input-number
            v-model="form.cpu"
            :min="SANDBOX_LIMITS.cpu.min"
            :max="SANDBOX_LIMITS.cpu.max"
            :step="1"
            :precision="0"
            :disabled="disabled"
            aria-label="CPU 核数"
          />
        </label>
        <label class="srf-field">
          <span>内存（MiB）</span>
          <el-input-number
            v-model="form.memoryMiB"
            :min="SANDBOX_LIMITS.memoryMiB.min"
            :max="SANDBOX_LIMITS.memoryMiB.max"
            :step="128"
            :disabled="disabled"
            aria-label="内存上限 MiB"
          />
        </label>
        <label class="srf-field">
          <span>工作区磁盘 watchdog 软上限（MiB）</span>
          <el-input-number
            v-model="form.diskWatchdogMiB"
            :min="SANDBOX_LIMITS.diskWatchdogMiB.min"
            :max="SANDBOX_LIMITS.diskWatchdogMiB.max"
            :step="128"
            :disabled="disabled"
            aria-label="磁盘 watchdog 软上限 MiB"
          />
          <small class="srf-field-note">软上限 · 非硬配额（只限制工作区脚本写入，不是磁盘 cgroup 硬配额）</small>
        </label>
      </div>
      <p v-if="errors.length" class="srf-error-line" role="alert">{{ errors.join('；') }}</p>
      <p v-if="error && loaded" class="srf-error-line" role="alert">{{ error }}</p>
      <div class="srf-actions">
        <el-button v-if="!disabled" size="small" type="primary" plain :loading="saving" @click="onSave">
          保存参数
        </el-button>
        <span v-else class="srf-note">只读：参数由平台超管 / Org 平台管理员修改</span>
        <span v-if="!disabled" class="srf-note">保存后只对新建沙箱生效</span>
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 企业后台「运行与存储 → 运行环境」的资源参数块（Q4-1：后台管配）。
 * 复用原有 GET/POST /assistant/runtime/sandbox/config 与校验纯函数；不放独立卡片边框，
 * 由宿主 SectionCard 承载（不再在 SectionCard 里套 .rt-card）。
 */
import { computed, onMounted, reactive, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { getSandboxConfig, saveSandboxConfig } from '@/api/smartdock/assistant/runtime';
import {
  DEFAULT_SANDBOX_CONFIG,
  normalizeSandboxConfig,
  SANDBOX_LIMITS,
  validateSandboxConfig,
  type SandboxConfig
} from './runtimePanel';

const props = withDefaults(defineProps<{ readonly?: boolean; degraded?: boolean }>(), {
  readonly: false,
  degraded: false
});

const disabled = computed(() => props.readonly || props.degraded);

const form = reactive<SandboxConfig>({ ...DEFAULT_SANDBOX_CONFIG });
const loaded = ref(false);
const loading = ref(false);
const error = ref('');
const errors = ref<string[]>([]);
const saving = ref(false);
let seq = 0;

function applyConfig(next: SandboxConfig) {
  form.cpu = next.cpu;
  form.memoryMiB = next.memoryMiB;
  form.diskWatchdogMiB = next.diskWatchdogMiB;
}

async function loadConfig() {
  const my = ++seq;
  loading.value = true;
  error.value = '';
  try {
    const res = await getSandboxConfig();
    if (my !== seq) return;
    applyConfig(normalizeSandboxConfig(res));
    loaded.value = true;
  } catch (e: any) {
    if (my !== seq) return;
    error.value = String(e?.message || '资源参数读取失败');
  } finally {
    if (my === seq) loading.value = false;
  }
}

async function onSave() {
  if (disabled.value || saving.value) return;
  const checked = validateSandboxConfig({ ...form });
  errors.value = checked.errors;
  if (!checked.ok) return;
  const my = ++seq;
  saving.value = true;
  error.value = '';
  try {
    const res = await saveSandboxConfig({ ...checked.value });
    if (my !== seq) return;
    const next =
      res && typeof res === 'object' && Object.keys(res as object).length
        ? normalizeSandboxConfig(res)
        : { ...checked.value };
    applyConfig(next);
    loaded.value = true;
    ElMessage.success('已保存，只对新建沙箱生效');
  } catch (e: any) {
    if (my === seq) error.value = String(e?.message || '资源参数保存失败');
  } finally {
    if (my === seq) saving.value = false;
  }
}

onMounted(() => {
  void loadConfig();
});
</script>

<style scoped lang="scss">
.srf {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 12px 0 14px;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.srf-state {
  margin: 0;
  padding: 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.srf-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-sm);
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
.srf-note {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.srf-form {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(200px, 1fr));
  gap: 12px;
  align-items: start;
}
.srf-field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
}
.srf-field-note {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.srf-error-line {
  margin: 0;
  color: var(--el-color-danger);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.srf-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
@media (max-width: 640px) {
  .srf-form {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
