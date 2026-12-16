<template>
  <Teleport to="body">
    <div v-if="open" class="vm-scrim" @click.self="emit('close')">
      <div class="vm" role="dialog" aria-modal="true" :aria-label="`${name} 的历史版本`">
        <div class="vm-head">
          <span class="vm-title">历史版本</span>
          <span class="vm-file" :title="path">{{ name }}</span>
          <button type="button" class="vm-x" title="关闭（Esc）" aria-label="关闭" @click="emit('close')">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" width="15" height="15">
              <path d="M18 6 6 18" /><path d="m6 6 12 12" />
            </svg>
          </button>
        </div>
        <div class="vm-list">
          <div v-for="v in rows" :key="v.version" class="vm-row" :class="{ current: v.version === currentVersion }">
            <span class="vm-v">第 {{ v.version }} 版</span>
            <span v-if="v.version === currentVersion" class="vm-badge">当前</span>
            <span class="vm-time">{{ relTime(v.writtenAt) }}</span>
            <span class="vm-size">{{ formatBytes(v.bytes) }}</span>
            <span class="vm-grow"></span>
            <button type="button" class="vm-b" @click="emit('view', v.version)">查看</button>
            <button v-if="v.version !== currentVersion" type="button" class="vm-b" @click="emit('restore', v.version)">恢复成这版</button>
            <button type="button" class="vm-b" @click="emit('download', v.version)">下载</button>
          </div>
          <p v-if="rows.length === 0" class="vm-empty">这个文件只有当前这一版（还没被改过）。</p>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
/**
 * 历史版本弹窗（预览页重做 Q6-1，2026-12-07）。
 *
 * 口径：桌面档居中弹窗（~520px），一行一版（第 N 版 / 时间 / 大小 + 查看 / 恢复成这版 / 下载）；
 * 当前版带「当前」文字徽章、且不显示「恢复成这版」（恢复成自己没意义）。
 * 窄档（≤640）退成贴底的抽屉形态——屏幕太小，居中弹窗会把列表挤成两行三条按钮。
 * 版本多时列表自己滚（max-height 跟着视口算）。
 */
import { computed, onBeforeUnmount, watch } from 'vue';
import { formatBytes } from './fileCard';
import { relTime } from './time';
import type { WorkspaceFileVersionVo } from '@/api/smartdock/assistant/workspaceFile';

const props = defineProps<{
  open: boolean;
  path: string;
  /** 升序或降序都行：这里按版本号倒序展示（最新在最上面，和「当前」对齐） */
  versions: WorkspaceFileVersionVo[];
  currentVersion: number;
}>();

const emit = defineEmits<{
  close: [];
  view: [version: number];
  restore: [version: number];
  download: [version: number];
}>();

const name = computed(() => props.path.split('/').pop() ?? props.path);
const rows = computed(() => [...props.versions].sort((a, b) => b.version - a.version));

function onKey(e: KeyboardEvent): void {
  if (e.key === 'Escape') {
    emit('close');
  }
}
watch(
  () => props.open,
  (open) => {
    if (open) {
      window.addEventListener('keydown', onKey);
    } else {
      window.removeEventListener('keydown', onKey);
    }
  },
  { immediate: true }
);
onBeforeUnmount(() => window.removeEventListener('keydown', onKey));
</script>

<style lang="scss" scoped>
.vm-scrim {
  position: fixed;
  inset: 0;
  z-index: 3100;
  display: flex;
  align-items: center;
  justify-content: center;
  background: rgba(18, 20, 26, 0.42);
  padding: 24px;
}
.vm {
  width: min(520px, 100%);
  max-height: min(70vh, 560px);
  display: flex;
  flex-direction: column;
  background: var(--color-menu, var(--app-warm-bg-top));
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: 8px;
  box-shadow: 0 18px 50px rgba(20, 24, 35, 0.22);
  overflow: hidden;
}
.vm-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 12px 14px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
}
.vm-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.vm-file {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.vm-x {
  margin-left: auto;
  flex: none;
  border: none;
  background: none;
  color: var(--dcs-text-secondary);
  cursor: pointer;
  padding: 2px;
  display: inline-flex;

  &:hover {
    color: var(--dcs-text-primary);
  }
}
.vm-list {
  flex: 1;
  min-height: 0;
  overflow: auto;
}
.vm-row {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 9px 14px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  font-size: 12px;

  &:last-child {
    border-bottom: none;
  }
  &.current {
    background: var(--color-background, var(--app-warm-bg));
  }
}
.vm-v {
  flex: none;
  color: var(--dcs-text-primary);
}
.vm-badge {
  flex: none;
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  padding: 0 5px;
  border-radius: 2px;
  color: var(--el-color-primary);
  border: 1px solid var(--el-color-primary-light-5);
}
.vm-time {
  flex: none;
  color: var(--dcs-text-secondary);
}
.vm-size {
  flex: none;
  color: var(--dcs-text-placeholder);
}
.vm-grow {
  flex: 1;
}
.vm-b {
  flex: none;
  border: 1px solid var(--color-border, var(--app-warm-border));
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  border-radius: 4px;
  padding: 2px 8px;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}
.vm-empty {
  margin: 0;
  padding: 16px 14px;
  color: var(--dcs-text-secondary);
  font-size: 12px;
}
@media (max-width: 640px) {
  .vm-scrim {
    align-items: flex-end;
    padding: 0;
  }
  .vm {
    width: 100%;
    max-height: 78vh;
    /* 窄档退成贴底抽屉：只有上面两个角是圆的，下面贴屏幕边。
       用单角属性而不是四角简写——简写里的「0」会被 tokens.test.ts 当成档外字面量 */
    border-top-left-radius: var(--dcs-radius-lg);
    border-top-right-radius: var(--dcs-radius-lg);
    border-bottom-left-radius: 0;
    border-bottom-right-radius: 0;
    border-bottom: none;
  }
  .vm-row {
    flex-wrap: wrap;
  }
  .vm-grow {
    display: none;
  }
}
</style>
