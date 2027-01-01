<template>
  <div class="dp">
    <p v-if="tooLarge" class="dp-note">
      文件比较大（{{ formatBytes(bytes ?? 0) }}），这里不画了，请用下面的「下载」。
    </p>

    <template v-else>
      <template v-if="kind === 'slides'">
        <div class="dp-ppt-note">
          <span>PPT 先转成 PDF 再显示，原件没动。</span>
          <span v-if="slidesState === 'queued'" class="dp-state queued">排队中{{ attemptText }}</span>
          <span v-else-if="slidesState === 'running'" class="dp-state busy">转换中 · 已用 {{ elapsed }} 秒</span>
        </div>
        <p v-if="slidesError" class="dp-note warn">
          {{ slidesError }}
          <button v-if="failedTaskId" type="button" class="dp-b" @click="retry">重试</button>
        </p>
      </template>

      <p v-if="error" class="dp-note warn">{{ error }}</p>
      <p v-else-if="loading" class="dp-loading">正在打开…</p>
      <PdfViewer v-else-if="pdfData" :data="pdfData" @error="(m) => (error = m)" />
      <div v-else-if="bin" class="dp-office" :class="'is-' + kind">
        <office-docx v-if="kind === 'word'" :src="bin" @error="onOfficeError" />
        <office-excel v-else-if="kind === 'excel'" :src="bin" @error="onOfficeError" />
      </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 右栏的四类文档预览（写文件总板 v1.2 Q9-1，2026-12-06）。
 *
 * 口径（板 Q9-1）：
 *  - Excel 画成表格的样子；Word 按排版显示；PDF 一页一页翻（PdfViewer）；
 *  - PPT 不在前端硬渲染（前端 PPT 库许可有坑），交给后端转成 PDF 再显示，顶部明写「原件没动」；
 *    转换的排队 / 转换中 / 失败三态和文件清单同一套接口（2 秒轮询），没开「文档转换」时只给提示 + 下载
 *    （转换是后端另一套默认关闭的子系统，和「运行环境」开关互不相干）；
 *  - 超过 DOC_RENDER_MAX_BYTES 不在浏览器里画，给一句话请下载。
 *
 * 字节从 `/assistant/workspace/file/download` 取（带登录态，不能用链接直下）；
 * 版本切换沿用文件栏的「第 N 版」。
 */
import { computed, defineAsyncComponent, onBeforeUnmount, ref, watch } from 'vue';
import PdfViewer from './PdfViewer.vue';
import { DOC_RENDER_MAX_BYTES, docKindOf, docTooLargeToRender } from './filePreview';
import { formatBytes } from './fileCard';
import { fileErrorMessage } from '@/api/smartdock/assistant/fileErrorMessage';
import { downloadWorkspaceFile } from '@/api/smartdock/assistant/workspaceFile';
import {
  listConversionTasks,
  retryConversion,
  submitConversion,
  type ConversionTaskVo
} from '@/api/smartdock/assistant/conversion';
import '@vue-office/docx/lib/index.css';
import '@vue-office/excel/lib/index.css';

const officeDocx = defineAsyncComponent(() => import('@vue-office/docx').then((m: any) => m.default));
const officeExcel = defineAsyncComponent(() => import('@vue-office/excel').then((m: any) => m.default));

const props = defineProps<{
  threadId: string;
  path: string;
  ext: string;
  version?: number | null;
  /** 文件清单里的字节数（有就提前判断保险线，没有就下载后再判） */
  bytes?: number | null;
}>();

const kind = computed(() => docKindOf(props.ext));
const tooLarge = ref(false);
const loading = ref(false);
const error = ref('');
/** Word / Excel 的原始字节 */
const bin = ref<ArrayBuffer | null>(null);
/** PDF（含 PPT 转出来的）的原始字节 */
const pdfData = ref<ArrayBuffer | null>(null);

let seq = 0;
let pollTimer: ReturnType<typeof setInterval> | null = null;
let clockTimer: ReturnType<typeof setInterval> | null = null;

// ── PPT → PDF 的状态
const slidesState = ref<'idle' | 'queued' | 'running' | 'done'>('idle');
const slidesError = ref('');
const task = ref<ConversionTaskVo | null>(null);
const failedTaskId = ref<ConversionTaskVo['id'] | null>(null);
/** 结果 PDF 下载失败时只补下单一次，避免「文件真没了」时转圈重试 */
let healTried = false;
const clock = ref(Date.now());
const elapsed = computed(() => {
  if (!task.value?.startedAt) {
    return 0;
  }
  return Math.max(0, Math.floor((clock.value - task.value.startedAt) / 1000));
});
const attemptText = computed(() => (task.value && task.value.attempts > 1 ? `（第 ${task.value.attempts} 次）` : ''));

