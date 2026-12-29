/**
 * 工具面按场景裁剪（运行环境与文档工具链板 R4-1，2026-12-08）——前端侧。
 *
 * 数据真源在后端 `ToolScenePolicy`（GET /assistant/admin/tool-scene 下发 given/hidden/why），
 * 管理页优先用端点数据渲染、不自己编。本文件另带一份**同词表的本地镜像**
 * （工具名册 + 中文名 + 三档 hidden + why），用途有两个：
 *   ① 单测对账：三档 given ∪ hidden 必须等于后端 allToolNames()（23 项，不掉工具）——
 *      改后端词表必须同批改这里，两边测试都钉着；
 *   ② 端点没应答时的兜底渲染（页面上标注是本地镜像，不冒充后端结论）。
 */

export type SceneKey = 'chat' | 'files' | 'script';

export interface ToolSceneTool {
  name: string;
  /** 中文名照后端 ToolRegistry.TOOL_META */
  displayName: string;
  category: string;
}

export interface ToolSceneRow {
  name: string;
  displayName: string;
  category: string;
  given: boolean;
  /** 只有不给的行才带（后端返回的原话；镜像档与后端同一份词表） */
  why: string;
}

export interface ToolSceneVo {
  scene: string;
  title: string;
  given: string[];
  hidden: string[];
  why: string[];
  rows: ToolSceneRow[];
}

/** 三档场景（档名与按钮文案，与后端 ToolScenePolicy.SCENE_* 同源） */
export const SCENES: Array<{ key: SceneKey; label: string }> = [
  { key: 'chat', label: '纯聊天' },
  { key: 'files', label: '手头有文件' },
  { key: 'script', label: '要跑脚本' }
];

/** 工具名册（23 项，与后端 ToolRegistry.allToolNames() 同序同集；中文名照 TOOL_META） */
export const SCENE_TOOLS: ToolSceneTool[] = [
  { name: 'web_search', displayName: '联网搜索', category: '查询' },
  { name: 'knowledge_search', displayName: '查询知识库', category: '查询' },
  { name: 'read_attachment', displayName: '读会话附件', category: '查询' },
  { name: 'submit_plan', displayName: '计划卡', category: '交互' },
  { name: 'ask_user', displayName: '结构化反问', category: '交互' },
  { name: 'todo_write', displayName: '任务清单', category: '交互' },
  { name: 'save_memory', displayName: '保存长期记忆', category: '交互' },
  { name: 'memory_read', displayName: '读长期记忆详情', category: '查询' },
  { name: 'view_skill', displayName: '查看技能指引', category: '交互' },
  { name: 'read_file', displayName: '读文件', category: '查询' },
  { name: 'grep_files', displayName: '搜内容', category: '查询' },
  { name: 'glob_files', displayName: '找文件', category: '查询' },
  { name: 'write_file', displayName: '写文件', category: '写操作' },
  { name: 'edit_file', displayName: '改文件', category: '写操作' },
  { name: 'list_files', displayName: '列目录', category: '查询' },
  { name: 'doc_toolbox', displayName: '文档工具箱', category: '写操作' },
  { name: 'convert_document', displayName: '转成 PDF', category: '执行' },
  { name: 'execute', displayName: '运行命令', category: '执行' },
  { name: 'report_blocked_capability', displayName: '登记用不了', category: '交互' },
  { name: 'search_skill_library', displayName: '查询技能库', category: '查询' },
  { name: 'job_output', displayName: '查任务结果', category: '查询' },
  { name: 'dispatch_subagent', displayName: '派发子智能体', category: '交互' },
  { name: 'wait_subagents', displayName: '等待子智能体', category: '交互' }
];

/**
 * 三档 hidden 的本地镜像（与后端 ToolScenePolicy 同词表——改后端必须同批改这里，
 * 两边的单测都会红）：chat 摘执行/文档/文件十一件；files 摘 execute 与 job_output
 * （要跑脚本时由 script 档全给）；script 全给。
 */
