<template>
  <div class="app-container cockpit">
    <!-- 标题行：一屏先回答「今天有没有异常」，不做问候语大横幅 -->
    <header class="ov-head">
      <div class="ov-head__main">
        <h1>首页</h1>
        <p>{{ today }}<template v-if="updatedAt"> · 更新于 {{ updatedAt }}</template></p>
      </div>
      <div class="ov-head__actions">
        <!-- 数字来自复核队列的 PENDING 条数（与复核抽屉同口径，2026-10-30 题1）；队列为空时降成普通按钮，避免整屏最亮的蓝指着一个空队列 -->
        <el-button v-if="canReview && reviewCount > 0" type="primary" @click="go('/insight/profile?review=1')">
          查看待复核（{{ reviewCount }}）
        </el-button>
        <el-button v-else-if="canReview" @click="go('/insight/profile?review=1')">查看待复核</el-button>
        <el-button v-else-if="canAnalytics" @click="go('/insight/profile-analytics')">打开分析中心</el-button>
        <el-button :icon="Refresh" circle plain :loading="refreshing" title="刷新数据" aria-label="刷新数据" @click="loadAll" />
      </div>
    </header>

    <!-- 平台转向（2026-12-14）：五个业务模块都关着时，这里是「系统管理」那一半——说清楚另一半在哪，
         别让人对着几块「未开启」猜。开任何一个模块后这条就不出现 -->
    <section v-if="allClosed" class="ov-panel ov-closed" role="status">
      <div class="ov-closed__txt">
        <b>业务模块都还没开</b>
        <p>日常问答、写文档、盯自动化在智能体工作台；要用画像、任务、账单这些业务功能，到企业后台「平台运营 → 业务模块」里打开，这里会跟着出现。</p>
      </div>
      <el-button type="primary" @click="go('/agent')">去智能体工作台</el-button>
    </section>

    <!-- 业务走向板 Q3-1（2026-12-16）：新 owner 打开企业后台先看到「下一步做什么」；每步按真实菜单权限串收放。
         Q2 方案 1：这四步与部署形态入口只给管理员；成员看到下方「从这里开始」三件事 -->
    <section v-if="homeAdmin" class="ov-panel ov-start" aria-label="开始使用">
      <header class="ov-panel__head">
        <h2>开始使用<span>四步把系统跑起来</span></h2>
        <button
          type="button"
          class="ov-link"
          :aria-expanded="!startGuideCollapsed"
          aria-controls="ov-start-list"
          @click="startGuideCollapsed = !startGuideCollapsed"
        >
          {{ startGuideCollapsed ? '展开' : '收起' }}
        </button>
      </header>
      <ol v-if="!startGuideCollapsed" id="ov-start-list" class="ov-start__list">
        <li v-for="(step, idx) in startSteps" :key="step.key">
          <span class="ov-start__num" aria-hidden="true">{{ idx + 1 }}</span>
          <div class="ov-start__main">
            <b>{{ step.title }}</b>
            <p>{{ step.desc }}</p>
          </div>
          <el-button v-if="step.allowed" size="small" @click="go(step.to)">{{ step.action }}</el-button>
          <span v-else class="ov-start__lock">找管理员</span>
        </li>
      </ol>
    </section>

    <!-- Q2 方案 1：成员版首页第一块「从这里开始」；按真实权限收放，没权限的卡片不渲染；Q6-1 去掉固定数量、按可见卡数排布 -->
    <section v-if="!homeAdmin && memberCards.length" class="ov-panel ov-member-start" aria-label="从这里开始">
      <header class="ov-panel__head">
        <h2>从这里开始<span>现在就能做</span></h2>
      </header>
      <div class="ov-member-start__grid" :class="'is-' + memberCards.length">
        <article v-for="card in memberCards" :key="card.key" class="ov-member-start__card">
          <b>{{ card.title }}</b>
          <p>{{ card.desc }}</p>
          <el-button size="small" :type="card.key === 'ask' ? 'primary' : undefined" @click="go(card.to)">
            {{ card.action }}
          </el-button>
        </article>
      </div>
    </section>

    <!-- KPI 条：一个容器按 1px 分隔，数字右对齐等宽，不给每格配彩色条 -->
    <!-- 上限按格数算：只有 1-2 个指标时整条不会拉成一张铺满全宽的空卡（低权限账号见过单格撑满） -->
    <section
      v-if="kpis.length"
      class="ov-kpis"
      :style="{ gridTemplateColumns: `repeat(${kpis.length}, minmax(0, 1fr))`, maxWidth: kpiMaxWidth }"
    >
      <div v-for="item in kpis" :key="item.label" class="ov-kpi">
        <span class="k">{{ item.label }}</span>
        <b class="v" :class="item.tone ? `is-${item.tone}` : ''">{{ item.value }}</b>
        <span class="c">{{ item.caption }}</span>
      </div>
    </section>

    <div v-if="homeAdmin || canAnalytics" class="ov-grid" :class="{ 'is-single': !canAnalytics || !homeAdmin }">
      <!-- 主图：近 7 天使用次数（墨青是整屏唯一的数据色）——E 片单源换算后口径与分析中心一致 -->
      <section v-if="canAnalytics" class="ov-panel">
        <header class="ov-panel__head">
          <h2>近 7 天使用次数<span v-if="chart.has">合计 {{ pulse?.events ?? 0 }}</span></h2>
          <button type="button" class="ov-link" @click="go('/insight/profile-analytics')">分析中心 →</button>
        </header>
        <div v-if="chart.has" ref="chartBox" class="ov-chart">
          <svg
            :viewBox="`0 0 ${chart.w} ${chart.h}`"
            :style="chartSingleColumn ? { height: `${chart.h}px` } : undefined"
            role="img"
            aria-label="近 7 天使用次数趋势"
          >
            <g class="grid">
              <line v-for="t in chart.ticks" :key="`g${t.v}`" :x1="chart.padL" :x2="chart.w - chart.padR" :y1="t.y" :y2="t.y" />
            </g>
            <g class="tick">
              <text v-for="t in chart.ticks" :key="`t${t.v}`" :x="chart.padL - 8" :y="t.y + 3.5" text-anchor="end">{{ t.v }}</text>
              <text v-for="l in chart.labels" :key="l.text + l.x" :x="l.x" :y="chart.h - 6" :text-anchor="l.anchor">{{ l.text }}</text>
            </g>
            <polyline class="line" :points="chart.pts" />
            <circle class="dot" :cx="chart.endX" :cy="chart.endY" r="3.4" />
            <text class="end" :x="chart.endX + 8" :y="chart.endY + 4">{{ chart.last }}</text>
          </svg>
        </div>
        <!-- 取数失败不能伪装成「还没有数据」：三条路分开说 -->
        <p v-else-if="pulseError" class="ov-empty is-error">统计接口暂时取不到数，点右上角刷新重试。</p>
        <p v-else-if="!pulseSource" class="ov-empty">
          {{ eventSourcesEmpty ? '还没有接入任何数据源，接入后这里会出现最近 7 天的使用趋势。' : '数据源清单暂时取不到，点右上角刷新重试。' }}
        </p>
        <p v-else class="ov-empty">近 7 天还没有汇总数据，事件入库后这里会出现趋势。</p>
        <!-- 底部三项跟着图走：没有趋势时「单页离开率 0% / 会话 0」只是在报空 -->
        <footer v-if="chart.has" class="ov-panel__foot">
          <span>单页离开率 {{ fmtBounce }}</span>
          <span>会话数 {{ pulse?.visits ?? '—' }}</span>
          <span>平均停留 {{ avgDuration }}</span>
        </footer>
      </section>

      <!-- 右栏：引擎与任务状态，每行一条 1px 规则（不再重复出处已在别处的「待我完成」「来源」）；成员首页不摆这块 -->
      <section v-if="homeAdmin" class="ov-panel">
        <header class="ov-panel__head">
          <h2>引擎与任务</h2>
        </header>
        <ul class="ov-rows">
          <!-- 没有助手权限的账号，这行只会常亮「待配置」误导人，索性不摆 -->
          <li v-if="canAsk">
            <span class="k">AI 助手</span>
            <span class="v" :class="{ 'is-warn': !assistantReady }">{{ assistantError ? '状态未知' : assistantReady ? '就绪' : '待配置' }}</span>
          </li>
          <!-- 平台转向：画像模块关着就不发画像 / 分析接口（后端回 403 MODULE_DISABLED），这行直接说「未开启」 -->
          <li v-if="!profileOn">
            <span class="k">画像引擎</span>
            <span class="v">未开启</span>
          </li>
          <li v-else>
            <span class="k">画像引擎</span>
            <span class="v" :class="{ 'is-warn': profileError }">{{
              profileError
                ? '最近计算时间取不到'
                : !profileSource
                  ? noSourceText(subjectSourcesEmpty)
                  : profile
                    ? `最近计算 ${relTime(profile.lastCalcTime)}`
                    : '暂无数据'
            }}</span>
          </li>
          <li v-if="profileOn">
            <span class="k">数据源</span>
            <span class="v">{{ pulseSourceLabel || noSourceText(eventSourcesEmpty) }}</span>
          </li>
        </ul>
        <footer v-if="(profileOn && canProfile) || (missionOn && homeAdmin)" class="ov-panel__foot">
          <button v-if="profileOn && canProfile" type="button" class="ov-link" @click="go('/insight/profile')">用户画像 →</button>
          <button v-if="missionOn && homeAdmin" type="button" class="ov-link" @click="go('/smartdock/todo')">任务中心 →</button>
        </footer>
      </section>
    </div>

    <div class="ov-grid" :class="{ 'is-single': !canAsk }">
      <!-- AI 入口：保留首页直问能力，收成一张普通面板；没有助手权限的账号直接不摆（按钮点了不会有人接） -->
      <section v-if="canAsk" class="ov-panel">
        <header class="ov-panel__head">
          <h2>问 AI 助手<span>{{ assistantReady ? '已连接' : '未配置模型' }}</span></h2>
        </header>
        <div class="ov-ask">
          <el-input v-model="askText" placeholder="比如：帮我圈出近 30 天没动静的人" clearable @keyup.enter="onAskEnter" />
          <el-button type="primary" :disabled="!assistantReady" @click="ask()">问助手</el-button>
        </div>
        <div class="ov-prompts">
          <button v-for="p in prompts" :key="p" type="button" @click="ask(p)">{{ p }}</button>
        </div>
      </section>

      <!-- 任务采集（内置 demo）：三个数字，不抢主图的位置；成员视角同一组数字叫「我的概览」 -->
      <section class="ov-panel">
        <header class="ov-panel__head">
          <h2>{{ homeAdmin ? '任务采集' : '我的概览' }}<span v-if="homeAdmin">内置示例</span></h2>
        </header>
        <!-- 平台转向：任务模块关着时不发任务接口，两个任务数字位改说一句「未开启」；
             未读消息属于核心页，任务模块关着也照常显示（取通知接口的未读数）。成员不看管理员引导语 -->
        <p v-if="!missionOn && homeAdmin" class="ov-empty">任务中心还没开启——到企业后台「平台运营 → 业务模块」里可以打开。</p>
        <ul class="ov-rows">
          <template v-if="missionOn">
            <li>
              <button type="button" class="k" @click="go('/smartdock/todo')">待我完成</button>
              <span class="v">{{ statNum('todo') }}</span>
            </li>
            <li>
              <button type="button" class="k" @click="go('/smartdock/todo')">已提交待审</button>
              <span class="v">{{ statNum('pendingAudit') }}</span>
            </li>
          </template>
          <li>
            <button type="button" class="k" @click="go('/smartdock/notice')">未读消息</button>
            <span class="v">{{ unreadNoticeText }}</span>
          </li>
        </ul>
      </section>
    </div>

    <!-- 最近更新：整行，两条并排；无查看资格或业务 403 时整块收起，不留空卡和死链接 -->
    <section v-if="showLogs" class="ov-panel">
      <header class="ov-panel__head">
        <h2>最近更新</h2>
        <button type="button" class="ov-link" @click="go('/system/changelog')">全部日志 →</button>
      </header>
      <div class="ov-log">
        <article v-for="entry in recentLogs" :key="entry.logId">
          <span class="ver">{{ entry.version }}</span>
          <div>
            <b>{{ entry.title }}</b>
            <p>{{ entry.itemList?.[0]?.text }}</p>
          </div>
        </article>
        <p v-if="logsError" class="ov-empty is-error">更新日志暂时取不到，点右上角刷新重试。</p>
        <p v-else-if="recentLogs.length === 0" class="ov-empty">暂无更新记录</p>
      </div>
    </section>
  </div>
