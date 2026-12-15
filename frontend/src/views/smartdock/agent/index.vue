<template>
  <div class="agent-ws" :style="{ '--notice-h': noticeHeight }">
    <!-- 批3.6：工作台壳只剩一条顶栏——会话区整体复用 AssistantWorkspace 积木（本页对话，不再跳转） -->
    <header class="ag-top">
      <!-- 平台转向 Q12（2026-12-14）：进了子页（业务模块 / 部署形态 / 能力中心 / 自动化）品牌后面跟「/ 子页名」，
           照板图 mock-manage-go 的「工作台 / 业务模块」——左栏不动，靠这里知道自己在哪一页 -->
      <span class="brand">
        <BrandMark :size="22" /> 智能体工作台
        <template v-if="subViewName">
          <span class="crumb-sep" aria-hidden="true">/</span>
          <span class="crumb-cur" aria-current="page">{{ subViewName }}</span>
        </template>
      </span>
      <span class="sp"></span>
      <!-- Q5-1 手机档（板 图 Q5-2）：≤992 左栏变抽屉，顶栏必须留一个常驻「历史会话」入口 -->
      <button class="tb-btn hist-btn" type="button" @click="wsRef?.openSide()"><IconSpan name="history" :size="13" /> 历史会话</button>
      <!-- 平台转向 Q12（2026-12-14）：两个完整产品、一个登录——这里只叫「进入企业后台」，回到上次在后台停留的页面；
           按旧后台菜单权限显示，一个后台菜单都没有的人看不到。 -->
      <button v-if="canEnterBackend" class="tb-btn back-btn" type="button" title="进入企业后台" aria-label="进入企业后台" @click="goBackend">
        <IconSpan name="arrow-up-right" :size="13" /><span class="tb-tx">进入企业后台</span><span class="tb-tx-m">企业后台</span>
      </button>
    </header>

    <!-- 平台转向 B5（2026-12-14）：账号还在用出厂默认密码时的软提示条（可关、不拦路）；旧后台同一条挂在 AppMain -->
    <DefaultPwdNotice />
    <!-- 平台转向 §3.4.5（2026-12-14）：计费模块关着时的提示条（计费类限额不生效、联网日限额仍生效）；
         设置页与用量页同一条。三条提示条的高度由 --notice-h 统一扣（见下方 .dcs-as-session） -->
    <BillingClosedNotice />

    <div v-if="deepLinkError" class="ag-alert" role="alert">
      <span>{{ deepLinkError }}</span>
      <button class="ag-alert-x" type="button" aria-label="关闭提示" @click="deepLinkError = ''">×</button>
    </div>

    <AssistantWorkspace ref="wsRef" variant="agent" :no-model="noModel">
      <!-- 进门内容分两段：标题在输入框上方、技能条在输入框下方（原型 D3 的顺序）。
           两段都只在空态渲染（积木 agEmpty 判据），会话一开始就整块让位。 -->
      <template #intro>
        <!-- 平台转向 STEP 3：没接入模型（新单位的常态）——换成引导，不留一个发不出去的空输入框 -->
        <NoModelGuide v-if="noModel" :can-configure="canConfigureModel" :can-enter-backend="canEnterBackend" @configure="goConfigureModel" @backend="goBackend" @refresh="refreshModelGate" />
        <div v-else class="ag-dcol">
          <h1 class="ag-h1">今天帮你做点什么</h1>
          <p class="ag-sub">选一张卡，或直接说要做的事；@ 带文件、/ 调技能。卡片只帮填进输入框，不会自动发送。</p>
        </div>
      </template>

      <!-- 打开着旧会话时没模型：输入框原位换一条说明（紧凑版引导），不留一个没有解释的空底栏 -->
      <template #no-model>
        <NoModelGuide v-if="noModel" compact :can-configure="canConfigureModel" :can-enter-backend="canEnterBackend" @configure="goConfigureModel" @backend="goBackend" @refresh="refreshModelGate" />
      </template>

      <template #intro-foot>
        <!-- 没模型时技能条不渲染：点 chips 只会往一个收起的输入框里填字 -->
        <div v-if="!noModel" class="ag-dcol">
          <section class="ag-chips-wrap" aria-label="建议任务">
            <div v-if="cando.length" class="ag-cards">
              <button
                v-for="s in cando"
                :key="s.id"
                type="button"
                class="ag-card"
                :aria-label="`用「${s.name}」开个头：${s.desc}`"
                :title="s.desc ? `${s.name}：${s.desc}` : s.name"
                @click="pick(s)"
                @mouseenter="onCardEnter(s)"
                @mouseleave="onCardLeave(s)"
              >
                <span class="ag-card-ico" aria-hidden="true">{{ s.name.slice(0, 1) }}</span>
                <span class="ag-card-main">
                  <span class="ag-card-title">{{ s.name }}</span>
                  <span v-if="s.desc" class="ag-card-desc">{{ s.desc }}</span>
                </span>
                <IconSpan class="ag-card-go" name="arrow-right" :size="13" />
              </button>
            </div>
            <p v-else class="ag-strip-empty">{{ stripEmptyText }}</p>
            <!-- 坏数据只在真有坏的时候说一句；没有就一个字都不占 -->
            <p v-if="skillFailed > 0" class="ui-error ag-strip-warn">
              技能库里有 {{ skillFailed }} 个加载失败，已按其余技能继续——多半是那条数据的「名称」或「说明」为空。
            </p>
            <p class="ag-chips-meta">
              技能库 · {{ catalog.length }} 个技能 ·
              <button type="button" class="ag-chips-more" @click="go('/agent/caps?s=skills')">全部技能 →</button>
            </p>
          </section>
        </div>
      </template>
    </AssistantWorkspace>

    <!-- 助手域 toast：容器只挂在壳层抽屉里（components/Assistant/index.vue），本页是不套壳的独立分区——
         2026-12-03 G11 量测实测 /agent 上容器 0 个，共享代码的 pushToast（翻到头/失败/忙的回执）全被丢掉。
         挂在本页而不是 AssistantWorkspace 积木上：/ai/assistant 会话页在壳内已有抽屉那一份，再挂会一条提示显示两遍 -->
    <assistant-toasts />
  </div>
