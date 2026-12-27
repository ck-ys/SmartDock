<template>
  <section class="sk" :aria-label="meta.title">
    <header class="sk-hd">
      <h1>{{ meta.title }}</h1>
    </header>
    <p class="sk-desc">{{ meta.desc }}</p>

    <!-- 技能分节新增「技能库 / 专家包」页签（成员只读也可见专家包；不新增导航项 / 路由 / 菜单） -->
    <div v-if="section === 'skills'" class="sk-tabs" role="tablist" aria-label="技能">
      <button
        type="button"
        role="tab"
        class="sk-tab"
        :class="{ 'is-on': skillTab === 'library' }"
        :style="tabStyle(skillTab === 'library')"
        :aria-selected="skillTab === 'library' ? 'true' : 'false'"
        @click="skillTab = 'library'"
      >
        {{ libraryTabText }}
      </button>
      <button
        type="button"
        role="tab"
        class="sk-tab"
        :class="{ 'is-on': skillTab === 'package' }"
        :style="tabStyle(skillTab === 'package')"
        :aria-selected="skillTab === 'package' ? 'true' : 'false'"
        @click="skillTab = 'package'"
      >
        {{ packageTabText }}
      </button>
    </div>

    <template v-if="section !== 'skills' || skillTab === 'library'">
    <div class="sk-bar">
      <el-input
        v-model="query"
        class="sk-search"
        size="small"
        clearable
        :placeholder="`搜索${meta.title}…`"
        :aria-label="`搜索${meta.title}`"
      />
      <el-button size="small" :loading="loading" @click="load">刷新</el-button>
      <template v-if="section === 'skills'">
        <template v-if="canImportNow">
          <el-button v-if="canCreateNow" size="small" @click="triggerImport">导入技能</el-button>
        </template>
        <el-button v-if="canCreateNow" size="small" @click="triggerCreate">新建技能</el-button>
      </template>
      <template v-if="section === 'mcp' && canManage && totalCount > 0">
        <el-button size="small" @click="triggerRegister">注册外部服务</el-button>
      </template>
      <span v-if="totalCount > 0" class="sk-count">{{ filteredCount }} / {{ totalCount }} 项</span>
    </div>

    <p v-if="section === 'skills' && libraryNotice" class="sk-note">{{ libraryNotice }}</p>

    <div v-if="loading && !totalCount" class="sk-state">正在读取{{ meta.title }}清单…</div>
    <div v-else-if="error && !totalCount" class="sk-error" role="alert">
      <b>{{ meta.title }}清单没读出来</b>
      <p>{{ error }}</p>
      <el-button size="small" @click="load">重试</el-button>
    </div>
    <!-- MCP 空列表：管理员看到引导卡（主按钮直接开注册表单）；成员只读由 emptyText 说明 -->
    <div v-else-if="!totalCount && section === 'mcp' && canManage" class="sk-guide">
      <h3>还没有连接外部服务</h3>
      <p>连上之后，助手就能用这个服务提供的工具，比如查单位资料、调企业系统。由管理员统一注册，注册后全单位可用。</p>
      <el-button type="primary" size="small" @click="triggerRegister">注册外部服务</el-button>
    </div>
    <p v-else-if="!totalCount" class="sk-state">{{ emptyText }}</p>
    <p v-else-if="!filteredCount" class="sk-state">没有匹配「{{ query.trim() }}」的{{ meta.title }}。</p>
    <!-- 列表组件保持挂载（v-show）：空列表 / 搜索无结果时表单抽屉的 ref 仍可用 -->
    <SettingsSkillList
      v-show="listVisible && section === 'skills'"
      ref="skillListRef"
      :rows="filteredSkills"
      :sources="librarySources"
      :policy="libraryPolicy"
      :can-manage="canManage"
      :can-edit-skills="canEditSkillPerm"
      @changed="load"
    />
    <SettingsToolList v-show="listVisible && section === 'tools'" :rows="filteredTools" />
    <SettingsMcpList
      v-show="listVisible && section === 'mcp'"
      ref="mcpListRef"
      :rows="filteredMcp"
      :can-manage="canManage"
      @changed="load"
    />

    <p v-if="totalCount > 0" class="sk-foot">{{ countText }}</p>
    </template>
    <template v-if="section === 'skills'">
      <ExpertPackagePanel :key="`expert-package:${scope}:${scopeEpoch}`" v-show="skillTab === 'package'" :can-manage="canEditSkillPerm" @switch-to-skills="skillTab = 'library'" @count="packageCount = $event" />
    </template>
  </section>
