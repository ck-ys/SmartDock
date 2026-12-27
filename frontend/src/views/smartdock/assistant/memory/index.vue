<template>
  <div class="app-container dcs-ops-page dcs-as-memory">
    <OperationsPageHeader v-if="!embedded" title="记忆" subtitle="长期记忆开关、查看与导出" />
    <!-- 无权限：给出明确文案，不只靠隐藏按钮 -->
    <div v-if="!canManage" class="mem-state">
      <div class="mem-state-ico">⊘</div>
      <h2 class="mem-state-title">没有记忆管理权限</h2>
      <p class="mem-state-sub">
        当前账号缺少「记忆管理」权限（smartdock:assistant:memory:manage），无法查看或修改你的长期记忆；请联系本单位管理员分配权限后再试。
      </p>
      <p class="mem-state-sub">长期记忆只属于本人；没有权限时不会读取或改动任何记忆。</p>
    </div>

    <template v-else>
      <div class="mem-head">
        <b>AI 助手 · 我的记忆</b>
        <el-tag v-if="tenantEnabled" size="small" type="success">已开启</el-tag>
        <el-tag v-else size="small" type="info">未开启</el-tag>
        <span v-if="tenantEnabled && !prefOn" class="mem-off">你已单独关闭，本轮起不再注入</span>
        <span class="mem-spacer" />
        <template v-if="tenantEnabled">
          <el-switch v-model="prefOn" size="small" :loading="prefSaving" @change="onTogglePref" />
          <span class="mem-switch-label">记住我的偏好</span>
          <el-button size="small" data-mem-action="export" @click="onExport">导出 JSON</el-button>
        </template>
      </div>

      <!-- 未开启：租户总开关关着（空态） -->
      <div v-if="!loading && !errorMsg && !tenantEnabled" class="mem-state">
        <div class="mem-state-ico">⊘</div>
        <h2 class="mem-state-title">记忆未开启</h2>
        <p class="mem-state-sub">
          当前租户的长期记忆总开关由管理员控制；未开启时不能保存或读取长期记忆，已经记下的数据不会删除。
        </p>
        <!-- 仅有配置权限者可直达管理页（批H P2-8：无权限跳转会被动态路由拦成 404） -->
        <el-button v-if="canAdmin" type="primary" plain @click="goAdmin">去管理页开启</el-button>
        <p v-else class="mem-state-sub">需要长期记忆的话，请联系管理员开通。</p>
      </div>

      <!-- 加载：骨架屏 -->
      <div v-else-if="loading" class="mem-loading">
        <span class="mem-loading-text">正在加载…</span>
        <div class="mem-skeleton short" />
        <div class="mem-skeleton" />
        <div class="mem-skeleton" />
      </div>

      <!-- 失败：一句话 + 重试 -->
      <div v-else-if="errorMsg" class="mem-state">
        <div class="mem-state-ico warn">!</div>
        <h2 class="mem-state-title">记忆加载失败</h2>
        <p class="mem-state-sub">{{ errorMsg }}</p>
        <el-button type="primary" plain @click="load">重试</el-button>
      </div>

      <template v-else>
        <!-- 筛选行：搜索 + 来源 + 类型 + 排序（窄屏收进「筛选」弹出层） -->
        <div class="mem-filter">
          <el-input v-model="keyword" class="mem-search" placeholder="搜索标题、摘要、理由" clearable />
          <div class="mem-filter-selects">
            <el-select v-model="sourceFilter" class="mem-select" aria-label="来源" :disabled="onlyAuto">
              <el-option v-for="opt in MEMORY_SOURCE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
            <el-select v-model="typeFilter" class="mem-select" aria-label="类型">
              <el-option v-for="opt in MEMORY_TYPE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
            <el-select v-model="sortBy" class="mem-select" aria-label="排序">
              <el-option v-for="opt in MEMORY_SORT_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
            </el-select>
          </div>
          <!-- 「只看自动记下」：宽屏放筛选行最右；390 收进弹层（见下方） -->
          <label class="mem-only-auto">
            <el-switch v-model="onlyAuto" size="small" data-mem-auto="only-auto" />
            <span>只看自动记下</span>
          </label>
          <el-popover placement="bottom-end" :width="240" trigger="click" popper-class="mem-filter-pop">
            <template #reference>
              <el-button class="mem-filter-toggle" size="small">筛选</el-button>
            </template>
            <div class="mem-filter-pop-body">
              <label>来源</label>
              <el-select v-model="sourceFilter" class="mem-select" aria-label="来源" :disabled="onlyAuto">
                <el-option v-for="opt in MEMORY_SOURCE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
              </el-select>
              <label>类型</label>
              <el-select v-model="typeFilter" class="mem-select" aria-label="类型">
                <el-option v-for="opt in MEMORY_TYPE_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
              </el-select>
              <label>排序</label>
              <el-select v-model="sortBy" class="mem-select" aria-label="排序">
                <el-option v-for="opt in MEMORY_SORT_OPTIONS" :key="opt.value" :label="opt.label" :value="opt.value" />
              </el-select>
              <label class="mem-only-auto-pop">
                <el-switch v-model="onlyAuto" size="small" data-mem-auto="only-auto-pop" />
                <span>只看自动记下</span>
              </label>
            </div>
          </el-popover>
        </div>

        <!-- 体检条：一行（已记 / 进度 / 清单条数与字数 / 今日自动调用）+ 成本提示一句 -->
        <div class="mem-health" :class="{ full }">
          <div class="mem-health-row">
            <span class="mem-health-stat"><b>已记 {{ activeCount }} / {{ maxCount }} 条</b></span>
            <span class="mem-meter" :class="{ full }"><i :style="{ width: healthWidth }" /></span>
            <span class="mem-health-sep" />
            <span class="mem-health-stat">清单 {{ catalogCount }} 条 · 约 {{ catalogChars }} 字</span>
            <span v-if="autoQuotaTextValue" class="mem-health-sep" />
            <span v-if="autoQuotaTextValue" class="mem-health-stat">{{ autoQuotaTextValue }}</span>
            <span v-if="consolidationLastTextValue" class="mem-health-group">
              <span class="mem-health-sep" />
              <span class="mem-health-stat">上次整理 {{ consolidationLastTextValue }}</span>
            </span>
            <el-tag v-if="full" size="small" type="danger" class="mem-full-tag">已记满</el-tag>
          </div>
          <div v-if="autoCostText" class="mem-health-note">{{ autoCostText }}</div>
          <div v-if="full" class="mem-full-note">
            已经满员：暂时记不下新的偏好；删掉 1–2 条不常用的，就能腾出位置。
          </div>
        </div>

        <!-- 刚刚自动记下条：看过的编号记在浏览器本地，刷新不再弹；可逐条撤销 -->
        <div v-if="recentAuto.length > 0" class="mem-just-auto" data-mem-auto="bar">
          <div class="mem-just-auto-main">
            <div class="mem-just-auto-title">
              <b>刚刚自动记下 {{ recentAuto.length }} 条</b>
              <span class="mem-just-auto-sub">回合结束后大模型自己判断记下的 · 可撤销</span>
            </div>
            <div class="mem-just-auto-list" :title="recentAutoFullText">{{ recentAutoListText }}</div>
          </div>
          <div class="mem-just-auto-ops">
            <el-button size="small" :loading="revoking" data-mem-auto="revoke" @click="onRevokeAuto">
              {{ recentAuto.length > 1 ? `撤销这 ${recentAuto.length} 条` : '撤销' }}
            </el-button>
          </div>
        </div>

        <!-- 空态：开关开着但还没有数据 -->
        <div v-if="rows.length === 0" class="mem-state">
          <div class="mem-state-ico">✦</div>
          <h2 class="mem-state-title">还没有长期记忆</h2>
          <p class="mem-state-sub">
            开关已经开着。之后在对话里说到的长期偏好，助手会在每轮对话结束后自己判断要不要记，不用喊“记住”；记下的都会出现在这里，能看来源、能删。
          </p>
          <p class="mem-state-sub">
            也可以在对话里直接说「记住……」（比如「称呼我为小林」），我会把稳定的偏好存到这里，换会话也不会忘。
          </p>
          <el-button type="primary" @click="goChat">去对话</el-button>
        </div>

        <div v-else-if="shown.length === 0" class="mem-state">
          <p class="mem-state-title">没有符合条件的记忆</p>
          <p class="mem-state-sub">换个关键词，或把来源、类型切回「全部」。</p>
        </div>

        <!-- 记忆卡：宽屏两列、窄屏一列；整卡可点开详情 -->
        <div v-else class="mem-cards">
          <div
            v-for="m in shown"
            :key="m.id"
            class="mem-card"
            role="button"
            tabindex="0"
            @click="openDetail(m)"
            @keydown.enter="openDetail(m)"
          >
            <div class="mem-card-head">
              <span class="mem-type-tag" :class="m.memoryType || 'reference'">{{ memoryTypeLabel(m.memoryType) }}</span>
              <span class="mem-source-tag" :class="sourceTone(m.source)">{{ memorySourceLabel(m.source) }}</span>
              <span class="mem-status-tag" :class="statusTone(m.status)">{{ memoryStatusLabel(m.status) }}</span>
              <span class="mem-spacer" />
              <span v-if="m.conversationId" class="mem-card-src">来源会话 #{{ m.conversationId }}</span>
              <span class="mem-card-ops">
                <el-button link type="primary" @click.stop="startEdit(m)">编辑</el-button>
                <el-button link type="danger" @click.stop="onRemove(m)">删除</el-button>
              </span>
            </div>
            <div class="mem-card-title">{{ memoryCardTitle(m) }}</div>
            <div v-if="memorySummary(m)" class="mem-card-summary">{{ memorySummary(m) }}</div>
            <div class="mem-whyhow">
              <div>
                <div class="k">为什么记</div>
                <div class="v">{{ m.why || '—' }}</div>
              </div>
              <div>
                <div class="k">何时用</div>
                <div class="v">{{ m.appliesWhen || '—' }}</div>
              </div>
            </div>
            <div class="mem-card-foot">
              <span class="mem-related" :title="relatedText(m)">关联：{{ relatedText(m) }}</span>
              <span v-if="m.lastUsedAt" class="mem-card-used">最近使用 {{ fmtTime(m.lastUsedAt) }}</span>
              <span class="mem-go">查看详情 →</span>
            </div>
          </div>
        </div>

        <details v-if="history.length > 0" class="mem-arch">
          <summary>历史记忆（被替代 {{ supersededCount }} 条 · 已归档 {{ archivedCount }} 条）</summary>
          <div class="mem-arch-list">
            <div v-for="m in history" :key="m.id" class="mem-row arch">
              <span class="mem-type-tag" :class="m.memoryType || 'reference'">{{ memoryTypeLabel(m.memoryType) }}</span>
              <div class="mem-main">
                <div class="mem-content">{{ m.content }}</div>
                <div class="mem-meta">
                  <span>{{ fmtTime(m.createTime) }}</span>
                  <span class="mem-src">{{ historyText(m) }}</span>
                </div>
              </div>
              <el-button link type="danger" @click="onRemove(m)">删除</el-button>
            </div>
          </div>
        </details>

        <!-- P3：整理记录折叠区（默认折叠；每批一张卡；接口失败 / 空列表时不显示） -->
        <details v-if="consolidationBatches.length > 0" class="mem-consol" data-mem-consol="section">
          <summary class="mem-consol-head">整理记录（{{ consolidationBatches.length }} 批）</summary>
          <div class="mem-consol-list">
            <div
              v-for="c in consolidationBatches"
              :key="String(c.id)"
              class="mem-consol-card"
              data-mem-consol="card"
            >
              <div class="mem-consol-top">
                <span class="mem-consol-time">{{ consolidationCardTime(c.createdAt) }}</span>
                <span class="mem-consol-reason">{{ consolidationReasonLabel(c.triggerReason) }}</span>
                <span class="mem-consol-status" :class="consolidationStatusTone(c.status)">
                  {{ consolidationStatusLabel(c.status) }}
                </span>
              </div>
              <div v-if="consolidationSummaryFallback(c)" class="mem-consol-summary">
                {{ consolidationSummaryFallback(c) }}
              </div>
              <details v-if="hasConsolidationChanges(c)" class="mem-consol-changes">
                <summary>改了什么</summary>
                <div class="mem-consol-change-list">
                  <div v-for="(m, mi) in consolidationMerges(c)" :key="'merge-' + mi" class="mem-consol-change">
                    <div class="mem-consol-change-main">
                      合并：保留「{{ consolidationMemoryTitle(m.keeperTitle, m.keeperId) }}」
                      <template v-if="consolidationAbsorbed(m).length">
                        ← 并入了
                        <span
                          v-for="(a, ai) in consolidationAbsorbed(m)"
                          :key="'absorbed-' + ai"
                          class="mem-consol-absorbed"
                          :title="a.content || a.title || ''"
                        >
                          「{{ consolidationMemoryTitle(a.title, a.id) }}」
                        </span>
                      </template>
                    </div>
                    <div v-if="consolidationAfterText(m.after)" class="mem-consol-after">
                      改成：{{ consolidationAfterText(m.after) }}
                    </div>
                  </div>
                  <div v-for="(a, ai) in consolidationArchived(c)" :key="'archived-' + ai" class="mem-consol-change">
                    <div class="mem-consol-change-main">归档：{{ consolidationMemoryTitle(a.title, a.id) }}</div>
                  </div>
                  <div v-for="(r, ri) in consolidationRuleDedup(c)" :key="'dedup-' + ri" class="mem-consol-change">
                    <div class="mem-consol-change-main">
                      去重：保留「{{ consolidationMemoryTitle(r.keeperTitle, r.keeperId) }}」
                    </div>
                    <div
                      v-for="(g, gi) in consolidationGone(r)"
                      :key="'gone-' + gi"
                      class="mem-consol-gone"
                      :title="g.content || ''"
                    >
                      去掉：{{ consolidationGoneText(g.content) }}
                    </div>
                  </div>
                </div>
              </details>
              <div v-if="consolidationVisibleActions(c.status).length" class="mem-consol-ops">
                <el-button v-if="consolidationActionAllowed(c, 'apply')" size="small" type="primary" data-mem-consol="apply" :loading="isConsolidationBusy(c.id, 'apply')" :disabled="!!consolidationBusy" @click="onConsolidationAction(c, 'apply')">应用</el-button>
                <el-button v-if="consolidationActionAllowed(c, 'discard')" size="small" data-mem-consol="discard" :loading="isConsolidationBusy(c.id, 'discard')" :disabled="!!consolidationBusy" @click="onConsolidationAction(c, 'discard')">丢弃</el-button>
                <el-button v-if="consolidationActionAllowed(c, 'restore')" size="small" data-mem-consol="restore" :loading="isConsolidationBusy(c.id, 'restore')" :disabled="!!consolidationBusy" @click="onConsolidationAction(c, 'restore')">撤销本次整理</el-button>
              </div>
            </div>
          </div>
        </details>

        <!-- 页脚：隐私说明原样保留；右侧红色文字按钮清空全部（二次确认） -->
        <div class="mem-foot">
          <span class="mem-foot-note">
            记忆与会话仅本人可见（管理员在租户作用域也只能看自己的）；团队·公司（公司共享层）只共享技能、工具、MCP、模型与配置，不共享会话、记忆或文件。每条记忆都能看来源、随时能删；删除后新对话立即不再引用。
          </span>
          <el-button link type="danger" class="mem-clear-btn" data-mem-action="clear-all" @click="onClearAll">清空全部…</el-button>
        </div>

        <!-- 详情弹窗：整卡点击打开；关联记忆可继续点开 -->
        <el-dialog v-model="detailOpen" title="记忆详情" width="640px" append-to-body class="mem-dialog">
          <template v-if="detailRow">
            <div class="mem-dialog-title">{{ memoryCardTitle(detailRow) }}</div>
            <div class="mem-detail-grid">
              <div class="mem-detail-field mem-detail-full">
                <div class="mem-detail-k">正文</div>
                <div class="mem-detail-v">{{ detailRow.content || '—' }}</div>
              </div>
              <div class="mem-detail-field">
                <div class="mem-detail-k">摘要</div>
                <div class="mem-detail-v">{{ detailRow.summary || '—' }}</div>
              </div>
              <div class="mem-detail-field">
                <div class="mem-detail-k">类型 / 来源 / 状态</div>
                <div class="mem-detail-v">
                  {{ memoryTypeLabel(detailRow.memoryType) }} · {{ memorySourceLabel(detailRow.source) }} ·
                  {{ memoryStatusLabel(detailRow.status) }}
                </div>
              </div>
              <div class="mem-detail-field">
                <div class="mem-detail-k">为什么记</div>
                <div class="mem-detail-v">{{ detailRow.why || '—' }}</div>
              </div>
              <div class="mem-detail-field">
                <div class="mem-detail-k">何时用</div>
                <div class="mem-detail-v">{{ detailRow.appliesWhen || '—' }}</div>
              </div>
              <div class="mem-detail-field">
                <div class="mem-detail-k">来源会话</div>
                <div class="mem-detail-v">{{ detailRow.conversationId ? `#${detailRow.conversationId}` : '—' }}</div>
              </div>
              <div class="mem-detail-field">
                <div class="mem-detail-k">最近使用</div>
                <div class="mem-detail-v">{{ fmtTime(detailRow.lastUsedAt) }}</div>
              </div>
              <div class="mem-detail-field mem-detail-full">
                <div class="mem-detail-k">关联记忆</div>
                <div class="mem-detail-v mem-related-links">
                  <template v-if="detailRelatedIds.length">
                    <el-button v-for="id in detailRelatedIds" :key="id" link type="primary" @click="openRelated(id)">
                      {{ relatedTitleById(id) }}
                    </el-button>
                  </template>
                  <span v-else>—</span>
                </div>
              </div>
            </div>
          </template>
          <template #footer>
            <el-button @click="detailOpen = false">关闭</el-button>
            <el-button v-if="detailRow" type="primary" @click="startEdit(detailRow)">编辑</el-button>
          </template>
        </el-dialog>

        <!-- 编辑弹窗：正文 + 5 个字段（关联记忆多选，最多 20 条） -->
        <el-dialog v-model="editOpen" title="编辑记忆" width="640px" append-to-body class="mem-dialog">
          <el-form label-position="top" class="mem-edit-form" @submit.prevent>
            <el-form-item label="正文">
              <el-input
                v-model="editForm.content"
                type="textarea"
                :rows="3"
                maxlength="200"
                show-word-limit
                placeholder="这条记忆的核心内容（必填，最多 200 字）"
              />
            </el-form-item>
            <el-form-item label="标题">
              <el-input v-model="editForm.title" maxlength="40" show-word-limit placeholder="最多 40 字；留空则用正文前 20 字" />
            </el-form-item>
            <el-form-item label="摘要">
              <el-input v-model="editForm.summary" maxlength="80" show-word-limit placeholder="最多 80 字" />
            </el-form-item>
            <el-form-item label="为什么记">
              <el-input v-model="editForm.why" type="textarea" :rows="2" maxlength="300" show-word-limit placeholder="最多 300 字" />
            </el-form-item>
            <el-form-item label="何时用">
              <el-input
                v-model="editForm.appliesWhen"
                type="textarea"
                :rows="2"
                maxlength="300"
                show-word-limit
                placeholder="最多 300 字"
              />
            </el-form-item>
            <el-form-item label="关联记忆">
              <el-select
                v-model="editForm.relatedIds"
                multiple
                filterable
                :multiple-limit="20"
                placeholder="选择关联的其它记忆（最多 20 条）"
                class="mem-related-select"
              >
                <el-option v-for="opt in relatedOptions" :key="opt.value" :label="opt.label" :value="opt.value" />
              </el-select>
            </el-form-item>
          </el-form>
          <template #footer>
            <el-button @click="editOpen = false">取消</el-button>
            <el-button type="primary" :loading="saving" @click="saveEdit">保存</el-button>
          </template>
        </el-dialog>
      </template>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * AI 助手记忆页 P0（对标 ZCode：记忆卡 + 一行体检条 + 筛选行 + 详情 / 编辑弹窗）。
 *
 * <p>记忆卡：类型 / 来源标签、来源会话、编辑 / 删除、标题（老数据用正文前 20 字兜底）、摘要、
 * 「为什么记｜何时用」两栏、关联记忆与「查看详情 →」；整卡可点开详情，编辑 / 删除阻止冒泡。
 * 页头右上导出 JSON；页脚保留隐私说明与「清空全部…」（二次确认）。</p>
 *
 * <p>保留既有约束：个人开关仍走 memoryPrefSync 广播（设置页同款开关同步；settingsP2Wiring 守卫钉住
 * onTogglePref 到 startEdit 之间的函数体与订阅写法）；隐私文案由 memoryCopy 守卫钉住。</p>
 */
