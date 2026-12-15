<template>
  <!-- 会话页（compact）：输入框已收起，在它原来的位置给一条说明——不留一个没有解释的空底栏 -->
  <div v-if="compact" class="nmg-compact" role="status">
    <div class="nmg-c-bar">
      <span class="nmg-tile sm" aria-hidden="true"><IconSpan name="bot" :size="16" /></span>
      <div class="nmg-c-text">
        <b class="nmg-c-title">{{ NO_MODEL_TITLE }}</b>
        <span class="nmg-c-sub">{{ NO_MODEL_THREAD_SUB }}</span>
      </div>
      <div class="nmg-acts">
        <button
          v-for="b in buttons"
          :key="b.key"
          class="nmg-btn"
          :class="{ dark: b.dark, sm: compact }"
          type="button"
          @click="emit(b.key)"
        >
          <IconSpan v-if="b.icon" :name="b.icon" :size="13" /> {{ b.label }}
        </button>
      </div>
    </div>
  </div>

  <div v-else class="nmg">
    <span class="nmg-tile" aria-hidden="true"><IconSpan name="bot" :size="22" /></span>
    <h1 class="nmg-h1">{{ NO_MODEL_TITLE }}</h1>
    <p class="nmg-sub">{{ NO_MODEL_SUB }}</p>

    <!-- 三步与落地页同一句话；当前卡在第 2 步 -->
    <ol class="nmg-steps" aria-label="开始使用的前置步骤">
      <li v-for="(s, i) in NO_MODEL_STEPS" :key="s" :class="{ cur: i === 1 }">
        <span class="nmg-num">{{ i + 1 }}</span>{{ s }}
      </li>
    </ol>

    <div class="nmg-acts">
      <button
        v-for="b in buttons"
        :key="b.key"
        class="nmg-btn"
        :class="{ dark: b.dark, sm: compact }"
        type="button"
        @click="emit(b.key)"
      >
        <IconSpan v-if="b.icon" :name="b.icon" :size="13" /> {{ b.label }}
      </button>
    </div>
    <p class="nmg-hint">{{ actions.hint }}</p>
  </div>
</template>

<script setup lang="ts">
/**
 * 没接入模型时的进门引导（平台转向 STEP 3，2026-12-14）。
 *
 * 新单位建出来就是没模型的（provisioning 不灌业务种子）；此前进门页不看 modelConfigured，
 * 给的是一个发不出去的空输入框。这里换成：一句说明 + 三步 + 该给谁的动作。
 * 文案与按钮归属是纯函数（modelGate.ts），本组件只负责摆。
 *
 * compact：打开着旧会话时用——空态那块大卡放不进会话页底部，输入框原位换成一条说明 + 同一组按钮
 * （2026-12-14 活体取证：旧会话 + 没模型 = 输入框收起、页面上一句解释都没有）。
 */
import { computed } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { NO_MODEL_STEPS, NO_MODEL_SUB, NO_MODEL_THREAD_SUB, NO_MODEL_TITLE, noModelActions } from './modelGate';

const props = defineProps<{ canConfigure: boolean; canEnterBackend: boolean; compact?: boolean }>();
/* 三个事件写成一份联合签名（不是三条重载）：按钮列表是 v-for 出来的，按变量名 emit 时重载形式过不了类型检查 */
const emit = defineEmits<{ (e: 'configure' | 'backend' | 'refresh'): void }>();

const actions = computed(() => noModelActions({ canConfigure: props.canConfigure, canEnterBackend: props.canEnterBackend }));

/** 两种形态共用同一组按钮：主按钮（去接入 / 先进后台，看谁能接）+「我已配好，刷新」 */
const buttons = computed(() => {
  const list: Array<{ key: 'configure' | 'backend' | 'refresh'; label: string; icon: string; dark: boolean }> = [];
  if (actions.value.primary === 'configure') {
    list.push({ key: 'configure', label: '去接入模型', icon: 'zap', dark: true });
  } else if (actions.value.primary === 'backend') {
    list.push({ key: 'backend', label: '先进企业后台', icon: 'arrow-up-right', dark: true });
  }
  list.push({ key: 'refresh', label: '我已配好，刷新', icon: '', dark: false });
  return list;
});
</script>