</template>

<script setup name="Index" lang="ts">
import { Refresh } from '@element-plus/icons-vue';
import { getAnalyticsOverview, getAnalyticsTrend, type AnalyticsOverview, type AnalyticsTrendPoint } from '@/api/smartdock/core/analytics';
import { getOverview, type ProfileOverview } from '@/api/smartdock/core/profile';
import { statsOverview, type StatsOverview } from '@/api/smartdock/core/task';
import { myNotices } from '@/api/smartdock/core/notice';
import { getAssistantStatus } from '@/api/smartdock/assistant';
import { listHomeChangelog } from '@/api/smartdock/changelog';
import type { ChangelogRow } from '@/api/smartdock/changelog/types';
import { checkPermi } from '@/utils/permission';
import { isBusinessErrorCode } from '@/utils/businessError';
import { NOT_FOUND_ROUTE_PATH } from '@/router';
import { autoPickSource, useSourceEmpty, useSourceOptions } from '@/composables/useProfileSources';
import { useWindowSize } from '@vueuse/core';
import { useModuleStore } from '@/store/modules/module';
import { useUserStore } from '@/store/modules/user';
import { isHomeAdminActor, resolveMemberStartCards, resolveStartGuide } from '@/views/smartdock/agent/startGuide';
import { routeReachable } from '@/views/smartdock/agent/modelGate';
import { buildHomeTrendChart, HOME_TREND_MOBILE_MAX_WIDTH, HOME_TREND_SINGLE_COLUMN_MAX_WIDTH } from './index.homeTrend';

