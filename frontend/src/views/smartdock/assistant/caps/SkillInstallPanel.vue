<template>
  <section class="skill-install" aria-label="技能自助安装与治理">
    <div class="si-head">
      <div class="si-ttl">
        <b>安装技能</b>
        <span class="si-sub">成员从管理员开放的来源安装纯提示词技能；含脚本/参考/资源或连接器/MCP 的包进待审批队列</span>
      </div>
      <div class="si-head-acts">
        <el-button
          v-if="showInstallEntry && selfInstallEnabled"
          size="small"
          type="primary"
          :loading="actionBusy === 'install-toggle'"
          @click="installOpen = !installOpen"
        >
          安装技能
        </el-button>
        <el-button
          v-if="showInstallEntry && selfInstallEnabled"
          size="small"
          :disabled="!externalImportEnabled"
          @click="openImport"
        >
          从外部导入
        </el-button>
        <el-button size="small" @click="goSkillCreator">新建技能（$skill-creator）</el-button>
        <el-button size="small" :loading="loading" @click="load">刷新</el-button>
      </div>
    </div>

    <div v-if="loading" class="si-state">正在读取技能库来源与可安装清单…</div>
    <div v-else-if="loadError" class="si-state si-error" role="status">
      <span>技能库没读出来——可能是后端尚未提供自助安装接口，稍后重试。</span>
      <el-button size="small" @click="load">重试</el-button>
    </div>
    <template v-else>
      <div v-if="!canManage && !selfInstallEnabled" class="si-state si-empty" role="status">
        管理员已关闭成员自助安装——如需安装技能请联系管理员。
      </div>
      <div v-if="installOpen && showInstallEntry && selfInstallEnabled" class="si-box">
        <div class="si-box-head">
          <b>从管理员开放的来源安装</b>
          <span class="si-hint">选来源 → 选技能 → 安装；纯提示词立即生效，进 $ 面板</span>
        </div>
        <div v-if="!enabledSources.length" class="si-state si-empty">还没有可用来源——管理员配置来源白名单后会出现在这里。</div>
        <template v-else>
          <div class="si-source-row">
            <label class="si-lbl">来源</label>
            <el-select v-model="selectedSourceId" size="small" style="width: 220px" placeholder="选择来源">
              <el-option
                v-for="s in enabledSources"
                :key="s.sourceId"
                :value="s.sourceId"
                :label="s.official ? `${s.name}（官方）` : s.name"
                :disabled="!isSourceAllowed(policy, s.sourceId)"
              />
            </el-select>
            <span v-if="selectedSource && !isSourceAllowed(policy, selectedSource.sourceId)" class="si-warn">
              该来源不在管理员白名单内
            </span>
          </div>
          <div v-if="!sourceSkills.length" class="si-state si-empty">
            这个来源下暂时没有可安装的技能。
          </div>
          <ul v-else class="si-list">
            <li v-for="item in sourceSkills" :key="`${item.sourceId}:${item.skillId}`" class="si-row">
              <div class="si-main">
                <div class="si-line">
                  <b>{{ item.name }}</b>
                  <span class="si-id">{{ item.skillId }}</span>
                  <el-tag v-if="item.needsApproval" size="small" type="warning" effect="plain">待管理员审批</el-tag>
                  <el-tag v-else size="small" type="success" effect="plain">可直接安装</el-tag>
                  <el-tag v-if="item.hasScripts || item.hasReferences || item.hasAssets" size="small" type="info" effect="plain">
                    {{ skillAssetAttrText(item) }}
                  </el-tag>
                  <el-tag v-if="item.installed" size="small" :type="item.enabled ? 'success' : 'info'" effect="plain">
                    {{ item.enabled ? '已安装' : '已安装·已停用' }}
                  </el-tag>
                </div>
                <div class="si-desc">{{ item.description || '（没有一句话说明）' }}</div>
                <div v-if="readableSkillVersion(item.version) || item.sha256" class="si-meta">
                  <span v-if="readableSkillVersion(item.version)">版本 {{ readableSkillVersion(item.version) }}</span>
                  <span v-if="item.sha256" class="si-sha" :title="item.sha256">sha256 {{ shortHash(item.sha256) }}</span>
                </div>
              </div>
              <div class="si-acts">
                <el-button
                  v-if="!item.installed"
                  size="small"
                  type="primary"
                  :disabled="!selfInstallEnabled || !isSourceAllowed(policy, item.sourceId || selectedSourceId)"
                  :loading="actionBusy === `install:${item.skillId}`"
                  :title="item.needsApproval ? '含脚本/参考/资源或连接器/MCP，提交后进待管理员审批队列，不直接启用' : '安装并启用（纯提示词）'"
                  @click="onInstall(item)"
                >
                  {{ item.needsApproval ? '提交审批' : '安装' }}
                </el-button>
                <template v-else>
                  <el-button
                    size="small"
                    :loading="actionBusy === `toggle:${item.skillId}`"
                    @click="onToggle(item)"
                  >
                    {{ item.enabled ? '停用' : '启用' }}
                  </el-button>
                  <el-button
                    v-if="canManage"
                    size="small"
                    type="danger"
                    plain
                    :loading="actionBusy === `uninstall:${item.skillId}`"
                    @click="onUninstall(item)"
                  >
                    卸载/回滚
                  </el-button>
                </template>
              </div>
            </li>
          </ul>
        </template>
      </div>

      <div v-if="showInstallEntry && selfInstallEnabled && !available.length && !pending.length" class="si-state si-empty">
        还没有可安装的技能——管理员配置来源后会出现在这里；也可以点「从外部导入」粘贴 SKILL.md。
      </div>

      <div v-if="pending.length" class="si-box">
        <div class="si-box-head">
          <b>待管理员审批</b>
          <span class="si-cnt">{{ pending.length }} 项</span>
          <span class="si-hint">含脚本/参考/资源/连接器/MCP 的包不会直接启用</span>
        </div>
        <ul class="si-list">
          <li v-for="p in pending" :key="p.requestId" class="si-row">
            <div class="si-main">
              <div class="si-line">
                <b>{{ p.name || p.skillId }}</b>
                <span class="si-id">{{ p.skillId }}</span>
                <el-tag size="small" type="warning" effect="plain">待管理员审批</el-tag>
              </div>
              <div class="si-desc">{{ p.description || p.riskNote || '等待管理员确认来源与内容安全' }}</div>
              <div class="si-meta">
                <span v-if="p.source">来源 {{ p.source }}</span>
                <span v-if="readableSkillVersion(p.version)">版本 {{ readableSkillVersion(p.version) }}</span>
                <span v-if="p.requestedBy">申请人 {{ p.requestedBy }}</span>
                <span v-if="p.requestedAt">{{ p.requestedAt }}</span>
                <span v-if="p.sha256" class="si-sha" :title="p.sha256">sha256 {{ shortHash(p.sha256) }}</span>
              </div>
            </div>
            <div v-if="canManage" class="si-acts">
              <el-button
                size="small"
                type="primary"
                :loading="actionBusy === `approve:${p.requestId}`"
                @click="onApprove(p, true)"
              >批准</el-button>
              <el-button
                size="small"
                type="danger"
                plain
                :loading="actionBusy === `approve:${p.requestId}`"
                @click="onApprove(p, false)"
              >拒绝</el-button>
            </div>
          </li>
        </ul>
      </div>

      <div v-if="canManage" class="si-box">
        <div class="si-box-head">
          <b>管理员治理</b>
          <span class="si-hint">自助安装开关与来源白名单只影响本租户；成员不能越过</span>
        </div>
        <div class="si-policy-row">
          <label class="si-check">
            <el-switch v-model="policyDraft.allowSelfInstall" size="small" />
            <span>允许成员自助安装</span>
          </label>
          <label class="si-check">
            <el-switch v-model="policyDraft.disableExternalImport" size="small" />
            <span>关闭外部导入</span>
          </label>
        </div>
        <div class="si-policy-block">
          <div class="si-lbl">来源白名单 <span class="si-hint">不勾选 = 允许全部启用来源</span></div>
          <div v-if="!sources.length" class="si-state si-empty">还没有来源可配置。</div>
          <div v-else class="si-whitelist">
            <label v-for="s in sources" :key="s.sourceId" class="si-check">
              <el-checkbox
                :model-value="policyDraft.allowedSourceIds.includes(s.sourceId)"
                :disabled="!s.enabled"
                @change="(v: boolean | string | number) => toggleWhitelist(s.sourceId, v === true)"
              />
              <span>{{ s.name }}<template v-if="!s.enabled">（已停用）</template></span>
            </label>
          </div>
        </div>
        <div class="si-policy-foot">
          <el-button
            size="small"
            type="primary"
            :loading="actionBusy === 'policy'"
            @click="onSavePolicy"
          >保存治理策略</el-button>
          <span class="si-hint">白名单为空时所有启用来源可用；保存后立即约束成员安装与导入</span>
        </div>
      </div>

      <div v-if="canManage" class="si-box">
        <div class="si-box-head">
          <b>安装与启停记录</b>
          <span class="si-cnt">{{ audit.length }} 条</span>
          <span class="si-hint">操作人 / 来源 / 版本 / sha256 / 时间</span>
        </div>
        <div v-if="!audit.length" class="si-state si-empty">还没有安装或启停记录。</div>
        <div v-else class="si-audit-wrap">
          <table class="si-audit">
            <thead>
              <tr>
                <th>时间</th>
                <th>操作人</th>
                <th>动作</th>
                <th>技能</th>
                <th>来源</th>
                <th>版本</th>
                <th>sha256</th>
              </tr>
            </thead>
            <tbody>
              <tr v-for="(r, i) in audit" :key="`${r.id || 'audit'}:${i}`">
                <td>{{ r.time || '—' }}</td>
                <td>{{ r.operator || '—' }}</td>
                <td>{{ actionLabel(r.action) }}</td>
                <td>
                  <span>{{ r.name || r.skillId || '—' }}</span>
                  <span v-if="r.skillId && r.name" class="si-id">{{ r.skillId }}</span>
                </td>
                <td>{{ r.source || '—' }}</td>
                <td>{{ readableSkillVersion(r.version) || '—' }}</td>
                <td class="si-sha" :title="r.sha256 || undefined">{{ r.sha256 || '—' }}</td>
              </tr>
            </tbody>
          </table>
        </div>
      </div>
    </template>

    <el-dialog v-model="importOpen" title="从外部导入技能" width="640px" append-to-body class="si-dialog">
      <el-alert
        type="info"
        :closable="false"
        show-icon
        title="粘贴 SKILL.md 或声明式清单；含 scripts / references / assets 或连接器、MCP 的包会进入「待管理员审批」，批准后才启用。"
        class="si-alert"
      />
      <el-form label-width="96px">
        <el-form-item label="来源">
          <el-select v-model="importForm.source" size="small" style="width: 260px" placeholder="选择来源">
            <el-option label="外部粘贴（external）" value="external" />
            <el-option
              v-for="s in sources"
              :key="s.sourceId"
              :value="s.sourceId"
              :label="s.name"
              :disabled="!s.enabled || !isSourceAllowed(policy, s.sourceId)"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="SKILL.md / 清单">
          <el-input
            v-model="importForm.content"
            type="textarea"
            :rows="9"
            maxlength="204800"
            show-word-limit
            placeholder="粘贴 SKILL.md（可带 --- frontmatter：name / description）或清单 JSON；≤200KB"
          />
          <el-button link type="primary" size="small" class="si-parse-btn" @click="onParseMarkdown">从粘贴内容识别字段</el-button>
        </el-form-item>
        <el-form-item label="技能标识">
          <el-input v-model="importForm.skillId" size="small" maxlength="64" placeholder="小写英文/数字/中划线，如 weekly-report" />
        </el-form-item>
        <el-form-item label="技能名">
          <el-input v-model="importForm.name" size="small" maxlength="32" placeholder="给成员看的名字" />
        </el-form-item>
        <el-form-item label="一句话说明">
          <el-input v-model="importForm.description" size="small" maxlength="1024" placeholder="什么时候用这个技能" />
        </el-form-item>
      </el-form>
      <div v-if="importError" class="si-form-error" role="alert">{{ importError }}</div>
      <template #footer>
        <el-button size="small" @click="importOpen = false">取消</el-button>
        <el-button size="small" type="primary" :loading="actionBusy === 'import'" @click="onImport">提交导入</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<script setup lang="ts">
