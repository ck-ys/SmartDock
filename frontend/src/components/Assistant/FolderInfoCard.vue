<template>
  <Teleport to="body">
    <div
      ref="cardRef"
      class="fic"
      role="dialog"
      :aria-label="`项目信息 · ${folder.name}`"
      :style="{ left: pos.left + 'px', top: pos.top + 'px' }"
      @mouseenter="emit('enter')"
      @mouseleave="emit('leave')"
    >
      <div class="fic-hd">
        <ProjectIcon :icon="folder.icon ?? null" :size="16" />
        <b class="fic-name" :title="folder.name">{{ folder.name }}</b>
      </div>
      <p class="fic-loc">位置：{{ locationText }}</p>
      <p v-if="model.kind === 'loading'" class="fic-state" role="status">读取中…</p>
      <p v-else-if="model.kind === 'error'" class="fic-state fic-err" role="alert">{{ model.text }}</p>
      <p v-else class="fic-meta">
        文件数 {{ model.fileCount }} · 总大小 {{ model.sizeText }} · 更新于 {{ model.updatedText }}
      </p>
    </div>
  </Teleport>
</template>

<script lang="ts">
/**
 * 项目信息卡（项目工作区 F3 / 契约 §3.2 / §5.4，FE-3，2026-12-20）。
 *
 * 320px 浮层，Teleport 到 body、fixed 定位（不放在左栏滚动容器内，不被裁掉）。
 * 内容：ProjectIcon + 项目名 +「位置：项目文件夹」+ 文件数 / 总大小（formatSize）/ 更新时间。
 * 读取中显示「读取中…」，失败显示 infoError[id]（缺省「读取失败」），不显示假 0，不伪造本地路径。
 * 指针可移进卡片保持打开（父组件在 @enter/@leave 控制关闭延时）；触屏不弹（父组件判定）。
 * 纯逻辑放普通 script：300ms 延迟与取消 / 文案模型 / 定位翻转。
 */
import type { AssistantFolderInfoVo } from '@/api/smartdock/assistant/folder';
import { formatSize } from './sessionFolderUpload';
import { relTime } from './time';

/** 信息卡宽度（计划 F3） */
export const INFO_CARD_WIDTH = 320;
/** 悬停触发延迟（约 300ms） */
export const INFO_HOVER_DELAY_MS = 300;
/** 移出后留一点时间让指针移进卡片 */
export const INFO_HIDE_DELAY_MS = 120;
/** 量不到卡片真实高度时按这个保守值定位 */
export const INFO_CARD_HEIGHT_FALLBACK = 190;

export type InfoCardModel =
  | { kind: 'ready'; fileCount: number; sizeText: string; updatedText: string; locationText: string }
  | { kind: 'error'; text: string }
  | { kind: 'loading' };

/**
 * 信息卡文案模型：成功 → 真数；失败 → 错误原因（缺省「读取失败」）；
 * 还在读（loading 为真 / 未给）且没数据 → 读取中（绝不渲染假 0）。
 */
export function buildInfoCardModel(input: {
  info?: AssistantFolderInfoVo | null;
  loading?: boolean;
  error?: string | null;
  now?: number;
}): InfoCardModel {
  const err = typeof input.error === 'string' ? input.error.trim() : '';
  if (err) {
    return { kind: 'error', text: err };
  }
  const info = input.info ?? null;
  if (info) {
    const count = Number(info.fileCount);
    const bytes = Number(info.totalBytes);
    return {
      kind: 'ready',
      fileCount: Number.isFinite(count) ? Math.max(0, Math.floor(count)) : 0,
      sizeText: formatSize(Number.isFinite(bytes) ? Math.max(0, bytes) : 0),
      updatedText: relTime(info.updatedAt, input.now ?? Date.now()) || (info.updatedAt ?? ''),
      locationText: (info.locationLabel || '').trim() || '项目文件夹'
    };
  }
  // 没数据也没报错：明确不在读（loading === false）按失败兜底，不画假 0、不永远转圈
  if (input.loading === false) {
    return { kind: 'error', text: '读取失败' };
  }
  return { kind: 'loading' };
}

export interface DelayedOpen {
  schedule(fn: () => void): void;
  cancel(): void;
  readonly pending: boolean;
}

/** 可取消的延迟触发（信息卡悬停 300ms 延迟；指针移出 / 开关切换时 cancel） */
export function createDelayedOpen(delayMs: number = INFO_HOVER_DELAY_MS): DelayedOpen {
  let timer: ReturnType<typeof setTimeout> | null = null;
  return {
    schedule(fn: () => void) {
      if (timer !== null) {
        clearTimeout(timer);
      }
      timer = setTimeout(() => {
        timer = null;
        fn();
      }, delayMs);
    },
    cancel() {
      if (timer !== null) {
        clearTimeout(timer);
        timer = null;
      }
    },
    get pending() {
      return timer !== null;
    }
  };
}