const router = useRouter();
const { width: viewportWidth } = useWindowSize();

const stats = ref<StatsOverview | null>(null);
const statsError = ref(false);
/** 未读消息数独立于任务模块（通知接口是核心端点），任务关闭时仍要显示 */
const unreadNoticeCount = ref<number | null>(null);
const unreadNoticeError = ref(false);
const unreadNoticeText = computed(() =>
  unreadNoticeError.value ? '—' : String(unreadNoticeCount.value ?? 0)
);
const profile = ref<ProfileOverview | null>(null);
const profileError = ref(false);
const pulse = ref<AnalyticsOverview['current'] | null>(null);
const pulseError = ref(false);
const trend = ref<AnalyticsTrendPoint[]>([]);
/** 分析口径走事件源，画像口径走主体源——两个源可以不同，格子里必须写明白，否则「3 个主体 / 0 条事件」看着像坏账
 *  2026-10-27 收口：不再写死（原来 'web'/'dcs'），改为后端真实清单里自动选中；写死的 'web' 在零模拟数据环境里是已删源 */
const eventSources = useSourceOptions('event', []);
const subjectSources = useSourceOptions('subject', []);
const eventSourcesEmpty = useSourceEmpty('event');
const subjectSourcesEmpty = useSourceEmpty('subject');
const pulseSource = ref('');
const profileSource = ref('');
const sourceLabelOf = (options: { label: string; value: string }[], value: string) =>
  options.find((o) => o.value === value)?.label || value || '';
