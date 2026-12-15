<template>
  <div v-if="allowed" class="set-ws">
    <!-- 题7① (2026-11-05)：没权限的人不渲染整页，只等 onMounted 跳 403——否则会先闪一帧设置页内容。
         注意：根节点不能是「注释 + 元素」两兄弟——那会编译成 Fragment，App.vue 的淡出（mode="out-in"）
         在 Fragment 上收不到 afterLeave，离开本页时整页白屏（2026-11-05 三席审查 P0）。
         所以注释挪进 div，无权限时由下面的空 div 兜住根节点。 -->
    <!-- 顶栏（48px，与工作台同高）：返回工作台 / 面包屑 / 当前身份。真路由整页跳转，地址会变 -->
    <header class="set-top">
      <nav class="set-crumb" aria-label="当前位置">
        <span>工作台</span><IconSpan name="chevron-right" :size="14" class="sl" /><span>设置</span><IconSpan name="chevron-right" :size="14" class="sl" /><b>{{ currentLabel }}</b>
      </nav>
      <span class="sp"></span>
      <span class="set-scope">{{ scopeText }}</span>
    </header>

    <!-- 平台转向 §3.4.5（2026-12-14）：计费模块关着时顶栏下多一条「用量照记，不扣费，限额不生效」；
         .set-ws 是纵向 flex、.set-body 吃余高，所以这一条不用手算高度 -->
    <BillingClosedNotice />

    <div class="set-body">
      <!-- 264px 子导航：只列真入口；没建的分节保留「待做」，不做假开关 -->
      <aside class="set-nav" aria-label="设置分节">
        <button class="set-back" type="button" @click="backToWorkbench">
          <IconSpan name="arrow-left" :size="16" /> 返回工作台
        </button>

        <button type="button" class="set-search" aria-label="搜索设置" @click="openSearch">
          <IconSpan name="search" :size="16" /><span class="set-search-tx">搜索设置</span><kbd>Ctrl K</kbd>
        </button>

        <template v-for="g in navGroups" :key="g.label">
          <div class="set-grp">{{ g.label }}</div>
          <template v-for="it in g.items" :key="it.key">
            <button
              v-if="it.ready"
              type="button"
              class="set-row"
              :class="{ on: section === it.key }"
              :aria-current="section === it.key ? 'page' : undefined"
              @click="it.to ? goCaps(it.to) : goSection(it.key)"
            >
              <IconSpan :name="it.icon" :size="16" /><span>{{ it.label }}</span>
              <span v-if="it.to" class="set-ext" aria-hidden="true"><IconSpan name="arrow-up-right" :size="14" /></span>
            </button>
            <span
              v-else
              class="set-row soon"
              :title="`${it.label} · 待建设（下一批或它自己的板）`"
            >
              <IconSpan :name="it.icon" :size="16" /><span>{{ it.label }}</span>
              <span class="soon-tag">待做</span>
            </span>
          </template>
        </template>

        <div class="set-navfoot">
          技能、工具、MCP、审计都收进了「能力中心」页；这里只保留你的常规、外观与记忆。
        </div>
      </aside>

      <main class="set-main">
        <!-- ============ 常规（C 七行）：只影响本人的聊天手感（按账号同步、本机 localStorage 兜底） ============ -->
        <section v-if="section === 'general'" class="set-sheet general" aria-label="常规">
          <div class="gen-head">
            <h1>常规</h1>
            <p>聊天手感设置——跟着你的账号走（换电脑登录还在，换账号互不串），改完立即生效，不用保存。</p>
          </div>

          <div class="gen-scroll">
            <div class="gen-card">
<div class="gen-grp">输入</div>
            <div class="gen-row" data-set-row="send-key">
              <div class="gen-main">
                <b>发送键</b>
                <small>按哪个键把消息发出去；另一种组合始终是换行（Shift+Enter 永远换行）。</small>
              </div>
              <div class="gen-seg" role="radiogroup" aria-label="发送键">
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.sendKey === 'enter'"
                  :class="{ on: prefs.sendKey === 'enter' }"
                  @click="prefs.sendKey = 'enter'"
                >
                  Enter 发送
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.sendKey === 'ctrl-enter'"
                  :class="{ on: prefs.sendKey === 'ctrl-enter' }"
                  @click="prefs.sendKey = 'ctrl-enter'"
                >
                  Ctrl+Enter 发送
                </button>
              </div>
            </div>


            </div>

            <div class="gen-card">
<div class="gen-grp">输出</div>
            <div class="gen-row" data-set-row="stream-output">
              <div class="gen-main">
                <b>流式输出</b>
                <small>开着是边生成边出字；关掉先等这一轮跑完，再一次性显示（内容不变，只是不滚屏）。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.streamOutput" aria-label="流式输出" />
                <span class="gen-state">{{ prefs.streamOutput ? '边生成边显示' : '跑完再显示' }}</span>
              </div>
            </div>
            <div class="gen-row" data-set-row="tools-open">
              <div class="gen-main">
                <b>工具调用默认展开</b>
                <small>助手查数据、调工具的过程明细：开着默认摊开；关掉默认收起，点一下再看。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.toolsOpen" aria-label="工具调用默认展开" />
                <span class="gen-state">{{ prefs.toolsOpen ? '默认展开' : '默认收起' }}</span>
              </div>
            </div>
            <div class="gen-row" data-set-row="show-thinking">
              <div class="gen-main">
                <b>过程显示</b>
                <small>展开每条回复的思考过程：开着默认展开；关掉默认收起，点哪条开哪条。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="showThink" aria-label="过程显示" />
                <span class="gen-state">{{ showThink ? '默认展开' : '默认收起' }}</span>
              </div>
            </div>
            <div class="gen-row" data-set-row="auto-retry">
              <div class="gen-main">
                <b>失败时自动重试</b>
                <small>网络抖一下、服务临时 5xx：自动再试 1 次，不打断你。鉴权失败/额度用完这类不会硬试。</small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.autoRetry" aria-label="失败时自动重试" />
                <span class="gen-state">{{ prefs.autoRetry ? '最多重试 1 次' : '失败就停' }}</span>
              </div>
            </div>


            </div>

            <div class="gen-card">
<div class="gen-grp">显示</div>
            <div class="gen-row" data-set-row="motion">
              <div class="gen-main">
                <b>动效强度</b>
                <small>折叠、滑入、扫光这些动画的强弱。跟随系统=听操作系统的「减少动态效果」开关。</small>
              </div>
              <div class="gen-seg" role="radiogroup" aria-label="动效强度">
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.motion === 'system'"
                  :class="{ on: prefs.motion === 'system' }"
                  @click="prefs.motion = 'system'"
                >
                  跟随系统
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.motion === 'full'"
                  :class="{ on: prefs.motion === 'full' }"
                  @click="prefs.motion = 'full'"
                >
                  标准
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.motion === 'reduced'"
                  :class="{ on: prefs.motion === 'reduced' }"
                  @click="prefs.motion = 'reduced'"
                >
                  减弱
                </button>
              </div>
            </div>
            <div class="gen-row" data-set-row="answer-size">
              <div class="gen-main">
                <b>回答字号</b>
                <small>只放大助手的回答正文；你的消息、按钮和表格不跟着变。</small>
              </div>
              <div class="gen-seg" role="radiogroup" aria-label="回答字号">
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.answerSize === 'standard'"
                  :class="{ on: prefs.answerSize === 'standard' }"
                  @click="prefs.answerSize = 'standard'"
                >
                  标准
                </button>
                <button
                  type="button"
                  role="radio"
                  :aria-checked="prefs.answerSize === 'large'"
                  :class="{ on: prefs.answerSize === 'large' }"
                  @click="prefs.answerSize = 'large'"
                >
                  大号
                </button>
              </div>
            </div>


            </div>

            <div class="gen-card">