function stopTimers(): void {
  if (pollTimer) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
  if (clockTimer) {
    clearInterval(clockTimer);
    clockTimer = null;
  }
}

function reset(): void {
  tooLarge.value = false;
  healTried = false;
  loading.value = false;
  error.value = '';
  bin.value = null;
  pdfData.value = null;
  slidesState.value = 'idle';
  slidesError.value = '';
  task.value = null;
  failedTaskId.value = null;
  stopTimers();
}

function onOfficeError(): void {
  error.value = '这份文档打不开（可能是旧版格式或文件损坏），请下载后用本机软件看';
}

function setSlidesTask(t: ConversionTaskVo): void {
  task.value = t;
  loading.value = false;
  slidesError.value = '';
  failedTaskId.value = null;
  if (t.status === 'QUEUED' || t.status === 'RUNNING') {
    slidesState.value = t.status === 'RUNNING' ? 'running' : 'queued';
    startTimers();
    return;
  }
  // 先停表，再读结果文件。下载耗时或缺少结果路径也不能继续轮询。
  stopTimers();
  slidesState.value = 'done';
  if (t.status === 'DONE') {
    void openResult(t.resultPath);
  } else {
    slidesError.value = t.status === 'CANCELED' ? '这次转换被取消了，原件没有改动。' : (t.errorMessage || '转换失败，原件没有改动。');
    failedTaskId.value = t.id;
  }
}

function startTimers(): void {
  if (!clockTimer) {
    clockTimer = setInterval(() => (clock.value = Date.now()), 1000);
  }
  if (pollTimer) {
    return;
  }
  const mine = seq;
  const id = String(task.value!.id);
  let checking = false;
  pollTimer = setInterval(async () => {
    if (checking || mine !== seq) return;
    checking = true;
    try {
      const rows = await listConversionTasks(props.threadId, props.path);
      if (mine !== seq) return;
      const fresh = rows.find((r) => String(r.id) === id);
      if (fresh) {
        setSlidesTask(fresh);
      } else {
        // 已补查但原任务不在会话列表中。不能一直等，更不能接管同名文件的另一件任务。
        stopTimers();
        loading.value = false;
        slidesState.value = 'done';
        slidesError.value = '这份文件没读出来，请稍后再试';
      }
    } catch {
      // 轮询失败等下一轮，不把任务判死
    } finally {
      checking = false;
    }
  }, 2000);
}

/** 结果 PDF 落盘后：下载字节并画出来（同一会话文件夹里的普通文件，带登录态取） */
async function openResult(resultPath: string | null): Promise<void> {
  if (!resultPath) {
    slidesError.value = '转完了，但没找到结果文件，请刷新文件清单。';
    return;
  }
  const mine = seq;
  loading.value = true;
  try {
    const blob = await downloadWorkspaceFile(props.threadId, resultPath);
    if (mine !== seq) {
      return;
    }
    loading.value = false;
    slidesState.value = 'done';
    stopTimers();
    if (blob.size > DOC_RENDER_MAX_BYTES) {
      tooLarge.value = true;
      error.value = '';
      return;
    }
    const buffer = await blob.arrayBuffer();
    if (mine === seq) pdfData.value = buffer;
  } catch (e) {
    if (mine !== seq) {
      return;
    }
    loading.value = false;
    // 单子说做完了，结果文件却取不到（容器重建 / 清理把会话文件夹抹了）：
    // 补下同一张单——后端发现结果不在了会把单子放回排队，这里接着轮询
    if (!healTried) {
      healTried = true;
      try {
        const r = await submitConversion(props.threadId, props.path, 'pdf');
        if (mine !== seq) {
          return;
        }
        if (r.task.status === 'DONE') {
          await openResult(r.task.resultPath ?? null);
          return;
        }
        setSlidesTask(r.task);
        return;
      } catch {
        // 补下单也失败：下面按普通读取失败报
      }
    }
    const message = await fileErrorMessage(e, '结果 PDF 没读出来，请再点一次这个 PPT');
    if (mine === seq) slidesError.value = message;
  }
}

async function retry(): Promise<void> {
  const id = failedTaskId.value;
  if (id == null) return;
  const mine = ++seq;
  failedTaskId.value = null;
  slidesError.value = '';
  loading.value = true;
  try {
    await retryConversion(id);
  } catch (e) {
    const message = await fileErrorMessage(e, '重试没成功，请稍后再试');
    if (mine === seq) {
      loading.value = false;
      failedTaskId.value = id;
      slidesError.value = message;
    }
    return;
  }
  if (mine !== seq) return;
  // 重试已受理，刷新失败只能补查，不能再发一张转换单。
  try {
    const rows = await listConversionTasks(props.threadId, props.path);
    if (mine !== seq) return;
    const fresh = rows.find((r) => String(r.id) === String(id));
    if (fresh) {
      loading.value = false;
      setSlidesTask(fresh);
      return;
    }
  } catch {
    // 继续查原任务。
  }
  if (mine === seq) startTimers();
}

