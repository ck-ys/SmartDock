<template>
  <div class="share-row">
    <ShareTurnPicker
      v-if="pickerOpen"
      :turns="turnOptions"
      :selected="selected"
      @confirm="onPick"
      @cancel="pickerOpen = false"
      @locate="(i) => emit('locate', i)"
    />
    <div class="sp-card" role="dialog" aria-label="分享对话">
      <div class="sp-hd">
        <b class="sp-title">分享对话</b>
        <button type="button" class="sp-x" title="关闭" aria-label="关闭" @click="emit('close')"><IconSpan name="x" :size="14" /></button>
      </div>

      <template v-if="created">
        <p class="sp-done" role="status"><IconSpan name="check" :size="14" /> 分享已创建</p>
        <div class="sp-link">
          <input class="sp-url" type="text" readonly :value="created.link" aria-label="分享链接" @focus="selectUrl" />
          <button type="button" class="sp-copy" @click="copyLink">复制链接</button>
        </div>
        <p class="sp-note">{{ createdNote }}</p>
        <p v-if="notice" class="sp-note" role="status">{{ notice }}</p>
        <div class="sp-foot">
          <a class="sp-view" :href="created.link" target="_blank" rel="noopener noreferrer">浏览器查看</a>
        </div>
      </template>

      <template v-else>
        <label class="sp-f">
          <span class="sp-l">分享标题</span>
          <input v-model="title" class="sp-in" type="text" maxlength="100" :placeholder="defaultTitle" />
        </label>
        <div class="sp-f">
          <span class="sp-l">分享内容</span>
          <button type="button" class="sp-sel" :aria-expanded="pickerOpen" @click="pickerOpen = !pickerOpen">
            <IconSpan name="file-text" :size="14" />
            <span class="sp-sel-tx">{{ scopeLabel }}</span>
            <IconSpan name="chevron-left" :size="14" />
          </button>
        </div>
        <label class="sp-f">
          <span class="sp-l">访问权限</span>
          <select v-model="permission" class="sp-in">
            <option v-for="p in SHARE_PERMISSIONS" :key="p.value" :value="p.value">{{ p.label }}</option>
          </select>
        </label>
        <template v-if="permission !== 'private'">
          <label class="sp-f">
            <span class="sp-l">有效期</span>
            <select v-model="expiry" class="sp-in">
              <option v-for="e in SHARE_EXPIRY_OPTIONS" :key="String(e.value)" :value="e.value">{{ e.label }}</option>
            </select>
          </label>
          <label class="sp-chk">
            <input v-model="confirmed" type="checkbox" />
            已检查，确认无敏感信息
          </label>
          <p class="sp-hint">
            系统不自动检查 · <span class="sp-scope" title="检查范围：密码、密钥、内网地址、个人隐私等不适合外传的内容">检查范围</span>
          </p>
        </template>
        <p v-if="notice" class="sp-note" role="status">{{ notice }}</p>
        <p v-if="error" class="sp-err" role="alert">{{ error }}</p>
        <div class="sp-foot">
          <button type="button" class="sp-go" :disabled="!canGo" @click="create">{{ permission === 'private' ? '设为仅自己' : '生成分享链接' }}</button>
        </div>
      </template>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * Q8 会话分享浮层（板 20261227 Q8 ★ 方案 1，照 ZCode）：顶栏分享图标点开。
 * 分享标题 / 分享内容（全部已完成或挑几轮）/ 访问权限（仅自己 · 凭链接查看 · 凭链接导入并继续）/ 有效期 /
 * 「已检查，确认无敏感信息」→ 生成分享链接；生成后同一浮层显示链接 + 「浏览器查看」「复制链接」。
 * 「仅自己」= 不分享：把这段对话现有的分享停掉。
 * 打开时先查这段对话有没有有效的分享，有就直接显示那条链接（不会重复生成）。
 */
import { computed, onMounted, ref } from 'vue';
import { ElMessage } from 'element-plus';
import IconSpan from '../IconSpan.vue';
import ShareTurnPicker from './ShareTurnPicker.vue';
import {
  DEFAULT_SHARE_EXPIRY_DAYS,
  DEFAULT_SHARE_PERMISSION,
  SHARE_EXPIRY_OPTIONS,
  SHARE_PERMISSIONS,
  buildShareCreatePayload,
  buildShareTurns,
  canCreateShare,
  completedTurnIndexes,
  defaultShareSelection,
  resolveShareLink,
  shareScopeLabel,
  type ShareExpiryDays,
  type SharePermission
} from './shareState';
import {
  createConversationShare,
  listMyShares,
  revokeConversationShare,
  type ConversationShareRow
} from '@/api/smartdock/assistant';

