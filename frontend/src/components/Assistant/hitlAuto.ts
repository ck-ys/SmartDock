/**
 * 「写文件永远弹卡」的前端一半（写文件拍板板 Q7-1，2026-12-04）。
 *
 * useAssistant 里有一道「替你点确认」（autoOk）：档位是全自动、或用户勾过「本会话内同类不再确认」
 * 时，它会自动点确认。后端把三个文件工具都登记成「每次都问」（ASK），但全自动档的 autoOk 会
 * 在卡出现后立刻替你点掉——所以名单里的工具必须在 autoOk 这一关被跳过。
 *
 * 名单与后端 ToolRegistryGuardTest 的 ALWAYS_ASK_TOOLS 同源，两边各守一头。
 */
export const ALWAYS_ASK_TOOLS: ReadonlySet<string> = new Set([
  'write_file',
  'edit_file',
  'list_files',
  // 写文件总板 v1.2：文档工具箱 Q6-1「每次都问」，运行脚本 Q14-1「每次确认卡」。
  // execute 要等运行环境那一批（STEP 6）注册后才发得出卡；先列在这里没有副作用，且与后端同源。
  'doc_toolbox',
  'execute'
]);

/** 这个工具能不能被「替你点确认」放行：写文件三件永远不行。
 *
 *  名字拿不到（toolName 与 reason 都空）也不放行——证明不了它不是写文件（多审 3 席指出的 fail-open
 *  边界）。真帧里 toolName 由框架的 PermissionConfirmEventConverter 填；旧形态帧只有 reason
 *  （=工具名），所以 reason 也认：toolName 说了算，没有才看 reason。 */
export function autoResolveAllowed(toolName?: string, reason?: string): boolean {
  const name = toolName || reason || '';
  return name !== '' && !ALWAYS_ASK_TOOLS.has(name);
}
