<template>
  <div class="cap-skill" :class="{ 'cap-skill--ws': inWorkspace }">
    <div class="sk-head">
      <div class="sk-ttl">
        <b>技能库</b>
        <span class="sk-cnt">{{ rows.length }} 个</span>
        <small>助手按需取用的操作手册；目录只放一句话说明，正文用到才读</small>
      </div>
      <el-button v-hasPermi="['smartdock:assistant:skill:edit']" size="small" @click="confirmNewSkill">新增技能</el-button>
    </div>
    <div class="sk-note">
      改完保存立即生效（下一轮新会话起）；「一句话说明」是助手判断什么时候用这个技能的唯一依据。
    </div>
    <ModuleEnableGuide
      v-if="moduleUnavailableCount > 0"
      class="sk-enable-guide"
      :count="moduleUnavailableCount"
      noun="技能"
      @enabled="onGuideEnabled"
    />
    <!-- Q14：4 个 ZCode 文档处理技能已启用（按实物标注脚本与参考）；4 个查看器显式标「暂未提供」 -->
    <section class="sk-doc" aria-label="文档技能与查看器">
      <div class="sk-doc-head">
        <b>文档技能</b>
        <span class="sk-cnt">{{ DOC_SKILLS.length }} 个已启用</span>
        <span class="sk-doc-sub">随版本内置，脚本与参考按各技能实物标注</span>
      </div>
      <div class="sk-doc-grid">
        <div v-for="d in DOC_SKILLS" :key="d.id" class="sk-doc-item">
          <div class="sk-doc-line">
            <b>{{ d.name }}</b>
            <el-tag size="small" type="success" effect="plain">已启用</el-tag>
            <span class="sk-doc-id">{{ d.id }} · {{ d.fileCount }} 个文件</span>
          </div>
          <p>{{ d.description }}</p>
          <span class="sk-doc-attr">{{ docSkillAttrText(d) }}</span>
        </div>
      </div>
      <div class="sk-doc-fold">
        <IconSpan name="file" :size="14" />
        <b>文档查看器 {{ NOT_PORTED_VIEWERS.length }} 项 · {{ NOT_PORTED_REASON }}</b>
        <span>Word / PDF / PPT / 表格查看器依赖桌面端查看宿主，本机没有查看面板，装上也打不开；这里只保留一行说明，不再摆占位卡。</span>
      </div>
    </section>
    <SkillInstallPanel :can-manage="true" :navigate-on-creator="!inWorkspace" @changed="onInstallChanged" />
    <div class="pd-wrap" v-loading="loading">
      <nav class="pd-toc">
        <button
          v-for="row in rows"
          :key="row.skillId"
          type="button"
          :class="{ on: !newMode && activeId === row.skillId, 'is-unavailable': rowUnavailable(row.skillId) }"
          :title="rowUnavailable(row.skillId) ? `暂不可用：${rowDisabledReason(row.skillId)}` : undefined"
          @click="confirmOpenSkill(row)"
        >
          <!-- 工作台 / 设置壳用线性图标；旧后台 /ai/assistant-caps 保持原样（首字方块），双宿主隔离不串 -->
          <IconSpan v-if="inWorkspace" name="book" :size="13" class="ski" />
          <i v-else class="ski">{{ (row.displayName || row.skillId).slice(0, 1) }}</i>
          <span class="pt">{{ row.displayName || row.skillId }}</span>
          <span class="pf">{{ SOURCE_TXT[row.source] || row.source }} · {{ skillRoleLabel(row.minRole) }}</span>
          <span v-if="rowUnavailable(row.skillId)" class="sk-reason">暂不可用 · {{ rowDisabledReason(row.skillId) }}</span>
          <span
            class="pu"
            :class="{ 'pu-zero': !row.useCount && !row.lastUsedAt }"
            :title="`本租户累计取用 ${row.useCount ?? 0} 次；最近一次 ${row.lastUsedAt ? row.lastUsedAt : '从未使用'}`"
          >
            <span class="pu-k">用次</span>
            <span class="pu-v">{{ row.useCount ?? 0 }}</span>
            <span class="pu-k">最近一次</span>
            <span class="pu-v">{{ skillLastUsedText(row.lastUsedAt) }}</span>
          </span>
        </button>
        <button v-if="newMode" type="button" class="on">
          <IconSpan v-if="inWorkspace" name="plus" :size="13" class="ski-new" />
          <i v-else>＋</i>
          <span class="pt">新技能（未保存）</span>
          <span class="pf">在线新增</span>
        </button>
        <div v-if="!rows.length && !loading" class="pf faint">技能加载失败或为空——稍后重试</div>
      </nav>
      <article v-if="newMode || activeRow" class="pd-body sk-edit">
        <div class="pd-meta">
          <b>{{ newMode ? '新增技能' : activeRow?.displayName || activeRow?.skillId }}</b>
          <el-tag v-if="!newMode" size="small" effect="plain" :type="sourceKey.startsWith('online') ? 'success' : 'info'">
            {{ SOURCE_TXT[sourceKey] || sourceKey }}
          </el-tag>
          <span v-if="!newMode" class="pd-file">{{ activeRow?.skillId }}</span>
          <span class="sp" />
          <el-button
            v-if="!newMode && hasOnlineRow"
            v-hasPermi="['smartdock:assistant:skill:edit']"
            link
            type="danger"
            size="small"
            @click="onRestoreSkill"
          >
            {{ isBuiltinRow ? '恢复内置原文' : '删除这个技能' }}
          </el-button>
          <el-button v-if="newMode" link type="info" size="small" @click="cancelNewSkill">取消新增</el-button>
        </div>
        <div v-if="!newMode && activeRow && activeUnavailable" class="sk-unavail" role="status">
          <b>这个技能暂时用不了</b>
          <span>{{ activeUnavailableGuide }}</span>
        </div>
        <div class="sk-field">
          <label>技能名</label>
          <el-input v-model="form.displayName" maxlength="32" placeholder="给管理员看的名字，如「催办话术」" />
        </div>
        <div v-if="newMode" class="sk-field sk-id">
          <label>技能标识</label>
          <el-input v-model="form.skillId" placeholder="英文小写/数字/中划线，如 weekly-report；保存后不可改" />
        </div>
        <div class="sk-field">
          <label>谁能用</label>
          <el-select v-model="form.minRole" style="width: 220px">
            <el-option
              v-for="opt in ROLE_OPTS"
              :key="opt.v"
              :value="opt.v"
              :label="opt.label"
              :disabled="!newMode && isBuiltinRow && opt.level < builtinRoleLevel"
            />
          </el-select>
          <span v-if="!newMode && isBuiltinRow" class="sk-hint">内置档「{{ skillRoleLabel(activeRow?.builtinMinRole) }}」起，只能升不能降</span>
        </div>
        <div class="sk-field">
          <label>一句话说明</label>
          <el-input
            v-model="form.description"
            type="textarea"
            :rows="2"
            maxlength="1024"
            show-word-limit
            placeholder="什么时候用这个技能、用完产出什么——助手只看这句决定要不要用它"
          />
          <span class="sk-hint">⬆ 助手判断什么时候用这个技能的唯一依据，写给助手看，不写给管理员看</span>
        </div>
        <div class="sk-field">
          <label>正文（详细做法）</label>
          <el-input v-model="form.body" type="textarea" :rows="12" maxlength="20000" show-word-limit class="sk-body" />
          <span class="sk-hint">只在助手决定用这个技能时才整篇读入，平时不占上下文</span>
        </div>
        <div class="sk-acts">
          <el-button
            v-hasPermi="['smartdock:assistant:skill:edit']"
            type="primary"
            size="small"
            :loading="saving"
            @click="onSaveSkill()"
          >
            {{ form.disabled ? '保存（仍停用）' : '保存并生效' }}
          </el-button>
          <el-button
            v-if="!newMode"
            v-hasPermi="['smartdock:assistant:skill:edit']"
            size="small"
            :loading="saving"
            @click="form.disabled ? enableSkill() : disableSkill()"
          >
            {{ form.disabled ? '重新启用' : '停用（藏起来）' }}
          </el-button>
          <span class="sk-saved">保存后立即生效：下一轮新会话起，助手目录就换成新内容</span>
        </div>
      </article>
      <el-empty v-else description="技能加载失败或为空" :image-size="56" />
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 技能库编辑器（2026-12-11 Q7 能力中心）：从管理页「能力」页原样搬出，
 * 只换外层容器与标题；脏检查、保存、恢复/删除逻辑全部保留，避免两处实现漂移。
 */
