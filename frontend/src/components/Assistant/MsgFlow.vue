<template>
  <!-- 多根组件：宿主 :class 无法透传到本节点（Vue 对 fragment 不做 attribute 继承），
       状态类一律走 prop 在此内部绑定；面板让位已上移宿主父层（Q8/Q9 统一廊位机制） -->
  <!-- 2026-12-07（02D）：新增 .chat-stage 包住滚动容器——左侧回合刻度搬到这里当固定层，
       不再随滚动容器一起被 translateY 平移（那就是红圈里"滚动时左侧刻度跳一下"的根因）。 -->
  <div class="chat-stage">
  <div ref="flowRef" class="dcs-flow" :class="{ full }">
    <!-- B2（2026-12-16）：切换会话加载历史时显示轻量骨架，加载完成/失败后撤下 -->
    <template v-if="state.opening">
      <div class="flow-skel" role="status" aria-live="polite" aria-label="正在加载会话">
        <span class="sk-line sk-bubble" />
        <span class="sk-line sk-body" />
        <span class="sk-line sk-body short" />
        <span class="sk-line sk-bubble sm" />
        <span class="sk-line sk-body" />
        <span class="sk-line sk-body short" />
        <span class="sk-text">正在加载会话…</span>
      </div>
    </template>
    <template v-else>
    <!-- 五需求批 R4b 演示模式进度条（sticky 顶）：进行中/暂停（HITL 等确认）/完成三态 + 停止钮；
         批17 Q7：速度档三键（步间等待时长）+ 完成态小结条（重播/收起，不再 3.2s 自灭） -->
    <div v-if="demoTotal" class="demo-bar" role="status" aria-live="polite">
      <IconSpan name="clapperboard" />
      <template v-if="demoDone">
        <b>演示完成</b>
        <span class="db-title">{{ demoTitle || '' }} · 共 {{ demoTotal }} 步{{ demoWaits ? ` · 等你把了 ${demoWaits} 次关` : '' }}</span>
      </template>
      <template v-else-if="demoPaused">
        <b>演示暂停</b><span class="db-title">{{ demoTitle || '剧本' }} · 完成上面的确认后自动继续 · 第 {{ demoStep }}/{{ demoTotal }} 步</span>
      </template>
      <template v-else>
        <b>演示进行中</b><span class="db-title">{{ demoTitle || '剧本' }} · 第 {{ demoStep }}/{{ demoTotal }} 步</span>
      </template>
      <span class="dbar"><i :style="{ width: Math.min(100, (demoStep / demoTotal) * 100) + '%' }" /></span>
      <span v-if="!demoDone" class="dspeed" role="group" aria-label="演示速度">
        <button
          v-for="s in DEMO_SPEEDS"
          :key="s.key"
          :class="{ on: demoSpeed === s.key }"
          :title="`演示速度：${s.label}（每步间隔约 ${s.gap / 1000} 秒，从下一步起生效）`"
          @click="setDemoSpeed(s.key)"
        >
          {{ s.label }}
        </button>
      </span>
      <button v-if="demoDone" @click="replayDemo">重播</button>
      <button v-if="demoDone" @click="stopDemo()">收起</button>
      <button v-if="!demoDone" @click="stopDemo(true)">停止演示</button>
    </div>
    <!-- G11（2026-12-01 查漏板）：长会话只载入尾部 100 条，更早的历史此前没有入口——
         顶部一行按钮按 id 游标向前翻一页（100 条），并到已显示内容前面 -->
    <button v-if="hasEarlier" class="load-earlier" type="button" :disabled="earlierBusy" @click="emit('load-earlier')">
      {{ earlierBusy ? '加载中…' : '加载更早的消息' }}
    </button>
    <hero-welcome
      v-if="!hideWelcome && state.turns.length === 0 && state.queue.length === 0"
      :newbie-use="state.newbieUse"
      :snap="snap"
      @pick="onPick"
      @fill="(t) => emit('fill', t)"
      @demo-start="startDemo"
      @tour="emit('tour')"
      @open-help="emit('open-help')"
    />
    <template v-for="(turn, ti) in state.turns" :key="turn.id">
      <!-- 批17 Q2：压缩分隔条——本回合之前发生过自动压缩（前文已打包成摘要） -->
      <div v-if="turn.compactedBefore" class="compact-mark" role="separator">
        <IconSpan name="inbox" :size="13" />
        已自动压缩 · 前面的对话打包成摘要{{ compactSavedText(turn.compactedBefore) }} · 关键结论与任务都在摘要里
      </div>
      <!-- 批A 回修（三审 P1）：自动压缩已熔断警示条——用户必须知道「压不动了」，否则只剩莫名报错 -->
      <div v-if="turn.compactionBlockedBefore" class="compact-mark blocked" role="separator">
        <IconSpan name="warn" :size="13" />
        {{ blockedText(turn.compactionBlockedBefore) }}
      </div>
      <!-- Q9-13：模型切换分隔线——只在不同模型相邻回合之间出现（第一轮不显示） -->
      <div v-if="showModelMark(ti)" class="model-mark" role="separator" :aria-label="`切换模型：${turn.model}`">
        <span>已切换模型 · {{ turn.model }}</span>
      </div>
      <!-- Q4-B：用户气泡右对齐、无头像；气泡 hover/focus 出复制/复制到输入框（照 ZCode 阅读节奏）
           Q9-22：确认 / 取消确认补跑轮不再多冒一条用户气泡 -->
      <div v-if="!turn.confirmResume" class="mrow-me" :class="{ first: ti === 0 }">
        <div class="me-wrap">
          <div class="bub" :data-tid="turn.id" :class="{ clamp: clampAble.has(turn.id) && !expandSet.has(turn.id) }">
            {{ turn.question }}
          </div>
          <button v-if="clampAble.has(turn.id)" class="bexp" :aria-expanded="expandSet.has(turn.id)" @click="toggleExpand(turn.id)">
            {{ expandSet.has(turn.id) ? '收起' : '展开全文' }}
          </button>
          <!-- Q13：发送时带附件卡片（项目样式：小胶囊；完整文件名悬停可读） -->
          <div v-if="turn.attachments && turn.attachments.length" class="me-atts" aria-label="本条消息附件">
            <span v-for="a in turn.attachments" :key="a.name" class="me-att" :title="a.name">
              <IconSpan name="paperclip" :size="12" />
              <span class="me-att-n">{{ a.name }}</span>
            </span>
          </div>
          <span v-if="fmtTime(turn.startedAt)" class="ts">{{ fmtTime(turn.startedAt) }}</span>
          <!-- Q8 消息编辑（板 20261227 Q8 ★ 方案 1，照 ZCode）：宿主开了入口时，只有最后一条用户消息把
               「复制到输入框」换成「编辑」（编辑 = 载入原文可改再发，包含复制到输入框）；更早的消息操作不变。
               正在编辑的那条不出操作按钮，改为常显「正在下方编辑」 -->
          <span v-if="editEnabled && meActs(ti, turn).editingHere" class="me-editing">
            <IconSpan name="pencil" :size="13" /> 正在下方编辑
          </span>
          <div v-else class="me-ops">
            <button type="button" class="me-op" :title="copiedId === turn.id ? '已复制' : '复制问题'" :aria-label="copiedId === turn.id ? '已复制' : '复制问题'" @click="copyQuestion(turn)">
              <IconSpan :name="copiedId === turn.id ? 'check' : 'clipboard'" :size="13" />
            </button>
            <button v-if="!(editEnabled && meActs(ti, turn).canEdit)" type="button" class="me-op" title="复制到输入框" aria-label="复制到输入框" @click="copyQuestionToDraft(turn)">
              <IconSpan name="pencil" :size="13" />
            </button>
            <button v-if="editEnabled && meActs(ti, turn).canEdit" type="button" class="me-op" title="编辑" aria-label="编辑" @click="emit('edit-begin', turn)">
              <IconSpan name="pencil" :size="13" />
            </button>
          </div>
        </div>
      </div>
      <!-- H10：秒针只发给在途回合（sending 时末轮；单飞行回合设计）——历史回合传 0，
           否则每秒一次的 now 更新会带动全部回合的重算链路（长会话百回合纯浪费） -->
      <turn-block
        :turn="turn"
        :turn-index="ti"
        :now="ti === state.turns.length - 1 && state.sending ? now : 0"
        :thread-id="state.threadId"
        :show-think="state.showThink"
        :active-plan-id="activePlanId"
        :plan-busy="planBusy"
        :auto-load-diffs="false"
        :thread-busy="state.sending"
        :hide-error-card="!!hideLastError && ti === state.turns.length - 1"
        :subagent-mode="subagentMode"
        :can-use-default-model="canUseDefaultModel"
        :current-is-default="currentIsDefault"
        @open-model-picker="emit('open-model-picker')"
        @retry-with-default="(t) => emit('retry-with-default', t)"
        @open-subagent="(id) => emit('open-subagent', id)"
        @plan-confirm="(id) => emit('plan-confirm', id)"
        @plan-adjust="(id, text) => emit('plan-adjust', id, text)"
        @plan-cancel="(id) => emit('plan-cancel', id)"
        @plan-collapse="emit('plan-collapse')"
        @resume="emit('resume')"
        @stop="emit('stop')"
        @elicit-done="(id) => emit('elicit-done', id)"
        @resolve-hitl="(a, r, e) => emit('resolve-hitl', a, r, e)"
        @new-session="emit('new-session')"
        @recover-interrupt="emit('recover-interrupt')"
        @resend="(t) => emit('resend', t)"
        @resend-run="(t) => emit('resend-run', t)"
        @branch="(t) => emit('branch', t)"
        @ask="(t) => emit('ask', t)"
        @fill="(t) => emit('fill', t)"
        @pgoto="(p) => emit('pgoto', p)"
        @mdnav="(u) => emit('mdnav', u)"
      />
    </template>
    <!-- Q2A：排队消息上屏灰气泡（半透明+排队中；发送时转正=shift 出队）。
         业务批4 Q8：排队长消息同款折叠（260px+渐隐）——排队条撑爆流区实锤；
         dsflash P1 回修：折叠必须配展开钮，否则长排队消息永久看不全 -->
    <div v-for="q in state.queue" :key="'p' + q.pendingId" class="mrow-me pending">
      <div class="bub" :class="{ clamp: q.text.length > 190 && !expandSet.has('p' + q.pendingId) }">{{ q.text }}</div>
      <button v-if="q.text.length > 190" class="bexp" :aria-expanded="expandSet.has('p' + q.pendingId)" @click="toggleExpand('p' + q.pendingId)">
        {{ expandSet.has('p' + q.pendingId) ? '收起' : '展开全文' }}
      </button>
      <span class="p-tag">排队中</span>
    </div>
    <!-- 批A-1：尾部悬挂压缩标记——system 行之后暂无新回合（刚压缩完重拉的形态） -->
    <div v-if="state.turns.length > 0 && state.lastCompaction" class="compact-mark" role="separator">
      <IconSpan name="inbox" :size="13" />
      已自动压缩 · 前面的对话打包成摘要{{ compactSavedText(state.lastCompaction) }} · 关键结论与任务都在摘要里
    </div>
    <div v-if="state.turns.length > 0 && state.lastCompactionBlocked" class="compact-mark blocked" role="separator">
      <IconSpan name="warn" :size="13" />
      {{ blockedText(state.lastCompactionBlocked) }}
    </div>
    <div class="flow-pad" />


    <!-- 回到底部钮（原型 tobot：距底>48px 且内容超一屏才出；点击回底自动恢复 followTail）。
         与活卡矩形实测重叠时不出——圆钮会压在卡内自由输入行上（真机实拍） -->
    <button
      ref="tobotEl"
      :class="{ 'is-hidden': !(showBack && !cardCovered) }"
      class="tobot"
      aria-label="回到底部"
      title="回到底部（有新内容会自动跟随）"
      @click="backToBottom"
    >
      <IconSpan name="arrow-down" />
    </button>
    </template>
  </div>
      <!-- 左侧回合刻度（2026-11-07 拍板 Q6 丙；2026-11-09 按 ZCode 真源码 ConversationTurnNavigator.tsx 重做；
           2026-12-07 02D 搬到滚动容器外当固定层）：形状=2px 高 × 12px 宽圆头短横杠；悬停按距离做"山峰"；
           不悬停时滚动位置对应那条变实色；悬停 120ms 出 320px 预览卡；回合 <2 条或留白不够时整条收起。 -->
      <nav
        v-if="railOn && !state.opening"
        ref="railEl"
        class="rail"
        aria-label="回合导航"
      >
        <div class="rail-in">
          <button
            v-for="(t, i) in railTurns"
            :key="t.id"
            type="button"
            class="rail-b"
            :aria-current="i === railActive ? 'location' : undefined"
            :aria-label="`跳到第 ${i + 1} 回合`"
            @mouseenter="railEnter(i, $event)"
            @mouseleave="railLeave()"
            @focus="railEnter(i, $event)"
            @blur="railLeave()"
            @click="railGoto(t)"
          >
            <span class="rail-bar" :class="`t-${railTone(i)}`" :style="railBarStyle(i)" />
          </button>
        </div>
        <!-- 预览卡在 .rail 内部按视口坐标定位（top 由脚本按刻度按钮的 rect 算），不随滚动平移 -->
        <div v-if="railCardAt >= 0 && railTurns[railCardAt]" class="rail-card" :style="{ top: `${railCardTop}px` }">
          <p class="rc-q">{{ railTurns[railCardAt].question }}</p>
          <p class="rc-a" :class="{ ph: !railPreview(railCardAt) }">{{ railPreview(railCardAt) || '还没有回答' }}</p>
        </div>
      </nav>
  </div>

  <!-- 选区悬浮操作条（原型 selbar：深色胶囊；选中回答文字→＋加入对话/🔍 追问。
       Q3（20261011 拍板A）：定位改选区上方（不盖选中行），贴 flow 顶自动回落下方、左右钳制在流内；
       滚动时按活选区重定位跟随（选区滚出可视区=隐藏），不再滞留视口原位脱钩） -->
  <div v-if="selBar && !state.opening" ref="selbarRef" class="selbar" :style="selbarStyle" role="toolbar" aria-label="选中文字操作">
    <button title="把选中文字复制到输入框（追加）" @click="onSelAppend"><IconSpan name="plus" :size="13" /> 加入对话</button>
    <button title="把选中文字复制到输入框追问" @click="onSelAsk"><IconSpan name="search" :size="13" /> 单独追问</button>
  </div>