<div class="gen-grp">提问</div>
            <div class="gen-row" data-set-row="ask-auto-continue">
              <div class="gen-main">
                <b>提问自动继续</b>
                <small>
                  助手反问、你又没空答时：开着 5 分钟后按最稳妥的默认往下走（写操作仍会停下等你）；关掉不自动继续，最多等你 8 分钟，到点助手改用文字问你。
                </small>
              </div>
              <div class="gen-ctl">
                <el-switch v-model="prefs.askAutoContinue" aria-label="提问自动继续" />
                <span class="gen-state">{{ prefs.askAutoContinue ? '5 分钟没答就继续' : '不自动继续' }}</span>
              </div>
            </div>


            </div>
<p class="gen-foot">
              这些是聊天手感，不是平台策略——技能、工具谁能用、每日额度在「能力中心」与「管理」里配。
            </p>

          </div>
        </section>

        <!-- ============ 外观：固定 ZCode 色板 + 主题三选一（2026-12-15 ZCode 配色 Q3-1） ============ -->
        <section v-else-if="section === 'appearance'" class="set-sheet general" aria-label="外观">
          <div class="gen-head">
            <h1>外观</h1>
            <p>工作台固定 ZCode 配色（企业后台、登录页不跟 ZCode 色板）；主题可选跟随系统、浅色或深色，明暗为整站共用。</p>
          </div>

          <div class="gen-scroll">
            <div class="gen-card">
              <div class="gen-grp">主题</div>
              <div class="gen-row" data-set-row="theme-mode">
                <div class="gen-main">
                  <b>主题</b>
                  <small>跟随系统会随操作系统浅色 / 深色自动切换；只保存在本机浏览器。</small>
                </div>
                <div class="gen-seg theme-seg" role="radiogroup" aria-label="主题">
                  <button
                    v-for="item in THEME_MODE_OPTIONS"
                    :key="item.value"
                    type="button"
                    role="radio"
                    :aria-checked="themeMode === item.value"
                    :class="{ on: themeMode === item.value }"
                    @click="setThemeMode(item.value)"
                  >
                    {{ item.label }}
                  </button>
                </div>
              </div>
            </div>
            <p class="gen-foot">工作台配色固定为 ZCode 中性色板；主题选择只影响本机，不写入账号。</p>
          </div>
        </section>

        <!-- ============ 记忆：开关 + 条数 + 入口 ============ -->
        <section v-else-if="section === 'memory'" class="set-sheet memory" aria-label="记忆">
          <div class="gen-head">
            <h1>记忆</h1>
            <p>你告诉助手的偏好会沉淀下来，换会话也不会忘。这里只管开关和入口，搜索、改、看出处都在记忆页做。</p>
          </div>
          <div class="gen-scroll">
            <div class="gen-card">
            <div class="gen-grp">长期记忆</div>
            <div class="set-card">
              <div class="set-line" data-set-row="memory-enabled">
                <div class="set-line-main">
                  <b>记住我的偏好</b>
                  <span class="set-line-sub">关掉后：不再把记忆发给模型，也不再保存新的；已经记下的不会删除。</span>
                </div>
                <el-switch
                  v-model="memPrefOn"
                  size="small"
                  :loading="memPrefSaving"
                  :disabled="!canManageMemory"
                  :title="canManageMemory ? '' : '当前账号没有管理记忆的权限'"
                  @change="onToggleMemPref"
                />
              </div>
              <div class="set-line" data-set-row="memory-usage">
                <div class="set-line-main">
                  <b>已记 {{ memCount }} / {{ memMax }} 条</b>
                  <span class="set-line-sub">条数越多，每轮对话越贵：记忆会和你的问题一起发给模型。</span>
                </div>
                <el-button v-if="memoryPageReachable" size="small" type="primary" plain @click="goMemoryPage">去记忆页</el-button>
                <span v-else class="set-line-sub">当前账号没有记忆页入口</span>
              </div>
            </div>
            </div>
            <p class="mem-note">记忆会按当前问题挑相关的几条带给模型（不再固定拿最近 30 条），没问到的不会被硬塞。</p>
          </div>
        </section>

        <!-- ============ 账号与安全：Q9-1 默认密码提醒开关 + 修改密码入口 ============ -->
        <section v-else-if="section === 'security'" class="set-sheet general" aria-label="账号与安全">
          <div class="gen-head">
            <h1>账号与安全</h1>
            <p>管理登录密码与默认密码提醒。</p>
          </div>
          <div class="gen-scroll">
            <div class="gen-card">
              <div class="gen-grp">账号安全</div>
              <div class="gen-row" data-set-row="default-pwd-reminder">
                <div class="gen-main">
                  <b>默认密码提醒</b>
                  <small>关闭后每次登录都不再提示更换默认密码；本次登录点过 × 后也可在这里重新打开恢复提醒。</small>
                </div>
                <div class="gen-ctl">
                  <el-switch
                    :model-value="!userStore.defaultPwdDismissed"
                    aria-label="默认密码提醒"
                    @change="onToggleDefaultPwdReminder"
                  />
                  <span class="gen-state">
                    {{ userStore.defaultPwdDismissed ? (userStore.defaultPwdPermanentlyDismissed ? '已关闭' : '本次登录已关闭') : '已开启' }}
                  </span>
                </div>
              </div>
              <div class="gen-row" data-set-row="change-password">
                <div class="gen-main">
                  <b>登录密码</b>
                  <small>修改当前账号的登录密码。</small>
                </div>
                <div class="gen-ctl">
                  <el-button size="small" @click="goChangePassword">去修改</el-button>
                </div>
              </div>
            </div>
          </div>
        </section>

      </main>
    </div>

    <!-- ZCode 参考模仿 Q3-1：搜索只定位、不改值；选中后跳分节、滚动到行并高亮约 2 秒 -->
    <div v-if="searchOpen" class="ss-mask" role="presentation" @click.self="closeSearch">
      <div class="ss-dialog" role="dialog" aria-modal="true" aria-label="搜索设置">
        <div class="ss-bar">
          <IconSpan name="search" :size="15" />
          <input
            ref="searchInputRef"
            v-model="searchQuery"
            class="ss-input"
            type="text"
            placeholder="搜索设置项…"
            aria-label="搜索设置项"
            autocomplete="off"
            @keydown="onSearchKey"
          />
          <button type="button" class="ss-esc" @click="closeSearch">Esc</button>
        </div>
        <div class="ss-list" role="listbox" aria-label="设置搜索结果">
          <button
            v-for="(r, i) in searchResults"
            :key="r.id"
            type="button"
            role="option"
            class="ss-it"
            :class="{ on: i === searchIdx }"
            :aria-selected="i === searchIdx ? 'true' : 'false'"
            @click="chooseSearch(r)"
            @mousemove="searchIdx = i"
          >
            <span class="ss-it-top">
              <b>{{ r.title }}</b>
              <span class="ss-tag">{{ SETTINGS_SECTION_LABEL[r.section] }}</span>
            </span>
            <span class="ss-desc">{{ r.desc }}</span>
          </button>
          <p v-if="!searchResults.length" class="ss-empty">没有匹配「{{ searchQuery.trim() }}」的设置项</p>
        </div>
        <div class="ss-foot">↑↓ 选择 · Enter 打开 · Esc 关闭</div>
      </div>
    </div>
  </div>
  <div v-else class="set-blocked" aria-hidden="true">
    <!-- 无权限时的占位根：v-if 为假只渲染注释节点，注释接不住过渡（见上方注释），这里留个真实元素 -->
  </div>
