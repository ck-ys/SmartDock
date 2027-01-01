<template>
  <div v-if="allowed" class="caps" :class="{ 'caps--embedded': embedded }">
    <!-- 智能体工作台 /agent/caps（Q4 方案 1）：只摆能力数量与入口，管理统一到设置分节 -->
    <template v-if="embedded">
      <header class="caps-h">
        <div class="caps-ht">
          <p>查看可用的技能、工具和知识库，或打开自动化。</p>
        </div>
      </header>
      <div v-if="ovFailed" class="caps-ov-error" role="status">
        <span>部分数量没读出来。</span>
        <el-button size="small" @click="loadOverviewCounts">重试</el-button>
      </div>
      <div class="caps-ov-grid">
        <article v-for="it in overviewItems" :key="it.key" class="caps-ov-card">
          <div class="caps-ov-head">
            <IconSpan :name="it.icon" :size="16" />
            <b>{{ it.label }}</b>
          </div>
          <div class="caps-ov-count">{{ it.countText }}</div>
          <el-button size="small" @click="router.push(it.to)">{{ it.actionLabel }}</el-button>
        </article>
      </div>
    </template>

    <template v-else>
      <header class="caps-h">
        <div class="caps-ht">
          <h1>能力中心</h1>
          <p>技能、工具、MCP、记忆、审计、自动化——一个地址六件事；改完对下一轮新会话生效。</p>
        </div>
        <span class="caps-scope">{{ scopeText }}</span>
      </header>

      <div class="caps-body">
      <nav class="caps-nav" aria-label="能力分节">
        <button
          v-for="s in sections"
          :key="s.key"
          type="button"
          class="caps-nav-row"
          :class="{ on: section === s.key }"
          :aria-current="section === s.key ? 'page' : undefined"
          @click="goSection(s.key)"
        >
          <IconSpan :name="s.icon" :size="15" />
          <span class="cn-label">{{ s.label }}</span>
          <span v-if="s.count !== null" class="cn-count">{{ s.count }}</span>
        </button>
      </nav>

      <main class="caps-main">
        <!-- ============ 技能 ============ -->
        <section v-if="section === 'skills'" class="caps-sec" aria-label="技能">
          <SkillLibrary v-if="editableSkills" ref="skillLib" @count="skillCount = $event" />
          <template v-else>
            <!-- Q14：成员只读路径同样明确展示 4 个文档技能已启用 + 4 个查看器暂未提供 -->
            <section class="caps-doc" aria-label="文档技能与查看器">
              <div class="caps-doc-head">
                <b>文档技能</b>
                <span class="caps-doc-sub">{{ DOC_SKILLS.length }} 个已启用 · 随版本内置（脚本与参考按实物标注）</span>
              </div>
              <div class="caps-doc-grid">
                <div v-for="d in DOC_SKILLS" :key="d.id" class="caps-doc-item">
                  <div class="caps-doc-line">
                    <b>{{ d.name }}</b>
                    <el-tag size="small" type="success" effect="plain">已启用</el-tag>
                    <span class="caps-doc-id">{{ d.id }} · {{ d.fileCount }} 个文件</span>
                  </div>
                  <p>{{ d.description }}</p>
                  <span class="caps-doc-attr">{{ docSkillAttrText(d) }}</span>
                </div>
              </div>
              <div class="caps-doc-fold">
                <IconSpan name="file" :size="14" />
                <b>文档查看器 {{ NOT_PORTED_VIEWERS.length }} 项 · {{ NOT_PORTED_REASON }}</b>
                <span>Word / PDF / PPT / 表格查看器依赖桌面端查看宿主，本机没有查看面板，装上也打不开；这里只保留一行说明，不再摆占位卡。</span>
              </div>
            </section>
            <SkillInstallPanel :can-manage="canEditSkills" @changed="onSkillsPanelChanged" />
            <div class="sec-head">
              <div>
                <h2>技能</h2>
                <p>助手按需取用的操作手册。你能看到平台开放的技能；改内容由管理员在能力中心维护。</p>
              </div>
              <span class="sec-meta">{{ readSkillQuery.trim() ? `${filteredReadSkills.length} / ${readSkills.length}` : readSkills.length }} 个</span>
            </div>
            <ModuleEnableGuide
              v-if="moduleUnavailableReadSkillCount > 0"
              class="caps-enable-guide"
              :count="moduleUnavailableReadSkillCount"
              noun="技能"
              @enabled="onReadSkillsEnabled"
            />
            <div class="sec-bar">
              <el-input
                v-model="readSkillQuery"
                size="small"
                clearable
                placeholder="搜技能名或说明"
                aria-label="搜索技能"
                class="caps-search"
              />
            </div>
            <div v-if="readSkillsLoading" class="sec-note">正在读取技能…</div>
            <div v-else-if="!readSkills.length" class="sec-empty">还没有开放给你的技能——管理员上架后这里会自动出现。</div>
            <div v-else-if="!filteredReadSkills.length" class="sec-empty">没有匹配「{{ readSkillQuery.trim() }}」的技能。</div>
            <div v-else class="skill-list">
              <div class="skill-rows">
                <button
                  v-for="it in filteredReadSkills"
                  :key="it.id"
                  type="button"
                  class="skill-row"
                  :class="{ on: readSkillId === it.id, 'is-unavailable': !it.available }"
                  :title="it.available ? undefined : `暂不可用：${it.disabledReason}`"
                  @click="openReadSkill(it.id)"
                >
                  <span class="skill-name">
                    {{ it.name }}
                    <span v-if="!it.available" class="skill-state">暂不可用</span>
                  </span>
                  <span class="skill-desc">{{ it.desc }}</span>
                  <span v-if="!it.available" class="skill-reason">{{ it.disabledReason }}</span>
                </button>
              </div>
              <article v-if="readSkill" class="skill-detail">
                <div class="skill-detail-h">
                  <b>{{ readSkill.name }}</b>
                  <span>{{ skillRoleLabel(readSkill.minRole) }}</span>
                  <span v-if="!readSkillAvailability.available" class="skill-state">暂不可用</span>
                </div>
                <p>{{ readSkill.desc }}</p>
                <div v-if="!readSkillAvailability.available" class="skill-unavail" role="status">
                  <b>这个技能暂时用不了</b>
                  <span>{{ readSkillGuide }}</span>
                </div>
                <template v-else>
                  <div class="skill-how">
                    <b>怎么用</b>
                    <span>在输入框打 <kbd>/</kbd> 选「{{ readSkill.name }}」；或在工作台技能条点一张卡。</span>
                  </div>
                  <template v-if="readSteps.length">
                    <div class="skill-label">它会怎么带你做</div>
                    <ol class="skill-steps">
                      <li v-for="(t, i) in readSteps" :key="i"><span class="n">{{ i + 1 }}</span><span>{{ t }}</span></li>
                    </ol>
                  </template>
                  <template v-if="readPhrases.length">
                    <div class="skill-label">你可以这样说</div>
                    <div class="skill-say">
                      <span v-for="p in readPhrases" :key="p">「{{ p }}」</span>
                    </div>
                  </template>
                  <div class="skill-acts">
                    <el-button type="primary" size="small" @click="tryReadSkill">试一句</el-button>
                    <el-button size="small" @click="copyReadSkill">复制问法</el-button>
                    <span class="skill-recent">最近使用 {{ readRecentCount }} 次</span>
                  </div>
                  <p class="skill-hint">
                    「试一句」回工作台并把这句填进输入框，不会直接发出去；你出发前框里留的草稿会被这句替换。
                  </p>
                </template>
                <pre v-if="readSkill.body" class="skill-body">{{ readSkill.body }}</pre>
                <div v-else class="sec-note">这个技能还没写正文。</div>
              </article>
            </div>
          </template>
        </section>

        <!-- ============ 工具 ============ -->
        <section v-else-if="section === 'tools'" class="caps-sec" aria-label="工具">
          <div class="sec-head">
            <div>
              <h2>工具</h2>
              <p>助手每一轮按「手头有什么」拿工具；这里能看到每个工具能不能用、谁能用。</p>
            </div>
            <span class="sec-meta">{{ toolRows.length }} 项</span>
          </div>
          <div class="sec-bar">
            <el-input v-model="toolQuery" size="small" clearable placeholder="搜工具名或说明" class="caps-search" />
            <button
              v-for="f in TOOL_FILTERS"
              :key="f.key"
              type="button"
              class="caps-chip"
              :class="{ on: toolFilter === f.key }"
              @click="toolFilter = f.key"
            >
              {{ f.label }}
            </button>
            <span class="sp" />
            <el-button v-if="canConfig" size="small" @click="goAdminCaps">去「管理」调开关</el-button>
          </div>
          <div v-if="toolsLoading" class="sec-note">正在读取工具清单…</div>
          <div v-else-if="toolsFailed" class="sec-note">工具清单没读出来——刷新页面再试。</div>
          <div v-else-if="!filteredTools.length" class="sec-empty">没有符合条件的工具。</div>
          <div v-else class="tool-list">
            <div v-for="t in filteredTools" :key="t.key" class="tool-row">
              <div class="tool-main">
                <div class="tool-line">
                  <b>{{ t.displayName }}</b>
                  <span v-if="t.riskLevel !== 'low'" class="risk" :class="t.riskLevel">{{ RISK_TXT[t.riskLevel] }}</span>
                  <span class="st" :class="t.status">{{ t.statusText }}</span>
                </div>
                <div class="tool-desc">{{ t.userDesc }}</div>
              </div>
              <span class="tool-who">{{ t.whoCanUse }}</span>
            </div>
          </div>
        </section>

        <!-- ============ MCP ============ -->
        <section v-else-if="section === 'mcp'" class="caps-sec" aria-label="MCP 服务">
          <McpPanel />
        </section>

        <!-- ============ 记忆 ============ -->
        <section v-else-if="section === 'memory'" class="caps-sec" aria-label="记忆">
          <div class="sec-head">
            <div>
              <h2>记忆</h2>
              <p>你告诉助手的偏好会沉淀下来，换会话也不会忘；开关与编辑都在这里和记忆页。</p>
            </div>
            <el-button size="small" @click="router.push({ path: '/agent/settings', query: { s: 'memory' } })">打开记忆页</el-button>
          </div>
          <div class="mem-card">
            <div class="mem-line">
              <div>
                <b>长期记忆</b>
                <small>关掉后：不再把记忆发给模型，也不再保存新的；已经记下的不会删除。</small>
              </div>
              <el-switch :model-value="memPrefOn" :loading="memPrefSaving" aria-label="长期记忆开关" @change="onToggleMemPref" />
            </div>
            <div class="mem-line">
              <div>
                <b>用量</b>
                <small>条数越多，每轮对话越贵：记忆会和你的问题一起发给模型。</small>
              </div>
              <span class="mem-usage">{{ memCount }} / {{ memMax }} 条</span>
            </div>
          </div>
          <div class="sec-sub">最近记住的几件事</div>
          <div v-if="memLoading" class="sec-note">正在读取记忆…</div>
          <div v-else-if="!recentMemories.length" class="sec-empty">还没有记住什么——聊天里说「记住……」即可。</div>
          <div v-else class="mem-list">
            <div v-for="m in recentMemories" :key="m.id" class="mem-row">
              <span class="mem-txt">{{ m.content }}</span>
              <span class="mem-time">{{ m.updateTime || m.createTime || '' }}</span>
            </div>
          </div>
        </section>

        <!-- ============ 审计（两类账分开说） ============ -->
        <section v-else-if="section === 'audit'" class="caps-sec" aria-label="审计">
          <div class="sec-head">
            <div>
              <h2>审计</h2>
              <p>这里只放两本账的入口与最近记录：写操作审计（AI 替你改了什么）与工具调用日志（调了哪个外部服务）。</p>
            </div>
            <span class="sec-meta">2 类</span>
          </div>

          <div v-if="canAudit" class="audit-card">
            <div class="audit-h">
              <div>
                <b>写操作审计</b>
                <small>AI 替成员执行过的每一笔写操作：怎么放行的、谁确认的、结果如何。</small>
              </div>
              <el-button size="small" @click="router.push('/ai/assistant-audit')">打开完整审计</el-button>
            </div>
            <div v-if="writeAuditLoading" class="sec-note">正在读取最近记录…</div>
            <div v-else-if="!writeAuditRows.length" class="sec-note">最近没有写操作记录。</div>
            <div v-else class="audit-list">
              <div v-for="r in writeAuditRows" :key="String(r.id)" class="audit-row">
                <span class="ar-time">{{ fmtIsoTime(r.createTime) }}</span>
                <span class="ar-main">{{ r.userName || '—' }} · {{ r.toolName }}</span>
                <span class="ar-rel">{{ releaseLabel(r.releaseMode) }}</span>
                <span class="ar-st" :class="logSt(r.status).type">{{ logSt(r.status).label }}</span>
              </div>
            </div>
          </div>

          <div v-if="canConfig" class="audit-card">
            <div class="audit-h">
              <div>
                <b>工具调用日志</b>
                <small>外部服务（MCP）的真实调用与失败；建会话的例行挂载记录不算调用。</small>
              </div>
              <el-button size="small" @click="router.push('/ai/assistant-admin?tab=ops')">打开完整日志</el-button>
            </div>
            <div v-if="callLoading" class="sec-note">正在读取最近调用…</div>
            <div v-else-if="!callRows.length" class="sec-note">最近没有真实调用。</div>
            <div v-else class="audit-list">
              <div v-for="r in callRows" :key="String(r.id)" class="audit-row">
                <span class="ar-time">{{ r.createTime }}</span>
                <span class="ar-main">{{ r.serverName }} · {{ r.toolName || mcpActionText(r.action) }}</span>
                <span class="ar-rel">{{ r.durationMs != null ? `${r.durationMs}ms` : '—' }}</span>
                <span class="ar-st" :class="r.status === '1' ? 'success' : 'danger'">{{ r.status === '1' ? '成功' : '失败' }}</span>
              </div>
            </div>
          </div>
        </section>

        <!-- ============ 自动化 ============ -->
        <section v-else-if="section === 'automation'" class="caps-sec" aria-label="自动化">
          <div class="sec-head">
            <div>
              <h2>自动化</h2>
              <p>按日程替你跑：每天汇总、每周催办、内置巡检。建、改、停都在工作台「自动化」页。</p>
            </div>
            <el-button size="small" @click="router.push('/agent/automation')">打开自动化</el-button>
          </div>
          <div v-if="autoLoading" class="sec-note">正在读取自动化清单…</div>
          <div v-else-if="!autoRows.length" class="sec-empty">还没有自动化任务——去工作台建一个。</div>
          <div v-else class="auto-list">
            <div v-for="a in autoRows.slice(0, 8)" :key="String(a.id)" class="auto-row">
              <div class="auto-main">
                <b>{{ a.title }}</b>
                <span class="auto-sched">{{ a.scheduleText }}</span>
              </div>
              <span class="auto-badge" :class="capsBadgeOf(a, moduleOpen).cls">{{ capsBadgeOf(a, moduleOpen).text }}</span>
              <span
                class="auto-next"
                :class="{ warn: capsNextOf(a, moduleOpen).warn }"
                :title="capsNextOf(a, moduleOpen).title || undefined"
                >{{ capsNextOf(a, moduleOpen).text }}</span
              >
            </div>
          </div>
        </section>
      </main>
    </div>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 能力中心（2026-12-11 Q7 案 1；2026-12-13 Q1 改名）：/ai/assistant-caps?s=skills|tools|memory|mcp|audit|automation
 * 左栏六节；技能节在具备配置权时复用原管理页技能库编辑器（SkillLibrary），
 * 其余分节只做清单/入口，开关仍回「管理」，避免两处都能改。
 *
 * 平台转向 Q12（2026-12-14）：同一份页面挂两个地址——旧后台 /ai/assistant-caps 与
 * 智能体工作台子路由 /agent/caps（路由 meta.agentChild=true，就地换工作台主区）。
 * Q4 对齐（2026-12-27，一致性 P2-2）：/agent/caps 只做概览；旧后台 /ai/assistant-caps 由
 * permission.ts 守卫改道设置对应分节 / 概览页，不再落到本页的旧六节管理分支。
 * 换分节时只改 query、路径取当前地址（route.path），在哪个产品里就留在哪个产品里。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import SkillLibrary from './SkillLibrary.vue';
