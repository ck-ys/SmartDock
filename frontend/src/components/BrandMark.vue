<template>
  <svg class="brand-mark" :width="px" :height="px" viewBox="0 0 24 24" aria-hidden="true" focusable="false">
    <template v-if="showPiece">
      <defs>
        <mask :id="maskId">
          <rect width="24" height="24" fill="#fff" />
          <path
            d="M16.6 7.1C15.1 5.9 12.9 6.2 11.6 7.8C10.2 9.5 11.2 11.0 12.9 11.6C14.6 12.2 15.6 13.7 14.2 15.4C13.0 16.8 11.0 17.1 9.7 16.3"
            fill="none"
            stroke="#000"
            stroke-width="2.8"
            stroke-linecap="round"
          />
        </mask>
      </defs>
      <path d="M3 3H8.2C15.4 3 21 7 21 12C21 17 15.4 21 8.2 21H3Z" fill="var(--brand-ink, #111827)" :mask="`url(#${maskId})`" />
      <rect x="15.9" y="5.4" width="3.2" height="3.2" rx="0.8" fill="var(--brand-signal, #FF5A3C)" />
    </template>
    <!-- ≤20px 简化版：只画 D 主形。16px 时 S 缝只剩 1.87px、珊瑚块只剩约 7 个像素还会啃掉右肩 -->
    <path v-else d="M3 3H8.2C15.4 3 21 7 21 12C21 17 15.4 21 8.2 21H3Z" fill="var(--brand-ink, #111827)" />
  </svg>
</template>

<script lang="ts">
/** 同页多实例时 mask id 必须互不相同，用模块级计数器（放 setup 里每个实例都会从 1 开始）。 */
let brandMarkSeq = 0;
</script>

<script setup lang="ts">
/**
 * 品牌标「S-D 共生」：石墨 D 的碗里铣出一条 S 形白缝，右上角珊瑚块停在缝口。
 * 24 网格：D 路径 M3 3H8.2C15.4 3 21 7 21 12…；S 缝是 2.8 宽的圆头描边；
 * 珊瑚块 3.2 见方、圆角 0.8，压在 D 的右肩。
 *
 * 2026-12-10 拍板页 v1.2 回执（Q1-1 L3 / Q4-1 C1）：上一版「停靠」方窗退役。
 * 主色石墨 #111827、信号色珊瑚 #FF5A3C（D / 块 5.73）；青绿 #12A594 退回图表数据语义色。
 * 尺寸规则：≥22px 完整版；≤20px 只画 D 主形——16px 时 S 缝只剩 1.87px、
 * 珊瑚块只剩约 7 个像素且会啃掉 D 的右肩（实像素对比），故简化。
 * 深底用 --brand-ink:#F8FAFC 反白。
 */
import { computed } from 'vue';

const props = withDefaults(defineProps<{ size?: number }>(), { size: 22 });
const px = computed(() => `${props.size}px`);
const showPiece = computed(() => props.size >= 22);
const maskId = `sd-brand-mask-${++brandMarkSeq}`;
</script>

<style lang="scss" scoped>
.brand-mark {
  display: block;
  flex: none;
}
</style>
