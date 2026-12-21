import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  folderConfirmAllowed,
  folderDialogActions,
  folderDialogSummary,
  folderDialogTitle,
  folderDuplicateHint,
  folderMinimizedText,
  folderNameLength,
  folderSettledSummary,
  folderTruncatedHint,
  folderUploadPercent,
  truncateFolderName,
  validateFolderName,
  type FolderDialogPlan
} from './FolderUploadDialog.vue';

const plan = (over: Partial<FolderDialogPlan> = {}): FolderDialogPlan => ({
  accepted: [
    { relPath: '周会/a.md', size: 100 },
    { relPath: '周会/b.md', size: 200 },
    { relPath: '周会/c.md', size: 300 }
  ],
  rejected: [],
  totalBytes: 12700,
  ...over
});

describe('标题与名称校验', () => {
  it('新建 / 追加标题', () => {
    expect(folderDialogTitle('create', '本地目录')).toBe('上传文件夹并新建项目');
    expect(folderDialogTitle('append', '周会材料')).toBe('上传文件夹到「周会材料」');
    expect(folderDialogTitle('append', '')).toBe('上传文件夹到「项目」');
  });

  it('1-60 字有效，空 / 超长拒绝并给对应提示', () => {
    expect(validateFolderName('周会材料')).toEqual({ ok: true, value: '周会材料', message: '' });
    expect(validateFolderName('  a  ')).toEqual({ ok: true, value: 'a', message: '' });
    expect(validateFolderName('a'.repeat(60)).ok).toBe(true);
    expect(validateFolderName('   ')).toMatchObject({ ok: false, message: '请输入项目名称' });
    expect(validateFolderName('a'.repeat(61))).toMatchObject({ ok: false, message: '最多 60 个字' });
  });

  it('本地文件夹名超过 60 个字：默认名被截过要提示；没截过或用户改过名就不提', () => {
    const cut = 'a'.repeat(60);
    expect(folderTruncatedHint(true, cut, cut)).toBe('文件夹名字超过 60 个字，默认名只取了前 60 个，可以改');
    expect(folderTruncatedHint(false, cut, cut)).toBe('');
    expect(folderTruncatedHint(true, cut + '项目', cut)).toBe('');
    expect(folderTruncatedHint(true, '', cut)).toBe('');
  });
});

describe('摘要与提醒文案', () => {
  it('预检摘要：数量 · 总大小 · 配额上限 50 MB（剩余 X）', () => {
    expect(folderDialogSummary(plan(), 0)).toBe('将上传 3 个文件 · 12.4 KB · 配额上限 50 MB（剩余 50.0 MB）');
    expect(folderDialogSummary(plan(), 512 * 1024)).toBe(
      '将上传 3 个文件 · 12.4 KB · 配额上限 50 MB（剩余 49.5 MB）'
    );
    expect(folderDialogSummary(null, 0)).toBe('将上传 0 个文件 · 0 B · 配额上限 50 MB（剩余 50.0 MB）');
  });

  it('重名提醒逐字对齐契约', () => {
    expect(folderDuplicateHint('周会材料')).toBe(
      '已有同名项目「周会材料」：建议改个名（如「周会材料-2」），否则左栏会出现两个同名项目，无法区分。'
    );
  });

  it('结束摘要：成功 N / 失败 M / 跳过 K；batch 缺失时跳过数回落到 plan.rejected', () => {
    expect(folderSettledSummary({ done: 2, failed: 1, skipped: 3 }, plan())).toBe('成功 2 / 失败 1 / 跳过 3');
    expect(
      folderSettledSummary(null, plan({ rejected: [{ relPath: 'x', reason: '隐藏文件' }] }))
    ).toBe('成功 0 / 失败 0 / 跳过 1');
  });

  it('进度百分比夹到 0..100 并取整；最小化卡片文案', () => {
    expect(folderUploadPercent({ percent: 50.4 })).toBe(50);
    expect(folderUploadPercent({ percent: 120 })).toBe(100);
    expect(folderUploadPercent({ percent: -3 })).toBe(0);
    expect(folderUploadPercent(null)).toBe(0);
    expect(folderMinimizedText({ done: 2, total: 3 })).toBe('上传中 2/3');
    expect(folderMinimizedText(null)).toBe('上传中 0/0');
  });
});

