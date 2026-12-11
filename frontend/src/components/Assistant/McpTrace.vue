<template>
  <TraceRow
    icon="plug"
    :label="`MCP · ${server}`"
    :main="step.name"
    :meta="duration"
    :status="step.status"
    :open="open"
    :title="step.status === 'err' ? errorText : '展开查看 MCP 调用结果'"
    @toggle="$emit('toggle')"
  >
    <div class="mcp-det">
      <div v-if="params.length" class="mcp-sec">
        <div class="mcp-h">参数</div>
        <div class="mcp-kv">
          <span v-for="p in params" :key="p.raw" class="mcp-p"><i>{{ p.k }}</i>{{ p.v }}</span>
        </div>
      </div>
      <div v-if="step.status === 'err'" class="mcp-sec mcp-err">
        <div class="mcp-h">错误</div>
        <div class="mcp-t">{{ errorText }}</div>
      </div>
      <div v-else-if="brief" class="mcp-sec">
        <div class="mcp-h">结果</div>
        <div class="mcp-out">{{ brief }}</div>
      </div>
      <details v-if="raw" class="mcp-raw">
        <summary>展开原始返回</summary>
        <pre>{{ raw }}</pre>
      </details>
    </div>
  </TraceRow>
</template>

<script setup lang="ts">
/**
 * Q10 MCP 轨迹行（2026-12-11 批 3）：行 = Plug + MCP · 服务名 + 工具名；
 * 短结果用 12px 圆角卡，长结果 / 原始 JSON 进可展开代码块。
 * 数据全部来自现有工具事件，服务名来自真实调用账本（mcpCatalog），拿不到就降级普通工具行。
 */
import TraceRow from './TraceRow.vue';
import type { AssistantStep } from './useAssistant';

defineProps<{
  step: AssistantStep;
  server: string;
  open: boolean;
  duration: string;
  params: Array<{ k: string; raw: string; v: string }>;
  brief: string;
  raw: string;
  errorText: string;
}>();
defineEmits<{ toggle: [] }>();
</script>

<style lang="scss" scoped>
.mcp-det {
  display: flex;
  flex-direction: column;
  gap: 8px;
  font-size: 13px;
  line-height: 1.6;
}
.mcp-sec {
  min-width: 0;
}
.mcp-h {
  font-size: 12px;
  color: var(--dcs-text-placeholder);
  margin-bottom: 2px;
}
.mcp-kv {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
}
.mcp-p {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  word-break: break-all;

  i {
    font-style: normal;
    color: var(--dcs-text-placeholder);
  }
}
.mcp-out {
  max-height: 180px;
  overflow: auto;
  padding: 8px 10px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-lg);
  background: var(--el-bg-color);
  color: var(--dcs-text-secondary);
  white-space: pre-wrap;
  word-break: break-word;
}
.mcp-err .mcp-t {
  color: var(--dcs-color-danger);
  white-space: pre-wrap;
  word-break: break-word;
}
.mcp-raw {
  summary {
    cursor: pointer;
    color: var(--dcs-text-placeholder);
    font-size: 12px;
  }
  pre {
    margin: 6px 0 0;
    max-height: 180px;
    overflow: auto;
    white-space: pre-wrap;
    word-break: break-all;
    font-family: ui-monospace, Menlo, Consolas, monospace;
    font-size: 12px;
    color: var(--dcs-text-secondary);
  }
}
</style>
