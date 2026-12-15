<template>
  <main class="boot-page">
    <section class="boot-card" aria-labelledby="boot-title">
      <span class="boot-kicker">首次启动</span>
      <h1 id="boot-title">创建负责人账号</h1>
      <p class="boot-lede">第一个账号就是 owner（负责人）：什么都能配，密码第一次登录后要改。</p>

      <div v-if="statusLoading" class="boot-state">正在检查启动状态…</div>

      <template v-else>
        <div v-if="statusError" class="boot-banner boot-banner--bad">
          <IconSpan name="warn" :size="14" />
          <span>{{ statusError }}</span>
          <button class="boot-link" type="button" @click="loadStatus">重试</button>
        </div>
        <div v-else-if="!configured" class="boot-banner">
          <IconSpan name="warn" :size="14" />
          <span>请联系部署人员配置初始化口令 SMARTDOCK_BOOTSTRAP_TOKEN 后重启。</span>
        </div>

        <el-form ref="formRef" :model="form" :rules="rules" label-position="top" hide-required-asterisk @submit.prevent="submit">
          <el-form-item label="初始化口令" prop="token">
            <el-input
              v-model="form.token"
              type="password"
              show-password
              size="large"
              placeholder="请输入初始化口令"
              :disabled="!configured"
              autocomplete="off"
            />
            <p class="boot-hint">由部署人员在环境变量 SMARTDOCK_BOOTSTRAP_TOKEN 里设置，只用一次</p>
          </el-form-item>
          <el-form-item label="负责人账号" prop="username">
            <el-input
              v-model="form.username"
              size="large"
              maxlength="30"
              placeholder="2–30 位，登录时使用"
              :disabled="!configured"
              autocomplete="username"
            />
          </el-form-item>
          <el-form-item label="密码" prop="password">
            <el-input
              v-model="form.password"
              type="password"
              show-password
              size="large"
              maxlength="30"
              placeholder="8–30 位"
              :disabled="!configured"
              autocomplete="new-password"
            />
          </el-form-item>
          <el-form-item label="确认密码" prop="confirmPassword">
            <el-input
              v-model="form.confirmPassword"
              type="password"
              show-password
              size="large"
              maxlength="30"
              placeholder="再输一遍密码"
              :disabled="!configured"
              autocomplete="new-password"
            />
          </el-form-item>

          <button class="boot-btn" type="submit" :disabled="!configured || submitting">
            <IconSpan v-if="submitting" class="boot-spin" name="loader-circle" :size="14" />
            {{ submitting ? '正在创建…' : '创建负责人' }}
          </button>
        </el-form>

        <p class="boot-foot">建好后会跳回登录页，用这个账号登录。</p>
      </template>
    </section>
  </main>
</template>

<script setup lang="ts">
/**
 * 首启建 owner 页（工单 F2 §3.5，路由 /bootstrap，主审注册）。
 * 进页面先问 /auth/bootstrap/status：不需要建 → 回登录页；没配口令 → 表单置灰并说明。
 * 账号 2–30 位、密码 8–30 位且两次一致；非法字符正则与 register.vue / resetPwd.vue 同一段。
 */
import { onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { createOwner, getBootstrapStatus } from '@/api/system/auth/bootstrap';
import { getBusinessErrorCode } from '@/utils/businessError';

const router = useRouter();
const formRef = ref<ElFormInstance>();
const submitting = ref(false);
const statusLoading = ref(true);
const statusError = ref('');
const configured = ref(false);

const form = ref({ token: '', username: '', password: '', confirmPassword: '' });

/** 与 register.vue / resetPwd.vue 同一段非法字符规则，不新造一套 */
const ILLEGAL_PWD_CHARS = /^[^<>"'|\\]+$/;

const equalToPassword = (_rule: any, value: string, callback: any) => {
  if (form.value.password !== value) {
    callback(new Error('两次输入的密码不一致'));
  } else {
    callback();
  }
};

const rules = ref({
  token: [{ required: true, message: '初始化口令不能为空', trigger: 'blur' }],
  username: [
    { required: true, message: '负责人账号不能为空', trigger: 'blur' },
    { min: 2, max: 30, message: '账号长度在 2 到 30 个字符', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '密码不能为空', trigger: 'blur' },
    { min: 8, max: 30, message: '密码长度在 8 到 30 个字符', trigger: 'blur' },
    { pattern: ILLEGAL_PWD_CHARS, message: '不能包含非法字符：< > " \' \\ |', trigger: 'blur' }
  ],
  confirmPassword: [
    { required: true, message: '确认密码不能为空', trigger: 'blur' },
    { required: true, validator: equalToPassword, trigger: 'blur' }
  ]
});

async function loadStatus() {
  statusLoading.value = true;
  statusError.value = '';
  try {
    const res = await getBootstrapStatus();
    const data = (res as unknown as { data?: { needed: boolean; configured: boolean } })?.data;
    if (data?.needed === false) {
      await router.replace('/login');
      return;
    }
    configured.value = data?.configured === true;
  } catch (e: any) {
    statusError.value = e?.message || '读取启动状态失败，请稍后重试';
    configured.value = false;
  } finally {
    statusLoading.value = false;
  }
}

async function submit() {
  if (submitting.value || !configured.value) return;
  const valid = await formRef.value?.validate().catch(() => false);
  if (!valid) return;

  submitting.value = true;
  try {
    await createOwner({ token: form.value.token, username: form.value.username, password: form.value.password });
    ElMessage.success('负责人已创建，请登录');
    await router.replace('/login');
  } catch (e: any) {
    const code = getBusinessErrorCode(e);
    if (code === 401) {
      ElMessage.error('初始化口令不对');
    } else if (code === 409) {
      ElMessage.error('已经有负责人了');
      await router.replace('/login');
    } else if (code === 503) {
      ElMessage.error('还没配置初始化口令');
    } else {
      ElMessage.error(e?.message || '创建失败，请稍后再试');
    }
  } finally {
    submitting.value = false;
  }
}

onMounted(() => {
  void loadStatus();
});
</script>

<style lang="scss" scoped>
.boot-page {
  --bd: #d9dde6;
  --panel: #ffffff;
  --page: #f5f6f8;
  --text: #141413;
  --text-2: #3d3d3a;
  --mut: #5f5e58;
  --faint: #6b6a64;
  --acc: #141413;
  --acc-txt: #ffffff;
  --bad-bg: #f7ecec;
  --bad-bd: #e3c0bc;
  --bad-text: #7f2c28;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  min-height: 100svh;
  padding: 24px 16px;
  box-sizing: border-box;
  overflow-y: auto;
  background: var(--page);
  color: var(--text);
  font-family: 'Microsoft YaHei', 'PingFang SC', sans-serif;
  font-size: 13px;
  line-height: 1.5;
}
html.dark .boot-page {
  --bd: #3a3a37;
  --panel: #262624;
  --page: #1c1c1a;
  --text: #faf9f5;
  --text-2: #c2c0b6;
  --mut: #9c9a92;
  --faint: #73726c;
  --acc: #faf9f5;
  --acc-txt: #141413;
  --bad-bg: #392220;
  --bad-bd: #6b3a35;
  --bad-text: #e0a4a0;
}
.boot-card {
  width: min(420px, 100%);
  padding: 28px 26px 22px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  box-shadow: 0 14px 36px rgba(8, 24, 79, 0.07);
  box-sizing: border-box;
}
.boot-kicker {
  color: var(--faint);
  font-size: 12px;
  letter-spacing: 0.04em;
}
.boot-card h1 {
  margin: 6px 0 8px;
  font-size: 20px;
  line-height: 1.3;
  font-weight: 600;
}
.boot-lede {
  margin: 0 0 18px;
  color: var(--mut);
  font-size: 13px;
  line-height: 1.6;
}
.boot-state {
  padding: 24px 0;
  color: var(--mut);
  font-size: 13px;
}
.boot-banner {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 0 0 16px;
  padding: 10px 12px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--page);
  color: var(--text-2);
  font-size: 12px;
  line-height: 1.6;
}
.boot-banner--bad {
  border-color: var(--bad-bd);
  background: var(--bad-bg);
  color: var(--bad-text);
}
.boot-link {
  margin-left: auto;
  padding: 0;
  border: 0;
  background: transparent;
  color: inherit;
  font: inherit;
  text-decoration: underline;
  cursor: pointer;
}
.boot-card :deep(.el-form-item) {
  margin-bottom: 16px;
}
.boot-card :deep(.el-form-item__label) {
  margin-bottom: 6px;
  padding: 0;
  color: var(--text);
  font-size: 13px;
  font-weight: 500;
  line-height: 20px;
}
.boot-card :deep(.el-input__wrapper) {
  border-radius: 8px;
}
.boot-hint {
  margin: 6px 0 0;
  color: var(--faint);
  font-size: 12px;
  line-height: 1.5;
}
.boot-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  width: 100%;
  min-height: 42px;
  margin-top: 4px;
  border: 1px solid var(--acc);
  border-radius: 8px;
  background: var(--acc);
  color: var(--acc-txt);
  font: inherit;
  font-size: 14px;
  cursor: pointer;
}
.boot-btn:hover:not(:disabled) {
  filter: brightness(1.12);
}
.boot-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.boot-btn:focus-visible {
  outline: 2px solid var(--acc);
  outline-offset: 2px;
}
.boot-spin {
  animation: boot-rotate 0.9s linear infinite;
}
@keyframes boot-rotate {
  to {
    transform: rotate(360deg);
  }
}
.boot-foot {
  margin: 14px 0 0;
  color: var(--faint);
  font-size: 12px;
  text-align: center;
}
@media (max-width: 480px) {
  .boot-page {
    align-items: flex-start;
    padding: 16px 12px;
  }
  .boot-card {
    padding: 22px 18px 18px;
  }
}
</style>
