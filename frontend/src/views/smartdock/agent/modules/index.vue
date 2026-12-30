<template>
  <div v-if="allowed" class="mod-ws">
    <main class="mod-main">
      <div class="mod-head">
        <div class="mod-head-txt">
          <h1>业务模块</h1>
          <p>{{ subtitle }}</p>
        </div>
        <div class="mod-head-actions">
          <el-dropdown v-if="!showRestoreBar && canEdit" trigger="click" @command="onPresetCommand">
            <button class="mod-btn" type="button">套用推荐组合 <IconSpan name="chevron-down" :size="12" /></button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="MINIMAL">最小可用（画像 + 任务）</el-dropdown-item>
                <el-dropdown-item command="CLOSE_ALL">全部关闭（五个都关）</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <!-- 只有能开关的人才看得到这枚按钮；成员留着一行灰按钮没有意义（2026-12-14 读图审查） -->
          <button v-if="canEdit" class="mod-btn" type="button" :disabled="enabledCount === 0" @click="onCloseAll">
            <IconSpan name="check" :size="13" /> 关闭全部业务
          </button>
          <button v-if="marketExists" class="mod-btn dark" type="button" @click="goMarket"><IconSpan name="plug" :size="13" /> 去扩展市场</button>
        </div>
      </div>

      <!-- 0/5 且有关闭前组合：常驻恢复条（不弹窗、不自动开） -->
      <div v-if="showRestoreBar" class="mod-restore">
        <div class="mod-restore-txt">
          <b>你关掉了全部业务</b>
          <span>上次开启 {{ restoreCount }} 个</span>
        </div>
        <div v-if="canEdit" class="mod-restore-acts">
          <el-dropdown trigger="click" @command="onPresetCommand">
            <button class="mod-btn" type="button">套用推荐组合 <IconSpan name="chevron-down" :size="12" /></button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="MINIMAL">最小可用（画像 + 任务）</el-dropdown-item>
                <el-dropdown-item command="CLOSE_ALL" :disabled="enabledCount === 0">全部关闭（五个都关）</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
          <button class="mod-btn dark" type="button" @click="onRestore">恢复上次组合（{{ restoreCount }} 个）</button>
        </div>
      </div>

      <div class="mod-banner">
        <IconSpan name="info" :size="14" />
        <span>
          开关即时生效，不需要重启。关闭模块不删表、不删授权；画像保留期清理在关闭期间暂停，重开后按保留期继续（到期历史会被清理）。
          <!-- 后半句是给能开关的人看的操作提示（企业后台用户管理页上没有「关闭全部业务」按钮，2026-12-14 真机目检） -->
          <template v-if="canEdit">{{ MODULE_DEFAULT_DESC }}；想一次关完，点「关闭全部业务」，系统会按依赖顺序关、不留下起不来的组合。</template>
        </span>
      </div>

      <div v-if="moduleStore.loading && !moduleStore.loaded" class="mod-skeleton-wrap" aria-label="正在读取业务模块">
        <div v-for="i in 5" :key="i" class="mod-skeleton" />
      </div>

      <div v-else-if="moduleStore.error" class="mod-state">
        <b>业务模块没读出来</b>
        <p>刷新页面再试；还是空的话找管理员看服务日志。</p>
        <button class="mod-btn" type="button" @click="reload">重试</button>
      </div>

      <div v-else-if="modules.length === 0" class="mod-state">
        <b>业务模块列表是空的</b>
        <p>这里应该固定有五个模块。刷新一下；还是空的话找管理员。</p>
        <button class="mod-btn" type="button" @click="reload">重试</button>
      </div>

      <template v-else>
        <div class="mod-table" role="table" aria-label="业务模块">
          <div class="mod-thead" role="row">
            <span role="columnheader">模块</span>
            <span role="columnheader">能力</span>
            <span role="columnheader">状态</span>
            <span role="columnheader">说明</span>
          </div>

          <div
            v-for="m in modules"
            :key="m.moduleKey"
            class="mod-row"
            role="row"
            tabindex="0"
            @click="openDetail(m)"
            @keydown.enter.self="openDetail(m)"
          >
            <div class="mod-cell mod-cell-main" role="cell">
              <span class="mod-ico"><IconSpan :name="metaOf(m)?.icon || 'layers'" :size="15" /></span>
              <div class="mod-name">
                <div class="mod-name-line">
                  <b>{{ metaOf(m)?.label || m.label }}</b>
                  <span class="mod-badge" :class="badgeClass(m)">{{ badgeOf(m) }}</span>
                  <span v-for="extra in extraBadgesOf(m)" :key="extra.text" class="mod-badge" :class="extra.tone" :title="extra.title">{{
                    extra.text
                  }}</span>
                </div>
                <small>{{ subtitleOf(m) }}</small>
              </div>
            </div>

            <div class="mod-cell mod-ability" role="cell">{{ abilityOf(m) }}</div>

            <div class="mod-cell mod-state-cell" role="cell" @click.stop>
              <template v-if="canEdit">
                <el-switch
                  :model-value="m.enabled"
                  :loading="busyKey === m.moduleKey"
                  :disabled="busyKey === m.moduleKey"
                  @change="(v: string | number | boolean) => onToggle(m, Boolean(v))"
                />
              </template>
              <template v-else>
                <!-- 成员只读：只有没开启的模块才需要「申请」。开着的模块状态已经写在模块名旁的徽章上，
                     这里不再重复一遍（2026-12-14 读图审查：同一行两个「已开启」、五个全开时还挂着「申请」按钮） -->
                <button v-if="!m.enabled" class="mod-btn small" type="button" @click="copyRequest(m)">复制申请话术</button>
                <span v-else class="mod-dash" aria-hidden="true">—</span>
              </template>
            </div>

            <div class="mod-cell mod-desc" role="cell">
              <span>{{ descOf(m) }}</span>
              <!-- 已关闭的模块这里留空：状态已在模块名旁的徽章上；文件安全的徽章是「管理页关 · 审查开」，
                   再补一句「已关闭」反而自相矛盾（2026-12-14 真机目检） -->
              <button v-if="canUse(m)" class="mod-btn primary small" type="button" @click.stop="goUse(m)">去使用</button>
            </div>
          </div>
        </div>

        <p class="mod-note">
          <IconSpan name="info" :size="14" />
          <span>
            硬依赖只有两条：任务中心 → 画像；文件安全 → 风控。打开被依赖的模块时，系统会先提示并一次补齐，不会让你点出一个起不来的组合。风控 →
            画像、文件安全 → 任务、计费 → 任务、画像 → 任务只是可选集成，缺了只降级，不阻止开启。
          </span>
        </p>
        <p v-if="!canEdit" class="mod-note">
          <IconSpan name="info" :size="14" />
          <span> 成员视角：{{ catalog?.editHint || '开关只读，由管理员开启' }}。v1 不做审批流：想用哪个没开的模块，点那一行的「复制申请话术」发给管理员即可。 </span>
        </p>

        <section v-if="canAudit" class="mod-audit">
          <button class="mod-audit-toggle" type="button" :aria-expanded="auditOpen" @click="toggleAudit">
            <IconSpan :name="auditOpen ? 'chevron-up' : 'chevron-down'" :size="12" />
            <span>开关记录</span>
          </button>
          <div v-if="auditOpen" class="mod-audit-body">
            <p v-if="auditLoading" class="mod-audit-hint">正在读取开关记录…</p>
            <p v-else-if="auditError" class="mod-audit-hint">
              开关记录没读出来。<button class="mod-link" type="button" @click="loadAudit(1)">重试</button>
            </p>
            <p v-else-if="auditRows.length === 0" class="mod-audit-hint">还没有开关记录。</p>
            <template v-else>
              <table class="mod-audit-table">
                <thead>
                  <tr>
                    <th>时间</th>
                    <th>模块</th>
                    <th>动作</th>
                    <th>原因</th>
                    <th>操作人</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="row in auditRows" :key="row.id">
                    <td data-label="时间">{{ row.createdAt || '—' }}</td>
                    <td data-label="模块">{{ auditModuleLabel(row) }}</td>
                    <td data-label="动作">{{ auditAction(row) }}</td>
                    <td data-label="原因">{{ row.reason || '—' }}</td>
                    <td data-label="操作人">{{ row.actorName || row.actorUserId || '—' }}</td>
                  </tr>
                </tbody>
              </table>
              <Pagination
                v-model:page="auditPage"
                v-model:limit="auditSize"
                :total="auditTotal"
                :page-sizes="[10, 20, 50]"
                layout="total, sizes, prev, pager, next"
                @pagination="onAuditPage"
              />
            </template>
          </div>
        </section>
      </template>
    </main>

    <ModuleDetailDrawer
      :model-value="drawerVisible"
      :module="drawerModule"
      :can-edit="canEdit"
      :edit-hint="catalog?.editHint || ''"
      :modules="modules"
      @update:model-value="(v: boolean) => (drawerVisible = v)"
      @open="onDrawerOpen"
      @close="onDrawerClose"
      @copy-request="onDrawerCopy"
    />

    <ReasonDialog
      :model-value="reasonState.visible"
      :open="reasonState.open"
      :label="reasonState.label"
      @confirm="onReasonConfirm"
      @update:model-value="
        (v: boolean) => {
          if (!v) settleReason(null);
        }
      "
    />

    <el-dialog
      :model-value="confirmState.visible"
      :title="confirmState.title"
      width="min(520px, 94vw)"
      :close-on-click-modal="false"
      append-to-body
      @update:model-value="
        (v: boolean) => {
          if (!v) settleConfirm(false);
        }
      "
    >
      <div class="mod-confirm">
        <div v-for="(item, index) in confirmState.items" :key="item.key" class="mod-confirm-row" :class="{ muted: item.muted }">
          <span class="mod-confirm-num">{{ item.muted ? '—' : index + 1 }}</span>
          <b class="mod-confirm-name">{{ item.label }}</b>
          <span v-if="item.note" class="mod-confirm-tag">{{ item.note }}</span>
        </div>
        <p v-if="confirmState.message" class="mod-confirm-msg">{{ confirmState.message }}</p>
      </div>
      <template #footer>
        <div class="mod-confirm-foot">
          <button class="mod-btn" type="button" @click="settleConfirm(false)">取消</button>
          <button class="mod-btn dark" type="button" @click="settleConfirm(true)">{{ confirmState.confirmText }}</button>
        </div>
      </template>
    </el-dialog>
  </div>
  <div v-else class="mod-blocked" aria-hidden="true" />
