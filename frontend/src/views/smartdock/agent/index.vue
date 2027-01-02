<template>
  <div class="agent-ws" :style="{ '--notice-h': noticeHeight }">
    <!-- 演示模式板 Q7-1（2026-12-24）：演示账号登录时的常驻细条（按账号判断），放在最上面；旧后台同一条挂在 AppMain -->
    <DemoNotice />
    <!-- 平台转向 B5（2026-12-14）：账号还在用出厂默认密码时的软提示条（可关、不拦路）；旧后台同一条挂在 AppMain -->
    <DefaultPwdNotice @confirming-change="pwdNoticeConfirming = $event" />
    <!-- 平台转向 §3.4.5（2026-12-14）：计费模块关着时的提示条（计费类限额不生效、联网日限额仍生效）；
         设置页与用量页同一条。上面这几条提示条（含演示环境细条）的高度由 --notice-h 统一扣（见下方 .dcs-as-session） -->
    <BillingClosedNotice />

    <div v-if="deepLinkError" class="ag-alert" role="alert">
      <span>{{ deepLinkError }}</span>
      <button class="ag-alert-x" type="button" aria-label="关闭提示" @click="deepLinkError = ''">×</button>
    </div>

    <AssistantWorkspace ref="wsRef" variant="agent" :no-model="noModel" :can-enter-backend="canEnterBackend" @enter-backend="goBackend">
      <!-- 进门内容分两段：标题在输入框上方、技能条在输入框下方（原型 D3 的顺序）。
           两段都只在空态渲染（积木 agEmpty 判据），会话一开始就整块让位。 -->
      <template #intro>
        <!-- 平台转向 STEP 3：没接入模型（新单位的常态）——换成引导，不留一个发不出去的空输入框 -->
        <NoModelGuide v-if="noModel" :can-configure="canConfigureModel" :can-enter-backend="canEnterBackend" @configure="goConfigureModel" @backend="goBackend" @refresh="refreshModelGate" />
        <div v-else class="ag-dcol">
          <h1 class="ag-h1">今天帮你做点什么</h1>
          <p class="ag-sub">选一张卡，或直接说要做的事；@ 引用任务、/ 调技能。卡片只帮填进输入框，不会自动发送。</p>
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
            <ModuleEnableGuide
              v-if="moduleUnavailableSkillCount > 0"
              class="ag-enable-guide"
              :count="moduleUnavailableSkillCount"
              noun="技能"
              @enabled="onSkillsEnabled"
            />
            <template v-if="canUseAssistant && visibleCards.length">
              <!-- 5 套主题统一走 homeCardView（中文短句 + 线性图标）；卡片区有「换一批」轮换下一组 -->
              <div class="ag-cards-head">
                <button v-if="canShuffleCards" type="button" class="ag-cards-shuffle" @click="nextCardBatch">
                  <IconSpan name="refresh" :size="12" /> 换一批
                </button>
              </div>
              <div class="ag-cards">
                <button
                  v-for="s in visibleCards"
                  :key="s.id"
                  type="button"
                  class="ag-card"
                  :class="{ 'is-unavailable': !s.available }"
                  :aria-disabled="!s.available"
                  :aria-label="
                    s.available
                      ? `用「${homeCardView(s).title}」开个头：${homeCardView(s).desc}`
                      : `「${homeCardView(s).title}」暂不可用：${s.disabledReason}，点击查看原因`
                  "
                  :title="s.available ? `${homeCardView(s).title}：${homeCardView(s).desc}` : `${homeCardView(s).title}：${s.disabledReason}`"
                  @click="pick(s)"
                  @mouseenter="onCardEnter(s)"
                  @mouseleave="onCardLeave(s)"
                >
                  <span class="ag-card-ico" aria-hidden="true">
                    <IconSpan :name="homeCardView(s).icon" :size="14" />
                  </span>
                  <span class="ag-card-main">
                    <span class="ag-card-title">{{ homeCardView(s).title }}</span>
                    <span v-if="!s.available" class="ag-card-reason">暂不可用 · {{ s.disabledReason }}</span>
                    <span v-else class="ag-card-desc">{{ homeCardView(s).desc }}</span>
                  </span>
                  <span v-if="!s.available" class="ag-card-more">查看原因</span>
                  <IconSpan v-else class="ag-card-go" name="arrow-right" :size="13" />
                </button>
              </div>
            </template>
            <div v-else-if="!canUseAssistant" class="ag-strip-empty" role="status">
              当前账号没有使用 AI 助手的权限——找管理员开通后再试。
            </div>
            <template v-else-if="loading">
              <div class="ag-cards ag-cards-skeleton" aria-busy="true" aria-hidden="true">
                <span v-for="n in 4" :key="n" class="ag-card ag-card-skeleton">
                  <span class="ag-sk-ico" />
                  <span class="ag-sk-line" />
                  <span class="ag-sk-line short" />
                </span>
              </div>
              <p class="ag-strip-empty" role="status">{{ stripEmptyText }}</p>
            </template>
            <div v-else-if="failed" class="ag-strip-error" role="alert">
              <span>{{ stripEmptyText }}</span>
              <button type="button" class="ag-retry" @click="loadSkillStrip()">重试</button>
            </div>
            <p v-else class="ag-strip-empty">{{ stripEmptyText }}</p>
            <!-- 坏数据只在真有坏的时候说一句；没有就一个字都不占 -->
            <p v-if="skillFailed > 0" class="ui-error ag-strip-warn">
              技能库里有 {{ skillFailed }} 个加载失败，已按其余技能继续——多半是那条数据的「名称」或「说明」为空。
            </p>
            <p v-if="canUseAssistant" class="ag-chips-meta">
              技能库 · {{ catalog.length }} 个技能<template v-if="unavailableSkillCount > 0"> · {{ unavailableSkillCount }} 个暂不可用</template> ·
              <button type="button" class="ag-chips-more" @click="go('/agent/settings?s=skills')">全部技能 →</button>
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
import IconSpan from '@/components/Assistant/IconSpan.vue';
import AssistantWorkspace from '@/components/Assistant/AssistantWorkspace.vue';
import AssistantToasts from '@/components/Assistant/AssistantToasts.vue';
import DefaultPwdNotice from '@/components/PwdChangeGate/DefaultPwdNotice.vue';
import { showDefaultPwdNotice } from '@/components/PwdChangeGate/pwdChangeFlag';
import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue';
import { shouldShowBillingNotice } from '@/components/BillingClosedNotice/billingNotice';
import DemoNotice from '@/components/DemoNotice/index.vue';
import { shouldShowDemoNotice } from '@/components/DemoNotice/demoNotice';
import { useUserStore } from '@/store/modules/user';
import { usePermissionStore } from '@/store/modules/permission';
import { useModuleStore } from '@/store/modules/module';
import { NOT_FOUND_ROUTE_PATH } from '@/router';
import { BACKEND_HOME_PATH, hasBackendMenus, readBackendPath } from '@/utils/workspaceNav';
import { getConversationByThread, getAssistantStatus } from '@/api/smartdock/assistant';
import { buildSkillDraft, shouldGhostOnHover } from './prefill';
import { homeCardView } from './homeCardCopy';
import { buildCardPool, cardBatch, nextCardOffset, hasNextCardBatch, sortAvailableFirst } from '@/components/Assistant/homeCards';
import { isAgentNavTarget } from './agentNav';
import { canConfigureModels, modelGateOf, routeReachable } from './modelGate';
import NoModelGuide from './NoModelGuide.vue';
import ModuleEnableGuide from './ModuleEnableGuide.vue';
import { setWorkspaceSnapshot, takePendingSkill, takeWorkspaceSnapshot } from './bridge';
import { useSkillStrip, type SkillCandoRow } from './skillStrip';
import { noticeHeightPx } from './noticeLayout';
import { unwrap } from '@/components/Assistant/util';