const props = defineProps<{
  conversationId: string | number;
  conversationTitle: string;
  turns: Array<{ id: string; question: string; bufText?: string; phase?: string }>;
}>();

const emit = defineEmits<{
  close: [];
  /** 勾选面板「定位」：宿主把这一轮滚到眼前 */
  locate: [index: number];
}>();

const title = ref('');
const permission = ref<SharePermission>(DEFAULT_SHARE_PERMISSION);
const expiry = ref<ShareExpiryDays>(DEFAULT_SHARE_EXPIRY_DAYS);
const confirmed = ref(false);
const selected = ref<number[]>([]);
const pickerOpen = ref(false);
const submitting = ref(false);
const error = ref('');
const notice = ref('');
const created = ref<{ id: string | number; link: string; permission: string; expiresInDays: ShareExpiryDays } | null>(null);
/** 这段对话现有的分享（打开时查一次；「仅自己」要靠它找到该停哪条） */
let mine: ConversationShareRow[] = [];

const turnOptions = computed(() => buildShareTurns(props.turns));
const completedIndexes = computed(() => completedTurnIndexes(turnOptions.value));
const scopeLabel = computed(() => shareScopeLabel(selected.value.length, completedIndexes.value.length));
const defaultTitle = computed(() => props.conversationTitle || '');
const canGo = computed(() =>
  permission.value === 'private'
    ? !submitting.value
    : canCreateShare({ confirmed: confirmed.value, selectedCount: selected.value.length, submitting: submitting.value })
);
const createdNote = computed(() => {
  if (!created.value) return '';
  const p = SHARE_PERMISSIONS.find((x) => x.value === created.value?.permission)?.label ?? '';
  const e = SHARE_EXPIRY_OPTIONS.find((x) => x.value === created.value?.expiresInDays)?.label ?? '';
  return [p, e ? `${e}后过期` : ''].filter(Boolean).join(' · ');
});

function isActive(row: ConversationShareRow): boolean {
  return !row.revoked && !row.expired && String(row.conversationId) === String(props.conversationId);
}

onMounted(async () => {
  selected.value = defaultShareSelection(turnOptions.value);
  try {
    const body = (await listMyShares({ pageNum: 1, pageSize: 100 })) as unknown as { rows?: ConversationShareRow[] };
    mine = Array.isArray(body?.rows) ? body.rows : [];
    const live = mine.find(isActive);
    if (live) {
      created.value = {
        id: live.id,
        link: resolveShareLink(buildUrl(live.token), live.token, window.location.origin),
        permission: live.permission === 'view' ? 'view' : 'import',
        expiresInDays: expiryDaysOf(live)
      };
    }
  } catch {
    mine = []; // 查不到既有分享不影响新建
  }
});

/** 列表接口不回地址，按本站 /s/令牌 拼（后端创建接口才回 url） */
function buildUrl(token: string): string {
  return `${window.location.origin}/s/${encodeURIComponent(String(token ?? ''))}`;
}

function expiryDaysOf(row: ConversationShareRow): ShareExpiryDays {
  if (!row.expiresAt) return null;
  const days = Math.round((new Date(row.expiresAt).getTime() - new Date(row.createTime ?? row.expiresAt).getTime()) / 86_400_000);
  return ([1, 7, 30, 90] as const).find((d) => d === days) ?? null;
}

function onPick(indexes: number[]) {
  selected.value = [...indexes];
  pickerOpen.value = false;
}

async function create() {
  if (!canGo.value) return;
  error.value = '';
  notice.value = '';
  submitting.value = true;
  try {
    if (permission.value === 'private') {
      const live = mine.filter(isActive);
      for (const row of live) {
        await revokeConversationShare(row.id);
        row.revoked = true;
      }
      notice.value = live.length ? '已设为仅自己可见，之前的链接已失效' : '当前就是仅自己可见';
      return;
    }
    const payload = buildShareCreatePayload({
      conversationId: props.conversationId,
      title: title.value,
      permission: permission.value,
      expiresInDays: expiry.value,
      selectedTurnIndexes: selected.value,
      allCompletedIndexes: completedIndexes.value,
      confirmed: confirmed.value
    });
    if (!payload) return;
    const body = (await createConversationShare(payload)) as unknown as { data?: { id: string | number; token: string; url?: string } };
    const d = body?.data;
    if (!d?.token) {
      error.value = '生成失败，请稍后重试';
      return;
    }
    created.value = {
      id: d.id,
      link: resolveShareLink(d.url, d.token, window.location.origin),
      permission: permission.value,
      expiresInDays: expiry.value
    };
  } catch (e) {
    const err = e as { msg?: unknown; message?: unknown };
    error.value = String(err?.msg || err?.message || '生成失败，请稍后重试');
  } finally {
    submitting.value = false;
  }
}