describe('phase → 按钮映射', () => {
  it('确认（新建有效）：取消 + 创建并开始上传', () => {
    expect(
      folderDialogActions({ mode: 'create', phase: 'confirm', hasAccepted: true, hasFailures: false, nameValid: true })
    ).toEqual({
      primaryLabel: '创建并开始上传',
      secondaryLabel: '取消',
      showClose: true,
      escClosable: true,
      primaryDisabled: false,
      empty: false
    });
  });

  it('确认（新建名称无效）：主按钮禁用；追加时文案为「开始上传」且不依赖名称', () => {
    expect(
      folderDialogActions({ mode: 'create', phase: 'confirm', hasAccepted: true, hasFailures: false, nameValid: false })
        .primaryDisabled
    ).toBe(true);
    const append = folderDialogActions({
      mode: 'append',
      phase: 'confirm',
      hasAccepted: true,
      hasFailures: false,
      nameValid: false
    });
    expect(append.primaryLabel).toBe('开始上传');
    expect(append.primaryDisabled).toBe(false);
  });

  it('确认（空 / 全跳过）：底部只有「知道了」，无主按钮；右上角关闭沿用确认态（未开始可关，见计划 F4）', () => {
    expect(
      folderDialogActions({ mode: 'create', phase: 'confirm', hasAccepted: false, hasFailures: false, nameValid: true })
    ).toMatchObject({ primaryLabel: '', secondaryLabel: '知道了', empty: true, escClosable: true, showClose: true });
  });

  it('创建中不可关闭、不可 Esc、按钮 loading 禁用', () => {
    expect(
      folderDialogActions({ mode: 'create', phase: 'creating', hasAccepted: true, hasFailures: false, nameValid: true })
    ).toMatchObject({ showClose: false, escClosable: false, primaryDisabled: true });
  });

  it('上传中：最小化、可点右上角（走最小化），Esc 不可关', () => {
    expect(
      folderDialogActions({ mode: 'create', phase: 'uploading', hasAccepted: true, hasFailures: true, nameValid: true })
    ).toMatchObject({ secondaryLabel: '最小化', showClose: true, escClosable: false, primaryLabel: '' });
  });

  it('已结束：有失败 → 重试失败项 + 关闭；全成功 → 完成', () => {
    expect(
      folderDialogActions({ mode: 'create', phase: 'settled', hasAccepted: true, hasFailures: true, nameValid: true })
    ).toMatchObject({ primaryLabel: '关闭', secondaryLabel: '重试失败项', escClosable: true, showClose: true });
    expect(
      folderDialogActions({ mode: 'create', phase: 'settled', hasAccepted: true, hasFailures: false, nameValid: true })
    ).toMatchObject({ primaryLabel: '完成', secondaryLabel: '', escClosable: true });
  });
});

describe('确认态放行判断 folderConfirmAllowed（主按钮禁用与点击拦截同源）', () => {
  it('追加 + 有可传文件 + 名字空（冷启动没填过）= 允许', () => {
    expect(folderConfirmAllowed({ mode: 'append', hasAccepted: true, nameValid: false })).toBe(true);
    expect(folderConfirmAllowed({ mode: 'append', hasAccepted: true, nameValid: true })).toBe(true);
  });

  it('新建：名字合法才允许，不合法拦住', () => {
    expect(folderConfirmAllowed({ mode: 'create', hasAccepted: true, nameValid: true })).toBe(true);
    expect(folderConfirmAllowed({ mode: 'create', hasAccepted: true, nameValid: false })).toBe(false);
  });

  it('没有可传文件（空目录 / 全跳过）：新建、追加都不允许', () => {
    expect(folderConfirmAllowed({ mode: 'create', hasAccepted: false, nameValid: true })).toBe(false);
    expect(folderConfirmAllowed({ mode: 'append', hasAccepted: false, nameValid: true })).toBe(false);
  });
});