const pulseSourceLabel = computed(() => sourceLabelOf(eventSources.list.value, pulseSource.value));
const profileSourceLabel = computed(() => sourceLabelOf(subjectSources.list.value, profileSource.value));
/** 没有可用的源时要说清是「还没接」还是「这次没拉到」——首页不摆内置兜底清单，避免选到已删的演示源 */
const noSourceText = (empty: boolean) => (empty ? '还没有接入数据源' : '数据源清单暂时取不到');
const assistantReady = ref(false);
const assistantError = ref(false);
const logsError = ref(false);
const logsForbidden = ref(false);
const askText = ref('');
const refreshing = ref(false);
const updatedAt = ref('');

const canProfileBase = computed(() => checkPermi(['profile:score:query']));
const canAnalyticsBase = computed(() => checkPermi(['analytics:center:query']));
const canReviewBase = computed(() => checkPermi(['profile:review:query']));
/** 首页直问是发 window 事件给壳层助手抽屉；没这个权限抽屉不会接，卡片摆出来就是死按钮 */
const canAsk = computed(() => checkPermi(['smartdock:assistant:use']));
const userStore = useUserStore();
/** 最近更新：真实列表权限 + 目标页 /system/changelog 可达（两条独立判断，不按角色猜） */
const canListLogs = computed(() => checkPermi(['smartdock:changelog:list']));
const canOpenLogsPage = computed(() => {
  // 权限变化时重新核对当前路由表（动态路由随登录/权限刷新重建）
  void userStore.permissions;
  try {
    return routeReachable(router.resolve('/system/changelog'), NOT_FOUND_ROUTE_PATH);
  } catch {
    return false;
  }
});
const canViewLogs = computed(() => canListLogs.value && canOpenLogsPage.value);
const showLogs = computed(() => canViewLogs.value && !logsForbidden.value);
/** 业务走向板 Q3-1：企业后台首页「开始使用」4 步，按真实权限串收放；Q2 方案 1：只给管理员，成员看三件事卡 */
const startSteps = computed(() => resolveStartGuide(userStore.permissions || []));
/** Q8B：管理员 4 步引导可收起；刷新恢复默认展开，不改步骤与链接 */
const startGuideCollapsed = ref(false);
const homeAdmin = computed(() => isHomeAdminActor({ permissions: userStore.permissions || [], roles: userStore.roles || [] }));

/** 平台转向（2026-12-14）：首页三块业务数据按模块开关取——关着的模块不发请求（后端会回
 *  403 MODULE_DISABLED，把首页盖成「功能未开启」空态），对应面板改说「未开启」。
 *  模块目录没读出来时也先不发：读不到状态就不猜，刷新会重新读目录。 */
const moduleStore = useModuleStore();
const profileOn = computed(() => moduleStore.loaded && moduleStore.isEnabled('profile'));
const missionOn = computed(() => moduleStore.loaded && moduleStore.isEnabled('mission'));
const allClosed = computed(() => moduleStore.loaded && moduleStore.isAllClosed);
const canProfile = computed(() => canProfileBase.value && profileOn.value);
const canAnalytics = computed(() => canAnalyticsBase.value && profileOn.value);
const canReview = computed(() => canReviewBase.value && profileOn.value);
/** 成员三件事卡：按真实权限收放；待办入口还要任务模块开着，否则目标页不可用 */
const memberCards = computed(() =>
  resolveMemberStartCards(userStore.permissions || []).filter(
    (card) => card.allowed && (card.key !== 'todo' || missionOn.value)
  )
);
// 2026-10-30 题1：按钮数字跟复核队列走（抽屉里排几条就显示几），不再拿低分人数冒充
const reviewCount = computed(() => Number(profile.value?.pendingReviewCount ?? 0));

/** 取数失败时给破折号，不能悄悄显示成 0（0 是真实业务值，和「没取到」是两回事） */
function statNum(key: 'todo' | 'pendingAudit' | 'unreadNotices'): string {
  if (statsError.value) {
    return '—';
  }
  return String(stats.value?.member?.[key] ?? 0);
}

const fmtBounce = computed(() => (pulse.value?.bounceRate == null ? '—' : `${pulse.value.bounceRate}%`));

const today = new Date().toLocaleDateString('zh-CN', { year: 'numeric', month: 'long', day: 'numeric', weekday: 'long' });
const prompts = ['近 30 天谁最不活跃？', '本周系统使用情况怎么样？', '我有哪些待办？'];

/** KPI 只列当前账号真能拿到的数，拿不到的不摆空格子 */
const kpis = computed(() => {
  const list: Array<{ label: string; value: string | number; caption: string; tone?: 'warn' }> = [];
  if (canProfile.value) {
    list.push({
      label: '画像主体',
      value: profile.value?.subjectCount ?? '—',
      caption: profileSourceLabel.value ? `${profileSourceLabel.value} · 累计去重` : noSourceText(subjectSourcesEmpty.value)
    });
  }
  if (canAnalytics.value) {
    list.push({
      label: '近 7 天事件',
      value: pulse.value?.events ?? '—',
      caption: pulseSourceLabel.value ? `${pulseSourceLabel.value} · 全部操作` : noSourceText(eventSourcesEmpty.value)
    });
  }
  if (canProfile.value) {
    list.push({
      label: '低分主体',
      value: profile.value?.highRisk ?? '—',
      caption: '低于复核阈值',
      // 需要人动手的数字才上语义色（整屏仅此一处），见 dcs-ui-kit 的 KPI 口径
      tone: Number(profile.value?.highRisk ?? 0) > 0 ? 'warn' : undefined
    });
    list.push({
      label: '平均分',
      value: profile.value?.avgScore != null ? Number(profile.value.avgScore).toFixed(1) : '—',
      caption: '满分 100'
    });
  }
  // 画像/分析一个都拿不到的账号不摆假指标：任务数字在右下「任务采集」里，这里空着比摆「—」诚实
  return list;
});