</template>

<script setup lang="ts">
/**
 * 业务模块目录页（工单 F1 §3.1 / §3.2）：渲染在工作台主区槽内（与 automation 同宿主）。
 * 五行 = 图标 + 名称 + 状态徽标 + 副标题 / 能力 / 开关或只读徽标 / 说明 + 去使用；
 * 点行开详情抽屉；开关全部走「原因框 + 连带确认」，成功把结果交给 useModuleStore.applyResult。
 * 路由注册 / 左栏计数 / 标签页刷新由主审接监听器，本页不碰壳层。
 */
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import Pagination from '@/components/Pagination/index.vue';
import { copyText } from '@/components/ModuleDisabledState/copyText';
import { useUserStore } from '@/store/modules/user';
import { usePermissionStore } from '@/store/modules/permission';
import { useModuleStore } from '@/store/modules/module';
import {
  applyModulePreset,
  listModuleAudit,
  restoreLastModules,
  switchModule,
  type ModuleAuditRow,
  type ModuleSwitchPayload,
  type ModuleSwitchResult,
  type ModuleVo
} from '@/api/smartdock/module';
import { moduleMetaOf, requestText, subtitleFor, type ModuleMeta } from '@/api/smartdock/module/moduleMeta';
import {
  MODULE_DEFAULT_DESC,
  buildCascadeCloseDialog,
  buildCascadeOpenDialog,
  buildCloseAllDialog,
  buildMinimalDialog,
  buildRestoreDialog,
  canGoUseModule,
  canViewAudit,
  extraBadges,
  statusBadge,
  type ModuleDialog,
  type ModuleDialogItem,
  type ModuleExtraBadge
} from './moduleActions';
import ModuleDetailDrawer from './ModuleDetailDrawer.vue';
import ReasonDialog from './ReasonDialog.vue';

