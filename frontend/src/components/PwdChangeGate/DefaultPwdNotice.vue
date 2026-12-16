<template>
  <div v-if="visible || confirming" class="dpn" :class="{ confirming }" role="status" aria-live="polite">
    <template v-if="confirming">
      <span class="dpn-tx dpn-cf-tx">已关闭提醒。下次登录还提醒你吗？</span>
      <button ref="keepBtn" type="button" class="dpn-act" @click="onKeepRemind">继续提醒</button>
      <button type="button" class="dpn-act" @click="onNeverRemind">以后不再提醒</button>
    </template>
    <template v-else>
      <IconSpan name="warn" :size="14" />
      <span class="dpn-tx">你的账号还在用默认密码，建议现在就换一个。</span>
      <button type="button" class="dpn-act" @click="goChange">去修改</button>
      <button type="button" class="dpn-x" aria-label="关闭提醒" title="关闭提醒" @click="onClose">×</button>
    </template>
  </div>
</template>

<script setup lang="ts">
/**
 * 默认密码软提示（平台转向 B5，2026-12-14）：老账号还在用出厂默认密码时，登录接口会带
 * `defaultPwdPrompt: true`（按密码哈希比对认出来的）。只是提醒、不拦路——区别于强制改密门
 * `PwdChangeGate`（首装 owner / 管理员建的成员 / 被重置过密码的账号才强制）。
 * 两个产品各挂一条（智能体工作台顶栏下、旧后台内容区顶上），样式只用 Element 令牌，两边都跟主题。
 * 显隐判断是 showDefaultPwdNotice（纯函数）——工作台壳要用同一个判断扣高度。
 */
import { computed, nextTick, ref } from 'vue';
import { useRouter } from 'vue-router';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useUserStore } from '@/store/modules/user';
import { showDefaultPwdNotice } from './pwdChangeFlag';

const router = useRouter();
const userStore = useUserStore();

const visible = computed(() => showDefaultPwdNotice(userStore));
/** Q9-1：点 × 先默认按「本次登录不再提醒」关闭，再原地问下次登录是否还提醒 */
const confirming = ref(false);
const keepBtn = ref<HTMLButtonElement | null>(null);
/** 确认态仍占一条提示条高度：工作台壳按它扣布局（Q9 确认态 34px 不能掉出视口） */
const emit = defineEmits<{ 'confirming-change': [value: boolean] }>();
function setConfirming(value: boolean) {
  confirming.value = value;
  emit('confirming-change', value);
}

/** 点 ×：默认只关本次登录；刷新 / 离开后下次登录仍会提醒 */
function onClose() {
  userStore.dismissDefaultPwdPrompt();
  setConfirming(true);
  // 原 × 按钮随确认态卸载，焦点不能掉回 body；落到确认态第一个动作
  void nextTick(() => keepBtn.value?.focus());
}
/** 继续提醒：保持「本次登录已关闭、下次登录提醒」 */
function onKeepRemind() {
  setConfirming(false);
}
/** 以后不再提醒：写入本机永久关闭，设置页可恢复 */
function onNeverRemind() {
  userStore.dismissDefaultPwdPromptForever();
  setConfirming(false);
}

/** 个人中心的「修改密码」页签（静态路由，所有登录用户都有） */
function goChange() {
  void router.push('/user/profile?tab=resetPwd');
}
</script>

<style lang="scss" scoped>
.dpn {
  flex: none;
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 34px;
  padding: 4px 12px;
  box-sizing: border-box;
  border-bottom: 1px solid var(--color-border, var(--el-border-color-lighter));
  background: var(--color-warning-surface, var(--el-color-warning-light-9));
  color: var(--color-warning-surface-foreground, var(--el-text-color-regular));
  font-size: 13px;
  line-height: 1.4;
}
.dpn-tx {
  flex: 1;
  min-width: 0;
}
.dpn-act {
  flex: none;
  height: 24px;
  padding: 0 10px;
  border: 1px solid var(--el-color-warning);
  border-radius: 999px;
  background: var(--el-bg-color);
  color: var(--el-color-warning-dark-2);
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;

  &:hover {
    background: var(--el-color-warning-light-8);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
.dpn-x {
  flex: none;
  width: 24px;
  height: 24px;
  border: 0;
  border-radius: 4px;
  background: none;
  color: var(--el-text-color-secondary);
  font-size: 14px;
  line-height: 1;
  cursor: pointer;

  &:hover {
    background: var(--el-fill-color);
    color: var(--el-text-color-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
}
/* Q8-B 手机档：提示条固定 34px 一行（不再折成两行把会话区高度算错） */
@media (max-width: 992px) {
  .dpn {
    height: 34px;
    min-height: 34px;
    padding: 0 8px;
    gap: 6px;
    font-size: 12px;
    white-space: nowrap;
    overflow: hidden;
  }
  .dpn-tx {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }
  .dpn-act {
    height: 24px;
    padding: 0 6px;
  }
  .dpn.confirming {
    gap: 4px;
    padding: 0 6px;
  }
  .dpn-cf-tx {
    font-size: 12px;
  }
}
</style>