import { computed, onBeforeUnmount, onMounted, onUnmounted, reactive, ref } from 'vue';
import { onBeforeRouteLeave, useRoute } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ModuleEnableGuide from '@/views/smartdock/agent/ModuleEnableGuide.vue';
import { useModuleStore } from '@/store/modules/module';
import {
  deleteAssistantSkillAdmin,
  getAssistantSkillCatalog,
  listAssistantSkillsAdmin,
  saveAssistantSkillAdmin,
  type AssistantSkillAdminRow
} from '@/api/smartdock/assistant';
import {
  isModuleBlocked,
  normalizeSkillCatalog,
  unavailableDetailText,
  type SkillAvailabilityFields
} from '@/views/smartdock/agent/availability';
import { skillLastUsedText } from '../admin/skillUsageText';
import SkillInstallPanel from './SkillInstallPanel.vue';
import { shouldStashSkillDraft, stashSkillDraft, takeSkillDraft } from './skillDraftStash';
import { DOC_SKILLS, NOT_PORTED_REASON, NOT_PORTED_VIEWERS, docSkillAttrText, skillRoleLabel } from './skillLibrary';

/** draftKey：宿主给的「谁 + 哪个作用域」（skills:<tenantId>:<userId>:<scope>）。给了才开暂存；旧后台不传，行为不变 */
const props = defineProps<{ workspaceMode?: boolean; draftKey?: string }>();
const emit = defineEmits<{ (e: 'count', n: number): void }>();