</template>

<script setup lang="ts">
/**
 * 工作台设置页（2026-12-11 Q7 收口版）。
 *
 * - 真路由：/agent/settings（左栏点「设置」整页跳；地址变、浏览器返回可用）；
 * - 只保留个人「常规 / 外观 / 记忆」；技能 / 工具 / MCP / 审计四项跳能力中心对应分节
 *   （平台转向 Q12，2026-12-14：改跳工作台自己的 /agent/caps，不出智能体工作台；旧后台那一份地址不变），
 *   避免两套页面各自维护、入口漂移；
 * - 外观（2026-12-15 ZCode 配色 Q3-1）：工作台固定 ZCode 中性色板，只保留主题三选一；
 *   企业后台与登录页不挂 data-palette，不跟 ZCode 色板；明暗仍是全站共用开关；
 * - 旧深链 ?s=skills|tools|mcp|audit 兼容：进入即转到能力中心同分节。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import BillingClosedNotice from '@/components/BillingClosedNotice/index.vue';
import { useUserStore } from '@/store/modules/user';
import { NOT_FOUND_ROUTE_PATH } from '@/router';
import { useSettingsStore } from '@/store/modules/settings';
import {
  getAssistantMemoryUsage,
  getAssistantMemoryPref,
  setAssistantMemoryPref,
} from '@/api/smartdock/assistant';
import { getAgentPrefs } from '@/components/Assistant/prefsStore';
import { getAssistant } from '@/components/Assistant/useAssistant';
import { legacyCapsSection } from '@/views/smartdock/assistant/caps/capsSections';
import { THEME_MODE_OPTIONS } from './appearancePresets';
import type { ThemeMode } from '@/utils/theme';
import {
  filterSettingsSearch,
  SETTINGS_SECTION_LABEL,
  type SettingsSearchEntry
} from './settingsSearch';

defineOptions({ name: 'AgentWorkspaceSettings' });

const route = useRoute();
const router = useRouter();
const userStore = useUserStore();
const prefs = getAgentPrefs(userStore.userId);
/** 过程显示（原模型弹层 T-2 开关）：与工作台共用同一个 assistant 单例，沿用既有 assistant:thinkShow:<userId> 持久化。 */
const assistant = getAssistant(userStore.userId);
const showThink = computed({
  get: () => assistant.state.showThink,
  set: (v: boolean) => assistant.setThinkShow(v)
});

/* ---------- 权限与身份 ---------- */
const perms = computed(() => userStore.permissions);
const canEditSkills = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:skill:edit'));
const canAudit = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:audit:query'));
/** 管理员视角=能审计 / 能改技能 / 有助手配置权；其余按成员/发布人视角（A′） */
const isManager = computed(
  () => canAudit.value || canEditSkills.value || perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:config')
);
const allowed = computed(() => perms.value.includes('*:*:*') || perms.value.includes('agentws:workspace:use'));
/** 发布人档与后端 ToolIdentity.from 同一套串（少一个就会被标成「成员」，与列表自相矛盾） */
const PUBLISHER_PERMS = ['smartdock:mission:edit', 'smartdock:mission:audit', 'smartdock:task:add', 'smartdock:task:edit', 'smartdock:audit:audit'];
const isAdminLevel = computed(() => isManager.value || userStore.roles.includes('superadmin') || userStore.roles.includes('admin'));
const canPublish = computed(() => isAdminLevel.value || PUBLISHER_PERMS.some((p) => perms.value.includes(p)));

const roleTextOf = computed(() => (isAdminLevel.value ? '管理员' : canPublish.value ? '发布人' : '成员'));
/** 右上角「身份 · 名字」：昵称本身就叫「管理员」时不重复（同左栏用户行的口径） */
const scopeText = computed(() => {
  const role = roleTextOf.value;
  const nick = (userStore.nickname || userStore.name || '').trim();
  return nick && nick !== role ? `${role} · ${nick}` : role;
});

/* ---------- 分节导航（只留个人常规/外观/记忆；能力四项跳能力中心） ---------- */
type SectionKey = 'general' | 'appearance' | 'memory' | 'security';
const SECTION_KEYS: readonly SectionKey[] = ['general', 'appearance', 'memory', 'security'];
interface NavItem {
  key: string;
  label: string;
  icon: string;
  ready?: boolean;
  to?: string;
}
const CAP_LINKS: NavItem[] = [
  { key: 'skills', label: '技能', icon: 'sparkles', ready: true, to: '/agent/caps?s=skills' },
  { key: 'tools', label: '工具', icon: 'wrench', ready: true, to: '/agent/caps?s=tools' },
  { key: 'mcp', label: 'MCP 服务', icon: 'globe', ready: true, to: '/agent/caps?s=mcp' },
  ...(canAudit.value
    ? [{ key: 'audit', label: '审计', icon: 'clipboard', ready: true, to: '/agent/caps?s=audit' } as NavItem]
    : [])
];
const navGroups = computed(() => {
  const generalRow = { key: 'general', label: '常规', icon: 'settings', ready: true } as NavItem;
  const appearanceRow = { key: 'appearance', label: '外观', icon: 'layers', ready: true } as NavItem;
  const memoryRow = { key: 'memory', label: '记忆', icon: 'brain', ready: true } as NavItem;
  const securityRow = { key: 'security', label: '账号与安全', icon: 'lock', ready: true } as NavItem;
  return [
    { label: '工作台', items: [generalRow, appearanceRow, memoryRow, securityRow] },
    // 首启向导承诺「以后可在设置 → 部署形态升级」；路由已建，这里补回唯一入口
    {
      label: '部署',
      items: [{ key: 'deployment', label: '部署形态', icon: 'layers', ready: true, to: '/agent/deployment' }]
    },
    { label: 'Agent 能力', items: CAP_LINKS }
  ];
});
const SECTION_LABEL: Record<SectionKey, string> = { general: '常规', appearance: '外观', memory: '记忆', security: '账号与安全' };
/** 分节状态跟地址：?s=memory / ?s=appearance 直达；旧 s=skills/tools/mcp/audit 统一跳能力中心 */
const section = ref<SectionKey>('general');
const currentLabel = computed(() => SECTION_LABEL[section.value]);
watch(
  () => route.query.s,
  (v) => {
    const legacy = legacyCapsSection(v);
    if (legacy) {
      void router.replace(`/agent/caps?s=${legacy}`);
      return;
    }
    const next: SectionKey = (SECTION_KEYS as readonly string[]).includes(v as string) ? (v as SectionKey) : 'general';
    if (next !== section.value) {
      section.value = next;
    }
  },
  { immediate: true }
);
// ===== ckys3 解锁板题7/题10：记忆分节（只做条数/开关/入口；编辑单点在记忆页） =====
const MEMORY_PAGE_PATH = '/ai/memory';
const canManageMemory = computed(() => perms.value.includes('*:*:*') || perms.value.includes('smartdock:assistant:memory:manage'));
const memoryPageReachable = computed(() => {
  try {
    const resolved = router.resolve(MEMORY_PAGE_PATH);
    const leaf = resolved.matched[resolved.matched.length - 1];
    return !!leaf && leaf.path !== NOT_FOUND_ROUTE_PATH && !resolved.name?.toString().startsWith('NotFound');
  } catch {
    return false;
  }
});
const memPrefOn = ref(true);
const memPrefSaving = ref(false);
const memCount = ref(0);
const memMax = ref(50);

