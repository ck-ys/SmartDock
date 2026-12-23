<template>
  <article
    class="ex-card"
    :class="{ 'is-off': !callable, 'has-check': selectable === true }"
    :data-expert-id="expert.id"
    tabindex="0"
    @click="emit('open', expert)"
    @keydown.enter.self.prevent="emit('open', expert)"
  >
    <label v-if="selectable === true" class="ex-check" @click.stop>
      <input
        type="checkbox"
        :checked="selected === true"
        :disabled="selectDisabled === true"
        :aria-label="`选择 ${expert.name}`"
        @change.stop="emit('toggle-select', expert)"
      />
    </label>
    <div class="ex-head">
      <span class="ex-av" :style="{ background: expertAvatarBg(expert.color) }" aria-hidden="true">{{ expertInitial(expert.name) }}</span>
      <div class="ex-head-tx">
        <b class="ex-name" :title="expert.name">{{ expert.name }}</b>
        <span v-if="metaText" class="ex-meta" :title="metaText">{{ metaText }}</span>
      </div>
    </div>
    <p class="ex-desc" :title="expert.description || ''">{{ expert.description || '暂无简介' }}</p>
    <div v-if="tags.length || isPackage" class="ex-tags" aria-label="标签">
      <template v-if="isPackage">
        <span class="ex-tag ex-tag-pkg" :title="packageTagHint">专家包</span>
        <span v-if="packageStatusTag" class="ex-tag" :class="packageStatusTag.cls">{{ packageStatusTag.text }}</span>
      </template>
      <span v-for="t in tags" :key="t" class="ex-tag" :title="t">{{ t }}</span>
    </div>
    <div class="ex-foot">
      <span class="ex-status" :class="{ off: !isShared }"><i class="ex-dot" aria-hidden="true" />{{ statusText }}</span>
    </div>
    <!-- 批量模式不出「召唤」：勾选框把名字往右挤，按钮会盖住名字；批量时点卡片是勾选，不是召唤（2026-12-22 真机读图） -->
    <button
      v-if="callable && selectable !== true"
      type="button"
      class="ex-call"
      :aria-label="`${callLabel}专家 ${expert.name}`"
      @click.stop="emit('summon', expert)"
    >
      {{ callLabel }} <IconSpan name="arrow-up-right" :size="11" />
    </button>
  </article>
</template>

<script setup lang="ts">
/**
 * 专家卡片（2026-12-21 工单 C；2026-12-22 工单 D 扩展）：
 * 只显示头像色块 + 名称 + 分类 · 来源（预置专家 / 同租户共享）+ 两行简介 + 标签 + 状态；
 * 不显示使用量 / 排名 / 版本号 / 专家 ID / 付费标签。
 * 悬停出「召唤」（成员文案「使用」），手机 / 无悬停设备常驻；停用专家不出按钮。
 * 工单 D：点卡片主体 emit open 打开详情弹窗；管理员批量模式卡片左上出勾选框（selectable / selected / selectDisabled）。
 */
import { computed } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import {
  expertAvatarBg,
  expertCallLabel,
  expertInitial,
  expertSourceLabel,
  expertStatusText,
  isExpertCallable,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';

const props = defineProps<{
  expert: ExpertVo;
  /** 管理员视角（超管或 subagent:edit）：召唤按钮文案「召唤」；成员「使用」 */
  canManage?: boolean;
  /** 批量模式：卡片左上出勾选框 */
  selectable?: boolean;
  selected?: boolean;
  /** 批量模式下当前操作不适用（例如批量停用时的已停用专家） */
  selectDisabled?: boolean;
}>();

const emit = defineEmits<{
  summon: [expert: ExpertVo];
  open: [expert: ExpertVo];
  'toggle-select': [expert: ExpertVo];
}>();

const callable = computed(() => isExpertCallable(props.expert));
const isShared = computed(() => props.expert.publishStatus === 'shared');
const statusText = computed(() => expertStatusText(props.expert.publishStatus));
const isPackage = computed(() => props.expert.sourceKind === 'package');
const packageTagHint = '来自专家包';
/** 专家包专家的状态标签：共享=已审核（绿）；草稿 / 待审核 / 已驳回=草稿（琥珀） */
const packageStatusTag = computed<{ text: string; cls: string } | null>(() => {
  if (!isPackage.value) return null;
  const s = props.expert.publishStatus;
  if (s === 'shared') return { text: '已审核', cls: 'ex-tag-ok' };
  if (s === 'draft' || s === 'pending' || s === 'rejected') return { text: '草稿', cls: 'ex-tag-warn' };
  return null;
});
const metaText = computed(() => {
  const e = props.expert;
  if (e.sourceKind === 'package') {
    const pkgName = typeof e.packageDisplayName === 'string' ? e.packageDisplayName.trim() : '';
    if (!pkgName) return '';
    const ver = typeof e.packageVersion === 'string' ? e.packageVersion.trim().replace(/^[vV]/, '') : '';
    return ver ? `${pkgName} v${ver}` : pkgName;
  }
  return `${(e.category || '').trim() || '未分类'} · ${expertSourceLabel(props.expert)}`;
});
const callLabel = computed(() => expertCallLabel(props.canManage === true));
const tags = computed(() => (Array.isArray(props.expert.tags) ? props.expert.tags.filter(Boolean).slice(0, 4) : []));
</script>

<style lang="scss" scoped>
/* 配色只用工作台现有令牌（--app-* / --el-color-* / --dcs-*），不写字面色值；字号档位内、圆角 2/4/8/12/999。 */
.ex-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  min-height: 168px;
  padding: 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);
  text-align: left;
  cursor: pointer;
  transition:
    border-color 0.15s ease,
    box-shadow 0.15s ease;

  &:hover {
    border-color: var(--app-faint);
    box-shadow: var(--shadow-status-panel);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
  &.is-off {
    background: var(--app-ground);
  }
}