</template>

<script setup lang="ts">
/**
 * 消息流（批E Task E2）：欢迎卡 / 用户气泡 / AI 回合块 / 排队灰气泡。
 * 滚动跟随：距底&lt;48px 才跟随（followTail 口径，父组件供给 follow 开关）。
 */
import type { AssistantState, AssistantTurn, HitlEdits } from './useAssistant';
import HeroWelcome, { type SnapItem } from './HeroWelcome.vue';
import TurnBlock from './TurnBlock.vue';
import IconSpan from './IconSpan.vue';
import { findVisibleHitlDock } from './util';
import { turnStateWord } from './assistantCtx';
import { userMessageActions, visibleUserTurnPosition } from './editState';
import { formatTurnTime } from './trace';
import { isWelcomeFlow, shouldStickToBottom } from './flowFollow';

const props = defineProps<{
  state: AssistantState;
  cur: () => AssistantTurn | null;
  follow: boolean;
  full?: boolean;
  snap?: SnapItem[];
  /** 批3.6：agent 工作台自带进门内容（intro 槽位），不再叠第二块欢迎卡——
   *  此前 /agent 空态是「工作台欢迎区 + MsgFlow 欢迎卡」两块叠着，卡片被挤到只剩 42%。
   *  会话页不传，行为一行不变。 */
  hideWelcome?: boolean;
  /** 题四甲：当前可操作的待确认计划卡 id（空串=没有） */
  activePlanId?: string;
  /** 计划决策请求在飞 */
  planBusy?: boolean;
  /** G11（2026-12-01 查漏板）：本会话还有更早的消息可加载（宿主按首屏是否满页判定） */
  hasEarlier?: boolean;
  /** G11：更早一页在途 */
  earlierBusy?: boolean;
  /** Q7-B：最新错误轮已有停靠横幅，流内不再重复铺错误卡 */
  hideLastError?: boolean;
  /** WP-E：agent 工作台启用子智能体单行摘要（普通会话页 / 悬浮抽屉不渲染） */
  subagentMode?: boolean;
  /** Q8 消息编辑：宿主是否接了「编辑」（接了才出入口；没接的宿主消息操作一行不变） */
  editEnabled?: boolean;
  /** Q4：管理员默认模型是否可用 / 当前是否就是默认（决定提示卡「用默认模型再问一次」显隐） */
  canUseDefaultModel?: boolean;
  currentIsDefault?: boolean;
}>();

/** 原型 .avatar：用户气泡右端首字圆标（昵称>账号兜底） */
const emit = defineEmits<{
  pick: [prompt: string];
  resume: [];
  /** Q12-② 停止思考（TurnBlock 思考胶囊旁中断入口，转发宿主 onStop） */
  stop: [];
  /** G3 反问卡收卡（TurnBlock 转发宿主 store 移除） */
  'elicit-done': [id: string];
  /** 题12 案1：结构化反问卡收卡（TurnBlock 转发宿主 store 移除） */
  resend: [text: string];
  /** BN-7：再问直发（TurnBlock 转发） */
  'resend-run': [text: string];
  'resolve-hitl': [approved: boolean, remember?: boolean, edits?: HitlEdits];
  'new-session': [];
  /** AU-35：错误卡恢复挂起确认（TurnBlock 转发） */
  'recover-interrupt': [];
  branch: [turn: AssistantTurn];
  ask: [text: string];
  pgoto: [payload: { missionId: string; missionName: string }];
  /** 批3 Q6 站内链导航（TurnBlock 转发；抽屉宿主收抽屉再跳） */
  mdnav: [url: string];
  /** 选区条：复制到输入框（append=true 追加；false 覆盖聚焦） */
  'draft-set': [text: string, append: boolean];
  /** BN-6：新手「帮我填一句」=回填输入框（不直接发，原型 stepsTry） */
  fill: [text: string];
  'scroll-lock': [el: HTMLElement | null];
  'open-help': [];
  /** 批17 Q7：界面导览（HeroWelcome 新手行 → 宿主 driver.js 聚光灯带看） */
  tour: [];
  /** G11（2026-12-01 查漏板）：加载更早一页消息（宿主拉取并前插重放） */
  'load-earlier': [];
  /** 题四甲：消息流计划表单卡的决策（宿主持有真正的发送/解闸逻辑） */
  'plan-confirm': [planId: string];
  'plan-adjust': [planId: string, feedback: string];
  'plan-cancel': [planId: string];
  'plan-collapse': [];
  /** WP-E：子智能体摘要行点击（TurnBlock 转发宿主打开右栏只读子会话页签） */
  'open-subagent': [runId: string];
  /** Q8 消息编辑：最后一条用户消息的「编辑」（宿主让共享状态机进编辑态） */
  'edit-begin': [turn: AssistantTurn];
  /** Q4：当天免费额度用完提示卡「换一个模型」→ 宿主打开输入条选择器（只切不重发） */
  'open-model-picker': [];
  /** Q4：当天免费额度用完提示卡「用默认模型再问一次」→ 宿主切回默认并按原问题重发一次 */
  'retry-with-default': [text: string];
}>();

const flowRef = ref<HTMLElement>();
const expandSet = ref(new Set<string>());
const now = ref(Date.now());
const copiedId = ref('');
let copiedTimer: ReturnType<typeof setTimeout> | null = null;

