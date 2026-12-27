/** 工具名 → 人话动词（前端展示层映射；未登记的走 toolVerb 中文兜底，不英文直出）。
 *  二站① AU-52 起导出共用——管理端「运行记录」动作列与回合步骤行同词典（批I 账本列同源）。
 *  2026-12-27 对齐 ZCode 工作包 B：从 useAssistant.ts 挪出来单独成纯模块——vitest 是 node 环境，
 *  直接引用 useAssistant.ts 会顺 import 链碰到 window；词典是纯数据，放这里守卫测试才引得到。 */
export const ACT: Record<string, string> = {
  // T-1(1008 拍板B)：工具中文名统一「动词+宾语 3~5 字」——去掉"你的/情况"水分
  // （数据范围本就是用户自己的）；read_attachment 为补漏新增。新工具上线须同步登记此处，
  // 否则 fallback 走 toolVerb 中文兜底「调用工具」（不再英文直出；AU 词典漏登记教训）
  query_my_todos: '查待办',
  query_my_missions: '查任务',
  query_mission_detail: '查任务详情',
  query_submission_status: '查提交进度',
  query_deadline_alerts: '查逾期',
  query_unsubmitted: '查未交名单',
  web_search: '联网搜索',
  // 外接知识库（二期之二 WP4-B）：单一检索工具的人类可读名；不暴露库 id / 连接地址
  knowledge_search: '查询知识库',
  act_remind: '发催办',
  read_attachment: '读附件',
  // 题7（2026-10-31）：工作区回读，漏登记会英文直出 read file
  read_file: '读归档',
  query_unsubmitted_by_dept: '查未交汇总',
  submit_plan: '出计划',
  // 题12（2026-10-31）：结构化反问卡（漏登记会英文直出 ask user）
  ask_user: '请用户选择',
  save_memory: '存记忆',
  // 三批④（2026-11-01）：业务写工具落账本/完成通知卡显示用——漏登记会英文直出 dcs create task
  create_task: '建任务',
  // ZCode 对齐 Q2 批A 引入（k3 P1-2 回修：漏登记致面板步骤行英文 todo write 直出）
  todo_write: '更新清单',
  // 批W1 写工具三件（2026-10-12）：同上漏登记=英文直出教训
  query_pending_reviews: '查待审批次',
  act_forward: '转发任务',
  act_audit: '审核提交',
  // 批F2 二站表单卡（2026-10-12）：建任务草稿
  act_create_mission: '创建任务',
  // 同族 TemplateCard 早就在用，但步骤行/账本一直英文直出（漏登记教训）
  act_create_template: '创建模板',
  // 写文件拍板板（2026-12-04）Q3：文件三件进词典，漏登记=步骤行英文直出 write file
  write_file: '写文件',
  edit_file: '改文件',
  list_files: '列目录',
  // 写文件总板 v1.2 Q6-1：文档工具箱进词典，漏登记=步骤行英文直出 doc toolbox
  doc_toolbox: '文档工具箱',
  // 写文件总板 v1.2 Q14-1：跑脚本进词典
  execute: '运行脚本',
  // 运行环境板 v2.3 三层时钟（2026-12-09）：按任务号查后台脚本结果
  job_output: '查任务结果',
  // 文档转换（设计页第一期）
  convert_document: '转成 PDF',
  // 三张板并行大批次 1（2026-12-17）：被挡能力登记与技能库只读查询
  report_blocked_capability: '登记用不了',
  search_skill_library: '查技能库',
  // 子智能体批（2026-12-19）：派活与收结果，漏登记=步骤行英文直出
  dispatch_subagent: '派发子智能体',
  wait_subagents: '等待子智能体',
  // ZCode 对齐工作包 B（2026-12-27）：技能读取工具与工作区/记忆/专家团工具补中文名
  load_skill_through_path: '读技能',
  view_skill: '读技能',
  grep_files: '搜内容',
  glob_files: '找文件',
  memory_read: '读记忆',
  submit_team_plan: '提交派工计划'
};

/** 工具名 → 人话动词；未登记工具统一中文兜底，不把英文工具名直出给用户 */
export function toolVerb(name: string): string {
  return ACT[name] ?? '调用工具';
}