async function loadMemoryPanel() {
  try {
    const usage = (await getAssistantMemoryUsage() as unknown as { data?: { count?: number; max?: number } })?.data;
    memCount.value = usage?.count ?? 0;
    memMax.value = usage?.max ?? 50;
  } catch {
    memCount.value = 0;
  }
  try {
    const pref = (await getAssistantMemoryPref() as unknown as { data?: { enabled?: boolean } })?.data;
    memPrefOn.value = pref?.enabled !== false;
  } catch {
    memPrefOn.value = true;
  }
}

async function onToggleMemPref(val: boolean | string | number) {
  const want = val === true;
  memPrefSaving.value = true;
  try {
    const r = (await setAssistantMemoryPref(want) as unknown as { data?: { enabled?: boolean } })?.data;
    memPrefOn.value = r?.enabled !== false;
  } catch {
    memPrefOn.value = !want;
  } finally {
    memPrefSaving.value = false;
  }
}

function goMemoryPage() {
  router.push(MEMORY_PAGE_PATH);
}

watch(
  section,
  (v) => {
    if (v === 'memory') {
      void loadMemoryPanel();
    }
  },
  { immediate: true }
);

/* ---------- 外观（2026-12-15 ZCode 配色 Q3-1）：固定 ZCode，只留主题三选一 ---------- */
const settingsStore = useSettingsStore();
const themeMode = computed(() => settingsStore.themeMode);
function setThemeMode(mode: ThemeMode) {
  settingsStore.setThemeMode(mode);
}
/** 默认密码提醒开关：打开恢复提醒，关闭永久不再提醒（只存本机） */
function onToggleDefaultPwdReminder(val: boolean | string | number) {
  if (val === true) userStore.restoreDefaultPwdPrompt();
  else userStore.dismissDefaultPwdPromptForever();
}
function goChangePassword() {
  void router.push('/user/profile?tab=resetPwd');
}

function goSection(key: string) {
  if (!(SECTION_KEYS as readonly string[]).includes(key)) return;
  if (key === section.value) return;
  section.value = key as SectionKey;
  // replace：切分节不堆历史，浏览器返回=离开设置页回工作台
  router.replace({ path: '/agent/settings', query: key === 'general' ? {} : { s: key } });
}
/** 能力四项的唯一入口：旧页内分节已删，点一下直达能力中心对应分节。
 *  这里接的是完整路径（CAP_LINKS.to），别再拼一次前缀，否则 ?s= 会变成整条 URL。 */
function goCaps(to: string) {
  void router.push(to);
}

/** 返回工作台：从工作台来的走浏览器返回（工作台会接回刚才的会话与草稿）；
 *  直接打开/刷新进来的没有上一页，就 push 到 /agent。
 *  600ms 内只认第一次点击：连点两下会触发两次 back，第二下会把工作台一起退掉。 */
let lastBackAt = 0;
function backToWorkbench() {
  const now = Date.now();
  if (now - lastBackAt < 600) return;
  lastBackAt = now;
  const back = (window.history.state as { back?: unknown } | null)?.back;
  if (typeof back === 'string' && (back === '/agent' || back.startsWith('/agent?'))) {
    router.back();
    return;
  }
  router.push('/agent');
}


/* ---------- 搜索设置（ZCode 参考模仿 Q3-1）：只定位不改值 ---------- */
const searchOpen = ref(false);
const searchQuery = ref('');
const searchIdx = ref(0);
const searchInputRef = ref<HTMLInputElement | null>(null);
const searchResults = computed(() => filterSettingsSearch(searchQuery.value));
let foundTimer: number | undefined;

watch(searchQuery, () => {
  searchIdx.value = 0;
});

function openSearch() {
  if (!allowed.value) return;
  searchOpen.value = true;
  searchQuery.value = '';
  searchIdx.value = 0;
  void nextTick(() => searchInputRef.value?.focus());
}
function closeSearch() {
  searchOpen.value = false;
}
function onSearchKey(e: KeyboardEvent) {
  const list = searchResults.value;
  if (e.key === 'Escape') {
    e.preventDefault();
    closeSearch();
    return;
  }
  if (e.key === 'ArrowDown') {
    e.preventDefault();
    if (list.length) searchIdx.value = (searchIdx.value + 1) % list.length;
    return;
  }
  if (e.key === 'ArrowUp') {
    e.preventDefault();
    if (list.length) searchIdx.value = (searchIdx.value - 1 + list.length) % list.length;
    return;
  }
  if (e.key === 'Enter') {
    e.preventDefault();
    const hit = list[searchIdx.value];
    if (hit) chooseSearch(hit);
  }
}
function highlightRow(id: string) {
  if (foundTimer) window.clearTimeout(foundTimer);
  document.querySelectorAll('.set-found').forEach((el) => el.classList.remove('set-found'));
  const el = document.querySelector(`[data-set-row="${id}"]`);
  if (!el) return;
  el.classList.add('set-found');
  el.scrollIntoView({ block: 'center' });
  foundTimer = window.setTimeout(() => el.classList.remove('set-found'), 2200);
}
function chooseSearch(r: SettingsSearchEntry) {
  closeSearch();
  if (r.to) {
    void router.push(r.to);
    return;
  }
  if (r.section === 'link') return;
  goSection(r.section);
  void nextTick(() => {
    window.setTimeout(() => highlightRow(r.id), 30);
  });
}
function onSearchHotkey(e: KeyboardEvent) {
  if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'k') {
    e.preventDefault();
    if (searchOpen.value) closeSearch();
    else openSearch();
  }
}

/* ---------- 挂载 ---------- */
onMounted(() => {
  if (!allowed.value) {
    void router.replace('/403');
  }
  document.addEventListener('keydown', onSearchHotkey);
});
onBeforeUnmount(() => {
  document.removeEventListener('keydown', onSearchHotkey);
  if (foundTimer) window.clearTimeout(foundTimer);
});
</script>

<style lang="scss" scoped>
/* 与工作台同一套令牌：底色 / 面板 / 文字都走 ZCode 令牌（明暗自动跟），1px 边、圆角 8/10、无阴影。
   尺寸照板里已过审的 A3 1:1 模拟：顶栏 48 / 子导航 264 / 列表 360 / 行 50；字号走令牌档位，
   个别 10 / 11px 的小标签是改版前就有的，登记在令牌基线里。 */