describe('FolderUploadDialog.vue 接线守卫', () => {
  const src = readFileSync(resolve(__dirname, 'FolderUploadDialog.vue'), 'utf8');

  it('主按钮禁用与 onConfirm 拦截都走 folderConfirmAllowed，旧的各写一遍判断不许回来', () => {
    expect(src.split('primaryDisabled: !folderConfirmAllowed({ mode: input.mode, hasAccepted: true, nameValid: input.nameValid }),').length - 1).toBe(1);
    const fn = src.slice(src.indexOf('function onConfirm(): void {'), src.indexOf('function onTopClose(): void {'));
    expect(fn).toContain(
      'if (!folderConfirmAllowed({ mode: props.mode, hasAccepted: planHasAccepted.value, nameValid: nameValidation.value.ok })) {'
    );
    expect(fn).not.toContain("props.mode === 'create' && !nameValidation.value.ok");
    expect(src).not.toContain('primaryDisabled: input.mode === \'create\' && !input.nameValid');
  });

  it('契约 props / emits 名称逐字存在', () => {
    for (const prop of [
      'visible: boolean',
      "mode: FolderDialogMode",
      'phase: FolderDialogPhase',
      'plan: UploadPlanWithFile | null',
      'defaultName: string',
      'nameTruncated?: boolean',
      'targetName?: string',
      'usedBytes?: number',
      'existingNames?: string[]',
      'minimized?: boolean'
    ]) {
      expect(src).toContain(prop);
    }
    for (const em of ["'update:visible'", 'confirm', 'minimize', 'restore', "'retry-failed'", 'cancel']) {
      expect(src).toContain(em);
    }
  });

  it('Teleport 到 body + dialog 可访问性 + 焦点陷阱 + Esc 仅确认 / 结束可关', () => {
    expect(src).toContain('<Teleport to="body">');
    expect(src).toContain('role="dialog"');
    expect(src).toContain('aria-modal="true"');
    expect(src).toContain('@keydown="onDialogKeydown"');
    expect(src).toMatch(/function onDialogKeydown[\s\S]{0,900}list\[0\]/);
    expect(src).toMatch(/function onWindowKey[\s\S]{0,300}actions\.value\.escClosable/);
    expect(src).toContain("emit('update:visible', false)");
  });

  it('确认态：名称输入仅新建、aria-label、实时校验、摘要、折叠跳过原因、说明与重名提醒', () => {
    expect(src).toMatch(/v-if="mode === 'create'" class="fud-field"/);
    expect(src).toContain('aria-label="项目名称"');
    expect(src).toContain('{{ nameError }}');
    expect(src).toContain('{{ summaryText }}');
    expect(src).toMatch(/<details v-if="rejectedRows\.length > 0"[\s\S]{0,160}跳过 \{\{ rejectedRows\.length \}\} 个/);
    expect(src).toContain('只传副本，原目录不变；子目录会拍平；同名文件会变新版本（v2）');
    expect(src).toContain('{{ duplicateHint }}');
    expect(src).toContain("emit('confirm', props.mode === 'create' ? nameValidation.value.value : '')");
    // 默认名被截过：输入框下面给一行说明（不是报错色）
    expect(src).toMatch(/<span v-if="nameError" class="fud-hint err" role="alert">\{\{ nameError \}\}<\/span>\s*<span v-else-if="truncatedHint" class="fud-hint">\{\{ truncatedHint \}\}<\/span>/);
    expect(src).toContain('folderTruncatedHint(props.nameTruncated === true && planHasAccepted.value, nameDraft.value, props.defaultName)');
  });

  it('手机上右上角关闭的热区也 ≥44px（负外边距抵掉，不撑高标题行）', () => {
    expect(src).toMatch(/@media \(max-width: 640px\) \{[\s\S]{0,900}\.fud-x \{\s+width: 44px;\s+height: 44px;\s+margin: -8px -8px 0 0;/);
  });

  it('工作台：选完目录时记下「默认名被截过」并传给弹框；关弹框复位', () => {
    const ws = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8');
    expect(ws).toContain('const defaultName = truncateFolderName(dirName);');
    expect(ws).toContain("upload.nameTruncated = mode === 'create' && folderNameLength(dirName) > FOLDER_NAME_MAX;");
    expect(ws).toContain(':name-truncated="upload.nameTruncated"');
    expect(ws).toMatch(/function closeUploadDialog\(\) \{[\s\S]{0,260}upload\.nameTruncated = false;/);
  });

  it('工作台：空文件夹（change 但 0 个文件）打开弹框说明，不静默；取消选择走 cancel 事件不进这里', () => {
    const ws = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8');
    const fn = ws.slice(ws.indexOf('async function onFolderDirChange('), ws.indexOf('function openEmptyUploadDialog('));
    const zero = /if \(files\.length === 0\) \{([\s\S]*?)\n  \}/.exec(fn);
    expect(zero, '找不到 files.length === 0 分支').toBeTruthy();
    expect(zero![1]).toContain('openEmptyUploadDialog(targetId);');
    expect(zero![1]).not.toMatch(/return;\s*\/\/\s*取消选择：静默/);
    const empty = ws.slice(ws.indexOf('function openEmptyUploadDialog('), ws.indexOf('function closeUploadDialog('));
    expect(empty).toContain('upload.plan = null;');
    expect(empty).toContain('upload.visible = true;');
    expect(empty).not.toMatch(/createFolderTask|startUpload/);
    // 目录输入框没有 cancel 处理 = 取消保持静默
    expect(ws).toMatch(/<input ref="folderDirInputRef" type="file" hidden webkitdirectory multiple :accept="folderAccept" @change="onFolderDirChange" \/>/);
  });

  it('工作台：关掉上传弹框后焦点掉在页面上时接回输入框（触屏不抢）', () => {
    const ws = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8');
    const fn = ws.slice(ws.indexOf('function closeUploadDialog()'), ws.indexOf('function onUploadVisible('));
    expect(fn).toContain('document.activeElement !== document.body');
    expect(fn).toContain("window.matchMedia('(hover: none)').matches");
    expect(fn).toContain('composerRef.value?.focus?.();');
  });

  it('工作台：预检按「项目」出跳过原因（弹框里别处写的都是项目，不能说「这个会话的文件放不下了」）', () => {
    const ws = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8');
    const fn = ws.slice(ws.indexOf('async function onFolderDirChange('), ws.indexOf('function closeUploadDialog('));
    const calls = fn.match(/planFolderUpload\([^;]*\);/g) || [];
    expect(calls, '选完目录的预检只应有一处').toHaveLength(1);
    expect(calls[0]).toContain("'项目'");
    // 上传编排里再筛一遍时同理：带项目编号就说「项目」
    const store = readFileSync(resolve(__dirname, 'folderUploadStore.ts'), 'utf8');
    expect(store).toContain("planFolderUpload(opts.files ?? [], opts.limitBytes ?? SESSION_MAX_BYTES, opts.folderId ? '项目' : '会话')");
  });

  it('空目录态只给「知道了」且列原因；创建中显示文案且不可关', () => {
    expect(src).toContain('项目里没有可上传的文件');
    expect(src).toContain('>知道了</button>');
    expect(src).toContain('正在创建项目…');
    expect(src).toContain('is-loading');
    expect(src).toContain('aria-busy="true"');
  });

  it('上传中：进度条 / 百分比 / 当前文件 / 计数 / 失败清单 / 最小化；最小化卡片点击恢复', () => {
    expect(src).toContain('role="progressbar"');
    expect(src).toContain(':aria-valuenow="uploadPercent"');
    expect(src).toContain('{{ uploadPercent }}%');
    expect(src).toContain('uploadingCurrentName');
    expect(src).toContain('已完成 {{ uploadingDone }}/{{ uploadingTotal }}');
    expect(src).toContain('{{ failures.length }}');
    expect(src).toContain("emit('minimize')");
    expect(src).toContain(`v-if="visible && minimized && phase === 'uploading'"`);
    expect(src).toContain("emit('restore')");
    expect(src).toContain('{{ minimizedText }}');
  });

  it('结束态：摘要 / 失败清单 / 重试失败项 / 关闭 / 完成', () => {
    expect(src).toContain('{{ settledSummaryText }}');
    expect(src).toContain('失败清单');
    expect(src).toContain("emit('retry-failed')");
    expect(src).toContain('{{ actions.primaryLabel }}');
  });

  it('进度结果读 folderUploadStore.current，不通过 props 重复传', () => {
    expect(src).toContain('folderUploadStore.current');
    expect(src).toContain('batch.value?.failures');
    expect(src).not.toContain('v-html');
    expect(src).not.toContain('listFolders');
  });

  it('按钮高度 ≥44px；390 全宽贴底；颜色 / 字号 / 圆角走令牌', () => {
    expect(src).toMatch(/\.fud-btn \{[\s\S]{0,140}min-height: 44px;/);
    expect(src).toMatch(/\.fud-min \{[\s\S]{0,200}min-height: 44px;/);
    expect(src).toMatch(/@media \(max-width: 640px\) \{[\s\S]{0,200}\.fud \{[\s\S]{0,120}width: 100%;/);
    expect(src).toMatch(/\.fud \{[\s\S]{0,300}background: var\(--el-bg-color\);/);
    expect(src).not.toMatch(/color:\s*#/);
    expect(src).not.toMatch(/font-size:\s*\d/);
    expect(src).not.toMatch(/border-radius:\s*(?!999px)\d/);
  });
});

// 孤立的代理项 = 半个字符
const hasLoneSurrogate = (s: string) => /[\ud800-\udbff](?![\udc00-\udfff])|(?:^|[^\ud800-\udbff])[\udc00-\udfff]/.test(s);

describe('项目名称按字计数（与后端 normalizeName 的码点口径一致）', () => {
  it('占两个 UTF-16 单元的字符（emoji / 扩展区汉字）算 1 个字', () => {
    expect(folderNameLength('中')).toBe(1);
    expect(folderNameLength('😀')).toBe(1);
    expect(folderNameLength('𠀀')).toBe(1);
    expect(folderNameLength('中'.repeat(45) + '😀'.repeat(15))).toBe(60);
  });

  it('45 个汉字 + 15 个 emoji（60 个字、75 个单元）合法：后端接受，前端不能拦', () => {
    expect(validateFolderName('中'.repeat(45) + '😀'.repeat(15))).toMatchObject({ ok: true });
  });

  it('61 个字仍然拒绝', () => {
    expect(validateFolderName('😀'.repeat(61))).toMatchObject({ ok: false, message: '最多 60 个字' });
    expect(validateFolderName('中'.repeat(60) + '😀')).toMatchObject({ ok: false, message: '最多 60 个字' });
  });

  it('按字截断：到 60 个字为止，不把一个字切成两半', () => {
    const name = '中'.repeat(45) + '😀'.repeat(15);
    expect(truncateFolderName(name)).toBe(name);
    expect(truncateFolderName('中'.repeat(45) + '😀'.repeat(16))).toBe('中'.repeat(45) + '😀'.repeat(15));
    expect(truncateFolderName('中'.repeat(70))).toBe('中'.repeat(60));
    expect(truncateFolderName('')).toBe('');
  });

  it('截断结果里没有半个字符（孤立的代理项）', () => {
    for (let cjk = 0; cjk <= 46; cjk += 1) {
      // 用 60 个 emoji 保证总字数始终 ≥ 60（工单原稿写 40 个，cjk < 20 时总数不足 60、截断后只有 cjk+40 个字）
      const out = truncateFolderName('中'.repeat(cjk) + '😀'.repeat(60));
      expect(hasLoneSurrogate(out)).toBe(false);
      expect(Array.from(out).length).toBe(60);
    }
  });

  it('按用户看到的一个字截断：国旗 / 家庭 / 肤色 / 组合重音都整字保留，总码点数不超过 60', () => {
    const flags = truncateFolderName('🇨🇳'.repeat(40));
    expect(flags).toBe('🇨🇳'.repeat(30));
    expect(Array.from(flags).length).toBe(60);

    const family = truncateFolderName('👨‍👩‍👧‍👦'.repeat(20));
    expect(family).toBe('👨‍👩‍👧‍👦'.repeat(8));
    expect(Array.from(family).length).toBe(56);

    const thumbs = truncateFolderName('👍🏽'.repeat(40));
    expect(thumbs).toBe('👍🏽'.repeat(30));
    expect(Array.from(thumbs).length).toBe(60);

    const accented = truncateFolderName('e\u0301'.repeat(70));
    expect(accented).toBe('e\u0301'.repeat(30));
    expect(Array.from(accented).length).toBe(60);
    expect(accented).toMatch(/^(e\u0301)+$/);
  });

  // 下面两条是主代理验收 DS 修复席交付时补的（席位只测了「正好整除」的长度，没测边界落在一个字的中间，也没测旧浏览器的退路）
  it('边界落在一个字的中间：整个字不要，不留半截（1 个汉字 + 30 个带肤色的 emoji = 61 个码点）', () => {
    const out = truncateFolderName('x' + '👍🏽'.repeat(30));
    expect(out).toBe('x' + '👍🏽'.repeat(29));
    expect(Array.from(out).length).toBe(59);
    // 结尾不是一个掉了肤色的光拇指
    expect(out.endsWith('👍🏽')).toBe(true);
  });

  it('运行环境没有 Intl.Segmenter（旧浏览器）：退回按码点截断，不报错', () => {
    const original = Object.getOwnPropertyDescriptor(Intl, 'Segmenter');
    Object.defineProperty(Intl, 'Segmenter', { value: undefined, configurable: true, writable: true });
    try {
      expect(typeof Intl.Segmenter).toBe('undefined');
      expect(truncateFolderName('中'.repeat(70))).toBe('中'.repeat(60));
      expect(truncateFolderName('中'.repeat(45) + '😀'.repeat(16))).toBe('中'.repeat(45) + '😀'.repeat(15));
      expect(truncateFolderName('')).toBe('');
    } finally {
      Object.defineProperty(Intl, 'Segmenter', original!);
    }
  });
});