</template>

<script setup lang="ts">
/**
 * 设置页「技能 / 工具 / MCP」原生清单宿主（2026-12-18 大批次 2 · Q3-1 / Q7-1）。
 * - 历史：2026-12-17 三张板并行首批的「小样只读骨架」，本批升级为原生资源清单宿主；
 * - 三节共用工具栏（搜索 / 刷新）、加载 / 失败 / 空态 / 无匹配态与底部计数；
 * - 数据加载与合并判定放在本宿主，列表 / 抽屉 / 写操作在 settingsCapability/ 子组件：
 *   技能分组（groupSkillRows）由 SettingsSkillList 完成，工具只读，MCP 按管理员 / 成员分取数口径；
 * - 角色：成员只读可见，管理员显示写操作入口；后端接口权限仍是唯一权威。
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { useUserStore } from '@/store/modules/user';
import { useDeploymentStore } from '@/store/modules/deployment';
import {
  getAssistantSkillCatalog,
  getAssistantToolCatalog,
  listAssistantSkillsAdmin,
  listAssistantMcpMembers,
  listAssistantMcpServers
} from '@/api/smartdock/assistant';
import {
  getAssistantSkillLibraryAvailable,
  getAssistantSkillLibrarySources,
  getAssistantSkillSelfInstallPolicy
} from '@/api/smartdock/assistant/skillLibrary';
import { normalizeSkillCatalog } from './availability';
import { hasSettingsPerm, isPlatformAdminActor } from './settingsScope';
import { currentScopeEpoch, isScopeEpochCurrent, registerInflight, type ScopeKey } from '@/utils/scopeContext';
import {
  buildSkillRows,
  canImportSkills,
  filterCapabilityRows,
  mcpCountText,
  mcpSearchText,
  normalizeLibraryAvailableEnvelope,
  normalizeMcpAdminRows,
  normalizeMcpMemberRows,
  normalizeSkillAdminRows,
  normalizeSkillLibraryPolicy,
  normalizeSkillLibrarySources,
  normalizeToolCatalog,
  resolveErrorMessage,
  skillCountText,
  skillSearchText,
  toolCountText,
  toolSearchText,
  type McpListRow,
  type SkillLibraryPolicyView,
  type SkillListRow,
  type SkillSourceView,
  type ToolListRow
} from './settingsCapability/capabilityList';
import SettingsSkillList from './settingsCapability/SettingsSkillList.vue';
import SettingsToolList from './settingsCapability/SettingsToolList.vue';
import SettingsMcpList from './settingsCapability/SettingsMcpList.vue';
import ExpertPackagePanel from './expertPackage/ExpertPackagePanel.vue';

const props = defineProps<{
  section: 'skills' | 'tools' | 'mcp';
  scope?: ScopeKey;
  scopeEpoch?: number;
}>();

type SkillListHandle = { openImport: () => void; openCreate: () => void };
type McpListHandle = { openRegister: () => void };

const userStore = useUserStore();
const deployStore = useDeploymentStore();

const meta = computed(() => {
  if (props.section === 'skills') {
    return {
      title: '技能',
      desc: '助手按需取用的操作手册；本租户共享，成员只读可见，管理员可管理。',
      icon: 'sparkles',
      searchPlaceholder: '搜索技能…'
    };
  }
  if (props.section === 'tools') {
    return {
      title: '工具',
      desc: '每一轮助手能拿到的工具与权限；工具不可单独启停，只受接口权限与租户开关控制。',
      icon: 'wrench',
      searchPlaceholder: '搜索工具…'
    };
  }
  return {
    title: 'MCP',
    desc: '外部服务（MCP）给助手带来的额外能力；平台级配置，由平台管理员统一维护。',
    icon: 'globe',
    searchPlaceholder: '搜索 MCP 服务…'
  };
});

const canManage = computed(() => {
  const perms = userStore.permissions ?? [];
  const platformAdmin = isPlatformAdminActor({
    userId: userStore.userId,
    roles: userStore.roles,
    permissions: perms,
    isOwner: deployStore.vo?.owner === true,
    mode: deployStore.mode
  });
  if (props.section === 'skills') {
    return (
      platformAdmin ||
      hasSettingsPerm(perms, 'smartdock:assistant:config') ||
      hasSettingsPerm(perms, 'smartdock:assistant:skill:edit')
    );
  }
  if (props.section === 'tools') return platformAdmin || hasSettingsPerm(perms, 'smartdock:assistant:config');
  return (userStore.roles ?? []).includes('superadmin') && (platformAdmin || hasSettingsPerm(perms, 'smartdock:assistant:config'));
});

const canEditSkillPerm = computed(() => {
  const perms = userStore.permissions ?? [];
  return hasSettingsPerm(perms, 'smartdock:assistant:skill:edit');
});

const canConfigPerm = computed(() => {
  const perms = userStore.permissions ?? [];
  const platformAdmin = isPlatformAdminActor({
    userId: userStore.userId,
    roles: userStore.roles,
    permissions: perms,
    isOwner: deployStore.vo?.owner === true,
    mode: deployStore.mode
  });
  return platformAdmin || hasSettingsPerm(perms, 'smartdock:assistant:config');
});

const emptyText = computed(() => {
  if (props.section === 'skills') return '还没有可用的技能。';
  if (props.section === 'tools') return '当前没有可用工具。';
  return canManage.value ? '还没有注册外部服务。' : '平台还没有开放外部服务给你。';
});

const query = ref('');
/** 技能分节页签：技能库（原生清单）/ 专家包；成员只读也可见专家包 */
const skillTab = ref<'library' | 'package'>('library');
/** 专家包已安装个数（由面板加载后回传；未加载 / 读取失败 = null，页签不显示数字） */
const packageCount = ref<number | null>(null);
const loading = ref(false);
const loaded = ref(false);
const error = ref('');
const libraryNotice = ref('');