.set-ws {
  /* 本地色槽只做语义别名：值全部指向全局 ZCode 令牌，明暗自动跟。
     文字三档：--text-2 次级 / --mut 说明 / --faint 最淡（占位级，纸底与面板底都 ≥ 4.5:1）。
     动作色 --acc 是墨色不是色板主色：工作台动作色 = 文字色（Q13），蓝 / 陶土留给选中态与链接。 */
  --bd: var(--app-border);
  --bd-soft: var(--app-rule);
  --bg: var(--app-ground);
  --panel: var(--app-surface);
  --text: var(--app-text);
  --text-2: var(--app-muted);
  --mut: var(--app-faint);
  --faint: var(--el-text-color-placeholder);
  --fill: var(--app-raised);
  --hover: var(--app-raised);
  --well: var(--app-raised);
  --acc: var(--app-text);
  --acc-txt: var(--app-surface);
  --app-chrome: 0px;
  height: 100vh;
  height: 100dvh;
  display: flex;
  flex-direction: column;
  background: var(--bg);
  color: var(--text);
  font-size: 13px;
  line-height: 1.45;
}

/* Q5-1（2026-12-11）：本页唯一一个 EP 主按钮（记忆节的「去记忆页」）跟随本页墨色主色
   （--acc，令牌随色板与明暗走），不再露 Element 默认蓝；其余控件不动（本批只跟令牌，不改布局）。
   只覆盖 CSS 变量不够：theme-framed.scss 的 `.el-button--primary.is-plain` 直接写
   color / border-color，优先级压过变量继承——这里直接给属性和 hover 态，且选择器多一层
   `.set-ws` 作用域，稳定压住全局规则（批2 审查 P1-1）。 */
.set-ws :deep(.el-button.is-plain.el-button--primary) {
  --el-button-text-color: var(--acc-txt);
  --el-button-bg-color: var(--acc);
  --el-button-border-color: var(--acc);
  --el-button-hover-text-color: var(--acc-txt);
  --el-button-hover-bg-color: var(--acc);
  --el-button-hover-border-color: var(--acc);
  color: var(--acc-txt);
  background: var(--acc);
  border-color: var(--acc);
}
.set-ws :deep(.el-button.is-plain.el-button--primary:hover) {
  color: var(--acc-txt);
  background: var(--acc);
  border-color: var(--acc);
}

/* 顶栏 */
.set-top {
  flex: none;
  height: 48px;
  display: flex;
  align-items: center;
  gap: 0;
  padding: 0 18px;
  background: var(--panel);
  border-bottom: 1px solid var(--bd);
}
.set-back {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 6px 0 0;
  border: 0;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
  white-space: nowrap;

  &:hover {
    color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
    border-radius: 4px;
  }
}
.set-sep {
  width: 1px;
  height: 14px;
  margin: 0 12px;
  background: var(--bd);
  flex: none;
}
.set-crumb {
  display: flex;
  align-items: center;
  gap: 7px;
  font-size: 12px;
  color: var(--mut);

  b {
    font-weight: 500;
    color: var(--text);
  }
  .sl {
    color: var(--faint);
  }
}
.sp {
  flex: 1;
}
.set-scope {
  font-size: 11px;
  color: var(--mut);
  white-space: nowrap;
}

/* 主体：264 子导航 + 内容 */
.set-body {
  flex: 1;
  min-height: 0;
  display: flex;
}
.set-nav {
  width: 264px;
  flex: none;
  padding: 14px 12px 10px;
  display: flex;
  flex-direction: column;
  min-height: 0;
  overflow-y: auto;
}
.set-grp {
  padding: 12px 10px 5px;
  font-size: 11px;
  color: var(--mut);
}
.set-row {
  display: flex;
  align-items: center;
  gap: 9px;
  width: 100%;
  height: 32px;
  padding: 0 9px;
  border: 0;
  border-radius: 8px;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 13px;
  text-align: left;
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    background: var(--hover);
    color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
  }
  &.on {
    background: var(--app-active);
    color: var(--text);
    font-weight: 500;
  }
  .set-ext {
    margin-left: auto;
    color: var(--faint);
    font-size: 12px;
  }
  &.soon {
    color: var(--mut);
    cursor: default;

    &:hover {
      background: none;
      color: var(--mut);
    }
  }
}
.soon-tag {
  margin-left: auto;
  font-size: 11px;
  color: var(--mut);
}
.set-navfoot {
  margin-top: auto;
  padding: 10px 10px 2px;
  font-size: 11px;
  line-height: 1.7;
  color: var(--mut);
}

/* 内容区：白卡内再分 360 列表 + 详情 */
.set-main {
  flex: 1;
  min-width: 0;
  padding: 14px 16px 16px;
  display: flex;
}
.set-sheet {
  flex: 1;
  min-width: 0;
  display: flex;
  background: var(--panel);
  border: 1px solid var(--bd);
  border-radius: 10px;
  overflow: hidden;
}
.set-sheet.general {
  flex-direction: column;
  overflow: hidden;
}
.gen-head {
  padding: 18px 20px 12px;
  border-bottom: 1px solid var(--bd-soft);

  h1 {
    margin: 0;
    /* 旧兜底 20px；工作台最终标题在 Q5-1 覆盖段：桌面 26px / 窄屏 20px */
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
  p {
    margin: 4px 0 0;
    font-size: 11px;
    line-height: 1.55;
    color: var(--mut);
  }
}
.gen-scroll {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 20px 20px;
}
.gen-grp {
  margin: 18px 0 2px;
  font-size: 11px;
  line-height: 16px;
  color: var(--mut);
}
/* 2026-11-13 视觉批 Q0①：记忆分节的 .set-line 系列原来只有模板没有样式
   （真机计算值 display:block、零内距零边框），标题和说明被当同一段文字连排。
   形态按 08 节模拟图：标题在内容区顶部（和「常规」一样竖排），行与行之间发丝线，
   不套外框（外框会把「一条设置」画成一张卡，页面上别的分节都不是这个形状）。
   竖排这条同时是 390 档的修：默认 .set-sheet 是横向 flex，窄屏下卡片会被挤成一条竖字。 */
.set-sheet.memory {
  flex-direction: column;
  overflow: hidden;
}
.set-line {
  display: flex;
  align-items: center;
  gap: 16px;
  min-height: 52px;
  padding: 10px 0;

  & + .set-line {
    border-top: 1px solid var(--bd-soft);
  }

  > .el-switch,
  > .el-button {
    flex: none;
  }
}
.set-line-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;

  b {
    font-size: 13px;
    font-weight: 500;
    line-height: 20px;
    color: var(--text);
  }
}
.set-line-sub {
  display: block;
  font-size: 12px;
  line-height: 1.6;
  color: var(--mut);
}
.mem-note {
  margin: 10px 0 0;
  font-size: 12px;
  line-height: 1.6;
  color: var(--mut);
}
.gen-row {
  display: flex;
  align-items: center;
  gap: 16px;
  padding: 12px 0;
  border-bottom: 1px solid var(--bd-soft);

  &:last-of-type {
    border-bottom: 0;
  }
}
.gen-main {
  min-width: 0;

  b {
    display: block;
    font-size: 13px;
    font-weight: 500;
    line-height: 20px;
    color: var(--text);
  }
  small {
    display: block;
    margin-top: 2px;
    font-size: 11px;
    line-height: 1.6;
    color: var(--mut);
  }
}
.gen-ctl {
  flex: none;
  margin-left: auto;
  display: flex;
  align-items: center;
  gap: 8px;
}
.gen-state {
  font-size: 11px;
  color: var(--mut);
  white-space: nowrap;
}
.gen-seg {
  flex: none;
  margin-left: auto;
  display: inline-flex;
  gap: 2px;
  padding: 2px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--well);

  button {
    height: 26px;
    padding: 0 10px;
    border: 0;
    border-radius: 6px;
    background: transparent;
    color: var(--text-2);
    font: inherit;
    font-size: 11px;
    line-height: 26px;
    white-space: nowrap;
    cursor: pointer;

    &:hover {
      color: var(--text);
    }
    &.on {
      background: var(--panel);
      color: var(--text);
      box-shadow: 0 1px 2px color-mix(in srgb, var(--app-text) 8%, transparent);
    }
    &:focus-visible {
      outline: 2px solid var(--text);
      outline-offset: 1px;
    }
  }
}
.gen-foot {
  margin: 18px 0 0;
  padding-top: 12px;
  border-top: 1px solid var(--bd-soft);
  font-size: 11px;
  line-height: 1.6;
  color: var(--mut);
}
@media (max-width: 720px) {
  .gen-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }
  .gen-seg,
  .gen-ctl {
    margin-left: 0;
    align-self: flex-start;
  }
}

