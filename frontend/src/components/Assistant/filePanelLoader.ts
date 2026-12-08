/**
 * 文件栏「内容 / 版本」的加载器（写文件拍板板 Q11 / Q12 / Q14，2026-12-04；2026-12-05 从宿主
 * AssistantWorkspace.vue 里抽出来——写文件落地二轮多审第 2 席 S2-2：这段逻辑写在 .vue 里没有单测夹具）。
 *
 * 宿主每次该重拉内容时调一次 {@link load}，把文件栏状态机里「现在停在什么上」交给它：
 * 不是「已落盘的文件」（清单 / 写之前 / 没有会话）就不拉，但照样把上一个文件留下的内容、
 * 「读取失败」、「正在读取」清干净。
 * 每次拉内容发一个序号：回来的不是最新序号 = 用户已经换了文件 / 版本 / 会话，整批作废。
 */
import { ref } from 'vue';
import type { Ref } from 'vue';
import type { WorkspaceFileContentVo, WorkspaceFileVersionVo } from '@/api/smartdock/assistant/workspaceFile';
import type { FilePanelMode } from './filePanel';

/** 现在文件栏停在什么上（只取状态机里和「拉哪份内容」有关的四个字段） */
export interface FileContentTarget {
  threadId: string | null;
  mode: FilePanelMode | null;
  path: string | null;
  version: number | null;
}

export interface FileContentLoaderDeps {
  /** 拉某个文件（某一版）的内容和版本列表 */
  fetch: (threadId: string, path: string, version: number | null) => Promise<{
    content: WorkspaceFileContentVo;
    versions: WorkspaceFileVersionVo[];
  }>;
  /** 失败时的人话（把后端写的原因带出来） */
  errorMessage: (e: unknown, fallback: string) => Promise<string>;
}

export interface FileContentLoader {
  content: Ref<WorkspaceFileContentVo | null>;
  versions: Ref<WorkspaceFileVersionVo[]>;
  loading: Ref<boolean>;
  error: Ref<string>;
  load: (target: FileContentTarget) => Promise<void>;
}

export function createFileContentLoader(deps: FileContentLoaderDeps): FileContentLoader {
  const content = ref<WorkspaceFileContentVo | null>(null);
  const versions = ref<WorkspaceFileVersionVo[]>([]);
  const loading = ref(false);
  const error = ref('');
  let seq = 0;
  /** 面板里现在这份内容 / 这个「正在读取」是给哪个目标的（会话|路径|版本）；换了一个就把上一份清掉 */
  let shownKey: string | null = null;

  async function load(target: FileContentTarget): Promise<void> {
    const mine = ++seq;
    const threadId = target.threadId;
    const path = target.path;
    const wanted = !!threadId && target.mode === 'saved' && !!path;
    const key = wanted ? `${threadId}|${path}|${target.version ?? ''}` : null;
    // 每一次都从干净的状态开始，包括「现在没有要显示的已落盘文件」（清单 / 写之前 / 没有会话）：
    // 面板的正文区是「错误 > 正在读取 > 内容」，且「即将写入」和「已落盘」共用它——
    // 上一个文件留下的「读取失败」/「正在读取」会盖住确认卡「查看全部内容」要给人看的全文（S2-2）
    error.value = '';
    if (key !== shownKey) {
      // 换了文件 / 版本 / 会话：上一个文件的内容立刻清掉，底栏的行数和按钮不跟着上一个文件走
      content.value = null;
      versions.value = [];
      shownKey = key;
    }
    loading.value = false;
    if (!wanted) {
      return;
    }
    const version = target.version ?? null;
    loading.value = true;
    try {
      const got = await deps.fetch(threadId, path, version);
      // 拉的过程中切了文件 / 切了版本 / 切了会话 / 同一个文件又被写了一次：结果作废
      if (mine !== seq) {
        return;
      }
      content.value = got.content;
      versions.value = got.versions;
    } catch (e) {
      if (mine !== seq) {
        return;
      }
      error.value = await deps.errorMessage(e, '读取失败，请稍后再试');
    } finally {
      if (mine === seq) {
        loading.value = false;
      }
    }
  }

  return { content, versions, loading, error, load };
}
