import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 答案区小样接线守卫（答案区板 Q1-1 / Q2-1 / Q3-1 / Q5-1，2026-12-17）：
 * 写在 .vue 里的接线没有行为夹具的部分，用源码断言钉住调用点都在。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (p: string) => fs.readFileSync(path.resolve(HERE, p), 'utf8');
const FILE_PANEL = read('FilePanel.vue');
const WORKSPACE = read('AssistantWorkspace.vue');
const COMPOSER = read('Composer.vue');

const templateOf = (src: string) => src.slice(0, src.indexOf('<script setup'));
const scriptOf = (src: string) => src.slice(src.indexOf('<script setup'), src.indexOf('</script>'));

describe('FilePanel 双页签 + 审查 + diff 接线', () => {
  const tpl = templateOf(FILE_PANEL);
  const script = scriptOf(FILE_PANEL);

  it('顶部有「文件 / 审查」页签（不用 role=tab，避免踩旧「预览/原文」页签断言）与审查角标', () => {
    expect(tpl).toContain('class="fp-tabs"');
    expect(tpl).toContain('class="fp-wtab');
    expect(tpl).toContain('文件');
    expect(tpl).toContain('审查');
    expect(tpl).toContain('fp-wtab-badge');
    expect(tpl).not.toContain('role="tab"');
  });

  it('审查页：本轮改动 / 全部回合切换、纯函数收集、行差取数复用现有内容接口', () => {
    expect(tpl).toContain('本轮改动');
    expect(tpl).toContain('全部回合');
    expect(script).toContain("from './reviewGroups'");
    expect(script).toContain('collectReviewRounds(');
    expect(script).toContain('reviewRoundsFor(');
    expect(script).toContain('reviewStatKey(');
    expect(script).toContain('getWorkspaceFileContent(');
    expect(script).toContain('listWorkspaceFileVersions(');
    expect(script).toContain("from './reviewDiff'");
    expect(script).toContain('previewLineDiff(');
    expect(tpl).toContain('未记录到文件改动');
    expect(tpl).toContain('记录不全');
    expect(tpl).toContain('历史回合从工具结果摘要恢复');
  });

  it('内嵌 diff：左上「← 审查」返回、顶部版本对 + 行差、版本切换下拉、红删绿增行', () => {
    expect(tpl).toContain('class="fp-rback"');
    expect(tpl).toContain('← 审查');
    expect(tpl).toContain('class="fp-diffmeta"');
    expect(tpl).toContain('class="fp-diff-old"');
    expect(tpl).toContain('class="fp-diff-new"');
    expect(tpl).toContain('fp-drow');
    expect(tpl).toContain('is-add');
    expect(tpl).toContain('is-del');
    expect(tpl).toContain('fp-dln-o');
    expect(tpl).toContain('fp-dln-n');
    expect(script).toContain('formatDiffSummary(');
  });

  it('文件页签工具栏：搜索、仅看变更（口径文案）、刷新、每行引用', () => {
    expect(tpl).toContain('class="fp-tools"');
    expect(tpl).toContain('class="fp-search"');
    expect(tpl).toContain('class="fp-chg"');
    expect(tpl).toContain('仅看变更');
    expect(tpl).toContain('class="fp-refresh"');
    expect(tpl).toContain('class="fp-quote"');
    expect(tpl).toContain('class="fp-filter-note"');
    expect(script).toContain("from './filePanelFilter'");
    expect(script).toContain('filterWorkspaceFiles(');
    expect(script).toContain('CHANGED_FILES_NOTE');
    expect(script).toContain("emit('quote'");
  });

  it('四态文本都在（空态 / 加载 / 失败 / 无变更）', () => {
    expect(tpl).toContain('data-review-state="empty"');
    expect(tpl).toContain('data-review-state="nochange"');
    expect(tpl).toContain('data-review-state="loading"');
    expect(tpl).toContain('data-review-state="error"');
  });
});

describe('AssistantWorkspace 接线：turns 与 quote', () => {
  it('两个 file-panel（宽屏常驻 / 窄屏抽屉）都传 turns 并接 quote', () => {
    expect((WORKSPACE.match(/<file-panel/g) ?? []).length).toBeGreaterThanOrEqual(2);
    expect((WORKSPACE.match(/:turns="state\.turns"/g) ?? []).length).toBeGreaterThanOrEqual(2);
    expect((WORKSPACE.match(/@quote="onFpQuote"/g) ?? []).length).toBeGreaterThanOrEqual(2);
  });

  it('onFpQuote 调 Composer 暴露的 addFileQuote', () => {
    expect(WORKSPACE).toContain('function onFpQuote(');
    expect(WORKSPACE).toContain('composerRef.value?.addFileQuote');
  });
});

describe('Composer 接线：文件引用条 + 发送带上引用', () => {
  const tpl = templateOf(COMPOSER);
  const script = scriptOf(COMPOSER);

  it('输入框上方渲染可移除的引用条', () => {
    expect(tpl).toContain('v-if="fileQuotes.length"');
    expect(tpl).toContain('class="file-quotes"');
    expect(tpl).toContain('v-for="(q, i) in fileQuotes"');
    expect(tpl).toContain('removeFileQuote(i)');
  });

  it('状态与纯函数：upsert / remove / composeSendTextWithQuotes；暴露 addFileQuote', () => {
    expect(script).toContain("from './fileQuote'");
    expect(script).toContain('const fileQuotes = ref<FileQuoteRef[]>([]);');
    expect(script).toContain('upsertFileQuote(');
    expect(script).toContain('removeFileQuoteAt(');
    expect(script).toContain('composeSendTextWithQuotes(');
    expect(script).toContain('function addFileQuote(');
    expect(script).toContain('addFileQuote,');
    expect(script).toContain('function removeFileQuote(');
  });

  it('发送时引用拼进消息文本（复用引用格式），发送后清空引用条（归档时保留同草稿）', () => {
    const onSend = script.slice(script.indexOf('function onSend()'), script.indexOf('/* / 与 @ 命令菜单'));
    expect(onSend).toContain('composeSendTextWithQuotes(');
    expect(onSend).toContain('fileQuotes.value = [];');
    expect(onSend).toContain("emit('send', q, stampMap[THINK[thinkLevel.value].tier] ?? '', fwdProps(), sentAttachments.length ? sentAttachments : undefined);");
  });
});
