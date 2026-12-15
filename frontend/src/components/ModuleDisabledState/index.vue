<template>
  <div class="mds" :class="{ 'mds-compact': compact }" role="status" aria-live="polite">
    <span class="mds-ico"><IconSpan :name="meta?.icon || 'lock'" :size="compact ? 14 : 18" /></span>
    <div class="mds-body">
      <b class="mds-title">功能未开启</b>
      <p class="mds-desc">{{ desc }}</p>
      <div class="mds-acts">
        <button v-if="canEdit" class="mds-btn mds-btn-primary" type="button" @click="goModules">去业务模块开启</button>
        <template v-else>
          <span class="mds-hint">由 owner 或平台管理员开启</span>
          <button class="mds-btn" type="button" @click="copyRequest">复制申请话术</button>
        </template>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 内联空态「功能未开启」（工单 F1 §3.5）：模块关着时全站业务页复用。
 * 只负责显示与两句动作——owner 去目录页开，成员复制申请话术；状态从 useModuleStore 读。
 */
import { computed, onMounted } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useModuleStore } from '@/store/modules/module';
import { moduleMetaOf, requestText } from '@/api/smartdock/module/moduleMeta';
import { copyText } from './copyText';

const props = defineProps<{ moduleKey?: string; compact?: boolean }>();

const router = useRouter();
const moduleStore = useModuleStore();

const meta = computed(() => moduleMetaOf(props.moduleKey));
const canEdit = computed(() => moduleStore.catalog?.canEdit === true);
const desc = computed(() => {
  const base = meta.value?.summary || '这个功能属于一个没开启的业务模块。';
  return meta.value?.disabledNote ? `${base} ${meta.value.disabledNote}` : base;
});

onMounted(() => {
  // 单飞：目录已经在别的页面拉过就直接复用；失败也不影响空态显示
  void moduleStore.fetch();
});

function goModules() {
  router.push('/agent/modules');
}

async function copyRequest() {
  const text = requestText(meta.value?.shortLabel || '这个');
  const ok = await copyText(text);
  if (ok) {
    ElMessage.success('已复制，发给 owner 即可');
  } else {
    ElMessage.warning(`复制没成功，请手动复制：${text}`);
  }
}
</script>

<style lang="scss" scoped>
.mds {
  --mds-bd: #e6e8ec;
  --mds-bg: #ffffff;
  --mds-text: #1f2328;
  --mds-mut: #6b7078;
  --mds-faint: #9aa0a8;
  --mds-fill: #eef0f3;
  --mds-acc: #1f2328;
  --mds-acc-txt: #ffffff;
  box-sizing: border-box;
  display: flex;
  gap: 12px;
  align-items: flex-start;
  width: 100%;
  max-width: 460px;
  padding: 20px;
  border: 1px solid var(--mds-bd);
  border-radius: 8px;
  background: var(--mds-bg);
  color: var(--mds-text);
  /* 图标、标题、说明、动作一律左对齐：403 页容器是居中排版，不写死会被带成「字居中、图标和按钮靠左」
     （2026-12-14 真机目检） */
  text-align: left;
  font-size: 13px;
  line-height: 1.5;
}
html.dark .mds {
  --mds-bd: #2b2d31;
  --mds-bg: #191b1e;
  --mds-text: #e9ebee;
  --mds-mut: #9ba1a9;
  --mds-faint: #7c828a;
  --mds-fill: #2a2d31;
  --mds-acc: #e9ebee;
  --mds-acc-txt: #17191c;
}

.mds-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: 8px;
  background: var(--mds-fill);
  color: var(--mds-mut);
}

.mds-body {
  min-width: 0;
  flex: 1;
}

.mds-title {
  display: block;
  font-size: 14px;
  font-weight: 600;
}

.mds-desc {
  margin: 4px 0 0;
  color: var(--mds-mut);
  font-size: 12px;
}

.mds-acts {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
}

.mds-hint {
  color: var(--mds-faint);
  font-size: 12px;
}

.mds-btn {
  height: 28px;
  padding: 0 12px;
  border: 1px solid var(--mds-bd);
  border-radius: 8px;
  background: transparent;
  color: var(--mds-text);
  font-size: 12px;
  cursor: pointer;
}
.mds-btn:hover {
  background: var(--mds-fill);
}
.mds-btn-primary {
  border-color: var(--mds-acc);
  background: var(--mds-acc);
  color: var(--mds-acc-txt);
}
.mds-btn-primary:hover {
  background: var(--mds-acc);
  opacity: 0.9;
}

/* 卡片里的小块：横排、更紧 */
.mds-compact {
  max-width: none;
  align-items: center;
  padding: 10px 12px;
}
.mds-compact .mds-ico {
  width: 26px;
  height: 26px;
  border-radius: 8px;
}
.mds-compact .mds-title {
  font-size: 13px;
}
.mds-compact .mds-desc {
  margin-top: 2px;
}
.mds-compact .mds-acts {
  margin-top: 8px;
}
</style>