/** 窄档让 KPI 条吃满宽度（两列排布）；3 格以上也吃满内容区（否则 1920 下 4 格只到 1280，
    比下面的图表窄一截）；只有 1-2 格才按格数封顶，避免拉成一张巨卡 */
const kpiMaxWidth = computed(() =>
  viewportWidth.value <= 768 || kpis.value.length >= 3 ? 'none' : `${kpis.value.length * 320}px`,
);

const avgDuration = computed(() => {
  const sec = Number(pulse.value?.avgDuration ?? 0);
  if (!sec) {
    return '—';
  }
  return sec >= 60 ? `${Math.round(sec / 60)} 分钟` : `${Math.round(sec)} 秒`;
});

/** 7 天折线：手算 SVG，颜色全部走 --app-accent / --app-rule，深浅主题自动跟随
 *  Q7：按容器实测宽度重排坐标并限制图高，不再让整张 SVG 随容器等比放大；
 *  侧栏展开/收起或窗口变化时重新测量，保持点、日期、末值与图下注释不裁切。 */
const chartBox = ref<HTMLElement | null>(null);
const chartBoxWidth = ref(0);
let chartResizeObserver: ResizeObserver | null = null;

function measureChartBox() {
  const el = chartBox.value;
  if (!el) {
    return;
  }
  const width = el.getBoundingClientRect().width || el.clientWidth || 0;
  if (width > 0) {
    chartBoxWidth.value = Math.round(width);
  }
}

watch(
  chartBox,
  (el) => {
    chartResizeObserver?.disconnect();
    chartResizeObserver = null;
    if (el && typeof ResizeObserver !== 'undefined') {
      chartResizeObserver = new ResizeObserver((entries) => {
        const width = entries[0]?.contentRect?.width ?? 0;
        if (width > 0) {
          chartBoxWidth.value = Math.round(width);
        }
      });
      chartResizeObserver.observe(el);
    }
    measureChartBox();
  },
  { flush: 'post' }
);

/** Q7-1 只改首页单列趋势：第一块 .ov-grid 只有管理员且视口 >1100px 时是双列（右侧「引擎与任务」）；
 *  成员版或窄屏折叠成单列时才按容器实测宽度重排并限高，双列保留基线 560×170 等比画布 */
const chartSingleColumn = computed(() => !homeAdmin.value || viewportWidth.value <= HOME_TREND_SINGLE_COLUMN_MAX_WIDTH);

const chart = computed(() => {
  const rows = trend.value.slice(-7);
  const mobile = viewportWidth.value <= HOME_TREND_MOBILE_MAX_WIDTH;
  if (!chartSingleColumn.value) {
    return buildHomeTrendChart(rows, { width: 560, mobile, responsive: false });
  }
  const fallbackWidth = mobile ? 322 : 560;
  const width = Math.max(220, Math.round(chartBoxWidth.value || fallbackWidth));
  return buildHomeTrendChart(rows, { width, mobile, responsive: true });
});

const recentLogs = ref<ChangelogRow[]>([]);

const go = (path: string) => router.push(path);

/** 中文输入法回车=确认候选词，不能当成发送（Composer 同款 IME 守卫） */
function onAskEnter(e: KeyboardEvent) {
  if (e.isComposing) {
    return;
  }
  ask();
}

function relTime(value?: string): string {
  if (!value) {
    return '—';
  }
  // 后端固定输出 GMT+8 墙钟；无时区后缀时显式补 +08:00，避免非东八区用户算成未来
  const iso = value.includes('T') ? value : value.replace(' ', 'T');
  const zoned = /(?:Z|[+-]\d{2}:?\d{2})$/.test(iso) ? iso : `${iso}+08:00`;
  const t = new Date(zoned).getTime();
  if (Number.isNaN(t)) {
    return value;
  }
  const diff = Date.now() - t;
  if (diff < 60_000) {
    return '刚刚';
  }
  if (diff < 3_600_000) {
    return `${Math.floor(diff / 60_000)} 分钟前`;
  }
  if (diff < 86_400_000) {
    return `${Math.floor(diff / 3_600_000)} 小时前`;
  }
  return `${Math.floor(diff / 86_400_000)} 天前`;
}

/** 首页直问：交给壳层里的助手抽屉（window 事件解耦，避免首页依赖助手内部单例） */
function ask(text?: string) {
  const q = (text ?? askText.value).trim();
  if (!q) {
    return;
  }
  if (!assistantReady.value) {
    ElMessage.warning('管理员还没配置 AI 模型，配好即可用');
    return;
  }
  window.dispatchEvent(new CustomEvent('assistant-ask', { detail: { q } }));
  askText.value = '';
}

