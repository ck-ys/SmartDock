<template>
  <span
    v-if="selectedExpert"
    ref="rootRef"
    class="expert-chip"
    tabindex="0"
    :title="`当前专家：${selectedExpert.name}`"
    @keydown.backspace.stop.prevent="onRemove"
    @keydown.delete.stop.prevent="onRemove"
  >
    <span class="ec-av" :style="{ background: expertAvatarBg(selectedExpert.color) }">
      <span class="ec-initial" aria-hidden="true">{{ expertInitial(selectedExpert.name) }}</span>
      <button type="button" class="ec-x" :aria-label="`移除专家 ${selectedExpert.name}`" @click.stop="onRemove">
        <IconSpan name="x" :size="10" />
      </button>
    </span>
    <span class="ec-name">{{ selectedExpert.name }}</span>
  </span>
</template>

<script setup lang="ts">
/**
 * 输入区左上角专家头像标签（2026-12-21 工单 C）：
 * 16px 圆形头像（专家 color 渐变 + 名称首字）+ 名称（最大 240px 省略号），主色文字、静息无底色、行高 24px。
 * 悬停 / 聚焦：浅蓝底，头像换成 × 按钮（aria-label「移除专家 X」）；光标在标签后（输入框开头）按 Backspace 也清除。
 * 手机档头像 14px、名称最大 180px。
 * 已有会话里点 ×：先确认「换专家会新开一个会话」，确认后回新任务并清除；取消则不变。
 */
import { onBeforeUnmount, onMounted, ref } from 'vue';
import { ElMessageBox } from 'element-plus';
import IconSpan from './IconSpan.vue';
import { expertAvatarBg, expertInitial } from '@/api/smartdock/assistant/expert';
import {
  expertInConversation,
  runNewTask,
  selectExpert,
  selectedExpert
} from '@/views/smartdock/agent/bridge';

const rootRef = ref<HTMLElement>();

async function onRemove() {
  if (!selectedExpert.value) return;
  if (expertInConversation.value) {
    try {
      await ElMessageBox.confirm('换专家会新开一个会话', '换专家？', {
        confirmButtonText: '新开会话',
        cancelButtonText: '取消',
        type: 'warning'
      });
    } catch {
      return;
    }
    const ok = await runNewTask();
    if (!ok && expertInConversation.value) {
      return;
    }
    selectExpert(null);
    return;
  }
  selectExpert(null);
}

/** 光标在标签后（同一输入壳的 textarea 开头）按 Backspace 也清除专家 */
function onDocKey(e: KeyboardEvent) {
  if (e.key !== 'Backspace' || !selectedExpert.value) return;
  const chip = rootRef.value;
  if (!chip) return;
  const box = chip.closest('.box');
  const target = e.target as HTMLElement | null;
  if (!box || !target || target.tagName !== 'TEXTAREA' || !box.contains(target)) return;
  const ta = target as HTMLTextAreaElement;
  if (ta.selectionStart !== 0 || ta.selectionEnd !== 0) return;
  e.preventDefault();
  void onRemove();
}

onMounted(() => document.addEventListener('keydown', onDocKey));
onBeforeUnmount(() => document.removeEventListener('keydown', onDocKey));
</script>

<style lang="scss" scoped>
.expert-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  align-self: flex-start;
  max-width: 100%;
  height: 24px;
  line-height: 24px;
  padding: 0 4px;
  margin-left: -4px;
  border-radius: 999px;
  background: transparent;
  color: var(--color-ask-foreground, var(--el-color-primary));
  font-size: 13px;
  user-select: none;
  outline: none;
  transition: background-color 0.15s ease;

  &:hover,
  &:focus-within {
    background: var(--el-color-primary-light-9);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}

.ec-av {
  position: relative;
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 16px;
  height: 16px;
  border-radius: 999px;
  color: var(--el-color-white);
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
}

.ec-initial {
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.ec-x {
  display: none;
  align-items: center;
  justify-content: center;
  position: absolute;
  inset: 0;
  width: 16px;
  height: 16px;
  padding: 0;
  border: 0;
  border-radius: 999px;
  background: transparent;
  color: var(--el-color-white);
  font-size: inherit;
  cursor: pointer;
}

.expert-chip:hover .ec-initial,
.expert-chip:focus-within .ec-initial {
  display: none;
}

.expert-chip:hover .ec-x,
.expert-chip:focus-within .ec-x {
  display: inline-flex;
}

.ec-name {
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

@media (max-width: 640px) {
  .ec-av {
    width: 14px;
    height: 14px;
  }
  .ec-x {
    width: 14px;
    height: 14px;
    /* 透明点击扩展层：14 + 5×2 = 24×24 命中区，不压到右侧名称文字 */
    &::after {
      content: '';
      position: absolute;
      inset: -5px;
    }
  }
  .ec-name {
    max-width: 180px;
  }
}
</style>
