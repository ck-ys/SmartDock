<template>
  <div class="epd-mask" role="presentation" @click.self="onMask">
    <div class="epi-dialog" role="dialog" aria-modal="true" aria-label="导入专家包">
      <header class="epi-head">
        <div class="epi-head-tx">
          <h2 class="epi-ttl">导入专家包</h2>
          <p class="epi-sub">Agent Plugins 1.1.0 标准 ZIP · 只导入为草稿，不自动发布</p>
        </div>
        <button type="button" class="epi-close" aria-label="关闭" :disabled="busy" @click="requestClose">
          <IconSpan name="x" :size="14" />
        </button>
      </header>

      <ol class="epi-steps" aria-label="导入步骤">
        <li v-for="(label, i) in STEP_LABELS" :key="label" class="epi-step" :class="{ on: step === i + 1, done: step > i + 1 }">
          <span class="epi-step-no">{{ step > i + 1 ? '✓' : i + 1 }}</span>
          <span class="epi-step-tx">{{ label }}</span>
        </li>
      </ol>

      <!-- 1 选择文件：非法格式 / 超过 32 MB 在这里挡下 -->
      <section v-if="phase === 'pick'" class="epi-body" aria-label="选择文件">
        <p class="epi-tip">支持 .zip（不超过 32 MB）。先检查结构、再逐项扫描告警，确认后才导入为草稿；脚本 / MCP / hooks 不会自动执行或启用。</p>
        <label class="epi-pick">
          <input
            class="epi-file-input"
            type="file"
            accept=".zip,application/zip"
            aria-label="选择专家包 ZIP 文件"
            @change="onPickFile"
          />
          <span class="epi-pick-tx">选择 ZIP 文件</span>
        </label>
        <p v-if="selected" class="epi-selected" :title="selected.name">{{ selected.name }} · {{ formatPackageSize(selected.size) }}</p>
        <p v-if="fileError" class="epi-error" role="alert">{{ fileError }}</p>
        <footer class="epi-foot">
          <button type="button" class="epi-btn" @click="emit('close')">取消</button>
          <button type="button" class="epi-btn epi-btn-primary epi-next" :disabled="!selected" @click="startScan">开始结构检查</button>
        </footer>
      </section>

      <!-- 2 结构检查 / 扫描中 -->
      <section v-else-if="phase === 'scanning'" class="epi-body" aria-label="结构检查">
        <div class="epi-state" role="status">
          <b>正在检查专家包结构并扫描告警…</b>
          <p>{{ selected?.name }} · {{ selected ? formatPackageSize(selected.size) : '' }}</p>
        </div>
      </section>

      <!-- 2 扫描请求失败 -->
      <section v-else-if="phase === 'scanFailed'" class="epi-body" aria-label="扫描失败">
        <div class="epi-state epi-error-box" role="alert">
          <b>扫描失败</b>
          <p>{{ scanError }}</p>
          <p>没有写入任何内容，可以重试或换一个专家包。</p>
        </div>
        <footer class="epi-foot">
          <button type="button" class="epi-btn epi-repick" @click="backToPick">重新选择文件</button>
          <button type="button" class="epi-btn epi-btn-primary epi-rescan" @click="startScan">重试扫描</button>
        </footer>
      </section>

      <!-- 2 结构检查未通过 / 硬性问题：整包拒收（红条总述 + 三行键值；无继续导入类按钮） -->
      <section v-else-if="phase === 'rejected'" class="epi-body" aria-label="结构检查未通过">
        <div class="epi-reject-bar" role="alert">{{ rejectSummary }}</div>
        <dl class="epi-kv-list">
          <div class="epi-kv-row">
            <dt>文件</dt>
            <dd>{{ rejectFileText }}</dd>
          </div>
          <div class="epi-kv-row">
            <dt>检查结果</dt>
            <dd>{{ rejectFindingText }}</dd>
          </div>
          <div class="epi-kv-row">
            <dt>可以怎么做</dt>
            <dd>{{ rejectAdvice }}</dd>
          </div>
        </dl>
        <footer class="epi-foot epi-reject-foot">
          <span class="epi-reject-safe">未读取包内任何可执行内容</span>
          <div class="epi-reject-acts">
            <button type="button" class="epi-btn" @click="emit('close')">关闭</button>
            <button type="button" class="epi-btn epi-repick" @click="backToPick">重新选择文件</button>
          </div>
        </footer>
      </section>

      <!-- 3 扫描确认：两栏（390 单栏）；左检查清单固定七行，右包内资产；必须人工勾选才可导入草稿 -->
      <section v-else-if="phase === 'confirm' || phase === 'importing'" class="epi-body" aria-label="扫描确认">
        <p class="epi-summary-bar" role="status">扫描完成：可以导入为草稿。没有硬性问题；{{ warnCount }} 条需要你确认。</p>

        <div class="epi-confirm-grid">
          <div class="epi-checklist">
            <h3 class="epi-col-ttl">检查清单</h3>
            <ul class="epi-check-list">
              <li v-for="row in checklistRows" :key="row.key" class="epi-check-item" :class="{ 'is-warn': row.warn }">
                <span class="epi-check-mark" aria-hidden="true">{{ row.warn ? '⚠' : '✓' }}</span>
                <div class="epi-check-body">
                  <p class="epi-check-main">{{ row.text }}</p>
                  <p v-if="row.detail" class="epi-check-detail">
                    <span class="epi-tech">技术细节：{{ row.detail }}</span>
                  </p>
                </div>
              </li>
            </ul>
            <div v-if="otherFindings.length" class="epi-other">
              <p v-for="(item, i) in otherFindings" :key="`other-${i}`" class="epi-other-item">
                <span class="epi-other-plain">{{ item.plain }}</span>
                <span v-if="item.detail" class="epi-tech">技术细节：{{ item.detail }}</span>
              </p>
            </div>
          </div>

          <aside class="epi-assets" aria-label="包内资产">
            <h3 class="epi-col-ttl">包内资产</h3>
            <dl class="epi-asset-list">
              <div class="epi-asset-row">
                <dt>专家</dt>
                <dd>
                  {{ scan?.expertCount ?? 0 }} 位<template v-if="expertNamesText"> · {{ expertNamesText }}</template>
                </dd>
              </div>
              <div class="epi-asset-row">
                <dt>技能</dt>
                <dd>{{ scan?.skillCount ?? 0 }} 个</dd>
              </div>
              <div class="epi-asset-row">
                <dt>许可</dt>
                <dd>{{ scan?.license || '许可未标注' }}</dd>
              </div>
              <div class="epi-asset-row">
                <dt>内容指纹</dt>
                <dd>
                  <code class="epi-asset-hash" :title="scan?.contentHash || ''">{{ shortFingerprint(scan?.contentHash) }}</code>
                </dd>
              </div>
            </dl>
            <p class="epi-asset-next">下一步：导入后出现在「已安装专家包」和专家草稿箱，不会直接共享给成员。</p>
          </aside>
        </div>

        <p v-if="importError" class="epi-error" role="alert">
          {{ importError }}
          <button type="button" class="epi-link epi-rescan" :disabled="phase === 'importing'" @click="startScan">重新扫描</button>
        </p>

        <label class="epi-check epi-confirm-line">
          <input v-model="confirmChecked" class="epi-confirm-check" type="checkbox" :disabled="phase === 'importing'" />
          <span>我已核对以上内容，确认导入为草稿</span>
        </label>

        <footer class="epi-foot">
          <button type="button" class="epi-btn epi-repick" :disabled="phase === 'importing'" @click="backToPick">重新选择文件</button>
          <button type="button" class="epi-btn epi-btn-primary epi-confirm-import" :disabled="!canConfirm" @click="doImport">
            {{ phase === 'importing' ? '正在导入…' : '导入为草稿' }}
          </button>
        </footer>
      </section>

      <!-- 4 导入完成 -->
      <section v-else-if="phase === 'done'" class="epi-body" aria-label="导入完成">
        <div class="epi-state" role="status">
          <b>已导入为草稿</b>
          <p v-if="result">
            导入技能 {{ result.importedSkills }} 个 · 专家草稿 {{ result.draftExperts }} 位<template v-if="result.pendingApprovalSkills > 0"> · 待审核技能 {{ result.pendingApprovalSkills }} 个</template>
          </p>
          <p>专家草稿需要到专家中心审核通过后才会共享。</p>
        </div>
        <footer class="epi-foot">
          <button type="button" class="epi-btn epi-btn-primary epi-done" @click="emit('close')">完成</button>
        </footer>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 导入专家包向导（二期之三 WP4；Q2-1 / Q7-1）。
 *
 * 四步：选择文件 → 结构检查 → 扫描确认 → 导入完成。
 * - 只会选 zip、≤32 MB（非法格式在第一步就挡）；
 * - 扫描写检查流水、不改业务数据表，scanToken 一次性：失败重试会重新扫描拿新 token；
 * - 硬性问题（脚本 / MCP / hooks 等）整包拒收，不出现「继续导入」；
 * - 需确认告警默认不勾选，必须手动勾选后才可「导入为草稿」；
 * - 确认只把专家导入为草稿，不自动发布；技能 / MCP / 脚本不自动启用。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import {
  buildImportConfirmBo,
  confirmExpertPackageImport,
  formatPackageSize,
  packageErrorMessage,
  scanExpertPackageImport,
  shortFingerprint,
  splitFindings,
  validatePackageFile
} from '@/api/smartdock/assistant/expertPackage';
import type { ImportConfirmResult, ScanResult } from '@/api/smartdock/assistant/expertPackage';
import { findingPlain, rejectAdviceText, rejectSummaryText, type FindingRowKey } from './findingPlain';

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'imported', result: ImportConfirmResult): void;
}>();