const router = useRouter();
const route = useRoute();
const userStore = useUserStore();
const moduleStore = useModuleStore();
const wsRef = ref<InstanceType<typeof AssistantWorkspace>>();

/** 技能条（Q5）：三路取数、合并、空态文案都在 useSkillStrip；模块开关后自动重读 */
const { cando, stripEmptyText, skillFailed, loading: skillLoading, failed: skillFailedState, unavailableCount: unavailableSkillCount, moduleUnavailableCount: moduleUnavailableSkillCount, catalog, load: loadSkillStrip, followModuleChanges } =
  useSkillStrip();
const loading = skillLoading;
const failed = skillFailedState;
followModuleChanges();
/** 保留最近使用和技能目录的轮换顺序，只在当前四张卡内让可用技能靠前。 */
const cardOffset = ref(0);
const cardPool = computed<SkillCandoRow[]>(() =>
  buildCardPool(
    cando.value,
    catalog.value.map((s) => ({ ...s, source: 'catalog' as const, count: 0 }))
  )
);
const visibleCards = computed(() => sortAvailableFirst(cardBatch(cardPool.value, cardOffset.value)));
const canShuffleCards = computed(() => hasNextCardBatch(cardPool.value.length));
watch([catalog, cando], () => {
  cardOffset.value = 0;
});
function nextCardBatch() {
  cardOffset.value = nextCardOffset(cardPool.value.length, cardOffset.value);
}
/** 一键开启模块后重读技能条（可见性来自后端最新状态） */
function onSkillsEnabled() {
  void loadSkillStrip();
}
/** 通知深链落地失败（会话被归档/清理）：页内常驻提示，不靠一闪而过的 toast */
const deepLinkError = ref('');