const skillRows = ref<SkillListRow[]>([]);
const toolRows = ref<ToolListRow[]>([]);
const mcpRows = ref<McpListRow[]>([]);
const librarySources = ref<SkillSourceView[]>([]);
const libraryPolicy = ref<SkillLibraryPolicyView>(normalizeSkillLibraryPolicy(null));

const skillListRef = ref<SkillListHandle | null>(null);
const mcpListRef = ref<McpListHandle | null>(null);

const canImportNow = computed(() => canImportSkills(libraryPolicy.value));
const canCreateNow = computed(() => canEditSkillPerm.value);

const filteredSkills = computed(() => filterCapabilityRows(skillRows.value, query.value, skillSearchText));
const filteredTools = computed(() => filterCapabilityRows(toolRows.value, query.value, toolSearchText));
const filteredMcp = computed(() => filterCapabilityRows(mcpRows.value, query.value, mcpSearchText));

const totalCount = computed(() => {
  if (props.section === 'skills') return skillRows.value.length;
  if (props.section === 'tools') return toolRows.value.length;
  return mcpRows.value.length;
});

/** 技能库页签计数 = 工具栏「x / y 项」里的 y（同一来源）；技能清单未读出时不显示数字 */
const libraryTabText = computed(() => {
  const known = loaded.value && !error.value;
  return known ? `技能库 ${totalCount.value}` : '技能库';
});
/** 专家包页签计数 = 已安装专家包个数；面板未加载 / 失败（null）时不显示数字 */
const packageTabText = computed(() =>
  packageCount.value === null ? '专家包' : `专家包 ${packageCount.value}`
);
/** 页签选中态（加粗 + 2px 主色下划线；未选中常规灰字无底色）——内联关键值便于单测拿到计算样式 */
function tabStyle(on: boolean): Record<string, string> {
  return {
    fontWeight: on ? '700' : '400',
    borderBottomWidth: '2px',
    borderBottomStyle: 'solid',
    borderBottomColor: on ? 'var(--el-color-primary)' : 'transparent',
    color: on ? 'var(--app-text)' : 'var(--app-muted)',
    background: 'transparent'
  };
}

const filteredCount = computed(() => {
  if (props.section === 'skills') return filteredSkills.value.length;
  if (props.section === 'tools') return filteredTools.value.length;
  return filteredMcp.value.length;
});

const countText = computed(() => {
  if (props.section === 'skills') return skillCountText(skillRows.value);
  if (props.section === 'tools') return toolCountText(toolRows.value);
  return mcpCountText(mcpRows.value);
});

const listVisible = computed(() => totalCount.value > 0 && filteredCount.value > 0);

