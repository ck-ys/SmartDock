/**
 * 「已自动执行 N 项操作」收尾卡：每一项怎么显示、怎么撤（写文件总板 v1.2 Q7-1，2026-12-06）。
 *
 * 两种形状的项走同一张卡：
 * - 老形状（三批④全自动档）：存记忆 / 建任务，不带 undo——撤回＝删记忆行 / 删任务草稿；
 * - 第四档「自动改文件」：写 / 改文件，后端带 undo——restore 文件恢复成改之前那一版 /
 *   remove 拿掉这次新建的文件 / none 不能直接撤（同一文件后面又改过，或没记下文件）。
 *
 * 纯函数、不依赖别的运行时模块（useAssistant 会拉起请求层，node 环境里导不进来），动词表由调用方传。
 */

export interface AutoDoneItem {
  id: string;
  toolName: string;
  summary?: string;
  /** restore＝恢复成改之前那一版 / remove＝拿掉新建的文件 / none＝不能直接撤；不带＝存记忆 / 建任务那种老形状 */
  undo?: 'restore' | 'remove' | 'none';
  /** 不能直接撤时是哪种情况：superseded＝同一文件后面又改过 / no-file＝没记下文件 */
  reasonCode?: string;
  reason?: string;
  /** 写 / 改文件的路径：撤回之后文件栏按它更新 */
  path?: string;
}

export interface AutoDoneView {
  /** 中文动词（动词表没登记的英文直出，空格代替下划线） */
  verb: string;
  /** 去掉账本尾段之后的摘要 */
  summary: string;
  /** task＝老形状；其余同 AutoDoneItem.undo */
  undo: 'task' | 'restore' | 'remove' | 'none';
  /** 能不能直接撤 */
  stuck: boolean;
  /** 行尾那句短语（不能直接撤时显示原因的短说法，能撤时为空） */
  note: string;
  /** 悬停说明：撤回会做什么 / 为什么不能直接撤 */
  tooltip: string;
}

/** 账本尾段是后端撤回用的锚点，不该上屏：存记忆「（记录 #id）」、写文件「（文件 路径#vN）」 */
export function stripLedgerTail(s?: string): string {
  return (s ?? '').replace(/（记录 #\d+）$/, '').replace(/（文件 .+#v\d+）$/, '');
}

/** 不能直接撤的短说法（整句原因在悬停说明里；手机上没有悬停，所以行尾这句也要看得懂） */
const STUCK_NOTES: Record<string, string> = {
  superseded: '后面又被改过',
  'no-file': '撤不了'
};

/** 存记忆 / 建任务两种老形状的悬停说明（三批④原文，一字不改） */
const TASK_TOOLTIPS: Record<string, string> = {
  save_memory: '撤销这条记忆：记忆页同步删除，审计页留「已撤回」记录',
  create_task: '撤销这个任务草稿：草稿删除（已发布的不能撤），审计页留「已撤回」记录'
};

const FILE_TOOLTIPS: Record<'restore' | 'remove', string> = {
  restore: '撤销这次改动：文件恢复成改之前的那一版（被撤掉的内容先留底，撤错了还能在「历史版本」里找回来）',
  remove: '撤销这次改动：拿掉这次新建的文件（内容留了一份底），审计页留「已撤回」记录'
};

export function autoDoneView(item: AutoDoneItem, verbs: Record<string, string>): AutoDoneView {
  const verb = verbs[item.toolName] ?? item.toolName.replace(/_/g, ' ');
  const summary = stripLedgerTail(item.summary);
  if (item.undo === 'restore' || item.undo === 'remove') {
    return { verb, summary, undo: item.undo, stuck: false, note: '', tooltip: FILE_TOOLTIPS[item.undo] };
  }
  if (item.undo === 'none') {
    return {
      verb,
      summary,
      undo: 'none',
      stuck: true,
      note: STUCK_NOTES[item.reasonCode ?? ''] ?? '不能直接撤',
      tooltip: item.reason || '这一项不能直接撤'
    };
  }
  return {
    verb,
    summary,
    undo: 'task',
    stuck: false,
    note: '',
    tooltip: TASK_TOOLTIPS[item.toolName] ?? '撤销这一项，审计页留「已撤回」记录'
  };
}
