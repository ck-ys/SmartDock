<template>
  <div class="ep-page" aria-label="专家包" :data-can-manage="canManage ? 'true' : 'false'">
    <header class="ep-head">
      <div class="ep-ttl">
        <b>专家包</b>
        <span class="ep-cnt">已安装 {{ list.installedPackages.length }} 个</span>
        <span v-if="loading && loaded" class="ep-cnt" role="status">刷新中…</span>
      </div>
      <button v-if="canManage" type="button" class="ep-btn ep-btn-primary ep-import" :disabled="!loaded || loading" @click="openImport">导入 ZIP</button>
      <span v-else class="ep-tag ep-tag-mut" data-readonly>只读</span>
    </header>

    <div v-if="loading && !loaded" class="ep-state" role="status">正在读取专家包…</div>
    <div v-else-if="errorText" class="ep-state ep-error" role="alert">
      <b>专家包没读出来</b>
      <p>{{ errorText }}</p>
      <button type="button" class="ep-btn ep-retry" @click="reload">重试</button>
    </div>

    <template v-else>
      <p v-if="actionError" class="ep-notice ep-error" role="alert">{{ actionError }}</p>
      <p v-if="notice" class="ep-notice ep-notice-ok" role="status">{{ notice }}</p>

      <!-- F3a 内置通用技能卡：标题行右「查看全部 ›」（切到技能库页签）；4 张小卡显示中文名 + 技能标识 -->
      <section class="ep-builtin" aria-label="内置通用技能">
        <div class="ep-sec-head ep-builtin-head">
          <b>内置通用技能</b>
          <button type="button" class="ep-link ep-builtin-all" @click="emit('switch-to-skills')">查看全部 ›</button>
        </div>
        <p class="ep-builtin-desc">{{ builtinTotal }} 个 · 随应用升级 · 只读；可在技能库停用</p>
        <ul v-if="builtinPreview.length" class="ep-builtin-grid">
          <li v-for="s in builtinPreview" :key="s.skillId" class="ep-builtin-item">
            <span class="ep-builtin-top">
              <b :title="s.name">{{ s.name }}</b>
              <code class="ep-builtin-id" :title="s.skillId">{{ s.skillId }}</code>
            </span>
            <p :title="s.description">{{ s.description || '暂无说明' }}</p>
          </li>
        </ul>
      </section>

      <!-- F3b 推荐专家包：桌面 4 列 / 手机 2 列；12 卡等高（当前目录）、底行按钮底对齐；成员只读不显示安装 / 更新 -->
      <section ref="recommendedRef" class="ep-section" aria-label="推荐专家包">
        <div class="ep-sec-head">
          <b>推荐专家包</b>
          <span class="ep-cnt">{{ list.recommendedPackages.length }} 个</span>
        </div>
        <p v-if="!list.recommendedPackages.length" class="ep-state">暂无推荐专家包</p>
        <div v-else class="ep-grid">
          <article v-for="p in list.recommendedPackages" :key="p.packageId" class="ep-pkg" :data-package-id="p.packageId">
            <div class="ep-pkg-head">
              <span class="ep-pkg-ico" aria-hidden="true">
                <component :is="packIconComponent(p.packageId)" />
              </span>
              <button
                type="button"
                class="ep-pkg-name ep-pkg-name-btn"
                :title="p.name"
                @click="openDetail(p.packageId, 'detail')"
              >
                {{ p.name }}
              </button>
            </div>
            <p v-if="pkgSubText(p)" class="ep-pkg-sub">{{ pkgSubText(p) }}</p>
            <p class="ep-pkg-desc" :title="p.description">{{ p.description || '暂无说明' }}</p>
            <div class="ep-pkg-tags">
              <span v-if="p.certification" class="ep-tag ep-tag-cert">{{ packageCertificationLabel(p.certification) }}</span>
              <span v-if="p.cautious" class="ep-tag ep-tag-warn">审慎</span>
              <span v-if="p.version" class="ep-tag ep-tag-ver">{{ packageVersionTag(p.version) }}</span>
              <span class="ep-tag">{{ p.expertCount }} 位专家</span>
              <span class="ep-tag">{{ p.skillCount }} 个技能</span>
              <span class="ep-tag">{{ p.license || '许可未标注' }}</span>
            </div>
            <div class="ep-pkg-foot">
              <span class="ep-pkg-foot-note" :title="pkgFootNote(p)">{{ pkgFootNote(p) }}</span>
              <button
                v-if="canManage && !p.installed"
                type="button"
                class="ep-btn ep-btn-primary ep-install"
                :disabled="!!busyKey"
                @click="onInstall(p)"
              >
                {{ busyKey === `install:${p.packageId}` ? '安装中…' : '安装' }}
              </button>
              <button
                v-else-if="canManage && p.installed && p.hasUpdate === true"
                type="button"
                class="ep-btn ep-update"
                :disabled="!!busyKey"
                @click="openUpdate(p, 'update')"
              >
                更新
              </button>
            </div>
          </article>
        </div>
      </section>

      <!-- F3c 已安装专家包：浅底行卡；成员视角只保留「详情」 -->
      <section class="ep-section" aria-label="已安装专家包">
        <div class="ep-sec-head">
          <b>已安装专家包</b>
          <span class="ep-cnt">{{ list.installedPackages.length }} 个</span>
        </div>
        <div v-if="!list.installedPackages.length" class="ep-empty">
          <b>还没有安装专家包</b>
          <p>推荐专家包由管理员按需安装；也可以导入标准 ZIP 包。</p>
          <div v-if="canManage" class="ep-empty-acts">
            <button type="button" class="ep-btn ep-btn-primary" @click="openImport">导入 ZIP</button>
            <button type="button" class="ep-btn" @click="scrollToRecommended">查看推荐专家包</button>
          </div>
          <p v-else class="ep-muted">管理员安装后会出现在这里。</p>
        </div>
        <div v-else class="ep-inst-list">
          <article
            v-for="row in list.installedPackages"
            :key="row.packageId"
            class="ep-row ep-inst-row"
            :data-package-id="row.packageId"
          >
            <div class="ep-inst-main">
              <b class="ep-inst-name" :title="row.name">{{ row.name }}</b>
              <p class="ep-inst-meta">{{ installedMetaText(row) }}</p>
            </div>
            <div class="ep-inst-side">
              <span class="ep-tag" :class="installedBadge(row).cls">{{ installedBadge(row).text }}</span>
              <span class="ep-inst-ver">当前 {{ packageVersionTag(row.currentVersion) || '—' }}</span>
              <div class="ep-ops">
                <button type="button" class="ep-btn ep-detail" @click="openDetail(row.packageId, 'detail')">详情</button>
                <template v-if="canManage">
                  <button type="button" class="ep-btn ep-check-update" :disabled="!!busyKey" @click="openUpdate(row, 'check')">检查更新</button>
                  <button type="button" class="ep-btn ep-rollback" :disabled="!!busyKey" @click="openDetail(row.packageId, 'rollback')">回滚</button>
                </template>
              </div>
            </div>
          </article>
        </div>
      </section>
    </template>

    <!-- 审慎包安装前二次确认：免责声明 / 禁止项来自包元数据，知识库要求为统一文案，不写死具体领域 -->
    <div v-if="cautiousTarget" class="ep-mask" role="presentation" @click.self="cautiousBusy || (cautiousTarget = null)">
      <div class="ep-dialog" role="dialog" aria-modal="true" aria-label="确认安装审慎专家包">
        <b class="ep-dialog-ttl">确认安装「{{ cautiousTarget.name }}」？</b>
        <p class="ep-dialog-tx">这个专家包属于审慎内容：只做辅助参考，不能替代专业机构或持证人员的判断。安装后的专家先进入草稿，审核通过后才共享。</p>
        <div v-if="cautiousDisclaimer" class="ep-dialog-block">
          <b>免责声明</b>
          <p class="ep-dialog-tx">{{ cautiousDisclaimer }}</p>
        </div>
        <div v-if="cautiousProhibited.length" class="ep-dialog-block">
          <b>禁止项</b>
          <ul class="ep-dialog-list">
            <li v-for="(item, i) in cautiousProhibited" :key="`${i}:${item}`">{{ item }}</li>
          </ul>
        </div>
        <p class="ep-dialog-req">安装后需要绑定知识库，并选择「不回答并提示稍后重试」；安装完成后到「专家」页编辑对应专家，在「知识来源」里完成绑定。</p>
        <div class="ep-dialog-foot">
          <button type="button" class="ep-btn" :disabled="cautiousBusy" @click="cautiousTarget = null">取消</button>
          <button type="button" class="ep-btn ep-btn-primary ep-cautious-ok" :disabled="cautiousBusy" @click="confirmCautious">
            {{ cautiousBusy ? '正在安装…' : '确认安装' }}
          </button>
        </div>
      </div>
    </div>

    <PackageImportDialog v-if="importOpen" @close="importOpen = false" @imported="onImported" />
    <PackageDetailDialog
      v-if="detailId"
      :key="detailKey"
      :package-id="detailId"
      :intent="detailIntent"
      :can-manage="canManage"
      @close="closeDetail"
      @changed="reload"
    />
    <PackageUpdateDialog
      v-if="updateTarget"
      :key="updateTarget.key"
      :package-id="updateTarget.packageId"
      :package-name="updateTarget.name"
      :license="updateTarget.license"
      :mode="updateTarget.mode"
      :source-kind="updateTarget.sourceKind"
      @close="closeUpdate"
      @confirmed="onUpdateConfirmed"
    />
  </div>