/** Q4-B：气泡 hover 复制（2 秒后复位对勾）；局域网 http 没有 Clipboard API，降级到 execCommand */
async function copyQuestion(turn: AssistantTurn) {
  let ok = false;
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(turn.question);
      ok = true;
    }
  } catch {
    ok = false;
  }
  if (!ok) {
    const ta = document.createElement('textarea');
    ta.value = turn.question;
    ta.style.cssText = 'position:fixed;left:-9999px;top:0';
    document.body.appendChild(ta);
    ta.select();
    try {
      ok = document.execCommand('copy');
    } catch {
      ok = false;
    } finally {
      ta.remove();
    }
  }
  if (!ok) {
    return; // 剪贴板不可用时不假装复制成功
  }
  copiedId.value = turn.id;
  if (copiedTimer) {
    clearTimeout(copiedTimer);
  }
  copiedTimer = setTimeout(() => {
    copiedId.value = '';
  }, 2000);
}
/** Q4-B：气泡 hover 复制到输入框——把原问题写进输入框（覆盖草稿，不发请求，不改原消息） */
function copyQuestionToDraft(turn: AssistantTurn) {
  emit('draft-set', turn.question, false);
}
/** Q8 消息编辑：这条用户消息出哪些操作（只有最后一条有「编辑」；正在编辑的那条显示标记）
 *  GLM54 P2-8：补跑轮（confirmResume）不渲染用户气泡也不占用户消息序号，序号按可见用户回合算 */
function meActs(index: number, turn: AssistantTurn) {
  const pos = visibleUserTurnPosition(props.state.turns, turn.id);
  return userMessageActions({
    index: pos.index >= 0 ? pos.index : index,
    total: pos.total,
    turnId: turn.id,
    editingTurnId: props.state.editing?.turnId ?? null
  });
}
onBeforeUnmount(() => {
  if (copiedTimer) {
    clearTimeout(copiedTimer);
  }
});

/** 回底钮显隐（48px 容差+内容超一屏；与 Drawer followTail 同口径但独立本地态） */
const showBack = ref(false);
const tobotEl = ref<HTMLButtonElement | null>(null);
/** 回底钮是否会被一张活卡压住（按屏幕矩形实测，不按回合位置猜） */
const cardCovered = ref(false);
function syncCardCovered() {
  const btn = tobotEl.value;
  if (!btn) {
    cardCovered.value = false;
    return;
  }
  const br = btn.getBoundingClientRect();
  const scope = flowRef.value;
  cardCovered.value = [...(scope?.querySelectorAll('.dcs-pfc, .dcs-ask, .dcs-elicit') ?? [])].some((el) => {
    const r = el.getBoundingClientRect();
    return r.bottom > br.top && r.top < br.bottom && r.right > br.left && r.left < br.right;
  });
}
/** 滚动高频入口：遮罩判定涉及多卡矩形，按帧合并，避免每个 scroll 都强制布局 */
let coverRaf = 0;
function scheduleSyncCovered() {
  if (!coverRaf) {
    coverRaf = requestAnimationFrame(() => {
      coverRaf = 0;
      syncCardCovered();
    });
  }
}
/** 活卡尺寸变化（第 4 行随打字长高、卡折叠/展开）也重算遮罩——不经过 scroll 事件 */
let cardRO: ResizeObserver | null = null;
function watchActiveCards() {
  if (!cardRO) {
    return;
  }
  cardRO.disconnect();
  flowRef.value?.querySelectorAll('.dcs-pfc, .dcs-ask, .dcs-elicit').forEach((el) => cardRO!.observe(el));
}
/** Q3 甲（2026-11-07 拍板，照 ZCode）：盯内容高度，不再枚举「回合数/字数/卡片状态」的 watch 键——
 *  以后新增任何卡片/图表都自动覆盖。只在「你本来就在底部」时跟（props.follow），上翻阅读不打扰。
 *  RO 回调只置脏 + rAF 贴底，避免在布局阶段同步写 scrollTop 把自身再触发一轮。 */
let contentRO: ResizeObserver | null = null;
let stickRaf = 0;
function stickToBottom() {
  if (stickRaf) {
    return;
  }
  stickRaf = requestAnimationFrame(() => {
    stickRaf = 0;
    // 工单5 M390-05：欢迎态（没有回合也没有排队）不自动贴底，打开/新会话停在顶部
    if (
      !shouldStickToBottom({
        follow: props.follow,
        turnCount: props.state.turns.length,
        queueCount: props.state.queue.length
      })
    ) {
      return;
    }
    const el = flowRef.value;
    if (el) {
      el.scrollTop = el.scrollHeight;
    }
  });
}
/** 工单5 M390-05：欢迎态 / 新会话把滚动位置设回 0，顶栏不盖住欢迎语第一行 */
function resetWelcomeScroll() {
  if (!isWelcomeFlow(props.state.turns.length, props.state.queue.length)) {
    return;
  }
  if (stickRaf) {
    cancelAnimationFrame(stickRaf);
    stickRaf = 0;
  }
  const el = flowRef.value;
  if (el) {
    el.scrollTop = 0;
  }
}
function watchContentHeight() {
  if (!contentRO) {
    return;
  }
  const el = flowRef.value;
  if (!el) {
    return;
  }
  contentRO.disconnect();
  // 直接子节点覆盖：回合、压缩条、演示条、flow-pad……哪个长高都算
  Array.from(el.children).forEach((c) => contentRO!.observe(c));
}
/** Q3（20261011 拍板A）：滚动时若选区悬浮条在场，rAF 节流重定位跟随活选区——
 *  选区滚出可视区由 onSelChange 的视口守卫自动隐藏，不再滞留原位脱钩 */
let selReposRaf = 0;
/** 条在场时 rAF 节流重定位（滚动/窗口缩放共用入口；选区滚出可视区由 onSelChange 视口守卫隐藏） */
function scheduleSelRepos() {
  if (selBar.value && !selReposRaf) {
    selReposRaf = requestAnimationFrame(() => {
      selReposRaf = 0;
      onSelChange();
    });
  }
}
function onFlowScroll() {
  const el = flowRef.value;
  if (!el) {
    return;
  }
  // 视觉席 U4-P0 回修：阈值 48→92——sticky 钮占底部 14~48px 带，旧阈值下末两行正被
  // 钮盖住时仍显示（"（"被压的实拍）；92 起 = 距底不足两行就隐钮，末行永不被盖
  showBack.value = el.scrollHeight - el.scrollTop - el.clientHeight > 92 && el.scrollHeight > el.clientHeight + 100;
  syncRail();
  scheduleSyncCovered();
  scheduleSelRepos();
}

/* ---- 左侧回合刻度（rail）——2026-11-09 按 ZCode 真源码重做；2026-12-07 搬到滚动容器外 ----
 * 形状/动画/交互全部对齐 `ZCode/packages/ui/src/v4/ConversationTurnNavigator.tsx`
 * 与 `conversationTurnNavigatorHelpers.ts:488-507`：
 *   常态 opacity .58；悬停距离 0/1/2 分别 1/.86/.72，比例见 railBarStyle；
 *   不悬停时"当前滚动位置那一条"给实色 + .9；预览卡延迟 120ms 打开。
 * **2026-12-07（红圈：滚动时左侧刻度跳一下）**：ZCode 的轨是**滚动容器外**的固定层
 * （`absolute inset-y-0 left-3 pointer-events-none`），旧实现把它放在滚动容器里、每帧
 * `translateY(scrollTop)` 反向平移来"假装固定"——滚动与绘制不同帧就会看到刻度跳。
 * 现在照 ZCode：`.rail` 挂在 `.chat-stage`（滚动容器外），纵向 `top:50%` 居中、完全不 translate；
 * 预览卡改用按钮的视口 rect 与轨自身 rect 求相对位置（原来靠父层平移才能对齐）。 */
const railH = ref(0);
/** 消息列左缘的可用留白（px）——刻度 22px 轨要完整放进去，否则会压到正文 */
const railGutter = ref(0);
/** 容器宽度：Q9-11 对齐 ZCode 的 800px 硬门槛（原 864px 偏窄） */
const railW = ref(0);
const railHover = ref(-1);
const railCardAt = ref(-1);
const railCardTop = ref(0);
/** 滚动位置对应的当前回合（ZCode 的 activeItemIndex）：顶端越过 96px 探针线的最后一轮 */
const railActive = ref(-1);
const railEl = ref<HTMLElement>();
let railCardTimer: ReturnType<typeof setTimeout> | undefined;
/** 合帧：滚动事件每帧可能来好几次，逐条 getBoundingClientRect 会强制同步布局 */
let railRaf = 0;
/** Q9-22：确认 / 取消确认补跑轮不算新提问，不进回合刻度 */
const railTurns = computed(() => props.state.turns.filter((t) => !t.confirmResume));
/** ZCode：items.length < 2 直接不渲染；容器窄于 800px 整条隐藏。这里再加"留白放得下 22px 轨" */
const railOn = computed(() => railTurns.value.length >= 2 && railW.value >= 800 && railGutter.value >= 24);
function syncRail() {
  if (railRaf) {
    return;
  }
  railRaf = requestAnimationFrame(() => {
    railRaf = 0;
    measureRail();
  });
}
function measureRail() {
  const el = flowRef.value;
  if (!el) {
    return;
  }
  // 轨现在挂在滚动容器外（.chat-stage）且不 translate，这里只需轨道自身可用高度
  railH.value = Math.max(0, el.clientHeight - 28);
  railW.value = el.clientWidth;
  // 留白实测：取第一条消息列元素左缘到容器左缘的距离（列是居中定宽的，逐条都一样）
  const first = el.querySelector<HTMLElement>(':scope > .mrow-me');
  railGutter.value = first ? Math.max(0, Math.round(first.getBoundingClientRect().left - el.getBoundingClientRect().left)) : 0;
  // 当前回合：用户气泡顶端越过视口上方 96px 探针线的最后一轮
  const bubs = el.querySelectorAll<HTMLElement>(':scope > .mrow-me .bub[data-tid]');
  let active = -1;
  const probe = el.getBoundingClientRect().top + 96;
  bubs.forEach((b) => {
    if (b.getBoundingClientRect().top <= probe) {
      active += 1;
    }
  });
  railActive.value = active;
}
/* ZCode resolveConversationTurnNavigatorBarVisualState：山峰按距离衰减。
   本仓留白只有 24px（ZCode 那边是完整 48px 侧栏），峰值比例 2.6→2.2、
   近邻 1.7→1.6，让最宽那条（22px）刚好填满留白、不越界不被裁。 */
