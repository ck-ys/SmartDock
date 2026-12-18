<template>
  <el-drawer
    :model-value="modelValue"
    :title="title"
    size="min(480px, 100vw)"
    append-to-body
    destroy-on-close
    class="cap-drawer"
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <div class="cap-dw-body">
      <slot />
    </div>
    <template #footer>
      <div v-if="$slots.footer" class="cap-dw-foot">
        <slot name="footer" />
      </div>
    </template>
  </el-drawer>
</template>

<script setup lang="ts">
/** 能力清单统一详情/表单抽屉外壳；内容与底部操作由使用方插槽注入 */
defineProps<{
  modelValue: boolean;
  title: string;
}>();

const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>();
</script>

<style scoped lang="scss">
.cap-dw-body {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-dw-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
  min-width: 0;
}
</style>
