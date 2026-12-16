<template>
  <CardShell>
    <div class="dcs-filecard" :title="path">
      <span class="fcard-badge">{{ badge }}</span>
      <div class="fcard-main">
        <b class="fcard-name card-title">{{ name }}</b>
        <span class="fcard-sub card-desc">{{ subline }}</span>
      </div>
      <div class="fcard-btns">
        <button type="button" class="fcard-b" @click="emit('versions')">历史版本 {{ version }}</button>
        <button type="button" class="fcard-b" @click="emit('preview')">预览</button>
        <button type="button" class="fcard-b" @click="emit('download')">下载</button>
      </div>
    </div>
  </CardShell>
</template>

<script setup lang="ts">
/**
 * 对话里的文件卡（写文件拍板板 Q9-1，2026-12-04）：类型角标 ＋ 文件名 ＋ 副标题（新建 / 修改 N 次 ·
 * 行数 · 大小 · 时间）＋ 三个按钮（历史版本 / 预览 / 下载）。数字全部来自工具返回，不编。
 */
import { computed } from 'vue';
import CardShell from './CardShell.vue';
import { fileBadge, fileSubline, extOf } from './fileCard';

const props = defineProps<{
  path: string;
  version: number;
  lines: number;
  bytes: number;
  writtenAt?: number;
}>();

const emit = defineEmits<{
  preview: [];
  versions: [];
  download: [];
}>();

const name = computed(() => props.path.split('/').pop() ?? props.path);
const badge = computed(() => fileBadge(extOf(props.path)));
const subline = computed(() => fileSubline(props.version, props.lines, props.bytes, props.writtenAt));
</script>

<style lang="scss" scoped>
.dcs-filecard {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  font-size: 13px;
}
.fcard-badge {
  flex: none;
  font-size: 12px;
  line-height: 1.4;
  padding: 1px 5px;
  border-radius: 4px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  color: var(--dcs-text-secondary);
  letter-spacing: 0.04em;
}
.fcard-main {
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 1px;
}
.fcard-name {
  color: var(--dcs-text-primary);
  overflow-wrap: anywhere;
}
.fcard-sub {
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.fcard-btns {
  margin-left: auto;
  display: flex;
  gap: 6px;
  flex: none;
}
.fcard-b {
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
</style>