function railBarStyle(i: number): Record<string, string> {
  const h = railHover.value;
  if (h >= 0) {
    const d = Math.abs(i - h);
    if (d === 0) return { transform: 'scaleX(2.2)', opacity: '1' };
    if (d === 1) return { transform: 'scaleX(1.6)', opacity: '0.86' };
    if (d === 2) return { transform: 'scaleX(1.25)', opacity: '0.72' };
    return { transform: 'scaleX(1)', opacity: '0.58' };
  }
  // 不悬停：全部常态；滚到的那一条压实色（透明度 .9）
  return { transform: 'scaleX(1)', opacity: i === railActive.value ? '0.9' : '0.58' };
}
/** 色调：悬停的峰用正文色，其余用 40% 淡色（ZCode focus/muted 两档） */
function railTone(i: number): 'peak' | 'muted' {
  const h = railHover.value;
  if (h >= 0) {
    return i === h ? 'peak' : 'muted';
  }
  return i === railActive.value ? 'peak' : 'muted';
}
/** 悬停立刻生效（山峰要跟手），预览卡延迟 120ms（ZCode openDelay）。
 *  注意 ev.currentTarget 只在派发期间有效（规范：派发结束即置 null），必须在进入时同步抓住元素，
 *  否则延迟回调里拿到 null，卡永远不出来（2026-11-09 实测踩到）。 */
function railEnter(i: number, ev: Event) {
  railHover.value = i;
  const btn = ev.currentTarget as HTMLElement | null;
  if (railCardTimer) {
    clearTimeout(railCardTimer);
  }
  railCardTimer = setTimeout(() => {
    const rail = railEl.value;
    if (!btn || !rail) {
      return;
    }
    const b = btn.getBoundingClientRect();
    const r = rail.getBoundingClientRect();
    // 卡按 CSS translateY(-50%) 垂直居中在刻度上（ZCode HoverCard align=center），
    // 这里只把中线夹在轨内，防末几条把卡甩出可视区
    const center = Math.round(b.top - r.top + b.height / 2);
    railCardTop.value = Math.max(58, Math.min(center, railH.value - 58));
    railCardAt.value = i;
  }, 120);
}
function railLeave() {
  railHover.value = -1;
  railCardAt.value = -1;
  if (railCardTimer) {
    clearTimeout(railCardTimer);
    railCardTimer = undefined;
  }
}
/** 预览卡回答段：优先正文纯文本，其次流式缓冲；压成单段便于 3 行截断 */
function railPreview(i: number): string {
  const t = railTurns.value[i];
  if (!t) {
    return '';
  }
  const raw = t.answerHtml ? t.answerHtml.replace(/<[^>]+>/g, ' ') : t.bufText || '';
  return raw.replace(/\s+/g, ' ').trim();
}
/** Q9-21：跳转滚动尊重系统「减少动态效果」偏好（开启时直接跳，不播平滑动画） */
function scrollBehavior(): ScrollBehavior {
  try {
    return typeof window !== 'undefined' &&
      typeof window.matchMedia === 'function' &&
      window.matchMedia('(prefers-reduced-motion: reduce)').matches
      ? 'auto'
      : 'smooth';
  } catch {
    return 'smooth';
  }
}
function railGoto(t: AssistantTurn) {
  const el = flowRef.value?.querySelector(`[data-tid="${t.id}"]`);
  el?.scrollIntoView({ block: 'start', behavior: scrollBehavior() });
  railLeave();
}
/** Q9-21：展开大工具组后高度变化，重算当前回合定位 */
function onFlowLayoutChange() {
  nextTick(syncRail);
}
watch(
  () => props.state.turns.length,
  () => nextTick(syncRail)
);

// 卡挂载/收起后矩形会变（不经过滚动），补两次同步
watch(
  () => props.state.turns.map((t) => `${t.askUsers?.length ?? 0}:${t.plan?.status ?? ''}`).join('|'),
  () =>
    nextTick(() => {
      watchActiveCards();
      syncCardCovered();
    })
);
onMounted(() => {
  cardRO = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(() => syncCardCovered());
  contentRO = typeof ResizeObserver === 'undefined' ? null : new ResizeObserver(() => stickToBottom());
  window.addEventListener('smartdock-layout-change', onFlowLayoutChange);
  nextTick(() => {
    watchActiveCards();
    syncCardCovered();
    watchContentHeight();
    resetWelcomeScroll();
    syncRail();
  });
});
/** 回合增删/换会话后子节点变了，重新挂观察（RO 本身不感知「新增节点」） */
watch(
  () => [props.state.turns.length, props.state.threadId],
  () =>
    nextTick(() => {
      watchContentHeight();
      resetWelcomeScroll();
    })
);
onBeforeUnmount(() => {
  window.removeEventListener('smartdock-layout-change', onFlowLayoutChange);
  cardRO?.disconnect();
  cardRO = null;
  contentRO?.disconnect();
  contentRO = null;
  if (stickRaf) {
    cancelAnimationFrame(stickRaf);
    stickRaf = 0;
  }
  if (railRaf) {
    cancelAnimationFrame(railRaf);
    railRaf = 0;
  }
  if (coverRaf) {
    cancelAnimationFrame(coverRaf);
    coverRaf = 0;
  }
});
function backToBottom() {
  const el = flowRef.value;
  if (el) {
    el.scrollTop = el.scrollHeight;
  }
  showBack.value = false;
}

/** 选区悬浮条：选区在流内且在流可视区（视口外守卫）才出。
 *  Q3（20261011 拍板A）：状态存锚点几何（选区上下沿/水平中心/流边界），最终位置由
 *  selbarStyle 按实测条尺寸解算——上方优先、贴顶回落下方、左右钳制；滚动重定位复用本函数 */
interface SelBarAnchor {
  anchorX: number;
  anchorTop: number;
  anchorBottom: number;
  flowLeft: number;
  flowRight: number;
  flowTop: number;
  text: string;
}
const selBar = ref<SelBarAnchor | null>(null);
const selbarRef = ref<HTMLElement>();
/** 条实测尺寸：量到前不显示（避免估值→实测首帧跳变），量到后跨选区复用，值不变不换引用防抖动 */
const selbarSize = ref<{ w: number; h: number } | null>(null);
watch(
  selBar,
  async (v) => {
    if (!v) {
      return;
    }
    await nextTick();
    const r = selbarRef.value?.getBoundingClientRect();
    if (r && r.width > 0 && (r.width !== selbarSize.value?.w || r.height !== selbarSize.value?.h)) {
      selbarSize.value = { w: r.width, h: r.height };
    }
  },
  { flush: 'post' }
);
const selbarStyle = computed(() => {
  const s = selBar.value;
  if (!s || !selbarSize.value) {
    return { visibility: 'hidden' as const, left: '0px', top: '0px' };
  }
  const { w, h } = selbarSize.value;
  let top = s.anchorTop - h - 8;
  if (top < s.flowTop + 4) {
    top = s.anchorBottom + 8;
  }
  const minX = s.flowLeft + 8;
  const left = Math.min(Math.max(s.anchorX - w / 2, minX), Math.max(minX, s.flowRight - w - 8));
  return { visibility: 'visible' as const, left: left + 'px', top: top + 'px' };
});
function onSelChange() {
  const sel = document.getSelection();
  const flow = flowRef.value;
  if (!sel || sel.isCollapsed || !sel.toString().trim() || !flow) {
    selBar.value = null;
    return;
  }
  const anchor = sel.anchorNode;
  if (!anchor || !flow.contains(anchor.nodeType === 1 ? (anchor as HTMLElement) : anchor.parentElement)) {
    selBar.value = null;
    return;
  }
  const rect = sel.getRangeAt(0).getBoundingClientRect();
  const fr = flow.getBoundingClientRect();
  if (rect.bottom < fr.top || rect.top > fr.bottom || rect.width === 0) {
    selBar.value = null;
    return;
  }
  selBar.value = {
    anchorX: rect.left + rect.width / 2,
    anchorTop: rect.top,
    anchorBottom: rect.bottom,
    flowLeft: fr.left,
    flowRight: fr.right,
    flowTop: fr.top,
    text: sel.toString().trim().slice(0, 500)
  };
}
function clearSel() {
  document.getSelection()?.removeAllRanges();
  selBar.value = null;
}
function onSelAppend() {
  if (selBar.value) {
    // BN-13 原型 selAdd：追加带「引用：」前缀
    emit('draft-set', '引用：「' + selBar.value.text.slice(0, 400) + '」', true);
  }
  clearSel();
}
function onSelAsk() {
  if (selBar.value) {
    // BN-13 原型 selAsk：覆盖为「关于「…」再问：」句式（上限 400 字）
    emit('draft-set', '关于「' + selBar.value.text.slice(0, 400) + '」再问：', false);
  }
  clearSel();
}

function fmtTime(ts: number): string {
  // Q9-19：自然日分档（今天只显时分 / 昨天 / M月D日 / 跨年完整日期），不再伪造「今天 + 打开时刻」
  return formatTurnTime(ts);
}
/** Q9-13：相邻两个已提交回合模型不同才出分隔线；首轮静默；确认补跑轮沿用上一回合并跳过 */
function showModelMark(ti: number): boolean {
  const cur = props.state.turns[ti];
  if (!cur || cur.confirmResume || !cur.model) {
    return false;
  }
  let prev: AssistantTurn | undefined;
  for (let j = ti - 1; j >= 0; j--) {
    if (!props.state.turns[j].confirmResume) {
      prev = props.state.turns[j];
      break;
    }
  }
  return !!prev?.model && prev.model !== cur.model;
}

/* 批A 回修（三审 P1）+ 二审 P2：压缩警示条人话——三种形态各一句白话 + 兜底 */
function blockedText(m: { reason?: string }): string {
  if (m?.reason === 'summary_failed_once') {
    return '本次自动压缩没成功：模型可能暂时忘记较早的内容。重问一下关键信息即可；连续失败会自动停手并再次提示。';
  }
  if (m?.reason === 'rapid_refill') {
    return '自动压缩已暂停：每次压完马上又满，可能是某次查询结果太大。建议缩小查询范围，或新建会话继续。';
  }
  if (m?.reason === 'summary_failed') {
    return '自动压缩已暂停：连续几次都没能把前文打包成摘要。已有对话不受影响；建议新建会话继续。';
  }
  return '自动压缩已暂停：本会话上下文接近上限，建议新建会话继续。';
}