import SkillInstallPanel from './SkillInstallPanel.vue';
import { DOC_SKILLS, NOT_PORTED_REASON, NOT_PORTED_VIEWERS, docSkillAttrText, skillRoleLabel } from './skillLibrary';
import ModuleEnableGuide from '@/views/smartdock/agent/ModuleEnableGuide.vue';
import McpPanel from '@/views/smartdock/agent/mcp/McpPanel.vue';
import { useUserStore } from '@/store/modules/user';
import { useModuleStore } from '@/store/modules/module';
import { fmtIsoTime } from '@/components/Assistant/util';
import { logSt } from '@/components/Assistant/useAssistant';
import { buildSkillDraft, guideSteps, triggerPhrases } from '@/views/smartdock/agent/prefill';
import { setPendingSkill } from '@/views/smartdock/agent/bridge';
import { capsBadgeOf, capsNextOf, moduleOpenOf } from '@/views/smartdock/agent/automation/pauseState';
import {
  availabilityOf,
  isModuleBlocked,
  normalizeSkillCatalog,
  normalizeSkillDetail,
  unavailableDetailText,
  type NormalizedSkillCatalogItem
} from '@/views/smartdock/agent/availability';
import {
  getAssistantMemoryPref,
  getAssistantMemoryUsage,
  getAssistantRecentSkills,
  getAssistantSkillCatalog,
  getAssistantSkillDetailView,
  getAssistantToolCatalog,
  listAssistantMcpMembers,
  listAssistantMcpServers,
  listAssistantMemory,
  listAssistantSkillsAdmin,
  pageAssistantActionAudit,
  pageAssistantMcpCallLog,
  setAssistantMemoryPref,
  type AssistantActionAuditRow,
  type AssistantMcpCallLog,
  type AssistantMemoryRow,
  type AssistantRecentSkill,
  type AssistantSkillDetailView,
  type AssistantToolRow
} from '@/api/smartdock/assistant';
import { listAutomations, type AutomationRow } from '@/api/smartdock/assistant/automation';
import { auditCardCount, normalizeCapSection, shouldPrefetchSkillCount, type CapSection } from './capsSections';
import { buildCapsOverviewItems, isKbUnconfiguredError, markCapsCountFailed, type CapsCountKey, type CapsOverviewCounts } from './capsOverview';
import { getKbConnection, listKbKnowledgeBases } from '@/api/smartdock/assistant/knowledge';

