<template>
  <div class="gal">
    <header class="gal-h">
      <h1>助手结果卡与轨迹 · 前后对比画廊</h1>
      <p>
        仅 DEV 路由 <code>/dev/assistant-gallery-compare</code>。同一份夹具、同一条消息列，
        用于修复前后同条件截图：十张结果卡（Q6）+ 一个完成回合的轨迹（Q10）。
      </p>
    </header>

    <section class="gal-sec">
      <h2>A · 结果卡十件</h2>
      <div class="gal-list">
        <div class="gal-item" data-case="confirm">
          <span class="gal-cap">ConfirmCard · 权限确认（execute）</span>
          <ConfirmCard :ask="confirmAsk" thread-id="gallery-thread" @resolve="noop" />
        </div>
        <div class="gal-item" data-case="ask">
          <span class="gal-cap">AskUserCard · 结构化反问</span>
          <AskUserCard :card="askCard" thread-id="gallery-thread" @done="noop" />
        </div>
        <div class="gal-item" data-case="plan">
          <span class="gal-cap">PlanCard · 计划卡（只读收据）</span>
          <PlanCard :plan="planFixture" />
        </div>
        <div class="gal-item" data-case="planform">
          <span class="gal-cap">PlanFormCard · 计划待确认表单</span>
          <PlanFormCard :plan="planFixture" @confirm="noop" @adjust="noop" @cancel="noop" @collapse="noop" />
        </div>
        <div class="gal-item" data-case="form">
          <span class="gal-cap">FormCard · 建任务表单</span>
          <FormCard :ask="formAsk" @resolve="noop" @revise="noop" />
        </div>
        <div class="gal-item" data-case="template">
          <span class="gal-cap">TemplateCard · 建模板表单</span>
          <TemplateCard :ask="templateAsk" @resolve="noop" @revise="noop" />
        </div>
        <div class="gal-item" data-case="elicit">
          <span class="gal-cap">ElicitationCard · 外部工具反问</span>
          <ElicitationCard :card="elicitCard" thread-id="gallery-thread" @done="noop" />
        </div>
        <div class="gal-item" data-case="file">
          <span class="gal-cap">FileCard · 文件回执</span>
          <FileCard
            path="notes/weekly-report.md"
            :version="3"
            :lines="42"
            :bytes="3180"
            :written-at="stampMs"
            @preview="noop"
            @versions="noop"
            @download="noop"
          />
        </div>
        <div class="gal-item" data-case="data">
          <span class="gal-cap">DataCard · 我的待办（query_my_todos）</span>
          <DataCard :step="dataStep" @pgoto="noop" />
        </div>
        <div class="gal-item" data-case="chart">
          <span class="gal-cap">ChartBlock · 柱状图</span>
          <ChartBlock :spec="chartSpec" />
        </div>
      </div>
    </section>

    <section class="gal-sec">
      <h2>B · 完成回合轨迹</h2>
      <div class="gal-item gal-narrow" data-case="turn">
        <span class="gal-cap">TurnBlock · 完成回合（点过程行展开明细）</span>
        <TurnBlock v-if="mounted" :turn="turnFixture" :now="now" thread-id="gallery-thread" />
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
/**
 * DEV 前后对比画廊（2026-12-11 批 3）：与完整画廊共用夹具，只保留十张结果卡与一个完成回合。
 * 旧版本树里没有 TodoTrace / McpTrace，本页不引用它们，可在修复前后两棵树里原样运行。
 */
import ConfirmCard from '@/components/Assistant/ConfirmCard.vue';
import AskUserCard from '@/components/Assistant/AskUserCard.vue';
import PlanCard from '@/components/Assistant/PlanCard.vue';
import PlanFormCard from '@/components/Assistant/PlanFormCard.vue';
import FormCard from '@/components/Assistant/FormCard.vue';
import TemplateCard from '@/components/Assistant/TemplateCard.vue';
import ElicitationCard from '@/components/Assistant/ElicitationCard.vue';
import FileCard from '@/components/Assistant/FileCard.vue';
import DataCard from '@/components/Assistant/DataCard.vue';
import ChartBlock from '@/components/Assistant/ChartBlock.vue';
import TurnBlock from '@/components/Assistant/TurnBlock.vue';
import { filePanel } from '@/components/Assistant/filePanel';
import {
  askCard,
  chartSpec,
  confirmAsk,
  dataStep,
  elicitCard,
  formAsk,
  planFixture,
  stampMs,
  templateAsk,
  turnFixture
} from './galleryFixtures';

const now = Date.now();
const mounted = ref(false);
onMounted(() => {
  filePanel.setFiles([
    {
      path: 'notes/weekly-report.md',
      name: 'weekly-report.md',
      ext: 'md',
      bytes: 3180,
      lines: 42,
      version: 3,
      modifiedAt: stampMs
    }
  ]);
  mounted.value = true;
});
onBeforeUnmount(() => filePanel.setFiles([]));
function noop() {
  /* 画廊按钮不产生副作用 */
}
</script>

<style lang="scss" scoped>
.gal {
  min-height: 100vh;
  box-sizing: border-box;
  padding: 24px 20px 64px;
  background: var(--el-bg-color-page, #f5f6f7);
  color: var(--app-text, #181818);
  font-size: 14px;
}
.gal-h {
  max-width: 760px;
  margin: 0 auto 18px;
  h1 {
    margin: 0 0 8px;
    font-size: 20px;
    font-weight: 600;
  }
  p {
    margin: 0;
    color: var(--app-muted, #666);
    font-size: 13px;
    line-height: 1.7;
  }
  code {
    padding: 1px 5px;
    border-radius: 4px;
    background: var(--el-fill-color-light, #f5f7fa);
    font-size: 12px;
  }
}
.gal-sec {
  max-width: 760px;
  margin: 0 auto 26px;
  h2 {
    margin: 0 0 10px;
    font-size: 15px;
    font-weight: 600;
  }
}
.gal-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
}
.gal-item {
  display: flex;
  flex-direction: column;
  gap: 6px;
}
.gal-narrow {
  max-width: 672px;
  margin-bottom: 10px;
}
.gal-cap {
  font-size: 12px;
  color: var(--app-faint, #8a8a8a);
}
@media (max-width: 480px) {
  .gal {
    padding: 16px 12px 48px;
  }
  .gal-h h1 {
    font-size: 20px;
  }
}
</style>
