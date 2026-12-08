<template>
  <Teleport to="body">
    <div v-if="open" class="dz-scrim" role="dialog" aria-modal="true" :aria-label="`放大查看 ${name}`" @click.self="emit('close')">
      <!-- Q4-1 极简：只留「文件名 · 下载 · 关闭」；缩放与翻页交给查看器自己（PDF/Word/Excel 自带，图片有适应/实际大小） -->
      <div class="dz-bar">
        <span class="dz-name" :title="path">{{ name }}</span>
        <span class="dz-size">{{ sizeText }}</span>
        <span class="dz-grow"></span>
        <template v-if="isImage">
          <button type="button" class="dz-b" :class="{ on: fit === 'fit' }" @click="fit = 'fit'">适应</button>
          <button type="button" class="dz-b" :class="{ on: fit === 'actual' }" @click="fit = 'actual'">实际大小</button>
        </template>
        <button type="button" class="dz-b" title="下载" @click="emit('download')">下载</button>
        <button type="button" class="dz-b dz-close" title="关闭（Esc）" aria-label="关闭" @click="emit('close')">
          <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" width="16" height="16">
            <path d="M18 6 6 18" /><path d="m6 6 12 12" />
          </svg>
        </button>
      </div>
      <!-- Q3-1 深色沉浸：舞台是近黑底，文档纸面浮在中间；图片走棋盘格，不套白纸 -->
      <div class="dz-stage" :class="{ 'is-image': isImage, actual: fit === 'actual' }" @click.self="emit('close')">
        <img v-if="isImage && objectUrl" :src="objectUrl" :alt="name" class="dz-img" :class="{ actual: fit === 'actual' }" @load="onImgLoad" />
        <p v-else-if="isImage && imgError" class="dz-note">{{ imgError }}</p>
        <div v-else-if="!isImage && !isText" class="dz-sheet">
          <DocPreview
            :thread-id="threadId"
            :path="path"
            :ext="ext"
            :version="version"
            :bytes="bytes"
            @vue:mounted="() => {}"
          />
        </div>
        <!-- Q1：文本类（md / csv / json / txt）也进放大层——白纸上一页可读宽度，md 照排版 -->
        <div v-else class="dz-sheet is-text">
          <p v-if="textError" class="dz-note">{{ textError }}</p>
          <p v-else-if="!text" class="dz-note">正在读取…</p>
          <div v-else-if="ext === 'md'" class="dz-md" v-html="mdHtml"></div>
          <pre v-else class="dz-text">{{ text }}</pre>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<script setup lang="ts">
/**
 * 放大查看层（预览页重做 Q3-1 / Q4-1，2026-12-07）。
 *
 * 口径：
 *  - Q3-1 深色沉浸：近黑背景（#14161c），文档白纸浮在中间；图片走 8px 棋盘格，不套白纸；
 *    右栏和放大层同一套底色语言，放大只是把纸面放大、环境不变。
 *  - Q4-1 极简：顶栏只留 文件名 / 下载 / 关闭；PDF、Word、Excel 的翻页与缩放用查看器自带的；
 *    图片给「适应 / 实际大小」两档（照 ZCode 图片预览）。
 *  - Esc 关闭；点空白处关闭（点纸面不关）。
 */
import { computed, defineAsyncComponent, onBeforeUnmount, ref, watch } from 'vue';
import { downloadWorkspaceFile, getWorkspaceFileContent } from '@/api/smartdock/assistant/workspaceFile';
import { fileErrorMessage } from '@/api/smartdock/assistant/fileErrorMessage';
import { formatBytes } from './fileCard';
import { createImageLoadSeq } from './imageSeq';
import { docKindOf, imagePixelRatio, imageTooLargeToRender, IMAGE_RENDER_MAX_BYTES, renderMarkdown } from './filePreview';

const DocPreview = defineAsyncComponent(() => import('./DocPreview.vue'));

const props = defineProps<{
  open: boolean;
  threadId: string;
  path: string;
  ext: string;
  version?: number | null;
  /** 文件清单里的字节数（有就提前拦「太大别解码」） */
  bytes?: number | null;
  isImage: boolean;
}>();

const emit = defineEmits<{ close: []; download: [] }>();

const fit = ref<'fit' | 'actual'>('fit');
const objectUrl = ref('');
const imgError = ref('');
const naturalW = ref(0);
const naturalH = ref(0);
let blobUrl: string | null = null;
/** 图片加载的序号守卫（回修 W5，2026-12-08）：连点几版时旧回包不许盖掉新的（照下面 textSeq 的口径） */
const imgSeq = createImageLoadSeq();