export interface CardAnchor {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

/** 两个矩形是否相交（信息卡避开输入区用） */
export function rectsIntersect(a: CardAnchor, b: CardAnchor): boolean {
  return a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top;
}

/**
 * 信息卡定位（fixed）：优先贴项目行右侧；右边放不下翻到左侧；底部放不下上移夹在视口内。
 * avoid = 要避开的区域（输入框）：默认位置压到它时，改放到它的上方或下方——取放得下、离项目行更近的一侧；
 * 上下都放不下才保持默认位置。
 */
export function computeInfoCardPosition(
  anchor: CardAnchor,
  viewport: { width: number; height: number },
  size: { width: number; height: number } = { width: INFO_CARD_WIDTH, height: INFO_CARD_HEIGHT_FALLBACK },
  avoid: CardAnchor | null = null
): { left: number; top: number } {
  const gap = 8;
  let left = anchor.right + gap;
  if (left + size.width > viewport.width - gap) {
    const flipped = anchor.left - gap - size.width;
    left = flipped >= gap ? flipped : Math.max(gap, viewport.width - gap - size.width);
  }
  let top = anchor.top;
  if (top + size.height > viewport.height - gap) {
    top = Math.max(gap, viewport.height - gap - size.height);
  }
  if (avoid) {
    const hits = (t: number) => rectsIntersect({ left, top: t, right: left + size.width, bottom: t + size.height }, avoid);
    if (hits(top)) {
      const fits = (t: number) => t >= gap && t + size.height <= viewport.height - gap;
      const candidates = [avoid.top - gap - size.height, avoid.bottom + gap].filter((t) => fits(t) && !hits(t));
      if (candidates.length > 0) {
        candidates.sort((a, b) => Math.abs(a - anchor.top) - Math.abs(b - anchor.top));
        top = candidates[0];
      }
    }
  }
  return { left: Math.max(gap, left), top };
}
</script>

<script setup lang="ts">
import { computed, ref } from 'vue';
import ProjectIcon from './ProjectIcon.vue';

/** 卡片本体：根节点是 Teleport，父组件拿 $el 只会得到占位注释，量不到高度，所以把真正的元素交出去 */
const cardRef = ref<HTMLElement | null>(null);
defineExpose({ cardRef });

const props = withDefaults(
  defineProps<{
    folder: { id: string | number; name: string; icon?: string | null };
    info?: AssistantFolderInfoVo | null;
    loading?: boolean;
    error?: string | null;
    anchor: CardAnchor;
    /** 卡片高度（父组件量过的真实高度；0 = 没量到，按保守值算） */
    height?: number;
    /** 要避开的区域（输入框），可空 */
    avoid?: CardAnchor | null;
    now?: number;
    viewportWidth?: number;
    viewportHeight?: number;
  }>(),
  {
    info: null,
    loading: false,
    error: null,
    height: 0,
    avoid: null,
    now: () => Date.now(),
    viewportWidth: 0,
    viewportHeight: 0
  }
);

const emit = defineEmits<{
  enter: [];
  leave: [];
}>();

const model = computed(() =>
  buildInfoCardModel({ info: props.info, loading: props.loading, error: props.error, now: props.now })
);
const locationText = computed(() => (model.value.kind === 'ready' ? model.value.locationText : '项目文件夹'));
const pos = computed(() => {
  const vw = props.viewportWidth || (typeof window !== 'undefined' ? window.innerWidth : 1440);
  const vh = props.viewportHeight || (typeof window !== 'undefined' ? window.innerHeight : 900);
  return computeInfoCardPosition(
    props.anchor,
    { width: vw, height: vh },
    { width: INFO_CARD_WIDTH, height: props.height > 0 ? props.height : INFO_CARD_HEIGHT_FALLBACK },
    props.avoid
  );
});
</script>

<style lang="scss" scoped>
.fic {
  position: fixed;
  z-index: 3000;
  width: 320px;
  max-width: calc(100vw - 16px);
  box-sizing: border-box;
  padding: 10px 12px;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  border-radius: var(--dcs-radius-md);
  background: var(--color-menu, var(--dcs-bg-card));
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  color: var(--dcs-text-regular);
  font-size: 13px;
  line-height: 1.5;
}
.fic-hd {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.fic-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--dcs-text-primary);
  font-size: 14px;
  font-weight: 600;
}
.fic-loc {
  margin: 6px 0 0;
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.fic-state {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--dcs-text-secondary);
}
.fic-err {
  color: var(--dcs-color-danger);
}
.fic-meta {
  margin: 4px 0 0;
  font-size: 12px;
  color: var(--dcs-text-secondary);
  overflow-wrap: anywhere;
}
</style>