const router = useRouter();
const userStore = useUserStore();
const moduleStore = useModuleStore();
const permissionStore = usePermissionStore();

const allowed = computed(() => {
  const perms: string[] = userStore.permissions || [];
  return perms.includes('*:*:*') || perms.includes('agentws:workspace:use');
});

const modules = computed(() => moduleStore.modules);
const catalog = computed(() => moduleStore.catalog);
const canEdit = computed(() => moduleStore.catalog?.canEdit === true);
// 开关记录：后端同时查「能改开关」和「带权限点」，只占一头点开也是 403，所以入口按两个条件一起收
const canAudit = computed(() => canViewAudit(catalog.value));
const enabledCount = computed(() => moduleStore.enabledCount);
const restorePoint = computed(() => moduleStore.restorePoint);
const showRestoreBar = computed(() => moduleStore.isAllClosed && !!restorePoint.value);
const restoreCount = computed(() => restorePoint.value?.modules?.length ?? 0);
const subtitle = computed(() => `${modules.value.length || 5} 个业务模块；打开后菜单立即出现，关闭后立即隐藏。`);
// 扩展市场页在后续批次才做：路由没注册就不渲染按钮（本仓有 404 兜底，不能用 resolve().matched 判）
const marketExists = ref(false);

const busyKey = ref<string>('');