.set-list {
  width: 360px;
  flex: none;
  display: flex;
  flex-direction: column;
  min-height: 0;
  border-right: 1px solid var(--bd-soft);
}
.set-lhead {
  padding: 18px 18px 0;

  h1 {
    margin: 0;
    /* 旧兜底 20px；工作台最终标题在 Q5-1 覆盖段：桌面 26px / 窄屏 20px */
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
  p {
    margin: 4px 0 0;
    font-size: 11px;
    line-height: 1.55;
    color: var(--mut);
  }
}
.set-search {
  margin: 12px 16px 2px;
  width: calc(100% - 32px);

  :deep(.el-input__wrapper) {
    height: 32px;
    border-radius: 8px;
    box-shadow: 0 0 0 1px var(--bd) inset;
    background: var(--panel);
  }
  :deep(.el-input__inner) {
    font-size: 12px;
  }
}
.set-lgrouph {
  display: flex;
  align-items: center;
  padding: 10px 16px 4px;
  font-size: 11px;
  color: var(--mut);

  span:last-child {
    margin-left: auto;
    font-variant-numeric: tabular-nums;
  }
}
.set-rows {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 0 8px 4px;
}
.set-row2 {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 50px;
  padding: 5px 8px;
  border: 0;
  border-radius: 8px;
  background: none;
  color: inherit;
  font: inherit;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: var(--hover);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: -2px;
  }
  &.on {
    background: var(--app-active);
  }
}
.set-ic {
  width: 15px;
  height: 15px;
  flex: none;
  display: grid;
  place-items: center;
  color: var(--mut);

  .set-row2.on & {
    color: var(--text);
  }
}
.set-rmain {
  min-width: 0;
  flex: 1;
  display: block;
}
.set-name {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 500;
  line-height: 18px;
  color: var(--text);
  white-space: nowrap;
}
.set-tag {
  flex: none;
  padding: 0 5px;
  border-radius: 4px;
  background: var(--hover);
  color: var(--app-muted);
  font-size: 11px;
  font-weight: 400;
  line-height: 16px;
  white-space: nowrap;
}
.set-ds {
  display: block;
  margin-top: 1px;
  font-size: 11px;
  line-height: 16px;
  color: var(--mut);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.set-lempty {
  margin: 8px 16px;
  font-size: 11px;
  line-height: 1.6;
  color: var(--mut);
}
.set-lfoot {
  flex: none;
  padding: 9px 16px;
  border-top: 1px solid var(--bd-soft);
  font-size: 11px;
  line-height: 1.5;
  color: var(--mut);
}
.set-lfontlink {
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 11px;
  text-decoration: underline;
  cursor: pointer;

  &:hover {
    color: var(--text);
  }
}

/* 详情 */
.set-detail {
  flex: 1;
  min-width: 0;
  padding: 22px 26px 20px;
  overflow-y: auto;
}
.set-mback {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  margin: -4px 0 10px;
  padding: 0;
  border: 0;
  background: none;
  color: var(--text-2);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.set-dh {
  display: flex;
  align-items: center;
  gap: 8px;

  h2 {
    margin: 0;
    font-size: 20px;
    line-height: 26px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
}
.set-meta {
  margin-top: 4px;
  font-size: 11px;
  color: var(--mut);

  code {
    padding: 1px 4px;
    border-radius: 4px;
    background: var(--hover);
    color: var(--app-muted);
    font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
    font-size: 10px;
  }
}
.set-desc {
  margin: 12px 0 0;
  font-size: 13px;
  line-height: 1.7;
  color: var(--text-2);
}
.set-well {
  margin-top: 16px;
  padding: 2px 12px;
  border: 1px solid var(--bd-soft);
  border-radius: 8px;
  background: var(--well);
}
.set-kv {
  display: grid;
  grid-template-columns: 64px 1fr;
  gap: 10px;
  padding: 8px 0;
  font-size: 12px;
  line-height: 1.5;

  & + .set-kv {
    border-top: 1px solid var(--bd-soft);
  }
  b {
    font-weight: 400;
    color: var(--mut);
  }
  span {
    color: var(--text-2);
  }
  kbd {
    padding: 0 3px;
    border: 1px solid var(--bd);
    border-radius: 3px;
    font-family: inherit;
    font-size: 11px;
  }
}
.set-label {
  display: flex;
  align-items: center;
  margin: 16px 0 6px;
  font-size: 11px;
  color: var(--mut);

  span {
    margin-left: auto;
    font-variant-numeric: tabular-nums;
  }
}
.set-steps {
  margin: 0;
  padding: 0;
  list-style: none;

  li {
    display: flex;
    gap: 9px;
    padding: 3px 0;
    font-size: 12px;
    line-height: 1.6;
    color: var(--text-2);
  }
  .n {
    width: 14px;
    flex: none;
    color: var(--mut);
    font-variant-numeric: tabular-nums;
  }
}
.set-say {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;

  span {
    font-size: 12px;
    color: var(--text-2);
    white-space: nowrap;
  }
}
.set-actions {
  display: flex;
  gap: 8px;
  margin-top: 18px;
}
.set-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 32px;
  padding: 0 14px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text);
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;

  &:hover {
    border-color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
  }
  &:disabled {
    opacity: 0.6;
    cursor: default;
  }
  &.primary {
    background: var(--acc);
    border-color: var(--acc);
    color: var(--acc-txt);
  }
}
.set-hint {
  margin: 10px 0 0;
  font-size: 11px;
  line-height: 1.65;
  color: var(--mut);
}
.set-empty {
  margin-top: 2px;
  padding: 9px 12px;
  border: 1px dashed var(--bd);
  border-radius: 8px;
  background: var(--well);
  font-size: 11px;
  line-height: 1.6;
  color: var(--mut);
}
.set-dnote {
  margin: 10px 0 0;
  font-size: 12px;
  color: var(--mut);
}

/* 审计分节 */
.set-sheet.audit {
  flex-direction: column;
  padding: 18px 20px 10px;
  overflow: hidden;
}
.audit-hd {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  flex: none;

  h1 {
    margin: 0;
    /* 旧兜底 20px；工作台最终标题在 Q5-1 覆盖段：桌面 26px / 窄屏 20px */
    font-size: 20px;
    line-height: 28px;
    font-weight: 600;
    letter-spacing: -0.01em;
  }
  p {
    margin: 4px 0 0;
    max-width: 720px;
    font-size: 11px;
    line-height: 1.6;
    color: var(--mut);
  }
  .set-btn {
    margin-left: auto;
    flex: none;
  }
}
.audit-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin: 14px 0 10px;
  flex: none;

  .f-180 {
    width: 180px;
  }
  .f-160 {
    width: 160px;
  }
  .f-140 {
    width: 140px;
  }
  .f-330 {
    width: 330px;
  }
}
.audit-scroll {
  flex: 1;
  min-height: 0;
  overflow: auto;
}
.set-sheet.audit :deep(.el-pagination) {
  margin-top: 8px;
  justify-content: flex-end;
}

