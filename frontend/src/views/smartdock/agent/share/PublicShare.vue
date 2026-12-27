<template>
  <main class="ps-page">
    <article class="ps-card" aria-labelledby="ps-title">
      <header class="ps-hd">
        <h1 id="ps-title">{{ share ? share.title : '分享的对话' }}</h1>
        <p v-if="share && (share.ownerNickname || expiryText)" class="ps-meta">
          <span v-if="share.ownerNickname">{{ share.ownerNickname }} 分享</span>
          <span v-if="share.ownerNickname && expiryText"> · </span>
          <span v-if="expiryText">{{ expiryText }}</span>
        </p>
      </header>

      <div v-if="loading" class="ps-state">正在打开…</div>
      <div v-else-if="failure" class="ps-state ps-bad" role="alert">
        <IconSpan name="warn" :size="14" />
        <span>{{ failure }}</span>
      </div>
      <template v-else-if="share">
        <ol v-if="share.turns.length" class="ps-turns">
          <li
            v-for="(t, i) in share.turns"
            :key="`${t.index}-${t.role}-${i}`"
            class="ps-turn"
            :class="t.role === 'user' ? 'is-user' : 'is-ai'"
          >
            <div v-if="t.role === 'user'" class="ps-q">{{ t.content }}</div>
            <div v-else class="ps-a md-body" v-html="renderMd(t.content, { static: true })"></div>
          </li>
        </ol>
        <div v-else class="ps-state">这段分享没有可显示的内容</div>

        <footer v-if="canImport" class="ps-ft">
          <button type="button" class="ps-btn" :disabled="importing" @click="doImport">
            {{ importing ? '正在导入…' : '导入并继续' }}
          </button>
          <p class="ps-hint">{{ loggedIn ? '把这段对话复制成你的新会话，接着往下问；原分享不受影响。' : '登录后把这段对话复制成你的新会话，接着往下问；原分享不受影响。' }}</p>
          <p v-if="importError" class="ps-err" role="alert">{{ importError }}</p>
        </footer>
      </template>
    </article>
  </main>
</template>

<script setup lang="ts">
/**
 * 会话分享公开只读页（2026-12-27 对齐 ZCode 板 Q8 ★ 方案 1）：/s/:token，拿到链接的人免登可看。
 * - 不收录：本页挂 noindex meta（后端接口另有 X-Robots-Tag: noindex）；离开页面时摘掉，不影响别的页
 * - 撤销 / 过期 / 不存在统一一句话，不告诉对方是哪种
 * - 「导入并继续」只有「凭链接导入并继续」的分享才有：没登录先去登录再回来；登录后复制成新会话并打开
 */
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { renderMd } from '@/components/Assistant/md';
import { publicShareCanImport } from '@/components/Assistant/share/shareState';
import { getPublicShare, importPublicShare, type PublicShareVo } from '@/api/smartdock/assistant';
import { getToken } from '@/utils/auth';

const route = useRoute();
const router = useRouter();
const loading = ref(true);
const failure = ref('');
const share = ref<PublicShareVo | null>(null);
const importing = ref(false);
const importError = ref('');
/** DSFlash D-18：已登录时提示不再写「登录后」（初始读一次、挂载后再对一次） */
const loggedIn = ref(!!getToken());

const token = computed(() => String(route.params.token ?? '').trim());
const canImport = computed(() => !!share.value && publicShareCanImport(share.value.permission));
const expiryText = computed(() => {
  const at = share.value?.expiresAt;
  if (!at) return '';
  const text = fmt(at);
  return text ? `链接 ${text} 前有效` : '';
});