/** 批A-1：压缩分隔条的省量人话——优先给前后字数（"82,400 → 11,300 tokens，省下约 86%"），
 *  只有百分比也能看；缺数静默不显示。 */
function compactSavedText(m: { beforeTokens?: number | null; afterTokens?: number | null }): string {
  if (typeof m.beforeTokens === 'number' && typeof m.afterTokens === 'number' && m.beforeTokens > m.afterTokens && m.beforeTokens > 0) {
    const pct = Math.round(((m.beforeTokens - m.afterTokens) / m.beforeTokens) * 100);
    const from = m.beforeTokens.toLocaleString('zh-CN');
    const to = m.afterTokens.toLocaleString('zh-CN');
    if (pct >= 5) {
      return `（${from} → ${to} tokens，省下约 ${pct}%）`;
    }
    return `（${from} → ${to} tokens）`;
  }
  return '';
}
/**
 * 业务批4 Q8（ZCode 口径）：折叠判定从字符数改**高度测量**——190 字符在多换行/短句
 * 场景两头失准（短字符多换行超 260px 不折、长中文单行块 190 字才 5 行折了个寂寞）。
 * turns 变化后 nextTick 实测每条用户气泡 scrollHeight（>270px=需折），存 clampAble。
 */
const clampAble = ref(new Set<string>());
function measureClamp() {
  const root = flowRef.value;
  if (!root) {
    return;
  }
  const next = new Set<string>();
  root.querySelectorAll<HTMLElement>('.mrow-me .bub[data-tid]').forEach((el) => {
    if (el.scrollHeight > 270) {
      next.add(el.dataset.tid || '');
    }
  });
  clampAble.value = next;
}
/** m3 P1-6：resize 时选区重定位+折叠复测共用一个入口（都只读 DOM 挂类/标集合，幂等） */
function onWinResize() {
  scheduleSelRepos();
  nextTick(measureClamp);
  nextTick(syncCardCovered);
  // 2026-11-09 代码席 P2：抽屉↔全屏/窗口缩放会改容器高度，刻度间距必须跟着重算，
  // 否则刻度还按旧高度均分，末几个点跑出可视区
  nextTick(syncRail);
}
watch(
  () => props.state.turns.length,
  () => {
    nextTick(measureClamp);
  },
  { immediate: true }
);
function toggleExpand(id: string) {
  const s = new Set(expandSet.value);
  if (s.has(id)) {
    s.delete(id);
  } else {
    s.add(id);
  }
  expandSet.value = s;
}
function onPick(prompt: string) {
  emit('pick', prompt);
}

/** 五需求批 R4b 演示模式续跑器：欢迎卡剧本装填队列，sending 收口后自动发下一步。
 *  发送通道复用 pick（与建议卡同路）；HITL 卡在场（末回合 phase=waiting）暂停等你
 *  确认——确认触发 resume 后 sending 再走一轮 true→false，本 watch 自然接续；
 *  停止/出错即中止整场演示（与用户手动停同效，不吞队列外消息）。 */
const demoQueue = ref<string[]>([]);
const demoTotal = ref(0);
const demoStep = ref(0); // 已发出步数（1 起）
const demoDone = ref(0); // 完成态时间戳：>0 显示「演示完成」，3.2s 后收条
let demoTimer = 0;
/** 三审回修（m3 P1）：最近一步演示剧本文本——sending 收口时比对末回合问题，
 *  用户中途自己插话（末回合≠剧本步）则演示让位终止，不再把剧本下一步塞进用户的对话 */
let demoLastSent = '';
/** 全量剧本快照（六审回修 m3/glm53）：停止演示时用来从宿主排队队列摘除剧本步——
 *  emit('pick') 在 sending 窗口被 send() 排进 state.queue，不清会变灰气泡逐条自动发出 */
const demoScript = ref<string[]>([]);
/** 业务批8 Q5：当前幕名（顶条预告「第 N 幕名 · 第 N/M 步」） */
const demoTitle = ref('');
/** 批17 Q7：暂停计数（HITL 等确认次数，完成小结条「等你把了 N 次关」） */
const demoWaits = ref(0);
/** 批17 Q7：速度档（步间等待 ms；持久化全局键，坏值回正常档） */
const DEMO_SPEEDS = [
  { key: 'slow', label: '慢速', gap: 2400 },
  { key: 'normal', label: '正常', gap: 1200 },
  { key: 'fast', label: '快速', gap: 500 }
] as const;
const DEMO_SPEED_KEY = 'assistant:demoSpeed';
const demoSpeed = ref<(typeof DEMO_SPEEDS)[number]['key']>(
  (() => {
    try {
      const saved = localStorage.getItem(DEMO_SPEED_KEY);
      return DEMO_SPEEDS.some((s) => s.key === saved) ? (saved as (typeof DEMO_SPEEDS)[number]['key']) : 'normal';
    } catch {
      return 'normal';
    }
  })()
);
function setDemoSpeed(key: (typeof DEMO_SPEEDS)[number]['key']) {
  demoSpeed.value = key;
  try {
    localStorage.setItem(DEMO_SPEED_KEY, key);
  } catch {
    /* 存储不可用忽略 */
  }
}
const demoGap = computed(() => DEMO_SPEEDS.find((s) => s.key === demoSpeed.value)?.gap ?? 1200);
const demoPaused = computed(() => {
  const last = props.state.turns.at(-1);
  // 六审回修补丁：末步等确认也算暂停（原 demoQueue>0 条件下末步亮"进行中"，卡在等却
  // 显示进行中——确认后本就自动收口，文案"完成上面的确认后自动继续"对末步同样成立）
  return demoTotal.value > 0 && last?.phase === 'waiting';
});
/** 剥掉 HITL 确认/取消补跑轮在问题前加的标记前缀（useAssistant resumeTurn），
 *  演示对账按用户可见原文比对——严格等号会把「（确认执行）xxx」当用户插话误杀演示 */
function stripDemoPrefix(q: string): string {
  return q.replace(/^（(确认执行|已取消)）/, '');
}
function startDemo(steps: string[], title?: string) {
  if (!steps.length) {
    return;
  }
  window.clearTimeout(demoTimer);
  demoDone.value = 0;
  demoTotal.value = steps.length;
  demoStep.value = 1;
  demoTitle.value = title || '';
  demoWaits.value = 0;
  demoQueue.value = steps.slice(1);
  demoScript.value = steps.slice();
  demoLastSent = steps[0];
  emit('pick', steps[0]);
}
/** 批17 Q7：重播=同剧本同幕名原样再跑（完成小结条的「重播」） */
function replayDemo() {
  if (demoScript.value.length) {
    startDemo(demoScript.value.slice(), demoTitle.value);
  }
}
/** @param abortRun true=用户点「停止演示」——同步中止在途一轮；让位/切会话路径只收剧本不打断用户 */
function stopDemo(abortRun = false) {
  window.clearTimeout(demoTimer);
  if (demoScript.value.length && props.state.queue.length) {
    const script = new Set(demoScript.value);
    // eslint-disable-next-line vue/no-mutating-props -- state 是 useAssistant 的共享 reactive 单例（Composer 改 banner 同款约定），跨组件摘队列是本组件唯一出口
    props.state.queue = props.state.queue.filter((q) => !script.has(q.text));
  }
  demoQueue.value = [];
  demoScript.value = [];
  demoTotal.value = 0;
  demoStep.value = 0;
  demoDone.value = 0;
  demoTitle.value = '';
  demoWaits.value = 0;
  if (abortRun) {
    emit('stop');
  }
}
watch(
  () => props.state.sending,
  (sending, wasSending) => {
    if (sending || !wasSending || !demoTotal.value) {
      return;
    }
    const last = props.state.turns.at(-1);
    if (last && (last.phase === 'stopped' || last.phase === 'error')) {
      stopDemo();
      return;
    }
    // 用户插话接管：末回合不是本场剧本步（HITL 确认不改 question，命中同串）→ 演示让位
    if (!last || stripDemoPrefix(last.question) !== demoLastSent) {
      stopDemo();
      return;
    }
    // HITL 卡在场：暂停等确认，resume 后本 watch 再次触发接续——判定先于"队列空=完成"：
    // 最后一步正等确认时亮"演示完成"是假完成（用户确认后演示已收条，没有接续感）
    if (last?.phase === 'waiting') {
      return;
    }
    if (demoQueue.value.length === 0) {
      // 最后一步收口（批17 Q7）：亮「演示完成」停留等用户收（不再 3.2s 自灭）——
      // 小结条=标题+总步数+把关次数+重播/收起；步数先到满格
      demoStep.value = demoTotal.value;
      demoDone.value = Date.now();
      return;
    }
    demoTimer = window.setTimeout(() => {
      // 六审回修（glm53 P2）：静默窗内可能已被停止/用户已插话/卡已到达——
      // 发出前再校验一次末回合仍是剧本步且无新发送，避免把下一步塞进用户的对话
      const cur = props.state.turns.at(-1);
      if (!demoTotal.value || props.state.sending || !cur || stripDemoPrefix(cur.question) !== demoLastSent || cur.phase === 'waiting') {
        return;
      }
      const next = demoQueue.value.shift();
      if (next) {
        demoStep.value += 1;
        demoLastSent = next;
        emit('pick', next);
      }
    }, demoGap.value);
  }
);
// 批17 Q7：暂停计数——演示期间每次进入 HITL 等确认（把关节点）记一次，完成小结条披露
watch(demoPaused, (paused) => {
  if (paused && demoTotal.value) {
    demoWaits.value += 1;
  }
});
// 切会话即终止演示：剧本步不能跟着发进新 thread（rebuild 清队列之外的前端闸）
watch(
  () => props.state.threadId,
  () => {
    if (demoTotal.value) {
      stopDemo();
    }
  }
);

