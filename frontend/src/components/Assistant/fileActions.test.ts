import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('element-plus', () => ({ ElMessage: { warning: vi.fn(), error: vi.fn(), info: vi.fn() } }));
vi.mock('file-saver', () => ({ saveAs: vi.fn() }));
vi.mock('@/api/smartdock/assistant/workspaceFile', () => ({
  downloadWorkspaceFile: vi.fn(async () => new Blob(['# ok'], { type: 'text/markdown' }))
}));

import { saveAs } from 'file-saver';
import { ElMessage } from 'element-plus';
import { downloadWorkspaceFile } from '@/api/smartdock/assistant/workspaceFile';
import { previewSessionFile, versionsSessionFile, downloadSessionFile } from './fileActions';
import { filePanel } from './filePanel';

/**
 * 写文件拍板板（2026-12-04）Q11/Q12 兜底：壳层抽屉里没有右侧文件栏宿主，
 * 文件卡「预览」必须退化成下载；工作台里有宿主才开栏。
 */
describe('文件动作：预览 / 下载', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    filePanel.setThread('t-actions');
    filePanel.close();
  });

  it('有文件栏宿主：预览=开右栏，不下载', () => {
    filePanel.setHosted(true);
    const open = vi.spyOn(filePanel, 'openSaved');
    previewSessionFile('t-actions', 'compare.md', 2);
    expect(open).toHaveBeenCalledWith({ path: 'compare.md', version: 2 });
    expect(downloadWorkspaceFile).not.toHaveBeenCalled();
    open.mockRestore();
  });

  it('没有文件栏宿主（壳层抽屉）：预览=下载', async () => {
    filePanel.setHosted(false);
    previewSessionFile('t-actions', 'compare.md');
    await Promise.resolve();
    await Promise.resolve();
    expect(downloadWorkspaceFile).toHaveBeenCalledWith('t-actions', 'compare.md', null);
    expect(saveAs).toHaveBeenCalled();
  });

  it('没有会话：提示先开会话，不发请求', async () => {
    filePanel.setThread(null);
    filePanel.setHosted(false);
    await downloadSessionFile(null, 'compare.md');
    expect(downloadWorkspaceFile).not.toHaveBeenCalled();
    expect(ElMessage.warning).toHaveBeenCalled();
  });
});

describe('壳层抽屉里的文件卡：会话号用「这条对话自己的」（写文件落地二轮多审 2026-12-05，第 2 席 S2-1）', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    filePanel.setHosted(false);
  });

  it('文件栏状态机里还没有会话（抽屉挂在别的页面上，从没开过工作台）：下载照样发得出去，不误报「先打开一个会话」', async () => {
    filePanel.setThread(null);
    await downloadSessionFile('t-drawer', 'compare.md');
    expect(downloadWorkspaceFile).toHaveBeenCalledWith('t-drawer', 'compare.md', null);
    expect(ElMessage.warning).not.toHaveBeenCalled();
  });

  it('文件栏状态机里留着上一个会话（先开过工作台、再回抽屉换了会话）：不下成别的会话的同名文件', async () => {
    filePanel.setThread('t-old-workspace');
    await downloadSessionFile('t-drawer', 'compare.md', 2);
    expect(downloadWorkspaceFile).toHaveBeenCalledWith('t-drawer', 'compare.md', 2);
    expect(downloadWorkspaceFile).not.toHaveBeenCalledWith('t-old-workspace', 'compare.md', 2);
  });

  it('抽屉里的「预览」退化成下载：同样用这条对话自己的会话号', async () => {
    filePanel.setThread(null);
    previewSessionFile('t-drawer', 'compare.md', null, false);
    await Promise.resolve();
    await Promise.resolve();
    expect(downloadWorkspaceFile).toHaveBeenCalledWith('t-drawer', 'compare.md', null);
  });
});

describe('壳层抽屉（没有文件栏宿主）里的文件卡：多审 4 席 S4-05', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    filePanel.setThread('t-actions');
    filePanel.close();
  });

  it('抽屉开在会话页上面（页面底下挂着工作台宿主）：抽屉这一侧的「预览」照样是下载，不往抽屉底下开面板', async () => {
    filePanel.setHosted(true);
    previewSessionFile('t-actions', 'compare.md', null, false);
    await Promise.resolve();
    await Promise.resolve();
    expect(downloadWorkspaceFile).toHaveBeenCalledWith('t-actions', 'compare.md', null);
    expect(filePanel.state.open).toBe(false);
  });

  it('抽屉里的「历史版本」：明说这里看不了、去工作台看，不偷偷下载当前版', () => {
    versionsSessionFile('compare.md', false);
    expect(downloadWorkspaceFile).not.toHaveBeenCalled();
    expect(ElMessage.info).toHaveBeenCalledWith('历史版本要在助手工作台里看，这里只能下载当前版本');
    expect(filePanel.state.open).toBe(false);
  });

  it('工作台里的「历史版本」：在右栏打开这个文件（版本条 / 恢复在面板里）', () => {
    const open = vi.spyOn(filePanel, 'openSaved');
    versionsSessionFile('compare.md', true);
    expect(open).toHaveBeenCalledWith({ path: 'compare.md' });
    expect(ElMessage.info).not.toHaveBeenCalled();
    open.mockRestore();
  });
});

describe('下载失败：提示里带后端写的原因（多审 3 席 P2-1）', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    filePanel.setThread('t-actions');
  });

  it('后端回了 404 ＋ 人话（下载是 blob，要先读成文字）：提示那句人话', async () => {
    vi.mocked(downloadWorkspaceFile).mockRejectedValueOnce({
      response: { status: 404, data: new Blob([JSON.stringify({ code: 404, msg: '会话不存在或无权访问' })], { type: 'application/json' }) }
    });
    await downloadSessionFile('t-actions', 'compare.md');
    expect(ElMessage.error).toHaveBeenCalledWith('会话不存在或无权访问');
    expect(saveAs).not.toHaveBeenCalled();
  });

  it('取不到后端的话（断网）：还是用通用文案', async () => {
    vi.mocked(downloadWorkspaceFile).mockRejectedValueOnce(new Error('Network Error'));
    await downloadSessionFile('t-actions', 'compare.md');
    expect(ElMessage.error).toHaveBeenCalledWith('下载失败，请稍后再试');
  });
});