function metaOf(module: ModuleVo | null): ModuleMeta | null {
  return moduleMetaOf(module?.moduleKey);
}
function subtitleOf(module: ModuleVo): string {
  const meta = metaOf(module);
  return meta ? subtitleFor(meta, module.enabled) : '';
}
function abilityOf(module: ModuleVo): string {
  const meta = metaOf(module);
  return meta ? `工具 ${meta.tools} · 页面 ${meta.pages}` : '';
}
function descOf(module: ModuleVo): string {
  return metaOf(module)?.closeDesc ?? '';
}
function badgeOf(module: ModuleVo): string {
  return statusBadge(module);
}
function badgeClass(module: ModuleVo): string {
  if (module.enabled) return 'on';
  return module.moduleKey === 'file_security' ? 'warn' : 'off';
}
/** 状态徽标旁的「降级」「部署级熔断」：开着但缺可选集成 / 运维停了某项时才出现。
 *  第二个参数要的是「带 modules 的对象」——目录对象（catalog）里没有 modules，传错了会把开着的模块全标成「降级」 */
function extraBadgesOf(module: ModuleVo): ModuleExtraBadge[] {
  return extraBadges(module, { modules: modules.value });
}

/* ---------- 通用确认框（五个弹框共用一套壳） ---------- */
interface ConfirmState {
  visible: boolean;
  title: string;
  message: string;
  items: ModuleDialogItem[];
  confirmText: string;
  resolve: ((ok: boolean) => void) | null;
}

const confirmState = reactive<ConfirmState>({
  visible: false,
  title: '',
  message: '',
  items: [],
  confirmText: '确定',
  resolve: null
});

function askConfirm(dialog: ModuleDialog): Promise<boolean> {
  confirmState.title = dialog.title;
  confirmState.message = dialog.message;
  confirmState.items = dialog.items;
  confirmState.confirmText = dialog.confirmText;
  confirmState.visible = true;
  return new Promise<boolean>((resolve) => {
    confirmState.resolve = resolve;
  });
}

function settleConfirm(ok: boolean) {
  confirmState.visible = false;
  const resolve = confirmState.resolve;
  confirmState.resolve = null;
  resolve?.(ok);
}

/* ---------- 原因框 ---------- */
const reasonState = reactive({
  visible: false,
  open: true,
  label: '',
  resolve: null as ((value: string | null) => void) | null
});

function askReason(open: boolean, label: string): Promise<string | null> {
  reasonState.open = open;
  reasonState.label = label;
  reasonState.visible = true;
  return new Promise<string | null>((resolve) => {
    reasonState.resolve = resolve;
  });
}

function settleReason(value: string | null) {
  reasonState.visible = false;
  const resolve = reasonState.resolve;
  reasonState.resolve = null;
  resolve?.(value);
}

function onReasonConfirm(reason: string) {
  settleReason(reason);
}

/* ---------- 开关动作 ---------- */
/** 开关没成功：本地目录可能已经和库里对不上（别的窗口刚改过、依赖关系变了），重新拉一次再让用户操作 */
function resync() {
  void moduleStore.fetch(true);
}

async function callSwitch(payload: ModuleSwitchPayload): Promise<ModuleSwitchResult | null> {
  busyKey.value = payload.moduleKey;
  try {
    const res = await switchModule(payload);
    return (res as unknown as { data?: ModuleSwitchResult })?.data ?? null;
  } catch {
    // 错误 toast 由 request 拦截器统一弹
    resync();
    return null;
  } finally {
    busyKey.value = '';
  }
}

function consumeResult(result: ModuleSwitchResult | null, text: (r: ModuleSwitchResult) => string): boolean {
  if (!result) return false;
  moduleStore.applyResult(result);
  ElMessage.success(text(result));
  return true;
}

