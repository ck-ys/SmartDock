import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'AssistantWorkspace.vue'), 'utf8');
const LOADER = fs.readFileSync(path.resolve(HERE, 'filePanelLoader.ts'), 'utf8');

/**
 * 写文件拍板板（2026-12-04）Q11 / Q12：右侧文件栏的让位只发生在 1280 以上的常驻栏。
 *
 * 活体实测抓到两个问题，这里用源码守卫钉住（整页布局不便在单测里起）：
 * ① 文件栏打开时统计胶囊仍压在原位（StatPanel 的 right 是 JS 写的内联样式，普通
 *    选择器盖不过），用户点文件列表会被胶囊拦住 → 必须 !important 覆盖；
 * ② 手机上文件栏是抽屉，不占正文宽 → has-fp 必须跟 fpWide 一起判，否则 390 宽
 *    还按 400px 让位；
 * ③ 窄屏抽屉要点遮罩能关（板 Q11-1 原文「点遮罩或收起关闭」）。main.ts 把 ElDialog 的
 *    closeOnClickModal 默认值改成了 false，而 el-drawer 的 props 是 ...dialogProps 展开来的
 *    ——共用同一个定义对象，不显式写 close-on-click-modal 抽屉点遮罩就不关（活体行 15 实测）。
 */
describe('文件栏让位：只在宽屏常驻，统计胶囊必须让开', () => {
  it('has-fp 绑定带 fpWide（手机抽屉不占正文宽）', () => {
    expect(SRC).toContain("'has-fp': filePanel.state.open && fpWide");
  });

  it('宽屏下统计胶囊的 right 用 !important 盖住内联运样式', () => {
    const m = SRC.match(/&\.has-fp :deep\(\.stat-panel\) \{([\s\S]*?)\n {4}\}/);
    expect(m, '找到 has-fp 的 stat-panel 规则').not.toBeNull();
    expect(m![1]).toContain('!important');
    expect(m![1]).toContain('var(--fp-w');
  });

  it('窄屏文件抽屉显式带 close-on-click-modal（点遮罩要能关）', () => {
    const m = SRC.match(/<el-drawer[^>]*v-model="fpDrawer"[^>]*>/);
    expect(m, '找到文件抽屉的 <el-drawer v-model="fpDrawer">').not.toBeNull();
    expect(m![0]).toMatch(/\sclose-on-click-modal[\s>]/);
  });

  it('窄屏文件抽屉不顶自带的标题栏、内边距归零（面板自己有「▤ 文件 · 收起」）', () => {
    // 2026-12-06 活体实测（390 宽）：抽屉的标题栏「文件 ＋ ×」加面板自己的「▤ 文件 ＋ 收起」= 同一屏两个「文件」、
    // 两个关闭入口；面板还被抽屉 20px 内边距裹了一圈（335 宽的抽屉里只占 295）
    const m = SRC.match(/<el-drawer[^>]*v-model="fpDrawer"[^>]*>/);
    expect(m, '找到文件抽屉的 <el-drawer v-model="fpDrawer">').not.toBeNull();
    expect(m![0]).toMatch(/:with-header="false"/);
    expect(m![0]).toMatch(/\sclass="fp-drawer"[\s>]/);
    // title 留着：抽屉的读屏标签（aria-label）取它，不靠标题栏
    expect(m![0]).toMatch(/title="文件"/);
    // 抽屉被 teleport 到 body、根节点没有 scope id：内边距这条必须走顶层的 :global
    // 行尾用 \r?\n：本机 core.autocrlf=true，工作区是 CRLF；只写 \n 在 Windows 上恒红（2026-12-11 实测）
    expect(SRC).toMatch(/\n:global\(\.fp-drawer \.el-drawer__body\) \{\r?\n {2}padding: 0;\r?\n\}/);
  });

  it('右栏开关是固定 28×28 的图标钮，不可能是「▤ 文 / 件」那种会折行的文字钮', () => {
    // 2026-12-07（预览页重做）：开关照 ZCode WorkspaceSidePaneToggleButton 改成纯图标 +
    // 固定 28×28（原文字钮「▤ 文件」在长标题下会被挤成三行）。固定宽高 + 不含文字 =
    // 结构上不可能折行，比原来断言 white-space: nowrap 更硬。
    const m = SRC.match(/\.fp-toggle \{([\s\S]*?)\n {6}\}/);
    expect(m, '找到 .fp-toggle 规则').not.toBeNull();
    expect(m![1]).toContain('width: 28px');
    expect(m![1]).toContain('height: 28px');
    expect(m![1]).toContain('flex-shrink: 0');
    // 模板里这个按钮只放 IconSpan，没有文字节点
    const btn = SRC.match(/<button[^>]*class="fp-toggle"[\s\S]*?<\/button>/);
    expect(btn, '找到 .fp-toggle 按钮').not.toBeNull();
    expect(btn![0]).toContain('<IconSpan');
    expect(btn![0]).not.toMatch(/>\s*文件\s*</);
  });
});