/**
 * Q16 技能自助安装与管理员治理（2026-12-16）。
 *
 * - 成员：选来源 → 选技能 → 安装；纯提示词直接启用进 $ 面板；含脚本/参考/资源/连接器/MCP 的提交审批；
 * - 外部导入：只粘贴 SKILL.md / 清单，≤200KB（validateSkillImportForm），不接收任意 URL、不扫本机目录；
 * - 管理员：自助安装开关、来源白名单、批准/拒绝、停用/启用、卸载/回滚、查看审计记录；
 * - 全部业务判断在 skillLibrary.ts 纯函数，接口走 skillLibrary.ts 的 request 封装（固定契约）。
 */
import { computed, onMounted, reactive, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import {
  approveAssistantSkillLibrary,
  getAssistantSkillLibraryAvailable,
  getAssistantSkillLibrarySources,
  getAssistantSkillSelfInstallPolicy,
  importAssistantSkillLibrary,
  installAssistantSkillLibrary,
  toggleAssistantSkillLibrary,
  uninstallAssistantSkillLibrary,
  saveAssistantSkillSelfInstallPolicy
} from '@/api/smartdock/assistant/skillLibrary';
import {
  canShowSelfInstallEntry,
  extractLibraryMeta,
  isExternalImportEnabled,
  isSelfInstallEnabled,
  isSourceAllowed,
  normalizeAvailableSkills,
  normalizePendingRequests,
  normalizeSelfInstallPolicy,
  normalizeSkillAudit,
  normalizeSources,
  parseSkillMarkdown,
  readableSkillVersion,
  skillAssetAttrText,
  validateSkillImportForm,
  type NormalizedAvailableSkill,
  type NormalizedPendingRequest,
  type NormalizedPolicy,
  type NormalizedSkillAudit,
  type NormalizedSource
} from './skillLibrary';
import { setPendingSkill } from '@/views/smartdock/agent/bridge';

const props = withDefaults(defineProps<{ canManage?: boolean; navigateOnCreator?: boolean }>(), {
  canManage: false,
  navigateOnCreator: true
});
const emit = defineEmits<{ (e: 'changed'): void; (e: 'creator-requested'): void }>();
const router = useRouter();

const loading = ref(false);
const loadError = ref(false);
const actionBusy = ref('');
const installOpen = ref(true);

const sources = ref<NormalizedSource[]>([]);
const available = ref<NormalizedAvailableSkill[]>([]);
const pending = ref<NormalizedPendingRequest[]>([]);
const audit = ref<NormalizedSkillAudit[]>([]);
const policy = ref<NormalizedPolicy>(normalizeSelfInstallPolicy(null));
const policyDraft = reactive<NormalizedPolicy>({ allowSelfInstall: true, allowedSourceIds: [], disableExternalImport: false });
const selectedSourceId = ref('');

const enabledSources = computed(() => sources.value.filter((s) => s.enabled));
const selectedSource = computed(() => enabledSources.value.find((s) => s.sourceId === selectedSourceId.value) ?? null);
/** G-04：成员入口/安装/导入都受租户策略约束；管理员保留治理区但同样尊重开关（后端仍以 403 兜底） */
const showInstallEntry = computed(() => canShowSelfInstallEntry(props.canManage, policy.value));
const selfInstallEnabled = computed(() => isSelfInstallEnabled(policy.value));
const externalImportEnabled = computed(() => isExternalImportEnabled(policy.value));
const sourceSkills = computed(() => {
  if (!selectedSourceId.value) return [];
  return available.value.filter((item) => (item.sourceId || selectedSourceId.value) === selectedSourceId.value);
});

function syncDraftPolicy() {
  policyDraft.allowSelfInstall = policy.value.allowSelfInstall;
  policyDraft.allowedSourceIds = [...policy.value.allowedSourceIds];
  policyDraft.disableExternalImport = policy.value.disableExternalImport;
}
function pickDefaultSource() {
  if (selectedSourceId.value && enabledSources.value.some((s) => s.sourceId === selectedSourceId.value)) return;
  const firstAllowed = enabledSources.value.find((s) => isSourceAllowed(policy.value, s.sourceId));
  selectedSourceId.value = firstAllowed?.sourceId ?? enabledSources.value[0]?.sourceId ?? '';
}
function shortHash(v: string): string {
  return v.length > 16 ? `${v.slice(0, 12)}…` : v;
}
function actionLabel(action: string): string {
  const map: Record<string, string> = {
    install: '安装',
    uninstall: '卸载/回滚',
    enable: '启用',
    disable: '停用',
    toggle: '启停',
    import: '外部导入',
    approve: '审批通过',
    reject: '审批拒绝'
  };
  return map[action] || action || '—';
}

async function load() {
  loading.value = true;
  loadError.value = false;
  try {
    const [srcRes, availRes, polRes] = await Promise.allSettled([
      getAssistantSkillLibrarySources(),
      getAssistantSkillLibraryAvailable(),
      getAssistantSkillSelfInstallPolicy()
    ]);
    let anyOk = false;
    let metaPending: unknown = [];
    let metaAudit: unknown = [];
    let metaPolicy: unknown = null;

    if (srcRes.status === 'fulfilled') {
      anyOk = true;
      const raw = (srcRes.value as unknown as { data?: unknown })?.data;
      sources.value = normalizeSources(raw);
      const meta = extractLibraryMeta(raw);
      if (Array.isArray(meta.pending) && meta.pending.length) metaPending = meta.pending;
      if (Array.isArray(meta.audit) && meta.audit.length) metaAudit = meta.audit;
      if (meta.policy) metaPolicy = meta.policy;
    } else {
      sources.value = [];
    }
    if (availRes.status === 'fulfilled') {
      anyOk = true;
      const raw = (availRes.value as unknown as { data?: unknown })?.data;
      available.value = normalizeAvailableSkills(raw);
      const meta = extractLibraryMeta(raw);
      if (Array.isArray(meta.pending) && meta.pending.length) metaPending = meta.pending;
      if (Array.isArray(meta.audit) && meta.audit.length) metaAudit = meta.audit;
      if (meta.policy) metaPolicy = meta.policy;
    } else {
      available.value = [];
    }
    if (polRes.status === 'fulfilled') {
      anyOk = true;
      const raw = (polRes.value as unknown as { data?: unknown })?.data;
      policy.value = normalizeSelfInstallPolicy(raw ?? metaPolicy);
      const meta = extractLibraryMeta(raw);
      if (Array.isArray(meta.pending) && meta.pending.length) metaPending = meta.pending;
      if (Array.isArray(meta.audit) && meta.audit.length) metaAudit = meta.audit;
    } else {
      policy.value = normalizeSelfInstallPolicy(metaPolicy);
    }
    pending.value = normalizePendingRequests(metaPending);
    audit.value = normalizeSkillAudit(metaAudit);
    syncDraftPolicy();
    pickDefaultSource();
    if (!anyOk) loadError.value = true;
  } catch {
    loadError.value = true;
  } finally {
    loading.value = false;
  }
}

function notifyChanged() {
  emit('changed');
}

async function onInstall(item: NormalizedAvailableSkill) {
  if (!isSelfInstallEnabled(policy.value)) {
    ElMessage.warning('管理员已关闭成员自助安装，当前不能安装');
    return;
  }
  const sourceId = item.sourceId || selectedSourceId.value;
  if (!sourceId) {
    ElMessage.warning('请先选择来源');
    return;
  }
  if (!isSourceAllowed(policy.value, sourceId)) {
    ElMessage.warning('该来源不在管理员白名单内，不能安装');
    return;
  }
  if (item.needsApproval) {
    ElMessage.info('含脚本/参考/资源或连接器/MCP 的技能需要管理员审批；已提交将进入待审批队列');
  }
  actionBusy.value = `install:${item.skillId}`;
  try {
    await installAssistantSkillLibrary({ skillId: item.skillId, sourceId });
    ElMessage.success(
      item.needsApproval
        ? '已提交到「待管理员审批」队列，管理员批准后才会启用'
        : '已安装并启用——输入框打 $ 就能选到它'
    );
    await load();
    notifyChanged();
  } catch {
    /* request 层已弹人话报错 */
  } finally {
    actionBusy.value = '';
  }
}

async function onToggle(item: NormalizedAvailableSkill) {
  actionBusy.value = `toggle:${item.skillId}`;
  try {
    const next = !item.enabled;
    await toggleAssistantSkillLibrary({ skillId: item.skillId, enabled: next });
    ElMessage.success(next ? '已启用' : '已停用');
    await load();
    notifyChanged();
  } catch {
    /* request 层已弹人话报错 */
  } finally {
    actionBusy.value = '';
  }
}

async function onUninstall(item: NormalizedAvailableSkill) {
  try {
    await ElMessageBox.confirm(
      `卸载「${item.name || item.skillId}」？卸载后成员在 $ 面板看不到它；重新安装会按来源当前版本恢复。`,
      '卸载 / 回滚技能',
      { type: 'warning', confirmButtonText: '确定卸载', cancelButtonText: '再想想' }
    );
  } catch {
    return;
  }
  actionBusy.value = `uninstall:${item.skillId}`;
  try {
    await uninstallAssistantSkillLibrary({ skillId: item.skillId });
    ElMessage.success('已卸载/回滚');
    await load();
    notifyChanged();
  } catch {
    /* request 层已弹人话报错 */
  } finally {
    actionBusy.value = '';
  }
}

async function onApprove(p: NormalizedPendingRequest, approve: boolean) {
  try {
    await ElMessageBox.confirm(
      approve
        ? `批准「${p.name || p.skillId}」？批准后该技能会对本租户成员启用，并写入安装记录。`
        : `拒绝「${p.name || p.skillId}」？申请人会看到该请求被拒绝，技能不会启用。`,
      approve ? '批准技能' : '拒绝技能',
      {
        type: approve ? 'info' : 'warning',
        confirmButtonText: approve ? '批准' : '拒绝',
        cancelButtonText: '取消'
      }
    );
  } catch {
    return;
  }
  actionBusy.value = `approve:${p.requestId}`;
  try {
    await approveAssistantSkillLibrary({ requestId: p.requestId, approve });
    ElMessage.success(approve ? '已批准并启用' : '已拒绝');
    await load();
    notifyChanged();
  } catch {
    /* request 层已弹人话报错 */
  } finally {
    actionBusy.value = '';
  }
}

function toggleWhitelist(sourceId: string, checked: boolean) {
  const next = new Set(policyDraft.allowedSourceIds);
  if (checked) next.add(sourceId);
  else next.delete(sourceId);
  policyDraft.allowedSourceIds = [...next];
}

async function onSavePolicy() {
  actionBusy.value = 'policy';
  try {
    const payload: NormalizedPolicy = {
      allowSelfInstall: policyDraft.allowSelfInstall,
      allowedSourceIds: [...policyDraft.allowedSourceIds],
      disableExternalImport: policyDraft.disableExternalImport
    };
    await saveAssistantSkillSelfInstallPolicy(payload);
    policy.value = payload;
    syncDraftPolicy();
    ElMessage.success('治理策略已保存——成员安装与外部导入立即按新策略约束');
  } catch {
    /* request 层已弹人话报错 */
  } finally {
    actionBusy.value = '';
  }
}

/* ===== 外部导入（SKILL.md / 清单；≤200KB；不接受任意 URL） ===== */
const importOpen = ref(false);
const importError = ref('');
const importForm = reactive({
  skillId: '',
  name: '',
  description: '',
  content: '',
  source: 'external'
});

function openImport() {
  if (!isSelfInstallEnabled(policy.value)) {
    ElMessage.warning('管理员已关闭成员自助安装，当前不能导入');
    return;
  }
  if (!isExternalImportEnabled(policy.value)) {
    ElMessage.warning('管理员已关闭外部导入');
    return;
  }
  importError.value = '';
  importOpen.value = true;
}
function onParseMarkdown() {
  const parsed = parseSkillMarkdown(importForm.content);
  if (!parsed.skillId && !parsed.name && !parsed.description) {
    ElMessage.info('没识别到 frontmatter 字段；请手动填写技能标识、技能名与一句话说明');
    return;
  }
  if (parsed.skillId && !importForm.skillId.trim()) importForm.skillId = parsed.skillId;
  if (parsed.name && !importForm.name.trim()) importForm.name = parsed.name;
  if (parsed.description && !importForm.description.trim()) importForm.description = parsed.description;
  ElMessage.success('已从粘贴内容识别并补齐空字段');
}
async function onImport() {
  if (!isSelfInstallEnabled(policy.value)) {
    ElMessage.warning('管理员已关闭成员自助安装，当前不能导入');
    return;
  }
  if (!isExternalImportEnabled(policy.value)) {
    ElMessage.warning('管理员已关闭外部导入');
    return;
  }
  const form = {
    skillId: importForm.skillId.trim(),
    name: importForm.name.trim(),
    description: importForm.description.trim(),
    content: importForm.content,
    source: importForm.source.trim()
  };
  const err = validateSkillImportForm(form);
  importError.value = err ?? '';
  if (err) {
    ElMessage.warning(err);
    return;
  }
  actionBusy.value = 'import';
  try {
    await importAssistantSkillLibrary(form);
    ElMessage.success('已提交导入——含脚本/参考/资源或连接器/MCP 的包会进入「待管理员审批」队列');
    importOpen.value = false;
    importForm.skillId = '';
    importForm.name = '';
    importForm.description = '';
    importForm.content = '';
    importForm.source = 'external';
    importError.value = '';
    await load();
    notifyChanged();
  } catch {
    /* request 层已弹人话报错 */
  } finally {
    actionBusy.value = '';
  }
}

function goSkillCreator() {
  setPendingSkill({
    id: 'skill-creator',
    name: '新建技能',
    desc: '请用 $skill-creator 帮我新建一个纯提示词技能：先问我用途和触发场景，再产出 SKILL.md 草稿。'
  });
  emit('creator-requested');
  if (!props.navigateOnCreator) {
    ElMessage.success('已把新建技能指令放到工作台输入框；回到工作台发送即可让助手引导创建');
    return;
  }
  ElMessage.success('已切到工作台并填好新建技能指令；确认后发送即可让助手引导创建');
  void router.push('/agent');
}

onMounted(() => {
  void load();
});

defineExpose({ reload: load });
</script>

<style lang="scss" scoped>
.skill-install {
  margin: 0 0 14px;
  padding: 12px 14px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
  font-size: 13px;
  color: var(--el-text-color-regular);
  line-height: 1.65;
  min-width: 0;
}
.si-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.si-ttl {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  b {
    font-size: 14px;
    color: var(--el-text-color-primary);
  }
}
.si-sub {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}
.si-head-acts {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
}
.si-state {
  padding: 10px 12px;
  border: 1px dashed var(--el-border-color);
  border-radius: 8px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}
.si-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex-wrap: wrap;
  border-color: var(--el-color-danger-light-5);
  color: var(--el-color-danger);
}
.si-empty {
  background: var(--el-bg-color);
}
.si-box {
  margin-top: 10px;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
  min-width: 0;
}
.si-box-head {
  display: flex;
  align-items: baseline;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
  b {
    font-size: 13px;
    color: var(--el-text-color-primary);
  }
}
.si-cnt {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  font-variant-numeric: tabular-nums;
}
.si-hint {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}
.si-source-row {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
  margin-bottom: 8px;
}
.si-lbl {
  font-size: 12px;
  font-weight: 600;
  color: var(--el-text-color-secondary);
}
.si-warn {
  font-size: 12px;
  color: var(--el-color-warning-dark-2);
}
.si-list {
  margin: 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.si-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
  padding: 8px 10px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-bg-color);
  min-width: 0;
}
.si-main {
  flex: 1 1 240px;
  min-width: 0;
}
.si-line {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  min-width: 0;
  b {
    font-size: 13px;
    color: var(--el-text-color-primary);
    overflow-wrap: anywhere;
  }
}
.si-id {
  font-size: 12px;
  color: var(--el-text-color-secondary);
  overflow-wrap: anywhere;
}
.si-desc {
  margin-top: 2px;
  font-size: 12px;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
}
.si-meta {
  display: flex;
  align-items: center;
  gap: 4px 10px;
  flex-wrap: wrap;
  margin-top: 4px;
  font-size: 12px;
  color: var(--el-text-color-secondary);
}
.si-sha {
  font-family: Consolas, 'JetBrains Mono', monospace;
  font-size: 12px;
  overflow-wrap: anywhere;
}
.si-acts {
  display: flex;
  align-items: center;
  gap: 6px;
  flex-wrap: wrap;
  flex: none;
}
.si-policy-row {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
  margin-bottom: 10px;
}
.si-check {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: var(--el-text-color-regular);
  cursor: pointer;
  min-width: 0;
  overflow-wrap: anywhere;
}
.si-policy-block {
  margin-bottom: 10px;
}
.si-whitelist {
  display: flex;
  align-items: center;
  gap: 6px 14px;
  flex-wrap: wrap;
  margin-top: 6px;
}
.si-policy-foot {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.si-audit-wrap {
  overflow-x: auto;
  max-width: 100%;
}
.si-audit {
  width: 100%;
  border-collapse: collapse;
  font-size: 12px;
  th,
  td {
    padding: 6px 8px;
    border-bottom: 1px solid var(--el-border-color-lighter);
    text-align: left;
    vertical-align: top;
    overflow-wrap: anywhere;
  }
  th {
    color: var(--el-text-color-secondary);
    font-weight: 600;
    white-space: nowrap;
  }
  td {
    color: var(--el-text-color-regular);
  }
}
.si-alert {
  margin-bottom: 12px;
}
.si-parse-btn {
  margin-top: 4px;
}
.si-form-error {
  margin-top: 4px;
  font-size: 12px;
  color: var(--el-color-danger);
  overflow-wrap: anywhere;
}
@media (max-width: 640px) {
  .skill-install {
    padding: 10px;
  }
  .si-row {
    flex-direction: column;
  }
  .si-acts {
    width: 100%;
  }
  .si-audit th {
    white-space: normal;
  }
}
</style>