/* 工具分节（题2 甲：表格；390 在容器内横滚，和审计表同款） */
.set-sheet.tools {
  flex-direction: column;
  padding: 18px 20px 10px;
  overflow: hidden;

  .audit-hd p {
    max-width: 760px;
  }
}
.tools-table :deep(.el-table__cell) {
  padding: 9px 0;
  vertical-align: top;
}
.tool-nm {
  font-size: 13px;
  line-height: 18px;
  color: var(--text);
}
.tool-ds {
  margin-top: 2px;
  font-size: 11px;
  line-height: 16px;
  color: var(--mut);
}
.tool-mut {
  font-size: 12px;
  color: var(--mut);
}
.risk {
  font-size: 12px;
  color: var(--mut);

  &.r-high {
    color: var(--el-color-danger);
    font-weight: 500;
  }
  &.r-mid {
    color: var(--text-2);
  }
}
/* 窄屏工具行：分类/风险/权限/状态并成一行，跟在描述下面 */
.tool-meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--text-2);

  .tool-st-inline {
    display: inline-flex;

    &::before {
      content: '·';
      margin-right: 6px;
      color: var(--faint);
    }
  }
}
.tool-st {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--text-2);
  white-space: nowrap;

  .dot {
    width: 6px;
    height: 6px;
    border-radius: 50%;
    background: var(--faint);
    flex: none;

    &.d-ready {
      background: var(--el-color-success);
    }
    &.d-waiting {
      background: var(--el-color-warning);
    }
    &.d-admin {
      background: var(--app-text);
    }
    &.d-off {
      background: var(--app-faint);
    }
  }
}
.tools-foot {
  flex: none;
  margin: 10px 0 0;
  font-size: 11px;
  color: var(--mut);

  .set-lfontlink {
    margin-left: 4px;
  }
}
/* 手机档（992 断点，全仓统一）：子导航变横条；列表/详情单列切换，无横向溢出 */
@media (max-width: 992px) {
  .set-top {
    padding: 0 12px;
  }
  .set-crumb {
    display: none;
  }
  .set-sep {
    display: none;
  }
  .set-body {
    flex-direction: column;
  }
  .set-nav {
    width: auto;
    flex: none;
    flex-direction: row;
    /* Q5-1 手机档（板 STEP 2 验收）：六个分节全可见——390 一行放不下（528px），
       横滑又没有任何提示，MCP 与审计会被静默裁掉；改成换行两排，判据从「能滑到」变「看得见」 */
    flex-wrap: wrap;
    align-items: center;
    gap: 6px;
    padding: 8px 12px;
    overflow: visible;
    border-bottom: 1px solid var(--bd);
  }
    .set-grp,
  .set-navfoot {
    display: none;
  }
  .set-row {
    width: auto;
    flex: none;
    padding: 0 12px;
  }
  .set-row.soon {
    display: none;
  }
  .set-main {
    padding: 8px;
  }
  .set-sheet {
    border-radius: 8px;
  }
  .set-list {
    width: 100%;
    border-right: 0;
  }
  .set-list.is-hidden,
  .set-detail.is-hidden {
    display: none;
  }
  .set-detail {
    padding: 16px 16px 20px;
  }
  .set-sheet.audit {
    padding: 14px 12px 8px;
  }
  .audit-hd {
    flex-wrap: wrap;
  }
  .audit-hd .set-btn {
    margin-left: 0;
  }
  .audit-filters {
    .f-180,
    .f-160,
    .f-140,
    .f-330 {
      width: 100%;
    }
  }
}

/* 批 A Q5（2026-11-14）：开关打开色从业务蓝收中性深墨——工作台动作色 = 文字色（Q13 拍），
   蓝（含业务蓝）留给业务壳主操作；语义绿/红不动。「去记忆页」是主操作，保留品牌色。 */
:deep(.el-switch.is-checked .el-switch__core) {
  background-color: var(--app-text);
  border-color: var(--app-text);
}

/* ZCode 参考模仿 Q3-1：左侧「搜索设置」按钮 + 居中搜索弹层 + 目标行 2 秒高亮 */
.set-search {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  margin: 0 0 6px;
  padding: 0 9px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--mut);
  font: inherit;
  font-size: 12px;
  text-align: left;
  cursor: pointer;

  &:hover {
    border-color: var(--text-2);
    color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
  }
}
.set-search-tx {
  flex: 1;
  min-width: 0;
}
.set-search kbd {
  flex: none;
  padding: 1px 5px;
  border: 1px solid var(--bd);
  border-radius: 4px;
  background: var(--fill);
  color: var(--mut);
  font-family: inherit;
  font-size: 12px;
  line-height: 16px;
}
.set-found {
  position: relative;
  border-radius: 8px;
  background-color: var(--app-accent-soft, var(--app-active));
  box-shadow: 0 0 0 2px var(--app-accent, var(--text));
  transition:
    box-shadow 0.2s,
    background-color 0.2s;
}
.ss-mask {
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: flex-start;
  justify-content: center;
  padding: 18vh 12px 12px;
  background: var(--el-mask-color);
}
.ss-dialog {
  width: min(520px, 100%);
  max-height: min(62dvh, 480px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  box-shadow: var(--app-card-shadow);
  color: var(--text);
}
.ss-bar {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  height: 46px;
  padding: 0 12px;
  border-bottom: 1px solid var(--bd-soft);
  color: var(--mut);
}
.ss-input {
  flex: 1;
  min-width: 0;
  height: 32px;
  border: 0;
  outline: none;
  background: transparent;
  color: var(--text);
  font: inherit;
  font-size: 14px;
}
.ss-esc {
  flex: none;
  height: 22px;
  padding: 0 6px;
  border: 1px solid var(--bd);
  border-radius: 4px;
  background: var(--fill);
  color: var(--mut);
  font: inherit;
  font-size: 12px;
  cursor: pointer;
}
.ss-list {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 6px;
}
.ss-it {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  width: 100%;
  padding: 8px 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--text);
  font: inherit;
  text-align: left;
  cursor: pointer;
}
.ss-it.on {
  background: var(--app-active, var(--hover));
}
.ss-it-top {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  font-size: 13px;

  b {
    font-weight: 600;
  }
}
.ss-tag {
  margin-left: auto;
  flex: none;
  color: var(--mut);
  font-size: 12px;
}
.ss-desc {
  color: var(--text-2);
  font-size: 12px;
  line-height: 17px;
}
.ss-empty {
  margin: 20px 10px;
  color: var(--mut);
  font-size: 13px;
  text-align: center;
}
.ss-foot {
  flex: none;
  padding: 7px 12px;
  border-top: 1px solid var(--bd-soft);
  color: var(--mut);
  font-size: 12px;
}
@media (max-width: 640px) {
  .set-search {
    width: auto;
    flex: none;
    padding: 0 10px;
    margin: 0;
  }
  .set-search-tx,
  .set-search kbd {
    display: none;
  }
  .ss-mask {
    padding-top: 10vh;
  }
}