/** 挂在智能体工作台 / 设置壳（workspaceMode 优先，缺省回退 route.meta.agentChild）还是旧后台（/ai/assistant-caps）：
    工作台专属的观感（墨色主按钮、裸列技能表）只在 .cap-skill--ws 作用域下生效，旧后台原样 */
const route = useRoute();
const inWorkspace = computed(() => props.workspaceMode ?? route.meta.agentChild === true);
const moduleStore = useModuleStore();
/** 技能库（管理列表）本身不带可用性字段：旁路读一次 /assistant/skills 按 skillId 对齐标灰（失败按可用兜底） */
const availabilityBySkill = ref<Record<string, SkillAvailabilityFields>>({});

const SOURCE_TXT: Record<string, string> = {
  builtin: '随版内置',
  'online-overwrite': '在线覆写',
  'online-new': '在线新增',
  'builtin-disabled': '内置·已停用',
  'online-disabled': '新增·已停用'
};
const ROLE_LEVEL: Record<string, number> = { member: 0, publisher: 1, admin: 2 };
const ROLE_OPTS = [
  { v: 'member', label: skillRoleLabel('member'), level: 0 },
  { v: 'publisher', label: skillRoleLabel('publisher'), level: 1 },
  { v: 'admin', label: skillRoleLabel('admin'), level: 2 }
] as const;

const loading = ref(false);
const saving = ref(false);
const rows = ref<AssistantSkillAdminRow[]>([]);
const activeId = ref('');
const newMode = ref(false);
const form = reactive({
  skillId: '',
  displayName: '',
  description: '',
  minRole: 'member' as 'member' | 'publisher' | 'admin',
  body: '',
  disabled: false
});
const activeRow = computed(() => rows.value.find((r) => r.skillId === activeId.value) ?? null);
const sourceKey = computed(() => activeRow.value?.source ?? 'online-new');
const hasOnlineRow = computed(() => !!activeRow.value && activeRow.value.source !== 'builtin');
const isBuiltinRow = computed(() => !!activeRow.value && !!activeRow.value.builtinMinRole);
const builtinRoleLevel = computed(() => ROLE_LEVEL[activeRow.value?.builtinMinRole ?? 'member'] ?? 0);

function rowAvailability(skillId: string): SkillAvailabilityFields | null {
  return availabilityBySkill.value[skillId] ?? null;
}
function rowUnavailable(skillId: string): boolean {
  return rowAvailability(skillId)?.available === false;
}
function rowDisabledReason(skillId: string): string {
  const hit = rowAvailability(skillId);
  return hit && !hit.available ? hit.disabledReason : '';
}
const moduleUnavailableCount = computed(
  () => rows.value.filter((r) => isModuleBlocked(rowAvailability(r.skillId))).length
);
const activeUnavailable = computed(() => !!activeRow.value && rowUnavailable(activeRow.value.skillId));
const activeUnavailableGuide = computed(() =>
  unavailableDetailText({
    reason: activeRow.value ? rowDisabledReason(activeRow.value.skillId) : '',
    canEdit: moduleStore.canEdit,
    editHint: moduleStore.catalog?.editHint ?? '',
    moduleBlocked: activeRow.value ? isModuleBlocked(rowAvailability(activeRow.value.skillId)) : true
  })
);

