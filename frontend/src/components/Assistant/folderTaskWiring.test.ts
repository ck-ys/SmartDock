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
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');
const readRepo = (rel: string) => fs.readFileSync(path.resolve(ROOT, rel), 'utf8');

describe('Q1补-1 前端：左栏文件夹区 + 命名框 + 创建/上传编排', () => {
  const ws = read('AssistantWorkspace.vue');
  const api = read('../../api/smartdock/assistant/index.ts');

  it('API：AssistantConversation 带 folderTask；createFolderTask 打到 /assistant/conversation/folder-task', () => {
    expect(api).toContain('folderTask?: string;');
    expect(api).toContain('export function createFolderTask(threadId: string, name: string)');
    expect(api).toContain("url: '/assistant/conversation/folder-task'");
    expect(api).toContain('data: { threadId, name }');
  });

  it('左栏：导航下方有「文件夹」区，区头带计数与 ＋；空态引导可点；默认最多显示 3 条 + 显示全部', () => {
    expect(ws).toContain('class="ag-folder-sec" data-folder-section');
    expect(ws).toContain('class="ag-folder-hd"');
    expect(ws).toContain('class="ag-list-ic ag-folder-add"');
    expect(ws).toContain("title=\"上传文件夹（先命名再创建文件夹任务）\"");
    expect(ws).toContain("'还没有文件夹 · 点 ＋ 上传'");
    expect(ws).toContain('const FOLDER_SECTION_LIMIT = 3;');
    expect(ws).toContain('显示全部 ${folderTasks.length} 个');
    expect(ws).toContain("v-if=\"taskFilter === 'recent'\" class=\"ag-folder-sec\"");
  });

  it('文件夹行：细线 folder 图标 + 名称 + ⋯ 菜单（重命名 / 上传文件夹 / 置顶 / 归档）', () => {
    expect(ws).toContain('class="conv-item ag-folder-row"');
    expect(ws).toContain('<span class="s-folder" aria-hidden="true"><IconSpan name="folder" :size="16" /></span>');
    expect(ws).toContain('@click="openFolderTask(c)"');
    expect(ws).toContain('>重命名</button>');
    expect(ws).toContain('>上传文件夹</button>');
    expect(ws).toContain("'取消置顶' : '置顶' }}");
    expect(ws).toContain('>归档</button>');
  });

  it('命名框：默认本地文件夹原名、1–60 字校验、显示将上传数量/大小/跳过数、只传副本说明、创建按钮', () => {
    expect(ws).toContain(':title="folderDialogTitle"');
    expect(ws).toContain("return t ? `上传到「${displayTitle(t)}」` : '添加文件夹';");
    expect(ws).toContain('v-model="folderNameDraft"');
    expect(ws).toContain('maxlength="60"');
    expect(ws).toContain('const folderNameValid = computed');
    expect(ws).toContain('只传副本，原文件夹不会变；子目录会拍平');
    expect(ws).toContain('创建文件夹任务');
    expect(ws).toContain('将上传 ${p.accepted.length} 个文件（${formatSize(p.totalBytes)}）');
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

  it('编排：0 接受不弹框不建任务；创建文件夹任务→逐个上传副本→刷新列表→打开任务与文件栏；部分失败保留任务', () => {
    expect(ws).toContain('if (plan.accepted.length === 0)');
    expect(ws).toContain('const res: any = await createFolderTask(tid, name);');
    expect(ws).toContain('await uploadWorkspaceFile(task.threadId, asFlatFile(item.file, item.relPath));');
    expect(ws).toContain('await loadConversations(true);');
    expect(ws).toContain('filePanel.openList();');
    expect(ws).toContain('上传 ${plan.accepted.length - failed} 个成功、${failed} 个失败');
    expect(ws).toContain('folderNameDraft.value = appendTo ? displayTitle(appendTo) : (seg || \'文件夹\').slice(0, 60);');
  });

  it('列表口径：默认视图时间分组排除文件夹任务（仅 agent 壳）；筛选视图平铺时行首保留文件夹图标；任务列表计数不含文件夹任务', () => {
    expect(ws).toContain("props.variant === 'agent' && c.folderTask === '1'");
    expect(ws).toContain("v-if=\"c.folderTask === '1'\" class=\"s-folder\"");
    expect(ws).toContain('const agentFolderCount = computed(() => folderTasks.value.length);');
    expect(ws).toContain('const list = filtered.value.filter((c) => isFolderTask(c) && c.status !== \'ARCHIVED\');');
    expect(ws).toContain('const ia = pins.value.indexOf(String(a.id));');
  });

  it('文件夹行键盘：重命名回车/菜单键不冒泡到行级打开；文件夹区多时可自身滚动', () => {
    expect(ws).toContain('@keydown.enter.stop="saveRename(c)"');
    expect(ws).toContain('class="ag-folder-menu" role="menu" @click.stop @keydown.stop');
    expect(ws).toContain('max-height: 38vh;');
  });

  it('点开文件夹任务等会话切换完再开文件栏；创建/追加成功后仅真正打开才开文件栏', () => {
    expect(ws).toContain('async function openFolderTask(c: AssistantConversation) {');
    expect(ws).toContain('await openConversation(c);');
    expect(ws).toContain('if (state.threadId === c.threadId) filePanel.openList();');
    expect(ws).toContain('const opened = state.threadId === target.threadId;');
    expect(ws).toContain('if (opened) filePanel.openList();');
  });

  it('创建中 Esc/关闭被锁 + before-close 清理；追加模式标题/按钮/名称框分支；追加配额按剩余量预检', () => {
    expect(ws).toContain(':close-on-press-escape="!folderCreating"');
    expect(ws).toContain(':before-close="onFolderDialogBeforeClose"');
    expect(ws).toContain('function onFolderDialogBeforeClose(done: () => void) {');
    expect(ws).toContain('const folderDialogTitle = computed(() => {');
    expect(ws).toContain('<template v-if="!folderAppendTarget">');
    expect(ws).toContain("{{ folderAppendTarget ? '上传文件夹' : '创建文件夹任务' }}");
    expect(ws).toContain('const rows = await listWorkspaceFiles(appendTo.threadId);');
    expect(ws).toContain('const plan = planFolderUpload(entries, Math.max(0, SESSION_MAX_BYTES - used));');
    expect(ws).toContain('const run = ++folderRunId;');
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
    expect(svc).toContain('"文件夹名称须为 1-60 个字符", 400');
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
