import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { hardeningGlyph, isStaleResult, paneHardeningSub, paneHeadNote, paneMode, paneSwitchNote, rowGlyph } from './runtimePane';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');

/**
 * 运行环境页两种布局共用的纯函数（20261208-runenv 施工计划 4.4）。
 *
 * 布局由后端下发的 route 决定（契约 3.1 / 裁定 11）：sandbox = 两栏新布局（照模拟界面 m1a / m9a），
 * local / 旧后端没这个字段 = 现有布局。两栏与缺件卡的文字全部由后端下发，前端只管摆；这里只有三句
 * 页面固定文案（页头说明 / 开关说明 / 加固清单副标题），sandbox 路线照施工计划 3.3 改写，本地路线沿用
 * 今天页面上的原句。这里逐字钉住字形映射、路线判定和三句话，外加读 index.vue 钉页面接线。
 */

/** 行首字形（契约 3.3 的 RowVo.state → 字形），照 m1a：栏二三行 ✓ ✓ – */
describe('rowGlyph 行首字形映射', () => {
  it('pass → ✓、fail → ✗、skip → –、plain → 空串', () => {
    expect(rowGlyph('pass')).toBe('✓');
    expect(rowGlyph('fail')).toBe('✗');
    expect(rowGlyph('skip')).toBe('–');
    expect(rowGlyph('plain')).toBe('');
  });

  it('不认识的值 / 空值按 plain 处理（旧后端 / 脏数据不炸）', () => {
    expect(rowGlyph('weird')).toBe('');
    expect(rowGlyph('')).toBe('');
    expect(rowGlyph(null)).toBe('');
    expect(rowGlyph(undefined)).toBe('');
  });
});

/** 加固清单三态（裁定 1：量过且过 ✓ / 量过没过 ✗ / 没量 –，不许再出现写死的绿） */
describe('hardeningGlyph 三态字形', () => {
  it('量过且过 ✓、量过没过 ✗', () => {
    expect(hardeningGlyph({ ok: true, measured: true })).toBe('✓');
    expect(hardeningGlyph({ ok: false, measured: true })).toBe('✗');
  });

  it('没量 –（不管 ok 是什么值，不许冒充通过）', () => {
    expect(hardeningGlyph({ ok: false, measured: false })).toBe('–');
    expect(hardeningGlyph({ ok: true, measured: false })).toBe('–');
  });

  it('旧后端没下发 measured 时按 ok 画（跟今天一致，不把旧页面画坏）', () => {
    expect(hardeningGlyph({ ok: true })).toBe('✓');
    expect(hardeningGlyph({ ok: false })).toBe('✗');
  });
});

/** 布局由后端下发的 route 决定，前端不在本地猜（裁定 11） */
describe('paneMode 路线判定', () => {
  it('route = sandbox → sandbox；其它一律 legacy', () => {
    expect(paneMode({ route: 'sandbox' })).toBe('sandbox');
    expect(paneMode({ route: 'local' })).toBe('legacy');
    expect(paneMode({})).toBe('legacy');
    expect(paneMode({ route: null })).toBe('legacy');
    expect(paneMode(null)).toBe('legacy');
    expect(paneMode(undefined)).toBe('legacy');
  });
});