import { computed, inject, onBeforeUnmount, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ASSISTANT_ADMIN_PATH } from '@/router';
import { ElMessage, ElMessageBox } from 'element-plus';
import { checkPermi } from '@/utils/permission';
import {
  getAssistantMemoryOverview,
  listAssistantMemory,
  listAssistantMemoryHistory,
  getAssistantMemoryPref,
  setAssistantMemoryPref,
  editAssistantMemory,
  exportAssistantMemory,
  clearAssistantMemory,
  removeAssistantMemory,
  revokeAssistantAction,
  listAssistantMemoryConsolidation,
  applyAssistantMemoryConsolidation,
  discardAssistantMemoryConsolidation,
  restoreAssistantMemoryConsolidation,
  type AssistantMemoryRow,
  type AssistantMemoryOverview,
  type AssistantMemoryEditBody,
  type AssistantMemoryRecentAuto,
  type AssistantMemoryConsolidationBatch
} from '@/api/smartdock/assistant';
import { unwrap, fmtIsoTime } from '@/components/Assistant/util';
import { broadcastMemoryPref, subscribeMemoryPref } from '@/views/smartdock/assistant/memory/memoryPrefSync';
import { broadcastMemoryChanged } from '@/views/smartdock/assistant/memory/memoryChangedSync';
import {
  AUTO_SEEN_KEY,
  AUTO_SEEN_MAX,
  MEMORY_SOURCE_OPTIONS,
  MEMORY_TYPE_OPTIONS,
  MEMORY_SORT_OPTIONS,
  selectMemories,
  memoryCardTitle,
  memoryTitle,
  memorySummary,
  memorySourceLabel,
  memoryTypeLabel,
  memoryStatusLabel,
  memoryErrorText,
  parseRelatedIds,
  healthPercent,
  isMemoryFull,
  effectiveSource,
  parseAutoSeen,
  mergeAutoSeen,
  unseenRecentAuto,
  recentAutoTitles,
  autoQuotaText,
  autoCostHint,
  consolidationLastText,
  consolidationCardTime,
  consolidationStatusLabel,
  consolidationReasonLabel,
  consolidationSummaryFallback,
  consolidationVisibleActions,
  normalizeConsolidationBatches,
  consolidationMerges,
  consolidationArchived,
  consolidationRuleDedup,
  consolidationAbsorbed,
  consolidationGone,
  consolidationMemoryTitle,
  consolidationAfterText,
  consolidationGoneText,
  hasConsolidationChanges,
  type ConsolidationAction
} from './memoryView';
import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';

