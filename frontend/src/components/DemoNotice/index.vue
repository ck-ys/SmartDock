<template>
  <div v-if="visible" class="demo-notice" role="status" data-demo-notice>
    <div class="demo-notice__center">
      <span class="demo-notice__tag"><i class="demo-notice__dot" aria-hidden="true"></i>演示环境</span>
      <span class="demo-notice__sep" aria-hidden="true">·</span>
      <span class="demo-notice__tx" :title="DEMO_NOTICE_TEXT">{{ DEMO_NOTICE_TEXT }}</span>
      <el-popover placement="bottom-end" :width="320" trigger="click" popper-class="demo-notice-popper" @show="rulesOpen = true" @hide="rulesOpen = false">
        <template #reference>
          <button type="button" class="demo-notice__link" aria-haspopup="dialog" :aria-expanded="rulesOpen">演示规则</button>
        </template>
        <div class="demo-rules">
          <p v-for="rule in DEMO_RULES" :key="rule.lead"><b>{{ rule.lead }}</b>{{ rule.text }}</p>
        </div>
      </el-popover>
    </div>
    <button type="button" class="demo-notice__exit" :disabled="exiting" @click="handleExitDemo">退出演示</button>
  </div>
</template>

<script setup lang="ts">
/**
 * 演示环境提示条（演示模式板 Q7-1，2026-12-24 回执）。
 *
 * 只在演示账号登录时出现（按账号判断，不按租户）：一眼知道「这是演示、数据会复原」，不弹窗、不挡操作；
 * 点「演示规则」出一个小浮层说明能做什么 / 不能做什么。
 * 两个产品各挂一条（智能体工作台顶部、旧后台内容区顶上），与「默认密码」「计费已关闭」提示条同一套机制：
 * 组件自己判显隐（shouldShowDemoNotice，纯函数），工作台壳用同一个判断扣高度。
 * 样式只用 Element 令牌，两边都跟主题；文案不带具体额度数字（额度可配，写死会和实际对不上）。
 * 第二批 Q8-1（2027-01-01）：36px 单行直接写「每天 04:00 复原」，手机档也保留时间，只收掉分隔点。
 */
import { computed, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessageBox } from 'element-plus';
import { useUserStore } from '@/store/modules/user';
import { DEMO_NOTICE_TEXT, DEMO_RULES, shouldShowDemoNotice } from './demoNotice';

const userStore = useUserStore();
const visible = computed(() => shouldShowDemoNotice(userStore));
/** 浮层开合只用于无障碍属性；EP 的 trigger=click 自己管显隐 */
const rulesOpen = ref(false);

// 简化板 v2.0 Q5-1（2026-12-25 回执）：细条最右端「退出演示」→ 确认框 → 登出 → 回登录页（2 下）
const router = useRouter();
const exiting = ref(false);