function triggerImport() {
  if (!skillListRef.value) {
    ElMessage.warning('技能清单还没准备好，请稍后再试');
    return;
  }
  skillListRef.value.openImport();
}
function triggerCreate() {
  if (!skillListRef.value) {
    ElMessage.warning('技能清单还没准备好，请稍后再试');
    return;
  }
  skillListRef.value.openCreate();
}
function triggerRegister() {
  if (!mcpListRef.value) {
    ElMessage.warning('外部服务清单还没准备好，请稍后再试');
    return;
  }
  mcpListRef.value.openRegister();
}

let alive = true;
let seq = 0;
const activeTracks = new Set<() => void>();

function beginTrack() {
  const epoch = currentScopeEpoch();
  let cancelled = false;
  const cancel = () => {
    cancelled = true;
  };
  const scope = props.scope ?? 'personal';
  const unregister = registerInflight(scope, { cancel });
  activeTracks.add(cancel);
  return {
    isCancelled: () => !alive || cancelled || !isScopeEpochCurrent(epoch),
    done: () => {
      activeTracks.delete(cancel);
      unregister();
    }
  };
}

async function load() {
  const my = ++seq;
  const track = beginTrack();
  loading.value = true;
  error.value = '';
  try {
    if (props.section === 'skills') {
      const canConfig = canConfigPerm.value;
      const [catalogResult, availableResult, sourcesResult, policyResult, adminResult] = await Promise.allSettled([
        getAssistantSkillCatalog({ silent: true }),
        getAssistantSkillLibraryAvailable(),
        getAssistantSkillLibrarySources(),
        canEditSkillPerm.value ? getAssistantSkillSelfInstallPolicy() : Promise.resolve(null),
        canConfig ? listAssistantSkillsAdmin() : Promise.resolve(null)
      ]);
      if (track.isCancelled() || my !== seq) return;
      if (catalogResult.status === 'rejected') {
        throw catalogResult.reason ?? new Error('技能目录读取失败');
      }
      const raw = catalogResult.value;
      const payload = (raw as { data?: unknown } | null)?.data ?? raw;
      const catalog = normalizeSkillCatalog(payload);
      const envelope = normalizeLibraryAvailableEnvelope(
        availableResult.status === 'fulfilled' ? availableResult.value : null
      );
      const sources = normalizeSkillLibrarySources(sourcesResult.status === 'fulfilled' ? sourcesResult.value : null);
      const policyFromApi = policyResult.status === 'fulfilled' ? policyResult.value : null;
      const hasPolicy = policyFromApi != null || envelope.policyRaw != null;
      const policy = hasPolicy
        ? normalizeSkillLibraryPolicy(policyFromApi ?? envelope.policyRaw)
        : { allowSelfInstall: false, allowedSourceIds: [], disableExternalImport: true };
      const adminLoaded = canConfig && adminResult.status === 'fulfilled';
      const adminRows = adminLoaded ? normalizeSkillAdminRows(adminResult.status === 'fulfilled' ? adminResult.value : null) : [];

      librarySources.value = sources;
      libraryPolicy.value = policy;
      const notices: string[] = [];
      if (availableResult.status === 'rejected') notices.push('技能库可用清单没读出来，当前只显示目录技能。');
      if (canManage.value) {
        if (sourcesResult.status === 'rejected') notices.push('技能库来源没读出来，导入来源只保留外部粘贴。');
        if (!hasPolicy) notices.push('导入策略没读出来，导入入口暂时关闭。');
        if (adminResult.status === 'rejected') notices.push('管理员技能列表没读出来，内置技能启停状态暂时无法确认。');
      }
      if (envelope.pendingCount > 0) notices.push(`还有 ${envelope.pendingCount} 条技能安装申请等待平台管理员审批。`);
      libraryNotice.value = notices.join(' ');

      skillRows.value = buildSkillRows({
        catalog,
        library: envelope.items,
        adminRows,
        adminLoaded,
        canManage: canManage.value,
        canEditSkills: canEditSkillPerm.value,
        canConfig
      });
    } else if (props.section === 'tools') {
      const raw = await getAssistantToolCatalog();
      if (track.isCancelled() || my !== seq) return;
      const payload = (raw as { data?: unknown } | null)?.data ?? raw;
      toolRows.value = normalizeToolCatalog(payload);
    } else if (canManage.value) {
      const [serversResult, toolsResult] = await Promise.allSettled([
        listAssistantMcpServers(),
        getAssistantToolCatalog()
      ]);
      if (track.isCancelled() || my !== seq) return;
      if (serversResult.status === 'rejected') {
        throw serversResult.reason ?? new Error('外部服务清单读取失败');
      }
      const rawTools = toolsResult.status === 'fulfilled' ? toolsResult.value : null;
      const toolsPayload = (rawTools as { data?: unknown } | null)?.data ?? rawTools;
      const toolList = normalizeToolCatalog(toolsPayload);
      mcpRows.value = normalizeMcpAdminRows(serversResult.value, toolList);
    } else {
      const raw = await listAssistantMcpMembers();
      if (track.isCancelled() || my !== seq) return;
      mcpRows.value = normalizeMcpMemberRows(raw);
    }
    loaded.value = true;
  } catch (e: unknown) {
    if (track.isCancelled() || my !== seq) return;
    skillRows.value = [];
    toolRows.value = [];
    mcpRows.value = [];
    loaded.value = true;
    error.value = resolveErrorMessage(e, `${meta.value.title}清单读取失败`);
  } finally {
    if (alive && my === seq && !track.isCancelled()) loading.value = false;
    track.done();
  }
}