const allowed = computed(() => userStore.permissions.includes('*:*:*') || userStore.permissions.includes('agentws:workspace:use'));
/** 技能目录接口要 smartdock:assistant:use；没有权限时直接把原因说清楚，不让用户对着空卡猜 */
const canUseAssistant = computed(() => userStore.permissions.includes('*:*:*') || userStore.permissions.includes('smartdock:assistant:use'));
/**
 * Q12：「进入企业后台」按旧后台菜单权限显示——一个后台菜单都没有的人看不到这个按钮。
 * 取 topbar 路由（后端按权限下发的菜单树）。不能取 defaultRoutes：那一份是「常量路由 + 菜单」拼起来的，
 * 永远带着首页 / 个人中心这些前端写死的路由，拿它判就人人可见。
 */
const canEnterBackend = computed(() => hasBackendMenus(usePermissionStore().getTopbarRoutes()));
/** Q9 确认态（点 × 后原地问下次登录是否还提醒）仍渲染提示条，也要占高度 */
const pwdNoticeConfirming = ref(false);
/** 平台转向 §3.4.5：计费模块关着时的提示条占不占位——与组件同一个判断（纯函数），这里只用来扣高度 */
const billingNotice = computed(() =>
  shouldShowBillingNotice({
    loaded: moduleStore.loaded,
    moduleKeys: moduleStore.modules.map((m) => m.moduleKey),
    billingEnabled: moduleStore.isEnabled('billing')
  })
);
/** 顶栏上面的提示条一共多高：深链落地失败 / 默认密码（含确认态）/ 计费关闭每条 34px，演示环境细条 36px，可叠加 */
const noticeHeight = computed(() =>
  noticeHeightPx({
    deepLinkError: !!deepLinkError.value,
    pwdNotice: showDefaultPwdNotice(userStore),
    pwdConfirming: pwdNoticeConfirming.value,
    billingNotice: billingNotice.value,
    demoNotice: shouldShowDemoNotice(userStore)
  })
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
 * 不再按部署形态 owner 猜（升级兜底库里 owner 未必有写权限，会造出点了 403 的死按钮）。
 */
const canConfigureModel = computed(() => canConfigureModels(userStore.permissions));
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
  if (!s.available) return;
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
  // 标灰技能不往输入框里填（填了也发不出去）：点开详情看原因与开启指引
  if (!s.available) {
    router.push({ path: '/agent/caps', query: { s: 'skills', skill: s.id } });
    return;
  }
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
  // 模块目录没读到时拉一次：技能区的开启引导要知道当前人能不能一键开启（canEdit）
  if (!moduleStore.loaded) void moduleStore.fetch();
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
/* 工作台外框（2026-12-25 Q1 纸墨暖白）：外框/侧栏 #efebe4（暗 #171614），主区圆角面板在 AssistantWorkspace 内。
   这里只负责根层、提示条与进门内容；顶栏已按 Q7-1 收进会话面板内。 */
.agent-ws {
  --bd: var(--app-border);
  --bg: var(--app-ground);
  --panel: var(--app-surface);
  --text: var(--app-text);
  --mut: var(--app-muted);
  --faint: var(--app-faint);
  --acc: var(--app-text);
  --acc-txt: var(--app-surface);
  --warn: var(--el-color-warning);
  --app-chrome: 0px;
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  background: var(--app-frame);
  color: var(--text);
}

/* 深链落地失败的页内提示：一条安静的通栏，不抢会话区的注意力。高度固定 34px。 */
.ag-alert {
  flex: none;
  height: 34px;
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 12px;
  border-bottom: 1px solid var(--app-border);
  background: var(--color-warning-surface);
  color: var(--color-warning-surface-foreground);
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

/* 积木占满余高（只扣提示条，不再扣顶栏 48px）。提示条高度由 --notice-h 统一扣。 */
.agent-ws :deep(.dcs-as-session) {
  height: calc(100vh - var(--notice-h, 0px));
  height: calc(100dvh - var(--notice-h, 0px));
}

/* 进门内容：与输入框同一条列几何。纸墨紧凑版 720（2026-12-25 设计板 Q2 拍板）。 */
.ag-dcol {
  width: 100%;
  max-width: var(--dcs-col-max, 720px);
  margin-inline: auto;
  font-size: 14px;
}
.ag-h1 {
  margin: 0;
  font-size: var(--dcs-font-display);
  line-height: 38px;
  font-weight: 600;
  letter-spacing: -0.02em;
  text-align: center;
}
.ag-sub {
  margin: 6px 0 0;
  font-size: 13px;
  line-height: 18px;
  color: var(--mut);
  text-align: center;
}

/* 建议卡：纸墨卡片 —— 白底细边、线性小图标、中文短句两行内（Q4 方案二） */
.ag-chips-wrap {
  margin-top: 14px;
}
.ag-cards-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin: 10px 0 8px;
}
.ag-cards-label {
  font-size: 12px;
  line-height: 17px;
  color: var(--mut);
}
.ag-cards-shuffle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 4px;
  min-height: 32px;
  margin-left: auto;
  padding: 0;
  border: 0;
  background: none;
  color: var(--mut);
  font-family: inherit;
  font-size: 12px;
  line-height: 17px;
  cursor: pointer;
}
.ag-cards-shuffle:hover {
  color: var(--text);
}
.ag-cards {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 10px;
}
.ag-card {
  position: relative;
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  min-height: 100px;
  padding: 11px 12px 9px;
  border: 1px solid var(--bd);
  border-radius: var(--dcs-radius-lg);
  background: var(--panel);
  color: var(--text);
  font-family: inherit;
  font-size: 14px;
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.16s,
    box-shadow 0.16s,
    transform 0.16s;
}
.ag-card:hover {
  border-color: var(--app-control);
  box-shadow: var(--shadow-status-panel);
  transform: translateY(-1px);
}
.ag-enable-guide {
  margin-bottom: 10px;
}
.ag-card.is-unavailable {
  background: var(--app-raised);
}
.ag-card.is-unavailable:hover {
  border-color: var(--bd);
  box-shadow: none;
  transform: none;
  background: var(--app-raised);
}
.ag-card.is-unavailable .ag-card-title,
.ag-card.is-unavailable .ag-card-ico {
  color: var(--mut);
}
.ag-card-reason {
  font-size: 12px;
  line-height: 17px;
  color: var(--mut);
}
.ag-card-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  flex: none;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--app-muted);
  line-height: 1;
}
.ag-card-main {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding-right: 16px;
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
  position: absolute;
  right: 10px;
  bottom: 9px;
  color: var(--faint);
  transition: transform 0.16s, color 0.16s;
}
.ag-card-more {
  align-self: flex-end;
  margin-top: auto;
  padding: 1px 6px;
  border: 1px solid var(--bd);
  border-radius: var(--dcs-radius-sm);
  background: var(--panel);
  color: var(--mut);
  font-size: var(--dcs-font-xs);
  line-height: 17px;
  white-space: nowrap;
}
.ag-card:hover .ag-card-go {
  color: var(--text);
  transform: translateX(2px);
}
.ag-cards-skeleton {
  pointer-events: none;
}
.ag-card-skeleton {
  cursor: default;
  background: var(--panel);
}
.ag-sk-ico,
.ag-sk-line {
  display: block;
  border-radius: 4px;
  background: var(--fill);
  animation: ag-sk-pulse 1.2s ease-in-out infinite;
}
.ag-sk-ico {
  width: 24px;
  height: 24px;
  border-radius: 8px;
}
.ag-sk-line {
  width: 68%;
  height: 12px;
  margin-top: 2px;
}
.ag-sk-line.short {
  width: 48%;
  margin-top: 0;
}
@keyframes ag-sk-pulse {
  0%,
  100% {
    opacity: 0.55;
  }
  50% {
    opacity: 1;
  }
}
.ag-chips-meta {
  margin: 10px 0 0;
  text-align: center;
  font-size: 12px;
  color: var(--faint);
}
.ag-chips-more {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  vertical-align: middle;
  min-height: 32px;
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
.ag-strip-warn {
  margin-top: 12px;
  text-align: center;
}
.ag-strip-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: center;
  gap: 10px;
  margin-top: 12px;
  color: var(--mut);
  font-size: 13px;
  line-height: 19px;
  text-align: center;
}
.ag-retry {
  flex: none;
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--bd);
  border-radius: 999px;
  background: var(--panel);
  color: var(--text);
  font-family: inherit;
  font-size: 13px;
  cursor: pointer;
}
.ag-retry:hover {
  background: var(--color-surface);
}
.ag-strip-empty {
  margin: 12px 0 0;
  font-size: 13px;
  color: var(--faint);
  text-align: center;
}

