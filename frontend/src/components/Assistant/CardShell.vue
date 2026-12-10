<template>
  <section class="dcs-card" :class="{ 'is-flat': flat }">
    <slot />
  </section>
</template>

<script setup lang="ts">
/**
 * Q6 结果卡统一壳（2026-12-11 批 3）：十张结果卡共用白底 / 1px 边 / 12px 圆角，
 * 标题 14 / 说明 13 / 状态徽标同款。只包外壳与字号，卡内审批、计划、文件、数据逻辑不动。
 *
 * <p>用法：`<CardShell><现有卡根节点 …/></CardShell>`；卡自己的 scoped 样式保留，
 * 但要把根节点的 border / background / border-radius 去掉。标题元素加 `card-title`，
 * 状态徽标加 `card-badge`；说明文字加 `card-desc`。</p>
 */
withDefaults(defineProps<{ flat?: boolean }>(), { flat: false });
</script>

<style lang="scss" scoped>
.dcs-card {
  --dcs-card-title-size: 14px;
  --dcs-card-desc-size: 13px;
  min-width: 0;
  border: 1px solid var(--dcs-border-color);
  border-radius: var(--dcs-radius-lg);
  /* 卡内状态底色 / 头带按矩形铺满，不裁掉就会在 12px 圆角外露出方角（2026-12-11 审查 P2） */
  overflow: hidden;
  background: var(--el-bg-color);
  color: var(--dcs-text-regular);
  font-size: var(--dcs-card-desc-size);
  line-height: 1.6;

  &.is-flat {
    border-color: transparent;
    background: transparent;
  }
}
/* 标题 / 说明 / 状态徽标：跨卡统一（slot 内容物理上在本组件根内，:deep 可命中） */
.dcs-card :deep(.card-title) {
  font-size: var(--dcs-card-title-size);
  font-weight: 600;
  line-height: 20px;
  color: var(--dcs-text-primary);
}
.dcs-card :deep(.card-desc) {
  font-size: var(--dcs-card-desc-size);
  color: var(--dcs-text-secondary);
}
.dcs-card :deep(.card-badge) {
  flex: none;
  padding: 1px 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 999px;
  font-size: 12px;
  line-height: 18px;
  color: var(--dcs-text-secondary);
}
</style>