const route = useRoute();
const router = useRouter();
/** 在智能体工作台主区里渲染（/agent/caps）：高度跟主区走、自己滚动，不再按「整页减去壳层」算最小高 */
const embedded = computed(() => route.meta.agentChild === true);
const userStore = useUserStore();
const perms = computed(() => userStore.permissions);
const can = (p: string) => perms.value.includes('*:*:*') || perms.value.includes(p);
const isSuper = computed(() => perms.value.includes('*:*:*'));
const canConfig = computed(() => can('smartdock:assistant:config'));
const canEditSkills = computed(() => can('smartdock:assistant:skill:edit'));
const canAudit = computed(() => can('smartdock:assistant:audit:query'));
const canAutomation = computed(() => can('smartdock:assistant:automation'));
const editableSkills = computed(() => canConfig.value && canEditSkills.value);
const allowed = computed(() => isSuper.value || can('smartdock:assistant:caps'));
const scopeText = computed(() => (canConfig.value ? '本页改下一轮新会话生效' : '改动找管理员'));

/** /agent/caps 概览（Q4 方案 1）：只摆数量与入口，数字来自现有接口 */
const ovCounts = ref<CapsOverviewCounts>({ skills: null, tools: null, mcp: null, knowledge: null, automation: null });
const ovLoading = ref(false);
const ovFailed = ref(false);
const knowledgeUnconfigured = ref(false);
const overviewItems = computed(() =>
  buildCapsOverviewItems({
    counts: ovCounts.value,
    loading: ovLoading.value,
    knowledgeUnconfigured: knowledgeUnconfigured.value,
    canAutomation: canAutomation.value,
    // 与旧六节页同口径：审计节对 audit:query 或 config 权限都开放（config 权限能看调用记录）
    canAudit: canAudit.value || canConfig.value
  })
);