/* ───────── 5 套主题首页变体（2026-12-26；只作用于本组件，按 html[data-ws-theme] 区分） ─────────
   基线 = 纸墨暖白（保持现状）；字号 / 列宽只消费 B 席在主题块定义的 --ws-home-title-size /
   --ws-home-col-max，本文件不定义这两个变量。 */

/* 经典浅色 / 经典深色：恢复 df8f7d1d 首页卡片 DOM 样式（白卡、字母图标、箭头随流右下） */
html[data-ws-theme='orig-light'],
html[data-ws-theme='orig-dark'] {
  .ag-h1 {
    font-size: var(--ws-home-title-size, 34px);
    line-height: 44px;
    font-weight: 500;
  }
  .ag-sub {
    margin-top: 8px;
    font-size: 14px;
    line-height: 20px;
  }
  .ag-chips-wrap {
    margin-top: 16px;
  }
  .ag-dcol {
    max-width: var(--ws-home-col-max, 672px);
  }
  .ag-cards {
    gap: 10px;
  }
  .ag-card {
    gap: 8px;
    min-height: 106px;
    padding: 12px 12px 10px;
    border: 1px solid var(--bd);
    border-radius: 12px;
    background: var(--panel);
    box-shadow: none;
    transition:
      border-color 0.16s,
      background-color 0.16s;
  }
  .ag-card:hover {
    border-color: var(--color-border-hover);
    background: var(--color-surface);
    box-shadow: none;
    transform: none;
  }
  .ag-card-ico {
    width: 22px;
    height: 22px;
    border: 0;
    border-radius: 8px;
    background: var(--app-raised);
    color: var(--app-muted);
    font-size: 12px;
    font-weight: 600;
    line-height: 1;
  }
  .ag-card-main {
    gap: 3px;
    padding-right: 0;
  }
  .ag-card-go {
    position: static;
    align-self: flex-end;
    margin-top: auto;
  }
  .ag-card.is-unavailable {
    background: var(--app-raised);
  }
  .ag-card.is-unavailable:hover {
    border-color: var(--bd);
    background: var(--app-raised);
  }
}