/** PPT：已有任务直接显示其状态。失败或取消后只有用户点重试才回队。 */
async function openSlides(mine: number): Promise<void> {
  loading.value = true;
  try {
    const rows = await listConversionTasks(props.threadId, props.path);
    if (mine !== seq) return;
    const latest = rows.find((r) => r.sourcePath === props.path);
    const current = latest ?? (await submitConversion(props.threadId, props.path, 'pdf')).task;
    if (mine === seq) setSlidesTask(current);
  } catch (e) {
    const message = await fileErrorMessage(e, '现在转不了，可以下载原件用本机软件看');
    if (mine !== seq) return;
    loading.value = false;
    slidesState.value = 'done';
    slidesError.value = message;
  }
}

async function load(): Promise<void> {
  const mine = ++seq;
  reset();
  if (!props.threadId || !props.path || !kind.value) {
    return;
  }
  if (kind.value === 'slides') {
    await openSlides(mine);
    return;
  }
  if (docTooLargeToRender(props.bytes)) {
    tooLarge.value = true;
    return;
  }
  loading.value = true;
  try {
    const blob = await downloadWorkspaceFile(props.threadId, props.path, props.version ?? null);
    if (mine !== seq) {
      return;
    }
    loading.value = false;
    if (blob.size > DOC_RENDER_MAX_BYTES) {
      tooLarge.value = true;
      return;
    }
    const buffer = await blob.arrayBuffer();
    if (mine !== seq) {
      return;
    }
    if (kind.value === 'pdf') {
      pdfData.value = buffer;
    } else {
      bin.value = buffer;
    }
  } catch (e) {
    if (mine === seq) {
      loading.value = false;
      error.value = await fileErrorMessage(e, '这份文件没读出来，请稍后再试');
    }
  }
}

watch(() => [props.threadId, props.path, props.version, props.ext] as const, () => void load(), { immediate: true });

onBeforeUnmount(() => {
  seq++;
  stopTimers();
});
</script>

<style scoped lang="scss">
.dp {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.dp-note {
  margin: 0 0 8px;
  padding: 8px 10px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--app-card-radius);
  background: var(--color-card, var(--app-warm-bg-top));
  color: var(--dcs-text-secondary);
  font-size: 12px;
  line-height: 18px;
}
.dp-note.warn {
  border-color: var(--el-color-warning-light-5);
  background: var(--el-color-warning-light-9);
  color: var(--dcs-text-primary);
}
.dp-loading {
  margin: 0;
  padding: 8px 2px;
  color: var(--dcs-text-secondary);
  font-size: 12px;
}
.dp-b {
  margin-left: 8px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: 2px;
  background: none;
  padding: 0 8px;
  font-size: 12px;
  line-height: 18px;
  cursor: pointer;
  color: var(--dcs-text-primary);
}
.dp-ppt-note {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 10px;
  align-items: center;
  margin: 0 0 8px;
  padding: 8px 10px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: var(--app-card-radius);
  background: var(--color-card, var(--app-warm-bg-top));
  font-size: 12px;
  line-height: 18px;
  color: var(--dcs-text-secondary);
}
.dp-state {
  padding: 0 6px;
  border: 1px solid var(--color-border, var(--app-warm-border));
  border-radius: 2px;
}
.dp-state.queued {
  color: var(--dcs-color-warning);
  border-color: var(--dcs-color-warning);
}
.dp-state.busy {
  color: var(--dcs-color-primary);
  border-color: var(--dcs-color-primary);
}
.dp-office {
  flex: 1;
  min-height: 0;
  overflow: auto;
  border: 1px solid var(--color-border, var(--app-warm-rule));
  background: var(--color-card, var(--app-warm-bg-top));
}
.dp-office.is-excel {
  background: #fff;
}
/* Word：docx 的纸面是定宽 A4。右栏窄时它原来居中对齐，页面左右两边都溢出，
   左边那半截连横向滚动都够不着（2026-12-06 12 机器实测）。改成左对齐，
   窄栏从左边看起、横向滚动看右边，宽栏仍然居中 */
.dp-office.is-word :deep(.docx-wrapper) {
  display: block;
  padding: 10px;
  background: transparent;
}
.dp-office.is-word :deep(.docx-wrapper > section) {
  margin: 0 auto 10px;
  box-shadow: 0 1px 4px rgba(0, 0, 0, 0.08);
}
</style>
