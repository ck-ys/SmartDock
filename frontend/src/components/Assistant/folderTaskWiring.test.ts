/**
 * 图标接线板 Q1补-1（2026-12-18）：左侧「文件夹」区（文件夹任务）前后端接线守卫。
 * 后端接口/字段/DDL 与前端入口、命名框、列表口径逐项钉住；任何一处漏接都要红。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(HERE, '../../../..');
// Windows 工作区 checkout 是 CRLF，断言写的是 LF 多行片段：读进来统一换行再比
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8').replace(/\r\n/g, '\n');
const readRepo = (rel: string) => fs.readFileSync(path.resolve(ROOT, rel), 'utf8').replace(/\r\n/g, '\n');

describe('项目工作区 F3/F5/F6/F7 前端：左栏项目树 + 上传编排 + 文件面板共享文件', () => {
  const ws = read('AssistantWorkspace.vue');
  const api = read('../../api/smartdock/assistant/index.ts');
  const tree = read('FolderProjectTree.vue');
  const row = read('FolderProjectRow.vue');
  const taskRow = read('FolderTaskRow.vue');
  const fp = read('FilePanel.vue');

  it('API：AssistantConversation 带 folderTask；createFolderTask 打到 /assistant/conversation/folder-task', () => {
    expect(api).toContain('folderTask?: string;');
    expect(api).toContain('export function createFolderTask(threadId: string, name: string)');
    expect(api).toContain("url: '/assistant/conversation/folder-task'");
    expect(api).toContain('data: { threadId, name }');
  });

  it('左栏：默认视图挂项目树（分组标题「项目」+ 折叠 + ＋ 上传文件夹；旧文件夹区已删除）；任务懒加载 5 条 + 显示更多', () => {
    expect(ws).toContain('<folder-project-tree');
    expect(ws).toContain("v-if=\"variant === 'agent' && taskFilter === 'recent'\"");
    expect(ws).not.toContain('class="ag-folder-sec"');
    expect(ws).not.toContain('const FOLDER_SECTION_LIMIT = 3;');
    expect(tree).toContain('<span class="fpt-title">项目</span>');
    expect(tree).not.toContain('fpt-count');
    expect(tree).toContain("emit('upload-folder', null)");
    expect(tree).toContain('if (await fetchFirstPage(id, FOLDER_TASK_DEFAULT_LIMIT)) {');
    expect(tree).toContain('显示更多');
    expect(tree).toContain('const archivedOpen = ref(false);');
  });

  it('项目行：ProjectIcon 16px + 名称 + 固定槽位三操作（… 更多 / 查看文件 / 新建任务）+ Teleport 更多菜单五项', () => {
    expect(row).toContain('<ProjectIcon :icon="folder.icon ?? null" :size="16" />');
    expect(row).toContain('title="更多"');
    expect(row).toContain('title="查看文件"');
    expect(row).toContain(": '新建任务'");
    expect(row).toContain('<Teleport to="body">');
    expect(row).toContain('>更改项目图标</button>');
    expect(row).toContain('>重命名</button>');
    expect(row).toContain('>上传文件夹</button>');
    expect(row).toContain("{{ folder.pinned ? '取消置顶' : '置顶' }}");
    expect(row).toContain("{{ folder.archived ? '恢复' : '归档' }}");
    // 固定槽位三操作里没有上传按钮
    const ops = row.slice(row.indexOf('<span class="fpr-ops">'), row.indexOf('<span v-if="folder.pinned"'));
    expect(ops).not.toContain('上传');
  });

  it('确认弹框编排：默认名取本地目录名截 60（缺省「未命名项目」）、1–60 字校验、预检跳过清单、重名提示', () => {
    expect(ws).toContain("const dirName = localDirName(entries) || '未命名项目';");
    expect(ws).toContain('const defaultName = truncateFolderName(dirName);');
    expect(ws).toContain('if (nameLen < 1 || nameLen > FOLDER_NAME_MAX)');
    expect(ws).toContain("pushToast('项目名称须为 1-60 个字', 'err')");
    expect(ws).toContain("planFolderUpload(entries, limitBytes, '项目')");
    // 弹框本体由 FE-2 提供，工作台按契约 §4 传 plan / defaultName / targetName / usedBytes / existingNames（重名提醒跟着输入框现算）
    expect(ws).not.toContain('duplicateName');
    expect(ws).toContain(':plan="upload.plan"');
    expect(ws).toContain(':default-name="upload.defaultName"');
    expect(ws).toContain(':target-name="upload.targetName"');
    expect(ws).toContain(':used-bytes="upload.usedBytes"');
    expect(ws).toContain(':existing-names="uploadExistingNames"');
  });

  it('打开无 run 的文件夹任务不弹红错：getPendingHitl 只静默 403，409/401/500 照常提示', () => {
    const idx = api.indexOf("url: '/assistant/hitl/pending'");
    expect(idx).toBeGreaterThan(0);
    const seg = api.slice(idx, idx + 400);
    expect(seg).toContain('custom: { silentCodes: [403] }');
    expect(seg).not.toContain('silent: true');
  });

  it('创建文件夹任务失败重试复用同一 threadId：避免响应丢失后重试留下两条空文件夹任务', () => {
    expect(ws).toContain("let pendingFolderTaskId = '';");
    expect(ws).toContain('const tid = pendingFolderTaskId || (pendingFolderTaskId = newThreadId());');
    expect(ws).toContain('pendingFolderTaskId = \'\';');
  });

  it('静默通道只吞指定码：request.ts 走 isSilentCode，409 / 401 / 500 不被吞', () => {
    const req = readRepo('frontend/src/utils/request.ts');
    expect(req).toContain("import { isSilentCode } from './requestSilent';");
    expect(req).toContain('const silentCode = (c: number) => isSilentCode((res.config as any)?.custom, c);');
    expect(req).toContain('if (code !== CAPTCHA_CHALLENGE_REQUIRED_CODE && !silentCode(code))');
    expect(req).toContain('if (!isSilentCode((error.config as any)?.custom, Number(error.response?.status ?? 0))) ');
  });

  it('编排：0 接受不建；创建文件夹任务→startUpload 逐个上传副本→失效信息卡/任务缓存→刷新列表→打开任务与文件栏；部分失败摘要与失败列表保留', () => {
    expect(ws).toContain('if (!plan || plan.accepted.length === 0)');
    expect(ws).toContain('const res: any = await createFolderTask(tid, trimmed);');
    expect(ws).toContain('folderUploadStore.startUpload({');
    expect(ws).toContain('files: plan.accepted');
    expect(ws).toContain('folderWorkspace.invalidateInfo(folderId);');
    expect(ws).toContain('await loadConversations(true);');
    expect(ws).toContain('filePanel.openList({ force: true });');
    // 完成提示里的数字用提前记下来的 done / failed / skipped（2026-12-20 第二轮回修：不等刷新完再读批次）
    expect(ws).toContain('上传完成：成功 ${done} 个 / 失败 ${failed} 个 / 跳过 ${skipped} 个');
    expect(fp).toContain('projectUpload.failures.length');
    expect(fp).toContain('f.reason');
  });

  it('列表口径：默认视图普通任务列表排除项目任务（isLooseTask）；筛选视图平铺时行首保留文件夹图标；项目计数由项目树自己算', () => {
    expect(ws).toContain("props.variant === 'agent' && !isLooseTask(c)");
    expect(ws).toContain("v-if=\"c.folderTask === '1'\" class=\"s-folder\"");
    expect(ws).not.toContain('const agentFolderCount');
    expect(ws).toContain(':active-thread-id="state.threadId || \'\'"');
    expect(ws).toContain('pins.value.indexOf(String(a.id))');
  });

  it('键盘可达：任务行重命名回车 / Esc 不冒泡；项目菜单与任务右键菜单 role=menu 且 Teleport fixed（不被滚动容器裁剪）', () => {
    expect(taskRow).toContain('@keydown.enter.stop.prevent="saveRename"');
    expect(taskRow).toContain('@keydown.esc.stop.prevent="cancelRename"');
    expect(taskRow).toContain('@keydown.enter.prevent="onEnter"');
    expect(row).toContain('role="menu"');
    // Q5-1 D16：菜单容器改走 onMenuKeydown（内部 stopPropagation；Esc 还 preventDefault 并关菜单回焦）
    expect(row).toContain('@keydown="onMenuKeydown"');
    expect(row).toContain('e.stopPropagation();');
    expect(row).toContain('position: fixed;');
    expect(row).toContain('&:focus-within .fpr-ops');
    expect(taskRow).toContain('&:focus-within .ftr-ops');
  });

  it('点开项目任务等会话切换完再开文件栏；只有真正打开的是该任务才开文件面板（异步守卫防抢焦点）', () => {
    expect(ws).toContain('async function onOpenFolderTask(payload: { task: AssistantFolderTaskVo; folder: AssistantFolderVo })');
    expect(ws).toContain('await openConversation(conversationFromFolderTask(payload.task), { navigate: true });');
    expect(ws).toContain('if (state.threadId !== payload.task.threadId)');
    expect(ws).toContain('if (state.threadId === ctx.threadId && fpWide.value)');
    expect(ws).toContain('if (ctx.run !== uploadRunSeq || !isScopeEpochCurrent(ctx.epoch))');
  });

  it('取消只在 confirm 阶段 / 上传中关闭=最小化 / 重试失败调 retryFailed；追加配额按剩余量预检；追加模式复用项目任务 threadId', () => {
    expect(ws).toContain("if (upload.phase !== 'confirm')");
    // 2026-12-20 第二轮回修：确认态关掉 = 取消（走 onUploadCancel，作废这一轮）；结束态才是单纯关闭
    expect(ws).toContain("if (upload.phase === 'confirm') {\n    // 确认态关掉 = 取消：同样作废这一轮（弹框三条关闭路径都走 cancel 事件，这里兜底）\n    onUploadCancel();");
    expect(ws).toContain("if (upload.phase === 'settled') {\n    closeUploadDialog();");
    expect(ws).toContain('folderUploadStore.minimize();');
    expect(ws).toContain('void folderUploadStore.retryFailed(key);');
    expect(ws).toContain("const limitBytes = mode === 'create' ? SESSION_MAX_BYTES : Math.max(0, SESSION_MAX_BYTES - usedBytes);");
    expect(ws).toContain('const rows = await listWorkspaceFiles(tid);');
    expect(ws).toContain("const mode: 'create' | 'append' = targetId ? 'append' : 'create';");
    expect(ws).toContain('const run = ++uploadRunSeq;');
  });
});

describe('Q1补-1 后端：列 + 接口 + DDL', () => {
  it('实体带 folderTask；mapper 有 insertFolderTaskIgnore（显式 is_draft=0 / folder_task=1 / del_flag=0）', () => {
    const entity = readRepo('backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/domain/model/AssistantConversation.java');
    const mapper = readRepo('backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/mapper/AssistantConversationMapper.java');
    expect(entity).toContain('private String folderTask;');
    expect(mapper).toContain('int insertFolderTaskIgnore(@Param("c") AssistantConversation conversation);');
    expect(mapper).toContain('is_draft, is_pinned, folder_task, del_flag, create_time');
    expect(mapper).toContain("'0', '0', '1', '0', CURRENT_TIMESTAMP");
  });

  it('接口：POST /assistant/conversation/folder-task，权限 smartdock:assistant:use，走 ActiveScopeResolver', () => {
    const ctrl = readRepo('backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/controller/AssistantConversationFolderTaskController.java');
    expect(ctrl).toContain('@RequestMapping("/assistant/conversation")');
    expect(ctrl).toContain('@PostMapping("/folder-task")');
    expect(ctrl).toContain('@SaCheckPermission("smartdock:assistant:use")');
    expect(ctrl).toContain('scopeResolver.resolve()');
    const svc = readRepo('backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/service/ConversationFolderTaskService.java');
    expect(svc).toContain('task.setFolderTask("1");');
    expect(svc).toContain('"1".equals(row.getFolderTask())');
    expect(svc).toContain('AssistantFolderService.normalizeName(name);');
    const folderSvc = readRepo('backend/ruoyi-modules/ruoyi-assistant/src/main/java/com/smartdock/assistant/service/AssistantFolderService.java');
    expect(folderSvc).toContain('"项目名称须为 1-60 个字", 400');
    expect(svc).toContain('"会话不存在或无权访问", 403');
    expect(svc).toContain('"会话标识已被占用，请重试", 409');
  });

  it('DDL：baseline 01_schema.sql 与 migration 都有 folder_task 列，且 initdb 副本已同步', () => {
    const base = readRepo('backend/script/sql/baseline/01_schema.sql');
    const mig = readRepo('backend/script/sql/migration/2026-12-18_folder_task.sql');
    const init01 = readRepo('deploy/sql/initdb/01_schema.sql');
    const init08 = readRepo('deploy/sql/initdb/08_migrations.sql');
    expect(base).toContain('folder_task character varying(1) DEFAULT \'0\'::character varying NOT NULL');
    expect(mig).toContain('ADD COLUMN IF NOT EXISTS folder_task character varying(1) DEFAULT \'0\'::character varying NOT NULL');
    expect(init01.replace(/\r\n/g, '\n')).toBe(base.replace(/\r\n/g, '\n'));
    expect(init08).toContain('-- ===================== 2026-12-18_folder_task.sql =====================');
    expect(init08).toContain('ADD COLUMN IF NOT EXISTS folder_task');
  });
});
