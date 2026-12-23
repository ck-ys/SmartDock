<template>
  <div class="epd-mask" role="presentation" @click.self="onMask">
    <div class="epd-dialog epd-detail" role="dialog" aria-modal="true" aria-label="专家包详情">
      <button v-if="!detail" type="button" class="epd-close epd-close-float" aria-label="关闭" @click="emit('close')">
        <IconSpan name="x" :size="14" />
      </button>

      <div v-if="loading && !detail" class="epd-state" role="status">正在读取专家包详情…</div>
      <div v-else-if="errorText && !detail" class="epd-state epd-error-box" role="alert">
        <b>{{ errorText }}</b>
        <button type="button" class="epd-btn epd-retry" @click="load">重试</button>
      </div>

      <template v-else-if="detail">
        <header class="epd-head">
          <div class="epd-head-tx">
            <h2 class="epd-title" :title="detail.name">{{ detail.name }}</h2>
            <p class="epd-desc">{{ detail.description || '暂无说明' }}</p>
          </div>
          <button type="button" class="epd-close" aria-label="关闭" :disabled="rollbackBusy" @click="emit('close')">
            <IconSpan name="x" :size="14" />
          </button>
        </header>

        <p v-if="errorText" class="epd-error-box" role="alert">
          {{ errorText }}
          <button type="button" class="epd-link epd-reload" @click="load">重试</button>
        </p>
        <p v-if="rollbackDone" class="epd-notice" role="status">{{ rollbackDone }}</p>

        <div class="epd-facts">
          <div class="epd-fact">
            <b>{{ packageSourceKindLabel(detail.sourceKind) }}</b>
            <span>来源</span>
          </div>
          <div class="epd-fact">
            <b>{{ packageVersionTag(detail.currentVersion) || '—' }}</b>
            <span>当前版本</span>
          </div>
          <div class="epd-fact">
            <b>{{ detail.license || '未标注' }}</b>
            <span>许可</span>
          </div>
        </div>

        <div class="epd-meta">
          <p class="epd-line">安装时间：{{ formatPackageDate(detail.installedAt) }}</p>
          <!-- 不展示「安装人」：后端只回用户 id（裸数字），板上详情弹窗也没有这一行 -->
          <p v-if="sourceRecord" class="epd-line" :title="sourceRecordFull">来源记录：<span class="epd-break">{{ sourceRecord }}</span></p>
          <p class="epd-line">内容指纹：<code class="epd-hash" :title="detail.contentHash">{{ shortFingerprint(detail.contentHash) }}</code></p>
        </div>

        <div v-if="detail.localModified" class="epd-local">
          <span class="epd-tag epd-tag-warn">本地已修改</span>
          <span class="epd-local-tx">
            {{ localModifiedSkillNames.length ? `本地修改过的技能：${localModifiedSkillNames.join('、')}` : '本地内容已被修改' }}（更新时旧内容保留在旧版本快照里，需要时可回滚取回）
          </span>
        </div>

        <section class="epd-content" aria-label="内容清单">
          <h3 class="epd-subttl">内容清单 <span class="epd-cnt">{{ (detail.skills?.length ?? 0) + (detail.experts?.length ?? 0) }}</span></h3>
          <p v-if="!(detail.skills?.length || detail.experts?.length)" class="epd-state">这个包里没有技能或专家清单。</p>
          <template v-else>
            <div v-if="detail.skills?.length" class="epd-content-group">
              <p class="epd-content-label">技能</p>
              <ul class="epd-content-list">
                <li v-for="s in detail.skills" :key="s.skillId" class="epd-content-skill">
                  <span class="epd-content-name">{{ s.displayName || s.skillId }}</span>
                  <span
                    v-if="s.builtin === true"
                    class="epd-tag epd-tag-builtin"
                    :title="BUILTIN_SKILL_HINT"
                  >应用内置</span>
                </li>
              </ul>
            </div>
            <div v-if="detail.experts?.length" class="epd-content-group">
              <p class="epd-content-label">专家</p>
              <ul class="epd-content-list">
                <li v-for="e in detail.experts" :key="e.slug || e.name" class="epd-content-expert">
                  <span class="epd-content-name">{{ e.name }}</span>
                </li>
              </ul>
            </div>
          </template>
        </section>

        <section ref="versionsRef" class="epd-versions" aria-label="版本快照">
          <h3 class="epd-subttl">版本快照 <span class="epd-cnt">{{ detail.versions.length }}</span></h3>
          <p v-if="!detail.versions.length" class="epd-state">还没有版本快照。</p>
          <ul v-else class="epd-ver-list">
            <li v-for="v in detail.versions" :key="`${v.version}:${v.contentHash}`" class="epd-ver-row" :data-version="v.version">
              <div class="epd-ver-card">
                <div class="epd-ver-main">
                  <b class="epd-ver-no">{{ packageVersionTag(v.version) || '—' }}</b>
                  <template v-if="v.current"><span class="epd-ver-dot" aria-hidden="true">·</span><span class="epd-ver-cur">当前版本</span></template>
                  <span class="epd-ver-dot" aria-hidden="true">·</span>
                  <span class="epd-mini">{{ formatPackageDate(v.createdAt) || '—' }}</span>
                  <template v-if="v.findingCount > 0">
                    <span class="epd-ver-dot" aria-hidden="true">·</span>
                    <span class="epd-mini">{{ v.findingCount }} 条扫描提示</span>
                  </template>
                  <span v-if="v.localModified" class="epd-tag epd-tag-warn">本地已修改</span>
                </div>
                <button
                  v-if="canManage && !v.current"
                  type="button"
                  class="epd-btn epd-rollback-btn"
                  :disabled="rollbackBusy"
                  @click="askRollback(v)"
                >
                  回滚到此版本
                </button>
              </div>
              <p v-if="v.note" class="epd-ver-note">{{ v.note }}</p>
            </li>
          </ul>
          <p v-if="canManage && detail.versions.length" class="epd-tip">回滚前会先给当前版本存一份快照；已发布专家保持线上快照，回滚后需重新审核才生效。</p>
        </section>

        <!-- 回滚确认：独立小弹窗（不加通知管理员勾选） -->
        <div v-if="rollbackTarget" class="epd-rb-mask" role="presentation" @click.self="cancelRollback">
          <div class="epd-rb-dialog" role="dialog" aria-modal="true" aria-label="回滚专家包">
            <header class="epd-rb-head">
              <h3 class="epd-rb-ttl">回滚专家包</h3>
              <p class="epd-rb-sub">{{ detail.name }} · {{ packageVersionTag(detail.currentVersion) || '—' }} → {{ packageVersionTag(rollbackTarget.version) || '—' }}</p>
            </header>
            <p class="epd-rb-notice">
              回滚到 {{ packageVersionTag(rollbackTarget.version) || '—' }}？当前 {{ packageVersionTag(detail.currentVersion) || '—' }} 会先保存为快照；已发布专家保持当前线上快照，回滚后的专家需要重新审核。
            </p>
            <p v-if="rollbackError" class="epd-error-box" role="alert">{{ rollbackError }}</p>
            <div class="epd-rb-cards">
              <div class="epd-rb-card">
                <span class="epd-rb-role">当前</span>
                <b class="epd-rb-ver">{{ packageVersionTag(currentVersionInfo.version) || '—' }}</b>
                <span class="epd-rb-meta">{{ formatPackageDate(currentVersionInfo.createdAt) || '—' }}</span>
                <code class="epd-rb-hash">{{ shortFingerprint(currentVersionInfo.contentHash) }}</code>
              </div>
              <div class="epd-rb-card">
                <span class="epd-rb-role">将恢复</span>
                <b class="epd-rb-ver">{{ packageVersionTag(rollbackTarget.version) || '—' }}</b>
                <span class="epd-rb-meta">{{ formatPackageDate(rollbackTarget.createdAt) || '—' }}</span>
                <code class="epd-rb-hash">{{ shortFingerprint(rollbackTarget.contentHash) }}</code>
              </div>
            </div>
            <div class="epd-rb-foot">
              <p class="epd-rb-hint">回滚不重新下载，直接切回旧快照</p>
              <div class="epd-rb-acts">
                <button type="button" class="epd-btn epd-rollback-cancel" :disabled="rollbackBusy" @click="cancelRollback">取消</button>
                <button type="button" class="epd-btn epd-btn-danger epd-rollback-confirm" :disabled="rollbackBusy" @click="doRollback">
                  {{ rollbackBusy ? '正在回滚…' : '备份当前并回滚' }}
                </button>
              </div>
            </div>
          </div>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 专家包详情（二期之三 WP4；Q4-1）。
 *
 * 展示来源 / 当前版本 / 版本快照列表 / 内容指纹 / 本地修改标记；管理员可对历史版本发起回滚。
 * 权限：成员只读（canManage=false）只看出处与版本，不显示「回滚到此版本」；
 * 回滚必须二次确认，确认后调 rollbackExpertPackage（先快照当前版本，再恢复目标，后端审计）。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import {
  formatPackageDate,
  getExpertPackageDetail,
  packageErrorMessage,
  packageSourceKindLabel,
  packageVersionTag,
  rollbackExpertPackage,
  shortFingerprint
} from '@/api/smartdock/assistant/expertPackage';
import type { ExpertPackageDetail, VersionSummary } from '@/api/smartdock/assistant/expertPackage';

