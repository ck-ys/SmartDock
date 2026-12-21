import { describe, expect, it, vi } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

// 纯函数测试不拉起共享 store（其 API 模块顶层会访问 window）；组件接线由下方源码守卫覆盖
vi.mock('./folderWorkspaceStore', () => ({
  folderWorkspace: {
    draftMode: true,
    currentFolderId: null,
    currentFolder: null,
    readonly: false,
    infoLoading: {},
    infoError: {},
    peekInfo: () => null,
    getInfo: async () => null,
    setArchived: async () => undefined
  }
}));
vi.mock('element-plus', () => ({ ElMessage: { error: vi.fn() } }));

import {
  folderBarView,
  folderBatchSummary,
  folderFailedText,
  folderFileSummary,
  folderUploadRingStyle,
  folderUploadingText
} from './ComposerFolderBar.vue';
import type { FolderUploadBatch } from './folderUploadStore';
import type { AssistantFolderInfoVo } from '@/api/smartdock/assistant/folder';

const batch = (over: Partial<FolderUploadBatch> = {}): FolderUploadBatch => ({
  status: 'uploading',
  total: 3,
  done: 2,
  failed: 0,
  skipped: 0,
  currentName: 'a.md',
  bytesTotal: 12700,
  bytesDone: 8000,
  percent: 50,
  failures: [],
  skippedList: [],
  minimized: false,
  folderId: '10',
  folderName: '周会材料',
  threadId: 't1',
  ...over
});

const info: AssistantFolderInfoVo = {
  id: '10',
  name: '周会材料',
  icon: null,
  locationLabel: '项目文件夹',
  fileCount: 4,
  totalBytes: 2048,
  updatedAt: '2026-12-20 10:00:00'
};

describe('folderBarView 三种可见态', () => {
  it('空白草稿 / 草稿选项目 / 已打开项目任务 / 普通任务隐藏', () => {
    expect(folderBarView(true, null)).toBe('blank');
    expect(folderBarView(true, '10')).toBe('draft');
    expect(folderBarView(false, '10')).toBe('task');
    expect(folderBarView(false, null)).toBe('hidden');
  });
});

describe('folderFileSummary', () => {
  it('读取中不显示数字', () => {
    expect(folderFileSummary(info, true, null)).toBe('');
    expect(folderFileSummary(null, true, null)).toBe('');
  });
  it('失败显示「读取失败」，不显示假 0', () => {
    expect(folderFileSummary(null, false, '网络错误')).toBe('读取失败');
    expect(folderFileSummary(info, false, '读取失败')).toBe('读取失败');
  });
  it('只有真实 info 才显示文件数（0 也是真实值）', () => {
    expect(folderFileSummary(info, false, null)).toBe('4 个文件');
    expect(folderFileSummary({ ...info, fileCount: 0 }, false, null)).toBe('0 个文件');
    expect(folderFileSummary(null, false, null)).toBe('');
  });
});

describe('上传批次摘要文案', () => {
  it('上传中计数', () => {
    expect(folderUploadingText(batch({ done: 2, total: 3 }))).toBe('上传中 2/3');
  });
  it('摘要：N 个文件 · 大小 · 跳过 K 个', () => {
    expect(folderBatchSummary(batch({ total: 3, bytesTotal: 12700, skipped: 0 }))).toBe(
      '3 个文件 · 12.4 KB · 跳过 0 个'
    );
    expect(folderBatchSummary(batch({ total: 0, bytesTotal: 0, skipped: 2 }))).toBe('0 个文件 · 0 B · 跳过 2 个');
  });
  it('失败提示带重试', () => {
    expect(folderFailedText(batch({ failed: 2 }))).toBe('2 个文件上传失败 · 重试');
  });
});

describe('进度环', () => {
  it('0% 满偏移、100% 零偏移，并把越界值夹到 0..100', () => {
    expect(folderUploadRingStyle(0)).toEqual({ strokeDasharray: '56.55', strokeDashoffset: '56.55' });
    expect(folderUploadRingStyle(100)).toEqual({ strokeDasharray: '56.55', strokeDashoffset: '0.00' });
    expect(folderUploadRingStyle(150).strokeDashoffset).toBe('0.00');
    expect(folderUploadRingStyle(-3).strokeDashoffset).toBe('56.55');
  });
});