</template>

<script setup lang="ts">
/**
 * 智能体工作台（批3.6 主题化）：壳=顶栏（品牌/审计/进入企业后台）+ 会话工作区公共积木。
 * 批3 的进门页（静态三卡/额度卡/跨页交接）已退役；批3.6 再把「能做什么」从 6 张收到 3 张，
 * 版式对齐原型 D3：标题 + 一句话 → 输入框 → 技能条（3 张卡，289×153）。
 * - 对话在本页进行，会话区 100% 复用 AssistantWorkspace——有什么能力两边同源；
 * - 三张卡两路真实取数：/skills/recent（你最近用过）∪ /skills（技能库），每卡标出处；
 * - 左栏对齐 ZCode 极简（新任务 / 自动化 / 能力中心 / 扩展市场 / 会话时间线 / 用户设置），业务与后台管理入口回企业后台；
 * - 权限自检沿用批3（agentws:workspace:use）。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router';
import BrandMark from '@/components/BrandMark.vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import AssistantWorkspace from '@/components/Assistant/AssistantWorkspace.vue';
import AssistantToasts from '@/components/Assistant/AssistantToasts.vue';
import DefaultPwdNotice from '@/components/PwdChangeGate/DefaultPwdNotice.vue';
import { showDefaultPwdNotice } from '@/components/PwdChangeGate/pwdChangeFlag';
import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue';
import { shouldShowBillingNotice } from '@/components/BillingClosedNotice/billingNotice';
import { useUserStore } from '@/store/modules/user';
import { usePermissionStore } from '@/store/modules/permission';
import { useModuleStore } from '@/store/modules/module';
import { NOT_FOUND_ROUTE_PATH } from '@/router';
import { BACKEND_HOME_PATH, hasBackendMenus, readBackendPath } from '@/utils/workspaceNav';
import { getConversationByThread, getAssistantStatus } from '@/api/smartdock/assistant';
import { buildSkillDraft, shouldGhostOnHover } from './prefill';
import { agentSubviewLabel, isAgentNavTarget } from './agentNav';
import { canConfigureModels, modelGateOf, routeReachable } from './modelGate';
import NoModelGuide from './NoModelGuide.vue';
import { setWorkspaceSnapshot, takePendingSkill, takeWorkspaceSnapshot } from './bridge';
import { useSkillStrip, type SkillCandoRow } from './skillStrip';
import { unwrap } from '@/components/Assistant/util';

const router = useRouter();
const route = useRoute();
const userStore = useUserStore();
const moduleStore = useModuleStore();
const wsRef = ref<InstanceType<typeof AssistantWorkspace>>();

/** 技能条（Q5）：三路取数、合并、空态文案都在 useSkillStrip；模块开关后自动重读 */
const { cando, stripEmptyText, skillFailed, catalog, load: loadSkillStrip, followModuleChanges } = useSkillStrip();
followModuleChanges();
/** 通知深链落地失败（会话被归档/清理）：页内常驻提示，不靠一闪而过的 toast */
const deepLinkError = ref('');