/** F1b：与应用内置技能同名的技能只沿用内置版本，包里这份不写入技能库 */
const BUILTIN_SKILL_HINT = '与应用内置技能同名，沿用应用内置版本，包里这份不写入技能库';

const props = withDefaults(
  defineProps<{
    packageId: string;
    intent?: 'detail' | 'rollback';
    canManage?: boolean;
  }>(),
  { intent: 'detail', canManage: false }
);

const emit = defineEmits<{
  (e: 'close'): void;
  (e: 'changed'): void;
}>();

const detail = ref<ExpertPackageDetail | null>(null);
const loading = ref(false);
const errorText = ref('');
const rollbackTarget = ref<VersionSummary | null>(null);
const rollbackBusy = ref(false);
const rollbackError = ref('');
const rollbackDone = ref('');
const versionsRef = ref<HTMLElement | null>(null);

/** 来源记录长串只显示前 12 位（完整值放 title） */
const briefSourcePart = (s: string): string => (s.length > 12 ? shortFingerprint(s) : s);
const sourceRecordFull = computed(() => {
  const d = detail.value;
  if (!d) return '';
  return [d.sourceRef, d.sourceUrl].filter((x) => x.trim() !== '').join(' · ');
});
const sourceRecord = computed(() => {
  const d = detail.value;
  if (!d) return '';
  return [d.sourceRef, d.sourceUrl]
    .filter((x) => x.trim() !== '')
    .map((x) => briefSourcePart(x.trim()))
    .join(' · ');
});