/** 嵌在设置页记忆节里时由外层提供：不重复页头（外层已有「记忆」H1） */
const embedded = inject<boolean>('smartdock-memory-embedded', false);
const router = useRouter();
/** 有 config 权限才给直达按钮；普通用户给联系管理员的文案（菜单 11927 perms=smartdock:assistant:config） */
const canAdmin = checkPermi(['smartdock:assistant:config']);
/** 记忆管理权限（菜单 11922，全员分配；后端只操作本人数据） */
const canManage = checkPermi(['smartdock:assistant:memory:manage']);

const tenantEnabled = ref(true);
const overview = ref<AssistantMemoryOverview | null>(null);
const rows = ref<AssistantMemoryRow[]>([]);
const history = ref<AssistantMemoryRow[]>([]);
const loading = ref(true);
const errorMsg = ref('');
const keyword = ref('');
const sourceFilter = ref('ALL');
const typeFilter = ref('ALL');
const sortBy = ref('recent');
/** P1：「只看自动记下」打开时忽略来源筛选（固定 AUTO），关掉回到打开前的来源筛选 */
const onlyAuto = ref(false);
/** P1：本地已看过的自动记下 memoryId 列表（刷新不重复弹） */
const autoSeenIds = ref<string[]>(readAutoSeen());
const recentAuto = ref<AssistantMemoryRecentAuto[]>([]);
const revoking = ref(false);
/** P3：整理记录（后端已排好序，前端不重排）；接口失败 / 空列表时为空数组，折叠区不显示 */
const consolidationBatches = ref<AssistantMemoryConsolidationBatch[]>([]);
/** P3：正在跑的整理动作（`id:action`），同一时间只许一个动作在跑 */
const consolidationBusy = ref('');

