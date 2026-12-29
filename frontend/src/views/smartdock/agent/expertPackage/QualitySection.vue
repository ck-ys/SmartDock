<template>
  <section v-if="quality" class="epd-quality" aria-label="质量验收">
    <h3 class="epd-subttl">质量验收</h3>
    <div class="epd-q-grid">
      <div class="epd-q-card">
        <b>验收题 {{ quality.acceptancePassed }}/{{ quality.acceptanceTotal }}</b>
        <span v-if="quality.acceptanceMethod" class="epd-q-sub">{{ quality.acceptanceMethod }}</span>
        <span v-if="acceptanceDate" class="epd-q-sub">验收日期 {{ acceptanceDate }}</span>
      </div>
      <div class="epd-q-card">
        <b>基础自检 {{ quality.selfCheckPassed }}/{{ quality.selfCheckTotal }}</b>
        <span v-if="selfDate" class="epd-q-sub">检查日期 {{ selfDate }}</span>
      </div>
    </div>
    <details v-if="quality.acceptanceQuestions?.length" class="epd-q-accept">
      <summary class="epd-q-accept-sum">查看 {{ quality.acceptanceQuestions.length }} 道验收题与要点</summary>
      <ul class="epd-q-accept-list">
        <li
          v-for="(q, i) in quality.acceptanceQuestions"
          :key="q.id || `${i}:${q.question}`"
          class="epd-q-accept-row"
          :data-covered="q.covered ? 'true' : 'false'"
        >
          <b class="epd-q-accept-id">{{ q.id || `第 ${i + 1} 题` }}</b>
          <span class="epd-q-accept-q">{{ q.question }}</span>
          <span v-if="q.points?.length" class="epd-q-accept-pts">要点：{{ q.points.join('、') }}</span>
        </li>
      </ul>
    </details>
    <ul v-if="quality.selfChecks?.length" class="epd-q-checks">
      <li
        v-for="c in quality.selfChecks"
        :key="c.id || c.label"
        class="epd-q-check"
        :data-ok="c.ok ? 'true' : 'false'"
        :data-applicable="c.applicable === false ? 'false' : 'true'"
      >
        <span class="epd-q-mark" aria-hidden="true">{{ c.applicable === false ? '—' : c.ok ? '✓' : '✗' }}</span>
        <span class="epd-q-label">{{ c.label }}</span>
        <span class="epd-q-state">{{ c.applicable === false ? '不适用' : c.ok ? '通过' : '未通过' }}</span>
        <span v-if="c.applicable !== false && c.detail" class="epd-q-detail">{{ c.detail }}</span>
      </li>
    </ul>
    <div v-if="quality.updates?.length" class="epd-q-updates">
      <h4 class="epd-q-ttl">{{ recordsTitle }}</h4>
      <ul class="epd-q-update-list">
        <li v-for="u in quality.updates" :key="`${u.version}:${u.date}`" class="epd-q-update" :data-version="u.version">
          <div class="epd-q-update-head">
            <b>{{ packageVersionTag(u.version) || u.version }}</b>
            <span>{{ u.date || '—' }}</span>
            <span>验收题 {{ u.acceptance || '—' }}</span>
            <span>自检 {{ u.selfCheck || '—' }}</span>
          </div>
          <p v-if="u.changes?.length" class="epd-q-changes">{{ u.changes.join('、') }}</p>
        </li>
      </ul>
    </div>
  </section>
</template>

<script setup lang="ts">
/**
 * 包质量验收区（W6 F1；计划 §5.3 / §5.4、板 Q7-1）：
 * 验收题通过数 + 日期、基础自检通过数、7 项自检明细、版本更新记录（版本 · 日期 · 验收题 · 自检 · 变更内容）。
 * 详情弹窗（预览 / 已装）与更新预览弹窗共用，保证两处口径一致。
 */
import { computed } from 'vue';
import { packageVersionTag } from '@/api/smartdock/assistant/expertPackage';
import type { ExpertPackageQuality } from '@/api/smartdock/assistant/expertPackage';

const props = withDefaults(
  defineProps<{
    quality?: ExpertPackageQuality | null;
    checkedAt?: string;
    recordsTitle?: string;
  }>(),
  { quality: null, checkedAt: '', recordsTitle: '版本更新记录' }
);

const acceptanceDate = computed(
  () => (props.quality?.acceptanceCheckedAt || props.checkedAt || '').trim()
);
const selfDate = computed(() => (props.quality?.selfCheckCheckedAt || '').trim());
</script>

<style scoped lang="scss">
.epd-quality {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.epd-subttl {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-sm);
  font-weight: 600;
}
.epd-q-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
}
.epd-q-card {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
    font-weight: 600;
    overflow-wrap: anywhere;
  }
}
.epd-q-sub {
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
.epd-q-accept {
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
}
.epd-q-accept-sum {
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  cursor: pointer;
}
.epd-q-accept-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 6px 0 0;
  padding: 0;
  list-style: none;
}
.epd-q-accept-row {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 6px;
  min-width: 0;
  padding-top: 4px;
  border-top: 1px solid var(--app-rule);
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
}
.epd-q-accept-id {
  flex: none;
  color: var(--app-muted);
  font-weight: 600;
}
.epd-q-accept-q {
  min-width: 0;
  overflow-wrap: anywhere;
}
.epd-q-accept-pts {
  flex: 1 1 100%;
  min-width: 0;
  color: var(--app-muted);
  overflow-wrap: anywhere;
}
.epd-q-checks {
  display: flex;
  flex-direction: column;
  gap: 4px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epd-q-check {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 6px;
  min-width: 0;
  padding: 6px 8px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-sm);
  background: var(--app-ground);
  font-size: var(--dcs-font-xs);
}
.epd-q-mark {
  flex: none;
  color: var(--app-muted);
}
.epd-q-check[data-ok='true'][data-applicable='true'] .epd-q-mark {
  color: var(--el-color-success);
}
.epd-q-check[data-ok='false'][data-applicable='true'] .epd-q-mark {
  color: var(--el-color-danger);
}
.epd-q-label {
  color: var(--app-text);
  overflow-wrap: anywhere;
}
.epd-q-state {
  color: var(--app-muted);
  white-space: nowrap;
}
.epd-q-detail {
  flex: 1 1 120px;
  min-width: 0;
  color: var(--app-muted);
  overflow-wrap: anywhere;
}
.epd-q-updates {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}
.epd-q-ttl {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
}
.epd-q-update-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.epd-q-update {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.epd-q-update-head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 4px 8px;
  min-width: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);

  b {
    color: var(--app-text);
    font-size: var(--dcs-font-sm);
    font-weight: 600;
  }
}
.epd-q-changes {
  margin: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-xs);
  overflow-wrap: anywhere;
}
@media (max-width: 640px) {
  .epd-q-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
