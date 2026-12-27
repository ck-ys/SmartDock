<template>
  <TraceRow
    icon="plug"
    :label="`MCP · ${server}`"
    :main="actionLabel"
    :meta="metaText"
    :status="rowStatus"
    :open="open"
    :title="titleText"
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
        <div class="mcp-foot">
          <button type="button" class="mcp-copy" @click.stop="copyResult">复制错误</button>
        </div>
      </div>
      <div v-else-if="brief" class="mcp-sec">
        <div class="mcp-h">结果</div>
        <div class="mcp-out">{{ brief }}</div>
        <div class="mcp-foot">
          <button type="button" class="mcp-copy" @click.stop="copyResult">复制结果</button>
        </div>
      </div>
      <div v-else class="mcp-sec">
        <div class="mcp-h">结果</div>
        <div class="mcp-t mcp-empty">{{ step.status === 'run' ? stateWord || '等待结果…' : stateWord || '暂无结果' }}</div>
      </div>
      <details v-if="raw" class="mcp-raw">
        <summary>查看调用详情</summary>
        <pre>{{ raw }}</pre>
      </details>
    </div>
  </TraceRow>
</template>

<script setup lang="ts">
/**
 * Q10 MCP 轨迹行（2026-12-11 批 3）：行 = Plug + MCP · 服务名 + 动作名；
 * Q9-07 / Q9-24 / D-22：动作名走 ACT 中文词典（未登记走中文动作映射或「调用外部工具」兜底，不把英文原名当主文案）；
 * 完整结果可复制、运行中有等待占位、已拒绝/已停止用文字状态词；原始 JSON 收进「查看调用详情」。
 * 数据全部来自现有工具事件，服务名来自真实调用账本（mcpCatalog），拿不到就降级普通工具行。
 */
import { computed } from 'vue';
import TraceRow from './TraceRow.vue';
import { mcpActionLabel } from './trace';
import { pushToast } from './toastStore';
import type { AssistantStep } from './useAssistant';

const props = defineProps<{
  step: AssistantStep;
  server: string;
  open: boolean;
  duration: string;
  params: Array<{ k: string; raw: string; v: string }>;
  brief: string;
  raw: string;
  errorText: string;
  /** Q9-03：暂停态状态词（已停止 / 已拒绝 / 等待中），由回合相位决定 */
  stateWord?: string;
}>();
defineEmits<{ toggle: [] }>();

const actionLabel = computed(() => mcpActionLabel(props.step.name, props.step.verb));
const rowStatus = computed<'run' | 'ok' | 'err'>(() =>
  props.step.status === 'err' ? 'err' : props.step.status === 'run' ? 'run' : 'ok'
);
const metaText = computed(() => [props.stateWord, props.duration].filter(Boolean).join(' · '));
const titleText = computed(() => {
  if (props.step.status === 'err') return props.errorText;
  if (props.stateWord) return props.stateWord;
  return '展开查看 MCP 调用结果';
});

/** Q9-24：复制完整结果 / 错误；剪贴板不可用时退化为 textarea + execCommand */
function copyResult() {
  const text = props.step.status === 'err' ? props.errorText : props.brief;
  if (!text) {
    pushToast('没有可复制的输出', 'info');
    return;
  }
  const fallback = () => {
    const ta = document.createElement('textarea');
    ta.value = text;
    ta.style.cssText = 'position:fixed;left:-9999px;top:0';
    document.body.appendChild(ta);
    ta.select();
    try {
      if (document.execCommand('copy')) {
        pushToast('已复制', 'ok');
      } else {
        pushToast('复制失败，请手动选择内容复制', 'err');
      }
    } finally {
      ta.remove();
    }
  };
  if (navigator.clipboard?.writeText) {
    navigator.clipboard.writeText(text).then(
      () => pushToast('已复制', 'ok'),
      fallback
    );
  } else {
    fallback();
  }
}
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
.mcp-empty {
  color: var(--dcs-text-placeholder);
  white-space: pre-wrap;
  word-break: break-word;
}
.mcp-foot {
  margin-top: 4px;
}
.mcp-copy {
  padding: 1px 8px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: var(--dcs-radius-sm);
  background: none;
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  cursor: copy;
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