const STEP_LABELS = ['选择文件', '结构检查', '扫描确认', '导入完成'] as const;

type Phase = 'pick' | 'scanning' | 'scanFailed' | 'rejected' | 'confirm' | 'importing' | 'done';

const phase = ref<Phase>('pick');
const selected = ref<File | null>(null);
const fileError = ref('');
const scanError = ref('');
const importError = ref('');
const scan = ref<ScanResult | null>(null);
const result = ref<ImportConfirmResult | null>(null);
const confirmChecked = ref(false);
/** 确认导入失败后一次性令牌已作废，主按钮须禁用，走「重新扫描」拿新令牌 */
const tokenStale = ref(false);

const busy = computed(() => phase.value === 'scanning' || phase.value === 'importing');
const step = computed(() => {
  switch (phase.value) {
    case 'pick':
      return 1;
    case 'scanning':
    case 'scanFailed':
    case 'rejected':
      return 2;
    case 'confirm':
    case 'importing':
      return 3;
    default:
      return 4;
  }
});
const split = computed(() => splitFindings(scan.value?.findings));
const warnCount = computed(() => split.value.warn.length);

interface ChecklistRowView {
  key: string;
  text: string;
  warn: boolean;
  detail: string;
}

interface FindingView {
  row: FindingRowKey;
  plain: string;
  detail: string;
  level: string;
}