</template>

<script setup lang="ts">
/**
 * 专家包面板（二期之三 WP4；拍板 Q1-1 / Q3-1 / Q4-1 / Q6-1 / Q8-1）。
 *
 * 入口：设置 › 技能 › 「专家包」页签（技能库 / 专家包两个页签），成员只读也能看到本页。
 * 结构：内置通用技能（只读，首屏 4 个 + 其余去技能库）→ 推荐专家包（桌面 4 列 / 手机 2 列，
 * 安装 / 更新）→ 已安装专家包（桌面表格 / 手机卡片；详情 / 检查更新 / 回滚）。
 * 权限：成员只读（canManage=false）不渲染安装 / 更新 / 回滚 / 导入按钮，只显示
 * 「只读」「由管理员安装」等文字提示；后端接口仍是唯一权威。
 * 状态：加载 / 读取失败（重试）/ 空（未安装）/ 扫描失败 / 更新可用 / 回滚确认 / 非法格式
 * （导入与更新 / 回滚确认分别在 PackageImportDialog / PackageUpdateDialog / PackageDetailDialog）。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import {
  formatPackageDate,
  installExpertPackage,
  listExpertPackages,
  packageCategoryLabel,
  packageCertificationLabel,
  packageErrorMessage,
  packageSourceKindLabel,
  packageUpdateStatusText,
  packageVersionTag
} from '@/api/smartdock/assistant/expertPackage';
import type {
  ExpertPackageListResult,
  ExpertPackageSourceKind,
  ImportConfirmResult,
  InstalledPackage,
  PackageSummary
} from '@/api/smartdock/assistant/expertPackage';
import { packIconComponent } from './packIcon';
import PackageImportDialog from './PackageImportDialog.vue';
import PackageDetailDialog from './PackageDetailDialog.vue';
import PackageUpdateDialog from './PackageUpdateDialog.vue';

const props = withDefaults(defineProps<{ canManage?: boolean }>(), { canManage: false });
const emit = defineEmits<{
  (e: 'switch-to-skills'): void;
  (e: 'count', value: number | null): void;
}>();

function emptyList(): ExpertPackageListResult {
  return { builtinSkills: { total: 0, items: [] }, recommendedPackages: [], installedPackages: [] };
}

const list = ref<ExpertPackageListResult>(emptyList());
const loading = ref(false);
const loaded = ref(false);
const errorText = ref('');
const actionError = ref('');
const notice = ref('');
const busyKey = ref('');

const importOpen = ref(false);
const cautiousTarget = ref<PackageSummary | null>(null);
const cautiousBusy = ref(false);
const cautiousDisclaimer = computed(() => (cautiousTarget.value?.disclaimer || '').trim());
const cautiousProhibited = computed(() => {
  const list = cautiousTarget.value?.prohibited;
  return Array.isArray(list) ? list.map((x) => String(x ?? '').trim()).filter(Boolean) : [];
});
const detailId = ref('');
const detailIntent = ref<'detail' | 'rollback'>('detail');
const detailKey = ref('');
const detailSeq = ref(0);
const updateTarget = ref<{
  key: string;
  packageId: string;
  name: string;
  mode: 'update' | 'check';
  sourceKind: ExpertPackageSourceKind;
  license: string;
} | null>(null);
const updateSeq = ref(0);

const recommendedRef = ref<HTMLElement | null>(null);

const builtinTotal = computed(() => list.value.builtinSkills.total || list.value.builtinSkills.items.length);
const builtinPreview = computed(() => list.value.builtinSkills.items.slice(0, 4));

/** 推荐包副标题：分类 · 状态（状态=已装 vX 或空；分类取 displayName 去掉「专家包」后的前半段，取不到留空） */
function pkgSubText(p: PackageSummary): string {
  const category = packageCategoryLabel(p.displayName || p.name);
  const state = p.installed ? `已装 ${packageVersionTag(p.installedVersion || p.currentVersion) || '—'}` : '';
  return [category, state].filter(Boolean).join(' · ');
}

