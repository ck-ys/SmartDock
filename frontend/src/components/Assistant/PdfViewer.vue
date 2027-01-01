<template>
  <div class="pv">
    <div class="pv-bar">
      <div class="pv-group">
        <button type="button" class="pv-b" :disabled="page <= 1 || busy" :aria-disabled="page <= 1 || busy" :title="page <= 1 ? '已在首页' : '上一页'" @click="go(-1)">{{ page <= 1 ? '已在首页' : '‹ 上一页' }}</button>
        <span class="pv-page">{{ page }} / {{ pages || '…' }}</span>
        <button type="button" class="pv-b" :disabled="page >= pages || busy" :aria-disabled="page >= pages || busy" :title="page >= pages ? '已在末页' : '下一页'" @click="go(1)">{{ page >= pages ? '已在末页' : '下一页 ›' }}</button>
      </div>
      <div class="pv-group">
        <button type="button" class="pv-b pv-b-zoom" :disabled="zoom <= MIN_ZOOM || busy" :aria-disabled="zoom <= MIN_ZOOM || busy" :title="zoom <= MIN_ZOOM ? '已缩到最小' : '缩小'" @click="setZoom(zoom - 0.2)">{{ zoom <= MIN_ZOOM ? '最小' : '−' }}</button>
        <span class="pv-page">{{ Math.round(zoom * 100) }}%</span>
        <button type="button" class="pv-b pv-b-zoom" :disabled="zoom >= MAX_ZOOM || busy" :aria-disabled="zoom >= MAX_ZOOM || busy" :title="zoom >= MAX_ZOOM ? '已放到最大' : '放大'" @click="setZoom(zoom + 0.2)">{{ zoom >= MAX_ZOOM ? '最大' : '＋' }}</button>
      </div>
    </div>
    <div ref="wrap" class="pv-stage">
      <canvas ref="canvas" class="pv-canvas"></canvas>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * PDF 一页一页翻（写文件总板 v1.2 Q9-1，2026-12-06）。
 *
 * 用途：右栏看 PDF（也包括「PPT 转出来的 PDF」）。用 pdfjs-dist（Apache-2.0）把当前页画到
 * canvas 上；上一页 / 下一页 / 缩放都在顶上一排，下载在文件栏底栏（全站只有这一个下载入口，
 * 不在查看器里再放一个）。百分比相对当前栏宽，一次只画一页。
 *
 * 实现：pdfjs 的 worker 用 Vite 的 ?worker 打成独立 worker 块（.js 文件，任何静态服务器都认）；
 * 渲染按 devicePixelRatio 放大画布、再用 CSS 缩回原尺寸——高分屏上不糊。
 */
import { onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue';
import * as pdfjsLib from 'pdfjs-dist';
import type { PDFDocumentProxy, RenderTask } from 'pdfjs-dist';
import PdfWorker from 'pdfjs-dist/build/pdf.worker.min.mjs?worker';

// 用 workerPort 而不是 workerSrc：workerSrc 指向 .mjs 时，nginx 默认 mime 表会把 .mjs 当 octet-stream，
// 浏览器按「模块脚本」加载会直接拒掉（12 机器实测）；?worker 打出来的块是 .js，静态服务器都认。
pdfjsLib.GlobalWorkerOptions.workerPort = new PdfWorker();

const props = defineProps<{
  /** 整份 PDF 的字节（ArrayBuffer / Uint8Array） */
  data: ArrayBuffer | Uint8Array | null;
}>();

const emit = defineEmits<{ error: [message: string] }>();

const MIN_ZOOM = 0.5;
const MAX_ZOOM = 3;

const wrap = ref<HTMLElement | null>(null);
const canvas = ref<HTMLCanvasElement | null>(null);
const page = ref(1);
const pages = ref(0);
const zoom = ref(1);
const busy = ref(false);
let drawing: RenderTask | null = null;
let observer: ResizeObserver | undefined;
let lastWidth = 0;

/** 当前打开的 PDF 文档（pdfjs 的 PDFDocumentProxy） */
const doc = shallowRef<PDFDocumentProxy | null>(null);
/** 每次换文件 / 换页 / 换缩放都递增：异步回来的旧任务直接丢弃 */
let seq = 0;

function go(delta: number): void {
  const next = page.value + delta;
  if (next < 1 || next > pages.value) {
    return;
  }
  page.value = next;
}

function setZoom(next: number): void {
  zoom.value = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, Math.round(next * 10) / 10));
}

