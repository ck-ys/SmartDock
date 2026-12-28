<template>
  <div class="epu-mask" role="presentation" @click.self="onMask">
    <div class="epu-dialog" role="dialog" aria-modal="true" aria-label="更新专家包">
      <header class="epu-head">
        <div class="epu-head-tx">
          <h2 class="epu-title">{{ props.mode === 'check' ? '检查更新' : '更新专家包' }}</h2>
          <p class="epu-sub" :title="subtitleText">{{ subtitleText }}</p>
        </div>
        <button type="button" class="epu-close" aria-label="关闭" :disabled="confirmBusy" @click="emit('close')">
          <IconSpan name="x" :size="14" />
        </button>
      </header>

      <!-- ZIP 包：服务器不主动联网，需选新版 ZIP 按内容指纹比对 -->
      <section v-if="needPick" class="epu-body" aria-label="选择新版 ZIP">
        <p class="epu-tip">这个专家包来自上传 ZIP，服务器不会主动联网检查更新；选择新版 ZIP 后按内容指纹比对，未确认前不会覆盖现有版本。</p>
        <label class="epu-pick">
          <input class="epu-file-input" type="file" accept=".zip,application/zip" aria-label="选择新版专家包 ZIP 文件" @change="onPickFile" />
          <span class="epu-pick-tx">选择新版 ZIP</span>
        </label>
        <p v-if="selected" class="epu-fileinfo" :title="selected.name">{{ selected.name }} · {{ formatPackageSize(selected.size) }}</p>
        <p v-if="fileError" class="epu-error" role="alert">{{ fileError }}</p>
        <footer class="epu-foot">
          <button type="button" class="epu-btn" @click="emit('close')">取消</button>
          <button type="button" class="epu-btn epu-btn-primary epu-start" :disabled="!selected || loading || !!fileError" @click="runPreview">
            {{ loading ? '正在比对…' : '开始比对' }}
          </button>
        </footer>
      </section>

      <div v-else-if="loading" class="epu-state" role="status">正在比对内容指纹与变更摘要…</div>

      <div v-else-if="errorText" class="epu-error-box" role="alert">
        <b>{{ errorText }}</b>
        <p>没有改动任何内容，可以重试{{ props.sourceKind === 'zip' ? '或换一个新版 ZIP' : '' }}。</p>
        <div class="epu-foot">
          <button v-if="props.sourceKind === 'zip'" type="button" class="epu-btn epu-repick" @click="backToPick">重新选择文件</button>
          <button type="button" class="epu-btn" @click="emit('close')">取消</button>
          <button type="button" class="epu-btn epu-btn-primary epu-retry" @click="runPreview">重试</button>
        </div>
      </div>

      <!-- 拒收（结构 / 安全硬性问题或压缩统计超限）：显示原因，不出确认按钮 -->
      <section v-else-if="preview?.rejected" class="epu-body epu-rejected" aria-label="更新已拒收">
        <div class="epu-error-box" role="alert">
          <b>{{ preview.message || '结构检查或安全检查未通过，已拒收' }}</b>
          <ul v-if="rejectFindings.length" class="epu-reject-list">
            <li v-for="(f, i) in rejectFindings" :key="i">{{ f }}</li>
          </ul>
          <p>没有改动任何内容，可以重试{{ props.sourceKind === 'zip' ? '或换一个新版 ZIP' : '' }}。</p>
        </div>
        <div class="epu-foot">
          <button v-if="props.sourceKind === 'zip'" type="button" class="epu-btn epu-repick" @click="backToPick">重新选择文件</button>
          <button type="button" class="epu-btn" @click="emit('close')">关闭</button>
          <button type="button" class="epu-btn epu-btn-primary epu-retry" @click="runPreview">重试</button>
        </div>
      </section>

      <!-- 已是最新 -->
      <section v-else-if="preview?.upToDate" class="epu-body" aria-label="已是最新">
        <div class="epu-state" role="status">
          <b>已是最新</b>
          <p>
            当前 {{ packageVersionTag(preview.currentVersion) || '版本' }} 与 {{ packageVersionTag(preview.newVersion) || '新版' }} 内容指纹相同，无需更新。
          </p>
        </div>
        <footer class="epu-foot">
          <button type="button" class="epu-btn epu-btn-primary epu-uptodate-ok" @click="emit('close')">知道了</button>
        </footer>
      </section>

      <!-- 更新确认：顶部提示条 + 四行摘要 + 两个默认勾选 + 备份并更新 -->
      <section v-else-if="preview" class="epu-body" aria-label="更新确认">
        <p class="epu-scan-ok" role="status">扫描完成，可以更新。</p>

        <ul class="epu-sum-list">
          <li v-for="r in rows" :key="r.key" class="epu-sum-row">
            <span class="epu-sum-label">{{ r.label }}</span>
            <span class="epu-sum-items" :title="r.items.join('、')">{{ r.items.length ? r.items.join('、') : '无' }}</span>
          </li>
        </ul>

        <QualitySection
          v-if="preview.targetQuality"
          :quality="preview.targetQuality"
          :checked-at="preview.targetQualityCheckedAt || ''"
          records-title="版本更新记录"
        />

        <p v-if="localModified.length" class="epu-tip">本地已修改的技能：旧内容保留在旧版本快照里，需要时可在详情里回滚取回。</p>
        <p v-if="publishedCount > 0" class="epu-tip">已发布专家不会被直接替换：会生成新草稿，审核通过后才生效。</p>

        <!-- 两个勾选默认勾上（工单 C §6：始终展示；只勾知悉不勾备份时主按钮叫「更新」） -->
        <div class="epu-checks">
          <label class="epu-check">
            <input v-model="backupChecked" class="epu-backup-check" type="checkbox" :disabled="confirmBusy" />
            <span>先备份当前版本快照（可回滚）</span>
          </label>
          <label class="epu-check">
            <input v-model="ackChecked" class="epu-ack-check" type="checkbox" :disabled="confirmBusy" />
            <span>我已知悉：已发布专家会生成新草稿，审核通过后才生效</span>
          </label>
        </div>

        <p v-if="confirmError" class="epu-error" role="alert">{{ confirmError }}</p>

        <footer class="epu-foot">
          <code class="epu-hashline">旧版 {{ shortFingerprint(preview.currentHash) }} · 新版 {{ shortFingerprint(preview.targetHash) }}</code>
          <div class="epu-foot-acts">
            <button type="button" class="epu-btn epu-cancel" :disabled="confirmBusy" @click="emit('close')">取消</button>
            <button type="button" class="epu-btn epu-btn-primary epu-confirm" :disabled="confirmDisabled" @click="doConfirm">
              {{ confirmBusy ? '正在更新…' : confirmLabel }}
            </button>
          </div>
        </footer>
      </section>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 更新预览 / 确认弹窗（二期之三 WP4；Q6-1）。
 *
 * - 内置推荐包：打开即调 update/preview（body { packageId }），服务器按已发布内容比对；
 * - 上传 ZIP 包：服务器不主动联网，先选新版 ZIP（≤32 MB），multipart 调 update/preview 按内容指纹比对；
 * - 变更摘要逐行列出（新增/修改/本地已修改/已发布专家），两个勾选默认勾上：
 *   ① 先备份当前版本快照（可回滚） ② 已发布专家生成新草稿、审核通过后才生效；
 * - 确认调 update/confirm（backup 默认 true，已发布专家确认 acknowledgedRepublish）；
 * - 内容指纹相同则显示「已是最新」，不出确认按钮。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import {
  buildUpdateConfirmBo,
  confirmExpertPackageUpdate,
  formatPackageSize,
  packageErrorMessage,
  packageVersionTag,
  previewExpertPackageUpdate,
  shortFingerprint,
  updateSummaryRows,
  validatePackageFile
} from '@/api/smartdock/assistant/expertPackage';
import type { ExpertPackageSourceKind, UpdatePreviewResult } from '@/api/smartdock/assistant/expertPackage';
import { findingPlain } from './findingPlain';
import QualitySection from './QualitySection.vue';