async function loadOverviewCounts() {
  ovLoading.value = true;
  ovFailed.value = false;
  knowledgeUnconfigured.value = false;
  let failed = false;
  const run = async (key: CapsCountKey, p: Promise<unknown>, apply: (v: unknown) => void) => {
    try {
      apply(await p);
    } catch {
      failed = true;
      // 失败就清掉这张卡的上次数值（显示「读取失败」），不拿旧数字冒充当前值
      ovCounts.value = markCapsCountFailed(ovCounts.value, key);
    }
  };
  const skillsReq: Promise<unknown> = editableSkills.value
    ? listAssistantSkillsAdmin()
    : getAssistantSkillCatalog();
  await Promise.all([
    run('skills', skillsReq, (res) => {
      const raw = (res as { data?: unknown } | null)?.data;
      ovCounts.value.skills = editableSkills.value
        ? Array.isArray(raw)
          ? raw.length
          : 0
        : normalizeSkillCatalog(raw).length;
    }),
    run('tools', getAssistantToolCatalog(), (res) => {
      const data = (res as { data?: AssistantToolRow[] } | null)?.data;
      ovCounts.value.tools = Array.isArray(data) ? data.length : 0;
    }),
    run('mcp', canConfig.value ? listAssistantMcpServers() : listAssistantMcpMembers(), (res) => {
      const data = (res as { data?: unknown[] } | null)?.data;
      ovCounts.value.mcp = Array.isArray(data) ? data.length : 0;
    }),
    (async () => {
      try {
        const res = await (canConfig.value ? listKbKnowledgeBases() : getKbConnection());
        if (canConfig.value) {
          ovCounts.value.knowledge = Array.isArray(res) ? res.length : 0;
        } else if (!res) {
          // getKbConnection 在未配置（configured=false）时返回 null，不是读取失败
          ovCounts.value.knowledge = 0;
          knowledgeUnconfigured.value = true;
        } else {
          // 成员没有列库权限（调管理员接口会 403）：用连接里保存的可用库数量
          const ids = (res as { allowedKbIds?: unknown } | null)?.allowedKbIds;
          ovCounts.value.knowledge = Array.isArray(ids) ? ids.length : 0;
        }
      } catch (err) {
        if (isKbUnconfiguredError(err)) {
          ovCounts.value.knowledge = 0;
          knowledgeUnconfigured.value = true;
        } else {
          ovCounts.value = markCapsCountFailed(ovCounts.value, 'knowledge');
          failed = true;
        }
      }
    })()
  ]);
  if (canAutomation.value) {
    try {
      const res = (await listAutomations()) as unknown as { data?: AutomationRow[] };
      ovCounts.value.automation = res?.data?.length ?? 0;
    } catch {
      ovCounts.value = markCapsCountFailed(ovCounts.value, 'automation');
      failed = true;
    }
  } else {
    ovCounts.value.automation = 0;
  }
  ovFailed.value = failed;
  ovLoading.value = false;
}

type SecKey = CapSection;
const section = ref<SecKey>('skills');
const skillCount = ref<number | null>(null);
const toolRows = ref<AssistantToolRow[]>([]);
const toolsLoading = ref(false);
const toolsFailed = ref(false);
const toolQuery = ref('');
const toolFilter = ref<'all' | 'ready' | 'limited' | 'off'>('all');
const mcpCount = ref<number | null>(null);
const memCount = ref(0);
const memMax = ref(50);
const memPrefOn = ref(true);
const memPrefSaving = ref(false);
const memLoading = ref(false);
const recentMemories = ref<AssistantMemoryRow[]>([]);
const writeAuditRows = ref<AssistantActionAuditRow[]>([]);
const writeAuditLoading = ref(false);
const callRows = ref<AssistantMcpCallLog[]>([]);
const callLoading = ref(false);
const autoRows = ref<AutomationRow[]>([]);
const autoLoading = ref(false);
/** 自动化那一行靠模块目录现判「有没有被关着的模块挡住」；目录没读到时按开着算（口径与工作台「自动化」页一致） */
const moduleStore = useModuleStore();
const moduleOpen = moduleOpenOf(moduleStore);

const readSkills = ref<NormalizedSkillCatalogItem[]>([]);
const readSkillsLoading = ref(false);
const readSkillId = ref('');
const readSkill = ref<AssistantSkillDetailView | null>(null);
const readSkillQuery = ref('');
const readRecentSkills = ref<AssistantRecentSkill[]>([]);
const moduleUnavailableReadSkillCount = computed(() => readSkills.value.filter((s) => isModuleBlocked(s)).length);
const readSkillAvailability = computed(() => availabilityOf(readSkill.value));
const readSkillGuide = computed(() =>
  unavailableDetailText({
    reason: readSkillAvailability.value.disabledReason,
    canEdit: moduleStore.canEdit,
    editHint: moduleStore.catalog?.editHint ?? '',
    moduleBlocked: isModuleBlocked(readSkillAvailability.value)
  })
);
const filteredReadSkills = computed(() => {
  const kw = readSkillQuery.value.trim().toLowerCase();
  if (!kw) return readSkills.value;
  return readSkills.value.filter(
    (s) => s.name.toLowerCase().includes(kw) || (s.desc || '').toLowerCase().includes(kw) || s.id.includes(kw)
  );
});
const readSteps = computed(() => (readSkill.value ? guideSteps(readSkill.value.body || '') : []));
const readPhrases = computed(() => (readSkill.value ? triggerPhrases(readSkill.value.desc || '') : []));
const readRecentCount = computed(
  () => readRecentSkills.value.find((r) => r.skillId === readSkillId.value)?.useCount ?? 0
);