async function loadAssistant() {
  if (!canAsk.value) {
    assistantReady.value = false;
    return;
  }
  try {
    const res: any = await getAssistantStatus();
    const d = res?.data ?? res;
    assistantReady.value = !!(d?.enabled && d?.modelConfigured);
    assistantError.value = false;
  } catch {
    // 取不到 ≠ 没配置：状态行必须能区分「待配置」和「这次没问出来」
    assistantReady.value = false;
    assistantError.value = true;
  }
}

async function loadStats() {
  if (!missionOn.value) {
    stats.value = null;
    statsError.value = false;
    // 任务关闭时不能调 /mission/stats/overview；未读消息走核心通知接口单独取
    try {
      const res = (await myNotices({ pageNum: 1, pageSize: 1, readFlag: '0' } as Record<string, unknown>)) as unknown as { total?: number };
      unreadNoticeCount.value = Number(res?.total ?? 0);
      unreadNoticeError.value = false;
    } catch {
      unreadNoticeCount.value = null;
      unreadNoticeError.value = true;
    }
    return;
  }
  try {
    const s = await statsOverview();
    stats.value = s;
    unreadNoticeCount.value = Number(s?.member?.unreadNotices ?? 0);
    unreadNoticeError.value = false;
    statsError.value = false;
  } catch {
    stats.value = null;
    unreadNoticeCount.value = null;
    unreadNoticeError.value = true;
    statsError.value = true;
  }
}

async function loadProfile() {
  if (!canProfile.value) {
    return;
  }
  if (!profileSource.value) {
    // 一个真实主体源都没有：不是「没数据」，是没接——空态由 KPI/面板文案说清
    profile.value = null;
    profileError.value = false;
    return;
  }
  try {
    profile.value = await getOverview(profileSource.value);
    profileError.value = false;
  } catch {
    profile.value = null;
    profileError.value = true;
  }
}

async function loadPulse() {
  if (!canAnalytics.value) {
    return;
  }
  if (!pulseSource.value) {
    pulse.value = null;
    trend.value = [];
    pulseError.value = false;
    return;
  }
  try {
    const [overview, trendData] = await Promise.all([
      getAnalyticsOverview(pulseSource.value, 7),
      getAnalyticsTrend(pulseSource.value, 7)
    ]);
    pulse.value = overview?.current ?? null;
    trend.value = trendData || [];
    pulseError.value = false;
  } catch {
    // 接口挂了与「筛出来是空」必须分开：前者要说取不到，后者才说没数据
    pulse.value = null;
    trend.value = [];
    pulseError.value = true;
  }
}

/** 数据源从后端真实清单里挑（只有一个真实源时自动选中）；拉不到清单就保持空，页面走「未接入」空态 */
async function resolveSources() {
  if (!profileOn.value) {
    return;
  }
  await Promise.all([eventSources.ensureSources(), subjectSources.ensureSources()]);
  autoPickSource(eventSources.list, pulseSource);
  autoPickSource(subjectSources.list, profileSource);
}

let logsSeq = 0;

async function loadLogs() {
  const seq = ++logsSeq;
  if (!canViewLogs.value) {
    recentLogs.value = [];
    logsError.value = false;
    logsForbidden.value = false;
    return;
  }
  try {
    const res: any = await listHomeChangelog({ pageNum: 1, pageSize: 2 });
    if (seq !== logsSeq || !canViewLogs.value) {
      return;
    }
    recentLogs.value = res.rows || [];
    logsError.value = false;
    logsForbidden.value = false;
  } catch (e) {
    if (seq !== logsSeq || !canViewLogs.value) {
      return;
    }
    recentLogs.value = [];
    if (isBusinessErrorCode(e, 403) || (e as any)?.response?.status === 403) {
      // 权限刚被收回 / 后端判定无权：只收起本块，不提示「取不到」也不留死链接
      logsForbidden.value = true;
      logsError.value = false;
    } else {
      logsForbidden.value = false;
      logsError.value = true;
    }
  }
}

watch(canViewLogs, (ok) => {
  if (!ok) {
    logsSeq += 1;
    recentLogs.value = [];
    logsError.value = false;
    logsForbidden.value = false;
    return;
  }
  void loadLogs();
});

async function loadAll() {
  if (refreshing.value) {
    return;
  }
  refreshing.value = true;
  const started = Date.now();
  try {
    // 平台转向：先读模块目录（开关可能在别的标签页刚改过），再决定哪些业务接口能发
    await moduleStore.fetch();
    // 先定源再取数：源清单没回来就发请求，等于拿空源去查（必然 0 条）
    await resolveSources();
    await Promise.all([loadAssistant(), loadStats(), loadProfile(), loadPulse(), loadLogs()]);
  } finally {
    // 本地接口往往几十毫秒就回，转圈一闪而过=「点了没反应」；补到 320ms 让动作看得见
    await new Promise((resolve) => setTimeout(resolve, Math.max(0, 320 - (Date.now() - started))));
    // 精确到秒：只到分钟时连点两下文案一模一样，用户会怀疑没刷新
    updatedAt.value = new Date().toLocaleTimeString('zh-CN', { hour12: false, hour: '2-digit', minute: '2-digit', second: '2-digit' });
    refreshing.value = false;
  }
}