const allowed = computed(() => userStore.permissions.includes('*:*:*') || userStore.permissions.includes('agentws:workspace:use'));
/**
 * Q12：「进入企业后台」按旧后台菜单权限显示——一个后台菜单都没有的人看不到这个按钮。
 * 取 topbar 路由（后端按权限下发的菜单树）。不能取 defaultRoutes：那一份是「常量路由 + 菜单」拼起来的，
 * 永远带着首页 / 个人中心这些前端写死的路由，拿它判就人人可见。
 */
const canEnterBackend = computed(() => hasBackendMenus(usePermissionStore().getTopbarRoutes()));
/** 平台转向 Q12：顶栏面包屑的子页名（/agent 本身为空串，不显示「/」） */
const subViewName = computed(() => agentSubviewLabel(route.path));
/** 平台转向 B5：默认密码软提示条现在占不占位——与组件同一个判断 */
const pwdNotice = computed(() => showDefaultPwdNotice(userStore));
/** 平台转向 §3.4.5：计费模块关着时的提示条占不占位——与组件同一个判断（纯函数），这里只用来扣高度 */
const billingNotice = computed(() =>
  shouldShowBillingNotice({
    loaded: moduleStore.loaded,
    moduleKeys: moduleStore.modules.map((m) => m.moduleKey),
    billingEnabled: moduleStore.isEnabled('billing')
  })
);
/** 顶栏下面的提示条一共多高（每条 34px）：深链落地失败 / 默认密码 / 计费关闭，三条可叠加 */
const noticeHeight = computed(
  () => `${((deepLinkError.value ? 1 : 0) + (pwdNotice.value ? 1 : 0) + (billingNotice.value ? 1 : 0)) * 34}px`
);

/**
 * 平台转向 STEP 3（2026-12-14）：没接入模型时进门页换成引导。
 * 新单位建出来就是没模型的；此前本页不看 modelConfigured，给的是一个发不出去的空输入框。
 * 只认 enabled && !modelConfigured 这一种（助手被管理员整体关掉是另一回事，沿用原有提示）。
 */