/* ============================================================
   2026-12-15 ZCode 配色拍板 Q5-1 / Q3-1：设置页外框 + 内容面板 + 分组白卡
   ============================================================ */
.set-ws {
  background: var(--app-frame);
  color: var(--text);
}
.set-top {
  height: 48px;
  padding: 0 16px;
  background: transparent;
  border-bottom: 0;
}
.set-crumb {
  gap: 6px;
  font-size: 14px;
  color: var(--mut);
  .sl {
    display: inline-flex;
    color: var(--faint);
  }
  b {
    font-weight: 500;
    color: var(--text);
  }
}
.set-scope {
  font-size: 12px;
  color: var(--mut);
}
.set-body {
  padding: 0;
  gap: 0;
}
.set-nav {
  width: 264px;
  padding: 12px 10px 10px;
  background: transparent;
  border: 0;
}
.set-nav .set-back {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  height: 32px;
  margin: 0 0 6px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--color-foreground-subtle, var(--app-muted));
  font-size: 14px;
  text-align: left;
  cursor: pointer;
  &:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
}
.set-search {
  height: 32px;
  margin: 0 0 6px;
  padding: 0 10px;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: 8px;
  background: transparent;
  color: var(--color-foreground-subtle, var(--app-faint));
  font-size: 12px;
  &:hover {
    background: var(--color-surface-hover, var(--app-raised));
    border-color: var(--color-border-hover, var(--app-border));
    color: var(--color-foreground, var(--app-text));
  }
}
.set-search kbd {
  border-color: var(--color-border, var(--app-border));
  background: var(--color-surface, var(--app-raised));
  color: var(--color-foreground-subtle, var(--app-faint));
}
.set-grp {
  padding: 12px 10px 4px;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.set-row {
  height: 32px;
  gap: 8px;
  padding: 0 10px;
  border-radius: 8px;
  color: var(--color-foreground-subtle, var(--app-muted));
  font-size: 14px;
  &:hover {
    background: var(--color-surface-hover, var(--app-raised));
    color: var(--color-foreground, var(--app-text));
  }
  &.on {
    background: var(--color-selected, var(--app-active));
    color: var(--color-foreground, var(--app-text));
    font-weight: 500;
  }
  .set-ext {
    display: inline-flex;
    align-items: center;
    color: var(--color-foreground-subtlest, var(--app-faint));
  }
}
.set-navfoot {
  padding: 10px 10px 2px;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.set-main {
  margin: 0 8px 8px 0;
  padding: 0;
  background: var(--color-background, var(--app-ground));
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: 12px;
  overflow: hidden;
}
.set-sheet {
  flex-direction: column;
  background: transparent;
  border: 0;
  border-radius: var(--dcs-radius-xs);
  overflow: hidden;
}
.gen-head {
  padding: 20px 24px 8px;
  border-bottom: 0;
  h1 {
    font-size: 26px;
    line-height: 34px;
    font-weight: 600;
  }
  p {
    margin-top: 4px;
    font-size: 14px;
    line-height: 1.5;
    color: var(--color-foreground-subtle, var(--app-faint));
  }
}
.gen-scroll {
  padding: 0 24px 24px;
}
.gen-card {
  margin-top: 12px;
  border: 1px solid var(--color-border, var(--app-border));
  border-radius: 12px;
  background: var(--color-card, var(--app-surface));
  overflow: hidden;
}
.gen-card > .gen-grp {
  margin: 0;
  padding: 10px 16px;
  border-bottom: 1px solid var(--color-border, var(--app-border));
  font-size: 12px;
  line-height: 18px;
  font-weight: 500;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.gen-card > .gen-row {
  margin: 0;
  padding: 14px 16px;
  border-bottom: 1px solid var(--color-border, var(--app-border));
  &:last-child {
    border-bottom: 0;
  }
}
.gen-main b,
.set-line-main b {
  font-size: 14px;
  font-weight: 500;
  line-height: 20px;
  color: var(--color-foreground, var(--app-text));
}
.gen-main small,
.set-line-sub {
  font-size: 14px;
  line-height: 1.5;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.gen-state {
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--app-faint));
}
.gen-seg {
  border-color: var(--color-border, var(--app-border));
  background: var(--color-surface, var(--app-raised));
  button {
    font-size: 12px;
    color: var(--color-foreground-subtle, var(--app-muted));
    &:hover {
      color: var(--color-foreground, var(--app-text));
    }
    &.on {
      background: var(--color-card, var(--app-surface));
      color: var(--color-foreground, var(--app-text));
      box-shadow: 0 1px 2px rgb(0 0 0 / 8%);
    }
  }
}
.theme-seg {
  flex-wrap: wrap;
}
.gen-foot {
  margin: 16px 0 0;
  padding-top: 12px;
  border-top: 0;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.set-card {
  border: 0;
  background: transparent;
}
.set-line {
  padding: 14px 16px;
  min-height: 0;
  & + .set-line {
    border-top: 1px solid var(--color-border, var(--app-border));
  }
}
.mem-note {
  margin: 12px 2px 0;
  font-size: 12px;
  color: var(--color-foreground-subtlest, var(--app-faint));
}
.set-ws :deep(.el-switch.is-checked .el-switch__core) {
  background-color: var(--color-primary, var(--app-text));
  border-color: var(--color-primary, var(--app-text));
}
@media (max-width: 992px) {
  .set-body {
    padding: 0;
  }
  .set-nav {
    width: auto;
    padding: 8px 12px;
    border-bottom: 1px solid var(--color-border, var(--app-border));
  }
  .set-nav .set-back {
    width: auto;
    margin: 0;
    padding: 0 10px;
  }
  .set-search {
    margin: 0;
  }
  .set-main {
    margin: 0;
    border: 0;
    border-radius: var(--dcs-radius-xs);
  }
  .gen-head {
    padding: 16px 16px 6px;
    h1 {
      font-size: 20px;
      line-height: 28px;
    }
  }
  .gen-scroll {
    padding: 0 12px 16px;
  }
  .gen-card > .gen-row {
    flex-direction: column;
    align-items: stretch;
    gap: 8px;
  }
  .gen-card > .gen-row .gen-seg,
  .gen-card > .gen-row .gen-ctl {
    margin-left: 0;
    align-self: flex-start;
  }
}
</style>
