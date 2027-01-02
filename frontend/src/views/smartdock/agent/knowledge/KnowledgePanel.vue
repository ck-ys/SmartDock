<template>
  <div class="kp-page">
    <div class="kp-head">
      <h1>知识库</h1>
      <p v-if="canWrite">按知识库整理文档；专家只能使用你勾选允许的知识库。</p>
      <p v-else>专家回答前会先从这些资料里找依据；你可以查看连接状态和文档。</p>
    </div>

    <!-- 加载态：状态条 + 灰色骨架，不先闪空状态 -->
    <div v-if="loading" class="kp-loading" role="status">
      <div class="kp-statusbar kp-statusbar--muted">
        <span class="kp-status-dot"></span>
        <span>正在读取知识库 · 请稍候</span>
      </div>
      <div class="kp-work">
        <section class="kp-card kp-kb-card" aria-label="知识库列表加载中">
          <div class="kp-card-head">
            <div class="kp-card-title"><h2>知识库</h2><p class="kp-card-sub">正在读取知识库…</p></div>
          </div>
          <div class="kp-skel-row" v-for="i in 3" :key="i">
            <span class="kp-skel kp-skel-round"></span>
            <span class="kp-skel" :style="{ width: `${72 + i * 14}px` }"></span>
            <span class="kp-skel kp-skel-count"></span>
          </div>
        </section>
        <section class="kp-card kp-doc-card" aria-label="文档加载中">
          <div class="kp-card-head">
            <div class="kp-card-title"><h2>文档</h2><p class="kp-card-sub">正在读取文档…</p></div>
          </div>
          <div class="kp-skel-upload"></div>
          <div class="kp-skel-table">
            <div class="kp-skel-row" v-for="i in 3" :key="i">
              <span class="kp-skel" :style="{ width: `${150 + i * 24}px` }"></span>
              <span class="kp-skel kp-skel-pill"></span>
              <span class="kp-skel kp-skel-op"></span>
            </div>
          </div>
        </section>
      </div>
    </div>

    <div v-else-if="loadError" class="kp-error" role="alert">
      <span>{{ loadError }}</span>
      <button type="button" class="kp-btn kp-retry-load" @click="reload">重试</button>
    </div>

    <template v-else>
      <!-- 未配置空态：只给下一步 -->
      <section v-if="!conn && !creating" class="kp-empty-card" aria-label="未配置知识库">
        <span class="kp-empty-icon"><IconSpan name="book" :size="22" /></span>
        <h2>还没有连接知识库</h2>
        <p>连接后，专家回答前可以先从单位资料里找依据；不连接时一切照旧，继续用现有文件工具。</p>
        <div v-if="canWrite" class="kp-steps">
          <span class="kp-step"><i>1</i> 连接 WeKnora</span>
          <span class="kp-step"><i>2</i> 选择允许专家使用的知识库</span>
        </div>
        <div v-if="!canWrite" class="kp-readonly-note">
          <IconSpan name="lock" :size="14" />
          <span>仅管理员可修改知识库连接与密钥。你可以查看连接状态；需要调整请联系本单位管理员。</span>
        </div>
        <button v-if="canWrite" type="button" class="kp-btn kp-btn-primary kp-empty-cta" @click="enterForm">
          ＋ 配置连接
        </button>
      </section>

      <!-- 成员只读：状态条 + 只读摘要 + 文档只读表 -->
      <template v-else-if="!canWrite">
        <div v-if="statusBanner" class="kp-statusbar" :class="`kp-statusbar--${statusBanner.tone}`" role="status">
          <IconSpan :name="statusBanner.icon" :size="15" />
          <span class="kp-status-text">{{ statusBanner.text }}</span>
          <span v-if="statusBanner.right" class="kp-status-right">{{ statusBanner.right }}</span>
        </div>

        <section class="kp-summary" aria-label="连接信息">
          <div class="kp-readonly-note">
            <IconSpan name="lock" :size="14" />
            <span>仅管理员可修改知识库连接与密钥；你可以查看文档</span>
          </div>
          <h2>连接信息</h2>
          <p class="kp-card-sub">只读摘要</p>
          <div class="kp-summary-grid">
            <div class="kp-summary-item">
              <span class="kp-summary-k">知识库类型</span>
              <span class="kp-summary-v">{{ conn?.providerDisplayName || providerName }} · HTTP API</span>
            </div>
            <div class="kp-summary-item">
              <span class="kp-summary-k">服务地址</span>
              <span class="kp-summary-v">{{ conn?.baseUrl || '—' }}</span>
            </div>
            <div class="kp-summary-item">
              <span class="kp-summary-k">允许专家使用</span>
              <span class="kp-summary-v">
                {{ memberSummary.names || '—' }}（{{ conn?.allowedKbIds.length ?? 0 }} 个库）
              </span>
            </div>
            <div class="kp-summary-item">
              <span class="kp-summary-k">文档</span>
              <span class="kp-summary-v">{{ memberDocSummary }}</span>
            </div>
          </div>
        </section>

        <section class="kp-card kp-doc-card" aria-label="文档">
          <div class="kp-doc-head">
            <div class="kp-doc-title">
              <h2>文档 · {{ currentKbName || '知识库' }}</h2>
              <span class="kp-card-sub">只读查看</span>
              <span v-if="currentKb && !docsLoading && !docsError" class="kp-card-sub kp-doc-origin-sub">
                {{ docOriginSubtitle }}
              </span>
            </div>
          </div>
          <div
            v-if="docExternalNotice"
            class="kp-statusbar kp-statusbar--warning kp-doc-external-notice"
            role="status"
          >
            <IconSpan name="warn" :size="15" />
            <span class="kp-status-text">{{ docExternalNotice }}</span>
          </div>
          <p v-if="docsLoading" class="kp-doc-state">正在读取文档列表…</p>
          <div v-else-if="docsError" class="kp-doc-error" role="alert">
            <span>{{ docsError }}</span>
            <button type="button" class="kp-btn kp-docs-retry" @click="loadMemberData">重试</button>
          </div>
          <p v-else-if="!docRows.length" class="kp-doc-state">这个知识库里还没有文档。</p>
          <table v-else class="kp-doc-table">
            <thead>
              <tr>
                <th>文件名</th>
                <th>状态</th>
                <th>操作</th>
              </tr>
            </thead>
            <tbody>
              <template v-for="row in docRows" :key="row.key">
                <tr class="kp-doc-row">
                  <td class="kp-doc-name" :title="row.fileName">
                    <div class="kp-doc-name-wrap">
                      <span class="kp-doc-name-text">{{ row.fileName }}</span>
                      <span v-if="row.origin === 'EXTERNAL'" class="kp-doc-origin">外部上传</span>
                    </div>
                  </td>
                  <td>
                    <span class="kp-doc-badge" :class="`kp-doc-badge--${row.tone}`">{{ row.statusText }}</span>
                  </td>
                  <td class="kp-doc-ops">
                    <span :title="row.opsTitle ?? undefined">—</span>
                  </td>
                </tr>
                <tr v-if="row.status === 'FAILED'" class="kp-doc-reason-row">
                  <td colspan="3" class="kp-doc-reason">{{ failedDocReason(row) }}</td>
                </tr>
              </template>
            </tbody>
          </table>
        </section>
      </template>

      <!-- 管理员：工作台 / 新建连接表单 -->
      <template v-else>
        <div
          v-if="statusBanner"
          class="kp-statusbar"
          :class="[`kp-statusbar--${statusBanner.tone}`, { 'kp-statusbar--clickable': statusClickable }]"
          role="status"
          @click="onStatusBarClick"
        >
          <IconSpan :name="statusBanner.icon" :size="15" />
          <span class="kp-status-text">{{ statusBanner.text }}</span>
          <span v-if="statusBanner.right" class="kp-status-right">{{ statusBanner.right }}</span>
          <button
            v-if="statusBanner.action === 'retry'"
            type="button"
            class="kp-status-action"
            :disabled="testing"
            @click.stop="runTest(false)"
          >
            重试
          </button>
          <button
            v-if="statusBanner.action === 'change-key'"
            type="button"
            class="kp-status-action"
            @click.stop="focusKey"
          >
            更换密钥
          </button>
          <span v-if="statusClickable" class="kp-status-go">去检查</span>
        </div>

        <!-- 工作台：左知识库列表 + 右当前库文档 -->
        <div v-if="conn && !creating" class="kp-work">
          <section class="kp-card kp-kb-card" aria-label="知识库列表">
            <div class="kp-card-head">
              <div class="kp-card-title">
                <h2>知识库</h2>
                <p class="kp-card-sub">勾选允许专家使用；点一行看文档</p>
              </div>
            </div>
            <p v-if="kbLoading" class="kp-kb-state">正在读取知识库列表…</p>
            <div v-else-if="kbError" class="kp-kb-error" role="alert">
              <span>{{ kbError }}</span>
              <button type="button" class="kp-btn kp-kb-retry" @click="loadKbs()">重试</button>
            </div>
            <p v-else-if="!kbs.length" class="kp-kb-empty">
              还没有知识库。请先到 WeKnora 建库，或检查工作空间是否正确。
            </p>
            <ul v-else class="kp-kb-list">
              <li
                v-for="kb in kbs"
                :key="kb.id"
                class="kp-kb-row"
                :class="{ on: kb.id === currentKbId }"
                @click="selectKb(kb.id)"
              >
                <input
                  type="checkbox"
                  class="kp-kb-check"
                  :checked="form.allowedKbIds.includes(kb.id)"
                  :aria-label="`允许专家使用 ${kb.name}`"
                  @click.stop
                  @change="onToggleKb(kb.id, ($event.target as HTMLInputElement).checked)"
                />
                <span class="kp-kb-name" :title="kb.name">{{ kb.name }}</span>
                <span class="kp-kb-count">{{ kb.documentCount === null ? '—' : `${kb.documentCount} 份文档` }}</span>
              </li>
            </ul>
            <div v-if="dirty.allowedDirty" class="kp-kb-dirty">
              <span>允许范围有未保存修改</span>
              <button type="button" class="kp-btn kp-btn-primary kp-save-allowed" :disabled="saving" @click="onSave()">
                {{ saving ? '保存中…' : '保存' }}
              </button>
            </div>
          </section>

          <section class="kp-card kp-doc-card" aria-label="文档">
            <div class="kp-doc-head">
              <div class="kp-doc-title">
                <h2>文档 · {{ currentKbName || '未选择知识库' }}</h2>
                <span class="kp-card-sub">
                  {{ currentKb ? `当前库 ${docsCountLabel} · 上传会进入这个库` : '请先在左侧选择一个知识库' }}
                </span>
                <span v-if="currentKb && !docsLoading && !docsError" class="kp-card-sub kp-doc-origin-sub">
                  {{ docOriginSubtitle }}
                </span>
              </div>
              <button
                type="button"
                class="kp-btn kp-btn-primary kp-upload-btn"
                :disabled="uploading || !currentKb"
                @click="pickFile"
              >
                <IconSpan name="arrow-up" :size="14" />
                {{ currentKb ? `上传到「${currentKb.name}」` : '上传文档' }}
              </button>
              <input
                ref="fileInputRef"
                class="kp-file-input"
                type="file"
                :accept="KB_ACCEPT_ATTR"
                hidden
                @change="onFilePicked"
              />
            </div>

            <div
              v-if="docExternalNotice"
              class="kp-statusbar kp-statusbar--warning kp-doc-external-notice"
              role="status"
            >
              <IconSpan name="warn" :size="15" />
              <span class="kp-status-text">{{ docExternalNotice }}</span>
            </div>

            <div
              v-if="currentKb"
              class="kp-drop"
              :class="{ over: dragOver }"
              @dragover.prevent="dragOver = true"
              @dragleave.prevent="dragOver = false"
              @drop.prevent="onDrop"
            >
              <IconSpan name="arrow-up" :size="16" />
              <b>把 PDF / Word / Markdown 拖到这里</b>
              <span>上传到「{{ currentKb.name }}」 · 上传后自动解析、切块并建立索引；单个文件 ≤ 50 MB</span>
            </div>
            <p v-else class="kp-doc-state">还没有可用的知识库。请先到 WeKnora 建库，或检查工作空间是否正确。</p>

            <p v-if="docsLoading" class="kp-doc-state">正在读取文档列表…</p>
            <div v-else-if="docsError" class="kp-doc-error" role="alert">
              <span>{{ docsError }}</span>
              <button type="button" class="kp-btn kp-docs-retry" @click="loadDocuments(currentKbId)">重试</button>
            </div>
            <p v-else-if="!docRows.length" class="kp-doc-state">
              还没有文档。{{ currentKb ? '点「上传到…」或把文件拖到上面的区域。' : '' }}
            </p>
            <table v-else class="kp-doc-table">
              <thead>
                <tr>
                  <th>文件名</th>
                  <th>状态</th>
                  <th>操作</th>
                </tr>
              </thead>
              <tbody>
                <template v-for="row in docRows" :key="row.key">
                  <tr class="kp-doc-row">
                    <td class="kp-doc-name" :title="row.fileName">
                      <div class="kp-doc-name-wrap">
                        <span class="kp-doc-name-text">{{ row.fileName }}</span>
                        <span v-if="row.origin === 'EXTERNAL'" class="kp-doc-origin">外部上传</span>
                      </div>
                    </td>
                    <td>
                      <span class="kp-doc-badge" :class="`kp-doc-badge--${row.tone}`">{{ row.statusText }}</span>
                    </td>
                    <td class="kp-doc-ops">
                      <template v-if="row.origin !== 'EXTERNAL' && !row.local">
                        <button
                          v-if="row.status === 'FAILED' && row.retryable"
                          type="button"
                          class="kp-doc-retry"
                          :disabled="isDocBusy(row)"
                          @click="onRetry(row)"
                        >
                          重试
                        </button>
                        <button
                          type="button"
                          class="kp-doc-del"
                          :disabled="isDocBusy(row)"
                          @click="onDelete(row)"
                        >
                          删除
                        </button>
                      </template>
                      <span v-else :title="row.opsTitle ?? undefined">—</span>
                    </td>
                  </tr>
                  <tr v-if="row.status === 'FAILED'" class="kp-doc-reason-row">
                    <td colspan="3" class="kp-doc-reason">{{ failedDocReason(row) }}</td>
                  </tr>
                </template>
              </tbody>
            </table>
          </section>
        </div>

        <!-- 检索与引用区（仅管理端已配置知识库时展示；成员不请求不渲染） -->
        <KbCallLogSection v-if="canWrite && conn && !creating" :scope-epoch="scopeEpoch" />

        <!-- 连接设置折叠条 / 展开表单 -->
        <div
          v-if="conn && !creating && !connExpanded"
          class="kp-fold"
          role="button"
          tabindex="0"
          @click="connExpanded = true"
          @keydown.enter.prevent="connExpanded = true"
        >
          <span class="kp-fold-icon"><IconSpan name="settings" :size="15" /></span>
          <div class="kp-fold-text">
            <b>连接设置</b>
            <span>{{ foldedConnectionSummary }}</span>
          </div>
          <span class="kp-fold-action">展开修改</span>
        </div>

        <section v-if="showConnectionForm" class="kp-card kp-conn-card" aria-label="连接设置">
          <div class="kp-card-head">
            <div class="kp-card-title">
              <h2>连接设置</h2>
              <p class="kp-card-sub">{{ conn?.providerDisplayName || providerName }} · HTTP API</p>
            </div>
            <button v-if="conn && !creating" type="button" class="kp-btn kp-fold-close" @click="connExpanded = false">
              收起
            </button>
          </div>

          <div class="kp-prov-row">
            <span class="kp-prov-label"><IconSpan name="book" :size="14" /> 知识库类型</span>
            <b>{{ providerName }}</b>
            <button type="button" class="kp-link-btn kp-provider-toggle" @click="showProviderPicker = !showProviderPicker">
              切换
            </button>
          </div>
          <div v-if="showProviderPicker" class="kp-field kp-provider-field">
            <select
              id="kp-provider"
              class="kp-select"
              :value="providerType"
              :disabled="!canWrite"
              @change="onProviderChange"
            >
              <option v-for="p in providers" :key="p.type" :value="p.type" :disabled="!p.available">
                {{ p.available ? p.displayName : `${p.displayName}（即将支持）` }}
              </option>
            </select>
            <p class="kp-hint">{{ switchHint }}</p>
          </div>

          <div class="kp-fields">
            <div class="kp-field">
              <label class="kp-label" for="kp-base">服务地址</label>
              <input
                id="kp-base"
                ref="baseInputRef"
                v-model="form.baseUrl"
                class="kp-input kp-input-base"
                type="text"
                :disabled="!canWrite"
                placeholder="https://kb.example.com"
              />
            </div>
            <div class="kp-field">
              <label class="kp-label" for="kp-key">API Key</label>
              <div class="kp-key-wrap">
                <input
                  id="kp-key"
                  ref="keyInputRef"
                  v-model="keyModel"
                  class="kp-input kp-input-key"
                  :type="showKey ? 'text' : 'password'"
                  :disabled="!canWrite"
                  :placeholder="keyPlaceholder"
                  autocomplete="off"
                />
                <button
                  v-if="canWrite"
                  type="button"
                  class="kp-key-eye"
                  :aria-label="showKey ? '隐藏密钥' : '显示密钥'"
                  @click="showKey = !showKey"
                >
                  <IconSpan name="eye" :size="15" />
                </button>
              </div>
              <p class="kp-helper">
                {{ hasSavedKey ? `已保存：${savedMask}；留空表示不改密钥` : '保存后只回显掩码' }}
              </p>
            </div>
          </div>

          <button type="button" class="kp-adv-toggle" @click="showAdvanced = !showAdvanced">
            <IconSpan name="settings" :size="14" />
            <span class="kp-adv-text">
              <b>高级设置</b> · 连接名称「{{ form.displayName || '未填写' }}」 · 工作空间：{{ form.workspaceRef || '未填写（可选）' }}
            </span>
            <IconSpan :name="showAdvanced ? 'chevron-up' : 'chevron-down'" :size="14" />
          </button>

          <div v-if="showAdvanced" class="kp-fields kp-adv-fields">
            <div class="kp-field">
              <label class="kp-label" for="kp-name">连接名称</label>
              <input
                id="kp-name"
                ref="nameInputRef"
                v-model="form.displayName"
                class="kp-input kp-input-name"
                type="text"
                :disabled="!canWrite"
                placeholder="例如：公司制度库"
              />
            </div>
            <div class="kp-field">
              <label class="kp-label" for="kp-ws">工作空间（可选）</label>
              <input
                id="kp-ws"
                v-model="form.workspaceRef"
                class="kp-input kp-input-ws"
                type="text"
                :disabled="!canWrite"
                placeholder="例如：ws-demo-01"
              />
            </div>
          </div>

          <p v-if="conn && docs.length > 0" class="kp-helper kp-conn-warn">
            当前连接下已有文档时，修改服务地址或工作空间会被后端拦截；如需修改请先删除该连接下的文档。
          </p>

          <div class="kp-actions">
            <span class="kp-note">保存前先测试；密钥保存后只回显掩码</span>
            <button type="button" class="kp-btn kp-cancel" :disabled="testing || saving" @click="cancelConnectionForm">
              取消
            </button>
            <button type="button" class="kp-btn kp-btn-test" :disabled="testing || saving" @click="runTest(false)">
              {{ testing ? '测试中…' : '测试连接' }}
            </button>
            <button type="button" class="kp-btn kp-btn-primary kp-save" :disabled="testing || saving" @click="onSave()">
              {{ saving ? '保存中…' : '保存' }}
            </button>
          </div>
        </section>
      </template>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 知识库设置分节（二期之二 WP4A；2026-12-23 按知识库重构板 Q1-1..Q6-1 重构）。
 *
 * - 主区：知识库工作台（左侧库列表 + 当前库文档），连接设置收成底部折叠条；
 * - 勾选 = 允许专家使用（不切换当前库），点一行 = 切换当前库；上传目标显式写在按钮和拖拽区；
 * - 连接表单只露服务地址 + API Key，连接名称 / 工作空间进「高级设置」；
 * - 单状态条：改连接输入即失效旧测试结果，测试通过后保存带短期凭据保持「连接正常」，未重测保存二次确认；
 * - 未配置只给 2 步说明 + 配置连接；成员只看只读摘要与文档只读表。
 * 写权限由设置壳按 `smartdock:assistant:config` 算好通过 canManage 传入；本组件不手写权限逻辑。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import KbCallLogSection from './KbCallLogSection.vue';