async function doOpen(target: ModuleVo, cascade: boolean, reason: string) {
  const payload: ModuleSwitchPayload = { moduleKey: target.moduleKey, status: '0', reason };
  if (cascade) payload.cascade = true;
  const meta = metaOf(target);
  const result = await callSwitch(payload);
  consumeResult(result, (r) => {
    const changed = r.changed?.length ?? 0;
    if (cascade && changed > 1) return `已开启 ${changed} 个模块`;
    return `已开启${meta?.label || target.label}`;
  });
}

async function doClose(target: ModuleVo, cascade: boolean, reason: string) {
  const payload: ModuleSwitchPayload = { moduleKey: target.moduleKey, status: '1', reason };
  if (cascade) payload.cascade = true;
  const meta = metaOf(target);
  const result = await callSwitch(payload);
  consumeResult(result, (r) => {
    const changed = r.changed?.length ?? 0;
    if (cascade && changed > 1) return `已关闭 ${changed} 个模块`;
    return `已关闭${meta?.label || target.label}`;
  });
}

async function onOpenRequest(target: ModuleVo) {
  if (!canEdit.value) return;
  const meta = metaOf(target);
  const missing = (target.dependsOn || []).filter((key) => !moduleStore.isEnabled(key));
  if (missing.length) {
    const ok = await askConfirm(buildCascadeOpenDialog(target, { modules: modules.value }));
    if (!ok) return;
    const reason = await askReason(true, meta?.label || target.label);
    if (reason == null) return;
    await doOpen(target, true, reason);
    return;
  }
  const reason = await askReason(true, meta?.label || target.label);
  if (reason == null) return;
  await doOpen(target, false, reason);
}

async function onCloseRequest(target: ModuleVo) {
  if (!canEdit.value) return;
  const meta = metaOf(target);
  const blockers = (target.disableBlockedBy || []).filter((key) => moduleStore.isEnabled(key));
  if (blockers.length) {
    const ok = await askConfirm(buildCascadeCloseDialog(target, { modules: modules.value }));
    if (!ok) return;
    const reason = await askReason(false, meta?.label || target.label);
    if (reason == null) return;
    await doClose(target, true, reason);
    return;
  }
  const reason = await askReason(false, meta?.label || target.label);
  if (reason == null) return;
  await doClose(target, false, reason);
}

function onToggle(target: ModuleVo, next: boolean) {
  void (next ? onOpenRequest(target) : onCloseRequest(target));
}

async function onCloseAll() {
  if (!canEdit.value || enabledCount.value === 0) return;
  const ok = await askConfirm(buildCloseAllDialog({ modules: modules.value }));
  if (!ok) return;
  try {
    const res = await applyModulePreset({ preset: 'CLOSE_ALL' });
    const result = (res as unknown as { data?: ModuleSwitchResult })?.data ?? null;
    const changed = result?.changed?.length ?? 0;
    consumeResult(result, () => `已关闭 ${changed} 个模块`);
  } catch {
    // 拦截器统一提示
    resync();
  }
}

async function onPresetCommand(command: string) {
  if (!canEdit.value) return;
  if (command === 'CLOSE_ALL') {
    await onCloseAll();
    return;
  }
  if (command !== 'MINIMAL') return;
  const ok = await askConfirm(buildMinimalDialog());
  if (!ok) return;
  try {
    const res = await applyModulePreset({ preset: 'MINIMAL' });
    const result = (res as unknown as { data?: ModuleSwitchResult })?.data ?? null;
    consumeResult(result, () => '已套用「最小可用」');
  } catch {
    // 拦截器统一提示
    resync();
  }
}

async function onRestore() {
  const point = restorePoint.value;
  if (!point || !canEdit.value) return;
  const ok = await askConfirm(buildRestoreDialog(point));
  if (!ok) return;
  try {
    const res = await restoreLastModules(point.batchId);
    const result = (res as unknown as { data?: ModuleSwitchResult })?.data ?? null;
    const changed = result?.changed?.length ?? 0;
    consumeResult(result, () => `已恢复 ${changed} 个`);
  } catch (e: any) {
    ElMessage.error(String(e?.message || '恢复没成功，请稍后再试'));
    resync();
  }
}

/* ---------- 详情抽屉 ---------- */
const drawerVisible = ref(false);
const drawerKey = ref<string>('');
const drawerModule = computed(() => modules.value.find((m) => m.moduleKey === drawerKey.value) ?? null);