/** 推荐包底行左：可更新 vX / 已装 vY / 由管理员安装（成员）/ 未安装（管理员） */
function pkgFootNote(p: PackageSummary): string {
  if (p.hasUpdate === true) {
    const next = packageVersionTag(p.version);
    if (!props.canManage) return next ? `管理员可更新 ${next}` : '管理员可更新';
    return next ? `可更新 ${next}` : '可更新';
  }
  if (p.installed) return `已装 ${packageVersionTag(p.installedVersion || p.currentVersion) || '—'}`;
  return props.canManage ? '未安装' : '由管理员安装';
}

/** 已安装行卡小字：来源 · N 位专家 · N 个技能 · 安装时间（优先用行里下发的数量，旧数据回落到推荐列表） */
function installedMetaText(row: InstalledPackage): string {
  const rec = list.value.recommendedPackages.find((p) => p.packageId === row.packageId);
  const expertCount = row.expertCount > 0 ? row.expertCount : rec?.expertCount;
  const skillCount = row.skillCount > 0 ? row.skillCount : rec?.skillCount;
  const parts: string[] = [packageSourceKindLabel(row.sourceKind)];
  if (expertCount !== undefined && expertCount > 0) parts.push(`${expertCount} 位专家`);
  if (skillCount !== undefined && skillCount > 0) parts.push(`${skillCount} 个技能`);
  const date = formatPackageDate(row.installedAt) || '—';
  return `${parts.join(' · ')} · 安装时间 ${date}`;
}

