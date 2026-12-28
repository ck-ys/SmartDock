import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 文件面板整理接线守卫（沙箱板 Q1-1 / Q5-3 / 契约 §1.1，2026-12-17）：
 * 沿用 answerReviewWiring 的源码断言方式，钉住跨文件接线点不被漏掉。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (p: string) => fs.readFileSync(path.resolve(HERE, p), 'utf8');
const FILE_PANEL = read('FilePanel.vue');
const WORKSPACE = read('AssistantWorkspace.vue');
const PANE = read('WorkspaceSidePane.vue');
const COMPOSER = read('Composer.vue');
const STATE = read('filePanel.ts');
const SETUP_AT = FILE_PANEL.indexOf('<script setup');
const TEMPLATE = FILE_PANEL.slice(0, SETUP_AT);
const SCRIPT = FILE_PANEL.slice(SETUP_AT, FILE_PANEL.indexOf('</script>', SETUP_AT));

function fnBody(src: string, start: string, endMarker: string): string {
  const at = src.indexOf(start);
  expect(at, `missing: ${start}`).toBeGreaterThanOrEqual(0);
  const end = src.indexOf(endMarker, at + start.length);
  return end > 0 ? src.slice(at, end) : src.slice(at);
}

describe('AssistantWorkspace：两个 file-panel 都传 :busy', () => {
  it('宽屏常驻与窄屏抽屉两个 <file-panel> 都带 :busy="state.sending"', () => {
    expect((WORKSPACE.match(/<file-panel/g) ?? []).length).toBeGreaterThanOrEqual(2);
    expect((WORKSPACE.match(/:busy="state\.sending"/g) ?? []).length).toBeGreaterThanOrEqual(2);
  });
});