function openDetail(target: ModuleVo) {
  drawerKey.value = target.moduleKey;
  drawerVisible.value = true;
}
function onDrawerOpen() {
  const target = drawerModule.value;
  drawerVisible.value = false;
  if (target) void onOpenRequest(target);
}
function onDrawerClose() {
  const target = drawerModule.value;
  drawerVisible.value = false;
  if (target) void onCloseRequest(target);
}
function onDrawerCopy() {
  const target = drawerModule.value;
  drawerVisible.value = false;
  if (target) void copyRequest(target);
}

/* ---------- 去使用 / 去扩展市场 ---------- */
function canUse(target: ModuleVo): boolean {
  return canGoUseModule(target, permissionStore.getRoutes());
}

function goUse(target: ModuleVo) {
  if (!target.entryPath) {
    ElMessage.warning('这个模块还没有配置入口');
    return;
  }
  router.push(target.entryPath);
}

function goMarket() {
  router.push('/agent/market');
}

/* ---------- 成员复制申请话术 ---------- */
async function copyRequest(target: ModuleVo) {
  const meta = metaOf(target);
  const text = requestText(meta?.shortLabel || target.label);
  const ok = await copyText(text);
  if (ok) {
    ElMessage.success('已复制，发给管理员即可');
  } else {
    ElMessage.warning(`复制没成功，请手动复制：${text}`);
  }
}

/* ---------- 开关记录 ---------- */
const auditOpen = ref(false);
const auditLoaded = ref(false);
const auditLoading = ref(false);
const auditError = ref(false);
const auditRows = ref<ModuleAuditRow[]>([]);
const auditTotal = ref(0);
const auditPage = ref(1);
const auditSize = ref(10);

async function loadAudit(pageNum: number, pageSize = auditSize.value) {
  if (!canAudit.value) return;
  auditLoading.value = true;
  auditError.value = false;
  try {
    const res = await listModuleAudit({ pageNum, pageSize });
    const data = (res as unknown as { data?: { rows?: ModuleAuditRow[]; total?: number } })?.data;
    auditRows.value = data?.rows ?? [];
    auditTotal.value = Number(data?.total) || 0;
    auditPage.value = pageNum;
    auditSize.value = pageSize;
    auditLoaded.value = true;
  } catch {
    auditError.value = true;
  } finally {
    auditLoading.value = false;
  }
}

function toggleAudit() {
  auditOpen.value = !auditOpen.value;
  if (auditOpen.value && !auditLoaded.value) void loadAudit(1);
}

function onAuditPage(payload: { page: number; limit: number }) {
  void loadAudit(payload.page, payload.limit);
}

function auditModuleLabel(row: ModuleAuditRow): string {
  return moduleMetaOf(String(row.moduleKey))?.label ?? String(row.moduleKey || '—');
}

function auditAction(row: ModuleAuditRow): string {
  if (row.afterStatus === '0') return '开启';
  if (row.afterStatus === '1') return '关闭';
  return row.action || '—';
}

/* ---------- 加载 ---------- */
async function reload() {
  await moduleStore.fetch(true);
}

onMounted(async () => {
  if (!allowed.value) {
    router.replace('/403');
    return;
  }
  marketExists.value = router.getRoutes().some((record) => record.path === '/agent/market');
  await moduleStore.fetch();
});
</script>

<style lang="scss" scoped>
.mod-ws {
  /* 本地色槽只做语义别名：值全部指向全局令牌，暖纸 / 冷灰 × 明暗自动跟。
     文字三档：--text-2 次级 / --mut 说明 / --faint 最淡（占位级，纸底与面板底都 ≥ 4.5:1）。
     动作色 --acc 是墨色不是色板主色：工作台动作色 = 文字色（Q13），蓝 / 陶土留给选中态与链接。 */
  --bd: var(--app-border);
  --bd-soft: var(--app-rule);
  --bg: var(--app-ground);
  --well: var(--app-raised);
  --panel: var(--app-surface);
  --text: var(--app-text);
  --text-2: var(--app-muted);
  --mut: var(--app-faint);
  --faint: var(--el-text-color-placeholder);
  --fill: var(--app-raised);
  --hover: var(--app-raised);
  --acc: var(--app-text);
  --acc-txt: var(--app-surface);
  --ok-bg: var(--el-color-success-light-9);
  --ok-tx: var(--el-color-success);
  --warn-bg: var(--el-color-warning-light-9);
  --warn-tx: var(--el-color-warning);
  height: 100%;
  min-height: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
  background: var(--bg);
  color: var(--text);
  font-size: 13px;
  line-height: 1.45;
}

