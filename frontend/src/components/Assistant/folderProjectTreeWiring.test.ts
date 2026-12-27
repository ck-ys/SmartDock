/**
 * 项目工作区 F3 / F5 / F6 / F7（FE-3，2026-12-20）：前端接线守卫（读源码断言）。
 * 钉住工作台编排、左栏项目树、项目行 / 任务行 / 信息卡、FilePanel 共享文件与上传批次接线；
 * 任何一处漏接（事件没绑、旧区分还在、Teleport 缺失、重试没接上）都要红。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
// Windows 工作区 checkout 是 CRLF，断言写的是 LF 多行片段：读进来统一换行再比
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8').replace(/\r\n/g, '\n');

const ws = read('AssistantWorkspace.vue');
const tree = read('FolderProjectTree.vue');
const row = read('FolderProjectRow.vue');
const taskRow = read('FolderTaskRow.vue');
const infoCard = read('FolderInfoCard.vue');
const fp = read('FilePanel.vue');
const sidePane = read('WorkspaceSidePane.vue');

function fnBody(src: string, start: string, end: string): string {
  const from = src.indexOf(start);
  expect(from).toBeGreaterThanOrEqual(0);
  const to = src.indexOf(end, from + start.length);
  expect(to).toBeGreaterThan(from);
  return src.slice(from, to);
}

describe('AssistantWorkspace：左栏项目树取代旧「文件夹」区', () => {
  it('旧 .ag-folder-sec 区与旧编排 / 旧样式已删除', () => {
    expect(ws).not.toContain('ag-folder-sec');
    expect(ws).not.toContain('ag-folder-hd');
    expect(ws).not.toContain('ag-folder-row');
    expect(ws).not.toContain('folderMenuId');
    expect(ws).not.toContain('FOLDER_SECTION_LIMIT');
    expect(ws).not.toContain('folderDialogOpen');
  });

  it('默认视图（agent + 最近更新）挂项目树，事件全部接上；筛选视图仍走旧平铺', () => {
    expect(ws).toContain('<folder-project-tree');
    expect(ws).toContain('v-if="variant === \'agent\' && taskFilter === \'recent\'"');
    expect(ws).toContain(':search="kw"');
    expect(ws).toContain(':active-thread-id="state.threadId || \'\'"');
    expect(ws).toContain('@open-task="onOpenFolderTask"');
    expect(ws).toContain('@view-task-files="onViewTaskFiles"');
    expect(ws).toContain('@archive-task="onArchiveFolderTask"');
    expect(ws).toContain('@rename-task="onRenameFolderTask"');
    expect(ws).toContain('@new-task="onNewTaskInFolder"');
    expect(ws).toContain('@view-files="onProjectViewFiles"');
    expect(ws).toContain('@upload-folder="openFolderUpload"');
    expect(ws).toContain('@change-icon="openProjectIconPicker"');
    expect(ws).toContain('@rename="onRenameFolder"');
    expect(ws).toContain('@set-pin="onSetFolderPinned"');
    expect(ws).toContain('@set-archived="onSetFolderArchived"');
    // 任务行上不再有逐行「恢复项目」入口（板上文字没有）：整条 restore-project 链路删除
    expect(ws).not.toContain('restore-project');
    expect(ws).toContain('@focus-draft="focusComposer"');
  });

  it('项目树拿到输入框位置：工作台把 composerRect 传给 info-avoid，项目树再交给信息卡（漏一处 = 信息卡盖住输入区且不报错）', () => {
    const tag = ws.slice(ws.indexOf('<folder-project-tree'), ws.indexOf('/>', ws.indexOf('<folder-project-tree')));
    expect(tag).toContain(':info-avoid="composerRect"');
    expect(tag).toContain(':conversation-rows="conversations"');
    const fn = fnBody(ws, 'function composerRect()', '\n}\n');
    expect(fn).toContain('composerRef.value?.$el');
    expect(fn).toContain('getBoundingClientRect()');

    const cardTag = tree.slice(tree.indexOf('<FolderInfoCard'), tree.indexOf('/>', tree.indexOf('<FolderInfoCard')));
    expect(cardTag).toContain(':avoid="infoAvoid"');
    expect(cardTag).toContain(':height="infoCardHeight"');
    expect(cardTag).toContain('ref="infoCardRef"');
    expect(tree).toContain('props.infoAvoid()');
    // 「…」菜单打开 = 关信息卡：普通项目行与归档项目行都要接上（漏一处 = 菜单压在卡片上）
    expect(tree.match(/@menu-open="closeInfoNow"/g)?.length).toBe(2);
    expect(row).toContain("emit('menu-open');");
  });

  it('普通任务列表排除项目任务（isLooseTask）；筛选视图平铺行保留文件夹图标', () => {
    expect(ws).toContain("props.variant === 'agent' && !isLooseTask(c)");
    expect(ws).toContain('v-if="c.folderTask === \'1\'" class="s-folder"');
    // 旧的文件夹任务计数随旧区删除，任务列表计数不再含项目任务
    expect(ws).not.toContain('agentFolderCount');
  });
});

describe('AssistantWorkspace：编排（草稿 / 会话 / 作用域 / 图标弹框）', () => {
  it('MsgFlow 与 Composer 的 new-session 都把 payload 透传给 onNewSession', () => {
    const hits = ws.match(/@new-session="onNewSession\(\$event\)"/g) ?? [];
    expect(hits.length).toBeGreaterThanOrEqual(2);
    expect(ws).not.toContain('@new-session="onNewSession"');
  });

  it('Composer 的 folder-upload / view-files 已接上', () => {
    expect(ws).toContain('@folder-upload="openFolderUpload($event)"');
    expect(ws).toContain('@view-files="onViewFiles"');
    const body = fnBody(ws, 'function onViewFiles()', 'async function onOpenFolderTask');
    expect(body).toContain("siderTabs.show('files')");
    expect(body).toContain('filePanel.openList({ force: true })');
  });

  it('openConversation 在 applyHistory 之后写入 enterConversation（threadId / folderId / archived）', () => {
    const body = fnBody(ws, 'async function openConversation', '/** 批A：检测到自动压缩');
    const applyAt = body.indexOf('applyHistory(list, c.threadId, issueRows, c.id);');
    const enterAt = body.indexOf(
      'folderWorkspace.enterConversation(c.threadId, folderKey(c.folderId), { archived: c.status === \'ARCHIVED\' });'
    );
    expect(applyAt).toBeGreaterThanOrEqual(0);
    expect(enterAt).toBeGreaterThan(applyAt);
  });

  it('openConversation 切会话前先确认草稿保护（switch）；同会话重开不弹；上传完成自动打开新建任务跳过确认', () => {
    const body = fnBody(ws, 'async function openConversation', '/** 批A：检测到自动压缩');
    const proceedAt = body.indexOf("interruptGuard.proceed('switch', c.threadId)");
    const guardAt = body.indexOf("folderWorkspace.confirmDraftChange('switch')");
    const beginAt = body.indexOf('openingGuard.begin(c, c.id)');
    expect(proceedAt).toBeGreaterThanOrEqual(0);
    expect(guardAt, '打开旧任务前必须调草稿保护（计划 H01 / 契约 §10：0 次静默丢草稿）').toBeGreaterThan(proceedAt);
    expect(guardAt).toBeLessThan(beginAt);
    // 同一会话重开（自动压缩重放 / 在途轮恢复）不弹
    expect(body).toContain('const sameConversation = !state.draftMode && state.threadId === c.threadId;');
    // 上传完成自动打开刚新建的任务：草稿文字跟着带进新任务，不弹确认
    expect(ws).toContain('await openConversation(row, { skipDraftGuard: true, navigate: true });');
  });

  it('onNewSession(payload)：确认草稿切换 → 继承规则 → startDraft', () => {
    const body = fnBody(ws, 'async function onNewSession(', '/** 列表分页');
    expect(body).toContain('folderWorkspace.confirmDraftChange(\'new\')');
    expect(body).toContain('let nextFolderId: string | null = folderKey(payload?.folderId);');
    expect(body).toContain('folderWorkspace.folderById(curFolder)?.archived === false');
    expect(body).toContain('folderWorkspace.startDraft(nextFolderId);');
    // 既有行为保留
    expect(body).toContain('await interruptGuard.proceed(\'new\')');
    expect(body).toContain('openingGuard.cancel();');
    expect(body).toContain('newSession({ skipStop: true });');
    // 确认在切换（newSession）之前
    expect(body.indexOf('confirmDraftChange')).toBeLessThan(body.indexOf('newSession({ skipStop: true })'));
  });

  it('挂载加载项目列表；两处作用域变化与卸载都 reset 并重新 load', () => {
    const scope1 = fnBody(ws, 'async function handleScopeChange()', 'function syncScopeFromStore()');
    expect(scope1).toContain('scopeTick.value += 1;');
    expect(scope1).toContain('folderWorkspace.reset();');
    expect(scope1).toContain('void folderWorkspace.load();');
    const scope2 = fnBody(ws, 'function syncScopeFromStore()', 'subscribeScopeChange');
    expect(scope2).toContain('scopeTick.value += 1;');
    expect(scope2).toContain('folderWorkspace.reset();');
    expect(scope2).toContain('void folderWorkspace.load();');
    expect(ws).toContain('if (props.variant === \'agent\') {\n    void folderWorkspace.load();\n  }\n  await loadConversations();');
    const unmount = fnBody(ws, 'onUnmounted(() => {', 'offScopeChange();');
    expect(unmount).toContain('uploadRunSeq += 1;');
    expect(unmount).toContain('folderWorkspace.reset();');
  });

  it('草稿转正：用转正前 draftFolderId 归位并作废该项目任务缓存；列表刷新后按真实行对齐', () => {
    const w = fnBody(ws, '// 草稿转正（契约 §6）', '// 首句发出');
    expect(w).toContain('if (tid === folderWorkspace.threadId)');
    expect(w).toContain('const draftFolder = folderKey(folderWorkspace.draftFolderId);');
    expect(w).toContain('folderWorkspace.enterConversation(tid, draftFolder, { archived: false });');
    expect(w).toContain('folderTreeRef.value?.invalidateFolder(draftFolder);');
    const sync = fnBody(ws, 'function syncFolderFromConversationList()', '// 草稿转正');
    expect(sync).toContain('const row = conversations.value.find((c) => c.threadId === state.threadId);');
    expect(sync).toContain('folderTreeRef.value?.invalidateTasks();');
    expect(ws).toContain('folderTreeRef.value?.invalidateTasks();\n    syncFolderFromConversationList();');
  });

  it('项目任务点击：桌面宽屏自动开文件面板文件页签，窄屏只聚焦输入框；显式「查看文件」开文件面板', () => {
    const open = fnBody(ws, 'async function onOpenFolderTask', 'async function onViewTaskFiles');
    expect(open).toContain('await openConversation(conversationFromFolderTask(payload.task), { navigate: true });');
    expect(open).toContain('if (fpWide.value)');
    expect(open).toContain('openFilesTab();');
    expect(open).toContain('focusComposer();');
    const view = fnBody(ws, 'async function onViewTaskFiles', 'async function onArchiveFolderTask');
    expect(view).toContain('openFilesTab(true);');
    const proj = fnBody(ws, 'async function onProjectViewFiles', 'async function onRenameFolder');
    expect(proj).toContain("pushToast('这个项目还没有任务', 'info')");
    expect(proj).toContain('listFolderTasks(fid, 1, 0)');
    expect(proj).toContain('openFilesTab(true);');
  });

  it('项目改名 / 置顶 / 归档 / 恢复走 folderWorkspace，失败 pushToast(err)', () => {
    expect(ws).toContain('await folderWorkspace.rename(id, next);');
    expect(ws).toContain('await folderWorkspace.setPinned(id, pinned);');
    expect(ws).toContain('await folderWorkspace.setArchived(id, archived);');
    expect(ws).toContain("pushToast(folderErrText(e, pinned ? '置顶失败，请稍后再试' : '取消置顶失败，请稍后再试'), 'err')");
    expect(ws).toContain("pushToast(folderErrText(e, archived ? '归档失败，请稍后再试' : '恢复失败，请稍后再试'), 'err')");
  });

  it('项目图标弹框：挂 ProjectIconPicker，apply-icon 走 folderWorkspace.setIcon', () => {
    expect(ws).toContain('<project-icon-picker');
    expect(ws).toContain(':visible="iconPickerVisible"');
    expect(ws).toContain(':folder="iconPickerFolder"');
    expect(ws).toContain(':apply-icon="applyProjectIcon"');
    expect(ws).toContain('@update:visible="onIconPickerVisible"');
    expect(ws).toContain('@applied="onProjectIconApplied"');
    expect(ws).toContain('folderWorkspace.setIcon(String(id), icon)');
  });
});

describe('AssistantWorkspace：上传编排（目录选择 → 弹框 → 上传 → 结算）', () => {
  it('隐藏 webkitdirectory input 保留，点 ＋ / 行内「上传文件夹」都走 openFolderUpload', () => {
    expect(ws).toContain('type="file" hidden webkitdirectory multiple :accept="folderAccept" @change="onFolderDirChange"');
    expect(ws).toContain('function openFolderUpload(folderId?: string | null)');
    expect(ws).toContain('pendingUploadFolderId = folderKey(folderId);');
  });

  it('预检：新建 50MB / 追加 50MB−已用；默认名取目录名截 60 或「未命名项目」；重名提醒不在打开时按默认名算死', () => {
    const body = fnBody(ws, 'async function onFolderDirChange', 'function closeUploadDialog');
    expect(body).toContain("planFolderUpload(entries, limitBytes, '项目')");
    expect(body).toContain('const limitBytes = mode === \'create\' ? SESSION_MAX_BYTES : Math.max(0, SESSION_MAX_BYTES - usedBytes);');
    expect(body).toContain("const dirName = localDirName(entries) || '未命名项目';");
    expect(body).toContain('const defaultName = truncateFolderName(dirName);');
    // 重名提醒跟着弹框输入框里的名字现算（弹框拿现有项目名单自己比），这里不再按默认名算一个开关
    expect(body).not.toContain('duplicateName');
    expect(body).toContain('upload.visible = true;');
  });

  it('FolderUploadDialog 按契约 §4 传参 / 接事件', () => {
    const block = fnBody(ws, '<folder-upload-dialog', '<project-icon-picker');
    expect(block).toContain(':visible="upload.visible"');
    expect(block).toContain(':mode="upload.mode"');
    expect(block).toContain(':phase="upload.phase"');
    expect(block).toContain(':plan="upload.plan"');
    expect(block).toContain(':default-name="upload.defaultName"');
    expect(block).toContain(':target-name="upload.targetName"');
    expect(block).toContain(':used-bytes="upload.usedBytes"');
    expect(block).toContain(':existing-names="uploadExistingNames"');
    // 「最小化」只在上传阶段、且当前批次确实最小化时才传给弹框（2026-12-20 第二轮回修）：上一批留下的最小化状态
    // 不许让新打开的确认弹框失去 Esc 与聚焦
    expect(block).toContain(':minimized="uploadDialogMinimized"');
    expect(block).toContain('@update:visible="onUploadVisible"');
    expect(block).toContain('@confirm="onUploadConfirm"');
    expect(block).toContain('@minimize="onUploadMinimize"');
    expect(block).toContain('@restore="onUploadRestore"');
    expect(block).toContain('@retry-failed="onUploadRetryFailed"');
    expect(block).toContain('@cancel="onUploadCancel"');
  });

  it('确认：0 接受不建；新建复用 pendingFolderTaskId；创建后 load(true)；上传走 folderUploadStore.startUpload', () => {
    const body = fnBody(ws, 'async function onUploadConfirm', 'interface UploadSettleCtx');
    // 2026-12-20 第二轮回修：入口多挡一道「正在查任务号」（追加确认后那一小会儿主按钮还能点）
    expect(body).toContain("if (upload.phase !== 'confirm' || uploadConfirmBusy)");
    expect(body).toContain('if (!plan || plan.accepted.length === 0)');
    expect(ws).toContain('let pendingFolderTaskId = \'\';');
    expect(body).toContain('const tid = pendingFolderTaskId || (pendingFolderTaskId = newThreadId());');
    expect(body).toContain('const res: any = await createFolderTask(tid, trimmed);');
    expect(body).toContain('await folderWorkspace.load(true);');
    expect(body).toContain('folderUploadStore.startUpload({');
    expect(body).toContain('limitBytes: upload.limitBytes');
    expect(body).toContain('onSettled:');
    expect(body).not.toContain('uploadWorkspaceFile(');
  });

  it('结算：失效信息卡 + 项目任务缓存、刷新会话、摘要 toast（成功/失败/跳过）、新建后打开首个任务与文件面板', () => {
    const body = fnBody(ws, 'async function handleUploadSettled', 'function conversationFromFolderTask');
    expect(body).toContain('folderWorkspace.invalidateInfo(folderId);');
    expect(body).toContain('folderTreeRef.value?.invalidateFolder(folderId);');
    expect(body).toContain('await loadConversations(true);');
    // 完成提示里的数字用提前记下来的 done / failed / skipped（2026-12-20 第二轮回修：不等刷新完再读批次）
    expect(body).toContain('上传完成：成功 ${done} 个 / 失败 ${failed} 个 / 跳过 ${skipped} 个');
    // 上传完成自动打开刚新建的任务：草稿文字跟着带过去，不弹草稿确认（skipDraftGuard）
    expect(body).toContain('await openConversation(row, { skipDraftGuard: true, navigate: true });');
    expect(body).toContain('if (state.threadId === ctx.threadId && fpWide.value)');
    expect(body).toContain('filePanel.openList({ force: true });');
  });

  it('取消只允许在 confirm 阶段；上传中关闭 = 最小化；重试失败调 retryFailed', () => {
    const cancel = fnBody(ws, 'function onUploadCancel()', 'function onUploadMinimize()');
    expect(cancel).toContain("if (upload.phase !== 'confirm')");
    expect(cancel).toContain('closeUploadDialog();');
    const visible = fnBody(ws, 'function onUploadVisible', 'function onUploadCancel');
    expect(visible).toContain('folderUploadStore.minimize();');
    const retry = fnBody(ws, 'function onUploadRetryFailed()', 'async function onUploadConfirm');
    expect(retry).toContain('folderUploadKey(upload.targetFolderId)');
    expect(retry).toContain('void folderUploadStore.retryFailed(key);');
  });

  it('异步守卫：上传编排带代数与作用域判定，旧回包丢弃不抢焦点', () => {
    expect(ws).toContain('if (run !== uploadRunSeq || !isScopeEpochCurrent(epoch))');
    expect(ws).toContain('if (ctx.run !== uploadRunSeq || !isScopeEpochCurrent(ctx.epoch))');
    expect(ws).toContain('let uploadRunSeq = 0;');
    expect(ws).toContain('let projectViewSeq = 0;');
  });
});

describe('FolderProjectTree：分组标题 / 懒加载 / 草稿行 / 已归档区 / 信息卡', () => {
  it('分组标题「项目」+ 折叠 + ＋ 上传文件夹（不再有第二个「任务列表」标题；项目计数板上文字没写，不落地）', () => {
    expect(tree).toContain('<span class="fpt-title">项目</span>');
    expect(tree).not.toContain('fpt-count');
    expect(tree).toContain('@click="emit(\'upload-folder\', null)"');
    expect(tree).toContain('const groupOpen = ref(true);');
    expect(tree).toContain('const archivedOpen = ref(false);');
    expect(tree).not.toContain('任务列表');
  });

  it('懒加载：首次展开取 5 条首页，显示更多 nextTaskFetch + 显示更多按钮', () => {
    expect(tree).toContain('if (await fetchFirstPage(id, FOLDER_TASK_DEFAULT_LIMIT)) {');
    expect(tree).toContain('const page = await listFolderTasks(id, limit, 0);');
    expect(tree).toContain('const fetch = nextTaskFetch(loaded.length);');
    expect(tree).toContain('await listFolderTasks(id, fetch.limit, fetch.offset);');
    expect(tree).toContain('显示更多');
    expect(tree).toContain('nextFolderTaskLimit');
  });

  it('草稿行「新任务（草稿）」、空态「这个项目还没有任务」、加载 / 失败态、已归档项目区', () => {
    expect(tree).toContain('新任务（草稿）');
    expect(tree).toContain('这个项目还没有任务');
    expect(tree).toContain('正在读取任务…');
    expect(tree).toContain('正在读取项目…');
    expect(tree).toContain('没有匹配的项目');
    expect(tree).toContain('还没有项目');
    expect(tree).toContain('已归档项目 (');
    expect(tree).toContain('folder-archived');
    expect(tree).not.toContain('restore-project');
  });

  it('信息卡：悬停 300ms / 可移入保持 / 触屏不弹 / Teleport 到 body', () => {
    expect(tree).toContain('createDelayedOpen(INFO_HOVER_DELAY_MS)');
    expect(tree).toContain('createDelayedOpen(INFO_HIDE_DELAY_MS)');
    expect(tree).toContain('window.matchMedia(\'(hover: hover)\')');
    expect(tree).toContain('void folderWorkspace.getInfo(id);');
    expect(tree).toContain('@enter="cancelInfoHide"');
    expect(tree).toContain('@leave="scheduleInfoHide"');
    expect(tree).toContain('infoCardRef.value?.cardRef');
    expect(infoCard).toContain('<Teleport to="body">');
    // 根节点是 Teleport：组件必须把卡片本体交出去，父组件才量得到真实高度（拿 $el 只是占位注释）
    expect(infoCard).toContain('ref="cardRef"');
    expect(infoCard).toContain('defineExpose({ cardRef });');
    expect(infoCard).toContain('位置：{{ locationText }}');
    expect(infoCard).toContain('读取中…');
    expect(infoCard).toContain('width: 320px;');
  });

  it('「显示更多」失败不藏按钮、不静默：两处模板错误行不再被「有任务」挡住，canShowMore 不因 error 返回 false', () => {
    expect(tree.split('v-else-if="errorByFolder[String(g.folder.id)]"').length - 1).toBe(2);
    expect(tree).not.toContain('errorByFolder[String(g.folder.id)] && !(tasksByFolder[String(g.folder.id)] ?? []).length');
    const fn = fnBody(tree, 'function canShowMore(', '\n}');
    expect(fn).not.toContain('errorByFolder');
    expect(fn).toContain('if (loadingByFolder[id] || exhaustedByFolder[id]) {');
  });

  it('任务缓存作废：静默重拉（旧数据留到新数据回来）；项目列表换新只丢不在列表里的项目', () => {
    expect(tree).toContain('() => folderWorkspace.folders');
    expect(tree).toContain('invalidateTasks();');
    expect(tree).toContain('invalidateFolder(key.slice(2));');
    expect(tree).toContain('defineExpose({ invalidateTasks, invalidateFolder });');
    // 作废不再 delete tasksByFolder（那会让任务行先消失再出现）
    expect(tree).not.toContain('delete tasksByFolder[id];\n    if (isExpandedId');
    expect(tree).toContain('dropTasks(id);');
  });
});

describe('FolderProjectRow：32px 行 + 固定槽位三操作 + Teleport 菜单', () => {
  it('高 32px / 圆角 8px / hover 灰底 / 无选中底色（没有 &.on）', () => {
    const style = fnBody(row, '.fpr {', '.fpr-main {');
    expect(style).toContain('height: 32px;');
    expect(style).toContain('border-radius: var(--dcs-radius-md);');
    expect(style).toContain('&:hover');
    expect(style).not.toContain('&.on');
  });

  it('ProjectIcon 16px + 单行截断名称 + 折叠时未读蓝点', () => {
    expect(row).toContain('<ProjectIcon :icon="folder.icon ?? null" :size="16" />');
    expect(row).toContain('v-if="unread && !expanded"');
    expect(row).toContain('class="fpr-unread"');
    expect(row).toContain('text-overflow: ellipsis;');
  });

  it('固定槽位三操作：… 更多 / 查看文件 / 新建任务（没有上传按钮）', () => {
    const ops = fnBody(row, '<span class="fpr-ops">', '<span v-if="folder.pinned"');
    expect(ops).toContain('title="更多"');
    expect(ops).toContain('title="查看文件"');
    // 新建任务：未归档时提示「新建任务」；归档项目只读 → 置灰并说明原因
    expect(ops).toContain(": '新建任务'");
    expect(ops).toContain("'is-off': locked");
    expect(ops).toContain(':aria-disabled="locked ? \'true\' : undefined"');
    expect(ops).not.toContain('上传');
    expect(row).toContain('width: 72px;');
    expect(row).toContain('opacity: 0;');
    expect(row).toContain('&:hover .fpr-ops');
    expect(row).toContain('&:focus-within .fpr-ops');
    expect(row).toContain('&.menu-open .fpr-ops');
  });

  it('更多菜单 Teleport 到 body、fixed、五项齐全（更改项目图标 / 重命名 / 上传文件夹 / 置顶·取消置顶 / 归档·恢复）', () => {
    expect(row).toContain('<Teleport to="body">');
    expect(row).toContain('position: fixed;');
    expect(row).toContain('>更改项目图标</button>');
    expect(row).toContain('>重命名</button>');
    expect(row).toContain('>上传文件夹</button>');
    expect(row).toContain("{{ folder.pinned ? '取消置顶' : '置顶' }}");
    expect(row).toContain("{{ folder.archived ? '恢复' : '归档' }}");
  });

  it('上传中显示「上传中 X/Y」+ 细进度条；触屏行高 ≥40px 操作常显', () => {
    expect(row).toContain('`上传中 ${done}/${total}`');
    expect(row).toContain('class="fpr-upbar"');
    expect(row).toContain('@media (hover: none)');
    expect(row).toContain('height: 40px;');
  });
});

describe('FolderTaskRow：状态槽 / 右键菜单 / 归档只读 / 触屏', () => {
  it('当前任务 aria-current=true；运行/错误/未读都带文字标签', () => {
    expect(taskRow).toContain(':aria-current="active ? \'true\' : undefined"');
    expect(taskRow).toContain("running: '运行中'");
    expect(taskRow).toContain("error: '最近一轮失败'");
    expect(taskRow).toContain("unread: '有未读消息'");
    expect(taskRow).toContain(':aria-label="slot !== \'none\' ? slotLabel : undefined"');
  });

  it('hover / 聚焦显示「归档」「查看文件」；右键菜单同样的两项且 Teleport 到 body', () => {
    expect(taskRow).toContain('title="归档"');
    expect(taskRow).toContain('title="查看文件"');
    expect(taskRow).toContain('@contextmenu.prevent="openCtxMenu"');
    expect(taskRow).toContain('<Teleport to="body">');
    expect(taskRow).toContain('>归档</button>');
    expect(taskRow).toContain('>查看文件</button>');
    expect(taskRow).toContain('&:focus-within .ftr-ops');
  });

  it('双击重命名走现有 rename 流程；归档项目下的任务行不逐行放「项目已归档（只读回放）」和「恢复项目」', () => {
    expect(taskRow).toContain('@dblclick.stop="startRename"');
    expect(taskRow).toContain("emit('rename', props.task, next.trim())");
    // 板上文字没有这两个元素；它们还把标题挤到 0 宽（真机实测）。恢复入口 = 项目行「…」菜单 + 输入区
    const tpl = fnBody(taskRow, '<template>', '\n<script lang="ts">');
    expect(tpl).not.toContain('项目已归档');
    expect(tpl).not.toContain('恢复项目');
    expect(tpl).not.toContain('ftr-archived');
    expect(tpl).not.toContain('ftr-restore');
    expect(taskRow).not.toContain('restore-project');
    // 只为那个按钮传的 folderId prop 一并去掉（任务对象自己的 folderId 字段还在 FolderTaskLike 里）
    expect(taskRow).not.toContain('folderId?: string;');
  });

  it('任务行右侧一列：时间与操作共用同一列（绝对定位），操作不常驻占宽，标题不因悬停变宽', () => {
    expect(taskRow).toContain('<span class="ftr-tail">');
    // 带换行的标记：`&:focus-within .ftr-ops {` 这类嵌套选择器也含 `.ftr-ops {`，不能当规则起点
    const tail = fnBody(taskRow, '\n.ftr-tail {', '\n.ftr-op {');
    expect(tail).toMatch(/\n\.ftr-tail\s*\{[^}]*position:\s*absolute;/);
    expect(tail).toMatch(/\n\.ftr-ops\s*\{[^}]*position:\s*absolute;/);
    expect(tail).toMatch(/\n\.ftr-time\s*\{[^}]*white-space:\s*nowrap;/);
    // 行的右内边距 = 48 列 + 8 边距 + 4 间隔
    expect(taskRow).toMatch(/\n\.ftr \{[^}]*padding:\s*0 60px 0 26px;/);
    // 操作与时间不再是行内占位的 flex 项（常驻 48px 会把标题挤到只剩几个字）
    expect(fnBody(taskRow, '\n.ftr-ops {', '\n.ftr-op {')).not.toMatch(/\{[^}]*flex:\s*none/);
    expect(fnBody(taskRow, '\n.ftr-tail {', '\n.ftr-time {')).not.toMatch(/\{[^}]*flex:\s*none/);
  });

  it('触屏（无 hover）行高 ≥40px、操作常显', () => {
    expect(taskRow).toContain('@media (hover: none)');
    expect(taskRow).toContain('min-height: 40px;');
  });
});

describe('FilePanel：共享文件标题 + 上传批次进度 / 失败 / 重试 / 结束后强刷', () => {
  it('项目任务显示「共享文件 <项目名> · N 个」，无项目名只显示「共享文件」', () => {
    expect(fp).toContain("const isProjectTask = computed(() => !folderWorkspace.draftMode && folderWorkspace.currentFolderId !== null);");
    expect(fp).toContain("class=\"fp-shared\"");
    expect(fp).toContain("sharedFilesTitle(folderWorkspace.currentFolder?.name ?? '', state.files.length)");
    expect(fp).toContain("return '共享文件';");
    expect(fp).toContain('return `共享文件 ${name} · ${n} 个`;');
  });

  it('上传中 / 失败批次：当前文件名 + 百分比 + 失败列表（文件名 + 原因）+「重试」调 retryFailed(key)', () => {
    expect(fp).toContain('folderUploadStore.getBatch(folderWorkspace.currentFolderId)');
    expect(fp).toContain("v-if=\"projectUpload\" class=\"fp-up\"");
    expect(fp).toContain('上传中');
    expect(fp).toContain('上传未全部完成');
    expect(fp).toContain('projectUpload.currentName');
    expect(fp).toContain('projectUpload.percent');
    expect(fp).toContain('f.name');
    expect(fp).toContain('f.reason');
    expect(fp).toContain('重试');
    expect(fp).toContain('folderUploadStore.retryFailed(folderUploadKey(folderWorkspace.currentFolderId))');
  });

  it('上传结束（done / failed）强制刷新清单；embedded / tab props 契约不变', () => {
    expect(fp).toContain('void filePanel.refreshList({ force: true });');
    expect(fp).toContain("status === 'done' || status === 'failed'");
    expect(fp).toContain('embedded?: boolean;');
    expect(fp).toContain("tab?: 'files' | 'review';");
  });
});

describe('不碰 WorkspaceSidePane', () => {
  it('WorkspaceSidePane.vue 没有项目工作区接线 / 类名（本批一行未改）', () => {
    expect(sidePane).not.toContain('folderWorkspace');
    expect(sidePane).not.toContain('folderUploadStore');
    expect(sidePane).not.toContain('FolderProjectTree');
    expect(sidePane).not.toContain('FolderTaskRow');
    expect(sidePane).not.toContain('FolderInfoCard');
    expect(sidePane).not.toContain('sharedFilesTitle');
    expect(sidePane).not.toContain('fpt-');
    expect(sidePane).not.toContain('fpr-');
    expect(sidePane).not.toContain('ftr-');
  });
});