/** Q1：文本类文件的正文——放大层自己取；与右栏同一套内容接口 */
const text = ref('');
const textError = ref('');
let textSeq = 0;

const docKind = computed(() => docKindOf(props.ext));
/** 文本类 = 不是图片、也不是四类文档（md / csv / json / txt） */
const isText = computed(() => !props.isImage && !docKind.value);
const mdHtml = computed(() => (props.ext === 'md' ? renderMarkdown(text.value) : ''));

async function loadText(threadId: string, path: string, version: number | null | undefined): Promise<void> {
  const mine = ++textSeq;
  text.value = '';
  textError.value = '';
  try {
    const res = await getWorkspaceFileContent(threadId, path, version ?? null);
    if (mine !== textSeq) return;
    text.value = res.content ?? '';
  } catch (e) {
    if (mine !== textSeq) return;
    textError.value = await fileErrorMessage(e, '正文没读出来，请再点一次。');
  }
}

const name = computed(() => props.path.split('/').pop() ?? props.path);
const ratio = computed(() => imagePixelRatio(props.path));
const sizeText = computed(() => {
  if (!props.isImage) {
    return props.bytes ? formatBytes(props.bytes) : '';
  }
  const parts: string[] = [];
  if (naturalW.value && naturalH.value) {
    parts.push(`${naturalW.value} × ${naturalH.value}`);
  }
  if (props.bytes) {
    parts.push(formatBytes(props.bytes));
  }
  if (ratio.value > 1) {
    parts.push(`@${ratio.value}x`);
  }
  return parts.join(' · ');
});

function revoke(): void {
  if (blobUrl) {
    URL.revokeObjectURL(blobUrl);
    blobUrl = null;
  }
  objectUrl.value = '';
}

function onImgLoad(e: Event): void {
  const img = e.target as HTMLImageElement;
  naturalW.value = img.naturalWidth;
  naturalH.value = img.naturalHeight;
}

async function loadImage(threadId: string, path: string, version: number | null | undefined, bytes: number | null | undefined): Promise<void> {
  const mine = imgSeq.begin();
  revoke();
  imgError.value = '';
  naturalW.value = 0;
  naturalH.value = 0;
  if (imageTooLargeToRender(bytes ?? null)) {
    imgError.value = `图片比较大（${formatBytes(bytes ?? 0)}，上限 ${formatBytes(IMAGE_RENDER_MAX_BYTES)}），这里不画了，请下载后查看。`;
    return;
  }
  try {
    const blob = await downloadWorkspaceFile(threadId, path, version ?? null);
    // 取图的时候又换了版本 / 文件：旧回包整批丢弃——不建 URL，也不许盖掉新一次的显示（回修 W5）
    if (!imgSeq.isCurrent(mine)) {
      return;
    }
    if (blob.size > IMAGE_RENDER_MAX_BYTES) {
      imgError.value = `图片比较大（${formatBytes(blob.size)}），这里不画了，请下载后查看。`;
      return;
    }
    blobUrl = URL.createObjectURL(blob);
    objectUrl.value = blobUrl;
  } catch {
    if (!imgSeq.isCurrent(mine)) {
      return;
    }
    imgError.value = '图片没读出来，请再点一次。';
  }
}

watch(
  () => [props.open, props.isImage, props.threadId, props.path, props.version] as const,
  () => {
    fit.value = 'fit';
    if (!props.open) {
      revoke();
      imgError.value = '';
      text.value = '';
      textError.value = '';
      return;
    }
    if (props.isImage && props.threadId && props.path) {
      void loadImage(props.threadId, props.path, props.version, props.bytes);
    } else {
      revoke();
      if (isText.value && props.threadId && props.path) {
        void loadText(props.threadId, props.path, props.version);
      }
    }
  },
  { immediate: true }
);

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
onBeforeUnmount(() => {
  window.removeEventListener('keydown', onKey);
  revoke();
});
</script>