const prefOn = ref(true);
const prefSaving = ref(false);
/** P2-08：设置壳上方概览卡里同一个开关保存成功时会广播，这里跟着变，两处显示一致 */
const offMemPrefSync = subscribeMemoryPref((enabled) => {
  prefOn.value = enabled;
});

const detailOpen = ref(false);
const detailRow = ref<AssistantMemoryRow | null>(null);
const detailRelatedIds = computed(() => (detailRow.value ? parseRelatedIds(detailRow.value.relatedIds) : []));

const editOpen = ref(false);
const editTarget = ref<AssistantMemoryRow | null>(null);
const editForm = reactive({
  content: '',
  title: '',
  summary: '',
  why: '',
  appliesWhen: '',
  relatedIds: [] as string[]
});
const saving = ref(false);

const fmtTime = fmtIsoTime;

const activeCount = computed(() => overview.value?.activeCount ?? 0);
const maxCount = computed(() => overview.value?.maxCount ?? 50);
const catalogCount = computed(() => overview.value?.catalogCount ?? 0);
const catalogChars = computed(() => overview.value?.catalogChars ?? 0);
const full = computed(() => isMemoryFull(activeCount.value, maxCount.value));
const healthWidth = computed(() => `${healthPercent(activeCount.value, maxCount.value)}%`);
const autoQuotaTextValue = computed(() =>
  autoQuotaText(overview.value?.autoCallsToday, overview.value?.autoCallLimit)
);
const autoCostText = computed(() => autoCostHint(overview.value?.tenantAutoEnabled));
const consolidationLastTextValue = computed(() =>
  consolidationLastText(overview.value?.consolidation?.lastAt)
);
const recentAutoListText = computed(() => recentAutoTitles(recentAuto.value, 3));
const recentAutoFullText = computed(() =>
  recentAutoTitles(recentAuto.value, Math.max(1, recentAuto.value.length))
);

const shown = computed(() =>
  selectMemories(rows.value, {
    keyword: keyword.value,
    source: effectiveSource(onlyAuto.value, sourceFilter.value),
    memoryType: typeFilter.value,
    sort: sortBy.value
  })
);
const supersededCount = computed(() => history.value.filter((m) => m.status === 'SUPERSEDED').length);
const archivedCount = computed(() => history.value.filter((m) => m.status === 'ARCHIVED').length);
const relatedOptions = computed(() =>
  rows.value
    .filter((r) => String(r.id) !== String(editTarget.value?.id ?? ''))
    .map((r) => ({ value: String(r.id), label: memoryTitle(r) }))
);

function sourceTone(source?: string | null) {
  if (source === 'AI') return 'ai';
  if (source === 'AUTO') return 'auto';
  return 'manual';
}

function statusTone(status?: string | null) {
  if (status === 'SUPERSEDED') return 'superseded';
  if (status === 'ARCHIVED') return 'archived';
  return 'active';
}

/** P3：整理状态文字徽章配色（只用现有 Element 标签色系，文字本身已区分状态） */
function consolidationStatusTone(status?: string | null) {
  switch (status) {
    case 'PREVIEW':
      return 'preview';
    case 'APPLIED':
      return 'applied';
    case 'RESTORED':
      return 'restored';
    case 'PARTIAL':
      return 'partial';
    case 'FAILED':
      return 'failed';
    case 'DISCARDED':
      return 'discarded';
    default:
      return 'planned';
  }
}

function historyText(m: AssistantMemoryRow) {
  return m.status === 'SUPERSEDED' ? '已被同主题新记忆替代' : '90 天未使用已归档';
}

function findRow(id: string): AssistantMemoryRow | undefined {
  return [...rows.value, ...history.value].find((r) => String(r.id) === String(id));
}

function relatedTitleById(id: string): string {
  const hit = findRow(id);
  return hit ? memoryTitle(hit) : `#${id}`;
}

function relatedText(m: AssistantMemoryRow): string {
  const ids = parseRelatedIds(m.relatedIds);
  if (ids.length === 0) return '—';
  return ids.map((id) => relatedTitleById(id)).join('，');
}

function openDetail(m: AssistantMemoryRow) {
  detailRow.value = m;
  detailOpen.value = true;
}

function openRelated(id: string) {
  const hit = findRow(id);
  if (!hit) {
    ElMessage.info('这条关联记忆已不在当前列表中');
    return;
  }
  detailRow.value = hit;
}

function readAutoSeen(): string[] {
  try {
    return parseAutoSeen(globalThis.localStorage?.getItem(AUTO_SEEN_KEY) ?? null);
  } catch {
    // 隐私模式 / 存储不可用：当没存过，不能把页面弄崩
    return [];
  }
}

function writeAutoSeen(ids: string[]) {
  try {
    globalThis.localStorage?.setItem(AUTO_SEEN_KEY, JSON.stringify(ids.slice(-AUTO_SEEN_MAX)));
  } catch {
    // 隐私模式 / 存储不可用：本次会话仍按内存中的 autoSeenIds 过滤
  }
}

function syncRecentAuto(ov: AssistantMemoryOverview | null | undefined) {
  const unseen = unseenRecentAuto(ov?.recentAuto, autoSeenIds.value);
  if (unseen.length === 0) return;
  recentAuto.value = unseen;
  const ids = unseen.map((it) => String(it.memoryId));
  autoSeenIds.value = mergeAutoSeen(autoSeenIds.value, ids, AUTO_SEEN_MAX);
  writeAutoSeen(autoSeenIds.value);
}

let loadSeq = 0;