/** 本地修改过的技能：用内容清单里的中文技能名展示，查不到才回退内部标识 */
const localModifiedSkillNames = computed<string[]>(() => {
  const d = detail.value;
  if (!d) return [];
  const nameById = new Map((d.skills ?? []).map((s) => [s.skillId, s.displayName || s.skillId]));
  return (d.localModifiedSkills ?? []).map((id) => nameById.get(id) || id);
});

/** 回滚弹窗「当前」版本卡信息：优先版本快照里的当前行，缺省用详情当前版本兜底 */
const currentVersionInfo = computed<{ version: string; contentHash: string; createdAt: string }>(() => {
  const d = detail.value;
  if (!d) return { version: '', contentHash: '', createdAt: '' };
  const cur = Array.isArray(d.versions) ? d.versions.find((v) => v.current) : undefined;
  if (cur) return { version: cur.version, contentHash: cur.contentHash, createdAt: cur.createdAt };
  return { version: d.currentVersion, contentHash: d.contentHash, createdAt: d.installedAt };
});

let alive = true;
let seq = 0;
let pendingScrollToVersions = props.intent === 'rollback';

async function load(): Promise<void> {
  const my = ++seq;
  if (!detail.value) loading.value = true;
  errorText.value = '';
  try {
    const res = await getExpertPackageDetail(props.packageId);
    if (!alive || my !== seq) return;
    detail.value = res;
    if (pendingScrollToVersions) {
      pendingScrollToVersions = false;
      await nextTick();
      const el = versionsRef.value;
      if (el && typeof el.scrollIntoView === 'function') el.scrollIntoView({ block: 'start' });
    }
  } catch (e) {
    if (!alive || my !== seq) return;
    errorText.value = packageErrorMessage(e, '专家包详情没读出来，请稍后重试');
  } finally {
    if (alive && my === seq) loading.value = false;
  }
}

function askRollback(v: VersionSummary): void {
  if (!props.canManage || rollbackBusy.value) return;
  rollbackError.value = '';
  rollbackTarget.value = v;
}

function cancelRollback(): void {
  if (rollbackBusy.value) return;
  rollbackTarget.value = null;
  rollbackError.value = '';
}

async function doRollback(): Promise<void> {
  const d = detail.value;
  const target = rollbackTarget.value;
  if (!d || !target || rollbackBusy.value) return;
  rollbackError.value = '';
  rollbackBusy.value = true;
  try {
    const res = await rollbackExpertPackage({ packageId: d.packageId, version: target.version, contentHash: target.contentHash || undefined, confirmed: true });
    rollbackTarget.value = null;
    rollbackDone.value = res?.upToDate
      ? `当前已是 ${packageVersionTag(target.version)}（未改动）`
      : `已回滚到 ${packageVersionTag(target.version)}`;
    emit('changed');
    await load();
  } catch (e) {
    rollbackError.value = packageErrorMessage(e, '回滚失败，请稍后重试');
  } finally {
    rollbackBusy.value = false;
  }
}

