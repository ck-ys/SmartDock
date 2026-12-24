<template>
  <section v-if="sources.length" class="ks" aria-label="参考资料">
    <div class="ks-head">参考资料</div>
    <div class="ks-grid">
      <article
        v-for="it in sources"
        :key="it.index"
        class="ks-card"
        :class="{ hot: hotRef === it.index }"
        :data-ref="it.index"
      >
        <div class="ks-top">
          <span class="ks-num">{{ it.index }}</span>
          <IconSpan name="file" :size="14" class="ks-fileic" />
          <span class="ks-name" :title="it.fileName">{{ it.fileName }}</span>
          <span v-if="it.page" class="ks-page">第 {{ it.page }} 页</span>
        </div>
        <p v-if="it.snippet" class="ks-snippet" :title="it.snippet">{{ snippetOf(it) }}</p>
        <div v-if="hasFoot(it)" class="ks-foot">
          <span class="ks-meta">
            <span v-if="it.kbName" class="ks-kb">{{ it.kbName }}</span>
            <span v-if="it.score != null" class="ks-score">相关度 {{ it.score.toFixed(2) }}</span>
          </span>
          <span class="ks-ops">
            <button
              v-if="isLong(it)"
              type="button"
              class="ks-more"
              :aria-expanded="expanded.has(it.index)"
              @click="toggle(it.index)"
            >
              {{ expanded.has(it.index) ? '收起' : '展开' }}
            </button>
            <a
              v-if="urlOf(it)"
              class="ks-link"
              :href="urlOf(it)"
              target="_blank"
              rel="noopener noreferrer"
              @click.stop
              >查看原文</a
            >
          </span>
        </div>
      </article>
    </div>
  </section>
</template>

<script setup lang="ts">
/**
 * 外接知识库来源卡（二期之二 WP4-B）：编号 / 文件名 / 片段截断可展开 / 页码（有才显示）/
 * 知识库名 / 相关度 / 仅 http/https 的「查看原文」。
 *
 * <p>片段与文件名一律按纯文本插值展示（不 v-html、不解析 HTML）；URL 渲染前再过
 * `safeHttpUrl` 白名单（解析层已过滤，这里双保险）。1440 自动双列、390 单列不挤版面。</p>
 */
import { reactive } from 'vue';
import IconSpan from './IconSpan.vue';
import { safeHttpUrl, type KnowledgeReference } from './knowledgeRefs';

withDefaults(
  defineProps<{
    sources: KnowledgeReference[];
    /** 正文 [n] 点击后高亮的来源编号 */
    hotRef?: number;
  }>(),
  { hotRef: 0 }
);

/** 片段默认截断长度（约 3–4 行中文），点「展开」看全文 */
const SNIPPET_LIMIT = 120;
const expanded = reactive(new Set<number>());

function isLong(it: KnowledgeReference): boolean {
  return (it.snippet ?? '').length > SNIPPET_LIMIT;
}

function snippetOf(it: KnowledgeReference): string {
  const s = it.snippet ?? '';
  if (!isLong(it) || expanded.has(it.index)) {
    return s;
  }
  return s.slice(0, SNIPPET_LIMIT) + '…';
}

function urlOf(it: KnowledgeReference): string | undefined {
  return safeHttpUrl(it.sourceUrl);
}

function hasFoot(it: KnowledgeReference): boolean {
  return !!it.kbName || it.score != null || !!urlOf(it) || isLong(it);
}

function toggle(index: number): void {
  if (expanded.has(index)) {
    expanded.delete(index);
  } else {
    expanded.add(index);
  }
}
</script>

<style lang="scss" scoped>
.ks {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  max-width: 100%;
  margin-top: 10px;
}
.ks-head {
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  color: var(--dcs-text-secondary);
}
.ks-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(260px, 100%), 1fr));
  gap: 8px;
  min-width: 0;
}
.ks-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding: 10px 12px;
  border: 1px solid var(--dcs-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-card, var(--el-bg-color));
  color: var(--dcs-text-regular);
  font-size: var(--dcs-font-base);
  line-height: 1.55;
  overflow-wrap: anywhere;
  word-break: break-word;
  transition:
    border-color 0.15s,
    background 0.15s;

  &.hot {
    border-color: var(--el-color-primary-light-5);
    background: var(--el-color-primary-light-9);
  }
}
.ks-top {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.ks-num {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: var(--dcs-radius-sm);
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
  font-size: var(--dcs-font-xs);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.ks-fileic {
  flex: none;
  color: var(--dcs-text-secondary);
}
.ks-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.ks-page {
  flex: none;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
  white-space: nowrap;
}
.ks-snippet {
  margin: 0;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-regular);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.ks-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px 10px;
  min-width: 0;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.ks-meta {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 4px 10px;
  min-width: 0;
}
.ks-kb {
  min-width: 0;
  overflow-wrap: anywhere;
}
.ks-score {
  font-variant-numeric: tabular-nums;
}
.ks-ops {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  margin-left: auto;
}
.ks-more {
  padding: 0;
  border: none;
  background: none;
  color: var(--el-color-primary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  cursor: pointer;

  &:hover {
    text-decoration: underline;
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
}
.ks-link {
  color: var(--el-color-primary);
  font-size: var(--dcs-font-xs);
  line-height: 1.5;
  text-decoration: none;

  &:hover {
    text-decoration: underline;
  }
}
@media (max-width: 560px) {
  .ks-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>