<style lang="scss" scoped>
/* Q3-1 深色沉浸：这一层是全屏的，颜色不跟主题走（亮/暗主题下都是这块近黑底） */
.dz-scrim {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  flex-direction: column;
  background: #14161c;
}
.dz-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 14px;
  /* 顶部工具条半透明压一层，让纸面像从底下滑出来 */
  background: linear-gradient(rgba(20, 22, 28, 0.96), rgba(20, 22, 28, 0.78));
  border-bottom: 1px solid rgba(255, 255, 255, 0.06);
  color: #e6e8ee;
  font-size: 12px;
}
.dz-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
}
.dz-size {
  flex: none;
  color: rgba(230, 232, 238, 0.55);
}
.dz-grow {
  flex: 1;
}
.dz-b {
  flex: none;
  border: 1px solid rgba(255, 255, 255, 0.16);
  background: rgba(255, 255, 255, 0.04);
  color: #e6e8ee;
  border-radius: 4px;
  padding: 4px 10px;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    background: rgba(255, 255, 255, 0.1);
  }
  &.on {
    background: rgba(255, 255, 255, 0.16);
    border-color: rgba(255, 255, 255, 0.34);
  }
}
.dz-close {
  padding: 4px 8px;
  display: inline-flex;
  align-items: center;
}
.dz-stage {
  flex: 1;
  min-height: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  overflow: auto;
  padding: 20px;
  scrollbar-gutter: stable;

  /* 图片：8px 棋盘格（照 ZCode IMAGE_PREVIEW_CHECKERBOARD_CLASS 两组 45° 渐变） */
  &.is-image {
    background-color: #1b1e26;
    background-image:
      linear-gradient(45deg, rgba(255, 255, 255, 0.06) 25%, transparent 25%),
      linear-gradient(-45deg, rgba(255, 255, 255, 0.06) 25%, transparent 25%),
      linear-gradient(45deg, transparent 75%, rgba(255, 255, 255, 0.06) 75%),
      linear-gradient(-45deg, transparent 75%, rgba(255, 255, 255, 0.06) 75%);
    background-position: 0 0, 0 4px, 4px -4px, -4px 0;
    background-size: 8px 8px;
  }
  &.actual {
    display: block;
    overflow: auto;
  }
}
/* 文档纸面：白纸浮在深底上（Q3-1） */
.dz-sheet {
  width: min(1100px, 100%);
  height: 100%;
  min-height: 0;
  background: #fff;
  border-radius: var(--dcs-radius-md);
  box-shadow: 0 12px 40px rgba(0, 0, 0, 0.45);
  overflow: auto;
  padding: 4px;
}
.dz-img {
  max-width: 100%;
  max-height: 100%;
  width: auto;
  height: auto;
  object-fit: contain;
  border-radius: var(--dcs-radius-sm);
  box-shadow: 0 8px 32px rgba(0, 0, 0, 0.45);
  cursor: zoom-in;

  &.actual {
    max-width: none;
    max-height: none;
    box-shadow: none;
    cursor: zoom-out;
  }
}
/* 文本类放大（Q1）：同一张白纸，正文按长文排版留白；md 沿用右栏排版规则 */
.dz-sheet.is-text {
  padding: 40px 56px;
  font-size: 15px;
  line-height: 1.8;
  color: #1f232b;
}
.dz-md {
  :deep(h1), :deep(h2), :deep(h3), :deep(h4) {
    margin: 1.2em 0 0.5em;
    line-height: 1.35;
  }
  /* 字号只用六档（12 / 13 / 14 / 15 / 20 / 26）——tokens.test.ts 会拦档外字面量 */
  :deep(h1) { font-size: 26px; }
  :deep(h2) { font-size: 20px; }
  :deep(h3) { font-size: 15px; }
  :deep(p), :deep(li) { margin: 0.5em 0; }
  :deep(table) {
    border-collapse: collapse;
    margin: 0.8em 0;
    font-size: 14px;
  }
  :deep(th), :deep(td) {
    border: 1px solid #d8dce4;
    padding: 6px 10px;
    text-align: left;
  }
  :deep(th) { background: #f4f6f9; font-weight: 600; }
  :deep(code) {
    background: #f2f4f7;
    border-radius: var(--dcs-radius-xs);
    padding: 1px 4px;
    font-size: 13px;
  }
  :deep(ul), :deep(ol) { padding-left: 1.4em; }
}
.dz-text {
  margin: 0;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 13px;
  line-height: 1.7;
  white-space: pre-wrap;
  word-break: break-word;
}
.dz-note {
  margin: 0;
  color: #e8b48a;
  font-size: 13px;
  line-height: 1.7;
  max-width: 520px;
  text-align: center;
}
</style>