onMounted(() => {
  measureChartBox();
  window.addEventListener('resize', measureChartBox);
  loadAll();
});
onBeforeUnmount(() => {
  chartResizeObserver?.disconnect();
  chartResizeObserver = null;
  window.removeEventListener('resize', measureChartBox);
});
</script>

<style scoped lang="scss">
.cockpit {
  /* 2026-11-01 Q2=乙：撤掉蓝本的 1280 封顶——1920 下两侧各空 192、屏越宽缩得越狠。
     现在跟着全局口径走（吃满内容区，超宽屏才收 1760），这里只管内边距 */
  margin: 0 auto;
  padding: 24px 16px;
  display: flex;
  flex-direction: column;
  gap: 24px;
}

/* 标题行 */
.ov-head {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  h1 {
    margin: 0;
    font-size: var(--dcs-font-page);
    line-height: 1.25;
    font-weight: 600;
    letter-spacing: -0.01em;
    color: var(--app-text);
  }
  p {
    margin: 6px 0 0;
    font-size: 13px;
    color: var(--app-faint);
  }
  &__actions {
    display: flex;
    align-items: center;
    gap: 8px;
  }
}

/* KPI 条：一个容器切格，格间 1px */
.ov-kpis {
  display: grid;
  border: var(--app-card-border);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
  overflow: hidden;
}

.ov-kpi {
  padding: 16px 20px;
  border-right: 1px solid var(--app-rule);
  &:last-child {
    border-right: 0;
  }
  .k {
    display: block;
    font-size: 12px;
    color: var(--app-faint);
  }
  .v {
    display: block;
    margin-top: 4px;
    font-size: var(--dcs-kpi-size);
    line-height: 1.15;
    font-weight: 400;
    color: var(--app-text);
    font-variant-numeric: tabular-nums;
    /* 语义色只认显式声明（低分主体 > 0 才变橙），不按数值自动染色 */
    &.is-warn {
      color: var(--el-color-warning);
    }
  }
  .c {
    display: block;
    margin-top: 4px;
    font-size: 12px;
    color: var(--app-faint);
  }
}

/* 通用面板 */
.ov-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.55fr) minmax(0, 1fr);
  gap: 24px;
  /* 右栏消失时（账号没有助手权限）不要留半屏空白 */
  &.is-single {
    grid-template-columns: minmax(0, 1fr);
  }
}

.ov-panel {
  display: flex;
  flex-direction: column;
  min-width: 0;
  padding: 18px 20px;
  border: var(--app-card-border);
  border-radius: var(--app-card-radius);
  background: var(--app-surface);
  &__head {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: 12px;
    h2 {
      margin: 0;
      font-size: 15px;
      font-weight: 500;
      color: var(--app-text);
      span {
        margin-left: 8px;
        font-size: 12px;
        font-weight: 400;
        color: var(--app-faint);
      }
    }
  }
  &__foot {
    display: flex;
    align-items: center;
    gap: 18px;
    flex-wrap: wrap;
    margin-top: 12px;
    padding-top: 12px;
    border-top: 1px solid var(--app-rule);
    font-size: 12px;
    color: var(--app-faint);
  }
}

.ov-link {
  border: 0;
  background: transparent;
  padding: 0;
  font-size: 13px;
  color: var(--app-muted);
  cursor: pointer;
  &:hover {
    color: var(--app-text);
    text-decoration: underline;
  }
}

/* 折线图 */
.ov-chart {
  margin-top: 10px;
  svg {
    display: block;
    width: 100%;
    height: auto;
  }
  .grid line {
    stroke: var(--app-rule);
    stroke-width: 1;
  }
  .tick text {
    fill: var(--app-faint);
    font-size: var(--dcs-font-xs);
    font-family: var(--el-font-family);
  }
  .line {
    fill: none;
    stroke: var(--app-accent);
    stroke-width: 2;
    stroke-linejoin: round;
    stroke-linecap: round;
  }
  .dot {
    fill: var(--app-accent);
  }
  .end {
    fill: var(--app-accent);
    font-size: 12px;
    font-family: var(--el-font-family);
    font-variant-numeric: tabular-nums;
  }
}

.ov-empty {
  /* 图表区空着时面板会被右栏撑高：让这行字在空白里居中，而不是贴着顶边像没加载完 */
  display: flex;
  align-items: center;
  flex: 1;
  margin: 0;
  padding: 24px 0;
  font-size: 13px;
  color: var(--app-faint);
  &.is-error {
    color: var(--el-color-warning);
  }
}

/* 平台转向：五个业务模块全关时的一句指引——安静面板，不做警示色（这不是错误，是一种正常用法） */
.ov-closed {
  flex-direction: row;
  align-items: center;
  flex-wrap: wrap;
  gap: 16px;
}