const modelGate = ref<ReturnType<typeof modelGateOf>>('unknown');
const noModel = computed(() => modelGate.value === 'no-model');
async function refreshModelGate() {
  try {
    const status = unwrap<{ enabled?: boolean; modelConfigured?: boolean | null }>(await getAssistantStatus());
    modelGate.value = modelGateOf(status);
  } catch {
    // 状态读不出来保留上一次状态（从未读到过时才是 unknown）；不能把「不知道」说成「没模型」
  }
}
/** 这个人到不到得了这个地址（按后台菜单权限判）；工作台自己的地址不用问菜单权限 */
function reach(to: string): boolean {
  if (isAgentNavTarget(to)) return true;
  try {
    return routeReachable(router.resolve(to), NOT_FOUND_ROUTE_PATH);
  } catch {
    return false;
  }
}
/**
 * 能不能自己接模型：后端写接口按权限点放行（smartdock:ai:add / edit），这里问同一套权限——
 * 不再按部署形态 owner 猜（升级兜底库里 owner 未必有写权限，会造出点了 403 的死按钮）；
 * 页面本身到不了时也不摆按钮。
 */
const canConfigureModel = computed(() => canConfigureModels(userStore.permissions) && reach('/tenant/ai-config'));
function goConfigureModel() {
  void router.push('/tenant/ai-config');
}

/**
 * 悬停预填（拍板 2026-11-04 题一甲 / 题二甲 / 题四甲；同日用户反馈改灰色半透明幽灵字）：
 * - 句子 = 「用「技能名」帮我：」+ 技能自己的描述（题二甲：不吃第二份手写文案）
 * - 悬停只写进 placeholder（灰字幽灵层，学 WorkBuddy 观感）：真值仍为空、发不出去；
 *   框里有字时占位层不显示，用户输入天然不受碰
 * - 点击 = 整段替换成真文本（学 ZCode），深色可编辑
 * - 手机档（无 hover）不做悬停预填，点一下就是预填（题四·手机档口径）
 */
const hoverFrom = ref<string | null>(null);

function sentenceOf(s: SkillCandoRow): string {
  return buildSkillDraft(s.name, s.desc);
}
function canHoverPrefill(): boolean {
  return typeof window.matchMedia === 'function' ? window.matchMedia('(hover: hover)').matches : false;
}
function draftNow(): string {
  return wsRef.value?.draftText ?? '';
}

function onCardEnter(s: SkillCandoRow) {
  if (!canHoverPrefill()) return;
  // 框里有用户打的字 → 只高亮卡片，灰字层也不换（占位层反正不显示，判空只为干净）
  if (!shouldGhostOnHover(draftNow())) return;
  hoverFrom.value = s.id;
  wsRef.value?.setGhostText(sentenceOf(s));
}

function onCardLeave(s: SkillCandoRow) {
  if (!canHoverPrefill()) return;
  // 从 A 卡滑到 B 卡时，A 的 leave 可能晚于 B 的 enter——只撤自己那张卡的灰字
  if (hoverFrom.value !== s.id) return;
  wsRef.value?.setGhostText(null);
  hoverFrom.value = null;
}

function pick(s: SkillCandoRow) {
  wsRef.value?.setGhostText(null);
  hoverFrom.value = null;
  wsRef.value?.setDraft(sentenceOf(s));
  wsRef.value?.focusComposer();
}

function go(path: string) {
  router.push(path);
}

/** 进企业后台：回上次停留的页面（页面已经不在了——模块关了 / 没权限 / 是外链——就回工作台首页） */
function goBackend() {
  const last = readBackendPath();
  let target = BACKEND_HOME_PATH;
  if (last && !last.startsWith('http')) {
    try {
      const resolved = router.resolve(last);
      const leaf = resolved.matched[resolved.matched.length - 1];
      if (leaf && leaf.path !== NOT_FOUND_ROUTE_PATH && !resolved.name?.toString().startsWith('NotFound')) {
        target = last;
      }
    } catch {
      /* 解析不了就回首页 */
    }
  }
  router.push(target);
}

/** 去设置页时记下当前会话与草稿（2026-11-05 A3）：回来能接上，不用网址参数。
 *  只记去 /agent/settings 这一跳；去业务系统不记（免得回来被旧快照拉回旧会话）。 */
