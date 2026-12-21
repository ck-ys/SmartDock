<template>
  <svg class="brand-mark" :width="px" :height="px" viewBox="0 0 64 64" aria-hidden="true" focusable="false">
    <defs>
      <mask :id="maskId">
        <rect width="64" height="64" fill="#fff" />
        <path d="M21 19H26C34 19 39 24.5 39 32C39 39.5 34 45 26 45H21Z" fill="#000" />
        <circle cx="48" cy="32" r="10" fill="#000" />
      </mask>
    </defs>
    <path d="M10 8H26C40 8 49 18 49 32C49 46 40 56 26 56H10Z" fill="var(--brand-ink, #111418)" :mask="`url(#${maskId})`" />
    <circle cx="48" cy="32" r="5.8" fill="var(--brand-signal, #F25A1E)" />
  </svg>
</template>

<script lang="ts">
/** 同页多实例时 mask id 必须互不相同，用模块级计数器（放 setup 里每个实例都会从 1 开始）。 */
let brandMarkSeq = 0;
</script>

<script setup lang="ts">
/**
 * 品牌标「泊位 D」：一枚 D 形泊位，右肩挖开一个圆形港池，港池正中停一粒信号橙点。
 * 64 网格：外轮廓 M10 8H26C40 8 49 18 49 32…；内孔是缩小一圈的同一枚 D；港池圆心 (48, 32)、半径 10；
 * 橙点同圆心、半径 5.8。内孔、港池与橙点之间都是透明的——透出的是底色，所以浅底深底共用同一套形状。
 *
 * 2026-12-20 Logo 重做拍板页 v3 回执（Q1-1 泊位 D / Q2-1 信号橙·晨雾港）：上一版「S 缝 + 珊瑚块」退役。
 * 品牌三色：墨黑 #111418、信号橙 #F25A1E、奶油白 #F7F3E8（深底的 --brand-ink 取值，定义在两套暗色主题里）。
 * 全尺寸一套画法（16px 实像素验过），不再按尺寸切换简化版。
 * 同步点：frontend/public/favicon.ico、docs/images/brand-mark.svg（圆角方底版）；口径见 docs/design-decisions.md「品牌与标志」。
 */
import { computed } from 'vue';

const props = withDefaults(defineProps<{ size?: number }>(), { size: 22 });
const px = computed(() => `${props.size}px`);
const maskId = `sd-brand-mask-${++brandMarkSeq}`;
</script>

<style lang="scss" scoped>
.brand-mark {
  display: block;
  flex: none;
}
</style>