/* 业务走向板 Q3-1：开始使用 4 步清单（人话步骤，安静边框，不用警示色） */
.ov-start__list {
  list-style: none;
  margin: 12px 0 0;
  padding: 0;
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
  li {
    display: flex;
    flex-direction: column;
    gap: 10px;
    min-width: 0;
    padding: 12px 14px;
    border: 1px solid var(--app-rule);
    border-radius: var(--app-control-radius);
    background: var(--app-surface);
  }
}
.ov-start__num {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: 12px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}
.ov-start__main {
  flex: 1;
  min-width: 0;
  b {
    display: block;
    font-size: 14px;
    font-weight: 500;
    color: var(--app-text);
    line-height: 1.45;
  }
  p {
    margin: 4px 0 0;
    font-size: 12px;
    line-height: 1.6;
    color: var(--app-faint);
  }
}
.ov-member-start__grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 12px;
  /* Q6-1：卡片按可见数量排布——两张各占一半；只有一张时收在可读宽度内，不拉满整行 */
  &.is-2 {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  &.is-1 {
    grid-template-columns: minmax(0, 420px);
  }
}
.ov-member-start__card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 8px;
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid var(--app-rule);
  border-radius: var(--app-control-radius);
  background: var(--app-surface);

  b {
    display: block;
    font-size: 14px;
    font-weight: 500;
    color: var(--app-text);
    line-height: 1.45;
  }
  p {
    flex: 1;
    margin: 0;
    font-size: 12px;
    line-height: 1.6;
    color: var(--app-faint);
    overflow-wrap: anywhere;
  }
}
.ov-start__lock {
  font-size: 12px;
  line-height: 1.5;
  color: var(--app-faint);
}
.ov-closed__txt {
  flex: 1;
  min-width: 260px;

  b {
    font-size: 15px;
    font-weight: 500;
    color: var(--app-text);
  }
  p {
    margin: 4px 0 0;
    font-size: 13px;
    line-height: 1.7;
    color: var(--app-muted);
  }
}

/* 状态/任务行 */
.ov-rows {
  list-style: none;
  margin: 8px 0 0;
  padding: 0;
  li {
    display: grid;
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: center;
    gap: 12px;
    min-height: 42px;
    border-top: 1px solid var(--app-rule);
    &:first-child {
      border-top: 0;
    }
  }
  .k {
    border: 0;
    background: transparent;
    padding: 0;
    text-align: left;
    font-size: 13px;
    color: var(--app-muted);
  }
  .v {
    font-size: 13px;
    color: var(--app-text);
    text-align: right;
    font-variant-numeric: tabular-nums;
    &.is-warn {
      color: var(--el-color-warning);
    }
  }
  button.k {
    cursor: pointer;
    &:hover {
      color: var(--app-text);
    }
  }
}

/* AI 直问 */
.ov-ask {
  display: flex;
  gap: 8px;
  margin-top: 14px;
  :deep(.el-input) {
    flex: 1;
    max-width: 460px;
  }
}

.ov-prompts {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: 12px;
  button {
    padding: 6px 12px;
    border: 1px solid var(--app-control);
    border-radius: var(--app-control-radius);
    background: transparent;
    font-size: 13px;
    color: var(--app-muted);
    cursor: pointer;
    transition:
      border-color 0.15s ease,
      color 0.15s ease;
    &:hover {
      border-color: var(--app-muted);
      color: var(--app-text);
    }
  }
}

/* 更新日志 */
.ov-log {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px 24px;
  margin-top: 12px;
  article {
    display: flex;
    gap: 12px;
    min-width: 0;
    padding-top: 12px;
    border-top: 1px solid var(--app-rule);
    b {
      display: block;
      font-size: 14px;
      font-weight: 500;
      color: var(--app-text);
      line-height: 1.5;
    }
    p {
      margin: 3px 0 0;
      font-size: 12px;
      color: var(--app-faint);
      line-height: 1.6;
    }
  }
  .ver {
    flex: none;
    height: 20px;
    padding: 0 7px;
    border-radius: var(--app-control-radius);
    background: var(--app-raised);
    color: var(--app-muted);
    font-size: 12px;
    line-height: 20px;
    font-family: 'IBM Plex Mono', ui-monospace, monospace;
  }
}

@media (max-width: 1100px) {
  .ov-grid,
  .ov-log {
    grid-template-columns: minmax(0, 1fr);
  }
  .ov-start__list {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
  .ov-member-start__grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 768px) {
  .ov-start__list,
  .ov-member-start__grid,
  .ov-member-start__grid.is-1,
  .ov-member-start__grid.is-2 {
    grid-template-columns: minmax(0, 1fr);
  }
  .cockpit {
    gap: 16px;
  }
  .ov-kpis {
    grid-template-columns: repeat(2, minmax(0, 1fr)) !important;
  }
  .ov-kpi {
    border-bottom: 1px solid var(--app-rule);
    &:nth-last-child(-n + 2) {
      border-bottom: 0;
    }
  }
  /* U-21：奇数格时末格跨满整行（复用 dcs-ui-kit 的 :last-child:nth-child(odd) 方案），右侧不再落空 */
  .ov-kpi:last-child:nth-child(odd) {
    grid-column: 1 / -1;
  }
  /* 末格跨满后它独占末行：倒数第二格回到上一行，需要恢复行底分隔线（偶数总数时该格是奇数位，不会命中） */
  .ov-kpi:nth-last-child(2):nth-child(even) {
    border-bottom: 1px solid var(--app-rule);
  }
  .ov-head__actions {
    width: 100%;
    .el-button {
      flex: 1;
    }
    .el-button.is-circle {
      flex: none;
      width: 36px;
    }
  }
  .ov-ask {
    flex-direction: column;
    :deep(.el-input) {
      max-width: none;
    }
  }
}
</style>