/** 跟随滚动：新回合/打字推进时贴底（follow=false 时尊重用户上翻） */
watch(
  () => [
    props.state.turns.length,
    props.state.turns.at(-1)?.shownLen ?? 0,
    props.state.queue.length,
    // k3 终审 P2-2：HITL 卡到达无文本增长（interrupt 不产生 delta），不进 watch 键
    // 则流不滚底、确认按钮首屏不可见——把卡态挂进键，pending 到达即跟随滚到底
    props.state.turns.at(-1)?.hitl?.cardState ?? '',
    // 六审回修补丁（E2E 实锤）：帧序=cardState 先翻 pending、phase 后变 waiting——
    // 仅挂 cardState 时本 watch 在 phase 仍 writing 的瞬间贴底滚（把卡顶推出视口顶），
    // phase 翻转不再触发=卡顶定位从未执行；把 phase 也挂进键，翻转后重定位到卡顶
    props.state.turns.at(-1)?.phase ?? '',
    // 计划卡到达无文本增长（submit_plan 是工具帧）；不挂进键则计划卡停在视口半截，
    // 下面的输入框停靠区会把卡顶出首屏——到达即贴底，让用户先看全计划再选。
    props.state.turns.at(-1)?.plan?.planId ?? '',
    props.state.turns.at(-1)?.plan?.status ?? ''
  ],
  () => {
    // 工单5 M390-05：切回欢迎态（清空回合 / 新会话）直接回顶，不再滚到底把欢迎语藏到顶栏下面
    if (isWelcomeFlow(props.state.turns.length, props.state.queue.length)) {
      nextTick(() => {
        const el = flowRef.value;
        if (el) {
          el.scrollTop = 0;
        }
      });
      return;
    }
    const last = props.state.turns.at(-1);
    // HITL 卡到达=回合以「等待用户动作」收尾，即使此前上滚阅读历史（follow=false）
    // 也拉回底部——否则确认按钮不在首屏，用户不知道要确认（k3 终审 P2-2）
    const cardArrived = last?.phase === 'waiting' && last.hitl?.cardState === 'pending';
    const planArrived = !!last?.plan && (!last.plan.status || last.plan.status === 'pending');
    if (!props.follow && !cardArrived && !planArrived) {
      return;
    }
    nextTick(() => {
      const el = flowRef.value;
      if (!el) {
        return;
      }
      // 待确认卡已移到输入框位置（HitlDock），流内只剩一行指路——贴底即可露出那一问
      el.scrollTop = el.scrollHeight;
    });
  }
);

/** 秒级时钟（tstat 耗时/思考秒数；sending 期间 1s 心跳，静止即停） */
let clock: ReturnType<typeof setInterval> | null = null;
watch(
  () => props.state.sending,
  (v) => {
    if (v && !clock) {
      clock = setInterval(() => (now.value = Date.now()), 1000);
    } else if (!v && clock) {
      clearInterval(clock);
      clock = null;
    }
  },
  { immediate: true }
);
onMounted(() => {
  emit('scroll-lock', flowRef.value ?? null);
  flowRef.value?.addEventListener('scroll', onFlowScroll, { passive: true });
  // m3 P1-6：resize 一并复测长消息折叠判定（气泡宽度变化→scrollHeight 变化，旧判定过期）
  window.addEventListener('resize', onWinResize, { passive: true });
  document.addEventListener('selectionchange', onSelChange);
});
onBeforeUnmount(() => {
  if (clock) {
    clearInterval(clock);
  }
  window.clearTimeout(demoTimer);
  if (selReposRaf) {
    cancelAnimationFrame(selReposRaf);
  }
  flowRef.value?.removeEventListener('scroll', onFlowScroll);
  window.removeEventListener('resize', onWinResize);
  document.removeEventListener('selectionchange', onSelChange);
  emit('scroll-lock', null);
});

/** DP-3 原型 jumpToStep：统计面板步骤行→流内对应工具行；目标被回合折叠藏起时先展开再跳 */
function flashTo(el: HTMLElement) {
  el.classList.remove('flash');
  void el.offsetWidth;
  el.classList.add('flash');
  el.scrollIntoView({ behavior: scrollBehavior(), block: 'center' });
  window.setTimeout(() => el.classList.remove('flash'), 1500);
}
function jumpToStep(stepId: string) {
  const flow = flowRef.value;
  if (!flow) {
    return;
  }
  const tryFlash = (scope?: HTMLElement | null) => {
    const el =
      (scope ? scope.querySelector<HTMLElement>(`[data-step-id="${stepId}"]`) : null) ??
      flow.querySelector<HTMLElement>(`[data-step-id="${stepId}"]`);
    if (!el) {
      return false;
    }
    if (!el.offsetParent) {
      // 回合处于折叠态（v-show 藏起）：通知该回合展开（TurnBlock 根监听，onExpandFold 置 folded=false）
      el.closest('.dcs-turn')?.dispatchEvent(new CustomEvent('dcs-expand-fold'));
      nextTick(() => flashTo(el));
    } else {
      flashTo(el);
    }
    return true;
  };
  if (tryFlash()) {
    return;
  }
  // 过程行时间线（2026-12-20 拍板 Q5-1）：明细里才出现的步骤先在所属回合展开对应过程行
  // （dcs-expand-row, detail={stepId}），再按同一回合元素重查；整轮折叠时也一并展开。
  // 多审 P2-4：HITL resume 会把原步骤对象复制进新回合（同 stepId 两处都有），优先最后一个命中回合。
  const idx = props.state.turns.findLastIndex((t) => t.steps.some((s) => s.id === stepId));
  const turnEl = idx >= 0 ? flow.querySelectorAll<HTMLElement>('.dcs-turn')[idx] : null;
  if (turnEl) {
    turnEl.dispatchEvent(new CustomEvent('dcs-expand-row', { detail: { stepId } }));
    nextTick(() => {
      if (tryFlash(turnEl)) {
        return;
      }
      // 兜底：旧展开事件（如组内未在时间线里找到的极端情况）
      turnEl.dispatchEvent(new CustomEvent('dcs-expand-steps'));
      nextTick(() => tryFlash(turnEl));
    });
  }
}
/** DP-3 原型 statJumpConfirm：面板 waiting 态点头→待确认停靠区
 *  确认卡已移到输入框位置（HitlDock），流内只有一行指路——
 *  跳转=先把流贴底（露出触发确认的一问），再聚焦停靠区（键盘可直接操作） */
function jumpToConfirm() {
  const flow = flowRef.value;
  if (flow) {
    flow.scrollTop = flow.scrollHeight;
  }
  const el = findVisibleHitlDock();
  if (el) {
    el.scrollIntoView({ block: 'nearest', behavior: scrollBehavior() });
    el.focus({ preventScroll: true });
  }
}
/** Q8 会话分享：勾选面板「定位」——按回合 id 找到这条用户消息的气泡，滚到视野中间 */
function jumpToTurn(turnId: string) {
  const el = flowRef.value?.querySelector<HTMLElement>(`.mrow-me .bub[data-tid="${turnId}"]`);
  el?.scrollIntoView({ block: 'center', behavior: scrollBehavior() });
}
defineExpose({ jumpToStep, jumpToConfirm, jumpToTurn });
</script>