/** 已安装行卡状态徽标：本地已修改（琥珀）/ 可更新 vX（琥珀）/ 已是最新（灰） */
function installedBadge(row: InstalledPackage): { text: string; cls: string } {
  if (row.localModified) return { text: '本地已修改', cls: 'ep-tag-warn' };
  if (row.hasUpdate) return { text: packageUpdateStatusText(row), cls: 'ep-tag-warn' };
  return { text: '已是最新', cls: 'ep-tag-mut' };
}

let alive = true;
let seq = 0;

async function reload(): Promise<void> {
  const my = ++seq;
  if (!loaded.value) loading.value = true;
  try {
    const res = await listExpertPackages();
    if (!alive || my !== seq) return;
    list.value = res;
    loaded.value = true;
    errorText.value = '';
    emit('count', res.installedPackages.length);
  } catch (e) {
    if (!alive || my !== seq) return;
    errorText.value = packageErrorMessage(e, '专家包读取失败，请稍后重试');
    emit('count', null);
  } finally {
    if (alive && my === seq) loading.value = false;
  }
}

function openImport(): void {
  if (!props.canManage || loading.value) return;
  importOpen.value = true;
}

function onImported(result: ImportConfirmResult): void {
  // 先留在「导入完成」这一步给用户看结果；点「完成」后弹窗自己 emit close
  notice.value = `已导入为草稿：导入技能 ${result.importedSkills} 个 · 专家草稿 ${result.draftExperts} 位`;
  void reload();
}