const TOOL_FILTERS = [
  { key: 'all', label: '全部' },
  { key: 'ready', label: '可用' },
  { key: 'limited', label: '受限' },
  { key: 'off', label: '停用' }
] as const;
const RISK_TXT: Record<string, string> = { high: '高危', mid: '中危', low: '低危' };

const sections = computed(() => {
  const out: Array<{ key: SecKey; label: string; icon: string; count: number | null }> = [
    { key: 'skills', label: '技能', icon: 'sparkles', count: skillCount.value },
    { key: 'tools', label: '工具', icon: 'wrench', count: toolRows.value.length || null },
    { key: 'mcp', label: 'MCP', icon: 'globe', count: mcpCount.value },
    { key: 'memory', label: '记忆', icon: 'brain', count: memCount.value || null }
  ];
  if (canAudit.value || canConfig.value)
    out.push({ key: 'audit', label: '审计', icon: 'clipboard', count: auditCardCount(canAudit.value, canConfig.value) });
  if (canAutomation.value) out.push({ key: 'automation', label: '自动化', icon: 'timer', count: autoRows.value.length || null });
  return out;
});

const filteredTools = computed(() => {
  const q = toolQuery.value.trim().toLowerCase();
  return toolRows.value.filter((t) => {
    if (toolFilter.value === 'ready' && t.status !== 'ready') return false;
    if (toolFilter.value === 'limited' && !(t.status === 'waiting' || t.status === 'admin')) return false;
    if (toolFilter.value === 'off' && t.status !== 'off') return false;
    if (!q) return true;
    return `${t.displayName} ${t.userDesc} ${t.key}`.toLowerCase().includes(q);
  });
});

function normalizeSec(v: unknown): SecKey | null {
  return normalizeCapSection(v, { canAudit: canAudit.value || canConfig.value, canAutomation: canAutomation.value });
}
/** 已拉过的分节（懒加载去重）；必须在 watch/setup 调用 ensureLoaded 之前初始化 */
const loaded = new Set<SecKey>();
/** 技能编辑器实例：同路由切分节不触发路由离开守卫，先问它有没有未保存改动 */
const skillLib = ref<{ confirmLeave?: () => Promise<boolean> } | null>(null);
async function canLeaveSkills(): Promise<boolean> {
  if (section.value !== 'skills' || !editableSkills.value || !skillLib.value?.confirmLeave) return true;
  return (await skillLib.value.confirmLeave()) !== false;
}
async function goSection(key: SecKey) {
  if (section.value === key) return;
  if (!(await canLeaveSkills())) return;
  section.value = key;
  router.replace({ path: route.path, query: { s: key } });
  void ensureLoaded(key);
}
watch(
  () => route.query.s,
  async (v) => {
    const next = normalizeSec(v);
    if (next && next !== section.value) {
      if (!(await canLeaveSkills())) {
        void router.replace({ path: route.path, query: { s: section.value } });
        return;
      }
      section.value = next;
      void ensureLoaded(next);
    }
  },
  { immediate: true }
);

const releaseLabel = (mode?: string) =>
  ({ confirm: '确认卡放行', once: '同类已确认', auto: '全自动', allow: '平台放行' } as Record<string, string>)[mode ?? ''] || '—';
const mcpActionText = (a: string) =>
  ({ CALL_OK: '调用成功', CALL_FAIL: '调用失败', MOUNT_OK: '挂载成功', MOUNT_FAIL: '挂载失败', RATE_LIMITED: '已限频' } as Record<string, string>)[a] || a;

async function loadCounts(skipSkills = false) {
  // 技能
  if (!skipSkills) {
    if (editableSkills.value) {
      const res = (await listAssistantSkillsAdmin().catch(() => null)) as unknown as { data?: unknown[] };
      if (res?.data) skillCount.value = res.data.length;
    } else {
      await loadReadSkills();
    }
  }
  // 工具
  void loadTools();
  // MCP
  void loadMcpCount();
  // 记忆 / 自动化：首屏就带计数，记入 loaded 防止 ?s= 直达时再拉一遍
  loaded.add('memory');
  void loadMemory();
  if (canAutomation.value) {
    loaded.add('automation');
    void loadAutomation();
  }
}

function deepSkillId(): string {
  const v = route.query.skill;
  return typeof v === 'string' ? v.trim() : '';
}
async function loadReadSkills(silent = false) {
  if (!silent) readSkillsLoading.value = true;
  try {
    const [catRes, recRes] = await Promise.allSettled([getAssistantSkillCatalog(), getAssistantRecentSkills()]);
    readSkills.value =
      catRes.status === 'fulfilled'
        ? normalizeSkillCatalog((catRes.value as unknown as { data?: unknown })?.data)
        : [];
    readRecentSkills.value =
      recRes.status === 'fulfilled'
        ? ((recRes.value as unknown as { data?: AssistantRecentSkill[] })?.data ?? [])
        : [];
    skillCount.value = readSkills.value.length;
    // 深链 ?skill=id 优先（工作台标灰卡点过来要看那条的原因）；否则默认选中第一条
    const prefer = deepSkillId();
    if (prefer && readSkills.value.some((s) => s.id === prefer)) {
      void openReadSkill(prefer);
    } else if (!readSkillId.value && readSkills.value.length) {
      void openReadSkill(readSkills.value[0].id);
    }
  } catch {
    readSkills.value = [];
    skillCount.value = 0;
  } finally {
    if (!silent) readSkillsLoading.value = false;
  }
}
/** 一键开启模块后重读技能与当前详情（标灰项变可用，不残留旧可用性） */
async function onReadSkillsEnabled() {
  await loadReadSkills(true);
  if (readSkillId.value) void openReadSkill(readSkillId.value);
}
/** 成员自助安装/导入/启停后刷新只读技能清单；管理员路径由 SkillLibrary 面板自行刷新 */
async function onSkillsPanelChanged() {
  if (editableSkills.value) return;
  await loadReadSkills(true);
  if (readSkillId.value) void openReadSkill(readSkillId.value);
}
async function openReadSkill(id: string) {
  readSkillId.value = id;
  readSkill.value = null;
  try {
    const res = (await getAssistantSkillDetailView(id)) as unknown as { data?: unknown };
    if (readSkillId.value === id) readSkill.value = normalizeSkillDetail(res?.data);
  } catch {
    readSkill.value = null;
  }
}
/** 试一句：与工作台设置页同一套交接，回 /agent 填进输入框，不直接发送 */
function tryReadSkill() {
  if (!readSkill.value) return;
  setPendingSkill({
    id: readSkill.value.id,
    name: readSkill.value.name,
    desc: readSkill.value.desc || ''
  });
  void router.push('/agent');
}
async function copyReadSkill() {
  if (!readSkill.value) return;
  const text = buildSkillDraft(readSkill.value.name, readSkill.value.desc || '');
  if (!text) return;
  try {
    await navigator.clipboard.writeText(text);
    ElMessage.success('已复制这句问法');
  } catch {
    ElMessage.warning('浏览器不让读写剪贴板——手动选中这句复制吧');
  }
}