import {
  deleteKbDocument,
  getKbConnection,
  isPrivateNetworkConfirmRequired,
  kbErrorMessage,
  kbUploadErrorMessage,
  listKbDocuments,
  listKbKnowledgeBases,
  listKbProviders,
  retryKbDocument,
  saveKbConnection,
  testKbConnection,
  uploadKbDocument,
  type KbConnectionInput,
  type KbConnectionVo,
  type KbDocumentListVo,
  type KbDocumentStatus,
  type KbDocumentVo,
  type KbKnowledgeBaseVo,
  type KbProviderVo,
  type KbTestResultVo
} from '@/api/smartdock/assistant/knowledge';
import {
  connectionBadge,
  connectionBannerView,
  connectionDirtyState,
  connectionFingerprint,
  connectionFormError,
  docOrigin,
  documentOriginSubtitle,
  documentStatusText,
  documentStatusTone,
  externalUnavailableNotice,
  failedDocReason,
  formatTestTime,
  hasAnyDirty,
  kbNamesFromList,
  KB_ACCEPT_ATTR,
  KB_DOCUMENT_POLL_INTERVAL_MS,
  KB_EXTERNAL_DOC_HINT,
  KB_PROVIDER_FALLBACK,
  memberKbSummary,
  mergeKbProviders,
  mergeUploadedDocument,
  normalizeDocumentListResult,
  providerSwitchHint,
  resolveConnectionUiStatus,
  resolveCurrentKbId,
  saveNeedsConfirm,
  shouldPollDocuments,
  toggleKbId,
  uploadTargetKbId,
  validateKbFile,
  type KbConnectionUiStatus
} from './knowledgeView';