onBeforeRouteLeave((to) => {
  if (to.path === '/agent/settings') {
    setWorkspaceSnapshot({
      threadId: wsRef.value?.currentThreadId ?? '',
      draft: wsRef.value?.draftText ?? '',
      // 题7②：连标题一起带走——首屏 50 条外的旧会话回来时列表找不到行，不能叫「新会话」
      title: wsRef.value?.currentTitle ?? ''
    });
  }
});

/** 能力中心 / 设置页「试一句」回来：先恢复会话与草稿，再填这句。
 *  「框里有字」必须排除我们自己刚恢复的旧草稿——点「试一句」本身就是明确选择；
 *  那字如果是出发前的自己，再问一遍「要不要换」就自相矛盾（三审 P1：选「保留原样」还会把这句静默丢掉）。
 *  只有往返窗口里用户新打的字才问。 */
async function applyHandoff() {
  const pending = takePendingSkill();
  const snap = takeWorkspaceSnapshot();
  // 没有快照（直开设置页/停留过久）时用单例里还在的会话兜底：标题与左栏高亮不掉回「新会话」
  const threadId = snap?.threadId || (wsRef.value?.hasSession ? wsRef.value.currentThreadId : '');
  try {
    if (threadId) {
      await wsRef.value?.restoreSession(threadId, snap?.draft, snap?.title);
    }
  } catch {
    // 会话没接上不影响下面填句子
  }
  if (!pending) {
    return;
  }
  const sentence = buildSkillDraft(pending.name, pending.desc);
  const current = draftNow().trim();
  const restored = (snap?.draft ?? '').trim();
  if (current && current !== restored && current !== sentence.trim()) {
    try {
      await ElMessageBox.confirm(`输入框里已经有字了，要换成「${pending.name}」这句吗？`, '换成这句？', {
        confirmButtonText: '换成这句',
        cancelButtonText: '保留原样',
        type: 'warning'
      });
    } catch {
      return;
    }
  }
  wsRef.value?.setDraft(sentence);
  wsRef.value?.focusComposer();
}

onMounted(async () => {
  // 独立分区不进动态路由，权限在这里自检；未授权统一进 /403 说明页（保留业务壳层）
  if (!allowed.value) {
    router.replace('/403');
    return;
  }
  // 交接与技能目录并行（三审 J）：慢网恢复/等确认时，技能条照常出，不空转
  const handoff = applyHandoff().catch(() => {});
  // 深链取会话也提前发出去（不等技能目录）：慢网时三件事并行，不串成一条长队
  const deep = fetchDeepLink().catch(() => null);
  // 技能条三路请求由 useSkillStrip 发出（它自己处理失败态，不抛）
  void loadSkillStrip();
  // 没接入模型时进门页要换成引导（平台转向 STEP 3）：同样并行，不用等
  void refreshModelGate();
  await handoff;
  // 自动化通知深链 /agent?thread=…：最后应用，覆盖交接恢复的会话
  await applyDeepLink(await deep);
});

interface DeepLinkRow {
  id: number | string;
  threadId: string;
  title: string | null;
  lastMessageTime: string;
  status: string;
}

function deepLinkThread(): string {
  return String(route.query.thread ?? '').trim();
}

async function fetchDeepLink(): Promise<DeepLinkRow | null> {
  const thread = deepLinkThread();
  if (!thread) return null;
  const res = await getConversationByThread(thread);
  const row = ((res as unknown as { data?: DeepLinkRow })?.data ?? null) as DeepLinkRow | null;
  // 批A三审 P2：返回时 query 已又变过（连点两次）——旧 row 不许覆盖新深链
  if (row && row.threadId !== deepLinkThread()) return null;
  return row;
}

