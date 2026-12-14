<template>
  <div v-if="required" class="pwdg-mask" role="dialog" aria-modal="true" aria-labelledby="pwdg-title">
    <div class="pwdg-card">
      <h1 id="pwdg-title">先改一下密码</h1>
      <p class="pwdg-lede">首次登录（或管理员重置后）需要换一个新密码，改完就能开始用。</p>

      <el-form ref="formRef" :model="form" :rules="rules" label-position="top" hide-required-asterisk @submit.prevent="submit">
        <el-form-item label="旧密码" prop="oldPassword">
          <el-input v-model="form.oldPassword" type="password" show-password placeholder="请输入旧密码" size="large" autocomplete="current-password" />
        </el-form-item>
        <el-form-item label="新密码" prop="newPassword">
          <el-input v-model="form.newPassword" type="password" show-password placeholder="请输入新密码" size="large" autocomplete="new-password" />
        </el-form-item>
        <el-form-item label="确认新密码" prop="confirmPassword">
          <el-input
            v-model="form.confirmPassword"
            type="password"
            show-password
            placeholder="请确认新密码"
            size="large"
            autocomplete="new-password"
          />
        </el-form-item>

        <button class="pwdg-btn" type="submit" :disabled="submitting">
          <IconSpan v-if="submitting" class="pwdg-spin" name="loader-circle" :size="14" />
          {{ submitting ? '正在保存…' : '保存并继续' }}
        </button>
      </el-form>
    </div>
  </div>
</template>

<script setup lang="ts">
/**
 * 强制改密门（工单 F2 §3.4）：由主审在应用根部挂载。
 * 自己读 user store 的 pwdChangeRequired；为 true 才渲染。无关闭按钮、Esc 不关。
 * 校验规则与 `views/system/user/profile/resetPwd.vue` 保持一致。
 */
import { computed, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { updateUserPwd } from '@/api/system/user';
import { useUserStore } from '@/store/modules/user';
import { applyPwdFlag, type PwdFlagTarget } from './pwdChangeFlag';

type PwdUserStore = ReturnType<typeof useUserStore> & PwdFlagTarget;

const emit = defineEmits<{ (e: 'done'): void }>();

const userStore = useUserStore() as PwdUserStore;
const router = useRouter();
const required = computed(() => userStore.pwdChangeRequired === true);

const formRef = ref<ElFormInstance>();
const submitting = ref(false);
const form = ref({ oldPassword: '', newPassword: '', confirmPassword: '' });

const equalToPassword = (_rule: any, value: string, callback: any) => {
  if (form.value.newPassword !== value) {
    callback(new Error('两次输入的密码不一致'));
  } else {
    callback();
  }
};

const rules = ref({
  oldPassword: [{ required: true, message: '旧密码不能为空', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '新密码不能为空', trigger: 'blur' },
    { min: 6, max: 20, message: '长度在 6 到 20 个字符', trigger: 'blur' },
    { pattern: /^[^<>"'|\\]+$/, message: '不能包含非法字符：< > " \' \\ |', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '确认密码不能为空', trigger: 'blur' },
    { required: true, validator: equalToPassword, trigger: 'blur' }
  ]
});

async function submit() {
  if (submitting.value) return;
  const valid = await formRef.value?.validate().catch(() => false);
  if (!valid) return;

  submitting.value = true;
  try {
    await updateUserPwd(form.value.oldPassword, form.value.newPassword);
    applyPwdFlag(userStore, false);
    // 主审接线：密码已换，「还在用默认密码」的软提示也不再需要
    userStore.defaultPwdPrompt = false;
    // 改密成功后服务端会踢掉该账号全部会话（含当前），本地登录态必须一起清掉：
    // 不发登出请求（会话已死，调了会先撞 401 弹「登录状态已过期」框），只清本地。
    userStore.clearSession();
    ElMessage.success('密码已更新，请用新密码登录');
    emit('done');
    await router.replace('/login');
  } catch (e: any) {
    ElMessage.error(e?.message || '密码没改成，请稍后再试');
  } finally {
    submitting.value = false;
  }
}
</script>

<style lang="scss" scoped>
.pwdg-mask {
  --bd: #d9dde6;
  --panel: #ffffff;
  --text: #141413;
  --mut: #5f5e58;
  --acc: #141413;
  --acc-txt: #ffffff;
  position: fixed;
  inset: 0;
  z-index: 3000;
  display: flex;
  align-items: center;
  justify-content: center;
  padding: 16px;
  overflow-y: auto;
  background: rgba(20, 20, 19, 0.26);
  color: var(--text);
  font-size: 13px;
  line-height: 1.5;
}
html.dark .pwdg-mask {
  --bd: #3a3a37;
  --panel: #262624;
  --text: #faf9f5;
  --mut: #9c9a92;
  --acc: #faf9f5;
  --acc-txt: #141413;
}
.pwdg-card {
  width: min(400px, 100%);
  padding: 26px 24px 24px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  box-shadow: 0 24px 60px rgba(0, 0, 0, 0.24);
  box-sizing: border-box;
}
.pwdg-card h1 {
  margin: 0;
  font-size: 20px;
  line-height: 1.3;
  font-weight: 600;
}
.pwdg-lede {
  margin: 8px 0 18px;
  color: var(--mut);
  font-size: 13px;
  line-height: 1.6;
}
.pwdg-card :deep(.el-form-item) {
  margin-bottom: 16px;
}
.pwdg-card :deep(.el-form-item__label) {
  margin-bottom: 6px;
  padding: 0;
  color: var(--text);
  font-size: 13px;
  font-weight: 500;
  line-height: 20px;
}
.pwdg-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  width: 100%;
  min-height: 40px;
  margin-top: 4px;
  border: 1px solid var(--acc);
  border-radius: 8px;
  background: var(--acc);
  color: var(--acc-txt);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}
.pwdg-btn:hover:not(:disabled) {
  filter: brightness(1.12);
}
.pwdg-btn:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}
.pwdg-btn:focus-visible {
  outline: 2px solid var(--acc);
  outline-offset: 2px;
}
.pwdg-spin {
  animation: pwdg-rotate 0.9s linear infinite;
}
@keyframes pwdg-rotate {
  to {
    transform: rotate(360deg);
  }
}
@media (max-width: 480px) {
  .pwdg-mask {
    align-items: flex-start;
    padding: 12px;
  }
  .pwdg-card {
    padding: 20px 16px 18px;
  }
}
</style>