describe('ComposerFolderBar.vue 接线守卫', () => {
  const src = readFileSync(resolve(__dirname, 'ComposerFolderBar.vue'), 'utf8');

  it('三种态分别绑定 project icon / 项目名 / 文件摘要', () => {
    expect(src).toContain('<ProjectIcon :icon="null" :size="16"');
    expect(src).toContain('<ProjectIcon :icon="folderIcon" :size="16"');
    expect(src).toContain('· {{ fileSummary }}');
    expect(src).toContain('· {{ batchSummaryText }}');
    expect(src).toContain('max-width: 240px;');
  });

  it('触发按钮可访问性：aria-haspopup / aria-expanded / aria-label 含当前项目名', () => {
    expect(src).toContain('aria-haspopup="menu"');
    expect(src).toContain(':aria-expanded="props.pickerOpen"');
    expect(src).toContain('aria-label="选择项目"');
    expect(src).toContain(':aria-label="`选择项目（当前：${folderName}）`"');
    expect(src).toContain('选择项目');
  });

  it('草稿态无「查看文件」；任务态静态无触发按钮、点击项目名不弹菜单', () => {
    const draftBlock = src.slice(src.indexOf("v-else-if=\"view === 'draft'\""), src.indexOf('<template v-else>'));
    expect(draftBlock).not.toContain('查看文件');
    const taskBlock = src.slice(src.indexOf('<template v-else>'), src.indexOf('<script lang="ts">'));
    expect(taskBlock).toContain('查看文件');
    expect(taskBlock).toContain("@click=\"emit('view-files')\"");
    expect(taskBlock).toContain('cfb-static');
    expect(taskBlock).not.toContain('cfb-trigger');
    expect(taskBlock).not.toContain('aria-haspopup');
  });

  it('普通任务整行不渲染；上传中 / 失败 / 归档恢复接线', () => {
    expect(src).toContain("v-if=\"view !== 'hidden'\"");
    expect(src).toContain("batch.value?.status === 'uploading' || batch.value?.status === 'queued'");
    expect(src).toContain("batch.value?.status === 'failed'");
    expect(src).toContain('folderUploadStore.retryFailed(folderUploadKey(folderId.value))');
    expect(src).toContain('项目已归档（只读回放）');
    expect(src).toContain('恢复项目');
    expect(src).toContain('await folderWorkspace.setArchived(folderId.value, false)');
    expect(src).toContain('ElMessage.error(errText(e))');
  });

  it('文件数读共享缓存：loading / error 分别接线，不写死 0', () => {
    expect(src).toContain('folderWorkspace.peekInfo(folderId.value)');
    expect(src).toContain('folderWorkspace.infoLoading[folderId.value]');
    expect(src).toContain('folderWorkspace.infoError[folderId.value]');
    expect(src).toContain('void folderWorkspace.getInfo(id)');
    expect(src).toContain('{ force: true }');
    expect(src).not.toContain('Number(folderId');
  });

  it('上传批次完成 / 失败后强制刷新项目文件数', () => {
    expect(src).toContain("prev === 'uploading' || prev === 'queued'");
    expect(src).toContain("status === 'done' || status === 'failed'");
  });

  it('SVG 进度环用 :style CSS 对象且不写死颜色', () => {
    expect(src).toContain(':style="ringStyle"');
    expect(src).toContain('stroke: var(--dcs-color-primary);');
    expect(src).toMatch(/\.cfb-ring-fg \{[\s\S]{0,120}stroke: var\(--dcs-color-primary\);/);
  });
});

describe('Composer.vue 项目工作区接线守卫', () => {
  // 行尾先统一成 LF：这个文件在 Windows 工作区是 CRLF（git 检出时转的），下面按「行首的 }」找函数结尾要认 LF
  const composer = readFileSync(resolve(__dirname, 'Composer.vue'), 'utf8').replace(/\r\n/g, '\n');

  /** 把一段代码「压平」：去掉注释、空白压成一个空格。之后的断言只认「相邻」——两句话之间插不进别的语句 */
  function flatten(code: string): string {
    return code.replace(/\/\*[\s\S]*?\*\//g, ' ').replace(/\/\/[^\n]*/g, ' ').replace(/\s+/g, ' ').trim();
  }
  /** 取某个顶层函数的全文（从 `function name(` 到行首的 `}`；函数体里的 `}` 都有缩进，不会误配），压平后返回 */
  function flatFn(name: string): string {
    const start = composer.indexOf(`function ${name}(`);
    expect(start, `Composer.vue 里找不到 function ${name}(`).toBeGreaterThan(-1);
    const end = composer.indexOf('\n}\n', start);
    expect(end, `${name} 的函数体没有正常结束`).toBeGreaterThan(start);
    return flatten(composer.slice(start, end + 2));
  }
  /** 取一行里第一个草稿暂存调用的顶层实参：按括号深度切，嵌套括号 / 字符串里的逗号不算分隔 */
  function draftCallArgs(line: string): string[] {
    const open = line.search(/\b(?:setCarry|takeCarry|setKept|takeKept|peekKept)\(/);
    expect(open, `这一行没有草稿暂存调用：${line.trim()}`).toBeGreaterThan(-1);
    const args: string[] = [];
    let cur = '';
    let depth = 0;
    let quote = '';
    for (let i = line.indexOf('(', open) + 1; i < line.length; i++) {
      const ch = line[i];
      if (quote) {
        cur += ch;
        if (ch === quote) quote = '';
        continue;
      }
      if (ch === '"' || ch === "'" || ch === '`') {
        quote = ch;
        cur += ch;
      } else if (ch === '(' || ch === '[' || ch === '{') {
        depth++;
        cur += ch;
      } else if (ch === ')' || ch === ']' || ch === '}') {
        if (ch === ')' && depth === 0) {
          args.push(cur.trim());
          return args;
        }
        depth--;
        cur += ch;
      } else if (ch === ',' && depth === 0) {
        args.push(cur.trim());
        cur = '';
      } else {
        cur += ch;
      }
    }
    throw new Error(`括号没有配平：${line.trim()}`);
  }

  it('只有 agentWorkspace 才显示顶行与菜单，普通任务不渲染顶行', () => {
    expect(composer).toContain(
      'props.agentWorkspace && (folderWorkspace.draftMode || folderWorkspace.currentFolderId !== null)'
    );
    expect(composer).toContain('<ComposerFolderBar');
    expect(composer).toContain('v-if="showFolderBar"');
    expect(composer).toContain('<FolderPickerMenu');
    expect(composer).toContain('v-if="agentWorkspace"');
    expect(composer).toContain('@view-files="emit(\'view-files\')"');
  });

  it('两层输入卡：外层灰底圆角卡 + 内层白卡，390 顶行换行由子组件负责', () => {
    expect(composer).toContain('<div class="folder-card" :class="{ \'has-folder-bar\': showFolderBar }">');
    expect(composer).toContain('background: var(--el-fill-color);');
    expect(composer).not.toContain('background: var(--dcs-bg-fill-light);');
    expect(composer).toContain('border-radius: var(--dcs-radius-squircle);');
    expect(composer).toMatch(/\.folder-card\.has-folder-bar \.box \{[\s\S]{0,80}max-width: 100%;/);
    expect(composer).toMatch(/\.folder-card \{\s+display: contents;\s+\}/);
  });

  it('选中项目后菜单关闭：焦点交还顶行现在的选择按钮（打开时记下的按钮元素随顶行换样子已经不在页面上）', () => {
    expect(composer).toMatch(/<ComposerFolderBar\s+v-if="showFolderBar"\s+ref="folderBarRef"/);
    expect(composer).toContain('const folderBarRef = ref<{ currentTrigger?: HTMLButtonElement | null } | null>(null);');
    const fn = composer.slice(composer.indexOf('function focusFolderTrigger()'), composer.indexOf('function focusFolderTrigger()') + 600);
    expect(fn).toContain('folderBarRef.value?.currentTrigger');
    expect(fn).toContain('document.contains(el)');
    expect(fn).toContain('taRef.value?.focus()');
    const pick = composer.slice(composer.indexOf('function onPickerPick('), composer.indexOf('function onPickerUpload('));
    expect(pick.indexOf('closeFolderPicker();')).toBeGreaterThan(-1);
    expect(pick.indexOf('nextTick(focusFolderTrigger)')).toBeGreaterThan(pick.indexOf('closeFolderPicker();'));
    // 顶栏把「现在的按钮」交出去：两段模板（空白 / 已选项目）的按钮用同一个 ref
    const bar = readFileSync(resolve(__dirname, 'ComposerFolderBar.vue'), 'utf8');
    expect(bar.match(/ref="triggerRef"/g)).toHaveLength(2);
    expect(bar).toContain('defineExpose({ currentTrigger });');
  });

  it('恢复保留的草稿：输入区已有新内容时合并，不拿旧的盖掉新的', () => {
    const fn = composer.slice(composer.indexOf('function restoreKeptDraft()'), composer.indexOf('function discardKeptDraft()'));
    expect(fn).toContain('if (!hasUnsavedDraft(current)) {');
    expect(fn).toContain('const merged = mergeKeptDraft(snap, current);');
    expect(fn).toContain('draft.value = merged.text;');
    expect(fn).toContain('uploadCapsules.value = [...keptCaps, ...curCaps];');
    // 正在传的现有胶囊不打断：只重传保留里没传完的
    expect(fn).toContain('for (const c of keptCaps) {');
    expect(composer).toMatch(/^\s+mergeKeptDraft,\r?$/m); // imported from './draftGuard'
  });

  it('菜单打开：加载列表 + 根节点打标让空态欢迎文字让位', () => {
    expect(composer).toContain(':data-folder-menu-open="agentWorkspace && folderPickerOpen ? \'\' : undefined"');
    expect(composer).toContain(':global(.main.ag-empty:has(.dcs-comp[data-folder-menu-open]) > .ag-dcol:has(.ag-h1))');
    expect(composer).toContain('if (!folderWorkspace.loaded && !folderWorkspace.loading) {');
    expect(composer).toContain('void folderWorkspace.load();');
    expect(composer).toContain('void folderWorkspace.load(true);');
  });

  it('草稿保护：挂载注册 / 卸载注销；三选一区分保留 / 丢弃 / 取消', () => {
    expect(composer).toContain('folderWorkspace.registerDraftGuard(handleDraftGuard)');
    expect(composer).toContain('unregisterDraftGuard();');
    expect(composer).toContain('function handleDraftGuard(_kind: DraftChangeKind): Promise<boolean>');
    expect(composer).toContain('hasUnsavedDraft({ text: draft.value, attachments: attachments.value, capsules: uploadCapsules.value })');
    expect(composer).toContain("confirmButtonText: '保留草稿'");
    expect(composer).toContain("cancelButtonText: '丢弃'");
    expect(composer).toContain('distinguishCancelAndClose: true');
    expect(composer).toMatch(/setKept\(snapshotCurrentDraft\(\), identity\.value\);[\s\S]{0,80}clearInputDraft\(\);[\s\S]{0,80}return true;/);
    expect(composer).toMatch(/action === 'cancel'[\s\S]{0,120}clearInputDraft\(\);[\s\S]{0,60}return true;/);
    expect(composer).toMatch(/catch \(action\)[\s\S]{0,220}return false;/);
  });

  it('保留草稿提示行：draftMode 且有 keptDraft 时出现，恢复 / 丢弃走纯模块', () => {
    expect(composer).toContain('有未发送的内容已保留 · ');
    expect(composer).toContain('@click="restoreKeptDraft">恢复</button>');
    expect(composer).toContain('@click="discardKeptDraft">丢弃</button>');
    expect(composer).toContain('const snap = takeKept(identity.value);');
    expect(composer).toMatch(/takeKept\(identity\.value\);\s+keptTick\.value \+= 1;/);
    expect(composer).toContain('!folderWorkspace.draftFolderId');
    expect(composer).toContain('peekKept(identity.value) !== null');
    // 全屏 / 会话页形态：提示行跟输入卡同一条列（.draft-hint 基线不带列宽，会贴到整块输入区最左边）
    expect(composer).toMatch(/\.kept-hint \{\s+max-width: var\(--dcs-col-max, 900px\);\s+margin-left: auto;\s+margin-right: auto;\s+\}/);
  });

  it('草稿暂存的每个调用都带着当前登录身份（漏一处 = 换账号后下一个账号看得到上一个账号的草稿，2026-12-20 真机查出）', () => {
    // 只看 script 部分，import 列表里的同名函数不算
    const script = composer.slice(composer.indexOf('<script'), composer.indexOf('</script>'));
    const importEnd = script.indexOf("} from './draftGuard';");
    expect(importEnd, 'Composer.vue 没有从 ./draftGuard 引入这些函数').toBeGreaterThan(-1);
    const isCall = /\b(?:setCarry|takeCarry|setKept|takeKept|peekKept)\(/;
    // 一行一个调用；行尾注释先去掉，免得注释里提到函数名被当成调用
    const callLines = script
      .slice(importEnd)
      .split(/\r?\n/)
      .filter((line) => isCall.test(line))
      .map((line) => line.replace(/\/\/.*$/, ''));
    expect(callLines.length, 'Composer.vue 里草稿暂存的调用数').toBe(6);
    // 归属人实参必须「恰好」是 identity.value。只查「这一行里出现过 identity.value」不够：
    // 写成 identity.value ? {} : {} 也能混过去（2026-12-20 测试有效性审查席用变异证明过这一类）
    for (const line of callLines) {
      const args = draftCallArgs(line);
      expect(args[args.length - 1], `归属人实参不是 identity.value：${line.trim()}`).toBe('identity.value');
    }
    // 身份来自登录用户（租户 + 用户号）。整个 computed 只许有两句：读一下 scopeTick、返回 identityFromUser(userStore)——
    // 不许有条件分支：`if (false) return identityFromUser(userStore)` 这种「文字还在、永远走不到」的写法，
    // 会让所有账号的归属人都变成空、跨账号隔离失效，而只查字符串的守卫照样全绿（同上审查席变异 m6 实测存活）
    const identitySrc = /const identity = computed\(\(\) => \{[\s\S]*?\n\}\);/.exec(composer);
    if (!identitySrc) throw new Error('Composer.vue 里找不到 identity 这个 computed');
    expect(flatten(identitySrc[0])).toBe('const identity = computed(() => { scopeTick.value; return identityFromUser(userStore); });');
  });

  it('选项目无已上传附件：直接 setDraftFolder 保留文字与待发附件；已有上传好的附件先确认再暂存文字新建', () => {
    expect(composer).toContain('folderWorkspace.setDraftFolder(target);');
    expect(composer).toContain("'草稿里已有上传好的附件。换到项目后，这些附件需要重新添加。'");
    expect(composer).toContain("confirmButtonText: '换项目并清空附件'");
    expect(composer).toContain("cancelButtonText: '取消'");
    expect(composer).toContain('setCarry({ text: draft.value, attachments: [], capsules: [] }, identity.value);');
    expect(composer).toContain("emit('new-session', { folderId: target });");
    expect(composer).toContain('props.state.draftCreated');
    expect(composer).toContain('attachments.value.length > 0');
    expect(composer).toContain("c.phase === 'ready'");
    expect(composer).toContain('if (folderWorkspace.draftFolderId !== carryTarget)');
    expect(composer).toContain('applyDraftSnapshot(snap);');
  });

  it('菜单底部上传动作转成 folder-upload(null)，并抑制伴随的 pick(null)', () => {
    expect(composer).toContain('function onPickerUpload(): void');
    expect(composer).toContain('skipNextPickerPick = true;');
    expect(composer).toContain("emit('folder-upload', null);");
    expect(composer).toContain('if (skipNextPickerPick) {');
  });

  it('folderId 只在草稿选了项目时带给建草稿 / 文件夹上传 / 发送时存文件夹', () => {
    expect(composer).toContain('function draftFolderIdForUpload(): string | null');
    expect(composer).toContain('if (!props.agentWorkspace || !folderWorkspace.draftMode)');
    expect(composer).toContain('return folderWorkspace.draftFolderId;');
    expect(composer).toMatch(/draftFolderId[\s\S]{0,80}\? await createDraftConversation\(tid, draftFolderId\)[\s\S]{0,40}: await createDraftConversation\(tid\)/);
    expect(composer).toContain("fd.append('folderId', String(folderId));");
    expect(composer).toMatch(/uploadWorkspaceWithProgress\([\s\S]{0,260}controller\.signal,\s*draftFolderId/);
    expect(composer).toContain('uploadWorkspaceFile(tid, c.file as File, draftFolderId)');
  });

  it('隐藏目录 input 与 + 菜单文件夹入口在项目工作区走 folder-upload，旧壳保持原路径；多文件 input 保留', () => {
    expect(composer).toContain('@change="onWsFilesChange"');
    expect(composer).toContain('@change="onWsDirChange"');
    expect(composer).toContain('function onWsDirChange(e: Event)');
    // 压平以后整段逐字比：工作台分支一进花括号就得是 emit，中间插不进 return。
    // （2026-12-20 测试有效性审查席变异 m18：在 if 后插一行 return;，按「相隔多少字符」写的窗口正则照样匹配，
    //   点「选择文件夹（新建项目）」却什么都不弹）
    expect(flatFn('onWsDirChange')).toBe(
      "function onWsDirChange(e: Event) { const input = e.target as HTMLInputElement; const files = Array.from(input.files ?? []); input.value = ''; if (props.agentWorkspace) { emit('folder-upload', null); return; } if (files.length === 0) { return; } void uploadWorkspaceBatch(files); }"
    );
    expect(flatFn('pickWorkspaceFolder')).toBe(
      "function pickWorkspaceFolder() { if (props.agentWorkspace) { emit('folder-upload', null); return; } wsDirInputRef.value?.click(); }"
    );
    expect(composer).toContain('void uploadWorkspaceBatch(files);');
  });

  it('+ 菜单「选择文件夹」与拖拽提示在工作台里说实话：弹的是「上传文件夹并新建项目」，不能还写「每会话最多 50 MB」（2026-12-20 审查席 B P2-1 / P2-2）', () => {
    const start = composer.indexOf("id: 'ws-dir'");
    expect(start, 'Composer.vue 里没有 ws-dir 这一行').toBeGreaterThan(-1);
    const row = composer.slice(start, composer.indexOf('run: () => pickWorkspaceFolder()', start));
    // 说明只有一行：工作台这句要短到 1440 下不被省略号截尾（2026-12-20 真机量过：多一句「会创建项目并新开任务」就截掉尾巴）
    expect(row).toContain("label: props.agentWorkspace ? '选择文件夹（新建项目）' : '选择文件夹',");
    expect(row).toMatch(
      /sub: props\.agentWorkspace \? '只传副本，每个项目最多 50 MB' : '只上传副本（隐藏\/超 3 层\/同名跳过），每会话最多 50 MB',/
    );
    // 拖拽文件夹的提示跟着改；旧壳那句原样保留
    expect(composer).toMatch(
      /function folderDropHint\(\): string \{\s*return props\.agentWorkspace\s*\?\s*'拖入的文件夹请用「\+ → 上传到会话文件夹 → 选择文件夹」上传副本（会新建项目）'\s*:\s*'拖入的文件夹请用「\+ → 上传到会话文件夹 → 选择文件夹」上传副本';\s*\}/
    );
    expect(composer).toMatch(/if \(hasDir\) \{\s*pushToast\(folderDropHint\(\), 'info'\);\s*return;\s*\}/);
    // 拖拽处理里「拖入文件夹 → 提示并停」必须排在「把文件放进附件队列」之前，而且它前面不许多出别的 return
    const drop = flatFn('onDrop');
    const guardAt = drop.indexOf("if (hasDir) { pushToast(folderDropHint(), 'info'); return; }");
    const enqueueAt = drop.indexOf('if (files.length) { enqueueCapsules(');
    expect(guardAt, 'onDrop 里没有「拖入文件夹 → 提示并停」这段').toBeGreaterThan(-1);
    expect(enqueueAt, 'onDrop 里「拖入文件夹」的判断没有排在「文件入队」之前').toBeGreaterThan(guardAt);
    // 判断之前只有两句：清拖拽高亮、读拖入项并算 hasDir（算 hasDir 的回调里那两个 return 不算）
    expect(drop.slice(0, guardAt).split('return').length - 1, 'onDrop 在「拖入文件夹」判断之前多出了 return').toBe(2);
  });

  it('Esc / hasOpenPop 接上项目菜单', () => {
    expect(composer).toMatch(/function hasOpenPop\(\): boolean \{[\s\S]{0,80}folderPickerOpen\.value \|\|/);
    expect(composer).toMatch(/function escClosePop\(\): boolean \{[\s\S]{0,160}if \(folderPickerOpen\.value\)[\s\S]{0,200}closeFolderPicker\(\);[\s\S]{0,160}folderPickerAnchor\.value\?\.focus\?\.\(\)/);
  });

  it('Composer 的 fwdProps 不塞 folderId（唯一来源在 useAssistant）', () => {
    const start = composer.indexOf('function fwdProps()');
    const end = composer.indexOf('function onInput(', start);
    expect(start).toBeGreaterThan(-1);
    expect(composer.slice(start, end)).not.toContain('folderId');
  });
});

describe('两层输入卡：外层灰卡在工作台色板里必须看得见（2026-12-20 真机量出来与页面底色差 0 级）', () => {
  const styles = resolve(__dirname, '../../assets/styles');
  const palettes = readFileSync(resolve(styles, 'theme-palettes.scss'), 'utf8');
  const tokens = readFileSync(resolve(styles, 'dcs-tokens.scss'), 'utf8');

  /** 取某个扁平变量块里的 `--x: value;` 表 */
  function blockVars(src: string, open: string): Record<string, string> {
    const start = src.indexOf(open);
    expect(start, `找不到变量块 ${open}`).toBeGreaterThan(-1);
    const end = src.indexOf('}', start);
    const vars: Record<string, string> = {};
    for (const m of src.slice(start + open.length, end).matchAll(/(--[\w-]+)\s*:\s*([^;]+);/g)) {
      vars[m[1]] = m[2].trim();
    }
    return vars;
  }
  /** 沿 var() 链解析到具体颜色值 */
  function resolveVar(name: string, tables: Record<string, string>[]): string {
    let v = tables.map((t) => t[name]).find((x) => !!x);
    for (let i = 0; i < 6 && v; i += 1) {
      const m = /^var\((--[\w-]+)\)$/.exec(v);
      if (!m) break;
      v = tables.map((t) => t[m[1]]).find((x) => !!x) ?? '';
    }
    return v ?? '';
  }
  function hexRgb(v: string): number[] | null {
    const m = /^#([0-9a-f]{6})$/i.exec(v.trim());
    return m ? [0, 2, 4].map((i) => Number.parseInt(m[1].slice(i, i + 2), 16)) : null;
  }
  const rootTokens = blockVars(tokens, ':root {');
  const light = (): Record<string, string>[] => [blockVars(palettes, "html[data-palette='zcode'] {"), rootTokens];
  const dark = (): Record<string, string>[] => [blockVars(palettes, "html[data-palette='zcode'].dark {"), rootTokens];

  it.each([
    ['亮色', light],
    ['深色', dark]
  ])('%s：外层卡底色与输入区页面底色至少差 6 级（全屏 + 全局两条同名规则逐条查）', (_label, tables) => {
    const composer = readFileSync(resolve(__dirname, 'Composer.vue'), 'utf8');
    // 全屏嵌套块与全局各写了一条同名规则，两条都会生效：逐条解析，只查第一条会让第二条悄悄换成页面底色
    const rules = [
      ...composer.matchAll(/\.folder-card\.has-folder-bar \{[^}]*?background:\s*var\((--[\w-]+)\);/g)
    ];
    expect(rules.length, '外层卡应有全屏 + 全局两条规则').toBe(2);
    const names = rules.map((m) => m[1]);
    expect(new Set(names).size, `两条规则要用同一个令牌：${names.join(' / ')}`).toBe(1);
    const page = hexRgb(resolveVar('--color-background', tables()));
    expect(page, '页面底色 --color-background 解析不出 #rrggbb').not.toBeNull();
    for (const name of names) {
      const card = hexRgb(resolveVar(name, tables()));
      expect(card, `外层卡底色 ${name} 解析不出 #rrggbb`).not.toBeNull();
      const delta = Math.max(...card!.map((c, i) => Math.abs(c - page![i])));
      expect(delta, `${name}=${card} 页面=${page}`).toBeGreaterThanOrEqual(6);
    }
  });

  it('反例自检：原来用的 --dcs-bg-fill-light 就是页面底色（差 0 级），这条守卫对它必须变红', () => {
    for (const tables of [light, dark]) {
      const fill = hexRgb(resolveVar('--dcs-bg-fill-light', tables()));
      const page = hexRgb(resolveVar('--color-background', tables()));
      expect(fill, '色板里应能把 --dcs-bg-fill-light 解析成颜色').not.toBeNull();
      expect(fill).toEqual(page);
    }
  });
});