/** 三句页面固定文案：sandbox 照施工计划 3.3 改写；本地沿用今天页面上的原句 */
describe('三句话案（sandbox 照 3.3 改写 / 本地沿用今天原句）', () => {
  it('页头说明：sandbox 全绿句 / 缺件句（<n> 填后端下发的 count）/ 本地原句', () => {
    expect(paneHeadNote('sandbox')).toBe('助手跑脚本时，每一趟起一个用完就删的小房间（默认 OpenSandbox 路线）：非 root、权限清零、内存与进程数有上限；当前不具备断网与只读根。各路线差异见 docs/sandbox.md。');
    expect(paneHeadNote('sandbox', 2)).toBe('跑脚本没问题；但有 2 样东西缺，遇到要用它们的任务会失败。');
    expect(paneHeadNote('sandbox', 0)).toBe(paneHeadNote('sandbox'));
    expect(paneHeadNote('legacy')).toBe('跑脚本关在本地 Docker 小房间：断网、根目录只读、非 root、只挂本会话的文件、限时、限内存与进程数。默认关，只有超级管理员能开（各路线差异见 docs/sandbox.md）。');
    expect(paneHeadNote('legacy', 3)).toBe(paneHeadNote('legacy'));
    // 沙箱/HITL 对外安全口径（2026-12-16 首批止血）：两路线按实际能力写清，不互相冒充
    expect(paneHeadNote('sandbox')).toContain('默认 OpenSandbox 路线');
    expect(paneHeadNote('sandbox')).toContain('当前不具备断网与只读根');
    expect(paneHeadNote('sandbox')).toContain('docs/sandbox.md');
    expect(paneHeadNote('legacy')).toContain('本地 Docker');
    expect(paneHeadNote('legacy')).toContain('断网');
    expect(paneHeadNote('legacy')).toContain('根目录只读');
    expect(paneHeadNote('legacy')).toContain('进程数');
    expect(paneHeadNote('legacy')).toContain('docs/sandbox.md');
  });

  it('开关说明', () => {
    expect(paneSwitchNote('sandbox')).toBe('打开后每次使用前都会探一次沙箱服务（3 秒）；探不通就把这一趟判为没跑，不会偷偷降级到本机执行。');
    expect(paneSwitchNote('legacy')).toBe('打开时先做三步检测，三步全过才真的打开；之后每天凌晨复检，每次使用前再探一次（3 秒）。');
  });

  it('加固清单副标题', () => {
    expect(paneHardeningSub('sandbox')).toBe('每一条都是量出来的；没量的写「没测」，不冒充通过');
    // 本地路线原来写「五条保险，一眼看完」：那是清单只有 5 行时的旧句。清单改成 10 行、三态之后这句就对不上
    //（主审 2026-12-08 在真机页面上抓到：副标题说五条、下面列了十条）。两条路线用同一句过板的话，不另造新句子
    expect(paneHardeningSub('legacy')).toBe('每一条都是量出来的；没量的写「没测」，不冒充通过');
  });
});

/**
 * 「这是上一次的结果」的判定（主审视觉验收 2026-12-08 自抓）：从没检测过的部署，页头标签写着
 * 「上次检测于 时间未知」、下面还挂着「这不是刚测的」横幅——其实根本没有任何一次检测，谈不上「上次」。
 * 旧结论 = 本进程没测过（runId 为空）且确实有过一次检测（lastCheckAt 有值）。
 */
describe('isStaleResult 旧结论判定', () => {
  it('从没检测过（runId、lastCheckAt 都空）不算旧结论', () => {
    expect(isStaleResult({ runId: null, lastCheckAt: null })).toBe(false);
  });

  it('别的进程 / 重启前测过（runId 空、lastCheckAt 有值）是旧结论', () => {
    expect(isStaleResult({ runId: null, lastCheckAt: 1765123200000 })).toBe(true);
  });

  it('本进程刚测过（runId 有值）不是旧结论；没有数据也不是', () => {
    expect(isStaleResult({ runId: 'run-1', lastCheckAt: 1765123200000 })).toBe(false);
    expect(isStaleResult(null)).toBe(false);
    expect(isStaleResult(undefined)).toBe(false);
  });
});

