/**
 * 文件卡 / 文件栏的公共动作（写文件拍板板 Q9 / Q12，2026-12-04）。
 *
 * 只做两件事：把「预览 / 历史版本」转给右栏状态机（filePanel），把「下载」走 blob 接口落盘。
 * 放独立模块是为了让 TurnBlock（对话里的文件卡）和壳层抽屉兜底共用同一套动作，
 * 避免两处各写一份下载逻辑。
 *
 * 会话号由调用方显式传进来（多审二轮第 2 席 S2-1）：右栏状态机里的会话号只有工作台
 * （AssistantWorkspace）在同步；壳层抽屉挂在别的页面上，那里的文件卡要是去读它，
 * 读到的要么是空的、要么是上一个在工作台开过的会话——下载会误报「先打开一个会话」，
 * 或者下成别的会话里的同名文件。文件卡所在的对话自己就知道自己是哪个会话。
 */
import { ElMessage } from 'element-plus';
import { saveAs } from 'file-saver';
import { fileErrorMessage } from '@/api/smartdock/assistant/fileErrorMessage';
import { filePanel } from './filePanel';
import { downloadWorkspaceFile } from '@/api/smartdock/assistant/workspaceFile';

/** 在右侧文件栏打开某个文件（version 为空=当前版；历史版本入口同样打开当前版再翻）。
 *  当前位置没有文件栏宿主（壳层抽屉）时退化成下载——板 Q11 的兜底口径。
 *  hosted 由调用方所在的组件树决定（工作台=有 / 抽屉=没有，见 FILE_PANEL_HOST）；不传就看全局标记。 */
export function previewSessionFile(
  threadId: string | null | undefined,
  path: string,
  version?: number | null,
  hosted: boolean = filePanel.state.hosted
): void {
  if (!hosted) {
    void downloadSessionFile(threadId, path, version);
    return;
  }
  filePanel.openSaved({ path, version: version ?? null });
}

/** 「历史版本」：有宿主=在右栏打开这个文件（版本条 / 恢复在面板里）。
 *  壳层抽屉里没有面板，也不偷偷下载当前版——那不是用户点的东西，明说去工作台看（多审 4 席 S4-05） */
export function versionsSessionFile(path: string, hosted: boolean = filePanel.state.hosted): void {
  if (!hosted) {
    ElMessage.info('历史版本要在助手工作台里看，这里只能下载当前版本');
    return;
  }
  filePanel.openSaved({ path });
}

/** 下载整份文件（或指定版本）；登录态在请求头里，必须走 axios blob 而不是 <a href> */
export async function downloadSessionFile(threadId: string | null | undefined, path: string, version?: number | null): Promise<void> {
  if (!threadId) {
    ElMessage.warning('这个文件所在的会话还没打开，暂时下载不了');
    return;
  }
  try {
    const blob = await downloadWorkspaceFile(threadId, path, version ?? null);
    saveAs(blob, path.split('/').pop() || 'file');
  } catch (e) {
    // 下载失败多半是有原因的（不是本人的会话 / 这一版被清理了 / 类型不支持）：把后端写的原因带出来
    ElMessage.error(await fileErrorMessage(e, '下载失败，请稍后再试'));
  }
}