const baseline = ref(snapshot());
function snapshot(): string {
  return JSON.stringify([
    form.skillId.trim(),
    form.displayName.trim(),
    form.description.trim(),
    form.minRole,
    form.body,
    form.disabled
  ]);
}
const dirty = computed(() => snapshot() !== baseline.value);
function markClean() {
  baseline.value = snapshot();
}
/** 用户点了「离开并丢弃」那一刻的表单快照：卸载时表单还是这个样子就不暂存；丢弃后又改过才暂存 */
let discardedSnapshot = '';
async function confirmLeaveIfDirty(): Promise<boolean> {
  if (!dirty.value) return true;
  try {
    await ElMessageBox.confirm('编辑内容还没保存，离开会丢掉这些改动。', '有未保存的改动', {
      type: 'warning',
      confirmButtonText: '离开并丢弃',
      cancelButtonText: '继续编辑'
    });
    discardedSnapshot = snapshot();
    return true;
  } catch {
    return false;
  }
}
async function confirmOpenSkill(row: AssistantSkillAdminRow) {
  if (!(await confirmLeaveIfDirty())) return;
  openSkill(row);
}
async function confirmNewSkill() {
  if (!(await confirmLeaveIfDirty())) return;
  newSkill();
}
onBeforeRouteLeave(async () => (dirty.value ? await confirmLeaveIfDirty() : true));
// 设置壳切作用域 / 切分节只变 key 或 v-if，不走路由离开，也不会弹窗（板上 Q3-1：切走不弹窗、切回还在）：
// 卸载时把没保存的编辑按 draftKey 暂存，重挂载取数后取回（2026-12-11 回归审查 P1-A1 同族：编辑中切节不能静默丢）。
onBeforeUnmount(() => {
  if (shouldStashSkillDraft({ key: props.draftKey ?? '', dirty: dirty.value, snapshot: snapshot(), discardedSnapshot })) {
    stashSkillDraft(props.draftKey ?? '', { form: { ...form }, baseline: baseline.value, newMode: newMode.value });
  }
});
// 能力中心同路由切分节不会触发 onBeforeRouteLeave（只变 query），父页要能先问一句；
// 编辑中切节不能静默丢（2026-12-11 回归审查 P1-A1）。
defineExpose({
  isDirty: () => dirty.value,
  confirmLeave: () => confirmLeaveIfDirty()
});
onMounted(() => {
  const onUnload = (e: BeforeUnloadEvent) => {
    if (!dirty.value) return;
    e.preventDefault();
    e.returnValue = '';
  };
  window.addEventListener('beforeunload', onUnload);
  onUnmounted(() => window.removeEventListener('beforeunload', onUnload));
});