async function loadTools() {
  if (toolsLoading.value) return;
  toolsLoading.value = true;
  toolsFailed.value = false;
  try {
    const res = (await getAssistantToolCatalog()) as unknown as { data?: AssistantToolRow[] };
    toolRows.value = res?.data ?? [];
  } catch {
    toolsFailed.value = true;
    toolRows.value = [];
  } finally {
    toolsLoading.value = false;
  }
}

async function loadMcpCount() {
  try {
    if (canConfig.value) {
      const res = (await listAssistantMcpServers()) as unknown as { data?: unknown[] };
      mcpCount.value = res?.data?.length ?? 0;
    } else {
      const res = (await listAssistantMcpMembers()) as unknown as { data?: unknown[] };
      mcpCount.value = res?.data?.length ?? 0;
    }
  } catch {
    mcpCount.value = null;
  }
}

async function loadMemory() {
  try {
    const usage = (await getAssistantMemoryUsage()) as unknown as { data?: { count?: number; max?: number } };
    memCount.value = usage?.data?.count ?? 0;
    memMax.value = usage?.data?.max ?? 50;
  } catch {
    memCount.value = 0;
  }
  try {
    const pref = (await getAssistantMemoryPref()) as unknown as { data?: { enabled?: boolean } };
    memPrefOn.value = pref?.data?.enabled !== false;
  } catch {
    memPrefOn.value = true;
  }
  memLoading.value = true;
  try {
    const res = (await listAssistantMemory()) as unknown as { data?: AssistantMemoryRow[] };
    recentMemories.value = (res?.data ?? []).slice(0, 5);
  } catch {
    recentMemories.value = [];
  } finally {
    memLoading.value = false;
  }
}
async function onToggleMemPref(val: boolean | string | number) {
  const want = val === true;
  memPrefSaving.value = true;
  try {
    const r = (await setAssistantMemoryPref(want)) as unknown as { data?: { enabled?: boolean } };
    memPrefOn.value = r?.data?.enabled !== false;
  } catch {
    memPrefOn.value = !want;
  } finally {
    memPrefSaving.value = false;
  }
}

async function loadAudit() {
  if (canAudit.value) {
    writeAuditLoading.value = true;
    try {
      const res = (await pageAssistantActionAudit({ pageNum: 1, pageSize: 5 })) as unknown as {
        rows?: AssistantActionAuditRow[];
      };
      writeAuditRows.value = res?.rows ?? [];
    } catch {
      writeAuditRows.value = [];
    } finally {
      writeAuditLoading.value = false;
    }
  }
  if (canConfig.value) {
    callLoading.value = true;
    try {
      const res = (await pageAssistantMcpCallLog({ realOnly: true, pageNum: 1, pageSize: 5 })) as unknown as {
        rows?: AssistantMcpCallLog[];
      };
      callRows.value = res?.rows ?? [];
    } catch {
      callRows.value = [];
    } finally {
      callLoading.value = false;
    }
  }
}

async function loadAutomation() {
  autoLoading.value = true;
  if (!moduleStore.loaded) void moduleStore.fetch();
  try {
    const res = (await listAutomations()) as unknown as { data?: AutomationRow[] };
    autoRows.value = res?.data ?? [];
  } catch {
    autoRows.value = [];
  } finally {
    autoLoading.value = false;
  }
}

async function ensureLoaded(key: SecKey) {
  if (loaded.has(key)) return;
  loaded.add(key);
  if (key === 'audit') await loadAudit();
  if (key === 'memory') await loadMemory();
  if (key === 'automation') await loadAutomation();
}
function goAdminCaps() {
  void router.push('/ai/assistant-admin?tab=caps');
}

onMounted(async () => {
  if (!allowed.value) {
    void router.replace('/403');
    return;
  }
  // 开启引导要按 moduleStore.canEdit 决定是否给一键开启按钮（成员只给找管理员文案）
  if (!moduleStore.loaded) void moduleStore.fetch();
  if (embedded.value) {
    await loadOverviewCounts();
    return;
  }
  const first = normalizeSec(route.query.s);
  await loadCounts(!shouldPrefetchSkillCount(first ?? section.value, editableSkills.value));
  if (first) {
    section.value = first;
    void ensureLoaded(first);
  } else if (route.query.s) {
    // 无权限的旧深链（如成员带 ?s=audit）清掉地址，避免地址和内容打架
    void router.replace({ path: route.path, query: { s: section.value } });
  }
});
</script>