defineOptions({ name: 'KnowledgePanel' });

const props = withDefaults(
  defineProps<{
    scope?: string;
    scopeEpoch?: number;
    canManage?: boolean;
  }>(),
  { scope: 'personal', scopeEpoch: 0, canManage: false }
);

const canWrite = computed(() => props.canManage === true);

/* ---------- 状态 ---------- */
const loading = ref(true);
const loadError = ref('');
const providers = ref<KbProviderVo[]>(mergeKbProviders(null));
const conn = ref<KbConnectionVo | null>(null);
const creating = ref(false);
const connExpanded = ref(false);
const showProviderPicker = ref(false);
const showAdvanced = ref(false);
const providerType = ref('WEKNORA');
const form = reactive({
  provider: 'WEKNORA',
  displayName: '',
  baseUrl: '',
  workspaceRef: '',
  apiKey: '',
  allowPrivateNetwork: false,
  allowedKbIds: [] as string[]
});
const showKey = ref(false);
const testing = ref(false);
const saving = ref(false);
const testResult = ref<KbTestResultVo | null>(null);
const testedFingerprint = ref<string | null>(null);
const localTestAt = ref<string | null>(null);
const saveError = ref('');
const testStale = ref(false);
let applyingForm = false;
let testRunSeq = 0;

// 保存失败后用户只要改了连接输入，旧失败提示就不该继续占着单状态条
watch(
  [
    () => form.provider,
    () => form.displayName,
    () => form.baseUrl,
    () => form.workspaceRef,
    () => form.apiKey,
    () => form.allowPrivateNetwork
  ],
  () => {
    if (saveError.value) saveError.value = '';
  }
);

const kbs = ref<KbKnowledgeBaseVo[]>([]);
const kbLoading = ref(false);
const kbError = ref('');
const kbLoaded = ref(false);
const currentKbId = ref('');

const docs = ref<KbDocumentVo[]>([]);
const docsExternalUnavailable = ref(false);
const docsExternalMessage = ref<string | null>(null);
const docsCounts = ref<Record<string, number | null>>({});
const docsLoading = ref(false);
const docsError = ref('');
const busyDocIds = ref<string[]>([]);
const sessionEpoch = ref(0);
let saveSeq = 0;
let docRevision = 0;
const pendingDocFailures = new Map<string, string[]>();

interface LocalUpload {
  key: string;
  kbId: string;
  session: number;
  fileName: string;
  progress: number;
}
const uploads = ref<LocalUpload[]>([]);
let uploadSeq = 0;
const dragOver = ref(false);
const fileInputRef = ref<HTMLInputElement | null>(null);
const keyInputRef = ref<HTMLInputElement | null>(null);
const nameInputRef = ref<HTMLInputElement | null>(null);
const baseInputRef = ref<HTMLInputElement | null>(null);

/* ---------- 派生状态 ---------- */
const savedMask = computed(() => (creating.value ? '' : conn.value?.credentialMask ?? ''));
const hasSavedKey = computed(() => savedMask.value.trim() !== '');
const keyPlaceholder = computed(() => (hasSavedKey.value ? '留空表示不改密钥' : '输入 API Key'));
const keyModel = computed({
  get: () => form.apiKey,
  set: (v: string) => {
    form.apiKey = v;
  }
});

const providerName = computed(
  () => providers.value.find((p) => p.type === providerType.value)?.displayName || 'WeKnora'
);
const switchHint = computed(() => providerSwitchHint(providers.value));

const dirty = computed(() => connectionDirtyState(conn.value, form, form.allowedKbIds));
const currentFingerprint = computed(() => connectionFingerprint(form));
const hasUnsaved = computed(() => hasAnyDirty(dirty.value));
const effectiveDirty = computed(() => ({
  formDirty: dirty.value.formDirty,
  testInvalidated: dirty.value.testInvalidated || testStale.value,
  allowedDirty: dirty.value.allowedDirty
}));

function clearTestResult(): void {
  testResult.value = null;
  testedFingerprint.value = null;
  localTestAt.value = null;
}

function invalidateTestResult(): void {
  clearTestResult();
  testStale.value = true;
  saveError.value = '';
}

function resetTestAttempt(): void {
  testRunSeq += 1;
  testing.value = false;
  clearTestResult();
  testStale.value = false;
  saveError.value = '';
}

// 连接参数一改就作废旧测试结果；连接名称不在指纹里，改名不作废
watch(
  currentFingerprint,
  () => {
    if (applyingForm) return;
    invalidateTestResult();
  },
  { flush: 'sync' }
);