function onMask(): void {
  if (!rollbackBusy.value && !rollbackTarget.value) emit('close');
}

function onKeydown(e: KeyboardEvent): void {
  if (e.key !== 'Escape' || rollbackBusy.value) return;
  if (rollbackTarget.value) cancelRollback();
  else emit('close');
}

onMounted(() => {
  document.addEventListener('keydown', onKeydown);
  void load();
});

onBeforeUnmount(() => {
  alive = false;
  seq += 1;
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
.epd-dialog {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: min(600px, 100%);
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
.epd-close {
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
.epd-close-float {
  position: absolute;
  top: 12px;
  right: 12px;
  z-index: 1;
}
.epd-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
}
.epd-head-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.epd-title {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-md);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.epd-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-state {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 12px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
  }
}
.epd-error-box {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-danger-light-9);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-notice {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-facts {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
}
.epd-fact {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
    font-weight: 600;
    overflow-wrap: anywhere;
  }

  span {
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
  }
}
.epd-meta {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.epd-line {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-break {
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.epd-hash {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-family: monospace;
  overflow-wrap: anywhere;
  word-break: break-all;
}
.epd-local {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 6px;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  min-width: 0;
}
.epd-local-tx {
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-versions {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.epd-subttl {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.epd-cnt {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-weight: 400;
}
.epd-ver-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epd-ver-row {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.epd-ver-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}
.epd-ver-main {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.epd-ver-no {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.epd-ver-cur {
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.epd-ver-dot {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
}
.epd-ver-sub {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
}
.epd-ver-note {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-mini {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.epd-tag {
  display: inline-flex;
  align-items: center;
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
  white-space: nowrap;
}
.epd-tag-ok {
  color: var(--app-text);
  border-color: var(--app-rule);
}
.epd-tag-warn {
  border-color: var(--el-color-warning);
  background: var(--el-color-warning-light-9);
  color: var(--app-text);
}
.epd-tag-builtin {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary-light-9);
  color: var(--app-text);
}
.epd-content {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.epd-content-group {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.epd-content-label {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.epd-content-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epd-content-skill,
.epd-content-expert {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
}
.epd-content-name {
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-tip {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.epd-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  height: 28px;
  padding: 0 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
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
.epd-btn-danger {
  border-color: var(--el-color-danger);
  color: var(--el-color-danger);
}
.epd-link {
  margin-left: 6px;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font-size: var(--dcs-font-xs);
  font-family: inherit;
  cursor: pointer;
}
/* 回滚确认：独立小弹窗（盖在详情之上） */
.epd-rb-mask {
  position: fixed;
  inset: 0;
  z-index: 2200;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: color-mix(in srgb, var(--app-text) 28%, transparent);
}
.epd-rb-dialog {
  display: flex;
  flex-direction: column;
  gap: 10px;
  box-sizing: border-box;
  width: min(560px, 100%);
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
.epd-rb-head {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}
.epd-rb-ttl {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
}
.epd-rb-sub {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.epd-rb-notice {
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
.epd-rb-cards {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.epd-rb-card {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.epd-rb-role {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.epd-rb-ver {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.epd-rb-meta {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.epd-rb-hash {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-family: monospace;
  overflow-wrap: anywhere;
  word-break: break-all;
}
.epd-rb-foot {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.epd-rb-hint {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  overflow-wrap: anywhere;
}
.epd-rb-acts {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}
@media (max-width: 640px) {
  .epd-mask {
    align-items: flex-end;
    padding: 0;
  }
  .epd-dialog {
    width: 100%;
    max-height: 92vh;
    border-radius: var(--dcs-radius-lg);
  }
  .epd-close {
    width: 44px;
    height: 44px;
  }
  .epd-btn {
    height: 44px;
    min-height: 44px;
    padding: 0 12px;
  }
  .epd-link {
    display: inline-flex;
    align-items: center;
    min-width: 44px;
    min-height: 44px;
    margin-left: 0;
  }
  .epd-ver-card {
    flex-direction: column;
    align-items: flex-start;
  }
  .epd-rb-mask {
    align-items: flex-end;
    padding: 12px 0;
  }
  .epd-rb-dialog {
    width: 100%;
    max-height: calc(100vh - 24px);
  }
  .epd-rb-cards {
    grid-template-columns: minmax(0, 1fr);
  }
  .epd-rb-acts .epd-btn {
    flex: 1 1 auto;
  }
}
</style>