/** 页面接线（照 runtimeHint.test.ts 的做法直接读 index.vue 钉结构） */
describe('index.vue 运行与存储页签的接线（板 B2/B4，2026-12-12）', () => {
  it('两套路线按后端下发的 route 分流：sandbox 两栏卡 / legacy 三步卡', () => {
    expect(SRC).toContain("import { hardeningGlyph, isStaleResult, paneHardeningSub, paneHeadNote, paneMode, paneSwitchNote, rowGlyph } from './runtimePane';");
    expect(SRC).toContain(`<SectionCard v-if="rtPane === 'sandbox'" title="检测结果" :note="rtHeadNote">`);
    expect(SRC).toContain(`<SectionCard v-else title="三步检测" :note="rtHeadNote">`);
  });

  it('健康优先顺序：状态头 → 总开关 → 检测卡 → 修复卡 → 加固分组 → 存储 → 折叠日志', () => {
    const order = [
      'class="rt-top"',
      'title="总开关"',
      'class="rt-cols"',
      'title="怎么接上"',
      'title="加固清单"',
      'id="adm-storage"',
      'title="检测日志"'
    ];
    const idx = order.map((s) => SRC.indexOf(s));
    expect(idx.every((i) => i > -1)).toBe(true);
    expect([...idx].sort((a, b) => a - b)).toEqual(idx);
    // 本地路线的三步卡也在修复卡之前
    expect(SRC.indexOf('class="rt-detect-grid"')).toBeLessThan(SRC.indexOf('title="怎么接上"'));
  });

  it('六态都有落点：检测中 / 读取失败 / 还没检测过 / 旧结论 / 未打开 / 可用 / 不可用', () => {
    expect(SRC).toContain("import { hardeningGroups, runtimeCountsText, runtimeStateView } from './runtimeState';");
    expect(SRC).toContain('runtimeStateView(rt.value');
    expect(SRC).toContain('title="读取失败"');
    expect(SRC).toContain('title="正在检测"');
    expect(SRC).toContain('title="还没检测过"');
    expect(SRC).toContain('v-if="canRuntime && rtStale && rt"');
  });

  it('失败卡里才展开原始原因（<details>）', () => {
    expect(SRC).toContain('<summary>查看原始原因</summary>');
    expect(SRC.match(/class="rt-reason"/g)?.length).toBe(1);
  });

  it('加固清单按三态分组渲染；没测的不冒充通过（rtHardGroups 纯函数在 runtimeState.ts）', () => {
    expect(SRC).toContain('v-for="g in rtHardGroups"');
    expect(SRC).toContain(':note="rtHardSub"');
    expect(SRC.match(/\{\{ hardeningGlyph\(h\) \}\}/g)?.length).toBe(1);
  });

  it('「没装 Docker？」只在本地路线出现（整页恰好一处 rt-inst-row 循环）', () => {
    expect(SRC).toContain(`v-if="rtPane !== 'sandbox' && !rtAllOk && (rt?.installs?.length ?? 0) > 0"`);
    expect(SRC.match(/class="rt-inst-row"/g)?.length).toBe(1);
  });

  it('缺件卡与「已经能用的」卡、字形三态都接上了', () => {
    expect(SRC).toContain('v-if="rtMissing"');
    expect(SRC).toContain('rtMissing.command');
    expect(SRC.match(/\{\{ rowGlyph\(/g)?.length).toBe(4);
  });

  /**
   * 栏一「这台机器」的标签—值行也要能画出 ✗ / –（主审对账 2026-12-08）：后端给每行都带了状态，
   * 以前这一栏只摆「标签—值」，docker 连不上那一行是 ✗ 还是 ✓ 在页面上看不出来。
   * 全好的行（pass / plain）不画，和模拟界面 m1a 一致；没过、没测才画。
   */
  it('栏一的标签—值行：没过 / 没测才画字形，全好的行不画', () => {
    const host = SRC.slice(SRC.indexOf('class="rt-kvs"'), SRC.indexOf('class="rt-rows"'));
    expect(host.length).toBeGreaterThan(100);
    expect(host).toContain(`<span v-if="row.state === 'fail' || row.state === 'skip'" class="rt-glyph" :class="\`rt-glyph-\${row.state}\`">{{ rowGlyph(row.state) }}</span>`);
    // pass / plain 不画：条件里不许出现 pass，也不许无条件渲染
    expect(host).not.toContain(`row.state === 'pass'`);
    expect(host).not.toMatch(/<span class="rt-glyph"/);
    // 这一栏有字形行时，其余行留同样宽的空位（看不见），标签列 / 值列才逐行对齐；全好的状态一个位都不占
    expect(host).toContain(`<span v-else-if="rtHostHasGlyph" class="rt-glyph rt-glyph-blank" aria-hidden="true"></span>`);
    expect(SRC).toContain(`const rtHostHasGlyph = computed(() =>`);
    expect(SRC).toContain(`.rows.some((row) => row.state === 'fail' || row.state === 'skip')`);
    expect(SRC).toMatch(/\.rt-glyph-blank\s*\{\s*background:\s*transparent;/);
    // 栏一仍然在「rt-cols」里、排在栏二前面
    expect(SRC.indexOf('class="rt-kvs"')).toBeLessThan(SRC.indexOf('class="rt-rows"'));
  });

  /**
   * 英文单词不许被拦腰折行（主审原生读图 2026-12-08）：值列、缺件卡的命令、可用清单三条规则都带
   * `word-break: break-all`，真机上出现过「docker v/ersion」「docker.s/ock」「python-docx」被从单词中间掰断。
   * 留 `overflow-wrap: anywhere` 就够：长得放不下的路径仍能折，但先在单词之间折。
   * （渲染层的红绿在视觉验收脚本里量：把单词圈成 Range，看它的矩形是不是落在两行上）
   */
  it('两栏布局的值 / 命令 / 可用清单不许 word-break: break-all，但仍能折长路径', () => {
    const start = SRC.indexOf('/* ===== 沙箱路线两栏布局');
    const block = SRC.slice(start, SRC.indexOf('</style>', start));
    expect(start).toBeGreaterThan(-1);
    expect(block).not.toContain('word-break: break-all');
    for (const rule of ['.rt-v {', '.rt-cmd code {', '.rt-ready-txt {']) {
      const at = block.indexOf(rule);
      expect(at).toBeGreaterThan(-1);
      expect(block.slice(at, block.indexOf('}', at))).toContain('overflow-wrap: anywhere;');
    }
  });

  it('旧结论的判定走 isStaleResult（从没检测过的不标「上次检测于 时间未知」）；读不到后端时仍标旧结论', () => {
    expect(SRC.match(/rtStale\.value = isStaleResult\(rt\.value\)/g)?.length).toBe(2);
    expect(SRC).not.toContain('rtStale.value = !rt.value.runId');
    expect(SRC).toContain('rtStale.value = true;');
  });
});

/**
 * 板 Q1 配套（2026-12-13）：文档转换从侧栏收进「管理 → 运行与存储」。
 * 拍板页承诺「加一块『转换任务』+『打开转换任务页』」，权限 smartdock:conversion:view；
 * 这里钉接线，真实数据与跳转在活体验收里验。
 */
describe('运行与存储：文档转换入口（板 Q1 配套）', () => {
  it('只在有 conversion:view 时出现，摘要来自 overview，按钮跳原页面（路由不动）', () => {
    expect(SRC).toContain("checkPermi(['smartdock:conversion:view'])");
    expect(SRC).toContain('id="adm-conversion"');
    expect(SRC).toContain('getConversionOverview()');
    expect(SRC).toContain("router.push('/ai/assistant-conversion')");
    expect(SRC).toContain('在线工人');
    expect(SRC).toContain('排队');
    expect(SRC).toContain('今日完成');
    expect(SRC).toContain('失败');
    // 切到运行与存储才拉，不在总览白调一次
    expect(SRC).toMatch(/if \(t === 'runtime' && canConversion\.value\) void loadConversionOverview\(\);/);
  });
});
