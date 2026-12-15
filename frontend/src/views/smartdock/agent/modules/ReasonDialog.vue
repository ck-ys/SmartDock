<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="min(460px, 92vw)"
    :close-on-click-modal="false"
    append-to-body
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <div class="mod-reason">
      <!-- 关闭前把后果说清楚（2026-12-14 读图审查）：只写「写一句原因」，用户不知道关了会发生什么 -->
      <p v-if="!open" class="mod-reason-impact">
        关闭后：相关的页面、菜单和助手工具会隐藏，数据不删、授权不取消。
        <br />重新打开就恢复。
      </p>
      <p class="mod-reason-tip">已替你填了一句原因，可以直接改；会记进开关记录（2–64 个字）。</p>
      <el-input v-model="reason" maxlength="64" show-word-limit placeholder="例如：这个月先用起来" @keyup.enter="onConfirm" />
      <div class="mod-reason-quick">
        <button v-for="q in quick" :key="q" class="mod-reason-chip" type="button" @click="reason = q">
          {{ q }}
        </button>
      </div>
    </div>
    <template #footer>
      <div class="mod-reason-foot">
        <button class="mod-reason-btn" type="button" @click="emit('update:modelValue', false)">取消</button>
        <button class="mod-reason-btn primary" type="button" :disabled="!valid" @click="onConfirm">
          {{ confirmText }}
        </button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup lang="ts">
/**
 * 原因框（工单 F1 §3.3）：后端 reason 必填 2–64 字。
 * 打开即预填一句默认原因 + 3 个快捷短语；输入可改，回车确认、Esc 取消。
 */
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { defaultReason, REASON_QUICK_CLOSE, REASON_QUICK_OPEN } from './moduleActions';

const props = defineProps<{ modelValue: boolean; open: boolean; label: string }>();
const emit = defineEmits<{ (e: 'update:modelValue', v: boolean): void; (e: 'confirm', reason: string): void }>();

const reason = ref('');

const title = computed(() => `${props.open ? '开启' : '关闭'}「${props.label}」`);
const confirmText = computed(() => (props.open ? '确认开启' : '确认关闭'));
const quick = computed(() => (props.open ? REASON_QUICK_OPEN : REASON_QUICK_CLOSE));
const valid = computed(() => {
  const text = (reason.value || '').trim();
  return text.length >= 2 && text.length <= 64;
});

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) reason.value = defaultReason(props.open, props.label);
  },
  { immediate: true }
);

function onConfirm() {
  const text = (reason.value || '').trim();
  if (text.length < 2 || text.length > 64) {
    ElMessage.warning('原因写 2–64 个字，方便以后查记录');
    return;
  }
  emit('confirm', text);
}
</script>

<style lang="scss" scoped>
.mod-reason {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.mod-reason-tip {
  margin: 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mod-reason-impact {
  margin: 0;
  color: var(--el-text-color-regular);
  font-size: 13px;
  line-height: 1.6;
}

.mod-reason-quick {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.mod-reason-chip {
  height: 26px;
  padding: 0 10px;
  border: 1px solid var(--el-border-color);
  border-radius: 999px;
  background: transparent;
  color: var(--el-text-color-regular);
  font-size: 12px;
  cursor: pointer;
}
.mod-reason-chip:hover {
  background: var(--el-fill-color-light);
}

.mod-reason-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}

.mod-reason-btn {
  height: 32px;
  padding: 0 14px;
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  background: transparent;
  color: var(--el-text-color-primary);
  font-size: 13px;
  cursor: pointer;
}
.mod-reason-btn:hover {
  background: var(--el-fill-color-light);
}
.mod-reason-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.mod-reason-btn.primary {
  border-color: var(--el-text-color-primary);
  background: var(--el-text-color-primary);
  color: var(--el-bg-color);
}
.mod-reason-btn.primary:hover {
  opacity: 0.9;
}
</style>
