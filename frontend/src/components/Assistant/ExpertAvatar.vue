<template>
  <span class="ea" :class="[sizeClass, { 'is-round': round, 'is-paper': tone === 'paper' }]" :style="rootStyle" aria-hidden="true">
    <ProjectIcon v-if="hasIcon" class="ea-icon" :icon="info.value" :size="iconSize" />
    <span v-else class="ea-initial">{{ initial }}</span>
  </span>
</template>

<script setup lang="ts">
/**
 * 专家头像（2026-12-22 专家二期 Q1-1 / Q2-1 / Q3-1）。
 *
 * 专家有合法 icon（表情或 73 个内置 Lucide 图标之一）时显示图标，没有 / 非法时回落
 * 「色块 + 名字首字」（与一期一致）。所有尺寸都显示图标，不按尺寸藏：
 * 图标边长按头像比例 ≈0.55×size 向上取整（16→9 / 24→14 / 28→16 / 36→20 / 44→25）。
 * 值域与 projectIcon.ts 的 classifyProjectIcon / 后端 normalizeIcon 完全一致；
 * lucide 直接复用 ProjectIcon（白字覆盖默认灰，保证在 8 个底色上都可读），emoji 走文本节点。
 * aria-hidden 默认保留，不改变各调用点容器的语义。
 */
import { computed } from 'vue';
import ProjectIcon from './ProjectIcon.vue';
import { classifyProjectIcon } from './projectIcon';
import { expertAvatarBg, expertAvatarSafeColor, expertColorOr, expertInitial, DEFAULT_EXPERT_COLOR } from '@/api/smartdock/assistant/expert';

const props = withDefaults(
  defineProps<{
    name: string;
    color?: string | null;
    icon?: string | null;
    size?: number;
    /** 圆形头像（输入框标签 / 选择器）；默认方块圆角 --dcs-radius-md */
    round?: boolean;
    /** 纸墨风格：低饱和浅底 + 深字（专家页卡片 2026-12-25 Q5 方案二）；默认沿用原样 */
    tone?: 'vivid' | 'paper';
  }>(),
  { color: null, icon: null, size: 36, round: false, tone: 'vivid' }
);

const info = computed(() => classifyProjectIcon(props.icon));
const hasIcon = computed(() => info.value.kind === 'lucide' || info.value.kind === 'emoji');
const initial = computed(() => expertInitial(props.name));
const iconSize = computed(() => Math.ceil(props.size * 0.55));
const sizeClass = computed(() => {
  if (props.size <= 20) return 'ea-xs';
  if (props.size <= 30) return 'ea-sm';
  if (props.size <= 40) return 'ea-md';
  return 'ea-lg';
});
const rootStyle = computed(() => {
  const safe = expertAvatarSafeColor(expertColorOr(props.color, '') || DEFAULT_EXPERT_COLOR);
  return {
    width: `${props.size}px`,
    height: `${props.size}px`,
    background:
      props.tone === 'paper'
        ? `color-mix(in srgb, ${safe} 16%, var(--app-surface, #ffffff))`
        : expertAvatarBg(props.color)
  };
});
</script>

<style lang="scss" scoped>
.ea {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  box-sizing: border-box;
  border-radius: var(--dcs-radius-md);
  color: var(--el-color-white);
  font-weight: 600;
  line-height: 1;
  user-select: none;
  overflow: hidden;

  &.is-round {
    border-radius: 999px;
  }

  /* ProjectIcon 默认灰字（--dcs-text-secondary）；压在彩色底上改成当前白字 */
  :deep(.pico),
  :deep(.pico.is-lucide),
  :deep(.pico.is-default) {
    color: var(--el-color-white);
  }
}

/* 名字首字字号按头像档位落令牌（16→12、24/28→13、36→15、44→20，与一期原值一致） */
.ea-xs {
  font-size: var(--dcs-font-xs);
}
.ea-sm {
  font-size: var(--dcs-font-base);
}
.ea-md {
  font-size: var(--dcs-font-xl);
}
.ea-lg {
  font-size: var(--dcs-font-2xl);
}

.ea-initial {
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.ea.is-paper {
  color: var(--app-text);

  :deep(.pico),
  :deep(.pico.is-lucide),
  :deep(.pico.is-default) {
    color: var(--app-text);
  }
}
</style>