const props = withDefaults(
  defineProps<{
    packageId: string;
    packageName?: string;
    /** 包许可（预览结果没带回许可时兜底） */
    license?: string;
    mode?: 'update' | 'check';
    sourceKind?: ExpertPackageSourceKind;
  }>(),
  { packageName: '', license: '', mode: 'update', sourceKind: 'builtin' }
);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'confirmed', info: { packageName: string; fromVersion: string; toVersion: string }): void;
}>();

const selected = ref<File | null>(null);
const fileError = ref('');
const zipStarted = ref(false);
const loading = ref(false);
const errorText = ref('');
const preview = ref<UpdatePreviewResult | null>(null);
const backupChecked = ref(true);
const ackChecked = ref(true);
const confirmBusy = ref(false);
const confirmError = ref('');

let alive = true;

const needPick = computed(() => props.sourceKind === 'zip' && !zipStarted.value);
const rows = computed(() =>
  updateSummaryRows(preview.value, { license: preview.value?.license || props.license || '' })
);
const hasCurrent = computed(() => !!preview.value?.currentVersion);
const localModified = computed(() => preview.value?.summary.localModifiedSkills ?? []);
const publishedCount = computed(() => preview.value?.summary.publishedExperts.length ?? 0);
const rejectFindings = computed(() => {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const f of preview.value?.findings ?? []) {
    const text = findingPlain(f).plain;
    if (text && !seen.has(text)) {
      seen.add(text);
      out.push(text);
    }
  }
  return out;
});
/** 副标题：有预览时「{包名} · v{当前} → v{新版}」，否则只显示包名 */
const subtitleText = computed(() => {
  const name = props.packageName || props.packageId;
  const p = preview.value;
  if (!p) return name;
  return `${name} · ${packageVersionTag(p.currentVersion) || '未安装'} → ${packageVersionTag(p.newVersion) || '新版'}`;
});
/** 主按钮文案：两个勾选都勾才是「备份并更新」；只勾知悉或未勾备份叫「更新」 */
const confirmLabel = computed(() =>
  hasCurrent.value && backupChecked.value ? '备份并更新' : '更新'
);
const confirmDisabled = computed(() => {
  const p = preview.value;
  if (!p || p.upToDate || loading.value || confirmBusy.value) return true;
  if (!ackChecked.value) return true;
  return false;
});

