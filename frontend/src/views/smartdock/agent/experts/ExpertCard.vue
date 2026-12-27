<template>
  <article
    class="ex-card"
    :class="{ 'is-off': !callable, 'has-check': selectable === true, 'is-list': list === true }"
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
      <ExpertAvatar class="ex-av" :name="expert.name" :color="expert.color" :icon="expert.icon" :size="36" tone="paper" />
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
      <!-- 批量模式不出「召唤」：批量时点卡片是勾选，不是召唤（2026-12-22 真机读图） -->
      <button
        v-if="callable && selectable !== true"
        type="button"
        class="ex-call"
        :aria-label="`${callLabel}专家 ${expert.name}`"
        @click.stop="emit('summon', expert)"
      >
        {{ callLabel }} <IconSpan name="arrow-up-right" :size="11" />
      </button>
    </div>
  </article>
</template>

<script setup lang="ts">
/**
 * 专家卡片（2026-12-21 工单 C；2026-12-22 工单 D 扩展）：
 * 只显示头像色块 + 名称 + 分类 · 来源（预置专家 / 同租户共享）+ 两行简介 + 标签 + 状态；
 * 不显示使用量 / 排名 / 版本号 / 专家 ID / 付费标签。
 * 页脚常驻「召唤」（成员文案「使用」），停用专家不出按钮。
 * 工单 D：点卡片主体 emit open 打开详情弹窗；管理员批量模式卡片左上出勾选框（selectable / selected / selectDisabled）。
 */
import { computed } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ExpertAvatar from '@/components/Assistant/ExpertAvatar.vue';
import {
  expertCallLabel,
  expertSourceLabel,
  expertStatusText,
  isExpertCallable,
  type ExpertVo
} from '@/api/smartdock/assistant/expert';

const props = defineProps<{
  expert: ExpertVo;
  /** 管理员视角（超管或 subagent:edit）：召唤按钮文案「召唤」；成员「使用」 */
  canManage?: boolean;
  /** 方案三冷白极简（C7）：列表视图一行一位，卡片横向排布 */
  list?: boolean;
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
/* 配色只用工作台现有令牌（--app-* / --el-color-* / --dcs-*），不写字面色值；字号档位内、圆角 2/4/8/12/999。
   纸墨中性卡片（2026-12-25 设计板 Q5 方案二）：去掉分类封面，头像低饱和，召唤移到卡片右下常驻。 */
.ex-card {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  min-height: 152px;
  padding: 16px;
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
    border-color: var(--app-control);
    box-shadow: var(--shadow-status-panel);
  }
  &:focus-visible {
    outline: 2px solid var(--app-text);
    outline-offset: 2px;
  }
  &.is-off {
    background: var(--app-raised);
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
  min-height: 38px;
  color: var(--app-muted);
  font-size: 13px;
  line-height: 19px;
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
  padding: 0 8px;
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
  background: var(--app-raised);
  color: var(--app-muted);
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
  justify-content: space-between;
  gap: 8px;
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
  flex: none;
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
  transition: opacity 0.15s ease;

  &:hover {
    opacity: 0.9;
  }
  &:focus-visible {
    outline: 2px solid var(--app-text);
    outline-offset: 2px;
  }
}

@media (hover: none), (max-width: 640px) {
  .ex-call {
    min-height: 44px;
    padding: 0 12px;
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

/* 方案三 · 冷白极简列表视图（2026-12-26 C7）：一行一位专家，横向排布头像 / 名称+分类来源 / 简介 / 标签 / 状态 / 召唤。
   外框与行间细线由专家页 .ex-grid.is-list 容器画，卡片自身去框；保留批量勾选、停用灰显、召唤常驻与长文本省略。 */
.ex-card.is-list {
  display: grid;
  grid-template-columns: minmax(0, 1.1fr) minmax(0, 1.6fr) minmax(0, 0.9fr) minmax(max-content, auto);
  grid-template-areas: 'head desc tags foot';
  align-items: center;
  column-gap: 12px;
  row-gap: 4px;
  min-height: 0;
  padding: 12px 14px;
  border: 0;
  border-radius: unset;
  border-bottom: 1px solid var(--app-rule);
  background: var(--app-surface);
  box-shadow: none;
}
.ex-card.is-list:last-child {
  border-bottom: 0;
}
.ex-card.is-list:hover {
  border-color: var(--app-rule);
  box-shadow: none;
  background: var(--app-raised);
}
.ex-card.is-list.is-off {
  background: var(--app-raised);
}
.ex-card.is-list > .ex-head {
  grid-area: head;
}
.ex-card.is-list .ex-desc {
  grid-area: desc;
  min-height: 0;
  -webkit-line-clamp: 1;
}
.ex-card.is-list .ex-tags {
  grid-area: tags;
  flex-wrap: nowrap;
  overflow: hidden;
}
.ex-card.is-list .ex-tag:not(.ex-tag-ok):not(.ex-tag-warn) {
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-surface);
}
.ex-card.is-list .ex-foot {
  grid-area: foot;
  margin-top: 0;
  padding-top: 0;
  /* 页脚列按内容最小宽保底：状态文字 + 召唤按钮不被前三列挤成窄条（1000px 容器探针：原来曾挤到 12px） */
  flex-shrink: 0;
  min-width: max-content;
  white-space: nowrap;
}
.ex-card.is-list .ex-check {
  top: 50%;
  left: 4px;
  transform: translateY(-50%);
}
.ex-card.is-list.has-check {
  padding-left: 38px;
}
.ex-card.is-list.has-check > .ex-head {
  padding-left: 0;
}

@media (max-width: 960px) {
  .ex-card.is-list {
    grid-template-columns: minmax(0, 1fr) auto;
    grid-template-areas:
      'head foot'
      'desc desc'
      'tags tags';
  }
  /* 堆叠后卡片变高，勾选框不再按整卡垂直居中（那会落到简介行旁边），改为与标题行居中对齐（12px 上内边距 + 38px 标题行 → 中心 31px，24px 框 → top 19px） */
  .ex-card.is-list .ex-check {
    top: 19px;
    transform: none;
  }
}

@media (max-width: 640px) {
  .ex-card.is-list {
    grid-template-columns: minmax(0, 1fr);
    grid-template-areas:
      'head'
      'desc'
      'tags'
      'foot';
    padding: 12px;
  }
  .ex-card.is-list .ex-check {
    /* 手机档触控热区 44px：与标题行居中对齐 → 31 - 22 = 9px */
    top: 9px;
    left: 0;
  }
  .ex-card.is-list.has-check {
    padding-left: 50px;
  }
}

/* 2026-12-26 第三轮审查 P2-2：触屏设备（hover: none）宽于 640px 时，上面的通用媒体块已把勾选框放大到 44×44，
   但列表几何的基础值（left 4 / padding-left 38 / 堆叠 top 19）是按 24px 框算的——
   44px 框右缘 48 压住文字列 10px，641–960 档中心还比标题行低 10px。这里按 44px 重算，与 ≤640 手机档同一组数。 */
@media (hover: none) {
  .ex-card.is-list .ex-check {
    left: 0;
  }
  .ex-card.is-list.has-check {
    padding-left: 50px;
  }
}
@media (hover: none) and (max-width: 960px) {
  .ex-card.is-list .ex-check {
    /* 堆叠 + 44px 框：与标题行居中对齐 → 31 - 22 = 9px（同 ≤640 手机档） */
    top: 9px;
    transform: none;
  }
}
</style>