<style lang="scss" scoped>
.nmg {
  width: 100%;
  max-width: var(--dcs-col-max, 672px);
  margin-inline: auto;
  padding: 0 24px;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
  font-size: 14px;
}
.nmg-tile {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 44px;
  height: 44px;
  margin-bottom: 14px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  color: var(--text);
}
.nmg-h1 {
  margin: 0;
  /* 与工作台进门主标题同档（34px 展示级；暖纸两套由 theme-palettes 挂衬线，冷灰保持无衬线） */
  font-size: var(--dcs-font-display);
  line-height: 44px;
  font-weight: 500;
  letter-spacing: -0.02em;
}
.nmg-sub {
  margin: 8px 0 0;
  /* 540：这句副标题一行放得下（460 时末尾「址。」两个字单独掉到第二行，1440 真机实见） */
  max-width: 540px;
  font-size: 14px;
  line-height: 20px;
  color: var(--mut);
}
.nmg-steps {
  margin: 20px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  font-size: 13px;
  color: var(--mut);

  li {
    display: inline-flex;
    align-items: center;
    gap: 6px;
    height: 32px;
    padding: 0 12px 0 6px;
    border: 1px solid var(--bd);
    /* 与同页技能 chip 同一圆角档（8px），不再和 999px 胶囊混用 */
    border-radius: 8px;
    background: var(--panel);

    &.cur {
      color: var(--text);
      border-color: var(--text);
    }
  }
}
.nmg-num {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 999px;
  color: var(--faint);
  font-size: 12px;
  line-height: 1;

  .cur & {
    background: var(--acc);
    color: var(--acc-txt);
  }
}
.nmg-acts {
  margin-top: 24px;
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
}
.nmg-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 16px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text);
  font-family: inherit;
  font-size: 14px;
  cursor: pointer;

  &:hover {
    border-color: var(--text);
  }
  &:focus-visible {
    outline: 2px solid var(--text);
    outline-offset: 2px;
  }
  &.dark {
    border-color: var(--acc);
    background: var(--acc);
    color: var(--acc-txt);
  }
}
.nmg-hint {
  margin: 12px 0 0;
  font-size: 13px;
  line-height: 18px;
  color: var(--faint);
}

/* ---- 会话页紧凑形态：坐在输入框原来的页脚带位置（同内边距、同列宽、同底色） ---- */
.nmg-compact {
  padding: 8px 24px 12px;
  background: var(--el-fill-color-light, #f5f5f5);
}
.nmg-c-bar {
  max-width: var(--dcs-col-max, 672px);
  margin: 0 auto;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 10px 12px 10px 14px;
  border: 1px solid var(--bd, var(--el-border-color));
  border-radius: 12px;
  background: var(--panel, var(--el-bg-color));
}
.nmg-tile.sm {
  flex: none;
  width: 32px;
  height: 32px;
  margin-bottom: 0;
  border-radius: 8px;
}
.nmg-c-text {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 2px;
}
.nmg-c-title {
  font-size: 14px;
  line-height: 20px;
  font-weight: 500;
  color: var(--text, var(--el-text-color-primary));
}
.nmg-c-sub {
  font-size: 13px;
  line-height: 18px;
  color: var(--mut, var(--el-text-color-regular));
}
.nmg-c-bar .nmg-acts {
  margin-top: 0;
  justify-content: flex-end;
}
.nmg-btn.sm {
  height: 32px;
  padding: 0 12px;
}
@media (max-width: 992px) {
  .nmg-h1 {
    font-size: 20px;
    line-height: 26px;
  }
}
@media (max-width: 600px) {
  .nmg-c-bar {
    flex-wrap: wrap;
  }
  .nmg-c-bar .nmg-acts {
    width: 100%;
  }
}
</style>