function selectUrl(e: FocusEvent) {
  (e.target as HTMLInputElement | null)?.select();
}

async function copyLink() {
  const text = created.value?.link ?? '';
  let ok = false;
  try {
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text);
      ok = true;
    }
  } catch {
    ok = false;
  }
  if (!ok) {
    // 局域网 http 没有 Clipboard API，退到 execCommand
    const ta = document.createElement('textarea');
    ta.value = text;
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
  if (ok) {
    ElMessage.success('链接已复制');
  } else {
    ElMessage.warning('复制失败，请手动选中链接复制');
  }
}
</script>

<style lang="scss" scoped>
.share-row {
  display: flex;
  align-items: flex-start;
  gap: 8px;
}

.sp-card {
  display: flex;
  flex-direction: column;
  width: 360px;
  max-width: 100%;
  padding: 16px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
  box-shadow: 0 8px 24px rgb(0 0 0 / 12%);
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-primary);
}

.sp-hd {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.sp-title {
  font-size: var(--dcs-font-md);
  font-weight: 600;
}

.sp-x {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  padding: 0;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--dcs-text-secondary);
  cursor: pointer;

  &:hover {
    background: var(--dcs-bg-fill-light);
    color: var(--dcs-text-primary);
  }
}

.sp-f {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin-bottom: 12px;
}

.sp-l {
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-sm);
}

.sp-in,
.sp-sel {
  width: 100%;
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color);
  color: var(--dcs-text-primary);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  box-sizing: border-box;
}

.sp-in:focus,
.sp-sel:focus-visible {
  outline: none;
  border-color: var(--dcs-color-primary);
}

.sp-sel {
  display: flex;
  align-items: center;
  gap: 6px;
  text-align: left;
  cursor: pointer;

  &:hover {
    border-color: var(--dcs-color-primary);
  }
}

.sp-sel-tx {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.sp-chk {
  display: flex;
  align-items: center;
  gap: 6px;
  cursor: pointer;

  input {
    margin: 0;
    accent-color: var(--dcs-color-primary);
  }
}

.sp-hint,
.sp-note,
.sp-done,
.sp-err {
  margin: 4px 0 0;
  font-size: var(--dcs-font-xs);
  line-height: 18px;
}

.sp-hint,
.sp-note {
  color: var(--dcs-text-placeholder);
}

.sp-scope {
  text-decoration: underline;
  cursor: help;
}

.sp-done {
  display: flex;
  align-items: center;
  gap: 4px;
  color: var(--dcs-text-regular);
  margin: 0 0 8px;
}

.sp-err {
  color: var(--el-color-danger);
}

.sp-link {
  display: flex;
  align-items: center;
  gap: 6px;
}

.sp-url {
  flex: 1 1 auto;
  min-width: 0;
  height: 32px;
  padding: 0 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-fill-light);
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: var(--dcs-font-xs);
  box-sizing: border-box;
}

.sp-copy,
.sp-go,
.sp-view {
  flex: none;
  height: 30px;
  padding: 0 12px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-md);
  background: var(--el-bg-color);
  color: var(--dcs-text-regular);
  font-family: inherit;
  font-size: var(--dcs-font-sm);
  line-height: 28px;
  text-decoration: none;
  cursor: pointer;

  &:hover {
    color: var(--dcs-color-primary);
    border-color: var(--dcs-color-primary);
  }
}

.sp-foot {
  display: flex;
  justify-content: flex-end;
  margin-top: 12px;
}

.sp-go {
  padding: 0 14px;
  border-color: var(--dcs-text-primary);
  background: var(--dcs-text-primary);
  color: var(--el-bg-color);

  &:hover:not(:disabled) {
    opacity: 0.88;
    color: var(--el-bg-color);
    border-color: var(--dcs-text-primary);
  }
  &:disabled {
    border-color: var(--dcs-border-color-light);
    background: var(--dcs-bg-fill-light);
    color: var(--dcs-text-placeholder);
    cursor: not-allowed;
  }
}

@media (max-width: 640px) {
  .share-row {
    flex-direction: column-reverse;
    align-items: stretch;
  }
}
</style>