async function onInstall(pkg: PackageSummary): Promise<void> {
  if (!props.canManage || busyKey.value) return;
  if (pkg.cautious) {
    cautiousTarget.value = pkg;
    return;
  }
  await runInstall(pkg);
}

async function runInstall(pkg: PackageSummary, opts?: { cautiousConfirmed?: boolean }): Promise<void> {
  actionError.value = '';
  notice.value = '';
  busyKey.value = `install:${pkg.packageId}`;
  try {
    const res =
      opts?.cautiousConfirmed === true
        ? await installExpertPackage(pkg.packageId, { cautiousConfirmed: true })
        : await installExpertPackage(pkg.packageId);
    notice.value = `已安装「${pkg.name}」：导入技能 ${res.importedSkills} 个 · 专家草稿 ${res.draftExperts} 位`;
    await reload();
  } catch (e) {
    actionError.value = packageErrorMessage(e, '安装失败，请稍后重试');
  } finally {
    busyKey.value = '';
  }
}

async function confirmCautious(): Promise<void> {
  const pkg = cautiousTarget.value;
  if (!pkg || cautiousBusy.value) return;
  cautiousBusy.value = true;
  cautiousTarget.value = null;
  try {
    await runInstall(pkg, { cautiousConfirmed: true });
  } finally {
    cautiousBusy.value = false;
  }
}

function openDetail(packageId: string, intent: 'detail' | 'rollback'): void {
  detailSeq.value += 1;
  detailId.value = packageId;
  detailIntent.value = intent;
  detailKey.value = `${packageId}:${intent}:${detailSeq.value}`;
}

function closeDetail(): void {
  detailId.value = '';
  detailIntent.value = 'detail';
}

function openUpdate(pkg: PackageSummary | InstalledPackage, mode: 'update' | 'check'): void {
  if (!props.canManage || busyKey.value) return;
  updateSeq.value += 1;
  updateTarget.value = {
    key: `${pkg.packageId}:${mode}:${updateSeq.value}`,
    packageId: pkg.packageId,
    name: pkg.name,
    mode,
    sourceKind: 'sourceKind' in pkg ? pkg.sourceKind : 'builtin',
    license: pkg.license || ''
  };
}

function closeUpdate(): void {
  updateTarget.value = null;
}

function onUpdateConfirmed(info?: { packageName?: string; fromVersion?: string; toVersion?: string }): void {
  const name = info?.packageName || updateTarget.value?.name || '';
  const from = packageVersionTag(info?.fromVersion);
  const to = packageVersionTag(info?.toVersion);
  const progress = to ? (from ? `（${from} → ${to}）` : `到 ${to}`) : '';
  notice.value = name ? `已更新专家包「${name}」${progress}` : `已更新专家包${progress}`;
  void reload();
}

function scrollToRecommended(): void {
  const el = recommendedRef.value;
  if (el && typeof el.scrollIntoView === 'function') {
    el.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }
}

onMounted(() => {
  void reload();
});

onBeforeUnmount(() => {
  alive = false;
  seq += 1;
});
</script>