async function load() {
  loading.value = true;
  try {
    const [adminRes, catRes] = await Promise.allSettled([
      listAssistantSkillsAdmin(),
      getAssistantSkillCatalog({ silent: true })
    ]);
    if (adminRes.status === 'rejected') throw adminRes.reason;
    rows.value = ((adminRes.value as unknown as { data?: AssistantSkillAdminRow[] })?.data ?? []) as AssistantSkillAdminRow[];
    if (catRes.status === 'fulfilled') {
      const catRows = normalizeSkillCatalog((catRes.value as unknown as { data?: unknown })?.data);
      availabilityBySkill.value = Object.fromEntries(
        catRows.map((s) => [
          s.id,
          { available: s.available, disabledReason: s.disabledReason, moduleKey: s.moduleKey }
        ])
      );
    } else {
      availabilityBySkill.value = {};
    }
    // 被重挂载后先取回没保存的编辑（取一次即清，之后再刷新列表不会重复恢复）；没有才按默认规则选中一行。
    // 编辑的那条技能要是已经不在列表里（别处删了），takeSkillDraft 自己会返回 null，不挂着一份看不见的脏表单
    const draft = takeSkillDraft(
      props.draftKey,
      rows.value.map((r) => r.skillId)
    );
    if (draft) {
      Object.assign(form, draft.form);
      baseline.value = draft.baseline;
      newMode.value = draft.newMode;
      activeId.value = draft.newMode ? '' : draft.form.skillId.trim();
    } else if (!newMode.value) {
      const prefer = typeof route.query.skill === 'string' ? route.query.skill.trim() : '';
      const preferRow = prefer ? rows.value.find((r) => r.skillId === prefer) : null;
      if (preferRow) {
        openSkill(preferRow);
      } else if (rows.value.length && !rows.value.some((r) => r.skillId === activeId.value)) {
        openSkill(rows.value[0]);
      }
    }
  } catch {
    rows.value = [];
    availabilityBySkill.value = {};
  } finally {
    loading.value = false;
    emit('count', rows.value.length);
  }
}
/** 一键开启模块后重读管理列表与可用性（标灰项恢复） */
function onGuideEnabled() {
  void load();
}
/** 自助安装/导入/启停后刷新技能库列表（不动当前编辑表单） */
function onInstallChanged() {
  void load();
}
function openSkill(row: AssistantSkillAdminRow) {
  newMode.value = false;
  activeId.value = row.skillId;
  form.skillId = row.skillId;
  form.displayName = row.displayName || row.skillId;
  form.description = row.description || '';
  form.minRole = row.minRole === 'admin' ? 'admin' : row.minRole === 'publisher' ? 'publisher' : 'member';
  form.body = row.body || '';
  form.disabled = row.source === 'builtin-disabled' || row.source === 'online-disabled';
  markClean();
}
function newSkill() {
  newMode.value = true;
  activeId.value = '';
  form.skillId = '';
  form.displayName = '';
  form.description = '';
  form.minRole = 'member';
  form.body = '';
  form.disabled = false;
  markClean();
}
async function cancelNewSkill() {
  if (!(await confirmLeaveIfDirty())) return;
  newMode.value = false;
  if (rows.value.length) openSkill(rows.value[0]);
  else markClean();
}
async function persistSkill(disabled: boolean) {
  saving.value = true;
  try {
    await saveAssistantSkillAdmin({
      skillId: form.skillId.trim(),
      displayName: form.displayName.trim(),
      description: form.description.trim(),
      minRole: form.minRole,
      body: form.body,
      disabled: disabled ? 1 : 0
    });
    form.disabled = disabled;
    newMode.value = false;
    ElMessage.success(disabled ? '已保存（仍停用）' : '已保存并生效——下一轮新会话起助手就用新内容');
    activeId.value = form.skillId.trim();
    markClean();
    await load();
  } catch {
    /* 校验人话报错已由 request 层弹出 */
  } finally {
    saving.value = false;
  }
}
function onSaveSkill() {
  void persistSkill(form.disabled);
}
function disableSkill() {
  ElMessageBox.confirm(
    `停用后「${form.displayName || form.skillId}」对本租户全员藏起（下一轮新会话起），随时可重新启用。继续？`,
    '停用技能',
    { type: 'warning', confirmButtonText: '停用', cancelButtonText: '再想想' }
  )
    .then(() => void persistSkill(true))
    .catch(() => undefined);
}
function enableSkill() {
  void persistSkill(false);
}
async function onRestoreSkill() {
  const row = activeRow.value;
  if (!row) return;
  if (!(await confirmLeaveIfDirty())) return;
  const restoreBuiltin = !!row.builtinMinRole;
  ElMessageBox.confirm(
    restoreBuiltin
      ? `删掉本租户对「${row.displayName || row.skillId}」的在线改动，恢复出厂内置原文（下一轮新会话起）。继续？`
      : `「${row.displayName || row.skillId}」是纯在线新增，删除后彻底消失（没有内置原文可恢复）。继续？`,
    restoreBuiltin ? '恢复内置原文' : '删除在线技能',
    { type: 'warning', confirmButtonText: restoreBuiltin ? '恢复内置' : '彻底删除', cancelButtonText: '再想想' }
  )
    .then(async () => {
      saving.value = true;
      try {
        await deleteAssistantSkillAdmin(row.skillId);
        ElMessage.success(restoreBuiltin ? '已恢复内置原文' : '已删除');
        await load();
        const fresh = rows.value.find((r) => r.skillId === row.skillId);
        if (fresh) openSkill(fresh);
      } catch {
        /* 人话报错已由 request 层弹出 */
      } finally {
        saving.value = false;
      }
    })
    .catch(() => undefined);
}

