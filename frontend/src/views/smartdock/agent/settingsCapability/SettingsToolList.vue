<template>
  <div class="cap-list-wrap">
    <p class="cap-note">工具不可单独启停，只受接口权限与租户开关控制；成员与管理员都只能查看，没有开关或保存入口。</p>
    <ul class="cap-list">
      <CapabilityRow
        v-for="row in rows"
        :key="row.key"
        :title="row.displayName"
        :code="row.key"
        :desc="row.userDesc || '暂无说明'"
        :meta="`能用的人：${row.whoCanUse || '—'}`"
        icon="wrench"
        @open="openDetail(row)"
      >
        <template #tags>
          <CapabilityTag :text="row.statusText" :tone="toolStatusClass(row.status)" />
          <CapabilityTag :text="toolRiskText(row.riskLevel)" :tone="toolRiskClass(row.riskLevel)" />
          <CapabilityTag v-if="row.kind === 'mcp'" text="外部服务" tone="is-off" />
        </template>
        <template #actions>
          <el-button size="small" text @click.stop="openDetail(row)">详情</el-button>
        </template>
      </CapabilityRow>
    </ul>

    <CapabilityDetailDrawer v-model="detailOpen" :title="detail ? detail.displayName : '工具详情'">
      <template v-if="detail">
        <div class="cap-detail-meta">
          <CapabilityTag :text="detail.statusText" :tone="toolStatusClass(detail.status)" />
          <CapabilityTag :text="toolRiskText(detail.riskLevel)" :tone="toolRiskClass(detail.riskLevel)" />
          <CapabilityTag v-if="detail.kind === 'mcp'" text="外部服务" tone="is-off" />
        </div>
        <dl class="cap-dl">
          <div><dt>工具键</dt><dd>{{ detail.key }}</dd></div>
          <div><dt>分类</dt><dd>{{ detail.category || '未分类' }}</dd></div>
          <div><dt>谁能用</dt><dd>{{ detail.whoCanUse || '—' }}</dd></div>
          <div><dt>状态</dt><dd>{{ detail.statusText }}</dd></div>
          <div><dt>风险档</dt><dd>{{ toolRiskText(detail.riskLevel) }}</dd></div>
          <div>
            <dt>近 90 天调用</dt>
            <dd>{{ detail.calls == null ? '平台工具不单独统计调用次数' : `${detail.calls} 次` }}</dd>
          </div>
        </dl>
        <div class="cap-detail-block">
          <h3>工具说明</h3>
          <p>{{ detail.userDesc || '暂无说明' }}</p>
          <p class="cap-hint">工具不可单独启停，只受接口权限与租户开关控制；如需调整请联系管理员在接口权限或租户开关中处理。</p>
        </div>
      </template>
    </CapabilityDetailDrawer>
  </div>
</template>

<script setup lang="ts">
/**
 * 设置页「工具」分节原生只读清单（2026-12-18 大批次 2 · Q3-1 / Q7-1）。
 * 工具不可单独启停，只受接口权限与租户开关控制——本组件不接任何写接口，也不画开关。
 */
import { ref } from 'vue';
import CapabilityRow from './CapabilityRow.vue';
import CapabilityTag from './CapabilityTag.vue';
import CapabilityDetailDrawer from './CapabilityDetailDrawer.vue';
import {
  toolRiskClass,
  toolRiskText,
  toolStatusClass,
  type ToolListRow
} from './capabilityList';

const props = defineProps<{
  rows: ToolListRow[];
}>();

const detail = ref<ToolListRow | null>(null);
const detailOpen = ref(false);

function openDetail(row: ToolListRow) {
  detail.value = row;
  detailOpen.value = true;
}

defineExpose({ openDetail });
// 显式引用 props 便于模板类型推断（rows 由父级过滤后传入）
void props;
</script>

<style scoped lang="scss">
.cap-list-wrap {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.cap-note {
  margin: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  overflow-wrap: anywhere;
}
.cap-list {
  display: flex;
  flex-direction: column;
  margin: 0;
  padding: 0;
  list-style: none;
  border-top: 1px solid var(--app-rule);
}
.cap-detail-meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.cap-dl {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  min-width: 0;

  > div {
    display: flex;
    gap: 8px;
    min-width: 0;
  }
  dt {
    flex: none;
    width: 88px;
    color: var(--app-muted);
    font-size: var(--dcs-font-xs);
  }
  dd {
    flex: 1;
    min-width: 0;
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    overflow-wrap: anywhere;
  }
}
.cap-detail-block {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);

  h3 {
    margin: 0;
    font-size: var(--dcs-font-md);
    font-weight: 600;
    color: var(--app-text);
  }
  p {
    margin: 0;
    color: var(--app-text);
    font-size: var(--dcs-font-xs);
    line-height: 1.6;
    overflow-wrap: anywhere;
  }
}
.cap-hint {
  color: var(--app-muted) !important;
}
@media (max-width: 640px) {
  .cap-dl > div {
    flex-direction: column;
    gap: 2px;
  }
  .cap-dl dt {
    width: auto;
  }
}
</style>