export const SCENE_HIDDEN: Record<SceneKey, string[]> = {
  chat: [
    'execute',
    'job_output',
    'doc_toolbox',
    'convert_document',
    'read_file',
    'grep_files',
    'glob_files',
    'list_files',
    'write_file',
    'edit_file',
    'read_attachment'
  ],
  files: ['execute', 'job_output'],
  script: []
};

/** 不给的一句为什么（与后端 chatReasonOf / sceneFiles 同一份话，管理页照原话摆） */
export const SCENE_WHY: Record<SceneKey, Record<string, string>> = {
  chat: {
    execute: 'execute：纯聊天没有脚本要跑；要跑脚本请直接说「用脚本跑」',
    job_output: 'job_output：没有脚本在后台跑，没有任务可查；说了要用脚本跑之后自动回来',
    doc_toolbox: 'doc_toolbox：没有文件可处理，文档工具箱用不上；传文件或让助手写文件后自动回来',
    convert_document: 'convert_document：没有文件可转换；传文件或让助手写文件后自动回来',
    read_attachment: 'read_attachment：本轮没有附件可读；传了附件自动回来',
    write_file: 'write_file：纯聊天不动会话文件夹；要写文件请直接说写什么',
    edit_file: 'edit_file：纯聊天不动会话文件夹；要写文件请直接说写什么',
    read_file: 'read_file：本会话文件夹还没有文件，读了也是空；有文件后自动回来',
    grep_files: 'grep_files：本会话文件夹还没有文件，读了也是空；有文件后自动回来',
    glob_files: 'glob_files：本会话文件夹还没有文件，读了也是空；有文件后自动回来',
    list_files: 'list_files：本会话文件夹还没有文件，读了也是空；有文件后自动回来'
  },
  files: {
    execute: 'execute：手头有文件先处理文件；要跑脚本请直接说「用脚本跑」',
    job_output: 'job_output：没有脚本在后台跑，没有任务可查；说了要用脚本跑之后自动回来'
  },
  script: {}
};

/** 工具内部名 → 中文业务名（与 SCENE_TOOLS 同源，未识别的保留原文） */
export const TOOL_BUSINESS_LABELS: Readonly<Record<string, string>> = Object.freeze(
  Object.fromEntries(SCENE_TOOLS.map((t) => [t.name, t.displayName]))
);

/** 单个内部工具名换中文业务名；空值给占位 */
export function toolBusinessLabel(name?: string | null): string {
  const raw = String(name ?? '').trim();
  if (!raw) return '—';
  return TOOL_BUSINESS_LABELS[raw] || raw;
}

/**
 * 工具面「不给原因」去英文前缀（后端 why 形如 `read_file：本会话…`）：
 * 前缀命中已知工具就换成中文名，正文保留；未命中前缀时把正文里出现的已知内部工具名一并替换。
 */
export function toolWhyLabel(why?: string | null): string {
  const raw = String(why ?? '').trim();
  if (!raw) return '';
  const m = raw.match(/^([a-z][a-z0-9_]*)：([\s\S]*)$/);
  if (m && TOOL_BUSINESS_LABELS[m[1]]) {
    return `${TOOL_BUSINESS_LABELS[m[1]]}：${m[2]}`;
  }
  return raw.replace(/\b[a-z][a-z0-9_]*\b/g, (word) => TOOL_BUSINESS_LABELS[word] || word);
}

/** 本地镜像档的一行（端点没应答时的兜底口径；与后端同一份词表） */
export function sceneRows(scene: SceneKey): ToolSceneRow[] {
  const hidden = new Set(SCENE_HIDDEN[scene]);
  const why = SCENE_WHY[scene];
  return SCENE_TOOLS.map((t) => ({
    name: t.name,
    displayName: t.displayName,
    category: t.category,
    given: !hidden.has(t.name),
    why: hidden.has(t.name) ? toolWhyLabel(why[t.name] ?? '') : ''
  }));
}

/** 端点取数（走 src/utils/request.ts；管理页优先用它渲染） */
export async function fetchToolScene(scene: SceneKey): Promise<ToolSceneVo> {
  const request = (await import('@/utils/request')).default;
  const res: any = await request({
    url: '/assistant/admin/tool-scene',
    method: 'get',
    params: { scene },
    custom: { silent: true }
  });
  return res?.data as ToolSceneVo;
}