void load();
</script>

<style lang="scss" scoped>
.cap-skill {
  min-width: 0;
}
.sk-head {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 6px;

  .sk-ttl {
    display: flex;
    align-items: baseline;
    gap: 8px;
    flex-wrap: wrap;
    min-width: 0;

    b {
      font-size: 15px;
      color: var(--dcs-text-primary);
    }
    .sk-cnt {
      font-size: 12px;
      color: var(--dcs-text-secondary);
      font-variant-numeric: tabular-nums;
    }
    small {
      font-size: 12px;
      color: var(--dcs-text-placeholder, var(--el-text-color-placeholder));
    }
  }
}
.sk-note {
  margin-bottom: 10px;
  font-size: 12px;
  line-height: 1.7;
  color: var(--dcs-text-secondary);
}
.sk-enable-guide {
  margin-bottom: 10px;
}
.sk-doc {
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
  min-width: 0;
}
.sk-doc-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 6px;

  b {
    font-size: 13px;
    color: var(--dcs-text-primary);
  }
  .sk-doc-sub {
    font-size: 12px;
    color: var(--el-text-color-secondary);
    overflow-wrap: anywhere;
  }
}
.sk-viewer-head {
  margin-top: 10px;
}
.sk-doc-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.sk-doc-item {
  padding: 8px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color);
  min-width: 0;

  p {
    margin: 4px 0;
    font-size: 12px;
    line-height: 1.6;
    color: var(--el-text-color-regular);
    overflow-wrap: anywhere;
  }
  &.is-viewer {
    background: var(--el-fill-color-lighter);
  }
}
.sk-doc-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  min-width: 0;

  b {
    font-size: 12px;
    color: var(--dcs-text-primary);
    overflow-wrap: anywhere;
  }
}
.sk-doc-id,
.sk-doc-attr {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}
.pd-wrap {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr);
  gap: 14px;
  align-items: start;
}
.pd-toc {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 6px;
  border: 1px solid var(--el-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-fill-color-blank);

  button {
    display: grid;
    grid-template-columns: 18px minmax(0, 1fr);
    gap: 2px 8px;
    padding: 7px 8px;
    border: none;
    border-radius: var(--dcs-radius-md);
    background: transparent;
    text-align: left;
    cursor: pointer;

    &:hover {
      background: var(--el-fill-color-light);
    }
    &.on {
      background: var(--el-color-primary-light-9);

      /* 选中行的标题 = 主色向正文色压 18%（主色直接压在主色浅底上只有 4.0 ~ 4.4:1，多审读图量测 2026-12-14）；
         选中底比卡片底暗一档，最淡档的小字压上去差一线（冷灰亮 4.35:1）——选中行里的说明 / 次数 / 序号抬到说明档 */
      .pt {
        color: var(--el-text-color-primary); /* 没 color-mix 的老浏览器（browserslist Chrome 87）退回正文色 */
        color: color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary));
        font-weight: 600;
      }
      .pf,
      .pu.pu-zero .pu-v,
      i {
        color: var(--el-text-color-secondary);
      }
      span.ski {
        color: var(--el-text-color-secondary);
      }
    }
    /* 旧后台的图标列保持原样（首字方块跨 3 行）；工作台的 book 图标另见 .ski */
    i {
      grid-row: span 2;
      font-style: normal;
      font-size: 12px;
      line-height: 18px;
      text-align: center;
      color: var(--el-text-color-placeholder);
    }
    i.ski {
      grid-row: span 3;
    }
    /* 只认 span.ski（工作台 IconSpan）：旧后台同组件仍渲染 <i class="ski">，不能把 flex 对齐漏进旧后台（OCR 终审 M2） */
    span.ski {
      grid-row: span 3;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      color: var(--el-text-color-placeholder);
    }
    .ski-new {
      grid-row: span 2;
      display: inline-flex;
      align-items: center;
      justify-content: center;
      color: var(--el-text-color-placeholder);
    }
    .pt {
      font-size: 13px;
      color: var(--dcs-text-primary);
    }
    .pf {
      font-size: 12px;
      color: var(--el-text-color-placeholder);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .sk-reason {
      grid-column: 2;
      font-size: 12px;
      line-height: 18px;
      color: var(--el-text-color-placeholder);
      white-space: normal;
    }
    .pu {
      display: grid;
      grid-template-columns: auto minmax(0, 1fr);
      gap: 2px 8px;
      font-size: 12px;
      color: var(--el-text-color-regular);
      font-variant-numeric: tabular-nums;
      span {
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
      .pu-k {
        color: var(--el-text-color-regular);
      }
      .pu-v {
        text-align: right;
        font-weight: 500;
      }
      &.pu-zero .pu-v {
        color: var(--el-text-color-placeholder);
        font-weight: 400;
      }
    }
  }
  .faint {
    padding: 8px;
    font-size: 12px;
    color: var(--el-text-color-placeholder);
  }
  button.is-unavailable:not(.on) {
    .pt {
      color: var(--el-text-color-secondary);
    }
    .ski,
    span.ski {
      color: var(--el-text-color-placeholder);
    }
  }
}
.sk-unavail {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-bottom: 10px;
  padding: 8px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
  font-size: 12px;
  line-height: 1.6;
  color: var(--el-text-color-secondary);

  b {
    font-size: 12px;
  }
}
.pd-body {
  min-width: 0;
  padding: 14px 16px;
  border: 1px solid var(--el-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
}
.pd-meta {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;

  b {
    font-size: 14px;
    color: var(--dcs-text-primary);
  }
  .pd-file {
    font-size: 12px;
    color: var(--el-text-color-placeholder);
  }
  .sp {
    flex: 1;
  }
}
.sk-edit .sk-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-bottom: 12px;

  > label {
    font-size: 12px;
    font-weight: 600;
    color: var(--el-text-color-secondary);
  }
  .sk-hint {
    font-size: 12px;
    line-height: 1.6;
    color: var(--el-text-color-placeholder);
  }
}
.sk-edit .sk-field .el-select {
  align-self: flex-start;
}
.sk-edit .sk-body :deep(textarea) {
  font-family: Consolas, 'JetBrains Mono', monospace;
  font-size: 12px;
  line-height: 1.7;
}
.sk-edit .sk-acts {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 2px;
  padding-top: 10px;
  border-top: 1px dashed var(--el-border-color-lighter);

  .sk-saved {
    font-size: 12px;
    color: var(--el-text-color-placeholder);
  }
}
/* ── 智能体工作台专属观感（.cap-skill--ws，工作台 / 设置壳生效；旧后台 /ai/assistant-caps 原样）──
   工作台口径：动作色 = 墨色（--app-text，Q13），主区里的次级列表不再套框（ZCode 裸列） */