async function load() {
  if (!canManage) return;
  const seq = ++loadSeq;
  loading.value = true;
  errorMsg.value = '';
  try {
    // request 拦截器成功路径返回 R 包装——unwrap 双兼容
    const ov = unwrap<AssistantMemoryOverview>(await getAssistantMemoryOverview());
    if (seq !== loadSeq) return;
    if (!ov || typeof ov !== 'object') {
      throw new Error('empty overview');
    }
    overview.value = ov;
    tenantEnabled.value = ov.tenantEnabled !== false;
    syncRecentAuto(ov);
    await loadPref(ov.userEnabled);
    if (seq !== loadSeq) return;
    if (tenantEnabled.value) {
      await Promise.all([loadList(), loadHistory(), loadConsolidation()]);
    } else {
      rows.value = [];
      history.value = [];
      consolidationBatches.value = [];
    }
  } catch {
    if (seq !== loadSeq) return;
    errorMsg.value = '记忆加载失败，请稍后再试；已经记下的记忆不会丢失。';
    ElMessage.error('记忆加载失败，请稍后再试');
  } finally {
    if (seq === loadSeq) loading.value = false;
  }
}

async function loadList() {
  rows.value = unwrap<AssistantMemoryRow[]>(await listAssistantMemory()) ?? [];
}

async function loadHistory() {
  try {
    history.value = unwrap<AssistantMemoryRow[]>(await listAssistantMemoryHistory()) ?? [];
  } catch {
    history.value = [];
  }
}

/** P3：整理记录加载；P3 后端未上线 / 404 / 失败时当空数组，折叠区不显示，不弹 toast */
async function loadConsolidation() {
  try {
    const raw = unwrap<unknown>(await listAssistantMemoryConsolidation());
    consolidationBatches.value = normalizeConsolidationBatches(raw);
  } catch {
    consolidationBatches.value = [];
  }
}

async function loadPref(userEnabled?: boolean) {
  try {
    const p = unwrap<{ enabled?: boolean }>(await getAssistantMemoryPref());
    prefOn.value = p?.enabled ?? (userEnabled !== false);
  } catch {
    prefOn.value = userEnabled !== false;
  }
}

async function refreshOverview() {
  try {
    const ov = unwrap<AssistantMemoryOverview>(await getAssistantMemoryOverview());
    if (ov && typeof ov === 'object') {
      overview.value = ov;
      syncRecentAuto(ov);
    }
  } catch {
    // 体检数字刷新失败不打断当前操作，保留上一次显示
  }
}

async function onTogglePref(val: boolean | string | number) {
  prefSaving.value = true;
  const want = val === true;
  try {
    const r = unwrap<{ enabled?: boolean }>(await setAssistantMemoryPref(want));
    prefOn.value = r?.enabled !== false;
    // P2-08：设置壳上方概览卡也有同一个开关，保存成功就广播一次，两边显示一致
    broadcastMemoryPref(prefOn.value);
    ElMessage.success(prefOn.value ? '已开启：之后会继续记住你的偏好' : '已关闭：之后不再注入、也不再保存新的');
  } catch {
    prefOn.value = !want;
    ElMessage.error('开关保存失败，请稍后再试');
  } finally {
    prefSaving.value = false;
  }
}

function startEdit(m: AssistantMemoryRow) {
  editTarget.value = m;
  editForm.content = m.content || '';
  editForm.title = m.title || '';
  editForm.summary = m.summary || '';
  editForm.why = m.why || '';
  editForm.appliesWhen = m.appliesWhen || '';
  editForm.relatedIds = parseRelatedIds(m.relatedIds);
  detailOpen.value = false;
  editOpen.value = true;
}

async function saveEdit() {
  const target = editTarget.value;
  if (!target) return;
  const content = editForm.content.trim();
  if (!content) {
    ElMessage.warning('正文不能为空');
    return;
  }
  saving.value = true;
  try {
    const body: AssistantMemoryEditBody = {
      content,
      title: editForm.title.trim(),
      summary: editForm.summary.trim(),
      why: editForm.why.trim(),
      appliesWhen: editForm.appliesWhen.trim(),
      relatedIds: editForm.relatedIds.map((id) => String(id)).slice(0, 20)
    };
    await editAssistantMemory(target.id, body);
    ElMessage.success('已保存');
    editOpen.value = false;
    await loadList();
    void refreshOverview();
    broadcastMemoryChanged();
  } catch {
    ElMessage.error('没有更新：内容为空/与其它记忆重复/不属于你');
  } finally {
    saving.value = false;
  }
}