<style lang="scss" scoped>
.dcs-flow {
  /* Q6 丙：回合刻度（.rail）是本滚动容器的 absolute 子节点，需要定位上下文 */
  position: relative;
  flex: 1;
  overflow-y: auto;
  padding: 14px;
  display: flex;
  flex-direction: column;
  gap: 14px;
  scroll-behavior: smooth;
  /* 抽屉↔全屏形态切换时 padding 14↔24 平滑过渡（让位过渡已随廊位机制上移宿主父层） */
  transition: padding 0.3s ease;
  /* UI 专项批1（5.3fh 审查「什么都白」）：消息区铺第一层浅灰底，衬托用户气泡与 AI 卡片；
     2026-11-04 四档中性化后 --el-fill-color-lighter 已等于页面底 #fafafa，与白卡只差 1.04，
     统一改用 light 档 #f5f5f5（与 full 一致），保住三层背景 */
  background: var(--color-background, var(--el-fill-color-light, #f5f5f5));

  /* 原型 #msgFlow 细滚动条（L298-300）：6px/thumb 透明 hover 显 */
  scrollbar-width: thin;
  scrollbar-color: transparent transparent;
  &::-webkit-scrollbar {
    width: 6px;
  }
  &::-webkit-scrollbar-thumb {
    background: transparent;
    border-radius: 3px;
  }
  &::-webkit-scrollbar-track {
    background: transparent;
  }
  &:hover {
    scrollbar-color: rgba(31, 35, 40, 0.18) transparent;

    &::-webkit-scrollbar-thumb {
      background: rgba(31, 35, 40, 0.18);
    }
  }

  /* 全屏形态（原型 #fullFlow L503：900px 限宽居中）；UI 专项批1：全屏画布加深一档（lighter→light）——
     大面积下 #fafafa 与白卡明度差不足（视觉评审 ui3「白上白」实锤），拉开三层背景层次 */
  &.full {
    padding: 24px;
    align-items: center;
    background: var(--color-background, var(--el-fill-color-light, #f5f7fa));

    /* Q7（拍板 2026-10-10）：限宽只作用于内容块——tobot 圆钮保持 34px
       （session 页补 :full 后 >* 会把它撑成 900 宽的条，实测回归）
       宽屏加宽（2026-10-11 用户拍板）：帽改读宿主变量（Composer 观测宿主写入的
       --dcs-col-max，默认 900；宿主 ≥1380 时 1080）——答案区与输入框同一条列几何
       Q29（2026-10-30 用户对质 ZCode 源码）：**改回居中**。Q5 当时把
       `w-[calc(100%-24rem)] + -translate-x-42` 读成「列贴左」，实际那两件套的净效果是
       「列在剩余区居中」——ZCode 的列容器本身是 `mx-auto`。依据：
       `packages/ui/src/v4/ConversationTimeline.tsx:1804/1820/1866/1887` 的
       `relative mx-auto w-full`，加 `conversationLayout.ts:8` 的 `-translate-x-42`。
       贴左的代价在宽屏最明显：1920 实测列 900 挤在左缘（左 25 / 右 403），
       和「展开时左缝 = 到面板的缝」自相矛盾——因为列根本不在可用区中间。
       居中后：胶囊态左右对称；展开态列在「左缘 ~ 面板左缘」之间居中，两缝自然相等。 */
    /* Q6-丙 回修（2026-11-08）：.rail 也是 flow 的直接子节点，被这条限宽
       一起套成 900px——刻度被 align-items:center 推到消息列正中（活体实测 x≈893）。
       它自带绝对定位与尺寸，必须排除在限宽之外（预览卡是它的子节点，跟着一起不受影响）。 */
    > *:not(.tobot):not(.rail) {
      width: 100%;
      max-width: var(--dcs-col-max, 900px);
      align-self: center;
    }
  /* Q4-B：用户气泡宽上限 576px（含 24px 内边距的内容列口径），窄屏自动收边 */
    .mrow-me .me-wrap {
      max-width: min(576px, 82%);
    }
  }

  /* Q8/Q9（拍板 2026-10-10）：面板廊位让出（胶囊态 124 / 展开态 248）已上移宿主父层
     （会话页 .main / 抽屉 .dw-body）——消息与输入框共用一条几何，本组件不再持有让位 padding；
     ZCode 同构：宽度公式由列的父级统一裁决，面板浮层与内容互不侵占 */

  /* 原型 .mrow 入场动画（L174-175） */
  .mrow-me,
  :deep(.dcs-turn) {
    animation: dcs-min 0.25s ease;
  }
}
/* B2（2026-12-16）：切换会话加载中的轻量骨架（仅用设计令牌，390 宽不溢出） */
.flow-skel {
  width: 100%;
  max-width: var(--dcs-col-max, 900px);
  align-self: center;
  box-sizing: border-box;
  padding: var(--dcs-space-xl) var(--dcs-space-lg);
  display: flex;
  flex-direction: column;
  gap: var(--dcs-space-md);
  overflow: hidden;
}
.flow-skel .sk-line {
  display: block;
  height: 12px;
  border-radius: var(--dcs-radius-sm);
  background: var(--dcs-bg-fill-light);
  max-width: 100%;
}
.flow-skel .sk-bubble {
  align-self: flex-end;
  width: min(58%, 320px);
  height: 32px;
  border-radius: var(--dcs-radius-lg);
  background: var(--dcs-bg-fill-lighter);
  border: 1px solid var(--dcs-border-color-lighter);
  box-sizing: border-box;
}
.flow-skel .sk-bubble.sm {
  width: min(42%, 240px);
  height: 26px;
}
.flow-skel .sk-body {
  width: 86%;
}
.flow-skel .sk-body.short {
  width: 62%;
}
.flow-skel .sk-text {
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
@keyframes dcs-min {
  from {
    opacity: 0;
    transform: translateY(6px);
  }
}
.mrow-me {
  /* Q4-B（照 ZCode）：用户气泡右对齐、无头像；首轮上留 56px，问答组内 20px 节奏 */
  display: flex;
  justify-content: flex-end;
  align-items: flex-end;
  margin-top: 20px;
  animation: dcs-min 0.25s ease;

  &:first-of-type,
  &.first {
    margin-top: 56px;
  }
  .me-wrap {
    position: relative;
    max-width: min(576px, 88%);
    display: flex;
    flex-direction: column;
    align-items: flex-end;
  }
  .bub {
    /* UI 专项批1（5.3fh 审查「用户气泡无身份色」）：白底灰边→主色浅底身份气泡——
       与 AI 灰底卡片形成双向对比，扫一眼可辨谁说的（EP 体系非自定义色） */
    background: var(--color-user-message-bubble, var(--el-color-primary-light-9));
    border: var(--user-bubble-border, 1px solid var(--el-color-primary-light-7));
    border-radius: 12px 4px 12px 12px;
    padding: 10px 13px;
    font-size: 14px;
    line-height: 1.65;
    color: var(--color-foreground, var(--dcs-text-primary));
    white-space: pre-wrap;
    word-break: break-word;

    &.clamp {
      max-height: 260px;
      overflow: hidden;
      position: relative;
      mask-image: linear-gradient(#000 78%, transparent);
    }
  }
  .me-atts {
    display: flex;
    flex-wrap: wrap;
    justify-content: flex-end;
    gap: 6px;
    margin-top: 4px;
    max-width: 100%;
  }
  .me-att {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    max-width: 100%;
    padding: 2px 8px;
    border: 1px solid var(--dcs-border-color-light);
    border-radius: 999px;
    background: var(--el-bg-color);
    color: var(--dcs-text-secondary);
    font-size: 12px;
    line-height: 18px;
  }
  .me-att-n {
    max-width: 220px;
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .ts {
    position: absolute;
    top: -20px;
    right: 2px;
    font-size: 11px;
    color: var(--dcs-text-placeholder);
    opacity: 0;
    transition: opacity 0.15s;
    pointer-events: none;
    white-space: nowrap;
  }
  .me-wrap:hover .ts,
  .me-wrap:focus-within .ts {
    opacity: 1;
  }
  /* Q4-B：气泡 hover/focus 操作（复制 / 复制到输入框），不常驻 */
  .me-ops {
    position: absolute;
    top: -23px;
    right: 40px;
    display: flex;
    align-items: center;
    gap: 2px;
    opacity: 0;
    transition: opacity 0.15s;
    pointer-events: none;

    .me-op {
      display: inline-flex;
      align-items: center;
      justify-content: center;
      width: 22px;
      height: 20px;
      border: 0;
      border-radius: 4px;
      background: none;
      color: var(--dcs-text-placeholder);
      cursor: pointer;

      &:hover {
        color: var(--el-color-primary);
        background: var(--el-fill-color-light);
      }
      &:focus-visible {
        outline: 2px solid var(--el-color-primary-light-5);
        opacity: 1;
      }
    }
  }
  .me-wrap:hover .me-ops,
  .me-wrap:focus-within .me-ops {
    opacity: 1;
    pointer-events: auto;
  }
  /* Q8 消息编辑：正在编辑的那条常显一行（不用悬停），排在气泡下方靠右 */
  .me-editing {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    margin-top: 4px;
    font-size: 12px;
    line-height: 18px;
    font-style: italic;
    color: var(--dcs-text-placeholder);
    white-space: nowrap;
  }
  .bexp {
    /* 业务批4 Q8（ZCode 口径）：居中胶囊钮叠在渐隐末端（原右下 ⋯ 圆钮易被当气泡装饰） */
    position: absolute;
    bottom: 6px;
    left: 50%;
    transform: translateX(-50%);
    border-radius: 999px;
    border: 1px solid var(--color-border, var(--dcs-border-color-light));
    background: var(--color-card, var(--el-bg-color));
    color: var(--color-foreground-subtle, var(--dcs-text-regular));
    cursor: pointer;
    font-size: 12px;
    line-height: 1;
    padding: 0 12px;
    height: 22px;
    box-shadow: var(--el-box-shadow-light);

    &:hover {
      color: var(--el-color-primary);
      border-color: var(--el-color-primary-light-5);
    }
  }
  &.pending {
    opacity: 0.55;
    .bub {
      border-style: dashed;
    }
    .p-tag {
      position: absolute;
      top: -18px;
      right: 2px;
      font-size: 11px;
      color: var(--dcs-text-secondary);
    }
    position: relative;
  }
}
.flow-pad {
  flex: none;
  height: 2px;
}

/* 五需求批 R4b 演示模式进度条：sticky 顶随流滚动常驻（长回合不丢进度感），
   白卡+主色描边与 .dcs-form-card 家族同语言；进度线 4px 主色轨灰 */
/* G11（2026-12-01 查漏板）：加载更早一页——流顶部一行文字钮，弱打扰；在途禁用防连点 */
.load-earlier {
  flex: none;
  align-self: center;
  margin: 6px auto 10px;
  padding: 4px 10px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: none;
  font-size: 13px;
  color: var(--el-color-primary, #2f6feb);
  cursor: pointer;

  &:hover:not(:disabled) {
    text-decoration: underline;
  }
  &:disabled {
    color: var(--el-text-color-placeholder, #a8abb2);
    cursor: default;
  }
}

/* 批17 Q2：压缩分隔条（绿色系弱打扰；role=separator） */
.compact-mark {
  flex: none;
  display: flex;
  align-items: center;
  gap: 7px;
  margin: 10px 2px;
  font-size: 12px;
  color: var(--el-color-success, #67c23a);
  &::before,
  &::after {
    content: '';
    flex: 1;
    border-top: 1px dashed var(--el-color-success-light-5, #b3e19d);
  }
  /* 批A 回修：熔断警示=橙色系（区别于绿色"已压缩"），role=separator */
  &.blocked {
    color: var(--el-color-warning, #e6a23c);
    &::before,
    &::after {
      border-top-color: var(--el-color-warning-light-5, #f3d19e);
    }
  }
}

/* Q9-13：模型切换分隔线（中性灰，和压缩条区分） */
.model-mark {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 10px 2px;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-placeholder);
  &::before,
  &::after {
    content: '';
    flex: 1;
    border-top: 1px solid var(--dcs-border-color-light);
  }
}

.demo-bar {
  position: sticky;
  top: 0;
  z-index: 6;
  flex: none;
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 8px 14px;
  border-radius: 10px;
  border: 1px solid var(--color-border, var(--el-color-primary-light-7));
  background: var(--color-card, var(--el-bg-color));
  box-shadow: var(--shadow-status-panel, var(--el-box-shadow-light));
  font-size: 12px;
  color: var(--color-foreground-subtle, var(--dcs-text-regular));

  b {
    color: var(--el-color-primary);
    font-size: 12px;
    white-space: nowrap;
  }
  span:not(.dbar) {
    white-space: nowrap;
  }
  /* step5 P1-2 回修：幕名+步数文案可收缩——长幕名(暂停态最长)在抽屉窄流里把
     「停止演示」挤出可视区并诱发横向滚动条；min-width:0 解锁 flex 收缩+省略号 */
  .db-title {
    flex: 1;
    min-width: 0;
    overflow: hidden;
    text-overflow: ellipsis;
  }
  /* 批17 Q7：速度档三键（分段控件形态，克制蓝高亮当前档） */
  .dspeed {
    flex: none;
    display: inline-flex;
    border: 1px solid var(--el-border-color);
    border-radius: 6px;
    overflow: hidden;

    button {
      padding: 2px 7px;
      border-radius: 0;
      color: var(--dcs-text-secondary);

      &.on {
        background: var(--el-color-primary-light-9);
        color: var(--el-color-primary);
        font-weight: 600;
      }

      & + button {
        border-left: 1px solid var(--el-border-color-lighter);
      }
    }
  }
  .dbar {
    flex: 1;
    min-width: 40px;
    height: 4px;
    border-radius: 2px;
    background: var(--el-fill-color);
    overflow: hidden;

    i {
      display: block;
      height: 100%;
      background: var(--el-color-primary);
      border-radius: 2px;
      transition: width 0.4s ease;
    }
  }
  button {
    flex: none;
    border: none;
    background: none;
    color: var(--dcs-text-secondary);
    cursor: pointer;
    font-size: 12px;
    padding: 2px 8px;
    border-radius: 6px;

    &:hover {
      color: var(--el-color-danger);
      background: var(--el-color-danger-light-9);
    }
  }
}

/* 左侧回合刻度（2026-11-09 按 ZCode 真源码重做；2026-12-07 02D 搬到滚动容器外）——
   短横杠 2×12px、origin-left、按悬停距离做山峰；轨落在消息列左侧留白里，
   留白不足 24px 时由脚本整条收起（railOn），CSS 不再用视口断点猜。
   **不 translate**：ZCode 的轨就是滚动容器外的固定层（absolute inset-y-0 left-3 pointer-events-none），
   旧实现靠每帧 translateY(scrollTop) 假装固定，滚动时会看到刻度跳一下。 */
.chat-stage {
  flex: 1;
  min-height: 0;
  position: relative;
  display: flex;
  flex-direction: column;
}
.rail {
  position: absolute;
  /* 纵向钉满 stage，内层 .rail-in 自己垂直居中；不再有 top/transform 绑定 */
  top: 0;
  bottom: 0;
  left: 0;
  /* 只占消息列左侧留白（实测 24px），刻度右对齐贴列、向左生长——留白不够时脚本收起 */
  width: 22px;
  z-index: 5;
  /* 刻度只是导航，不接滚动事件（ZCode pointer-events-none 的等价做法） */
  pointer-events: none;
}
/* 轨内滚动：回合多到装不下时自己滚（ZCode 同款，滚动条藏掉） */
.rail-in {
  position: absolute;
  top: 50%;
  left: 0;
  width: 22px;
  max-height: 100%;
  transform: translateY(-50%);
  display: flex;
  flex-direction: column;
  /* 内容不满时垂直居中；回合多到溢出时用 safe center——纯 center + overflow 在
     Chromium 里会把最上面几条顶到不可滚的负区间（ZCode 用虚拟列表规避，我们条目少，
     交给 safe 关键字） */
  justify-content: center;
  justify-content: safe center;
  overflow-x: hidden;
  overflow-y: auto;
  scrollbar-width: none;
  &::-webkit-scrollbar {
    display: none;
  }
}
/* 行高 10px、整条留白宽（点区比视觉杠宽得多，好点中）——ZCode w-9 h-2.5 */
.rail-b {
  flex: none;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  width: 22px;
  height: 10px;
  padding: 0;
  background: none;
  border: 0;
  cursor: pointer;
  border-radius: 2px;
  /* 轨本身 pointer-events:none（下方），按钮要收回来才能点 */
  pointer-events: auto;
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
}
/* 视觉本体：2px 高、10px 宽的圆头短杠，从右端起伸缩（向左长，不压正文） */
.rail-bar {
  display: block;
  width: 10px;
  height: 2px;
  border-radius: 999px;
  transform-origin: right center;
  transition: opacity 0.15s ease, transform 0.15s ease, background-color 0.15s ease;
  /* ZCode muted = foreground-subtlest：正文色 40% */
  background: color-mix(in oklab, var(--color-foreground, var(--dcs-text-primary)) 40%, transparent);
  &.t-peak {
    background: var(--color-foreground, var(--dcs-text-primary));
  }
}
@media (prefers-reduced-motion: reduce) {
  .rail-bar {
    transition: none;
  }
}
/* 预览卡：320px（ZCode w-80）、轨右侧 6px、白底描边投影，问题 2 行 + 回答 3 行；
   top 由脚本给刻度中线，translateY(-50%) 实现垂直居中对齐（ZCode HoverCard align=center） */
.rail-card {
  position: absolute;
  left: 28px;
  transform: translateY(-50%);
  z-index: 6;
  width: 320px;
  max-width: calc(100vw - 2rem);
  padding: 12px;
  border: 1px solid var(--color-border, var(--dcs-border-light, #e4e7ec));
  border-radius: 10px;
  background: var(--color-popover, #fff);
  box-shadow: var(--shadow-status-panel, 0 8px 24px rgb(16 24 40 / 12%));
  pointer-events: none;
  display: flex;
  flex-direction: column;
  gap: 8px;

  .rc-q {
    margin: 0;
    font-size: 13px;
    font-weight: 500;
    line-height: 1.45;
    color: var(--dcs-text-primary);
    display: -webkit-box;
    -webkit-line-clamp: 2;
    -webkit-box-orient: vertical;
    overflow: hidden;
    white-space: pre-line;
    overflow-wrap: anywhere;
  }
  .rc-a {
    margin: 0;
    font-size: 12px;
    line-height: 1.5;
    color: var(--dcs-text-secondary);
    display: -webkit-box;
    -webkit-line-clamp: 3;
    -webkit-box-orient: vertical;
    overflow: hidden;
    white-space: pre-line;
    overflow-wrap: anywhere;
    &.ph {
      color: var(--dcs-text-placeholder);
    }
  }
}

/* 回到底部钮（流内 sticky 尾元素；原型 tobot L546-548：34px/bd2 边/深投影/16px）。
   批2-1 Q2-2（拍板 2026-10-10）：bottom 10→14px——浮钮离消息过近压字（评审两轮点名），
   三框架浮钮均悬在内容区上方留空，DCS 流内 sticky 下的等价优化 */
.tobot {
  position: sticky;
  bottom: 14px;
  /* 批A Q7（拍板 2026-10-11）：水平基准从「滚动容器中线」改「内容列中线」——
     Q29 起列回到居中（`>*` align-self: center），列中线与容器中线重合，
     原来的 margin 公式随之退化成 50%——直接交给 align-self 居中，删掉 margin 项 */
  align-self: center;
  margin-top: -34px;
  /* Q7（拍板 2026-10-10）：流是纵向 flex 容器，末位子项默认 flex-shrink:1 会被长会话
     纵向压缩成 34×21 扁椭圆——flex:none 保住 34×34 正圆（ZCode 同款居中圆钮） */
  flex: none;
  width: 34px;
  height: 34px;
  border-radius: 50%;
  border: 1px solid var(--color-border, var(--dcs-border-color-light));
  background: var(--color-card, var(--el-bg-color));
  box-shadow: var(--shadow-status-panel, 0 6px 20px rgb(16 24 40 / 16%));
  color: var(--color-foreground-subtle, var(--dcs-text-secondary));
  font-size: 16px;
  line-height: 1;
  cursor: pointer;
  z-index: 5;

  &.is-hidden {
    /* 不用 display:none：遮罩判定要读它自己的矩形，display:none 会让矩形归零、判定自翻转 */
    visibility: hidden;
    pointer-events: none;
  }

  &:hover {
    color: var(--el-color-primary);
    border-color: var(--el-color-primary-light-5);
  }
}

/* 选区悬浮操作条（原型 selbar L444-446：深色胶囊 #1f2937/白字/radius 999；Q3 20261011
   起 left 由 selbarStyle 按左缘语义解算，此处不再 translateX 居中） */
.selbar {
  position: fixed;
  display: flex;
  gap: 2px;
  background: var(--color-foreground, #1f2937);
  border-radius: 999px;
  box-shadow: 0 4px 14px rgb(16 24 40 / 30%);
  padding: 3px;
  z-index: 40;

  button {
    display: inline-flex;
    align-items: center;
    gap: 4px;
    border: none;
    background: none;
    font-size: 12px;
    color: var(--color-background, #d7dce3);
    padding: 3px 10px;
    border-radius: 999px;
    cursor: pointer;
    white-space: nowrap;

    &:hover {
      /* 悬浮条是反色胶囊：底色=foreground、字=background；hover 用 background 混 16%，
         字仍用 background，避免暗色/亮色下字和底同色不可读（活体审查 F4） */
      background: color-mix(in srgb, var(--color-background, #fff) 16%, transparent);
      color: var(--color-background, #fff);
    }
  }
}
@media (prefers-reduced-motion: reduce) {
  .dcs-flow {
    scroll-behavior: auto;
  }
}

/* DP-3 跳转闪烁（原型 .flash：面板步骤行/确认卡跳转命中处高亮渐隐） */
.dcs-flow :deep(.tool.flash),
.dcs-flow :deep(.prow.flash),
.dcs-flow :deep(.kid.flash),
.dcs-flow :deep(.trow.flash),
.dcs-flow :deep(.dcs-confirm.flash) {
  animation: dcs-jump-flash 1.5s ease-out;
}
@keyframes dcs-jump-flash {
  0%,
  40% {
    background: var(--el-color-primary-light-8);
    box-shadow: 0 0 0 3px var(--el-color-primary-light-9);
  }
  100% {
    background: transparent;
    box-shadow: none;
  }
}
@media (prefers-reduced-motion: reduce) {
  .dcs-flow :deep(.tool.flash),
  .dcs-flow :deep(.prow.flash),
  .dcs-flow :deep(.kid.flash),
  .dcs-flow :deep(.trow.flash),
  .dcs-flow :deep(.dcs-confirm.flash) {
    animation: none;
    background: var(--el-color-primary-light-8);
  }
}
</style>