const uiStatus = computed<KbConnectionUiStatus>(() =>
  resolveConnectionUiStatus({
    conn: conn.value,
    creating: creating.value,
    testing: testing.value,
    saveError: saveError.value,
    testResult: testResult.value,
    testedFingerprint: testedFingerprint.value,
    currentFingerprint: currentFingerprint.value,
    dirty: effectiveDirty.value,
    testStale: testStale.value
  })
);
const statusBanner = computed(() =>
  connectionBannerView({
    status: uiStatus.value,
    dirty: effectiveDirty.value,
    creating: creating.value,
    providerName: conn.value?.providerDisplayName || providerName.value,
    testResult: testResult.value,
    lastTestMessage: conn.value?.lastTestMessage ?? null,
    lastTestAt: localTestAt.value ?? conn.value?.lastTestAt ?? null,
    allowedCount: dirty.value.allowedDirty ? conn.value?.allowedKbIds.length ?? 0 : form.allowedKbIds.length,
    saveError: saveError.value
  })
);
const statusClickable = computed(
  () =>
    canWrite.value &&
    !!conn.value &&
    !creating.value &&
    (uiStatus.value === 'failed' || uiStatus.value === 'unauthorized')
);
const showConnectionForm = computed(() => canWrite.value && (creating.value || connExpanded.value));
const foldedConnectionSummary = computed(() => {
  if (!conn.value) return '';
  const badgeText = connectionBadge(uiStatus.value).text;
  const time = effectiveDirty.value.testInvalidated ? '' : formatTestTime(localTestAt.value ?? conn.value.lastTestAt);
  const parts = [conn.value.providerDisplayName || providerName.value, 'HTTP API', badgeText];
  if (time) parts.push(`最后检查 ${time}`);
  return parts.join(' · ');
});

const currentKb = computed(() => kbs.value.find((k) => k.id === currentKbId.value) ?? null);
const currentKbName = computed(() => currentKb.value?.name || '');
const docsCountLabel = computed(() => `${docs.value.length} 份文档`);
const docOriginSubtitle = computed(() => documentOriginSubtitle(docs.value));
const docExternalNotice = computed(() => externalUnavailableNotice(docsExternalUnavailable.value, docsExternalMessage.value));
const memberSummary = computed(() => memberKbSummary(conn.value, docsCounts.value));
const memberDocSummary = computed(() => {
  if (!conn.value || !conn.value.allowedKbIds.length) return '—';
  const s = memberSummary.value;
  return s.total !== null ? `${s.total} 份（${s.detail}）` : s.detail || '—';
});

// 同页始终一次只上传一份，切库只隐藏进度，不提前释放上传按钮。
const uploading = computed(() => uploads.value.length > 0);

interface DocRow {
  key: string;
  id: string | number | null;
  fileName: string;
  status: KbDocumentStatus;
  statusText: string;
  tone: 'info' | 'success' | 'danger';
  errorMessage: string | null;
  externalDocId: string | null;
  retryable: boolean;
  /** 客户端上传中的占位行（不是服务端文档） */
  local: boolean;
  origin: 'LOCAL' | 'EXTERNAL';
  /** 操作列 `—` 的悬停提示：外部上传行给只读管理提示，其余无 */
  opsTitle: string | null;
}

const docRows = computed<DocRow[]>(() => {
  const local: DocRow[] = uploads.value
    .filter((u) => u.session === sessionEpoch.value && u.kbId === currentKbId.value)
    .map((u) => ({
      key: `u-${u.key}`,
      id: u.key,
      fileName: u.fileName,
      status: 'UPLOADING',
      statusText: `上传中 ${u.progress}%`,
      tone: 'info',
      errorMessage: null,
      externalDocId: null,
      retryable: false,
      local: true,
      origin: 'LOCAL',
      opsTitle: null
    }));
  const remote: DocRow[] = docs.value.map((d, index) => {
    const origin = docOrigin(d.origin);
    const id = d.id ?? null;
    const hasId = id !== null && String(id).trim() !== '';
    return {
      key: hasId ? `d-${String(id)}` : `x-${String(d.externalDocId ?? d.fileName ?? '').trim()}#${index}`,
      id,
      fileName: d.fileName,
      status: d.uploadStatus,
      statusText: documentStatusText(d.uploadStatus),
      tone: documentStatusTone(d.uploadStatus),
      errorMessage: d.errorMessage,
      externalDocId: d.externalDocId,
      retryable: origin !== 'EXTERNAL' && !!String(d.externalDocId ?? '').trim(),
      local: false,
      origin,
      opsTitle: origin === 'EXTERNAL' ? KB_EXTERNAL_DOC_HINT : null
    };
  });
  return [...local, ...remote];
});

/* ---------- 轮询：只在解析中 / 上传中运行，隐藏与卸载即停 ---------- */
let pollTimer: ReturnType<typeof setTimeout> | null = null;
let disposed = false;
let reloadSeq = 0;
let kbSeq = 0;
let docSeq = 0;

function stopPoll(): void {
  if (pollTimer !== null) {
    clearTimeout(pollTimer);
    pollTimer = null;
  }
}

function schedulePoll(): void {
  stopPoll();
  if (disposed || !shouldPollDocuments(docs.value)) return;
  pollTimer = setTimeout(() => {
    pollTimer = null;
    if (disposed) return;
    if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return;
    void refreshDocs();
  }, KB_DOCUMENT_POLL_INTERVAL_MS);
}

function onVisibilityChange(): void {
  if (disposed || typeof document === 'undefined') return;
  if (document.visibilityState === 'hidden') {
    stopPoll();
    return;
  }
  if (conn.value && currentKbId.value && shouldPollDocuments(docs.value)) void refreshDocs();
}

function onBeforeUnload(e: BeforeUnloadEvent): void {
  if (!hasUnsaved.value) return;
  e.preventDefault();
  e.returnValue = '';
}

/** 成员只读视角没有列库权限：直接用连接里保存的 allowedKbIds / kbNames 展示（文档数未知用 —） */
function kbsFromConnection(c: KbConnectionVo | null, counts: Record<string, number | null> = {}): KbKnowledgeBaseVo[] {
  if (!c) return [];
  return c.allowedKbIds.map((id) => ({
    id,
    name: c.kbNames?.[id] || id,
    documentCount: typeof counts[id] === 'number' ? counts[id] : null
  }));
}

/* ---------- 读取 ---------- */
function firstAvailableType(): string {
  return providers.value.find((p) => p.available)?.type || 'WEKNORA';
}

