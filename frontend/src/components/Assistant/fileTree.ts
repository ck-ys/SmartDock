/**
 * 文件栏树形（运行环境与文档工具链板 R6-1，2026-12-08）。
 *
 * 纯函数：扁平的文件相对路径 ＋ 后端目录清单（WorkspaceDirVo）→ 树节点。目录成组显示、
 * 顶层目录默认展开（二级收起，见 {@link defaultExpanded}）；「刚由助手新建」只在
 * createdByAssistant 且建立时间晚于本会话首次打开时出现（不是永远标）；空目录也显示。
 * 只服务清单渲染——上传 / 预览 / 下载 / 历史版本 / 删除一律不经过这里。
 */

/** 后端目录清单一行的形状（与 WorkspaceDirVo 同构；createdAt 是毫秒字符串） */
export interface FileTreeDir {
  path: string;
  files: number;
  dirs: number;
  createdByAssistant: boolean;
  createdAt: string;
}

export interface FileTreeNode {
  kind: 'dir' | 'file';
  /** dir=目录相对路径；file=文件完整相对路径 */
  path: string;
  /** 显示用的最后一段名 */
  label: string;
  /** 0=顶层 */
  depth: number;
  /** 目录里的文件数（含嵌套，后端现算） */
  fileCount: number;
  createdByAssistant: boolean;
  /** 「刚由助手新建」：createdByAssistant 且 createdAt 晚于本会话首次打开 */
  justCreated: boolean;
  /** 空目录（没有子项） */
  empty: boolean;
  /** 长名截断标记：真机靠 .fp-item-name 的省略号 + title 全名，不溢出 */
  clipped: boolean;
  children: FileTreeNode[];
}

/**
 * 300px 容器、13px 字号下的全角位预算（中文字按 2 计、ASCII 按 1 计）。
 * 超过的名字靠样式截断（省略号），title 里挂完整路径供悬停看全名。
 */
export const TREE_CLIP_BUDGET = 22;

/** 显示宽度（近似）：CJK / 全角计 2，其余计 1 */
export function displayWidth(text: string): number {
  let width = 0;
  for (const ch of text) {
    const code = ch.codePointAt(0) ?? 0;
    width += code >= 0x1100 && (code <= 0x115f || (code >= 0x2e80 && code <= 0xa4cf)
      || (code >= 0xac00 && code <= 0xd7a3) || (code >= 0xf900 && code <= 0xfaff)
      || (code >= 0xfe30 && code <= 0xfe4f) || (code >= 0xff00 && code <= 0xff60)
      || (code >= 0xffe0 && code <= 0xffe6) || (code >= 0x20000 && code <= 0x3fffd))
      ? 2 : 1;
  }
  return width;
}

/** 300px 容器放不下的名字（render 侧配合省略号 + title） */
export function shouldClip(label: string): boolean {
  return displayWidth(label) > TREE_CLIP_BUDGET;
}

interface TmpNode extends FileTreeNode {
  /** 仅构建期用：按路径归位子项 */
  byPath?: Map<string, TmpNode>;
}

/**
 * 扁平 paths + 目录清单 → 树。目录在前；<b>同级内的先后保持输入顺序</b>（files/dirs 数组
 * 的顺序就是后端排好的清单序，老清单的顺序行为不变），只有归不进名册的补漏目录排最后。
 * 目录与文件都用「父路径归位」；文件的父目录即使还没进 dirs（清单时序差），
 * 也按文件路径补出目录节点（空目录显示「空」）。
 */