/**
 * 多审回修（2026-12-04，第 3 / 4 席）：宿主接线。写在 .vue 里、没有单测夹具的部分，这里钉「调用点在不在」
 * ——是源码字符串守卫，等价写法会假红；拉内容的状态口径已经抽成 filePanelLoader（行为用例在 filePanelLoader.test.ts）。
 */
describe('文件栏宿主接线（多审回修）：调用点都在', () => {
  it('确认写入成功 → 交给状态机换落盘版；卡收尾没写成 → 交给状态机收起', () => {
    expect(SRC).toContain('void filePanel.onFileWritten(fpVoOf(parsed));');
    expect(SRC).toMatch(/filePanel\.settleIfUnwritten\(ids\)/);
    // 收尾的卡只认「会写文件的工具」且按卡编号（不是按路径——同一文件历史上有过别的卡）；
    // 写文件总板 v1.2 Q6-1：文档工具箱另存的新文件同样要进清单 / 右栏，所以它也在名单里
    expect(SRC).toMatch(/t\.hitl\.cardState === 'done' && isFileWriteStep\(t\.hitl\.toolName\)/);
    const helper = SRC.match(/function isFileWriteStep\(name: string \| undefined\): boolean \{([\s\S]*?)\n\}/);
    expect(helper, '找到 isFileWriteStep').not.toBeNull();
    expect(helper![1]).toContain("name === 'write_file'");
    expect(helper![1]).toContain("name === 'edit_file'");
    expect(helper![1]).toContain("name === 'doc_toolbox'");
    expect(SRC).toMatch(/\.map\(\(t\) => String\(t\.hitl\?\.interruptId \?\? ''\)\)/);
  });

  it('项目任务里文件清单数量变了 → 强制重拉项目信息（顶行「N 个文件」跟上右栏，阶段 5 真机读图发现）', () => {
    const w = SRC.match(/watch\(\s*\(\) => filePanel\.state\.files\.length,\s*\(\) => \{([\s\S]*?)\n\}\);/);
    expect(w, '找到 files.length 的 watch').not.toBeNull();
    expect(w![1]).toContain('folderWorkspace.currentFolderId');
    expect(w![1]).toContain('folderWorkspace.draftMode');
    expect(w![1]).toContain('folderWorkspace.getInfo(fid, { force: true })');
  });

  it('拉内容带序号：逻辑搬进了 filePanelLoader（行为见 filePanelLoader.test.ts），宿主只负责把文件栏现状交给它', () => {
    // 多审二轮第 2 席 S2-2：这段逻辑原先写在 .vue 里，只能在这里做源码字符串守卫；抽成模块后改用行为用例
    expect(SRC).toContain('await fpLoader.load(filePanel.state);');
    expect(SRC).not.toContain('fpLoadSeq');
    expect(LOADER.match(/mine !== seq/g), '成功 / 失败两处都只认最新一次').toHaveLength(2);
    expect(LOADER).toContain('if (mine === seq) {');
    expect(LOADER).toContain("deps.errorMessage(e, '读取失败，请稍后再试')");
    // 不再直接读 e.message（那是 axios 的英文状态串）
    expect(LOADER).not.toContain('?.message');
  });

  it('同一个文件又被写了一次（contentTick）也要重拉；清单失败给「重试」', () => {
    expect(SRC).toMatch(/filePanel\.state\.version, filePanel\.state\.contentTick\]/);
    expect(SRC).not.toMatch(/filePanel\.state\.(threadId|path|version) !== /);
    expect(SRC).toContain('@retry="onFpRetry"');
    expect(SRC).toContain('void filePanel.refreshList();');
    expect(SRC).toContain("ElMessage.error(await fileErrorMessage(e, '恢复失败，请稍后再试'));");
  });

  it('宿主按组件树声明：工作台 provide(true)、壳层抽屉 provide(false)；文件卡按所在树决定', () => {
    expect(SRC).toContain('provide(FILE_PANEL_HOST, true)');
    const drawer = fs.readFileSync(path.resolve(HERE, 'AssistantDrawer.vue'), 'utf8');
    expect(drawer).toContain('provide(FILE_PANEL_HOST, false)');
    const turn = fs.readFileSync(path.resolve(HERE, 'TurnBlock.vue'), 'utf8');
    expect(turn).toContain('inject(FILE_PANEL_HOST, undefined)');
  });

  it('本轮改动摘要的预览 / 下载用「这条对话自己的会话号」（多审二轮第 2 席 S2-1：抽屉里没人同步 filePanel 的会话号）', () => {
    const turn = fs.readFileSync(path.resolve(HERE, 'TurnBlock.vue'), 'utf8');
    // 2026-12-11 文件改动摘要：文件卡换成摘要条后，预览入口是 openTurnFile(path)，仍显式带 props.threadId
    expect(turn).toContain('@click="openTurnFile(f.path)"');
    expect(turn).toContain('previewSessionFile(props.threadId, path, undefined, fpHosted())');
    expect(turn).toContain('downloadSessionFile(props.threadId, f.path)');
    // 工作台右栏的下载：状态机里的会话号就是这条对话的（宿主自己同步的）
    expect(SRC).toContain('downloadSessionFile(s.threadId, s.path, s.version)');
  });
});