function nowStamp(): string {
  const d = new Date();
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}`;
}

function resetSessionAsyncState(): void {
  sessionEpoch.value++;
  saveSeq++;
  saving.value = false;
  uploads.value = [];
  pendingDocFailures.clear();
  busyDocIds.value = [];
  resetTestAttempt();
}

function isSessionCurrent(session: number): boolean {
  return !disposed && session === sessionEpoch.value && canWrite.value;
}

function docBusyKey(kbId: string, id: string): string {
  return `${kbId}:${id}`;
}

function isDocBusy(row: DocRow): boolean {
  if (row.id === null || row.id === undefined) return false;
  return busyDocIds.value.includes(docBusyKey(currentKbId.value, String(row.id)));
}

function reportDocFailure(kbId: string, message: string): void {
  if (currentKbId.value === kbId) ElMessage.error(message);
  else pendingDocFailures.set(kbId, [...(pendingDocFailures.get(kbId) ?? []), message]);
}

/** 文档列表结果落到面板状态：新响应 / 旧数组都先过纯函数归一（不因旧响应缺字段崩） */
function applyDocsResult(result: KbDocumentListVo): void {
  const list = normalizeDocumentListResult(result);
  docs.value = list.items;
  docsExternalUnavailable.value = list.externalUnavailable;
  docsExternalMessage.value = list.externalMessage;
}

function resetDocsState(): void {
  docs.value = [];
  docsExternalUnavailable.value = false;
  docsExternalMessage.value = null;
}

function applyConnToForm(c: KbConnectionVo | null, keepTest = false): void {
  applyingForm = true;
  try {
    form.displayName = c?.displayName ?? '';
    form.baseUrl = c?.baseUrl ?? '';
    form.workspaceRef = c?.workspaceRef ?? '';
    form.apiKey = '';
    form.allowPrivateNetwork = c?.allowPrivateNetwork === true;
    form.allowedKbIds = c ? [...c.allowedKbIds] : [];
    form.provider = c?.provider || firstAvailableType();
    providerType.value = form.provider;
  } finally {
    applyingForm = false;
  }
  showKey.value = false;
  if (!keepTest) {
    resetTestAttempt();
  } else {
    testStale.value = false;
  }
}

async function reload(): Promise<void> {
  const seq = ++reloadSeq;
  loading.value = true;
  loadError.value = '';
  stopPoll();
  resetSessionAsyncState();
  try {
    const [providerList, connection] = await Promise.all([
      listKbProviders().catch(() => [] as KbProviderVo[]),
      getKbConnection()
    ]);
    if (disposed || seq !== reloadSeq) return;
    providers.value = mergeKbProviders(providerList);
    conn.value = connection;
    creating.value = false;
    connExpanded.value = false;
    showProviderPicker.value = false;
    showAdvanced.value = false;
    applyConnToForm(connection);
    currentKbId.value = '';
    kbs.value = [];
    resetDocsState();
    docsCounts.value = {};
    kbError.value = '';
    kbLoaded.value = false;
    kbLoading.value = false;
    docsError.value = '';
    docsLoading.value = false;
    if (connection) {
      if (canWrite.value) {
        await loadKbs();
      } else {
        await loadMemberData();
      }
    }
  } catch (e) {
    if (disposed || seq !== reloadSeq) return;
    loadError.value = kbErrorMessage(e, '知识库配置读取失败，请稍后重试');
  } finally {
    if (!disposed && seq === reloadSeq) loading.value = false;
  }
}

async function loadKbs(): Promise<void> {
  const c = conn.value;
  if (!c) return;
  if (!canWrite.value) {
    await loadMemberData();
    return;
  }
  const seq = ++kbSeq;
  kbLoading.value = true;
  kbError.value = '';
  try {
    const list = await listKbKnowledgeBases();
    if (disposed || seq !== kbSeq || conn.value !== c) return;
    kbs.value = list;
    kbLoaded.value = true;
    syncCurrentKb(true);
  } catch (e) {
    if (disposed || seq !== kbSeq || conn.value !== c) return;
    kbLoaded.value = false;
    kbError.value = kbErrorMessage(e, '知识库列表读取失败，请稍后重试');
    // 外库整体不可用时左栏保留错误与重试；右栏仍按连接里已保存的允许库拉文档，
    // 由文档接口返回 externalUnavailable + 本地台账，避免本地文档被一起藏掉。
    const fallback = kbsFromConnection(c);
    kbs.value = fallback;
    const next = resolveCurrentKbId(fallback, currentKbId.value, form.allowedKbIds);
    currentKbId.value = next;
    resetDocsState();
    docsError.value = '';
    if (next) void loadDocuments(next);
  } finally {
    if (!disposed && seq === kbSeq && conn.value === c) kbLoading.value = false;
  }
}

function syncCurrentKb(forceLoad: boolean): void {
  const next = resolveCurrentKbId(kbs.value, currentKbId.value, form.allowedKbIds);
  const changed = next !== currentKbId.value;
  currentKbId.value = next;
  if (!next) {
    stopPoll();
    resetDocsState();
    docsError.value = '';
    docsLoading.value = false;
    return;
  }
  if (changed) showPendingDocFailures(next);
  if (changed || forceLoad) void loadDocuments(next);
}

async function loadDocuments(kbId?: string): Promise<void> {
  const c = conn.value;
  const id = String(kbId ?? currentKbId.value ?? '').trim();
  if (!c || !id) {
    resetDocsState();
    docsLoading.value = false;
    docsError.value = '';
    return;
  }
  const seq = ++docSeq;
  const revision = docRevision;
  docsLoading.value = true;
  docsError.value = '';
  stopPoll();
  try {
    const list = await listKbDocuments(id);
    if (disposed || seq !== docSeq || conn.value !== c || currentKbId.value !== id) return;
    // 切回本库后，较早的读取可能漏掉刚完成的上传或重试。
    if (revision !== docRevision) return void loadDocuments(id);
    applyDocsResult(list);
    schedulePoll();
  } catch (e) {
    if (disposed || seq !== docSeq || conn.value !== c || currentKbId.value !== id) return;
    if (revision !== docRevision) return void loadDocuments(id);
    docsExternalUnavailable.value = false;
    docsExternalMessage.value = null;
    docsError.value = kbErrorMessage(e, '文档列表读取失败，请稍后重试');
  } finally {
    if (!disposed && seq === docSeq && conn.value === c) docsLoading.value = false;
  }
}

async function loadMemberData(): Promise<void> {
  const c = conn.value;
  if (!c) return;
  const ids = [...c.allowedKbIds];
  if (!ids.length) {
    kbs.value = [];
    resetDocsState();
    docsCounts.value = {};
    docsLoading.value = false;
    docsError.value = '';
    return;
  }
  const seq = ++docSeq;
  docsLoading.value = true;
  docsError.value = '';
  stopPoll();
  try {
    const results = await Promise.all(
      ids.map(async (id) => ({ id, list: normalizeDocumentListResult(await listKbDocuments(id)) }))
    );
    if (disposed || seq !== docSeq || conn.value !== c) return;
    const counts: Record<string, number | null> = {};
    for (const r of results) counts[r.id] = r.list.items.length;
    docsCounts.value = counts;
    kbs.value = kbsFromConnection(c, counts);
    const next = resolveCurrentKbId(kbs.value, currentKbId.value, ids);
    currentKbId.value = next;
    const hit = results.find((r) => r.id === next);
    if (hit) {
      applyDocsResult(hit.list);
    } else {
      resetDocsState();
    }
    schedulePoll();
  } catch (e) {
    if (disposed || seq !== docSeq || conn.value !== c) return;
    docsExternalUnavailable.value = false;
    docsExternalMessage.value = null;
    docsError.value = kbErrorMessage(e, '文档列表读取失败，请稍后重试');
    kbs.value = kbsFromConnection(c, docsCounts.value);
  } finally {
    if (!disposed && seq === docSeq && conn.value === c) docsLoading.value = false;
  }
}

async function refreshDocs(): Promise<void> {
  const c = conn.value;
  const id = currentKbId.value;
  if (!c || !id) return;
  if (docsLoading.value) return;
  const seq = ++docSeq;
  const revision = docRevision;
  try {
    const list = await listKbDocuments(id);
    if (disposed || seq !== docSeq || conn.value !== c || currentKbId.value !== id) return;
    if (revision !== docRevision) return void refreshDocs();
    applyDocsResult(list);
    if (!canWrite.value) docsCounts.value = { ...docsCounts.value, [id]: docs.value.length };
    // 外部服务恢复后顺带把左栏 503 旧错误刷掉（避免右栏已恢复、左栏仍报错同屏矛盾）
    if (kbError.value) void loadKbs();
    schedulePoll();
  } catch {
    if (disposed || seq !== docSeq || conn.value !== c || currentKbId.value !== id) return;
    if (revision !== docRevision) return;
    // 静默刷新失败就停表，不反复打扰；下次进入或手动重试会重新拉取
    stopPoll();
  }
}

/* ---------- 连接表单动作 ---------- */
function enterForm(): void {
  if (!canWrite.value) return;
  creating.value = true;
  connExpanded.value = true;
  applyConnToForm(null);
  showProviderPicker.value = false;
  showAdvanced.value = false;
  void nextTick(() => baseInputRef.value?.focus());
}

function cancelConnectionForm(): void {
  const wasCreating = creating.value;
  creating.value = false;
  connExpanded.value = false;
  saveError.value = '';
  applyConnToForm(wasCreating ? null : conn.value);
}

function onProviderChange(e: Event): void {
  const el = e.target as HTMLSelectElement;
  const next = el.value;
  const hit = providers.value.find((p) => p.type === next);
  if (!canWrite.value || !hit || !hit.available) {
    el.value = providerType.value;
    return;
  }
  if (conn.value && next !== providerType.value) {
    ElMessageBox.confirm('切换知识库类型会新建另一条连接配置；当前连接下的文档不会被迁移。确认切换？', '切换知识库类型', {
      confirmButtonText: '确认切换',
      cancelButtonText: '取消',
      type: 'warning'
    })
      .then(() => {
        providerType.value = next;
        form.provider = next;
        showProviderPicker.value = false;
      })
      .catch(() => {
        el.value = providerType.value;
      });
    return;
  }
  providerType.value = next;
  form.provider = next;
}

function onToggleKb(id: string, checked: boolean): void {
  if (!canWrite.value) return;
  form.allowedKbIds = toggleKbId(form.allowedKbIds, id, checked);
  saveError.value = '';
}

function selectKb(id: string): void {
  if (!canWrite.value || id === currentKbId.value) return;
  currentKbId.value = id;
  resetDocsState();
  docsError.value = '';
  showPendingDocFailures(id);
  void loadDocuments(id);
}

function showPendingDocFailures(id: string): void {
  for (const message of pendingDocFailures.get(id) ?? []) ElMessage.error(message);
  pendingDocFailures.delete(id);
}

function focusKey(): void {
  if (!canWrite.value) return;
  connExpanded.value = true;
  void nextTick(() => {
    const el = keyInputRef.value;
    if (!el) return;
    el.focus();
    try {
      el.select();
    } catch {
      /* 某些环境不支持 select，不影响聚焦 */
    }
  });
}

function onStatusBarClick(): void {
  if (statusClickable.value) connExpanded.value = true;
}

async function confirmPrivateNetwork(): Promise<boolean> {
  try {
    await ElMessageBox.confirm(
      '该服务地址位于内网或本机。确认后助手会按这个地址访问知识库，请确保这是你信任的服务。',
      '确认访问内网地址',
      { confirmButtonText: '确认访问', cancelButtonText: '取消', type: 'warning' }
    );
    return true;
  } catch {
    return false;
  }
}

function connectionInput(allowPrivateOverride: boolean, testTicket: string | null): KbConnectionInput {
  return {
    provider: providerType.value,
    displayName: form.displayName,
    baseUrl: form.baseUrl,
    workspaceRef: form.workspaceRef,
    apiKey: form.apiKey,
    allowPrivateNetwork: form.allowPrivateNetwork || allowPrivateOverride,
    allowedKbIds: [...form.allowedKbIds],
    // 列表读取失败时不发送空映射，否则后端会按空名称覆盖掉已保存的库名
    kbNames: kbLoaded.value ? kbNamesFromList(kbs.value) : undefined,
    testTicket: testTicket || undefined
  };
}

async function runTest(allowPrivateOverride: boolean): Promise<void> {
  if (testing.value || !canWrite.value) return;
  const invalid = connectionFormError(form, hasSavedKey.value);
  if (invalid) {
    ElMessage.error(invalid);
    return;
  }
  const requestId = ++testRunSeq;
  const session = sessionEpoch.value;
  const c = conn.value;
  const requestFp = connectionFingerprint(form);
  testing.value = true;
  clearTestResult();
  saveError.value = '';
  testStale.value = false;
  const stillCurrent = (): boolean => !disposed && requestId === testRunSeq && session === sessionEpoch.value && conn.value === c && canWrite.value;
  try {
    const res = await testKbConnection({
      provider: providerType.value,
      baseUrl: form.baseUrl,
      workspaceRef: form.workspaceRef,
      apiKey: form.apiKey,
      allowPrivateNetwork: form.allowPrivateNetwork || allowPrivateOverride
    });
    if (!stillCurrent()) return;
    if (testStale.value || connectionFingerprint(form) !== requestFp) return;
    testResult.value = res;
    testedFingerprint.value = requestFp;
    localTestAt.value = nowStamp();
  } catch (e) {
    if (!stillCurrent()) return;
    if (isPrivateNetworkConfirmRequired(e) && !allowPrivateOverride) {
      if (testStale.value || connectionFingerprint(form) !== requestFp) return;
      testing.value = false;
      const ok = await confirmPrivateNetwork();
      if (!stillCurrent()) return;
      if (!ok) return;
      if (testStale.value || connectionFingerprint(form) !== requestFp) return;
      form.allowPrivateNetwork = true;
      await runTest(true);
      return;
    }
    if (testStale.value || connectionFingerprint(form) !== requestFp) return;
    testResult.value = {
      status: 'FAILED',
      message: kbErrorMessage(e, '测试连接失败，请稍后重试'),
      durationMs: null
    };
    testedFingerprint.value = requestFp;
    localTestAt.value = nowStamp();
  } finally {
    if (requestId === testRunSeq) testing.value = false;
  }
}

async function onSave(allowPrivateOverride = false): Promise<void> {
  if (saving.value || testing.value || !canWrite.value) return;
  const invalid = connectionFormError(form, hasSavedKey.value);
  if (invalid) {
    ElMessage.error(invalid);
    return;
  }
  const fp = connectionFingerprint(form);
  const seq = ++saveSeq;
  const session = sessionEpoch.value;
  const current = () => seq === saveSeq && isSessionCurrent(session);
  const changed = dirty.value.testInvalidated;
  if (!allowPrivateOverride && (testStale.value || saveNeedsConfirm(conn.value, form, testResult.value, testedFingerprint.value, fp))) {
    try {
      await ElMessageBox.confirm(
        '这次修改还没有测试通过，保存后状态会显示「未测试」。建议先点「测试连接」，测试通过再保存。',
        '还没测试通过，仍要保存吗？',
        { confirmButtonText: '仍然保存', cancelButtonText: '取消', type: 'warning' }
      );
    } catch {
      return;
    }
  }
  if (!current() || fp !== currentFingerprint.value) return;
  saving.value = true;
  saveError.value = '';
  const wasFormOpen = creating.value || connExpanded.value;
  const ticket =
    testResult.value?.status === 'CONNECTED' && testedFingerprint.value === fp
      ? testResult.value.testTicket ?? null
      : null;
  try {
    const input = connectionInput(allowPrivateOverride, ticket);
    let saved = await saveKbConnection(input);
    if (!current()) return;
    if (!saved) saved = await getKbConnection();
    if (!current()) return;
    if (!saved) throw new Error('保存后读取连接失败');
    const wasTestedConnected = testResult.value?.status === 'CONNECTED' && testedFingerprint.value === fp;
    // 换凭据需要重测，但同一连接、同一工作空间的文档操作仍归原库。
    const previous = conn.value;
    if (
      !previous ||
      saved.id !== previous.id ||
      saved.provider !== previous.provider ||
      saved.baseUrl !== previous.baseUrl ||
      saved.workspaceRef !== previous.workspaceRef
    ) {
      sessionEpoch.value++;
      pendingDocFailures.clear();
      busyDocIds.value = [];
    }
    const keepInvalidated = testStale.value && !changed;
    conn.value = saved;
    creating.value = false;
    connExpanded.value = wasFormOpen;
    if (fp === currentFingerprint.value) {
      applyConnToForm(saved, true);
      testStale.value = keepInvalidated;
    } else {
      // 旧保存只更新已保存的连接，不覆盖等待期间新输入的参数。
      if (form.apiKey === input.apiKey) form.apiKey = '';
      invalidateTestResult();
    }
    if (saved.lastTestStatus === 'CONNECTED' && wasTestedConnected) {
      testedFingerprint.value = connectionFingerprint(form);
    } else {
      testResult.value = null;
      testedFingerprint.value = null;
      localTestAt.value = null;
    }
    saveError.value = '';
    ElMessage.success('已保存');
    await loadKbs();
  } catch (e) {
    if (!current()) return;
    if (isPrivateNetworkConfirmRequired(e) && !allowPrivateOverride) {
      saving.value = false;
      const ok = await confirmPrivateNetwork();
      if (ok && current() && fp === currentFingerprint.value) {
        form.allowPrivateNetwork = true;
        await onSave(true);
      }
      return;
    }
    const msg = kbErrorMessage(e, '保存失败，请稍后重试');
    saveError.value = msg;
    ElMessage.error(msg);
  } finally {
    if (seq === saveSeq) saving.value = false;
  }
}

/* ---------- 文档上传 / 重试 / 删除 ---------- */
function pickFile(): void {
  if (!canWrite.value || uploading.value || !currentKb.value) return;
  fileInputRef.value?.click();
}

async function handleFile(file: File): Promise<void> {
  if (!canWrite.value || uploading.value) return;
  const invalid = validateKbFile(file);
  if (invalid) {
    ElMessage.error(invalid);
    return;
  }
  const kbId = uploadTargetKbId(currentKbId.value, kbs.value);
  if (!kbId) {
    ElMessage.error('请先选择一个知识库再上传文档');
    return;
  }
  const session = sessionEpoch.value;
  const local: LocalUpload = { key: String(++uploadSeq), kbId, session, fileName: file.name, progress: 0 };
  uploads.value = [...uploads.value, local];
  const removeLocal = () => {
    uploads.value = uploads.value.filter((u) => u.key !== local.key);
  };
  try {
    const doc = await uploadKbDocument(kbId, file, (percent) => {
      const hit = uploads.value.find((u) => u.key === local.key && u.session === session);
      if (hit) hit.progress = Math.max(0, Math.min(100, Math.round(percent)));
    });
    removeLocal();
    if (!isSessionCurrent(session)) return;
    if (currentKbId.value === kbId) {
      docRevision++;
      if (doc) {
        if (!doc.kbId || doc.kbId === kbId) docs.value = mergeUploadedDocument(docs.value, doc);
        schedulePoll();
      } else {
        void refreshDocs();
      }
    }
  } catch (e) {
    removeLocal();
    if (!isSessionCurrent(session)) return;
    reportDocFailure(kbId, kbUploadErrorMessage(e));
  }
}

function onFilePicked(e: Event): void {
  const input = e.target as HTMLInputElement;
  const file = input.files?.[0];
  try {
    input.value = '';
  } catch {
    /* 某些环境不允许清空 file input，不影响本次上传 */
  }
  if (file) void handleFile(file);
}

function onDrop(e: DragEvent): void {
  dragOver.value = false;
  const file = e.dataTransfer?.files?.[0];
  if (file) void handleFile(file);
}

async function onRetry(row: DocRow): Promise<void> {
  if (row.id === null || row.id === undefined) return;
  const idKey = String(row.id);
  const kbId = currentKbId.value;
  const busyKey = docBusyKey(kbId, idKey);
  if (!canWrite.value || row.local || row.origin === 'EXTERNAL' || busyDocIds.value.includes(busyKey)) return;
  const session = sessionEpoch.value;
  busyDocIds.value = [...busyDocIds.value, busyKey];
  try {
    const doc = await retryKbDocument(row.id);
    if (!isSessionCurrent(session)) return;
    if (currentKbId.value === kbId) {
      docRevision++;
      if (doc) {
        if (!doc.kbId || doc.kbId === kbId) docs.value = mergeUploadedDocument(docs.value, doc);
      } else {
        docs.value = docs.value.map((d) =>
          d.id !== null && String(d.id) === idKey ? { ...d, uploadStatus: 'PARSING' as KbDocumentStatus, errorMessage: null } : d
        );
      }
      schedulePoll();
    }
  } catch (e) {
    if (!isSessionCurrent(session)) return;
    reportDocFailure(kbId, kbErrorMessage(e, '重试失败，请稍后重试'));
  } finally {
    if (session === sessionEpoch.value) busyDocIds.value = busyDocIds.value.filter((x) => x !== busyKey);
  }
}

async function onDelete(row: DocRow): Promise<void> {
  if (row.id === null || row.id === undefined) return;
  const idKey = String(row.id);
  const kbId = currentKbId.value;
  const busyKey = docBusyKey(kbId, idKey);
  if (!canWrite.value || row.local || row.origin === 'EXTERNAL' || busyDocIds.value.includes(busyKey)) return;
  const session = sessionEpoch.value;
  try {
    await ElMessageBox.confirm(
      `删除后「${row.fileName}」会从知识库移除，助手和专家将不能再检索到它。`,
      '删除文档',
      { confirmButtonText: '删除', cancelButtonText: '取消', type: 'warning' }
    );
  } catch {
    return;
  }
  if (!isSessionCurrent(session) || currentKbId.value !== kbId) return;
  busyDocIds.value = [...busyDocIds.value, busyKey];
  try {
    await deleteKbDocument(row.id);
    if (!isSessionCurrent(session)) return;
    if (currentKbId.value === kbId) {
      docRevision++;
      docs.value = docs.value.filter((d) => d.id === null || String(d.id) !== idKey);
      ElMessage.success('已删除');
    }
  } catch (e) {
    if (!isSessionCurrent(session)) return;
    reportDocFailure(kbId, kbErrorMessage(e, '删除失败，请稍后重试'));
  } finally {
    if (session === sessionEpoch.value) busyDocIds.value = busyDocIds.value.filter((x) => x !== busyKey);
  }
}

/* ---------- 生命周期 ---------- */
onMounted(() => {
  if (typeof document !== 'undefined') document.addEventListener('visibilitychange', onVisibilityChange);
  if (typeof window !== 'undefined') window.addEventListener('beforeunload', onBeforeUnload);
  void reload();
});

onBeforeUnmount(() => {
  disposed = true;
  resetSessionAsyncState();
  if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', onVisibilityChange);
  if (typeof window !== 'undefined') window.removeEventListener('beforeunload', onBeforeUnload);
  stopPoll();
});

watch(canWrite, (writable) => {
  if (!writable) resetSessionAsyncState();
});

watch(
  () => props.scopeEpoch,
  () => {
    void reload();
  }
);
</script>

<style scoped lang="scss">
.kp-page {
  display: flex;
  flex-direction: column;
  gap: 14px;
  flex: 1;
  min-width: 0;
  min-height: 0;
  width: 100%;
  max-width: 1180px;
  margin: 0 auto;
  padding: 24px 28px 32px;
  box-sizing: border-box;
  overflow: auto;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
}
.kp-head {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;

  h1 {
    margin: 0;
    font-size: 26px;
    line-height: 34px;
    font-weight: 600;
    letter-spacing: -0.01em;
    color: var(--app-text);
  }
  p {
    margin: 0;
    color: var(--app-muted);
    font-size: 14px;
    line-height: 1.5;
    overflow-wrap: anywhere;
  }
}
.kp-loading {
  display: flex;
  flex-direction: column;
  gap: 14px;
  min-width: 0;
}
.kp-error {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px;
  padding: 12px 14px;
  border: 1px solid var(--color-destructive);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--color-destructive-surface-foreground);
  font-size: var(--dcs-font-sm);
  overflow-wrap: anywhere;
}
.kp-statusbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
  min-height: 38px;
  padding: 8px 12px;
  box-sizing: border-box;
  border-radius: var(--dcs-radius-md);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
}
.kp-statusbar--success {
  background: var(--color-success-surface);
  color: var(--color-success-surface-foreground);
}
.kp-statusbar--warning {
  background: var(--color-warning-surface);
  color: var(--color-warning-surface-foreground);
}
.kp-statusbar--danger {
  background: var(--color-destructive-surface);
  color: var(--color-destructive-surface-foreground);
}
.kp-statusbar--info {
  background: var(--color-progress-surface);
  color: var(--color-progress-surface-foreground);
}
.kp-statusbar--muted {
  background: var(--color-surface);
  color: var(--app-muted);
}
.kp-statusbar--clickable {
  cursor: pointer;
}
.kp-status-dot {
  width: 7px;
  height: 7px;
  border-radius: 999px;
  background: currentColor;
  flex: none;
}
.kp-status-text {
  min-width: 0;
  overflow-wrap: anywhere;
  font-weight: 500;
}
.kp-status-right {
  margin-left: auto;
  font-size: var(--dcs-font-xs);
  opacity: 0.9;
  white-space: nowrap;
}
.kp-status-action {
  margin-left: auto;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  font-size: var(--dcs-font-sm);
  font-weight: 600;
  text-decoration: underline;
  cursor: pointer;
}
.kp-status-go {
  margin-left: auto;
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  white-space: nowrap;
}
.kp-work {
  display: grid;
  grid-template-columns: 250px minmax(0, 1fr);
  gap: 14px;
  align-items: start;
  min-width: 0;
}
.kp-card {
  display: flex;
  flex-direction: column;
  gap: 12px;
  min-width: 0;
  padding: 16px 18px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card);
  box-sizing: border-box;
}
.kp-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
}
.kp-card-title {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;

  h2 {
    margin: 0;
    font-size: var(--dcs-font-md);
    font-weight: 600;
    color: var(--color-foreground);
  }
}
.kp-card-sub {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.kp-kb-card {
  padding: 14px 14px 12px;
}
.kp-kb-list {
  list-style: none;
  margin: 0;
  padding: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.kp-kb-row {
  display: flex;
  align-items: center;
  gap: 9px;
  min-height: 40px;
  padding: 0 9px;
  box-sizing: border-box;
  border: 1px solid transparent;
  border-radius: var(--dcs-radius-md);
  color: var(--color-foreground);
  font-size: var(--dcs-font-base);
  cursor: pointer;

  &:hover {
    background: var(--color-surface-hover);
  }
  &.on {
    background: var(--color-progress-surface);
    border-color: color-mix(in srgb, var(--color-primary) 20%, transparent);
    font-weight: 600;
  }
  input {
    flex: none;
    width: 16px;
    height: 16px;
    margin: 0;
    accent-color: var(--color-primary);
    cursor: pointer;
  }
}
.kp-kb-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kp-kb-count {
  flex: none;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  font-weight: 400;
  white-space: nowrap;
}
.kp-kb-dirty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 8px 10px;
  border-radius: var(--dcs-radius-md);
  background: var(--color-warning-surface);
  color: var(--color-warning-surface-foreground);
  font-size: var(--dcs-font-xs);
}
.kp-kb-empty,
.kp-kb-state,
.kp-doc-state {
  margin: 0;
  padding: 10px 12px;
  border: 1px dashed var(--color-border);
  border-radius: var(--dcs-radius-md);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.kp-kb-error,
.kp-doc-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border: 1px solid var(--color-destructive);
  border-radius: var(--dcs-radius-md);
  color: var(--color-destructive-surface-foreground);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.kp-doc-head {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
}
.kp-doc-title {
  flex: 1;
  min-width: 0;

  h2 {
    margin: 0;
    font-size: var(--dcs-font-md);
    font-weight: 600;
    color: var(--color-foreground);
  }
}
.kp-drop {
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 4px;
  padding: 12px 14px;
  border: 1px dashed var(--color-border);
  border-radius: var(--dcs-radius-md);
  background: var(--color-surface);
  color: var(--app-muted);
  text-align: center;
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;

  b {
    color: var(--color-foreground);
    font-size: var(--dcs-font-sm);
  }
  &.over {
    border-color: var(--color-primary);
    background: var(--color-progress-surface);
  }
}
.kp-doc-table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  font-size: var(--dcs-font-sm);

  th {
    padding: 4px 6px 6px;
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
    font-weight: 500;
    text-align: left;

    &:first-child {
      width: 48%;
    }
    &:last-child {
      width: 64px;
      text-align: right;
    }
  }
  td {
    padding: 8px 6px;
    border-top: 1px solid var(--color-border);
    vertical-align: middle;
  }
}
.kp-doc-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--color-foreground);
}
.kp-doc-name-wrap {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.kp-doc-name-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kp-doc-origin {
  flex: none;
  padding: 1px 6px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-xs);
  background: var(--color-surface);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  white-space: nowrap;
}
.kp-doc-external-notice {
  align-items: center;
}
.kp-doc-badge {
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  border-radius: var(--dcs-radius-xs);
  font-size: var(--dcs-font-xs);
  white-space: nowrap;
}
.kp-doc-badge--info {
  background: var(--color-progress-surface);
  color: var(--color-progress-surface-foreground);
}
.kp-doc-badge--success {
  background: var(--color-success-surface);
  color: var(--color-success-surface-foreground);
}
.kp-doc-badge--danger {
  background: var(--color-destructive-surface);
  color: var(--color-destructive-surface-foreground);
}
.kp-doc-ops {
  text-align: right;
  white-space: nowrap;
  color: var(--app-muted);

  button {
    padding: 0;
    border: 0;
    background: transparent;
    color: var(--color-primary);
    font: inherit;
    font-size: var(--dcs-font-xs);
    cursor: pointer;

    & + button {
      margin-left: 8px;
    }
    &:disabled {
      opacity: 0.5;
      cursor: not-allowed;
    }
  }
}
.kp-doc-reason {
  padding: 0 6px 8px;
  border-top: 0;
  color: var(--color-destructive-surface-foreground);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.kp-fold {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  margin-top: 2px;
  padding: 11px 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--color-card);
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  cursor: pointer;

  &:hover {
    background: var(--color-surface-hover);
  }
}
.kp-fold-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  flex: none;
  border-radius: var(--dcs-radius-sm);
  background: var(--color-surface);
  color: var(--color-foreground-subtle);
}
.kp-fold-text {
  display: flex;
  flex-direction: column;
  gap: 1px;
  flex: 1;
  min-width: 0;

  b {
    color: var(--color-foreground);
    font-size: var(--dcs-font-sm);
    font-weight: 600;
  }
  span {
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
}
.kp-fold-action {
  flex: none;
  color: var(--color-primary);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  white-space: nowrap;
}
.kp-prov-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  padding: 9px 11px;
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--color-surface);
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);

  b {
    color: var(--color-foreground);
    font-weight: 600;
  }
}
.kp-prov-label {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}
.kp-link-btn {
  margin-left: auto;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--color-primary);
  font: inherit;
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  cursor: pointer;
}
.kp-fields {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 16px;
  min-width: 0;
}
.kp-field {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.kp-label {
  color: var(--color-foreground-subtle);
  font-size: var(--dcs-font-xs);
}
.kp-select,
.kp-input {
  width: 100%;
  min-width: 0;
  height: 36px;
  padding: 0 10px;
  box-sizing: border-box;
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--color-input);
  color: var(--color-foreground);
  font: inherit;
  font-size: var(--dcs-font-base);
  outline: none;

  &:focus {
    border-color: var(--color-primary);
  }
  &:disabled {
    background: var(--color-surface);
    color: var(--color-foreground-subtle);
    cursor: not-allowed;
  }
}
.kp-hint,
.kp-helper {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.kp-conn-warn {
  color: var(--color-warning-surface-foreground);
}
.kp-key-wrap {
  position: relative;
  display: flex;
  align-items: center;
  min-width: 0;

  .kp-input {
    padding-right: 36px;
  }
}
.kp-key-eye {
  position: absolute;
  right: 4px;
  top: 50%;
  transform: translateY(-50%);
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 28px;
  height: 28px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-xs);
  background: transparent;
  color: var(--color-foreground-subtle);
  cursor: pointer;

  &:hover {
    background: var(--color-surface-hover);
  }
}
.kp-adv-toggle {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 100%;
  min-width: 0;
  padding: 10px 12px;
  box-sizing: border-box;
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--color-surface);
  color: var(--app-muted);
  font: inherit;
  font-size: var(--dcs-font-sm);
  text-align: left;
  cursor: pointer;

  b {
    color: var(--color-foreground);
    font-weight: 600;
  }
}
.kp-adv-text {
  flex: 1;
  min-width: 0;
  overflow-wrap: anywhere;
}
.kp-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  padding-top: 12px;
  border-top: 1px solid var(--app-border);
}
.kp-note {
  margin-right: auto;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.kp-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 34px;
  padding: 0 14px;
  box-sizing: border-box;
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-sm);
  background: var(--color-card);
  color: var(--color-foreground);
  font: inherit;
  font-size: var(--dcs-font-sm);
  white-space: nowrap;
  cursor: pointer;

  &:hover:not(:disabled) {
    background: var(--color-surface-hover);
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.kp-btn-primary {
  border-color: var(--color-primary);
  background: var(--color-primary);
  color: var(--color-primary-foreground);

  &:hover:not(:disabled) {
    background: var(--color-primary);
    opacity: 0.9;
  }
}
.kp-empty-card {
  max-width: 760px;
  margin: 0 auto;
  padding: 38px 24px;
  box-sizing: border-box;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card);
  text-align: center;

  h2 {
    margin: 0 0 6px;
    font-size: var(--dcs-font-lg);
    font-weight: 600;
    color: var(--color-foreground);
  }
  p {
    max-width: 460px;
    margin: 0 auto 12px;
    color: var(--app-muted);
    font-size: var(--dcs-font-sm);
    line-height: 1.65;
    overflow-wrap: anywhere;
  }
}
.kp-empty-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  margin-bottom: 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--color-surface);
  color: var(--color-foreground-subtle);
}
.kp-steps {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 10px;
  margin: 12px 0 16px;
}
.kp-step {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  padding: 5px 11px;
  border: 1px solid var(--app-border);
  border-radius: 999px;
  background: var(--color-surface);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);

  i {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 18px;
    height: 18px;
    border: 1px solid var(--app-border);
    border-radius: 999px;
    background: var(--color-card);
    color: var(--color-foreground-subtle);
    font-style: normal;
    font-size: var(--dcs-font-xs);
    font-weight: 700;
  }
}
.kp-readonly-note {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin-bottom: 12px;
  padding: 9px 11px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--color-surface);
  color: var(--app-muted);
  font-size: var(--dcs-font-sm);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.kp-empty-card .kp-readonly-note {
  max-width: 520px;
  margin: 0 auto 12px;
  text-align: left;
}
.kp-summary {
  padding: 16px 18px;
  box-sizing: border-box;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--color-card);
  min-width: 0;

  h2 {
    margin: 0 0 2px;
    font-size: var(--dcs-font-md);
    font-weight: 600;
    color: var(--color-foreground);
  }
}
.kp-summary-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 20px;
}
.kp-summary-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding-top: 9px;
  border-top: 1px solid var(--app-border);
}
.kp-summary-k {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
}
.kp-summary-v {
  color: var(--color-foreground);
  font-size: var(--dcs-font-sm);
  font-weight: 500;
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.kp-skel-row {
  display: flex;
  align-items: center;
  gap: 9px;
  min-height: 40px;
  padding: 0 9px;
}
.kp-skel {
  display: block;
  height: 12px;
  border-radius: 4px;
  background: var(--color-surface);
  flex: none;
}
.kp-skel-round {
  width: 15px;
  height: 15px;
  border-radius: 4px;
}
.kp-skel-count {
  width: 44px;
  margin-left: auto;
}
.kp-skel-pill {
  width: 52px;
  height: 18px;
  border-radius: 999px;
}
.kp-skel-op {
  width: 28px;
  margin-left: auto;
}
.kp-skel-upload {
  height: 54px;
  border: 1px dashed var(--color-border);
  border-radius: var(--dcs-radius-md);
  background: var(--color-surface);
}
.kp-skel-table {
  border: 1px solid var(--color-border);
  border-radius: var(--dcs-radius-md);
  overflow: hidden;
}

@media (max-width: 900px) {
  .kp-work {
    grid-template-columns: minmax(0, 1fr);
    gap: 10px;
  }
}

@media (max-width: 640px) {
  .kp-page {
    padding: 16px 14px 24px;
  }
  .kp-head h1 {
    font-size: 20px;
    line-height: 28px;
  }
  .kp-card,
  .kp-summary {
    padding: 14px;
  }
  .kp-fields {
    grid-template-columns: minmax(0, 1fr);
  }
  .kp-btn,
  .kp-input,
  .kp-select {
    min-height: 44px;
  }
  .kp-key-eye {
    width: 40px;
    height: 40px;
  }
  .kp-kb-row,
  .kp-kb-check-wrap {
    min-height: 44px;
  }
  .kp-doc-head {
    flex-wrap: wrap;
  }
  .kp-doc-title {
    flex: 1 0 100%;
  }
  .kp-doc-head .kp-upload-btn {
    width: 100%;
    margin-left: 0;
  }
  .kp-doc-ops button {
    min-height: 44px;
    padding: 0 4px;
  }
  .kp-status-action {
    min-height: 44px;
  }
  .kp-status-right {
    width: 100%;
    margin-left: 0;
  }
  .kp-actions {
    flex-direction: column;
    align-items: stretch;
  }
  .kp-note {
    margin-right: 0;
  }
  .kp-actions .kp-btn {
    width: 100%;
  }
  .kp-fold {
    padding: 9px 10px;
  }
  .kp-empty-card {
    padding: 26px 16px;
  }
  .kp-summary-grid {
    grid-template-columns: 1fr 1fr;
    gap: 8px 12px;
  }
}
</style>
