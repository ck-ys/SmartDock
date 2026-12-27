import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (p: string) => fs.readFileSync(p, 'utf8');
const COMPOSER = read(path.resolve(HERE, 'Composer.vue'));
const WORKSPACE = read(path.resolve(HERE, 'AssistantWorkspace.vue'));
const USE = read(path.resolve(HERE, 'useAssistant.ts'));
const API = read(path.resolve(HERE, '../../api/smartdock/assistant/index.ts'));

const scriptOf = (src: string) => src.slice(src.indexOf('<script setup'), src.indexOf('</script>'));
const templateOf = (src: string) => src.slice(0, src.indexOf('<script setup'));

describe('Q13 上传资料流程接线（源码守卫）', () => {
  it('新会话首次上传先建草稿会话：API 契约 + ensureUploadThread 合并并发 + draftCreated 标记', () => {
    expect(API).toMatch(/export function createDraftConversation\([\s\S]*?/);
    expect(API).toContain("url: '/assistant/conversation/draft'");
    const comp = scriptOf(COMPOSER);
    expect(comp).toContain('createDraftConversation');
    expect(comp).toContain('let draftCreating: Promise<string> | null = null;');
    expect(comp).toMatch(/async function ensureUploadThread\(\): Promise<string>/);
    expect(comp).toContain('if (!props.state.draftMode || props.state.draftCreated)');
    expect(comp).toContain('props.state.draftCreated = true;');
    expect(comp).toContain('return draftCreating;');
    expect(USE).toContain('draftCreated: boolean;');
    expect(USE).toContain('draftCreated: false,');
    // 工作台：草稿会话落库前映射空串（免 404 文案），落库后放行同一 threadId
    expect(WORKSPACE).toContain('state.draftMode && !state.draftCreated ? \'\' : state.threadId');
    expect(WORKSPACE).toContain('Q13');
    expect(COMPOSER).toContain('class="draft-hint"');
    expect(COMPOSER).toContain('草稿会话：不进会话列表，发送首条消息后转正');
  });

  it('附件 accept 与白名单同源（无 .ppt），附件与会话文件夹共享胶囊队列', () => {
    const tpl = templateOf(COMPOSER).replace(/<!--[\s\S]*?-->/g, '');
    expect(tpl).toContain(':accept="ATTACH_ACCEPT"');
    expect(COMPOSER).toContain("import { choosePopupSide, clampOpenWidth, popupMaxHeight } from './popupGeometry';");
    expect(COMPOSER).toMatch(/ATTACH_ACCEPT,\s*capsuleStatusText/);
    const QUEUE = read(path.resolve(HERE, 'attachmentQueue.ts'));
    expect(QUEUE).toContain("export const ATTACH_SUFFIXES = ['docx', 'xlsx', 'pptx', 'pdf', 'txt'] as const;");
    expect(QUEUE).toContain('export const ATTACH_ACCEPT = ATTACH_SUFFIXES.map((s) => `.${s}`).join(\',\');');
    expect(QUEUE).not.toMatch(/ATTACH_SUFFIXES.*ppt'/);
    expect(tpl).not.toContain('.ppt');
    // 顶层只有两项（给对话用附件 / 上传到会话文件夹）；文件夹在二级，不单独占入口
    const comp = scriptOf(COMPOSER);
    expect(comp).toContain("id: 'attach'");
    expect(comp).toContain("id: 'ws-entry'");
    expect(comp).toContain('const dataRows: AddRow[] = wsSub.value');
    expect(comp).toContain("id: 'ws-file'");
    expect(comp).toContain("id: 'ws-dir'");
    expect(comp).toContain("if (row.id === 'ws-entry')");
    expect(comp).toContain('const wsSub = ref(false);');
    // 上传前清单提示 + 拖文件夹提示
    expect(comp).toContain('将上传 ${plan.accepted.length} 个文件');
    expect(comp).toContain('file: asFlatFile(item.file, item.relPath)');
    expect(comp).toContain('validateFolderUploadFile({ name: c.name, size: c.size })');
    expect(comp).toContain('拖入的文件夹请用「+ → 上传到会话文件夹 → 选择文件夹」上传副本');
    // 胶囊四态（等待会话/上传中%/就绪/失败原因+重试+移除）
    expect(tpl).toContain('class="chip fchip att-cap"');
    expect(tpl).toContain("'ph-' + c.phase");
    expect(tpl).toContain('capsuleStatusText(c)');
    expect(tpl).toContain('v-if="c.phase === \'failed\'"');
    expect(tpl).toContain('@click="retryCapsule(c)"');
    expect(tpl).toContain('@click="removeCapsule(c)"');
    expect(comp).toContain("phase: 'waiting-session'");
    expect(comp).toContain("phase: 'uploading'");
    expect(comp).toContain("phase: 'ready'");
    expect(comp).toContain("phase: 'failed'");
    expect(comp).toContain('function retryCapsule(');
    expect(comp).toContain('function removeCapsule(');
    // 上传走项目封装路径，错误统一走分类器
    expect(comp).toContain("'/resource/oss/upload'");
    expect(comp).toContain("fd.append('bizSource', 'ASSISTANT')");
    expect(comp).toContain('/assistant/workspace/file/upload');
    expect(comp).toContain('threadHeaders(threadId)');
    expect(comp).toContain('classifyUploadError(err)');
    expect(comp).toContain('registerAssistantAttachment({ ossId, threadId: tid })');
  });

  it('发送前挡住上传中窗口；发送时把已就绪附件保存在会话文件夹；未发送附件不落 localStorage', () => {
    const comp = scriptOf(COMPOSER);
    const onSend = comp.slice(comp.indexOf('function onSend()'), comp.indexOf('/* / 与 @ 命令菜单'));
    expect(onSend).toContain('if (uploadBusy.value)');
    expect(onSend).toContain('persistReadyCapsulesToFolder();');
    expect(onSend).toContain('uploadCapsules.value = [];');
    expect(comp).toContain('const uploadBusy = computed(() => isUploadsBusy(uploadCapsules.value));');
    expect(comp).toContain('!uploadBusy.value');
    expect(comp).toContain('uploadWorkspaceFile(tid, c.file as File)');
    // 发送带附件卡片：Composer 把已就绪附件随 send 事件传给回合；MsgFlow 渲染卡片；历史由后端数据决定
    expect(comp).toContain('let sentAttachments: SentAttachmentCard[];');
    expect(comp).toContain("emit('send', q, stampMap[THINK[thinkLevel.value].tier] ?? '', fwdProps(), sentAttachments.length ? sentAttachments : undefined);");
    const MSGFLOW = read(path.resolve(HERE, 'MsgFlow.vue'));
    const USE = read(path.resolve(HERE, 'useAssistant.ts'));
    expect(MSGFLOW).toContain('v-if="turn.attachments && turn.attachments.length" class="me-atts"');
    expect(MSGFLOW).toContain('class="me-att"');
    expect(USE).toContain('attachments?: Array<{ name: string; size?: number }>');
    expect(USE).toContain('runTurn(q, stamp, fwd, 0, undefined, attachments)');
    const WS = read(path.resolve(HERE, 'AssistantWorkspace.vue'));
    expect(WS).toContain('send(q, stamp, fwd, attachments);');
    for (const line of comp.split('\n')) {
      if (/localStorage/.test(line)) {
        expect(line).not.toMatch(/capsule|uploadCapsules|c\.file|attachments/i);
      }
    }
    expect(COMPOSER).toContain('未发送附件只在内存，不落 localStorage');
  });

  it('Q10-05 回修：换会话保留附件胶囊槽位（不中止在途上传）；批量只统计本批失败；拖入目录提示后直接返回', () => {
    expect(COMPOSER).toContain('slot.uploadCapsules');
    expect(COMPOSER).toContain('capsuleOwners');
    expect(COMPOSER).toContain('refreshAttachmentsForSlot(ownerKey, tid)');
    expect(COMPOSER).not.toContain('for (const c of uploadCapsules.value) abortCapsuleUpload(c.id);');
    expect(COMPOSER).toContain('const beforeIds = new Set(uploadCapsules.value.map((c) => c.id));');
    expect(COMPOSER).toContain("(c) => c.kind === 'folder' && c.phase === 'failed' && !beforeIds.has(c.id)");
    expect(COMPOSER).toContain('const canCount = !props.state.draftMode || props.state.draftCreated;');
    expect(COMPOSER).toContain('if (canCount && !filePanel.state.listLoaded) {');
    expect(COMPOSER).toMatch(/if \(hasDir\) \{\s*pushToast\([^\n]+\);\s*return;\s*\}/);
  });
});

function fnBody(src: string, name: string): string {
  const re = new RegExp(`(?:async\\s+)?function\\s+${name}\\s*\\(`);
  const match = re.exec(src);
  expect(match, `${name} 函数还在`).not.toBeNull();
  const start = match!.index;
  const end = src.indexOf('\n}', start);
  expect(end, `${name} 函数有结尾`).toBeGreaterThan(start);
  return src.slice(start, end);
}

describe('Q13 上传缺陷修复接线（源码守卫）', () => {
  it('多选附件按已领取名额计数，不把同批兄弟误判超限', () => {
    const comp = scriptOf(COMPOSER);
    expect(comp).toContain('const attCount = sameSlot && !editBufferActive ? attachments.value.length : slot.attachments.length;');
    expect(comp).toMatch(/const claimed = claimAttachmentSlot\(baseList, c\.id, attCount, ATTACH_MAX_COUNT\);/);
    expect(comp).toContain('uploadCapsules.value = claimed.list;');
    expect(comp).toContain('if (!claimed.ok) {');
    expect(comp).not.toContain("x.id !== c.id && x.kind === 'attachment' && x.phase !== 'failed'");
  });

  it('OSS/会话文件夹上传都走统一可超时 XHR 封装，并设置明确超时', () => {
    const comp = scriptOf(COMPOSER);
    expect(comp).toMatch(/import \{[\s\S]*?xhrUpload,[\s\S]*?\} from '\.\/attachmentQueue';/);
    expect(comp).toMatch(/import \{[\s\S]*?UPLOAD_TIMEOUT_MS,[\s\S]*?\} from '\.\/attachmentQueue';/);
    expect(comp).not.toContain('new XMLHttpRequest()');
    const oss = fnBody(comp, 'uploadOssWithProgress');
    expect(oss).toContain('xhrUpload({');
    expect(oss).toContain("'/resource/oss/upload'");
    expect(oss).toContain('timeoutMs: UPLOAD_TIMEOUT_MS');
    const ws = fnBody(comp, 'uploadWorkspaceWithProgress');
    expect(ws).toContain('xhrUpload({');
    expect(ws).toContain('/assistant/workspace/file/upload');
    expect(ws).toContain('timeoutMs: UPLOAD_TIMEOUT_MS');
  });

  it('移除胶囊会中止在途上传，每个 await 后确认胶囊还在才登记/刷新', () => {
    const comp = scriptOf(COMPOSER);
    expect(comp).toContain('const uploadAborts = new Map<string, AbortController>();');
    const remove = fnBody(comp, 'removeCapsule');
    expect(remove).toContain('abortCapsuleUpload(c.id);');
    const run = fnBody(comp, 'runCapsule');
    expect(run).toContain('const controller = new AbortController();');
    expect(run).toContain('uploadAborts.set(c.id, controller);');
    expect(run).toContain('controller.signal');
    expect(run).toMatch(/await uploadOssWithProgress\([\s\S]*?\);[\s\S]{0,80}if \(!capsuleAlive\(c\.id\)\) \{\s*return;/);
    expect(run).toMatch(/const reg: any = await registerAssistantAttachment\([\s\S]*?const row = unwrap<AssistantAttachmentItem>\(reg\);[\s\S]{0,80}if \(!capsuleAlive\(c\.id\)\)/);
    expect(run).toMatch(/await uploadWorkspaceWithProgress\([\s\S]*?\);[\s\S]{0,80}if \(!capsuleAlive\(c\.id\)\) \{\s*return;/);
    expect(run).toMatch(/finally \{[\s\S]*?uploadAborts\.delete\(c\.id\)/);
  });

  it('草稿会话创建响应必须 okRow 为真才置 draftCreated；code:200 空 data 不得放行', () => {
    const comp = scriptOf(COMPOSER);
    expect(comp).toContain('draftConversationSucceeded');
    const ensure = fnBody(comp, 'ensureUploadThread');
    expect(ensure).toMatch(/if \(!draftConversationSucceeded\(res, tid\)\) \{[\s\S]*?throw /);
    expect(ensure).toContain('props.state.draftCreated = true;');
    expect(ensure).not.toContain('if (!okRow && res?.code && res.code !== 200)');
  });
});