/**
 * 通知深链（2026-11-05 自动化批·题5 甲）：按 threadId 取会话再打开。
 * 不走 restoreSession（它要求会话已在首屏 50 条里，且会被"用户已选别的会话"守卫拦下）。
 * - 成功后才抹掉 ?thread=：取不到时保留地址，刷新还能再试（先 replace 会让链接一刷就丢）
 * - 打开失败只由 openConversation 自己提示一次，这里不再叠第二个 toast
 */
/** 批 A Q3：/agent 有了 children 后，从自动化视图点「查看会话」回来不再重挂本页——
 *  深链 ?thread= 的应用从只靠 onMounted 改为同时监听 query 变化（首挂仍走 onMounted，
 *  这里只接管“已挂载状态下出现的新深链”；applyDeepLink 成功后 replace 清 query，不会回环）。 */
watch(
  () => String(route.query.thread ?? ''),
  (t, old) => {
    if (t && t !== old) {
      void fetchDeepLink()
        .then(applyDeepLink)
        .catch(() => null);
    }
  }
);

async function applyDeepLink(row: DeepLinkRow | null) {
  if (!deepLinkThread()) return;
  if (!row) {
    // 深链落地失败：页内提示兜底（不靠 toast——它 3 秒就没了，用户可能还没反应过来）
    // 文案压到 24 字内：手机档 390 也不折行，提示条高度才敢写死 34px
    deepLinkError.value = '这条结果会话没打开（可能已被清理），刷新再试。';
    return;
  }
  await wsRef.value?.openConversation(row as never);
  router.replace({ path: '/agent' });
}
</script>

<style lang="scss" scoped>
/* 壳层口径：--app-chrome 归零（无业务壳页头），积木高度扣顶栏 48px；双肤沿用批3 令牌 */
.agent-ws {
  --bd: rgba(13, 13, 13, 0.1);
  /* Q5-1（ZCode 口径）：主区 #f8f8f8 平铺，不再 #fafafa 的「白到看不出灰」 */
  --bg: #f8f8f8;
  --panel: #ffffff;
  --text: #0d0d0d;
  --mut: #52525b;
  --faint: #6b6b6b;
  --acc: #0d0d0d;
  --acc-txt: #ffffff;
  /* 提示条用的警示色（深度链落地失败）：亮档用深琥珀，深档换亮一档才读得清 */
  --warn: #9a6700;
  --app-chrome: 0px;
  /* Q5-1（板 图 Q5-1）：输入框 16px 圆角。只在本页覆盖——业务会话页仍用
     2026-12-07 预览页 02B 拍的 32px squircle（ZCode 真源码值），两处各有各的依据 */
  --dcs-radius-squircle: 16px;
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--bg);
  color: var(--text);
}
/* T7 深色：跟 T7 深皮肤的面板/画布/描边（2026-11-04 三审 P2） */
html[data-skin='t7'].dark .agent-ws {
  --bd: #333333;
  --bg: #101010;
  --panel: #242424;
}
html.dark .agent-ws {
  --bd: rgba(255, 255, 255, 0.12);
  --bg: #0a0a0a;
  --panel: #1b1b1b;
  --text: #e9ebee;
  --mut: #a8adb5;
  --faint: #8d929a;
  --acc: #e9ebee;
  --acc-txt: #17191c;
  --warn: #d4a72c;
}

/* 顶栏：字号 12/14、间距 4/8/12、圆角 4/8，全部对齐 dcs-tokens 六档（原 13.5px/650/6px/30px 在档外） */
.ag-top {
  flex: none;
  height: 48px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  border-bottom: 1px solid var(--bd);
  background: var(--bg);
  font-size: 13px;
}
.brand {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  font-weight: 600;
  white-space: nowrap;
}
.sp {
  flex: 1;
}
/* 平台转向 Q12：品牌后面的「/ 子页名」——分隔符压暗、子页名转正（板图 mock-manage-go 的「工作台 / 业务模块」） */
.crumb-sep {
  margin: 0 2px 0 0;
  color: var(--faint);
  font-weight: 400;
}
.crumb-cur {
  color: var(--text);
  font-weight: 500;
}
/* 顶栏按钮 ZCode 口径：ghost（无边框、28px 高、hover 才浮一层底），降低顶栏描边密度 */
.tb-btn {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 28px;
  padding: 0 8px;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  background: transparent;
  color: var(--mut);
  font-family: inherit;
  font-size: 12px;
  white-space: nowrap;
  flex-shrink: 0;
  cursor: pointer;
}
.tb-btn:hover {
  background: var(--app-raised);
  color: var(--text);
}
/* ≤480：品牌 + 「历史会话」+「企业后台」已经占满一行，子页名让位（页面自己有大标题）；
   2026-12-14 真机 390 目检：品牌折成「智能体工作 / 台」、按钮文字折成两行 */