.mod-main {
  flex: 1;
  width: 100%;
  max-width: 1120px;
  margin: 0 auto;
  padding: 20px 32px 48px;
  box-sizing: border-box;
  overflow-y: auto;
}

.mod-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}
.mod-head h1 {
  margin: 0;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  letter-spacing: -0.2px;
}
.mod-head p {
  margin: 6px 0 0;
  color: var(--mut);
  font-size: 13px;
}
.mod-head-txt {
  min-width: 0;
}
.mod-head-actions {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.mod-btn {
  height: 32px;
  padding: 0 12px;
  /* 说明文字长的时候不挤压按钮、按钮文字不折成两行（2026-12-14 真机目检：「去使用」被折成「去使 / 用」） */
  flex-shrink: 0;
  white-space: nowrap;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
}
.mod-btn:hover {
  background: var(--hover);
}
.mod-btn:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}
.mod-btn.dark {
  border-color: var(--acc);
  background: var(--acc);
  color: var(--acc-txt);
}
.mod-btn.dark:hover {
  opacity: 0.9;
  background: var(--acc);
}
.mod-btn.primary {
  border-color: var(--acc);
  background: var(--acc);
  color: var(--acc-txt);
}
.mod-btn.primary:hover {
  opacity: 0.9;
  background: var(--acc);
}
.mod-btn.small {
  height: 26px;
  padding: 0 10px;
  font-size: 12px;
}

.mod-link {
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--mut);
  font-size: 12px;
  text-decoration: underline;
  cursor: pointer;
}
.mod-link:hover {
  color: var(--text);
}

.mod-restore {
  display: flex;
  align-items: center;
  gap: 12px;
  flex-wrap: wrap;
  margin-top: 14px;
  padding: 12px 14px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
}
.mod-restore-txt {
  display: flex;
  align-items: baseline;
  gap: 8px;
  min-width: 0;
}
.mod-restore-txt b {
  font-size: 14px;
}
.mod-restore-txt span {
  color: var(--mut);
  font-size: 12px;
}
.mod-restore-acts {
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.mod-banner {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-top: 14px;
  padding: 12px 14px;
  /* 静态说明条走中性凸起底（ZCode 红线：语义色不做非语义装饰），警告色只留给真正的警告与徽标 */
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--well);
  color: var(--text-2);
  font-size: 12px;
}

.mod-skeleton-wrap {
  margin-top: 14px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mod-skeleton {
  height: 56px;
  border: 1px solid var(--bd-soft);
  border-radius: 8px;
  background: var(--well);
}

.mod-state {
  margin-top: 20px;
  padding: 24px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  text-align: center;
}
.mod-state b {
  font-size: 14px;
}
.mod-state p {
  margin: 6px 0 12px;
  color: var(--mut);
  font-size: 13px;
}

.mod-table {
  margin-top: 14px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  overflow: hidden;
}
.mod-thead,
.mod-row {
  display: grid;
  grid-template-columns: minmax(0, 1.6fr) minmax(0, 0.8fr) minmax(0, 0.75fr) minmax(0, 1.45fr);
  gap: 12px;
  align-items: center;
}
.mod-thead {
  padding: 10px 14px;
  /* 表头裸行化：一条细分隔线就够（ZCode 表格克制，不铺灰底） */
  border-bottom: 1px solid var(--bd-soft);
  color: var(--mut);
  font-size: 12px;
}
.mod-row {
  padding: 12px 14px;
  border-bottom: 1px solid var(--bd-soft);
  cursor: pointer;
}
.mod-row:last-child {
  border-bottom: 0;
}
.mod-row:hover {
  background: var(--hover);
}
.mod-row:focus-visible {
  outline: 2px solid var(--acc);
  outline-offset: -2px;
}

.mod-cell {
  min-width: 0;
}
.mod-cell-main {
  display: flex;
  align-items: center;
  gap: 10px;
}
.mod-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: var(--fill);
  color: var(--text-2);
}
.mod-name {
  min-width: 0;
}
.mod-name-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.mod-name-line b {
  font-size: 14px;
  font-weight: 600;
}
.mod-name small {
  display: block;
  margin-top: 2px;
  color: var(--faint);
  font-size: 12px;
}

.mod-badge {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--fill);
  color: var(--mut);
  font-size: 12px;
}
.mod-badge.on {
  background: var(--ok-bg);
  color: var(--ok-tx);
}
.mod-badge.warn {
  background: var(--warn-bg);
  color: var(--warn-tx);
}