<style lang="scss" scoped>
.caps {
  box-sizing: border-box;
  min-height: calc(100vh - 84px);
  padding: 20px 24px 48px;
  color: var(--dcs-text-primary, var(--el-text-color-primary));
  font-size: 14px;
}
/* 智能体工作台主区里（/agent/caps）：主区是固定高的一块，页面自己滚 */
.caps--embedded {
  height: 100%;
  min-height: 0;
  overflow-y: auto;
}
.caps-h {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 14px;
  flex-wrap: wrap;
  margin-bottom: 16px;

  h1 {
    margin: 0 0 4px;
    font-size: 20px;
    font-weight: 600;
  }
  p {
    margin: 0;
    font-size: 13px;
    line-height: 1.6;
    color: var(--dcs-text-secondary, var(--el-text-color-regular));
  }
}
.caps-scope {
  padding: 2px 8px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 999px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  white-space: nowrap;
}
.caps-ov-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(190px, 1fr));
  gap: 12px;
}
.caps-ov-card {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  padding: 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
}
.caps-ov-head {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 14px;
}
.caps-ov-count {
  font-size: 20px;
  font-weight: 600;
  line-height: 1;
}
.caps-ov-error {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.caps-doc-fold {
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
.caps-body {
  display: grid;
  grid-template-columns: 196px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}
.caps-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 6px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  position: sticky;
  top: 12px;
}
.caps-nav-row {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding: 8px 10px;
  border: none;
  border-radius: 8px;
  background: transparent;
  color: var(--dcs-text-primary, var(--el-text-color-primary));
  font-size: 13px;
  text-align: left;
  cursor: pointer;

  &:hover {
    background: var(--el-fill-color-light);
  }
  &.on {
    background: var(--el-color-primary-light-9);
    /* 选中行的字色 = 主色向正文色压 18%：主色直接压在主色浅底上只有 4.0 ~ 4.4:1（多审读图量测，2026-12-14）。
       往正文色压——亮色下更深、暗色下更亮，四套主题都在 5:1 以上；agentWorkspaceContrast.test.ts 钉住 */
    color: var(--el-text-color-primary); /* 没 color-mix 的老浏览器（browserslist Chrome 87）退回正文色 */
    color: color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary));
    font-weight: 600;

    /* 选中底比卡片底暗一档，最淡档的小字压上去差一线（冷灰亮 4.35:1）：选中行里的计数抬到说明档 */
    .cn-count {
      color: var(--el-text-color-secondary);
    }
  }
  .cn-label {
    flex: 1;
  }
  .cn-count {
    font-size: 12px;
    color: var(--el-text-color-placeholder);
    font-variant-numeric: tabular-nums;
  }
}
/* 智能体工作台主区里（.caps--embedded）：分类导航裸列化——去外框去底色，
   悬停 / 选中底保留（ZCode 左栏克制、工具行裸行）；旧后台 /ai/assistant-caps 不受影响 */