async function handleExitDemo() {
  if (exiting.value) return;
  try {
    await ElMessageBox.confirm('确定退出演示环境吗？退出后将回到登录页。', '退出演示', {
      confirmButtonText: '退出演示',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  exiting.value = true;
  try {
    await userStore.logout();
  } finally {
    exiting.value = false;
  }
  await router.replace('/login');
}
</script>

<style lang="scss" scoped>
.demo-notice {
  flex: none;
  display: grid;
  grid-template-columns: 1fr auto 1fr;
  /* 高度写死 36px（拍板页定的细条高度）：工作台壳按同一个数扣布局（noticeLayout），
     实际高度多 1px 就会把工作区底部挤出 1px（真机量过：min-height + 上下内边距 + 下边线 = 37px） */
  height: 36px;
  padding: 0 12px;
  box-sizing: border-box;
  border-bottom: 1px solid var(--el-color-primary-light-7);
  background: var(--el-color-primary-light-9);
  color: var(--el-text-color-regular);
  font-size: 13px;
  line-height: 1.4;
}
.demo-notice__tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--el-color-primary);
  font-weight: 600;
}
.demo-notice__dot {
  flex: none;
  width: 6px;
  height: 6px;
  /* 圆点用胶囊圆角：令牌门禁的圆角白名单只认 999px，不认 50%（50% 只有存量豁免） */
  border-radius: 999px;
  background: var(--el-color-primary);
}
.demo-notice__sep {
  flex: none;
  color: var(--el-text-color-placeholder);
}
.demo-notice__tx {
  min-width: 0;
  /* 手机档放不下时省略，全文在 title 里——这一行放任折行会把下面的内容顶出视口 */
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}
.demo-notice__link {
  flex: none;
  /* 点按面 = 细条内容区整高（35px）：靠拉伸，不靠 min-height 把细条撑高 */
  align-self: stretch;
  padding: 0 6px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--el-color-primary);
  font: inherit;
  font-weight: 500;
  text-decoration: underline;
  text-underline-offset: 3px;
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    text-decoration-thickness: 2px;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 1px;
  }
}
.demo-notice__center {
  grid-column: 2;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  min-width: 0;
}
.demo-notice__exit {
  grid-column: 3;
  justify-self: end;
  align-self: center;
  height: 24px;
  padding: 0 10px;
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color);
  color: var(--el-color-primary);
  font-size: 12px;
  line-height: 22px;
  cursor: pointer;
  white-space: nowrap;

  &:hover:not(:disabled) {
    background: var(--el-color-primary-light-8);
  }
  &:disabled {
    opacity: 0.6;
    cursor: not-allowed;
  }
}
@media (max-width: 600px) {
  /* 手机档（Q8-1）：单行也保留「每天 04:00 复原」，只收掉分隔点；字号收一档给时间与规则/退出留位置 */
  .demo-notice {
    grid-template-columns: minmax(0, 1fr) auto;
    column-gap: 4px;
    padding: 0 8px;
    font-size: 12px;
  }
  .demo-notice__center {
    grid-column: 1;
    justify-content: flex-start;
    gap: 6px;
  }
  .demo-notice__exit {
    grid-column: 2;
    padding: 0 8px;
  }
  .demo-notice__sep {
    display: none;
  }
  .demo-notice__link {
    padding: 0 2px;
  }
}
@media (max-width: 380px) {
  /* 更窄档（Q8-1）：收紧间距，放大字号样本下时间、规则和退出仍不被裁切且可分开点中 */
  .demo-notice {
    column-gap: 3px;
    padding: 0 6px;
  }
  .demo-notice__center {
    gap: 4px;
  }
  .demo-notice__link {
    padding: 0;
  }
  .demo-notice__exit {
    padding: 0 6px;
  }
}
@media (max-width: 359px) {
  /* 320 宽放大到 16px 时节省边距，保留完整时间与两个独立入口。 */
  .demo-notice {
    padding-inline: 3px;
    letter-spacing: min(0px, calc(3px - 0.25em));
  }
  .demo-notice__tag {
    gap: 3px;
  }
  .demo-notice__exit {
    padding-inline: 2px;
    letter-spacing: inherit;
  }
}
</style>

<style lang="scss">
/* 浮层内容挂在 body 下（EP 弹层传送），scoped 样式够不着：用 popper-class 限定作用域。
   字号 / 内边距走 EP 自己的弹层变量，不跟 .el-popper.el-popover 比优先级 */
.demo-notice-popper {
  --el-popover-font-size: 13px;
  --el-popover-padding: 12px 14px;
}
.demo-rules {
  color: var(--el-text-color-regular);
  font-size: 13px;
  line-height: 1.6;
}
.demo-rules p {
  margin: 0;
}
.demo-rules p + p {
  margin-top: 8px;
}
.demo-rules b {
  display: inline-block;
  margin-right: 8px;
  color: var(--el-text-color-primary);
  font-weight: 600;
}
</style>