async function onRemove(m: AssistantMemoryRow) {
  try {
    await ElMessageBox.confirm(`删除这条记忆？\n「${m.content}」`, '删除记忆', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  try {
    const wasActive = rows.value.some((r) => String(r.id) === String(m.id));
    await removeAssistantMemory(m.id);
    rows.value = rows.value.filter((r) => String(r.id) !== String(m.id));
    history.value = history.value.filter((r) => String(r.id) !== String(m.id));
    if (detailRow.value && String(detailRow.value.id) === String(m.id)) {
      detailOpen.value = false;
      detailRow.value = null;
    }
    if (wasActive && overview.value) {
      overview.value = { ...overview.value, activeCount: Math.max(0, overview.value.activeCount - 1) };
    }
    ElMessage.success('已删除，新对话不再引用');
    void refreshOverview();
    broadcastMemoryChanged();
  } catch {
    ElMessage.error('删除失败，请稍后再试');
  }
}

async function onRevokeAuto() {
  if (revoking.value || recentAuto.value.length === 0) return;
  revoking.value = true;
  const snapshot = recentAuto.value.slice();
  let okCount = 0;
  let failCount = 0;
  for (const item of snapshot) {
    const actionId = String(item.actionId ?? '').trim();
    if (!actionId) continue;
    try {
      await revokeAssistantAction(actionId);
      okCount += 1;
      recentAuto.value = recentAuto.value.filter((r) => String(r.memoryId) !== String(item.memoryId));
    } catch {
      failCount += 1;
    }
  }
  revoking.value = false;
  if (okCount > 0) {
    ElMessage.success(okCount === 1 ? '已撤销自动记下的 1 条' : `已撤销自动记下的 ${okCount} 条`);
    await Promise.all([loadList(), refreshOverview()]);
    broadcastMemoryChanged();
  }
  if (failCount > 0) {
    ElMessage.error(`有 ${failCount} 条撤销失败，条还留着，请稍后再试`);
  }
}

async function onExport() {
  try {
    const data = unwrap<AssistantMemoryRow[]>(await exportAssistantMemory()) ?? [];
    const blob = new Blob([JSON.stringify(data, null, 2)], { type: 'application/json;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `assistant-memory-${new Date().toISOString().slice(0, 10)}.json`;
    document.body.appendChild(a);
    a.click();
    document.body.removeChild(a);
    URL.revokeObjectURL(url);
    ElMessage.success(`已导出 ${data.length} 条（含历史）`);
  } catch {
    ElMessage.error('导出失败，请稍后再试');
  }
}

async function onClearAll() {
  try {
    await ElMessageBox.confirm(
      `清空全部记忆？包括历史与已归档（共 ${activeCount.value + history.value.length} 条）。\n清空后不可恢复，助手会从现在重新开始记。`,
      '清空全部记忆',
      {
        confirmButtonText: '清空',
        cancelButtonText: '取消',
        type: 'warning',
        confirmButtonClass: 'el-button--danger'
      }
    );
  } catch {
    return;
  }
  try {
    const r = unwrap<{ deleted?: number }>(await clearAssistantMemory());
    ElMessage.success(`已清空 ${r?.deleted ?? 0} 条`);
    rows.value = [];
    history.value = [];
    if (overview.value) {
      overview.value = { ...overview.value, activeCount: 0, catalogCount: 0, catalogChars: 0 };
    }
    void refreshOverview();
    broadcastMemoryChanged();
  } catch {
    ElMessage.error('清空失败，请稍后再试');
  }
}

function goChat() {
  // 空态引导：去智能体工作台对话页（/agent，动态菜单路由以外的固定入口）
  router.push('/agent');
}

function goAdmin() {
  // 批一 P0-1：路由常量在 src/router/index.ts（对应菜单 11927 挂 11930「AI 助手」下），
  // 不再手写死路径——旧值 '/assistant-admin' 缺父级目录段，动态路由匹配不上必落 404
  router.push(ASSISTANT_ADMIN_PATH);
}

/* ===== P3：整理记录动作（应用 / 丢弃 / 撤销本次整理） ===== */
function isConsolidationBusy(id: number | string, action: ConsolidationAction): boolean {
  return consolidationBusy.value === `${String(id)}:${action}`;
}

function consolidationActionAllowed(c: AssistantMemoryConsolidationBatch, action: ConsolidationAction): boolean {
  return consolidationVisibleActions(c.status).includes(action);
}

async function onConsolidationAction(c: AssistantMemoryConsolidationBatch, action: ConsolidationAction) {
  if (consolidationBusy.value) return;
  const confirmText =
    action === 'apply'
      ? '把这一批整理应用到记忆里？'
      : action === 'discard'
        ? '丢掉这一批，不改动任何记忆？'
        : '把这一批整理还原回去？';
  const confirmTitle = action === 'apply' ? '应用整理' : action === 'discard' ? '丢弃整理' : '撤销本次整理';
  try {
    await ElMessageBox.confirm(confirmText, confirmTitle, {
      confirmButtonText: action === 'apply' ? '应用' : action === 'discard' ? '丢弃' : '撤销',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  consolidationBusy.value = `${String(c.id)}:${action}`;
  try {
    let result: unknown = '';
    if (action === 'apply') {
      result = unwrap<string>(await applyAssistantMemoryConsolidation(c.id));
    } else if (action === 'discard') {
      result = unwrap<string>(await discardAssistantMemoryConsolidation(c.id));
    } else {
      result = unwrap<string>(await restoreAssistantMemoryConsolidation(c.id));
    }
    ElMessage.success(String(result ?? '').trim() || '操作成功');
    await refreshAfterConsolidation();
  } catch (e) {
    ElMessage.error(memoryErrorText(e, '操作失败，请稍后再试'));
  } finally {
    consolidationBusy.value = '';
  }
}

async function refreshAfterConsolidation() {
  await Promise.all([loadList().catch(() => {}), loadHistory(), loadConsolidation()]);
  await refreshOverview();
  broadcastMemoryChanged();
}

onMounted(load);
onBeforeUnmount(() => {
  offMemPrefSync();
});
</script>

<style lang="scss" scoped>
:global(.mem-dialog) {
  max-width: calc(100% - 16px);
}

.dcs-as-memory {
  --mem-card-gap: var(--dcs-space-md);
  /* 与 .dcs-ops-page 同口径；盖过 .app-container 的 16px（加载顺序在其后） */
  padding: 20px;

  .mem-head {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-bottom: 12px;
    flex-wrap: wrap;

    b {
      font-size: var(--dcs-font-xl);
      color: var(--dcs-text-primary);
    }
  }
  .mem-spacer {
    flex: 1;
  }
  .mem-off {
    font-size: var(--dcs-font-sm);
    color: var(--el-color-warning);
  }
  .mem-switch-label {
    font-size: var(--dcs-font-sm);
    color: var(--dcs-text-secondary);
    margin-right: 4px;
  }

  /* 筛选行 */
  .mem-filter {
    display: flex;
    align-items: center;
    gap: 8px;
    margin: 10px 0 12px;
    flex-wrap: wrap;

    .mem-search {
      flex: 1;
      max-width: 340px;
      min-width: 0;
    }
    .mem-filter-selects {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-wrap: wrap;
      min-width: 0;
    }
    .mem-select {
      width: 128px;
      flex: none;
    }
    .mem-filter-toggle {
      display: none;
    }
    .mem-only-auto {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      margin-left: auto;
      flex: none;
      font-size: var(--dcs-font-sm);
      color: var(--dcs-text-secondary);
      white-space: nowrap;
    }
  }

  /* 体检条（一行） */
  .mem-health {
    border: 1px solid var(--dcs-border-color);
    border-radius: var(--dcs-radius-lg);
    background: var(--el-bg-color);
    padding: 10px 14px;
    margin-bottom: 12px;

    .mem-health-row {
      display: flex;
      align-items: center;
      gap: 12px;
      flex-wrap: wrap;
    }
    .mem-health-stat {
      font-size: var(--dcs-font-base);
      color: var(--dcs-text-secondary);
      white-space: nowrap;

      b {
        font-weight: 600;
        color: var(--dcs-text-primary);
      }
    }
    .mem-meter {
      width: 92px;
      height: 5px;
      border-radius: var(--dcs-radius-xs);
      background: var(--el-fill-color);
      overflow: hidden;
      flex: none;

      i {
        display: block;
        height: 100%;
        background: var(--el-color-primary);
      }
      &.full i {
        background: var(--el-color-danger);
      }
    }
    .mem-health-sep {
      width: 1px;
      height: 14px;
      background: var(--dcs-border-color);
      flex: none;
    }
    /* 分隔符和「上次整理 …」绑成一组不折行，390 换行时不会留下孤零零的一根竖线 */
    .mem-health-group {
      display: inline-flex;
      align-items: center;
      gap: 12px;
      flex: none;
      white-space: nowrap;
    }
    .mem-full-tag {
      flex: none;
    }
    .mem-health-note {
      margin-top: 6px;
      font-size: var(--dcs-font-sm);
      line-height: 1.6;
      color: var(--dcs-text-secondary);
      overflow-wrap: anywhere;
    }
    .mem-full-note {
      margin-top: 6px;
      font-size: var(--dcs-font-sm);
      line-height: 1.6;
      color: var(--el-color-danger);
      overflow-wrap: anywhere;
    }
  }

  /* 刚刚自动记下条（绿色淡底，条里写清条数与标题，右侧撤销） */
  .mem-just-auto {
    display: flex;
    align-items: center;
    gap: 12px;
    flex-wrap: wrap;
    margin-bottom: 12px;
    padding: 10px 14px;
    border: 1px solid var(--el-color-success-light-7);
    border-radius: var(--dcs-radius-lg);
    background: var(--el-color-success-light-9);

    .mem-just-auto-main {
      flex: 1;
      min-width: 0;
    }
    .mem-just-auto-title {
      display: flex;
      align-items: baseline;
      gap: 8px;
      flex-wrap: wrap;
      font-size: var(--dcs-font-base);
      color: var(--dcs-text-primary);
    }
    .mem-just-auto-sub {
      font-size: var(--dcs-font-sm);
      color: var(--dcs-text-secondary);
    }
    .mem-just-auto-list {
      margin-top: 3px;
      font-size: var(--dcs-font-sm);
      color: var(--dcs-text-regular);
      overflow: hidden;
      text-overflow: ellipsis;
      white-space: nowrap;
    }
    .mem-just-auto-ops {
      flex: none;
      white-space: nowrap;
    }
  }

  /* 记忆卡列表：宽屏两列、窄屏一列 */
  .mem-cards {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--mem-card-gap);
  }
  .mem-card {
    min-width: 0;
    background: var(--el-bg-color);
    border: 1px solid var(--dcs-border-color);
    border-radius: var(--dcs-radius-lg);
    padding: 13px 15px;
    cursor: pointer;
    transition:
      border-color 0.15s ease,
      box-shadow 0.15s ease;

    &:hover {
      border-color: var(--el-border-color-dark);
      box-shadow: var(--el-box-shadow-light);
    }
    &:focus-visible {
      outline: 2px solid var(--el-color-primary);
      outline-offset: 2px;
    }

    .mem-card-head {
      display: flex;
      align-items: center;
      gap: 6px;
      flex-wrap: wrap;
    }
    .mem-card-src {
      font-size: var(--dcs-font-sm);
      color: var(--dcs-text-secondary);
      white-space: nowrap;
    }
    .mem-card-ops {
      display: inline-flex;
      align-items: center;
      gap: 2px;
      white-space: nowrap;
      flex: none;
    }
    .mem-card-title {
      margin-top: 7px;
      font-size: var(--dcs-font-lg);
      font-weight: 600;
      line-height: 1.4;
      color: var(--dcs-text-primary);
      overflow-wrap: anywhere;
    }
    .mem-card-summary {
      margin-top: 3px;
      font-size: var(--dcs-font-base);
      line-height: 1.55;
      color: var(--dcs-text-secondary);
      overflow-wrap: anywhere;
    }
    .mem-whyhow {
      display: grid;
      grid-template-columns: 1fr 1fr;
      margin-top: 9px;
      padding-top: 9px;
      border-top: 1px solid var(--dcs-border-color-lighter);

      > div {
        min-width: 0;
        padding-right: 12px;
      }
      > div + div {
        border-left: 1px solid var(--dcs-border-color-lighter);
        padding-left: 12px;
        padding-right: 0;
      }
      .k {
        margin-bottom: 2px;
        font-size: var(--dcs-font-sm);
        color: var(--dcs-text-secondary);
      }
      .v {
        font-size: var(--dcs-font-base);
        line-height: 1.55;
        color: var(--dcs-text-regular);
        overflow-wrap: anywhere;
      }
    }
    .mem-card-foot {
      display: flex;
      align-items: center;
      gap: 8px;
      margin-top: 9px;
      padding-top: 8px;
      border-top: 1px solid var(--dcs-border-color-lighter);
      font-size: var(--dcs-font-sm);
      color: var(--dcs-text-secondary);

      .mem-related {
        flex: 1;
        min-width: 0;
        overflow: hidden;
        text-overflow: ellipsis;
        white-space: nowrap;
      }
      .mem-card-used {
        flex: none;
        white-space: nowrap;
      }
      .mem-go {
        flex: none;
        color: var(--el-color-primary);
        font-weight: 600;
        white-space: nowrap;
      }
    }
  }

  /* 类型 / 来源 / 状态小标签 */
  .mem-type-tag,
  .mem-source-tag,
  .mem-status-tag {
    flex: none;
    padding: 1px 7px;
    border-radius: var(--dcs-radius-sm);
    font-size: var(--dcs-font-sm);
    line-height: 18px;
    white-space: nowrap;
    border: 1px solid transparent;
  }
  .mem-type-tag {
    &.user {
      color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);
      border-color: var(--el-color-primary-light-7);
    }
    &.project {
      color: var(--el-color-warning);
      background: var(--el-color-warning-light-9);
      border-color: var(--el-color-warning-light-7);
    }
    &.team {
      color: var(--el-color-success);
      background: var(--el-color-success-light-9);
      border-color: var(--el-color-success-light-7);
    }
    &.reference {
      color: var(--el-color-info);
      background: var(--el-color-info-light-9);
      border-color: var(--el-color-info-light-7);
    }
  }
  .mem-source-tag {
    &.ai {
      color: var(--dcs-text-secondary);
      background: var(--el-fill-color-lighter);
      border-color: var(--dcs-border-color-lighter);
    }
    &.auto {
      color: var(--el-color-success);
      background: var(--el-color-success-light-9);
      border-color: var(--el-color-success-light-7);
    }
    &.manual {
      color: var(--dcs-text-regular);
      background: var(--el-fill-color-light);
      border-color: var(--dcs-border-color);
    }
  }
  .mem-status-tag {
    &.active {
      color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);
      border-color: var(--el-color-primary-light-7);
    }
    &.superseded {
      color: var(--el-color-warning);
      background: var(--el-color-warning-light-9);
      border-color: var(--el-color-warning-light-7);
    }
    &.archived {
      color: var(--el-color-info);
      background: var(--el-color-info-light-9);
      border-color: var(--el-color-info-light-7);
    }
  }

  /* P3：整理记录状态文字徽章（有色底 + 边框，不是纯色点；配色沿用现有标签色系） */
  .mem-consol-status {
    flex: none;
    padding: 1px 7px;
    border-radius: var(--dcs-radius-sm);
    font-size: var(--dcs-font-sm);
    line-height: 18px;
    white-space: nowrap;
    border: 1px solid transparent;

    &.preview {
      color: var(--el-color-primary);
      background: var(--el-color-primary-light-9);
      border-color: var(--el-color-primary-light-7);
    }
    &.applied {
      color: var(--el-color-success);
      background: var(--el-color-success-light-9);
      border-color: var(--el-color-success-light-7);
    }
    &.restored {
      color: var(--el-color-info);
      background: var(--el-color-info-light-9);
      border-color: var(--el-color-info-light-7);
    }
    &.partial {
      color: var(--el-color-warning);
      background: var(--el-color-warning-light-9);
      border-color: var(--el-color-warning-light-7);
    }
    &.failed {
      color: var(--el-color-danger);
      background: var(--el-color-danger-light-9);
      border-color: var(--el-color-danger-light-7);
    }
    &.discarded,
    &.planned {
      color: var(--el-color-info);
      background: var(--el-color-info-light-9);
      border-color: var(--el-color-info-light-7);
    }
  }

  /* P3：整理记录折叠区（默认折叠；每批一张卡） */
  .mem-consol {
    margin-top: 12px;
    padding: 8px 12px;
    border: 1px solid var(--dcs-border-color);
    border-radius: var(--dcs-radius-lg);
    background: var(--el-bg-color);

    .mem-consol-head {
      cursor: pointer;
      font-size: var(--dcs-font-base);
      color: var(--dcs-text-secondary);
    }
    .mem-consol-list {
      margin-top: 8px;
    }
    .mem-consol-card {
      min-width: 0;
      padding: 10px 12px;
      margin-bottom: 8px;
      border: 1px dashed var(--dcs-border-color);
      border-radius: var(--dcs-radius-md);
      background: var(--el-fill-color-lighter);

      &:last-child {
        margin-bottom: 0;
      }
    }
    .mem-consol-top {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-wrap: wrap;
      min-width: 0;
    }
    .mem-consol-time {
      font-size: var(--dcs-font-sm);
      color: var(--dcs-text-secondary);
      white-space: nowrap;
    }
    .mem-consol-reason {
      font-size: var(--dcs-font-base);
      color: var(--dcs-text-primary);
      overflow-wrap: anywhere;
    }
    .mem-consol-summary {
      margin-top: 5px;
      font-size: var(--dcs-font-base);
      line-height: 1.55;
      color: var(--dcs-text-regular);
      overflow-wrap: anywhere;
    }
    .mem-consol-changes {
      margin-top: 6px;

      summary {
        cursor: pointer;
        font-size: var(--dcs-font-sm);
        color: var(--dcs-text-secondary);
      }
    }
    .mem-consol-change-list {
      display: flex;
      flex-direction: column;
      gap: 6px;
      margin-top: 6px;
      padding-top: 6px;
      border-top: 1px solid var(--dcs-border-color-lighter);
    }
    .mem-consol-change {
      min-width: 0;
      font-size: var(--dcs-font-base);
      line-height: 1.55;
      color: var(--dcs-text-regular);
      overflow-wrap: anywhere;
    }
    .mem-consol-after,
    .mem-consol-gone {
      margin-top: 2px;
      font-size: var(--dcs-font-sm);
      line-height: 1.55;
      color: var(--dcs-text-secondary);
      overflow-wrap: anywhere;
    }
    .mem-consol-absorbed {
      overflow-wrap: anywhere;
    }
    .mem-consol-ops {
      display: flex;
      align-items: center;
      gap: 8px;
      flex-wrap: wrap;
      margin-top: 8px;
    }
  }

  /* 空态 / 无权限 / 失败 / 租户未开启 */
  .mem-state {
    display: flex;
    flex-direction: column;
    align-items: center;
    justify-content: center;
    text-align: center;
    padding: 38px 20px;
    border: 1px solid var(--dcs-border-color);
    border-radius: var(--dcs-radius-lg);
    background: var(--el-bg-color);

    .mem-state-ico {
      width: 54px;
      height: 54px;
      display: flex;
      align-items: center;
      justify-content: center;
      margin-bottom: 12px;
      border-radius: var(--dcs-radius-lg);
      background: var(--el-fill-color-light);
      color: var(--dcs-text-secondary);
      font-size: var(--dcs-font-2xl);

      &.warn {
        color: var(--el-color-danger);
        background: var(--el-color-danger-light-9);
      }
    }
    .mem-state-title {
      margin: 0 0 6px;
      font-size: var(--dcs-font-xl);
      font-weight: 600;
      color: var(--dcs-text-primary);
    }
    .mem-state-sub {
      max-width: 520px;
      margin: 0 0 12px;
      font-size: var(--dcs-font-base);
      line-height: 1.7;
      color: var(--dcs-text-secondary);
    }
  }

  /* 加载骨架屏（不加渐变：低对比呼吸） */
  .mem-loading {
    display: flex;
    flex-direction: column;
    gap: 10px;

    .mem-loading-text {
      font-size: var(--dcs-font-base);
      color: var(--dcs-text-secondary);
    }
    .mem-skeleton {
      height: 132px;
      border-radius: var(--dcs-radius-lg);
      // 要比页面底色深一档：设置页底色本身就是浅灰，用 fill-color-light 那一档会完全看不见
      background: var(--el-fill-color-dark);
      animation: mem-pulse 1.2s ease-in-out infinite;

      &.short {
        height: 56px;
      }
    }
  }
  @keyframes mem-pulse {
    0%,
    100% {
      opacity: 1;
    }
    50% {
      opacity: 0.55;
    }
  }

  /* 历史记忆折叠区（旧能力保留） */
  .mem-arch {
    margin-top: 12px;
    padding: 8px 12px;
    border: 1px solid var(--dcs-border-color);
    border-radius: var(--dcs-radius-lg);
    background: var(--el-bg-color);

    summary {
      cursor: pointer;
      font-size: var(--dcs-font-base);
      color: var(--dcs-text-secondary);
    }
    .mem-arch-list {
      margin-top: 8px;
    }
    .mem-row {
      display: flex;
      align-items: flex-start;
      gap: 10px;
      padding: 10px 12px;
      margin-bottom: 8px;
      border: 1px dashed var(--dcs-border-color);
      border-radius: var(--dcs-radius-md);
      background: var(--el-fill-color-lighter);

      .mem-main {
        flex: 1;
        min-width: 0;
      }
      .mem-content {
        font-size: var(--dcs-font-base);
        color: var(--dcs-text-regular);
        overflow-wrap: anywhere;
      }
      .mem-meta {
        display: flex;
        flex-wrap: wrap;
        gap: 10px;
        margin-top: 4px;
        font-size: var(--dcs-font-sm);
        color: var(--dcs-text-secondary);
      }
    }
  }

  /* 页脚 */
  .mem-foot {
    display: flex;
    align-items: center;
    gap: 10px;
    margin-top: 14px;
    font-size: var(--dcs-font-sm);
    line-height: 1.6;
    color: var(--dcs-text-secondary);

    .mem-foot-note {
      flex: 1;
      min-width: 0;
    }
    .mem-clear-btn {
      flex: none;
      font-weight: 600;
      white-space: nowrap;
    }
  }
}

/* 企业后台壳层（本页挂在 .app-main 下，如 /ai/memory）右下角有悬浮助手球（56px + 16px 边距）：
   页脚右侧的「清空全部…」滚到底时正好被它压住，只在这个壳层里给页脚让出这块位置；
   设置工作台里没有悬浮球（页面不在 .app-main 下），不受影响 */
@media (min-width: 993px) {
  :global(.app-main) .mem-foot {
    padding-right: 72px;
  }
}

/* 窄屏（断点 992px）：筛选收进弹出层、卡片与「为什么记｜何时用」单列 */
@media (max-width: 992px) {
  .dcs-as-memory {
    padding: 14px;

    .mem-filter {
      .mem-filter-selects {
        display: none;
      }
      .mem-filter-toggle {
        display: inline-flex;
        flex: none;
      }
      .mem-only-auto {
        display: none;
      }
      .mem-search {
        max-width: none;
        flex: 1 1 160px;
      }
    }
    .mem-cards {
      grid-template-columns: 1fr;
    }
    .mem-card {
      padding: 11px 12px;

      .mem-whyhow {
        grid-template-columns: 1fr;

        > div {
          padding-right: 0;
        }
        > div + div {
          margin-top: 9px;
          padding-top: 9px;
          padding-left: 0;
          border-left: 0;
          border-top: 1px solid var(--dcs-border-color-lighter);
        }
      }
    }
    .mem-health {
      padding: 8px 10px;
    }
    .mem-foot {
      align-items: flex-start;
      flex-wrap: wrap;
    }
  }
}

/* 弹窗（append-to-body，顶层类名自带样式，不依赖页面祖先） */
.mem-dialog {
  .mem-dialog-title {
    margin-bottom: 4px;
    font-size: var(--dcs-font-xl);
    font-weight: 600;
    color: var(--dcs-text-primary);
    overflow-wrap: anywhere;
  }
  .mem-detail-grid {
    display: grid;
    grid-template-columns: 1fr 1fr;
    gap: 8px;
    margin-top: 10px;
  }
  .mem-detail-field {
    min-width: 0;
    padding: 8px 10px;
    border: 1px solid var(--dcs-border-color-lighter);
    border-radius: var(--dcs-radius-md);
    background: var(--el-fill-color-lighter);

    &.mem-detail-full {
      grid-column: 1 / -1;
    }
    .mem-detail-k {
      margin-bottom: 2px;
      font-size: var(--dcs-font-sm);
      color: var(--dcs-text-secondary);
    }
    .mem-detail-v {
      font-size: var(--dcs-font-base);
      line-height: 1.6;
      color: var(--dcs-text-primary);
      white-space: pre-wrap;
      overflow-wrap: anywhere;
    }
    .mem-related-links {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 4px 10px;
    }
  }
  .mem-edit-form {
    :deep(.el-form-item) {
      margin-bottom: 10px;
    }
    :deep(.el-form-item__label) {
      margin-bottom: 4px;
      font-size: var(--dcs-font-sm);
      line-height: 1.4;
      color: var(--dcs-text-secondary);
    }
    .mem-related-select {
      width: 100%;
    }
  }
}

@media (max-width: 600px) {
  .mem-dialog {
    .mem-detail-grid {
      grid-template-columns: 1fr;
    }
  }
}

/* 窄屏筛选弹出层内容（popover 也挂 body，不依赖页面祖先） */
.mem-filter-pop-body {
  display: flex;
  flex-direction: column;
  gap: 6px;

  label {
    font-size: var(--dcs-font-sm);
    color: var(--dcs-text-secondary);
  }
  .mem-select {
    width: 100%;
  }
  .mem-only-auto-pop {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    margin-top: 2px;
    color: var(--dcs-text-regular);
  }
}
</style>