const findingViews = computed<FindingView[]>(() =>
  (scan.value?.findings ?? []).map((f) => ({
    ...findingPlain(f),
    level: String(f.level || '').toLowerCase()
  }))
);

function rowEntries(row: FindingRowKey): FindingView[] {
  return findingViews.value.filter((x) => x.row === row);
}
function rowHasWarn(row: FindingRowKey): boolean {
  return rowEntries(row).some((x) => x.level !== 'info');
}
function rowDetail(row: FindingRowKey): string {
  return rowEntries(row)
    .map((x) => x.detail || x.plain)
    .filter(Boolean)
    .join('；');
}

function formatRatio(value: number | null | undefined): string {
  const n = Number(value);
  if (!Number.isFinite(n)) return String(value ?? '');
  return Number.isInteger(n) ? String(n) : n.toFixed(1);
}

/** F4a 左侧固定七行检查清单（前六行取扫描结果，第七行为导入后状态） */
const checklistRows = computed<ChecklistRowView[]>(() => {
  const s = scan.value;
  if (!s) return [];
  const archiveParts = [`ZIP ${formatPackageSize(s.sizeBytes)} ≤ 32 MB`];
  if (s.expandedBytes !== null && s.expandedBytes !== undefined) {
    archiveParts.push(`解压 ${formatPackageSize(s.expandedBytes)} ≤ 64 MB`);
  }
  if (s.entryCount !== null && s.entryCount !== undefined) {
    archiveParts.push(`${s.entryCount} 项 ≤ 2000`);
  }
  if (s.maxCompressionRatio !== null && s.maxCompressionRatio !== undefined) {
    archiveParts.push(`压缩比 x${formatRatio(s.maxCompressionRatio)} ≤ 100`);
  }
  const rows: Array<{ key: string; row?: FindingRowKey; text: string; warn: boolean }> = [
    { key: 'archive', row: 'archive', text: archiveParts.join('；'), warn: rowHasWarn('archive') },
    { key: 'path', row: 'path', text: '没有越界路径、符号链接、嵌套压缩包', warn: rowHasWarn('path') },
    {
      key: 'license',
      row: 'license',
      text: s.license ? `${s.license}（LICENSE 随包保留）` : '包里没有声明许可证',
      warn: !s.license || rowHasWarn('license')
    },
    {
      key: 'script',
      row: 'script',
      text:
        s.scriptCount > 0
          ? `包内脚本 ${s.scriptCount} 个 · 只展示、不执行，启用前需要单独审批`
          : '没有脚本',
      warn: s.scriptCount > 0 || rowHasWarn('script')
    },
    {
      key: 'mcp',
      row: 'mcp',
      text:
        s.mcpCount > 0
          ? `MCP 声明 ${s.mcpCount} 项 · 只读展示，不会挂载，也不自动连接`
          : '没有 MCP 声明',
      warn: s.mcpCount > 0 || rowHasWarn('mcp')
    },
    {
      key: 'hook',
      row: 'hook',
      text: s.hookCount > 0 ? `hooks 声明 ${s.hookCount} 项 · 只展示、不执行` : '没有 hooks 声明',
      warn: s.hookCount > 0 || rowHasWarn('hook')
    },
    { key: 'status', text: '技能进技能库；专家先进草稿，管理员审核后才共享', warn: false }
  ];
  return rows.map((r) => ({
    key: r.key,
    text: r.text,
    warn: r.warn,
    detail: r.row ? rowDetail(r.row) : ''
  }));
});