.caps--embedded .caps-nav {
  border-color: transparent;
  background: transparent;
}
.caps-main {
  min-width: 0;
}
.caps-sec {
  min-width: 0;
}
.sec-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  margin-bottom: 10px;

  h2 {
    margin: 0 0 4px;
    font-size: 15px;
    font-weight: 600;
  }
  p {
    margin: 0;
    font-size: 13px;
    line-height: 1.6;
    color: var(--dcs-text-secondary, var(--el-text-color-regular));
  }
}
.sec-meta {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.sec-sub {
  margin: 16px 0 8px;
  font-size: 13px;
  font-weight: 600;
}
.sec-note,
.sec-empty {
  padding: 12px 14px;
  border: 1px dashed var(--el-border-color-lighter);
  border-radius: 8px;
  font-size: 13px;
  color: var(--el-text-color-secondary);
}
.sec-bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 10px;
  .sp {
    flex: 1;
  }
}
.caps-search {
  width: 240px;
  max-width: 100%;
}
.caps-chip {
  padding: 3px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 999px;
  background: transparent;
  font-size: 12px;
  color: var(--el-text-color-regular);
  cursor: pointer;

  &:hover {
    border-color: var(--el-color-primary-light-5);
  }
  &.on {
    border-color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
    /* 与分类导航同口径：主色字压主色浅底只有 4.0~4.4:1，往正文色压 18%（多审回修第三批，2026-12-14） */
    color: var(--el-text-color-primary); /* 没 color-mix 的老浏览器（browserslist Chrome 87）退回正文色 */
    color: color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary));
  }
}
.skill-list {
  display: grid;
  grid-template-columns: 300px minmax(0, 1fr);
  gap: 12px;
  align-items: start;
}
.skill-rows {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.caps-enable-guide {
  margin-bottom: 10px;
}
.caps-doc {
  margin-bottom: 12px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
  min-width: 0;
}
.caps-doc-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 6px;

  b {
    font-size: 13px;
    color: var(--el-text-color-primary);
  }
}
.caps-viewer-head {
  margin-top: 10px;
}
.caps-doc-sub,
.caps-doc-id,
.caps-doc-attr {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}
.caps-doc-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.caps-doc-item {
  padding: 8px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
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
.caps-doc-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  min-width: 0;

  b {
    font-size: 12px;
    color: var(--el-text-color-primary);
    overflow-wrap: anywhere;
  }
}
@media (max-width: 760px) {
  .caps-doc-grid {
    grid-template-columns: 1fr;
  }
}
.skill-row {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 9px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
  text-align: left;
  cursor: pointer;

  &:hover {
    border-color: var(--el-color-primary-light-5);
  }
  &.on {
    border-color: var(--el-color-primary);
    background: var(--el-color-primary-light-9);
  }
  &.is-unavailable {
    background: var(--el-fill-color-lighter);

    .skill-name {
      color: var(--el-text-color-secondary);
    }
    .skill-desc {
      color: var(--el-text-color-placeholder);
    }
  }
}
.skill-name {
  font-size: 13px;
  font-weight: 600;
}
.skill-desc {
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}
.skill-state {
  display: inline-block;
  margin-left: 6px;
  padding: 0 6px;
  border-radius: 999px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-secondary);
  font-size: 12px;
  font-weight: 400;
  line-height: 18px;
  white-space: nowrap;
}
.skill-reason {
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}
.skill-unavail {
  display: flex;
  flex-direction: column;
  gap: 2px;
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
.skill-detail {
  padding: 14px 16px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);

  p {
    margin: 6px 0 10px;
    font-size: 13px;
    line-height: 1.7;
    color: var(--el-text-color-regular);
  }
}
.skill-how {
  display: flex;
  gap: 8px;
  align-items: baseline;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
  font-size: 13px;
  color: var(--el-text-color-regular);

  b {
    flex: none;
    font-size: 12px;
    color: var(--el-text-color-secondary);
  }
  kbd {
    padding: 0 4px;
    border: 1px solid var(--el-border-color);
    border-radius: 4px;
    background: var(--el-bg-color);
    font-family: inherit;
    font-size: 12px;
  }
}
.skill-label {
  margin: 14px 0 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--el-text-color-secondary);
}
.skill-steps {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 13px;

  li {
    display: flex;
    gap: 8px;
    align-items: baseline;
  }
  .n {
    flex: none;
    width: 18px;
    height: 18px;
    border-radius: 999px;
    background: var(--el-color-primary-light-9);
    /* 同口径：12px 序号压在浅底上，主色直压只有 4.0~4.4:1（多审回修第三批，2026-12-14） */
    color: var(--el-text-color-primary); /* 没 color-mix 的老浏览器（browserslist Chrome 87）退回正文色 */
    color: color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary));
    font-size: 12px;
    line-height: 18px;
    text-align: center;
  }
}
.skill-say {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;

  span {
    padding: 2px 8px;
    border: 1px solid var(--el-border-color-lighter);
    border-radius: 999px;
    font-size: 12px;
    color: var(--el-text-color-regular);
  }
}
.skill-acts {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-top: 14px;
}
.skill-recent {
  margin-left: auto;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
.skill-detail .skill-hint {
  margin: 6px 0 10px;
  font-size: 12px;
  color: var(--el-text-color-placeholder);
}
.skill-detail-h {
  display: flex;
  align-items: baseline;
  gap: 8px;
  b {
    font-size: 14px;
  }
  span {
    font-size: 12px;
    color: var(--el-text-color-placeholder);
  }
}
.skill-body {
  margin: 0;
  padding: 12px;
  max-height: 420px;
  overflow: auto;
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
  font-family: Consolas, 'JetBrains Mono', monospace;
  font-size: 12px;
  line-height: 1.7;
  white-space: pre-wrap;
}
.tool-list {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.tool-row {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);

  &:last-child {
    border-bottom: none;
  }
}
.tool-main {
  flex: 1;
  min-width: 0;
}
.tool-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;

  b {
    font-size: 13px;
  }
}
.risk {
  padding: 0 6px;
  border-radius: 999px;
  font-size: 12px;
  line-height: 18px;

  &.high {
    color: var(--el-color-danger);
    background: var(--el-color-danger-light-9);
  }
  &.mid {
    color: var(--el-color-warning);
    background: var(--el-color-warning-light-9);
  }
}
.st {
  padding: 0 6px;
  border-radius: 999px;
  font-size: 12px;
  line-height: 18px;

  &.ready {
    color: var(--el-color-success);
    background: var(--el-color-success-light-9);
  }
  &.waiting,
  &.admin {
    color: var(--el-color-warning);
    background: var(--el-color-warning-light-9);
  }
  &.off {
    color: var(--el-text-color-placeholder);
    background: var(--el-fill-color-light);
  }
}
.tool-desc {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--el-text-color-secondary);
}
.tool-who {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
  white-space: nowrap;
}
.mem-card {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.mem-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  padding: 12px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);

  &:last-child {
    border-bottom: none;
  }
  b {
    display: block;
    font-size: 13px;
  }
  small {
    display: block;
    margin-top: 2px;
    font-size: 12px;
    line-height: 1.6;
    color: var(--el-text-color-secondary);
  }
}
.mem-usage {
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.mem-list {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.mem-row {
  display: flex;
  align-items: baseline;
  gap: 12px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);

  &:last-child {
    border-bottom: none;
  }
}
.mem-txt {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 1.6;
}
.mem-time {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
  white-space: nowrap;
}
.audit-card {
  margin-bottom: 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.audit-h {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
  padding: 12px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);

  b {
    font-size: 13px;
  }
  small {
    display: block;
    margin-top: 2px;
    font-size: 12px;
    line-height: 1.6;
    color: var(--el-text-color-secondary);
  }
}
.audit-list {
  display: flex;
  flex-direction: column;
}
.audit-row {
  display: grid;
  grid-template-columns: 150px minmax(0, 1fr) 96px 56px;
  gap: 8px;
  align-items: center;
  padding: 8px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);
  font-size: 12px;

  &:last-child {
    border-bottom: none;
  }
}
.ar-time {
  color: var(--el-text-color-placeholder);
  font-variant-numeric: tabular-nums;
}
.ar-main {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ar-rel {
  color: var(--el-text-color-secondary);
}
.ar-st {
  text-align: right;

  &.success {
    color: var(--el-color-success);
  }
  &.danger {
    color: var(--el-color-danger);
  }
  &.warning {
    color: var(--el-color-warning);
  }
}
.auto-list {
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 12px;
  background: var(--el-bg-color);
  overflow: hidden;
}
.auto-row {
  display: flex;
  align-items: center;
  gap: 14px;
  padding: 10px 14px;
  border-bottom: 1px solid var(--el-border-color-lighter);

  &:last-child {
    border-bottom: none;
  }
}
.auto-main {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;

  b {
    font-size: 13px;
  }
}
.auto-sched {
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.auto-badge {
  padding: 0 8px;
  border-radius: 999px;
  font-size: 12px;
  line-height: 20px;

  &.on {
    color: var(--el-color-success);
    background: var(--el-color-success-light-9);
  }
  &.off {
    color: var(--el-text-color-placeholder);
    background: var(--el-fill-color-light);
  }
}
.auto-next {
  font-size: 12px;
  color: var(--el-text-color-placeholder);
  text-align: right;
  overflow-wrap: anywhere;

  /* 被关着的模块挡住：与工作台「自动化」页一样提醒注意 */
  &.warn {
    color: var(--el-color-warning);
  }
}

@media (max-width: 900px) {
  .caps {
    padding: 14px 12px 40px;
  }
  .caps-body {
    grid-template-columns: 1fr;
  }
  .caps-nav {
    position: static;
    display: grid;
    grid-template-columns: repeat(3, minmax(0, 1fr));
    gap: 4px;
  }
  .caps-nav-row {
    justify-content: center;
    padding: 8px 6px;
  }
  .skill-list {
    grid-template-columns: 1fr;
  }
  .skill-detail {
    grid-column: auto;
    grid-row: auto;
  }
  .audit-row {
    grid-template-columns: 1fr auto;
    grid-template-areas:
      'time st'
      'main rel';
  }
  .ar-time {
    grid-area: time;
  }
  .ar-main {
    grid-area: main;
    white-space: normal;
  }
  .ar-rel {
    grid-area: rel;
    text-align: right;
  }
  .ar-st {
    grid-area: st;
  }
  .tool-row {
    align-items: flex-start;
    flex-direction: column;
    gap: 4px;
  }
}
</style>