/* 清爽灰蓝：34px 居中、留白收紧、四张白卡中文短句、顶部提示条安静细条 */
html[data-ws-theme='scheme-1'] {
  .ag-h1 {
    font-size: var(--ws-home-title-size, 34px);
    line-height: 40px;
    font-weight: 650;
  }
  .ag-sub {
    margin-top: 6px;
    font-size: 13px;
    line-height: 18px;
  }
  .ag-chips-wrap {
    margin-top: 12px;
  }
  .ag-dcol {
    max-width: var(--ws-home-col-max, 720px);
  }
  .ag-cards {
    gap: 10px;
  }
  .ag-card {
    min-height: 106px;
    padding: 12px 12px 10px;
    border-radius: var(--dcs-radius-lg);
    background: var(--panel);
    box-shadow: 0 1px 2px var(--app-border);
    transition:
      border-color 0.16s,
      box-shadow 0.16s;
  }
  .ag-card:hover {
    border-color: var(--app-control);
    box-shadow: var(--shadow-composer-soft);
    transform: none;
  }
  .ag-card-ico {
    border-color: var(--app-border);
    background: var(--app-raised);
  }
  .agent-ws :deep(.dpn),
  .agent-ws :deep(.bcn),
  .ag-alert {
    background: var(--app-raised);
    border-bottom: 1px solid var(--app-border);
    color: var(--app-muted);
  }
  .agent-ws :deep(.dpn-act),
  .agent-ws :deep(.bcn-act) {
    border-color: var(--app-border);
    background: var(--app-surface);
    color: var(--app-text);
  }
}