async function renderPage(): Promise<void> {
  const pdf = doc.value;
  const el = canvas.value;
  if (!pdf || !el) {
    return;
  }
  const mine = ++seq;
  drawing?.cancel();
  drawing = null;
  busy.value = true;
  try {
    const p = await pdf.getPage(page.value);
    if (mine !== seq) {
      return;
    }
    const unscaled = p.getViewport({ scale: 1 });
    // 100% 始终是当前页适应栏宽（两侧各留 8px），缩放上下限约束的是用户倍率。
    lastWidth = wrap.value?.clientWidth ?? 0;
    if (lastWidth <= 16) return;
    const scale = ((lastWidth - 16) * zoom.value) / unscaled.width;
    const viewport = p.getViewport({ scale });
    const dpr = window.devicePixelRatio || 1;
    el.width = Math.floor(viewport.width * dpr);
    el.height = Math.floor(viewport.height * dpr);
    el.style.width = `${Math.floor(viewport.width)}px`;
    el.style.height = `${Math.floor(viewport.height)}px`;
    const ctx = el.getContext('2d');
    if (!ctx) {
      return;
    }
    ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    drawing = p.render({ canvasContext: ctx, viewport });
    await drawing.promise;
  } catch (e) {
    if (mine === seq) {
      emit('error', '这一页没画出来，请稍后再试');
    }
  } finally {
    if (mine === seq) {
      drawing = null;
      busy.value = false;
    }
  }
}

/** 打开整份 PDF：只拿页数，第一页在 renderPage 里画 */
async function open(data: ArrayBuffer | Uint8Array | null): Promise<void> {
  const mine = ++seq;
  drawing?.cancel();
  drawing = null;
  busy.value = false;
  const previous = doc.value;
  doc.value = null;
  pages.value = 0;
  page.value = 1;
  zoom.value = 1;
  if (previous) await previous.destroy().catch(() => null);
  if (!data || mine !== seq) {
    return;
  }
  try {
    const bytes = data instanceof Uint8Array ? new Uint8Array(data) : new Uint8Array(data.slice(0));
    const loaded = await pdfjsLib.getDocument({ data: bytes }).promise;
    if (mine !== seq) {
      void loaded.destroy();
      return;
    }
    doc.value = loaded;
    pages.value = loaded.numPages;
    await renderPage();
  } catch (e) {
    if (mine === seq) {
      emit('error', '这份 PDF 打不开（文件可能损坏或加密）');
    }
  }
}

watch(
  () => props.data,
  (data) => void open(data),
  { immediate: true }
);
watch([page, zoom], () => void renderPage());

onMounted(() => {
  if (!wrap.value || typeof ResizeObserver === 'undefined') return;
  observer = new ResizeObserver(() => {
    if (wrap.value && wrap.value.clientWidth !== lastWidth) void renderPage();
  });
  observer.observe(wrap.value);
});

onBeforeUnmount(() => {
  seq++;
  observer?.disconnect();
  drawing?.cancel();
  if (doc.value) {
    void doc.value.destroy().catch(() => null);
    doc.value = null;
  }
});
</script>

<style scoped lang="scss">
.pv {
  display: flex;
  flex-direction: column;
  min-height: 0;
  flex: 1;
}
.pv-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 6px 2px 8px;
  border-bottom: 1px solid var(--color-border, var(--app-warm-rule));
  flex-wrap: wrap;
}
.pv-group {
  display: flex;
  align-items: center;
  gap: 4px;
}
.pv-b {
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: 2px;
  background: none;
  padding: 2px 8px;
  font-size: 12px;
  line-height: 18px;
  color: var(--dcs-text-primary);
  cursor: pointer;
  /* 触屏热区：预览页翻页 / 缩放按钮至少 44px 高（样式验收 2026-12-10） */
  min-height: 44px;
  display: inline-flex;
  align-items: center;
  justify-content: center;

  &:disabled {
    color: var(--dcs-text-placeholder);
    cursor: default;
  }
}
.pv-b-zoom {
  min-width: 44px;
  padding: 2px 4px;
}
.pv-page {
  font-size: 12px;
  color: var(--dcs-text-secondary);
  min-width: 34px;
  text-align: center;
}
.pv-stage {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 8px;
  display: flex;
  justify-content: center;
  align-items: flex-start;
  background: var(--color-card, var(--app-warm-bg-top));
}
.pv-canvas {
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.12);
  background: #fff;
  max-width: none;
}
</style>