watch(
  () => [props.section, props.scope, props.scopeEpoch] as const,
  () => {
    seq += 1;
    query.value = '';
    skillTab.value = 'library';
    packageCount.value = null;
    skillRows.value = [];
    toolRows.value = [];
    mcpRows.value = [];
    librarySources.value = [];
    libraryPolicy.value = normalizeSkillLibraryPolicy(null);
    libraryNotice.value = '';
    error.value = '';
    loaded.value = false;
    loading.value = false;
    void load();
  }
);

onMounted(() => {
  void load();
});

onBeforeUnmount(() => {
  alive = false;
  for (const cancel of activeTracks) cancel();
  activeTracks.clear();
});
</script>

<style scoped lang="scss">
.sk {
  display: flex;
  flex-direction: column;
  gap: 10px;
  flex: 1;
  min-width: 0;
  min-height: 0;
  padding: 16px;
  overflow: auto;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.sk-hd {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;

  h1 {
    margin: 0;
    font-size: 26px;
    line-height: 34px;
    font-weight: 600;
    letter-spacing: -0.01em;
    color: var(--app-text);
  }
}
.sk-tabs {
  display: flex;
  flex-wrap: nowrap;
  flex: none;
  gap: 16px;
  min-width: 0;
}
.sk-tab {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 32px;
  padding: 0;
  border: 0;
  border-bottom: 2px solid transparent;
  border-radius: var(--dcs-radius-xs);
  background: transparent;
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  font-family: inherit;
  font-weight: 400;
  line-height: 1.2;
  white-space: nowrap;
  cursor: pointer;

  &.is-on {
    border-bottom-color: var(--el-color-primary);
    color: var(--app-text);
    font-weight: 600;
  }
}
.sk-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: 14px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sk-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.sk-search {
  flex: 1 1 200px;
  min-width: 0;
  max-width: 320px;
}
.sk-count {
  margin-left: auto;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.sk-note {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.sk-state {
  margin: 0;
  padding: 12px;
  border: 1px dashed var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.sk-guide {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  padding: 16px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;

  h3 {
    margin: 0;
    font-size: 15px;
    line-height: 1.4;
    font-weight: 600;
  }
  p {
    margin: 0;
    color: var(--app-muted);
  }
}
.sk-error {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  margin: 0;
  padding: 12px;
  border: 1px solid var(--el-color-danger);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  font-size: var(--dcs-font-xs);

  b {
    color: var(--app-text);
  }
  p {
    margin: 0;
    color: var(--app-muted);
    overflow-wrap: anywhere;
  }
}
.sk-foot {
  margin: 4px 0 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
@media (max-width: 640px) {
  .sk {
    padding: 12px;
  }
  .sk-hd h1 {
    font-size: 20px;
    line-height: 28px;
  }
  .sk-tab {
    min-height: 44px;
    min-width: 44px;
  }
  .sk-search {
    flex-basis: 100%;
    max-width: none;
  }
  .sk-count {
    margin-left: 0;
  }
  .sk-bar :deep(.el-button) {
    min-height: 44px;
  }
}
</style>