export function buildFileTree(
  files: Array<{ path: string }>,
  dirs: FileTreeDir[],
  sessionOpenedAt: number
): FileTreeNode[] {
  const fileOrder = new Map(files.map((f, i) => [f.path, i]));
  const dirOrder = new Map(dirs.map((d, i) => [d.path, i]));
  interface Frame {
    node: TmpNode;
    children: Map<string, TmpNode>;
  }
  const frames = new Map<string, Frame>();
  const frameOf = (path: string, depth: number, info?: FileTreeDir): Frame => {
    let f = frames.get(path);
    if (!f) {
      const label = path.split('/').pop() ?? path;
      const byAssistant = !!info?.createdByAssistant;
      const at = info?.createdAt ? Number(info.createdAt) : Number.NaN;
      const node: TmpNode = {
        kind: 'dir',
        path,
        label,
        depth,
        fileCount: info?.files ?? 0,
        createdByAssistant: byAssistant,
        // 「刚由助手新建」只在本会话内：建立时间晚于本会话首次打开才标，不是永远标
        justCreated: byAssistant && info != null && info.createdAt !== '' && Number.isFinite(at) && at > sessionOpenedAt,
        empty: true,
        clipped: shouldClip(label),
        children: [],
        byPath: new Map<string, TmpNode>()
      };
      f = { node, children: node.byPath as Map<string, TmpNode> };
      frames.set(path, f);
    } else if (info) {
      f.node.fileCount = info.files;
      f.node.createdByAssistant = info.createdByAssistant;
      const at = info.createdAt ? Number(info.createdAt) : Number.NaN;
      f.node.justCreated = info.createdByAssistant && info.createdAt !== '' && Number.isFinite(at) && at > sessionOpenedAt;
    }
    return f;
  };

  const dirInfos = new Map(dirs.map((d) => [d.path, d]));
  for (const [path, info] of dirInfos) {
    const segs = path.split('/');
    for (let i = 0; i < segs.length; i++) {
      const ancestor = segs.slice(0, i + 1).join('/');
      frameOf(ancestor, i, i === segs.length - 1 ? info : dirInfos.get(ancestor));
    }
  }
  for (const f of files) {
    const path = f.path;
    const segs = path.split('/');
    for (let i = 0; i < segs.length - 1; i++) {
      const ancestor = segs.slice(0, i + 1).join('/');
      frameOf(ancestor, i, dirInfos.get(ancestor));
    }
    const label = segs[segs.length - 1];
    const node: TmpNode = {
      kind: 'file',
      path,
      label,
      depth: segs.length - 1,
      fileCount: 0,
      createdByAssistant: false,
      justCreated: false,
      empty: false,
      clipped: shouldClip(label),
      children: []
    };
    frames.set(path, { node, children: new Map() });
  }

  // 父子归位：每个 frame 挂到父目录 frame 的 children（顶层 frame 的父不在 frames 里）
  for (const [path, f] of frames) {
    const slash = path.lastIndexOf('/');
    const parentPath = slash > 0 ? path.slice(0, slash) : '';
    if (!parentPath) {
      continue;
    }
    const parent = frames.get(parentPath);
    if (parent) {
      parent.children.set(path, f.node);
    }
  }

  // 递归定型：children 按 目录在前 → 输入顺序 → 路径兜底；空目录标记在归位后重算
  const orderOf = (n: FileTreeNode): number =>
    (n.kind === 'dir' ? dirOrder.get(n.path) : fileOrder.get(n.path)) ?? Number.MAX_SAFE_INTEGER;
  const cmp = (a: FileTreeNode, b: FileTreeNode): number =>
    a.kind === b.kind
      ? orderOf(a) - orderOf(b) || a.path.localeCompare(b.path)
      : a.kind === 'dir' ? -1 : 1;
  const toNode = (f: Frame): FileTreeNode => {
    const node = f.node;
    node.children = [...f.children.values()].sort(cmp).map((child) => toNode(frames.get(child.path) as Frame));
    node.empty = node.children.length === 0;
    delete node.byPath;
    return node;
  };
  const top = [...frames.values()].filter((f) => {
    const parentPath = f.node.path.includes('/') ? f.node.path.slice(0, f.node.path.lastIndexOf('/')) : '';
    return !parentPath || !frames.has(parentPath);
  });
  return top
    .sort((a, b) => cmp(a.node, b.node))
    .map(toNode);
}

/** 默认展开一级：顶层目录全部展开、二级收起（返回顶层目录路径集合） */
export function defaultExpanded(tree: FileTreeNode[]): Set<string> {
  const out = new Set<string>();
  for (const node of tree) {
    if (node.kind === 'dir') {
      out.add(node.path);
    }
  }
  return out;
}

/**
 * 每个会话「本次打开」的时刻（毫秒）。
 *
 * 为什么不能放组件里：文件栏是 v-if 挂载的，关掉再开组件会重建——用组件挂载时刻当
 * 「本会话首次打开」，用户在文件栏关着时让助手建了目录，再打开就永远看不到徽章
 * （2026-12-08 主审活体抓到）。这里按会话记：打开会话（openConversation）时重置；
 * 文件栏关掉再开不重置；整页刷新模块状态清空，自然回到「新的一次打开」。
 */
const openedAtByThread = new Map<string, number>();

/** 打开会话时调用（每次打开都算新的一次；切走再回来徽章就该消失了） */
export function resetSessionOpened(threadId: string): void {
  if (threadId) {
    openedAtByThread.set(threadId, Date.now());
  }
}

/** 取该会话本次打开的时刻；没有记录（如深链直接落到会话）就记此刻 */
export function sessionOpenedAtOf(threadId: string): number {
  if (!threadId) {
    return Date.now();
  }
  const known = openedAtByThread.get(threadId);
  if (known != null) {
    return known;
  }
  const now = Date.now();
  openedAtByThread.set(threadId, now);
  return now;
}
