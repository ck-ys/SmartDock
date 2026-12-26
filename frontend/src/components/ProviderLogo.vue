<template>
  <!-- 厂商真标（2026-12-16 Q2 照 ZCode 厂商目录补齐）：收录的厂商用 ZCode 仓库同款原图，
       未收录（百度千帆 / 腾讯混元 / 讯飞星火 / Magpie / 自定义 / 未知）用同款通用「包裹」图标兜底，不留破图 -->
  <img v-if="iconSrc" class="plogo" :class="{ 'plogo-sm': size <= 18 }" :src="iconSrc" alt="" aria-hidden="true" :style="boxStyle" />
  <span v-else class="plogo plogo-pkg" :class="{ 'plogo-sm': size <= 18 }" :style="boxStyle" aria-hidden="true">
    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round">
      <path d="m12 3 8 4.5v9L12 21l-8-4.5v-9L12 3Z" />
      <path d="m4 7.5 8 4.5 8-4.5" />
      <path d="M12 12v9" />
    </svg>
  </span>
</template>

<script setup lang="ts">
/**
 * 厂商标图标（R1 厂商中心；2026-12-13 从 views/smartdock/ai-config 移到 components，助手模型选择器复用）。
 * 2026-12-16 Q2：图源统一切到 ZCode 仓库 packages/ui/src/assets/provider-icons（Apache-2.0，原图实拷到
 * assets/icons/providers/zcode/）；ZCode 没有的 4 家（百度千帆 / 腾讯混元 / 讯飞星火 / Magpie）按 ZCode 同款做法
 * 用通用包裹图标兜底，不再自行生成品牌标。
 * 尺寸口径：左栏导航 26 / 详情头 40 / 下拉菜单 16。
 */
import { computed } from 'vue';
import { useRoute } from 'vue-router';
import { useSettingsStore } from '@/store/modules/settings';
import { isDarkForPath } from '@/utils/theme';
import deepseekPng from '@/assets/icons/providers/zcode/model-provider-deepseek.png';
import qwenPng from '@/assets/icons/providers/zcode/model-provider-alibaba-cloud.png';
import zhipuSvg from '@/assets/icons/providers/zcode/logo-bigmodel.svg';
import siliconPng from '@/assets/icons/providers/zcode/model-provider-siliconflow.png';
import kimiPng from '@/assets/icons/providers/zcode/model-provider-moonshot-kimi.png';
import openaiPng from '@/assets/icons/providers/zcode/model-provider-openai.png';
import opencodeLight from '@/assets/icons/providers/zcode/model-provider-opencode-light.svg';
import opencodeDark from '@/assets/icons/providers/zcode/model-provider-opencode-dark.svg';
import stepfunPng from '@/assets/icons/providers/zcode/model-provider-stepfun.png';
import openrouterLight from '@/assets/icons/providers/zcode/model-provider-openrouter-light.svg';
import openrouterDark from '@/assets/icons/providers/zcode/model-provider-openrouter-dark.svg';
import minimaxPng from '@/assets/icons/providers/zcode/model-provider-minimax.png';
import anthropicPng from '@/assets/icons/providers/zcode/model-provider-anthropic.png';
import xaiPng from '@/assets/icons/providers/zcode/model-provider-xai.png';
import volcenginePng from '@/assets/icons/providers/zcode/model-provider-volcengine.png';
import xiaomiMimoPng from '@/assets/icons/providers/zcode/model-provider-xiaomi-mimo.png';
import tencentCloudPng from '@/assets/icons/providers/zcode/model-provider-tencent-cloud.png';

/** 浅色/深色通用图标（ZCode 均有单套；OpenRouter / OpenCode 两套） */
const ICONS: Record<string, string> = {
  DEEPSEEK: deepseekPng,
  QWEN: qwenPng,
  ZHIPU: zhipuSvg,
  SILICONFLOW: siliconPng,
  KIMI: kimiPng,
  OPENAI: openaiPng,
  OPENCODE: opencodeLight,
  STEPFUN: stepfunPng,
  OPENROUTER: openrouterLight,
  ANTHROPIC: anthropicPng,
  XAI: xaiPng,
  VOLCENGINE: volcenginePng,
  XIAOMI_MIMO: xiaomiMimoPng,
  TENCENT_TOKENHUB: tencentCloudPng,
  MINIMAX: minimaxPng
};

/** 深色主题下用深色版原图（与 ZCode ProviderLogo.resolveBuiltinProviderLogoAsset 同规则） */
const DARK_ICONS: Record<string, string> = {
  OPENCODE: opencodeDark,
  OPENROUTER: openrouterDark
};

const props = withDefaults(defineProps<{ provider: string; size?: number }>(), { size: 26 });
const settingsStore = useSettingsStore();
const route = useRoute();

const key = computed(() => (props.provider || '').toUpperCase());
// /agent 的有效明暗由工作台主题决定，不能只看全局 settingsStore.dark；
// 否则原版深色 + 全局浅色时 OpenCode / OpenRouter 的浅色图标会压在深色卡片上近不可见（反之亦然）。
const iconSrc = computed(() => {
  const dark = isDarkForPath(route?.path || '', settingsStore.workbenchTheme, settingsStore.dark);
  return (dark ? DARK_ICONS[key.value] || ICONS[key.value] : ICONS[key.value]) || '';
});
const boxStyle = computed(() => ({
  width: `${props.size}px`,
  height: `${props.size}px`
}));
</script>

<style scoped lang="scss">
.plogo {
  flex: none;
  object-fit: contain;
  border-radius: var(--app-control-radius);
  background: var(--app-surface);
  border: 1px solid var(--app-rule);
  padding: 2px;
  &.plogo-sm {
    border-radius: var(--el-border-radius-small);
    padding: 1px;
  }
}
.plogo-pkg {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  padding: 4px;
  color: var(--app-muted);
  box-sizing: border-box;
  svg {
    width: 100%;
    height: 100%;
  }
  &.plogo-sm {
    padding: 2px;
  }
}
</style>
