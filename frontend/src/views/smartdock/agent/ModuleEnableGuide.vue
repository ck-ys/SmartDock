<template>
  <div class="module-enable-guide" role="status">
    <span class="meg-text">{{ guideText }}</span>
    <button v-if="canEdit" class="meg-btn" type="button" :disabled="enabling" @click="onEnable">
      {{ enabling ? '开启中…' : '一键开启' }}
    </button>
  </div>
</template>

<script setup lang="ts">
/**
 * 模块未开时的开启引导条（平台转向 Q6-1，2026-12-15）。
 * 技能区 / 模板区顶部挂一条：有「依赖模块未开」的不可用项才渲染（运行环境等原因不显示本引导）；
 * - 可编辑者（moduleStore.canEdit=true）看到「一键开启」，只打开当前关着的「画像 / 任务」
 *   （逐个 switchModule，不碰计费 / 风控 / 文件安全），落地结果并刷新模块目录，再 emit enabled 让所在页面重读技能/模板；
 * - 成员/只读用户只看到文字指引（找管理员开启 + 后端 editHint），不渲染按钮、绝不调用写接口。
 * 失败一律 ElMessage.error 明说，不静默。
 */
import { computed, ref } from 'vue';
import { ElMessage } from 'element-plus';
import { useModuleStore } from '@/store/modules/module';
import { switchModule } from '@/api/smartdock/module';
import { enableGuideText, enableRequiredModules } from './availability';

const props = defineProps<{ count: number; noun: string }>();
const emit = defineEmits<{ (e: 'enabled'): void }>();

const moduleStore = useModuleStore();
const enabling = ref(false);
const canEdit = computed(() => moduleStore.canEdit);
const editHint = computed(() => moduleStore.catalog?.editHint ?? '');
const guideText = computed(() =>
  enableGuideText({ canEdit: canEdit.value, editHint: editHint.value, count: props.count, noun: props.noun })
);

async function onEnable() {
  if (!canEdit.value || enabling.value) return;
  enabling.value = true;
  try {
    const ok = await enableRequiredModules({
      canEdit: canEdit.value,
      isEnabled: (key) => moduleStore.isEnabled(key),
      switchModule: (payload) => switchModule(payload),
      applyResult: (result) => moduleStore.applyResult(result),
      refreshCatalog: () => moduleStore.fetch(true)
    });
    if (!ok) return;
    ElMessage.success('已开启「画像 + 任务」，正在刷新可用性');
    emit('enabled');
  } catch {
    ElMessage.error('一键开启没成功，请到「业务模块」页手动开启后再试');
  } finally {
    enabling.value = false;
  }
}
</script>

<style lang="scss" scoped>
.module-enable-guide {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  padding: 8px 10px;
  border: 1px solid var(--app-border, var(--el-border-color-lighter));
  border-radius: 8px;
  background: var(--app-raised, var(--el-fill-color-lighter));
  color: var(--app-muted, var(--el-text-color-secondary));
  font-size: 12px;
  line-height: 1.6;
}
.meg-text {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
}
.meg-btn {
  flex: none;
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--app-text, var(--el-text-color-primary));
  border-radius: 8px;
  background: var(--app-text, var(--el-text-color-primary));
  color: var(--app-surface, var(--el-bg-color));
  font-family: inherit;
  font-size: 12px;
  white-space: nowrap;
  cursor: pointer;
}
.meg-btn:hover {
  opacity: 0.9;
}
.meg-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.meg-btn:focus-visible {
  outline: 2px solid var(--app-text, var(--el-text-color-primary));
  outline-offset: 2px;
}
</style>