/* 纸墨暖白：保持当前 master 卡片与版面，只把字号 / 列宽接到主题变量、提示条收成安静细条 */
html[data-ws-theme='scheme-2'] {
  .ag-h1 {
    font-size: var(--ws-home-title-size, 30px);
  }
  .ag-dcol {
    max-width: var(--ws-home-col-max, 720px);
  }
  .agent-ws :deep(.dpn),
  .agent-ws :deep(.bcn),
  .ag-alert {
    background: var(--app-raised);
    border-bottom: 1px solid var(--app-border);
    color: var(--app-muted);
  }
  .agent-ws :deep(.dpn-act),
  .agent-ws :deep(.bcn-act) {
    border-color: var(--app-border);
    background: var(--app-surface);
    color: var(--app-text);
  }
}

/* 冷白极简：28px 居中、1440 四列细线卡（白底 1px 边、无阴影）、顶部一条细线 */
html[data-ws-theme='scheme-3'] {
  .ag-h1 {
    font-size: var(--ws-home-title-size, 28px);
    line-height: 34px;
    font-weight: 600;
  }
  .ag-sub {
    margin-top: 8px;
    font-size: 13px;
    line-height: 18px;
  }
  .ag-chips-wrap {
    margin-top: 14px;
  }
  .ag-dcol {
    max-width: var(--ws-home-col-max, 720px);
  }
  .ag-cards {
    grid-template-columns: repeat(4, minmax(0, 1fr));
    gap: 10px;
  }
  .ag-card {
    gap: 8px;
    min-height: 112px;
    padding: 14px;
    border: 1px solid var(--app-border);
    border-radius: var(--dcs-radius-lg);
    background: var(--app-surface);
    box-shadow: none;
    transition: border-color 0.16s;
  }
  .ag-card:hover {
    border-color: var(--color-border-hover);
    background: var(--app-surface);
    box-shadow: none;
    transform: none;
  }
  .ag-card-ico {
    border: 0;
    background: transparent;
    color: var(--app-muted);
  }
  .ag-card-title {
    font-size: 13px;
    line-height: 18px;
  }
  .ag-card-desc {
    color: var(--app-muted);
  }
  .ag-card-go {
    color: var(--app-faint);
  }
  .agent-ws :deep(.dpn),
  .agent-ws :deep(.bcn),
  .ag-alert {
    background: var(--app-surface);
    border-bottom: 1px solid var(--app-border);
    color: var(--app-muted);
  }
  .agent-ws :deep(.dpn-act),
  .agent-ws :deep(.bcn-act) {
    border-color: var(--app-border);
    background: var(--app-surface);
    color: var(--app-text);
  }
}

/* 方案一留白收紧（桌面档）：空态整组下沉量比默认小一档；手机档由 AssistantWorkspace 归零，这里不覆盖 */
@media (min-width: 993px) {
  html[data-ws-theme='scheme-1'] .agent-ws :deep(.main.ag-empty) {
    --ag-lift: clamp(0px, 1.8vh, 20px);
  }
}

.agent-ws :is(button, [role='button']):focus-visible {
  outline: 2px solid var(--text);
  outline-offset: 2px;
}

@media (max-width: 992px) {
  /* Q8-1：手机档两个快捷动作点击区抬到至少 36 像素高（字号与图标不变） */
  .ag-cards-shuffle,
  .ag-chips-more {
    min-height: 36px;
  }
  .agent-ws :deep(.dcs-as-session) {
    height: calc(100vh - var(--notice-h, 0px));
    height: calc(100dvh - var(--notice-h, 0px));
  }
  .ag-h1 {
    font-size: var(--dcs-font-2xl);
    line-height: 30px;
  }
  /* 主题块里的标题字号特异性更高；手机档仍统一收到小一号，不把 34/30/28px 带到 390 */
  html[data-ws-theme='orig-light'] .ag-h1,
  html[data-ws-theme='orig-dark'] .ag-h1,
  html[data-ws-theme='scheme-1'] .ag-h1,
  html[data-ws-theme='scheme-2'] .ag-h1,
  html[data-ws-theme='scheme-3'] .ag-h1 {
    font-size: var(--dcs-font-2xl);
    line-height: 30px;
  }
  .ag-dcol {
    padding: 0 16px;
  }
  .ag-cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  /* 方案三：1440 四列细线卡，390 保持两列 */
  html[data-ws-theme='scheme-3'] .ag-cards {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ag-card {
    min-height: 96px;
  }
  /* 主题块里的 .ag-card 特异性更高（html[data-ws-theme] .ag-card），
     手机档统一收到 96px，避免原版 / 方案一 106px、方案三 112px 压过移动规则 */
  html[data-ws-theme] .ag-card {
    min-height: 96px;
  }
}
</style>