.mod-ability {
  color: var(--mut);
  font-size: 12px;
}

.mod-state-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.mod-desc {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  color: var(--text-2);
  font-size: 12px;
}
.mod-desc > span {
  min-width: 0;
}
/* 只读占位：成员视角下已开启模块的状态格（状态看模块名旁的徽章） */
.mod-dash {
  flex: none;
  color: var(--faint);
  font-size: 12px;
  white-space: nowrap;
}

.mod-note {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 12px 0 0;
  padding: 10px 14px;
  border: 1px solid var(--bd-soft);
  border-radius: 8px;
  background: var(--panel);
  color: var(--mut);
  font-size: 12px;
}

.mod-audit {
  margin-top: 20px;
  padding-top: 4px;
  border-top: 1px solid var(--bd);
}
.mod-audit-toggle {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 8px 0;
  border: 0;
  background: transparent;
  color: var(--text-2);
  font-size: 13px;
  cursor: pointer;
}
.mod-audit-body {
  padding-top: 4px;
}
/* 手机档不允许横向滚动：EP 分页默认 nowrap，这里允许换行 */
.mod-audit :deep(.el-pagination) {
  flex-wrap: wrap;
  row-gap: 8px;
  white-space: normal;
  margin-top: 10px;
}
.mod-audit-hint {
  margin: 0 0 10px;
  color: var(--mut);
  font-size: 12px;
}
.mod-audit-table {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
}
.mod-audit-table th,
.mod-audit-table td {
  padding: 8px 10px;
  border-bottom: 1px solid var(--bd-soft);
  text-align: left;
  vertical-align: top;
}
.mod-audit-table th {
  color: var(--mut);
  font-weight: 500;
}

/* 确认框内容（弹窗 slot 内容编译在本组件作用域，scoped 样式生效；
   但弹窗 teleport 到 body，取不到 .mod-ws 上的 CSS 变量，这里统一用 Element 全局变量） */
.mod-confirm {
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.mod-confirm-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.mod-confirm-row.muted {
  opacity: 0.55;
}
.mod-confirm-num {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 20px;
  height: 20px;
  border-radius: 999px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-regular);
  font-size: 12px;
}
.mod-confirm-name {
  color: var(--el-text-color-primary);
  font-size: 13px;
  font-weight: 600;
}
.mod-confirm-tag {
  margin-left: auto;
  flex: none;
  padding: 1px 8px;
  border-radius: 999px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.mod-confirm-msg {
  margin: 6px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.mod-confirm-foot {
  display: flex;
  justify-content: flex-end;
  gap: 8px;
}
.mod-confirm-foot .mod-btn {
  border: 1px solid var(--el-border-color);
  background: transparent;
  color: var(--el-text-color-primary);
}
.mod-confirm-foot .mod-btn.dark {
  border: 1px solid var(--el-text-color-primary);
  background: var(--el-text-color-primary);
  color: var(--el-bg-color);
}

.mod-blocked {
  min-height: 100%;
}

@media (max-width: 768px) {
  .mod-main {
    padding: 16px 14px 32px;
  }
  .mod-head {
    flex-direction: column;
    align-items: stretch;
  }
  .mod-head-actions {
    margin-left: 0;
  }
  .mod-restore-acts {
    margin-left: 0;
  }
  .mod-table {
    border: 0;
    background: transparent;
    display: flex;
    flex-direction: column;
    gap: 8px;
  }
  .mod-thead {
    display: none;
  }
  .mod-row {
    display: block;
    padding: 12px;
    border: 1px solid var(--bd);
    border-radius: 8px;
    background: var(--panel);
  }
  .mod-row:last-child {
    border-bottom: 1px solid var(--bd);
  }
  .mod-cell {
    margin-top: 8px;
  }
  .mod-cell-main {
    margin-top: 0;
  }
  .mod-desc {
    align-items: flex-start;
  }
  .mod-audit-table thead {
    display: none;
  }
  .mod-audit-table tr {
    display: block;
    padding: 8px 0;
    border-bottom: 1px solid var(--bd-soft);
  }
  .mod-audit-table td {
    display: block;
    padding: 1px 0;
    border-bottom: 0;
  }
  .mod-audit-table td::before {
    content: attr(data-label) '：';
    color: var(--mut);
  }
}
</style>
