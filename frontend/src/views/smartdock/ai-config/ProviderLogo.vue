<template>
  <ProviderLogo :provider="provider" :size="size" />
</template>

<script setup lang="ts">
/**
 * 向后兼容壳（2026-12-13）：实现在 @/components/ProviderLogo.vue。
 * 原因：助手模型选择器（components/Assistant）也要用同一套厂商真标，
 * 视图层组件不应被核心组件反向依赖；保留本路径免得改 3 处既有调用点。
 */
import ProviderLogo from '@/components/ProviderLogo.vue';

withDefaults(defineProps<{ provider: string; size?: number }>(), { size: 26 });
</script>
