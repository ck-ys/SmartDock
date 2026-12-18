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
const STATE = read('filePanel.ts');
const SETUP_AT = FILE_PANEL.indexOf('<script setup');
const TEMPLATE = FILE_PANEL.slice(0, SETUP_AT);
const SCRIPT = FILE_PANEL.slice(SETUP_AT, FILE_PANEL.indexOf('</script>', SETUP_AT));

describe('AssistantWorkspace：两个 file-panel 都传 :busy', () => {
  it('宽屏常驻与窄屏抽屉两个 <file-panel> 都带 :busy="state.sending"', () => {
    expect((WORKSPACE.match(/<file-panel/g) ?? []).length).toBeGreaterThanOrEqual(2);
    expect((WORKSPACE.match(/:busy="state\.sending"/g) ?? []).length).toBeGreaterThanOrEqual(2);
  });
});

describe('FilePanel：文件整理 + 回收站 + busy + Q5 小字 + 审查直达', () => {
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

  it('Q5 小字：从 runtime 取成员状态，失败隐藏，序号守卫丢弃迟到响应，刷新按钮重查', () => {
    expect(SCRIPT).toContain("from '@/api/smartdock/assistant/runtime'");
    expect(SCRIPT).toContain('getSandboxMemberStatus(');
    expect(SCRIPT).toContain('sandboxLineModel(');
    expect(SCRIPT).toContain('sandboxLine');
    expect(SCRIPT).toContain('sandboxSeq');
    expect(SCRIPT).toContain('refreshSandboxLine');
    expect(TEMPLATE).toContain('fp-sandbox-line');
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