const otherFindings = computed(() =>
  findingViews.value
    .filter((x) => x.row === 'other')
    .map((x) => ({ plain: x.plain, detail: x.detail }))
);

const expertNamesText = computed(() => {
  const names = (scan.value?.expertNames ?? []).filter(Boolean);
  if (!names.length) return '';
  const head = names.slice(0, 3).join('、');
  return names.length > 3 ? `${head} 等 ${names.length} 位` : head;
});

/** F4b 拒收步三行键值与红条总述（全部按第一条硬性问题类别生成人话） */
const rejectSummary = computed(() => rejectSummaryText(split.value.hard));
const rejectFileText = computed(() => {
  const s = scan.value;
  const name = s?.fileName || selected.value?.name || '—';
  const size = s?.sizeBytes ?? selected.value?.size;
  return `${name} · ${formatPackageSize(size)}`;
});
const rejectFindingText = computed(() => {
  const list = split.value.hard;
  if (!list.length) return '扫描发现不能放行的问题，具体原因没有给出。';
  return list
    .slice(0, 5)
    .map((f) => findingPlain(f).plain)
    .join('；');
});
const rejectAdvice = computed(() => rejectAdviceText(split.value.hard));

const canConfirm = computed(
  () =>
    phase.value === 'confirm' &&
    !!scan.value &&
    !scan.value.rejected &&
    split.value.hard.length === 0 &&
    confirmChecked.value &&
    !tokenStale.value
);

function onPickFile(e: Event): void {
  const input = e.target as HTMLInputElement | null;
  const file = input?.files?.[0] ?? null;
  // 清空 input 值，允许重新选择同一个文件再次触发 change
  if (input) input.value = '';
  fileError.value = '';
  if (!file) {
    selected.value = null;
    return;
  }
  const check = validatePackageFile(file);
  if (!check.ok) {
    selected.value = null;
    fileError.value = check.error ?? '文件不符合要求';
    return;
  }
  selected.value = file;
}

function backToPick(): void {
  if (busy.value) return;
  phase.value = 'pick';
  fileError.value = '';
  scanError.value = '';
  importError.value = '';
  scan.value = null;
  confirmChecked.value = false;
  tokenStale.value = false;
}

function resetConfirm(): void {
  confirmChecked.value = false;
  importError.value = '';
  tokenStale.value = false;
}

async function startScan(): Promise<void> {
  if (busy.value) return;
  const file = selected.value;
  if (!file) {
    phase.value = 'pick';
    fileError.value = '请选择专家包 ZIP 文件';
    return;
  }
  const check = validatePackageFile(file);
  if (!check.ok) {
    phase.value = 'pick';
    fileError.value = check.error ?? '文件不符合要求';
    return;
  }
  phase.value = 'scanning';
  scanError.value = '';
  scan.value = null;
  resetConfirm();
  try {
    const res = await scanExpertPackageImport(file);
    scan.value = res;
    if (res.rejected || !res.structureOk || splitFindings(res.findings).hard.length > 0) {
      phase.value = 'rejected';
      return;
    }
    phase.value = 'confirm';
  } catch (e) {
    scanError.value = packageErrorMessage(e, '扫描失败，请稍后重试');
    phase.value = 'scanFailed';
  }
}