<style scoped lang="scss">
.ep-page {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.ep-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}
.ep-ttl {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  min-width: 0;

  b {
    font-size: var(--dcs-font-md);
    font-weight: 600;
    color: var(--app-text);
  }
}
.ep-cnt {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.ep-muted {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ep-mini {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.ep-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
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
.ep-pkg-name-btn {
  padding: 0;
  border: 0;
  background: transparent;
  text-align: left;
  font-family: inherit;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
}
.ep-btn-primary {
  border-color: var(--el-color-primary);
  background: var(--el-color-primary);
  color: var(--el-color-white);

  &:hover:not(:disabled) {
    background: var(--el-color-primary-light-3);
  }
}
.ep-tag {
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
.ep-tag-ok {
  border-color: var(--app-rule);
  color: var(--app-text);
}
.ep-tag-warn {
  border-color: var(--el-color-warning);
  background: var(--el-color-warning-light-9);
  color: var(--app-text);
}
.ep-tag-mut {
  color: var(--app-muted);
}
.ep-tag-cert {
  border-color: var(--app-rule);
  color: var(--app-text);
}
.ep-tag-ver {
  font-variant-numeric: tabular-nums;
}
.ep-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--el-color-primary);
  font-size: var(--dcs-font-xs);
  font-family: inherit;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
}
.ep-state,
.ep-empty {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  margin: 0;
  padding: 12px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;

  p {
    margin: 0;
  }

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
  }
}
.ep-state.ep-error {
  border-color: var(--el-color-danger);
  background: var(--el-color-danger-light-9);
  color: var(--app-text);
}
.ep-notice {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.ep-notice.ep-error {
  border-color: var(--el-color-danger);
}
.ep-notice-ok {
  border-color: var(--el-color-success);
  background: var(--el-color-success-light-9);
}
.ep-builtin {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
}
.ep-sec-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
    font-weight: 600;
  }
}
.ep-builtin-head {
  justify-content: space-between;
  flex-wrap: nowrap;
}
.ep-builtin-all {
  flex: none;
  font-size: var(--dcs-font-xs);
}
.ep-builtin-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ep-builtin-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.ep-builtin-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 8px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);

  p {
    margin: 0;
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
.ep-builtin-top {
  display: flex;
  align-items: baseline;
  gap: 6px;
  min-width: 0;

  b {
    min-width: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    font-weight: 600;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
}
.ep-builtin-id {
  flex: none;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-family: monospace;
  white-space: nowrap;
}
.ep-section {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.ep-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  align-items: stretch;
  gap: 10px;
}
.ep-pkg {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-surface);
}
.ep-pkg-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.ep-pkg-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);

  :deep(svg) {
    width: 18px;
    height: 18px;
  }
}
.ep-pkg-name {
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ep-pkg-sub {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ep-pkg-desc {
  display: -webkit-box;
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow: hidden;
  overflow-wrap: anywhere;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
.ep-pkg-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  min-width: 0;
}
.ep-pkg-foot {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
  min-height: 28px;
  margin-top: auto;
}
.ep-pkg-foot-note {
  display: inline-flex;
  align-items: center;
  min-width: 0;
  min-height: 28px;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ep-empty-acts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.ep-inst-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.ep-inst-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.ep-inst-main {
  display: flex;
  flex-direction: column;
  gap: 2px;
  flex: 1 1 auto;
  min-width: 0;
}
.ep-inst-name {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ep-inst-meta {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ep-inst-side {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  flex: 0 1 auto;
  min-width: 0;
}
.ep-inst-ver {
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.ep-ops {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}
.ep-mask {
  position: fixed;
  inset: 0;
  z-index: 2100;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  background: color-mix(in srgb, var(--app-text) 28%, transparent);
}
.ep-dialog {
  display: flex;
  flex-direction: column;
  gap: 10px;
  width: min(440px, 100%);
  max-height: calc(100vh - 32px);
  overflow: auto;
  padding: 16px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);
  box-shadow: var(--el-box-shadow-light);
}
.ep-dialog-ttl {
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  overflow-wrap: anywhere;
}
.ep-dialog-tx {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.6;
  overflow-wrap: anywhere;
}
.ep-dialog-block {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    font-weight: 600;
  }
}
.ep-dialog-list {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin: 0;
  padding-left: 16px;
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ep-dialog-req {
  margin: 0;
  padding: 8px 10px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.ep-dialog-foot {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}
@media (max-width: 640px) {
  .ep-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ep-builtin-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ep-btn {
    height: 44px;
    min-height: 44px;
    padding: 0 12px;
  }
  .ep-link {
    display: inline-flex;
    align-items: center;
    min-width: 44px;
    min-height: 44px;
  }
  .ep-inst-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }
  .ep-inst-side {
    justify-content: flex-start;
  }
  .ep-ops {
    justify-content: flex-start;
  }
  .ep-dialog-foot .ep-btn {
    flex: 1 1 auto;
  }
}
</style>