function onPickFile(e: Event): void {
  const input = e.target as HTMLInputElement | null;
  const file = input?.files?.[0] ?? null;
  if (input) input.value = '';
  fileError.value = '';
  if (!file) return;
  const check = validatePackageFile(file);
  if (!check.ok) {
    selected.value = null;
    fileError.value = check.error ?? '文件不符合要求';
    return;
  }
  selected.value = file;
}

function backToPick(): void {
  if (loading.value || confirmBusy.value) return;
  selected.value = null;
  fileError.value = '';
  errorText.value = '';
  preview.value = null;
  zipStarted.value = false;
}

async function runPreview(): Promise<void> {
  if (loading.value || confirmBusy.value) return;
  let file: File | null = null;
  if (props.sourceKind === 'zip') {
    const check = validatePackageFile(selected.value);
    if (!check.ok) {
      fileError.value = check.error ?? '请先选择新版 ZIP';
      return;
    }
    file = selected.value;
    zipStarted.value = true;
  }
  errorText.value = '';
  confirmError.value = '';
  preview.value = null;
  loading.value = true;
  try {
    const res = await previewExpertPackageUpdate({ packageId: props.packageId, file });
    if (!alive) return;
    preview.value = res;
    backupChecked.value = true;
    ackChecked.value = true;
  } catch (e) {
    if (!alive) return;
    errorText.value = packageErrorMessage(e, '检查更新失败，请稍后重试');
  } finally {
    if (alive) loading.value = false;
  }
}