async function doImport(): Promise<void> {
  const cur = scan.value;
  if (!cur || !canConfirm.value || phase.value !== 'confirm') return;
  importError.value = '';
  phase.value = 'importing';
  try {
    const res = await confirmExpertPackageImport(
      buildImportConfirmBo({
        scanToken: cur.scanToken,
        confirmed: true
      })
    );
    result.value = res;
    phase.value = 'done';
    emit('imported', res);
  } catch (e) {
    tokenStale.value = true;
    importError.value = packageErrorMessage(e, '导入失败，请稍后重试');
    phase.value = 'confirm';
  }
}

function onMask(): void {
  if (!busy.value) emit('close');
}

function requestClose(): void {
  if (!busy.value) emit('close');
}

function onKeydown(e: KeyboardEvent): void {
  if (e.key === 'Escape' && !busy.value) emit('close');
}

onMounted(() => {
  document.addEventListener('keydown', onKeydown);
});

onBeforeUnmount(() => {
  document.removeEventListener('keydown', onKeydown);
});
</script>

<style scoped lang="scss">
.epd-mask {
  position: fixed;
  inset: 0;
  z-index: 2100;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: color-mix(in srgb, var(--app-text) 28%, transparent);
}
.epi-dialog {
  display: flex;
  flex-direction: column;
  gap: 12px;
  box-sizing: border-box;
  width: min(720px, 100%);
  max-height: calc(100vh - 32px);
  overflow: auto;
  padding: 16px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);
  box-shadow: var(--el-box-shadow-light);
  font-size: var(--dcs-font-lg);
  line-height: 1.5;
}
.epi-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
}
.epi-head-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.epi-ttl {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-md);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.epi-sub {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.epi-close {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-muted);
  cursor: pointer;

  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
.epi-steps {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epi-step {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 2px 8px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-faint);
  font-size: var(--dcs-font-base);
  white-space: nowrap;

  &.on {
    border-color: var(--el-color-primary);
    color: var(--app-text);
    font-weight: 700;
  }

  &.done {
    color: var(--app-muted);
  }
}
.epi-step-no {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 18px;
  height: 18px;
  border-radius: 999px;
  background: var(--app-surface);
  border: 1px solid var(--app-border);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.epi-step.done .epi-step-no {
  border-color: var(--el-color-success);
  color: var(--el-color-success);
}
.epi-step.on .epi-step-no {
  border-color: var(--el-color-primary);
  color: var(--el-color-primary);
  font-weight: 700;
}
.epi-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}
.epi-tip {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.epi-pick {
  display: inline-flex;
  align-items: center;
  align-self: flex-start;
  position: relative;
  min-height: 32px;
  padding: 0 12px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  cursor: pointer;

  &:focus-within {
    border-color: var(--el-color-primary);
  }
}
.epi-file-input {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  opacity: 0;
  cursor: pointer;
}
.epi-pick-tx {
  pointer-events: none;
}
.epi-selected {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.epi-error {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.epi-link {
  margin-left: 6px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font-size: var(--dcs-font-base);
  font-family: inherit;
  cursor: pointer;

  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
.epi-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
  }

  p {
    margin: 0;
  }
}
.epi-state.epi-error-box {
  border-color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
}
.epi-summary {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  min-width: 0;
}
.epi-sum-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
  font-size: var(--dcs-font-xs);

  span {
    flex: none;
    width: 84px;
    color: var(--app-muted);
  }

  b {
    min-width: 0;
    color: var(--app-text);
    font-weight: 500;
    overflow-wrap: anywhere;
  }
}
.epi-counts {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epi-find-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  min-width: 0;
}
.epi-find-hard {
  border-color: var(--app-rule);
  background: var(--app-ground);
}
.epi-find-ttl {
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.epi-find-cnt {
  color: var(--app-muted);
  font-weight: 400;
}
.epi-find-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epi-find-item {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  min-width: 0;
  font-size: var(--dcs-font-xs);
}
.epi-find-msg {
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.epi-find-path {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epi-none {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.epi-tag {
  display: inline-flex;
  align-items: center;
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
  white-space: nowrap;
}
.epi-tag-warn {
  border-color: var(--el-color-warning);
  background: var(--el-color-warning-light-9);
  color: var(--app-text);
}
.epi-tag-danger {
  border-color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
  color: var(--app-text);
}
.epi-check {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;
  cursor: pointer;

  input {
    flex: none;
    margin-top: 2px;
  }
}
.epi-confirm-line {
  font-size: var(--dcs-font-lg);
}
.epi-foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  padding-top: 2px;
}
.epi-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  font-family: inherit;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--app-ground);
  }

  &:disabled {
    opacity: 0.5;
    cursor: not-allowed;
  }
}
.epi-btn-primary {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary);
  color: var(--el-color-white);

  &:hover:not(:disabled) {
    background: var(--el-color-primary-light-3);
  }
}
/* F4a 扫描确认：两栏（左检查清单 / 右包内资产）+ 顶部中性提示 */
.epi-summary-bar {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.epi-confirm-grid {
  display: grid;
  grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  align-items: start;
  gap: 16px;
  min-width: 0;
}
.epi-checklist,
.epi-assets {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.epi-col-ttl {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  font-weight: 600;
}
.epi-check-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epi-check-item {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
}
.epi-check-mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 18px;
  height: 18px;
  margin-top: 1px;
  color: var(--el-color-success);
  font-size: var(--dcs-font-base);
  font-weight: 700;
  line-height: 1;
}
.epi-check-item.is-warn .epi-check-mark {
  color: var(--el-color-warning);
}
.epi-check-body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.epi-check-main {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  line-height: 1.45;
  overflow-wrap: anywhere;
}
.epi-check-detail {
  margin: 0;
  min-width: 0;
}
.epi-tech {
  color: var(--app-muted);
  font-family: monospace;
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.epi-other {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding-top: 4px;
  border-top: 1px solid var(--app-rule);
}
.epi-other-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  min-width: 0;
}
.epi-other-plain {
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.epi-asset-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
}
.epi-asset-row {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;

  dt {
    flex: none;
    width: 68px;
    color: var(--app-muted);
    font-size: var(--dcs-font-base);
  }

  dd {
    flex: 1;
    min-width: 0;
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-base);
    overflow-wrap: anywhere;
  }
}
.epi-asset-hash {
  color: var(--app-muted);
  font-family: monospace;
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
  word-break: break-all;
}
.epi-asset-next {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
/* F4b 拒收步：红条总述 + 三行键值 + 底部安全提示 / 两按钮 */
.epi-reject-bar {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.epi-kv-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  margin: 0;
  padding: 2px 0;
  min-width: 0;
}
.epi-kv-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;

  dt {
    flex: none;
    width: 76px;
    color: var(--app-muted);
    font-size: var(--dcs-font-base);
    line-height: 1.5;
  }

  dd {
    flex: 1;
    min-width: 0;
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-lg);
    line-height: 1.5;
    overflow-wrap: anywhere;
  }
}
.epi-reject-foot {
  align-items: center;
  justify-content: space-between;
  gap: 10px;
}
.epi-reject-safe {
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.epi-reject-acts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
@media (max-width: 640px) {
  .epd-mask {
    align-items: flex-end;
    padding: 12px 0;
  }
  .epi-dialog {
    width: 100%;
    max-height: calc(100vh - 24px);
    border-radius: var(--dcs-radius-lg);
  }
  .epi-close {
    width: 44px;
    height: 44px;
  }
  .epi-confirm-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .epi-btn {
    height: 44px;
    min-height: 44px;
    padding: 0 12px;
  }
  .epi-pick {
    min-height: 44px;
  }
  .epi-check {
    align-items: center;
    min-height: 44px;
  }
  .epi-check input {
    margin-top: 0;
  }
  .epi-link {
    display: inline-flex;
    align-items: center;
    min-width: 44px;
    min-height: 44px;
    margin-left: 0;
  }
  .epi-foot {
    justify-content: stretch;
  }
  .epi-foot .epi-btn {
    flex: 1 1 auto;
  }
  .epi-reject-foot {
    flex-direction: column;
    align-items: stretch;
  }
  .epi-reject-acts .epi-btn {
    flex: 1 1 auto;
  }
  .epi-sum-row span {
    width: 72px;
  }
}
</style>