@media (max-width: 480px) {
  .ag-top .crumb-sep,
  .ag-top .crumb-cur {
    display: none;
  }
}
/* 手机档顶栏只留「品牌 + 历史会话 + 企业后台」（板 图 Q5-2）：桌面档左栏常驻，
   不需要历史按钮；≤992 左栏变抽屉后它是打开抽屉的入口。审计等次要按钮让位（390 放不下四个），
   但进企业后台的出口不能整块消失（移动端没有第二个显式出口）：2026-12-11 批2 审查 P1 起改成
   图标钮常驻；2026-12-14 平台转向起文字换成短标签「企业后台」（光一个箭头看不出是去哪），审计仍从设置页分节进。 */
.hist-btn {
  display: none;
}
.tb-tx-m {
  display: none;
}
@media (max-width: 992px) {
  .hist-btn {
    display: inline-flex;
  }
  .ag-top .tb-btn:not(.hist-btn):not(.back-btn) {
    display: none;
  }
  .ag-top .back-btn .tb-tx {
    display: none;
  }
  .ag-top .back-btn .tb-tx-m {
    display: inline;
  }
  /* 非空会话的标题条里还有一个「历史会话」，与顶栏重复——agent 壳只留顶栏那个 */
  .agent-ws :deep(.main-hd .side-toggle) {
    display: none;
  }
}

/* 深链落地失败的页内提示：一条安静的通栏，不抢会话区的注意力。
   高度固定 34px（文案压在一行内），会话区按 48+34 扣，和顶栏口径一致 */
