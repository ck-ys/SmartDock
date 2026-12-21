<template>
  <div class="gal">
    <header class="gal-h">
      <h1>助手卡片与轨迹 · 开发画廊</h1>
      <p>
        仅 DEV 路由 <code>/dev/assistant-gallery</code>。用固定夹具把十张结果卡（Q6 统一壳）与
        WorkTrace 轨迹行（Q10）摆在同一条消息列里，供计算样式断言与截图验收。
        生产构建不注册此路由；页面里的发送/确认按钮只连夹具，不写任何真实数据。
      </p>
    </header>

    <section class="gal-sec">
      <h2>A · 结果卡十件（Q6 统一壳）</h2>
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
      <h2>B · 轨迹行（Q10）</h2>
      <div class="gal-item gal-narrow" data-case="todo-row">
        <span class="gal-cap">TodoTrace · 拨开看清单</span>
        <TodoTrace :step="todoStep" :open="true" @toggle="noop" />
      </div>
      <div class="gal-item gal-narrow" data-case="mcp-row">
        <span class="gal-cap">McpTrace · 服务名 + 结果块</span>
        <McpTrace
          :step="mcpStep"
          server="filesystem"
          :open="true"
          duration="1.2 秒"
          :params="mcpParams"
          brief="找到 3 个匹配文件：docs/a.md、docs/b.md、README.md"
          raw=""
          error-text=""
          @toggle="noop"
        />
      </div>
      <div class="gal-item gal-narrow" data-case="mcp-err">
        <span class="gal-cap">McpTrace · 失败（红行 + 原因）</span>
        <McpTrace
          :step="mcpErrStep"
          server="github"
          :open="true"
          duration="301 毫秒"
          :params="[]"
          brief=""
          raw=""
          error-text="连接超时：github MCP 服务在 30 秒内没有响应"
          @toggle="noop"
        />
      </div>

      <div class="gal-item gal-narrow" data-case="capsule">
        <span class="gal-cap">StatusCapsule · 待办 2/4</span>
        <div class="gal-caps"><StatusCapsule :done="2" :total="4" current="写入 notes/weekly-report.md" /></div>
      </div>

      <div class="gal-item gal-narrow" data-case="turn">
        <span class="gal-cap">TurnBlock · 完成回合（点过程行展开明细，点状态条收起）</span>
        <TurnBlock v-if="mounted" :turn="historyTurn" :now="now" thread-id="gallery-thread" :auto-load-diffs="!historyMode" />
      </div>

      <div class="gal-item gal-narrow" data-case="turn-interleaved">
        <span class="gal-cap">TurnBlock · 15 项穿插样例（正文/思考/待办/合并行/纯改文件/单步）</span>
        <TurnBlock
          v-if="mounted"
          :turn="turnInterleavedFixture"
          :now="now"
          thread-id="gallery-interleaved"
          :auto-load-diffs="false"
        />
      </div>

      <div class="gal-item gal-narrow" data-case="turn-live">
        <span class="gal-cap">TurnBlock · 干活进行中（当前步骤写法 + 扫光 + 底部工作中）</span>
        <TurnBlock v-if="mounted" :turn="turnLiveFixture" :now="now" thread-id="gallery-live" :auto-load-diffs="false" />
      </div>
    </section>
  </div>
</template>

<script setup lang="ts">
/**
 * DEV 专用画廊（2026-12-11 批 3）：Q6/Q10 的视觉验收替身。
 * 生产构建不注册路由；夹具见 galleryFixtures.ts，全部写死、不发请求、不落数据。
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
import TodoTrace from '@/components/Assistant/TodoTrace.vue';
import McpTrace from '@/components/Assistant/McpTrace.vue';
import TurnBlock from '@/components/Assistant/TurnBlock.vue';
import StatusCapsule from '@/components/Assistant/StatusCapsule.vue';
import { filePanel } from '@/components/Assistant/filePanel';
import {
  askCard,
  chartSpec,
  confirmAsk,
  dataStep,
  elicitCard,
  formAsk,
  mcpErrStep,
  mcpParams,
  mcpStep,
  planFixture,
  stampMs,
  templateAsk,
  todoStep,
  turnFixture,
  turnInterleavedFixture,
  turnLiveFixture
} from './galleryFixtures';

const now = Date.now();
/** `?history=1`：模拟打开历史会话（不自动批量取版本，展开摘要才取）——用于拦住「一开长会话打一串接口」 */
const historyMode = new URLSearchParams(window.location.search).get('history') === '1';
/** `?history=1` 按真实历史回放的口径裁剪夹具：后端只存 brief 前 120 字、resultFull 为空——摘要条仍要认得出文件 */
const historyTurn = historyMode
  ? {
      ...turnFixture,
      steps: turnFixture.steps.map((s) => {
        const raw = s.resultFull || s.brief;
        return { ...s, resultFull: '', brief: raw.slice(0, 120) };
      })
    }
  : turnFixture;
const mounted = ref(false);
onMounted(() => {
  // 文件引用预览卡只认本会话清单里真实存在的文件；画廊用固定清单当替身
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