function fmt(value: string): string {
  const d = new Date(value);
  if (Number.isNaN(d.getTime())) return '';
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

async function load() {
  loading.value = true;
  failure.value = '';
  share.value = null;
  importError.value = '';
  const current = token.value;
  if (!current) {
    loading.value = false;
    failure.value = '分享链接不存在或已失效';
    return;
  }
  try {
    const body = (await getPublicShare(current)) as unknown as { data?: PublicShareVo | null };
    if (current !== token.value) return; // 地址已换成别的分享：旧结果丢弃
    const data = body?.data;
    if (!data || !Array.isArray(data.turns)) {
      failure.value = '分享链接不存在或已失效';
    } else {
      share.value = data;
    }
  } catch {
    if (current !== token.value) return;
    failure.value = '分享链接不存在或已失效';
  } finally {
    if (current === token.value) loading.value = false;
  }
}

async function doImport() {
  if (importing.value) return;
  importError.value = '';
  if (!getToken()) {
    // 没登录：先去登录，登录完回到这一页再点一次
    void router.push({ path: '/login', query: { redirect: route.fullPath } });
    return;
  }
  importing.value = true;
  try {
    const body = (await importPublicShare(token.value)) as unknown as {
      data?: { conversationId?: string | number; threadId?: string };
    };
    const data = body?.data;
    if (!data?.threadId) {
      importError.value = '导入结果缺少会话信息，请刷新后再试';
      return;
    }
    ElMessage.success('已导入，正在打开');
    await router.push({ path: '/agent', query: { thread: data.threadId } });
  } catch (e) {
    const err = e as { msg?: unknown; message?: unknown };
    importError.value = String(err?.msg || err?.message || '导入失败，请稍后重试');
  } finally {
    importing.value = false;
  }
}

/* noindex：只在本页挂着；全局没有 robots meta，离开时摘掉即可 */
let robotsMeta: HTMLMetaElement | null = null;
function mountNoindex() {
  if (robotsMeta) return;
  robotsMeta = document.createElement('meta');
  robotsMeta.name = 'robots';
  robotsMeta.content = 'noindex, nofollow';
  document.head.appendChild(robotsMeta);
}
function unmountNoindex() {
  robotsMeta?.remove();
  robotsMeta = null;
}

watch(token, (t, old) => {
  if (t && t !== old) void load();
});

onMounted(() => {
  loggedIn.value = !!getToken();
  mountNoindex();
  void load();
});
onBeforeUnmount(unmountNoindex);
</script>

<style lang="scss" scoped>
.ps-page {
  --ps-page: #f5f6f8;
  --ps-panel: #ffffff;
  --ps-ink: #1f2329;
  --ps-ink-2: #646a73;
  --ps-ink-3: #8f959e;
  --ps-line: #e5e6eb;
  --ps-user: #eef3ff;
  --ps-user-line: #c9d8ff;
  --ps-acc: #1f2329;
  --ps-bad-bg: #fef1f1;
  --ps-bad: #d03050;
  min-height: 100vh;
  min-height: 100svh;
  padding: 32px 16px 48px;
  display: flex;
  justify-content: center;
  align-items: flex-start;
  background: var(--ps-page);
  color: var(--ps-ink);
  font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', 'PingFang SC', 'Microsoft YaHei', sans-serif;
}

.ps-card {
  width: 100%;
  max-width: 760px;
  padding: 24px 24px 20px;
  border: 1px solid var(--ps-line);
  border-radius: 12px;
  background: var(--ps-panel);
}

.ps-hd h1 {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  line-height: 28px;
  overflow-wrap: anywhere;
}

.ps-meta {
  margin: 6px 0 0;
  font-size: 12px;
  line-height: 18px;
  color: var(--ps-ink-3);
}

.ps-state {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 20px;
  padding: 12px;
  border-radius: 8px;
  background: var(--ps-page);
  font-size: 14px;
  line-height: 22px;
  color: var(--ps-ink-2);
}

.ps-bad {
  background: var(--ps-bad-bg);
  color: var(--ps-bad);
}

.ps-turns {
  margin: 20px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 14px;
}

.ps-turn {
  display: flex;
  flex-direction: column;

  &.is-user {
    align-items: flex-end;
  }
}

.ps-q {
  max-width: 86%;
  padding: 10px 13px;
  border: 1px solid var(--ps-user-line);
  border-radius: 12px 4px 12px 12px;
  background: var(--ps-user);
  font-size: 14px;
  line-height: 1.65;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.ps-a {
  font-size: 14px;
  line-height: 1.7;
  overflow-wrap: anywhere;

  :deep(pre) {
    padding: 10px 12px;
    border-radius: 8px;
    background: var(--ps-page);
    overflow-x: auto;
    font-size: 13px;
  }
  :deep(code) {
    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  }
  :deep(table) {
    border-collapse: collapse;
    font-size: 13px;
  }
  :deep(.tbl) {
    margin: 10px 0;
    max-width: 100%;
  }
  :deep(.tbl-scroll) {
    overflow-x: auto;
    max-width: 100%;
  }
  :deep(th),
  :deep(td) {
    padding: 4px 8px;
    border: 1px solid var(--ps-line);
    text-align: left;
  }
  :deep(.cc) {
    margin: 10px 0;
  }
  :deep(.cc-bar) {
    padding: 4px 10px;
    border: 1px solid var(--ps-line);
    border-bottom: 0;
    border-top-left-radius: 8px;
    border-top-right-radius: 8px;
    background: var(--ps-page);
    font-size: 12px;
    line-height: 18px;
    color: var(--ps-ink-2);
  }
  :deep(.cc pre) {
    margin-top: 0;
    border-bottom-left-radius: 8px;
    border-bottom-right-radius: 8px;
  }
  :deep(img) {
    max-width: 100%;
  }
}

.ps-ft {
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid var(--ps-line);
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 12px;
}

.ps-btn {
  height: 34px;
  padding: 0 16px;
  border: 1px solid var(--ps-acc);
  border-radius: 8px;
  background: var(--ps-acc);
  color: #fff;
  font-family: inherit;
  font-size: 14px;
  cursor: pointer;

  &:hover:not(:disabled) {
    opacity: 0.88;
  }
  &:disabled {
    opacity: 0.6;
    cursor: not-allowed;
  }
}

.ps-hint,
.ps-err {
  margin: 0;
  flex-basis: 100%;
  font-size: 12px;
  line-height: 18px;
  color: var(--ps-ink-3);
}

.ps-err {
  color: var(--ps-bad);
}
</style>