.ag-alert {
  flex: none;
  height: 34px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  border-bottom: 1px solid var(--bd);
  background: var(--panel);
  color: var(--warn, #9a6700);
  font-size: 12px;
  white-space: nowrap;
  overflow: hidden;
}
.ag-alert-x {
  margin-left: auto;
  border: 0;
  background: none;
  color: var(--mut);
  font-size: 14px;
  line-height: 1;
  cursor: pointer;
}
.ag-alert-x:hover {
  color: var(--text);
}

/* 积木占满余高（扣顶栏）。提示条的高度不再按组合写死（原来 has-alert / has-pwd / 两条同时 三种）——
   平台转向 §3.4.5 起顶栏下最多三条（深链失败 / 默认密码 / 计费关闭），统一由 --notice-h 扣：
   页面按「几条 × 34px」算好写在这个变量里，加第四条时只改页面那一处 */
.agent-ws :deep(.dcs-as-session) {
  height: calc(100vh - 48px - var(--notice-h, 0px));
  height: calc(100dvh - 48px - var(--notice-h, 0px));
}

/* 进门内容：与输入框同一条列几何。Q5-1 给工作台固定 672（Composer 的 col-max 属性写宿主变量），
   标题与 chips 同宽；业务会话页仍走原来的 900/1080 响应式档。 */
.ag-dcol {
  width: 100%;
  max-width: var(--dcs-col-max, 672px);
  margin-inline: auto;
  /* Q5-1：工作台基准字号 14（13 只留给 chips 的元信息/次要说明） */
  font-size: 14px;
}
.ag-h1 {
  margin: 0;
  /* 平台转向 Q1 暖纸精修（2026-12-14 视觉板按推荐落地）：进门主标题 26 → 34px，字距收紧一档
     （-0.02em），行高按 1.3 倍跟到 44。34px 是登记在 dcs-tokens.scss 的展示级令牌（专用，不是第七档）；
     手机档在文件末尾的媒体查询里回落到 20px。 */
  font-size: var(--dcs-font-display);
  line-height: 44px;
  font-weight: 500;
  letter-spacing: -0.02em;
  text-align: center;
}
.ag-sub {
  margin: 8px 0 0;
  font-size: 14px;
  line-height: 20px;
  color: var(--mut);
  text-align: center;
}

/* 建议卡（ZCode 参考模仿 Q1-1）：四张等宽小卡，点一下只把话填进输入框、不自动发送。
   暖纸底沿用工作台令牌：白卡面 + 1px 描边 + 陶土首字方块，悬停只提边框与底色，不加辉光。 */
.ag-chips-wrap {
  margin-top: 16px;
}
.ag-cards {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}
.ag-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  min-height: 106px;
  padding: 12px 12px 10px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  color: var(--text);
  font-family: inherit;
  font-size: 14px;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.16s,
    background-color 0.16s;
}
.ag-card:hover {
  border-color: var(--text);
  background: var(--bg);
}
.ag-card-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  flex: none;
  border-radius: 8px;
  background: var(--app-accent-soft, #f4e7e1);
  color: var(--app-accent, #b5552f);
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
}
html.dark .ag-card-ico {
  background: var(--app-accent-soft, #3a2b25);
  color: var(--app-accent, #e7b199);
}
.ag-card-main {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}
.ag-card-title {
  font-size: 14px;
  font-weight: 600;
  line-height: 20px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ag-card-desc {
  display: -webkit-box;
  overflow: hidden;
  color: var(--mut);
  font-size: 12px;
  line-height: 17px;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  line-clamp: 2;
}
.ag-card-go {
  align-self: flex-end;
  margin-top: auto;
  color: var(--faint);
  transition: transform 0.16s, color 0.16s;
}
.ag-card:hover .ag-card-go {
  color: var(--text);
  transform: translateX(2px);
}
.ag-chips-meta {
  margin: 10px 0 0;
  text-align: center;
  font-size: 12px;
  color: var(--faint);
}
.ag-chips-more {
  padding: 0;
  border: 0;
  background: none;
  color: var(--text);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  text-decoration: underline;
  text-underline-offset: 2px;
}
/* Q3=乙：安静一条横条，不抢输入框的视觉重心（底色/字号全走 .ui-error 共用口径） */
.ag-strip-warn {
  margin-top: 12px;
  text-align: center;
}
.ag-strip-empty {
  margin: 12px 0 0;
  font-size: 13px;
  color: var(--faint);
  text-align: center;
}

.agent-ws :is(button, [role='button']):focus-visible {
  outline: 2px solid var(--text);
  outline-offset: 2px;
}

@media (max-width: 992px) {
  /* Q8-B（照 ZCode 手机网页）：顶栏 44，主区高度按 44 扣 */
  .ag-top {
    height: 44px;
    padding: 0 10px;
  }
  .hist-btn,
  .ag-top .back-btn {
    min-height: 32px;
    height: 32px;
  }
  .agent-ws :deep(.dcs-as-session) {
    height: calc(100vh - 44px - var(--notice-h, 0px));
    height: calc(100dvh - 44px - var(--notice-h, 0px));
  }
  .ag-h1 {
    font-size: 20px;
    line-height: 26px;
  }
  /* Q8-B/Q10-1：手机档正文列左右 16（390 → 358），对齐 ZCode；输入壳另由
     Composer 给 8px（390 → 374），标题不再按旧的 24px 猜 */
  .ag-dcol {
    padding: 0 16px;
  }
  .ag-cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ag-card {
    min-height: 98px;
  }
}
</style>