async function doConfirm(): Promise<void> {
  const p = preview.value;
  if (!p || confirmDisabled.value) return;
  confirmBusy.value = true;
  confirmError.value = '';
  try {
    await confirmExpertPackageUpdate(
      buildUpdateConfirmBo({
        packageId: p.packageId || props.packageId,
        scanToken: p.scanToken || undefined,
        confirmed: true,
        backup: hasCurrent.value ? backupChecked.value : true,
        acknowledgedRepublish: publishedCount.value > 0 ? ackChecked.value : undefined
      })
    );
    if (!alive) return;
    emit('confirmed', {
      packageName: props.packageName || props.packageId,
      fromVersion: p.currentVersion || '',
      toVersion: p.newVersion || ''
    });
    emit('close');
  } catch (e) {
    if (!alive) return;
    confirmError.value = packageErrorMessage(e, '更新失败，请稍后重试');
  } finally {
    if (alive) confirmBusy.value = false;
  }
}

function onMask(): void {
  if (!confirmBusy.value) emit('close');
}

function onKeydown(e: KeyboardEvent): void {
  if (e.key === 'Escape' && !confirmBusy.value) emit('close');
}

onMounted(() => {
  document.addEventListener('keydown', onKeydown);
  if (props.sourceKind !== 'zip') void runPreview();
});

onBeforeUnmount(() => {
  alive = false;
  document.removeEventListener('keydown', onKeydown);
});
</script>

<style scoped lang="scss">
.epu-mask {
  position: fixed;
  inset: 0;
  z-index: 2100;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: color-mix(in srgb, var(--app-text) 28%, transparent);
}
.epu-dialog {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: min(560px, 100%);
  max-height: calc(100vh - 32px);
  overflow: auto;
  padding: 16px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);
  box-shadow: var(--el-box-shadow-light);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.epu-head {
  position: sticky;
  top: -16px;
  z-index: 2;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
  margin: -16px -16px 0;
  padding: 12px 16px;
  border-bottom: 1px solid var(--app-rule);
  background: var(--app-surface);
}
.epu-head-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.epu-title {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-md);
  font-weight: 600;
}
.epu-sub {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.epu-close {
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
.epu-body {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}
.epu-tip {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.epu-pick {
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
  font-size: var(--dcs-font-xs);
  cursor: pointer;

  &:focus-within {
    border-color: var(--el-color-primary);
  }
}
.epu-file-input {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  opacity: 0;
  cursor: pointer;
}
.epu-pick-tx {
  pointer-events: none;
}
.epu-fileinfo {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epu-error {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epu-error-box {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  padding: 10px 12px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;

  b {
    font-size: var(--dcs-font-sm);
  }

  p {
    margin: 0;
  }
}
.epu-state {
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
.epu-verline {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
    font-weight: 600;
  }
}
.epu-scan-ok {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-primary);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-primary-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.epu-sum-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epu-sum-row {
  display: flex;
  align-items: baseline;
  gap: 10px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.epu-sum-label {
  flex: none;
  width: 96px;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
}
.epu-sum-items {
  flex: 1;
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.epu-checks {
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.epu-check {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
  cursor: pointer;

  input {
    flex: none;
    margin-top: 2px;
  }
}
.epu-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}
.epu-hashline {
  flex: 1 1 200px;
  min-width: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-family: monospace;
  overflow-wrap: anywhere;
}
.epu-foot-acts {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  margin-left: auto;
}
.epu-btn {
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
.epu-btn-primary {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary);
  color: var(--el-color-white);

  &:hover:not(:disabled) {
    background: var(--el-color-primary-light-3);
  }
}
@media (max-width: 640px) {
  .epu-mask {
    align-items: stretch;
    padding: 0;
  }
  .epu-dialog {
    width: 100%;
    max-height: 100vh;
    max-height: 100dvh;
    border: 0;
    border-radius: var(--dcs-radius-none);
  }
  .epu-close {
    width: 44px;
    height: 44px;
  }
  .epu-pick {
    min-height: 44px;
  }
  .epu-check {
    align-items: center;
    min-height: 44px;
  }
  .epu-check input {
    margin-top: 0;
  }
  .epu-btn {
    height: 44px;
    min-height: 44px;
    padding: 0 12px;
  }
  .epu-foot {
    flex-direction: column;
    align-items: stretch;
  }
  .epu-foot-acts {
    justify-content: stretch;
    margin-left: 0;
  }
  .epu-foot-acts .epu-btn {
    flex: 1 1 auto;
  }
}
</style>