describe('FilePanel：文件整理 + 回收站 + busy + Q1 页签栏状态标签 / 空态上传 + 审查直达', () => {
  it('工具栏有新建文件夹 / 回收站入口；行菜单有重命名 / 移动 / 删除；删除确认写明回收站 30 天', () => {
    expect(TEMPLATE).toContain('fp-mkdir');
    expect(TEMPLATE).toContain('新建文件夹');
    expect(TEMPLATE).toContain('fp-trash-entry');
    expect(TEMPLATE).toContain('回收站');
    expect(TEMPLATE).toContain('重命名');
    expect(TEMPLATE).toContain('移动');
    expect(TEMPLATE).toContain('删除');
    expect(SCRIPT).toContain('DELETE_CONFIRM_HINT');
    expect(SCRIPT).toContain("'mkdir'");
  });

  it('整理操作走后端 6 个安静接口，成功后刷新清单/目录并写 blockedPaths', () => {
    for (const fn of [
      'mkdirWorkspaceFolder',
      'renameWorkspaceFile',
      'moveWorkspaceFile',
      'deleteWorkspaceFile',
      'listWorkspaceTrash',
      'restoreWorkspaceTrash'
    ]) {
      expect(SCRIPT, `FilePanel 没接 ${fn}`).toContain(fn);
    }
    expect(SCRIPT).toContain('filePanel.markFileRelocated(');
    expect(SCRIPT).toContain('filePanel.markFileDeleted(');
    expect(SCRIPT).toContain('listWorkspaceFilesWithDirs(');
  });

  it('busy prop + 运行中禁用 title + 回收站过期禁用', () => {
    expect(SCRIPT).toContain('busy?: boolean;');
    expect(SCRIPT).toContain('props.busy');
    expect(SCRIPT).toContain('ORGANIZE_BUSY_TITLE');
    expect(SCRIPT).toContain('isTrashExpired(');
    expect(SCRIPT).toContain('trashExpiryText(');
  });

  it('Q1（2026-12-28）：沙箱状态行移出 FilePanel；空态改为标题 + 说明 + 主按钮「上传附件」emit upload', () => {
    expect(TEMPLATE).not.toContain('fp-sandbox-line');
    expect(SCRIPT).not.toContain('getSandboxMemberStatus');
    expect(SCRIPT).not.toContain('sandboxLineModel');
    expect(SCRIPT).not.toContain('refreshSandboxLine');
    expect(TEMPLATE).toContain('class="fp-empty fp-empty-upload"');
    expect(TEMPLATE).toContain('本会话还没有文件');
    expect(TEMPLATE).toContain('让助手在对话里新建');
    expect(TEMPLATE).toContain('class="fp-b fp-b-main fp-upload-btn"');
    expect(TEMPLATE).toContain('上传附件');
    expect(TEMPLATE).toContain("emit('upload')");
    expect(SCRIPT).toContain('upload: [];');
  });

  it('Q1（2026-12-28）：AssistantWorkspace 把沙箱状态提升到宿主，两处 workspace-side-pane 都绑定 :sandbox / @sandbox-settings', () => {
    expect((WORKSPACE.match(/<workspace-side-pane\b/g) ?? []).length).toBe(2);
    expect((WORKSPACE.match(/:sandbox="sandboxBadge"/g) ?? []).length).toBe(2);
    expect((WORKSPACE.match(/@sandbox-settings="onSandboxSettings"/g) ?? []).length).toBe(2);
    expect(WORKSPACE).toContain("import { getSandboxMemberStatus } from '@/api/smartdock/assistant/runtime';");
    expect(WORKSPACE).toContain('getSandboxMemberStatus(');
    expect(WORKSPACE).toContain('sandboxBadgeModel(');
    expect(WORKSPACE).toContain('sandboxSeq');
    expect(WORKSPACE).toContain('refreshSandboxBadge');
    const settingsFn = fnBody(WORKSPACE, 'function onSandboxSettings()', 'function onFpUpload()');
    expect(settingsFn).toContain("router.push('/agent/settings?s=runtime')");
    const retryFn = fnBody(WORKSPACE, 'function onFpRetry()', '// ===== WP-E');
    expect(retryFn).toContain('refreshSandboxBadge()');
  });

  it('Q1（2026-12-28）：两处 file-panel 的 @upload 都调 Composer 现有 pickFile 通道；defineExpose 暴露 pickFile', () => {
    const tags = WORKSPACE.match(/<file-panel\b[^>]*\/>/g) ?? [];
    expect(tags).toHaveLength(2);
    for (const tag of tags) {
      expect(tag).toContain('@upload="onFpUpload"');
    }
    const uploadFn = fnBody(WORKSPACE, 'function onFpUpload()', 'function onSandboxSettings()');
    expect(uploadFn).toContain('composerRef.value?.pickFile()');
    const expose = fnBody(COMPOSER, 'defineExpose({', '});');
    expect(expose).toContain('pickFile');
    expect(COMPOSER).toMatch(/function pickFile\(\) \{\s*fileInputRef\.value\?\.click\(\);\s*\}/);
  });

  it('Q1（2026-12-28）：WorkspaceSidePane 页签栏状态标签 + 不可用去设置 emit；不传/空不渲染', () => {
    expect(PANE).toContain('sandbox?: SandboxBadgeModel | null;');
    expect(PANE).toContain('v-if="sandbox"');
    expect(PANE).toContain('data-sandbox-badge');
    expect(PANE).toContain(':title="sandbox.title"');
    expect(PANE).toContain("emit('sandbox-settings')");
    expect(PANE).toContain('去设置');
    expect(PANE).toContain("import type { SandboxBadgeModel } from './filePanel';");
    expect(PANE).toContain("'sandbox-settings': [];");
  });

  it('reviewTick：切审查页签、本轮范围、确保统计加载', () => {
    expect(SCRIPT).toContain('state.reviewTick');
    expect(SCRIPT).toContain("activeTab.value = 'review'");
    expect(SCRIPT).toContain("reviewScope.value = 'current'");
    expect(SCRIPT).toContain('ensureReviewStats()');
  });

  it('filePanel.ts 契约：blockedPaths / reviewTick / markFileRelocated / markFileDeleted / openReview', () => {
    expect(STATE).toContain('blockedPaths: Record<string, string>');
    expect(STATE).toContain('reviewTick: number');
    expect(STATE).toContain('markFileRelocated:');
    expect(STATE).toContain('markFileDeleted:');
    expect(STATE).toContain('openReview:');
    expect(STATE).toContain('已改名为 ${newPath}，无法回滚');
    expect(STATE).toContain('已移动到 ${newPath}，无法回滚');
    expect(STATE).toContain('已删除（回收站），无法回滚');
    expect(STATE).toContain('state.blockedPaths = {}');
  });
});