.cap-skill--ws .sk-acts :deep(.el-button--primary:not(.is-disabled)) {
  --el-button-bg-color: var(--app-text);
  --el-button-border-color: var(--app-text);
  --el-button-hover-bg-color: var(--app-text);
  --el-button-hover-border-color: var(--app-text);
  --el-button-active-bg-color: var(--app-text);
  --el-button-active-border-color: var(--app-text);
  /* 暖纸暗下 --el-color-white 是墨色，墨底必须显式给纸色字，不能靠默认白 */
  --el-button-text-color: var(--app-surface);
  --el-button-hover-text-color: var(--app-surface);
}
.cap-skill--ws .sk-acts :deep(.el-button--primary:not(.is-disabled):hover) {
  opacity: 0.9; /* 与工作台自绘墨色按钮同一悬停手法 */
}
.cap-skill--ws .pd-toc {
  /* 技能目录裸列化：去外框去底色，悬停 / 选中底保留（ZCode 左栏克制） */
  border-color: transparent;
  background: transparent;
}

.sk-doc-fold {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px dashed var(--el-border-color);
  border-radius: var(--dcs-radius-md);
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 18px;

  b {
    color: var(--el-text-color-primary);
    font-weight: 600;
  }
}

@media (max-width: 900px) {
  .pd-wrap {
    grid-template-columns: 1fr;
  }
  .sk-doc-grid {
    grid-template-columns: 1fr;
  }
  .pd-toc {
    flex-direction: row;
    overflow-x: auto;
    gap: 4px;

    button {
      flex: none;
      min-width: 132px;
    }
  }
}
</style>
