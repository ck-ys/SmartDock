<template>
  <nav class="asn" aria-label="工作台导航">
    <template v-for="g in groups" :key="g.name">
      <template v-if="g.rows.length">
        <div class="asn-grp">{{ g.name }}</div>
        <button
          v-for="row in g.rows"
          :key="row.key"
          type="button"
          class="asn-row"
          :class="{ on: activeKey === row.key }"
          :aria-current="activeKey === row.key ? 'page' : undefined"
          :title="row.title"
          @click="go(row)"
        >
          <IconSpan :name="row.icon" :size="15" />
          <span class="asn-label">{{ row.label }}</span>
          <span v-if="row.count !== null" class="asn-count">{{ row.count }}</span>
        </button>
      </template>
    </template>
  </nav>
</template>

<script setup lang="ts">
/**
 * 智能体工作台左栏的四组导航（平台转向 Q12，板图 mock-home / mock-manage-go）：
 * 能力 / 业务 / 扩展 / 管理。行有哪些、去哪、亮哪行全在 agentNav.ts（纯函数、有单测）；
 * 这里只做三件事——取计数、判「旧后台页面到不到」、跳转后通知外层收起手机抽屉。
 * 左栏的会话列表不在这个组件里（仍在 AssistantWorkspace 的 .side-body 上半段）。
 */
import { computed, onMounted, reactive } from 'vue';
import { useRouter } from 'vue-router';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { NOT_FOUND_ROUTE_PATH } from '@/router';
import { useUserStore } from '@/store/modules/user';
import { useModuleStore } from '@/store/modules/module';
import { useDeploymentStore } from '@/store/modules/deployment';
import { getAssistantSkillCatalog, getAssistantToolCatalog, listAssistantMcpMembers, listAssistantMcpServers } from '@/api/smartdock/assistant';
import { listAutomations } from '@/api/smartdock/assistant/automation';
import { useOnModuleChange } from '@/composables/useModuleChange';
import { activeNavKey, buildAgentNav, canSeeCaps, isAgentNavTarget, type AgentNavGroups, type AgentNavRow, type CapKey } from './agentNav';

const emit = defineEmits<{ navigate: [] }>();

const router = useRouter();
const userStore = useUserStore();
const moduleStore = useModuleStore();
const deploymentStore = useDeploymentStore();

const counts = reactive<Partial<Record<CapKey, number | null>>>({});

const can = (p: string) => userStore.permissions.includes('*:*:*') || userStore.permissions.includes(p);

/** 旧后台页面按菜单权限判到不到（与「进入企业后台」同一口径）；工作台自己的地址不用问 */
function reach(to: string): boolean {
  if (isAgentNavTarget(to)) return true;
  try {
    const resolved = router.resolve(to);
    const leaf = resolved.matched[resolved.matched.length - 1];
    return !!leaf && leaf.path !== NOT_FOUND_ROUTE_PATH && !resolved.name?.toString().startsWith('NotFound');
  } catch {
    return false;
  }
}

const nav = computed<AgentNavGroups>(() =>
  buildAgentNav({
    mode: deploymentStore.mode,
    ctx: { isOwner: deploymentStore.vo?.owner === true, isSuperAdmin: userStore.permissions.includes('*:*:*') },
    permissions: userStore.permissions,
    counts,
    openModules: moduleStore.loaded ? moduleStore.enabledCount : null,
    totalModules: moduleStore.modules.length,
    marketReady: true,
    reach
  })
);

const groups = computed(() => [
  { name: '能力', rows: nav.value.capability },
  { name: '业务', rows: nav.value.business },
  { name: '扩展', rows: nav.value.extension },
  { name: '管理', rows: nav.value.manage }
]);

const activeKey = computed(() => {
  const s = router.currentRoute.value.query.s;
  return activeNavKey(router.currentRoute.value.path, Array.isArray(s) ? s[0] : s);
});

/** 计数只给便宜的四项（一次一个清单接口）；任何一项失败就不显示那一位，不报错不打扰 */
async function loadCounts() {
  if (canSeeCaps(userStore.permissions)) {
    void getAssistantSkillCatalog()
      .then((res: unknown) => {
        counts.skills = ((res as { data?: unknown[] })?.data ?? []).length;
      })
      .catch(() => {
        counts.skills = null;
      });
    void getAssistantToolCatalog()
      .then((res: unknown) => {
        counts.tools = ((res as { data?: unknown[] })?.data ?? []).length;
      })
      .catch(() => {
        counts.tools = null;
      });
    // 与能力中心页同口径：有配置权看全部服务，成员只看挂给自己的
    const mcpCall = can('smartdock:assistant:config') ? listAssistantMcpServers() : listAssistantMcpMembers();
    void mcpCall
      .then((res: unknown) => {
        counts.mcp = ((res as { data?: unknown[] })?.data ?? []).length;
      })
      .catch(() => {
        counts.mcp = null;
      });
  }
  if (can('smartdock:assistant:automation')) {
    void listAutomations()
      .then((res: unknown) => {
        counts.automation = ((res as { data?: unknown[] })?.data ?? []).length;
      })
      .catch(() => {
        counts.automation = null;
      });
  }
}
onMounted(loadCounts);
// 模块开关后重读计数（Q5）：关闭模块的技能由后端 /assistant/skills 过滤，
// 左栏原来只在挂载时读一次——别的标签页关了模块，「技能 N」要刷新才变
useOnModuleChange(loadCounts);

function go(row: AgentNavRow) {
  emit('navigate');
  void router.push(row.to);
}
</script>

<style lang="scss" scoped>
/* 圆角 8、14px 沿用积木里原 .ag-nav（工作台 Q5 基准）；行高 30px、选中底与左条走色板令牌（见 .asn-row.on）。
   组头与积木的 .grp 分组头同一档（小字、左缩进 6），所以组头比下面的图标略靠左——板图 mock-home 就是这样。 */
.asn {
  display: flex;
  flex-direction: column;
}
.asn-grp {
  display: flex;
  align-items: center;
  gap: 5px;
  padding: 10px 6px 4px;
  font-size: 12px;
  color: var(--dcs-text-placeholder);
  user-select: none;
}
.asn-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 30px;
  padding: 0 8px;
  border: 0;
  border-radius: 8px;
  background: none;
  font-family: inherit;
  font-size: 14px;
  font-weight: 400;
  text-align: left;
  color: var(--dcs-text-secondary);
  user-select: none;
  cursor: pointer;
  transition:
    background-color 0.16s,
    color 0.16s;

  &:hover:not(.on) {
    background: var(--el-fill-color-light);
    color: var(--dcs-text-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
  &.on {
    /* 平台转向 Q1 暖纸精修：选中 = 陶土左条 + 软底（令牌随色板 / 明暗走，不写死颜色）。
       左条贴到左栏面板边缘：.side-body 左右内距 8px，所以左移 8。 */
    position: relative;
    background: var(--app-active);
    color: var(--text);
    font-weight: 500;
  }
  &.on::before {
    content: '';
    position: absolute;
    left: -8px;
    top: 6px;
    bottom: 6px;
    width: 2.5px;
    border-radius: 2px;
    background: var(--app-accent);
  }
}
.asn-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.asn-count {
  flex: none;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  color: var(--dcs-text-placeholder);
}
.on .asn-count {
  color: var(--dcs-text-secondary);
}
</style>