.ex-check {
  position: absolute;
  top: 6px;
  left: 6px;
  z-index: 1;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  cursor: pointer;

  input {
    width: 16px;
    height: 16px;
    margin: 0;
    accent-color: var(--app-text);
    cursor: pointer;

    &:disabled {
      cursor: not-allowed;
      opacity: 0.45;
    }
  }
}
.ex-card.has-check .ex-head {
  padding-left: 22px;
}

.ex-head {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  /* 桌面端不给「召唤」预留位置：它只在悬停时盖到右上角（同模拟图）。常驻右边距会把五列卡片里的
     「分类 · 来源」挤成省略号（2026-12-22 真机）；无悬停档按钮常驻，那边再留（见下方媒体查询） */
}

.ex-av {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  /* 设计稿 10px；令牌档位只认 2/4/8/12/999，取 8px（--dcs-radius-md） */
  border-radius: var(--dcs-radius-md);
  color: var(--el-color-white);
  font-size: 15px;
  font-weight: 600;
  line-height: 1;
  user-select: none;
}

.ex-head-tx {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.ex-name {
  font-size: 14px;
  font-weight: 600;
  line-height: 20px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ex-meta {
  font-size: 12px;
  line-height: 16px;
  color: var(--app-faint);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ex-desc {
  margin: 0;
  min-height: 34px;
  color: var(--app-muted);
  font-size: 13px;
  line-height: 17px;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}

.ex-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  min-width: 0;
}

.ex-tag {
  display: inline-flex;
  align-items: center;
  max-width: 100%;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: 12px;
  line-height: 20px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ex-tag-pkg {
  background: var(--el-color-primary-light-9);
  color: color-mix(in srgb, var(--el-color-primary) 82%, var(--el-text-color-primary));
}
.ex-tag-ok {
  background: var(--el-color-success-light-9);
  color: var(--el-color-success);
}
.ex-tag-warn {
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
}

.ex-foot {
  margin-top: auto;
  padding-top: 4px;
  display: flex;
  align-items: center;
  min-width: 0;
}

.ex-status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
  color: var(--el-color-success);
  font-size: 12px;
  line-height: 16px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;

  &.off {
    color: var(--app-faint);
  }
}

.ex-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
}

.ex-call {
  position: absolute;
  top: 10px;
  right: 10px;
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 24px;
  padding: 0 9px;
  border: 0;
  border-radius: 999px;
  background: var(--app-text);
  color: var(--app-surface);
  font-family: inherit;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.15s ease;

  &:hover {
    opacity: 0.9;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}

/* 悬停 / 键盘聚焦才出「召唤」；触屏或窄屏（无 hover）常驻，触控目标 ≥44px */
.ex-card:hover .ex-call,
.ex-card:focus-within .ex-call {
  opacity: 1;
  pointer-events: auto;
}

/* 桌面端悬停时，名称 / 分类那一列的右缘渐隐：五列卡片里五个字以上的名称会被右上角「召唤」压住，
   硬切像坏字；渐隐让它看起来是给按钮让位（2026-12-22 真机读图）。只对有按钮的卡片、只在悬停时生效，平时名称占满整行。
   批量模式（has-check）没有「召唤」按钮，名称不会被压——所以不渐隐（2026-12-22 真机：批量勾选时悬停，名称无故变淡） */
@media (hover: hover) and (min-width: 641px) {
  .ex-card:not(.is-off):not(.has-check):hover .ex-head-tx,
  .ex-card:not(.is-off):not(.has-check):focus-within .ex-head-tx {
    /* 遮罩色用 currentColor（不透明文字色），不写字面色值——本页在「字面色值已清零」门禁的清单里 */
    -webkit-mask-image: linear-gradient(to right, currentColor calc(100% - 72px), transparent);
    mask-image: linear-gradient(to right, currentColor calc(100% - 72px), transparent);
  }
}

@media (hover: none), (max-width: 640px) {
  .ex-call {
    opacity: 1;
    pointer-events: auto;
    min-height: 44px;
    padding: 0 12px;
  }
  .ex-head {
    /* 常驻的「召唤」有 44px 高，和头像同一行放在右上角；名称与分类另起一行占满卡片宽。
       原来给按钮预留 78px 右边距，两列卡片里名称只剩一个字（2026-12-22 真机） */
    flex-wrap: wrap;
    row-gap: 6px;
    padding-right: 0;
  }
  .ex-head-tx {
    flex: 1 1 100%;
  }
  .ex-check {
    top: 0;
    left: 0;
    width: 44px;
    height: 44px;
  }
  .ex-card.has-check .ex-head {
    padding-left: 38px;
  }
}
</style>
