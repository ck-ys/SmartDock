import { describe, expect, it } from 'vitest';
import { createFilePanelState } from './filePanel';
import type { WorkspaceFileVo } from '@/api/smartdock/assistant/workspaceFile';

/**
 * 写文件拍板板（2026-12-04）STEP 0 ⑥：右侧文件栏的开关逻辑（Q11-1 / Q12-1）。
 *
 * 守四件事——①三条入口（确认卡「查看全部内容」/ 文件卡「预览」「历史版本」/ 标题栏「▤ 文件」）
 * 都能打开；②同一个文件重复点只聚焦，不重复开、不重新拉数据；③关掉以后不自动再开——
 * 写入完成只是刷新清单；④切换会话清空，不显示上一个会话的文件。
 *
 * 纯状态机，不碰浏览器；接口调用走注入的假实现。
 */
function file(path: string, version = 1): WorkspaceFileVo {
  return { path, name: path.split('/').pop() ?? path, ext: 'md', bytes: 20, lines: 2, version, modifiedAt: Date.now() };
}

function harness() {
  let listCalls = 0;
  const files: WorkspaceFileVo[] = [file('compare.md', 3), file('reports/q3.csv', 1)];
  const p = createFilePanelState({
    list: async () => {
      listCalls++;
      return files;
    }
  });
  p.setThread('t1');
  return { p, state: p.state, listCalls: () => listCalls, files };
}

describe('文件栏：三条入口都能打开', () => {
  it('确认卡「查看全部内容」→ 写入之前的全文', () => {
    const { p, state } = harness();
    p.openPending({ path: 'compare.md', action: 'write', content: '# 三张表对比\n第一行\n' });
    expect(state.open).toBe(true);
    expect(state.mode).toBe('pending');
    expect(state.path).toBe('compare.md');
    expect(state.pending?.content).toBe('# 三张表对比\n第一行\n');
  });

  it('文件卡「预览」→ 写完的文件（当前版）；「历史版本」→ 指定版本', () => {
    const { p, state } = harness();
    p.openSaved({ path: 'compare.md' });
    expect(state.open).toBe(true);
    expect(state.mode).toBe('saved');
    expect(state.version).toBeNull();
    p.close();
    p.openSaved({ path: 'compare.md', version: 3 });
    expect(state.mode).toBe('saved');
    expect(state.version).toBe(3);
  });

  it('标题栏「▤ 文件」→ 本会话的文件清单', async () => {
    const { p, state } = harness();
    await p.refreshList();
    p.openList();
    expect(state.open).toBe(true);
    expect(state.mode).toBe('list');
    expect(state.path).toBeNull();
    expect(state.files.map((f) => f.path)).toEqual(['compare.md', 'reports/q3.csv']);
  });
});

describe('文件栏：同一个文件重复点只聚焦', () => {
  it('清单已加载时重复打开同一文件：打开次数不变、不重新拉清单、只多一次聚焦信号', () => {
    const { p, state, listCalls } = harness();
    p.openSaved({ path: 'compare.md' });
    const callsAfterOpen = listCalls();
    const openCount = state.openCount;
    const tick = state.focusTick;

    p.openSaved({ path: 'compare.md' });

    expect(state.openCount).toBe(openCount);
    expect(listCalls()).toBe(callsAfterOpen);
    expect(state.focusTick).toBe(tick + 1);
  });

  it('关掉以后再点同一个文件 = 重新打开（用户主动点才算）', () => {
    const { p, state } = harness();
    p.openSaved({ path: 'compare.md' });
    const openCount = state.openCount;
    p.close();
    expect(state.open).toBe(false);
    p.openSaved({ path: 'compare.md' });
    expect(state.open).toBe(true);
    expect(state.openCount).toBe(openCount + 1);
  });

  it('换一个文件 = 换目标', () => {
    const { p, state } = harness();
    p.openSaved({ path: 'compare.md' });
    p.openSaved({ path: 'reports/q3.csv' });
    expect(state.path).toBe('reports/q3.csv');
  });
});

describe('文件栏：关掉以后不自动再开', () => {
  it('写入完成的通知只刷新清单，不打开文件栏', async () => {
    const { p, state, files } = harness();
    p.openList();
    p.close();
    expect(state.open).toBe(false);

    files.push(file('brand-new.md'));
    await p.onFileWritten(file('brand-new.md'));

    expect(state.open).toBe(false);
    expect(state.files.map((f) => f.path)).toContain('brand-new.md');
  });

  it('清单模式下点一个文件才显示内容', () => {
    const { p, state } = harness();
    p.openList();
    expect(state.path).toBeNull();
    p.openSaved({ path: 'compare.md' });
    expect(state.path).toBe('compare.md');
  });
});

describe('文件栏：切换会话清空', () => {
  it('打开着文件切到另一个会话 → 关闭、清空、清单换成新会话的', () => {
    const { p, state } = harness();
    p.openSaved({ path: 'compare.md', version: 2 });
    expect(state.open).toBe(true);

    p.setThread('t2');

    expect(state.open).toBe(false);
    expect(state.mode).toBeNull();
    expect(state.path).toBeNull();
    expect(state.version).toBeNull();
    expect(state.pending).toBeNull();
    expect(state.threadId).toBe('t2');
  });

  it('同一个会话重复设置不清空（切回来 / 重连不算切会话）', () => {
    const { p, state } = harness();
    p.openSaved({ path: 'compare.md', version: 2 });
    p.setThread('t1');
    expect(state.open).toBe(true);
    expect(state.version).toBe(2);
  });

  it('没有会话（threadId 为空）时三入口都不开', () => {
    const p = createFilePanelState({ list: async () => [] });
    p.openSaved({ path: 'compare.md' });
    p.openList();
    p.openPending({ path: 'compare.md', action: 'write', content: 'x' });
    expect(p.state.open).toBe(false);
    expect(p.state.pending).toBeNull();
  });
});

/** 清单接口由测试攥着：什么时候回、回什么，都听测试的 */
function gatedList() {
  let calls = 0;
  let pending: { resolve: (files: WorkspaceFileVo[]) => void; reject: (e: unknown) => void } | null = null;
  const p = createFilePanelState({
    list: () =>
      new Promise<WorkspaceFileVo[]>((resolve, reject) => {
        calls++;
        pending = { resolve, reject };
      })
  });
  return {
    p,
    calls: () => calls,
    resolve: (files: WorkspaceFileVo[]) => pending?.resolve(files),
    reject: (e: unknown) => pending?.reject(e)
  };
}

describe('文件栏：首句发送期间不拉清单（2026-12-11 批2 审查 P2-1）', () => {
  function counted() {
    let calls = 0;
    const p = createFilePanelState({
      list: async () => {
        calls++;
        return [file('a.md')];
      }
    });
    return { p, calls: () => calls };
  }

  it('发送中切到新会话：eagerList=false 不发请求；发送结束后同会话补一次', async () => {
    const c = counted();
    c.p.setThread('t1', { eagerList: false });
    expect(c.calls(), '草稿刚翻正式会话、后端还没落库：不能按客户端 uuid 去拉清单').toBe(0);

    // 发送结束：watch 再跑一次，会话没变，补拉
    c.p.setThread('t1');
    expect(c.calls()).toBe(1);
    await Promise.resolve();
  });

  it('清单已加载后再触发同会话：不重复拉', async () => {
    const c = counted();
    c.p.setThread('t1');
    await c.p.refreshList();
    expect(c.calls()).toBe(1);

    c.p.setThread('t1');
    expect(c.calls()).toBe(1);
  });

  it('连续两次发送中切会话（eagerList=false）：都不拉；之后任一次发送结束补拉当前会话', async () => {
    const c = counted();
    c.p.setThread('t1', { eagerList: false });
    c.p.setThread('t2', { eagerList: false });
    expect(c.calls()).toBe(0);

    c.p.setThread('t2');
    expect(c.calls()).toBe(1);
  });
});

describe('文件栏：多审回修（2026-12-04，第 3 / 4 席）', () => {
  it('确认写入成功：面板从「即将写入」换成落盘的当前版（底栏这时才有历史版本 / 下载）', async () => {
    const { p, state } = harness();
    p.openPending({ path: 'compare.md', action: 'write', content: '# 新文件\n' });
    expect(state.mode).toBe('pending');

    await p.onFileWritten(file('compare.md', 1));

    expect(state.open).toBe(true);
    expect(state.mode).toBe('saved');
    expect(state.pending).toBeNull();
    expect(state.path).toBe('compare.md');
    expect(state.version).toBeNull();
  });

  it('改文件成功：同样换成改完的当前版', async () => {
    const { p, state } = harness();
    p.openPending({ path: 'compare.md', action: 'edit', content: '- 旧\n+ 新' });

    await p.onFileWritten(file('compare.md', 2));

    expect(state.mode).toBe('saved');
    expect(state.pending).toBeNull();
  });

  it('写的是别的文件：面板不动，还停在这个文件的「即将写入」上', async () => {
    const { p, state } = harness();
    p.openPending({ path: 'compare.md', action: 'write', content: '# 新文件\n' });

    await p.onFileWritten(file('other.md', 1));

    expect(state.mode).toBe('pending');
    expect(state.path).toBe('compare.md');
  });

  it('文件栏正停在这个文件的落盘版上，它又被写了一次：发信号让宿主重拉内容（版本号没变也发）', async () => {
    const { p, state } = harness();
    p.openSaved({ path: 'compare.md' });
    const tick = state.contentTick;

    await p.onFileWritten(file('compare.md', 1));

    expect(state.mode).toBe('saved');
    expect(state.contentTick).toBe(tick + 1);
  });

  it('确认卡收尾却没写成（点了取消 / 写入失败）：收起文件栏，别留「点确认写入才会写」', () => {
    const { p, state } = harness();
    p.openPending({ path: 'compare.md', action: 'write', content: 'x', interruptId: 't1:call-9' });
    p.settleIfUnwritten(['t1:call-other']);
    expect(state.open, '收尾的是别的卡：不动').toBe(true);

    p.settleIfUnwritten(['t1:call-9']);
    expect(state.open).toBe(false);
    expect(state.mode).toBeNull();
  });

  it('已经写成落盘版的文件栏，确认卡收尾时不收', async () => {
    const { p, state } = harness();
    p.openPending({ path: 'compare.md', action: 'write', content: 'x', interruptId: 't1:call-9' });
    await p.onFileWritten(file('compare.md', 1));

    p.settleIfUnwritten(['t1:call-9']);

    expect(state.open).toBe(true);
    expect(state.mode).toBe('saved');
  });

  it('清单以接口为准：写入完成先把工具返回顶上去，接口回来后用接口的', async () => {
    const g = gatedList();
    g.p.setThread('t1');
    g.resolve([file('compare.md', 5)]);
    await g.p.refreshList();

    // 历史回合里的工具返回说「第 2 版」，可磁盘上早恢复成第 5 版了
    const written = g.p.onFileWritten(file('compare.md', 2));
    expect(g.p.state.files.find((f) => f.path === 'compare.md')?.version, '接口没回来之前先顶着').toBe(2);

    g.resolve([file('compare.md', 5), file('notes.md', 1)]);
    await written;

    expect(g.p.state.files.map((f) => `${f.path}@${f.version}`)).toEqual(['compare.md@5', 'notes.md@1']);
  });

  it('清单请求失败后来了一次写入：这次写入会带一次重拉，成功后失败原因清掉', async () => {
    const g = gatedList();
    g.p.setThread('t1');
    g.reject({ response: { status: 404, data: { code: 404, msg: '会话不存在或无权访问' } } });
    await g.p.refreshList();
    expect(g.p.state.listLoaded).toBe(false);
    expect(g.p.state.listError).toBe('会话不存在或无权访问');

    const written = g.p.onFileWritten(file('compare.md', 2));
    g.resolve([file('compare.md', 2)]);
    await written;

    expect(g.p.state.listLoaded).toBe(true);
    expect(g.p.state.listError).toBe('');
  });

  it('清单请求失败：留下失败原因，不算「已加载」', async () => {
    const g = gatedList();
    g.p.setThread('t1');
    g.reject(new Error('network'));
    await g.p.refreshList();

    expect(g.p.state.listLoaded).toBe(false);
    expect(g.p.state.listError).toBe('文件清单没加载出来，请稍后再试');
  });

  it('清单请求在途时连着来三次写入：不重复发请求（历史回合逐条回放会连着叫很多次）', async () => {
    const g = gatedList();
    g.p.setThread('t1');
    expect(g.calls()).toBe(1);

    const writes = [g.p.onFileWritten(file('a.md')), g.p.onFileWritten(file('b.md')), g.p.onFileWritten(file('c.md'))];
    // 三次写入都并进了在途的那一次（setThread 发的）
    expect(g.calls()).toBe(1);

    // 在途的那次失败了：刚写完的文件靠工具返回顶着，不从清单里消失
    g.reject(new Error('network'));
    await Promise.all(writes);
    expect(g.p.state.files.map((f) => f.path)).toEqual(['a.md', 'b.md', 'c.md']);
    expect(g.p.state.listLoaded).toBe(false);

    // 清单没加载着，再连写三次：只再拉一次
    const more = [g.p.onFileWritten(file('d.md')), g.p.onFileWritten(file('e.md')), g.p.onFileWritten(file('f.md'))];
    expect(g.calls()).toBe(2);
    g.resolve([file('a.md'), file('b.md'), file('c.md'), file('d.md'), file('e.md'), file('f.md')]);
    await Promise.all(more);
    expect(g.p.state.files).toHaveLength(6);
    expect(g.p.state.listLoaded).toBe(true);
  });

  it('清单请求在途时切了会话：新会话另发一次，旧会话的结果不进来', async () => {
    const g = gatedList();
    g.p.setThread('t1');
    g.p.setThread('t2');
    expect(g.calls()).toBe(2);

    // 第二次请求（t2 的）先回
    g.resolve([file('in-t2.md')]);
    await g.p.refreshList();
    expect(g.p.state.files.map((f) => f.path)).toEqual(['in-t2.md']);
  });
});

describe('文件栏：多审二轮（2026-12-05，第 2 席 S2-4 / 第 4 席 P2-9）', () => {
  it('清单请求是写入之前发出去的（在途）：它回来时要把刚写完的文件盖上去，不让它从清单里消失', async () => {
    const g = gatedList();
    g.p.setThread('t1'); // 在途的那次清单是 setThread 发的，比这次写入早
    const written = g.p.onFileWritten(file('new.md', 1));
    expect(g.calls(), '并入在途的那次，不另发').toBe(1);

    g.resolve([file('compare.md', 1)]); // 这份清单是写入之前的样子：里面没有 new.md
    await written;

    expect(g.p.state.files.map((f) => f.path)).toEqual(['compare.md', 'new.md']);
  });

  it('同一个文件在清单在途时又写了一版：清单里那一行是旧的版本号，以刚写完的为准', async () => {
    const g = gatedList();
    g.p.setThread('t1');
    const written = g.p.onFileWritten(file('compare.md', 2));

    g.resolve([file('compare.md', 1), file('notes.md', 1)]);
    await written;

    expect(g.p.state.files.map((f) => `${f.path}@${f.version}`)).toEqual(['compare.md@2', 'notes.md@1']);
  });

  it('盘上已有 report.md、模型按 Report.md 写：工具返回的是盘上的拼写，面板照样换成落盘版', async () => {
    const { p, state } = harness();
    p.openPending({ path: 'Report.md', action: 'write', content: 'x' });

    await p.onFileWritten(file('report.md', 2));

    expect(state.mode).toBe('saved');
    expect(state.pending).toBeNull();
    expect(state.path).toBe('report.md');
  });

  it('文件栏停在这个文件的落盘版上，模型换了个大小写又写一次：也算同一个文件，发重拉信号', async () => {
    const { p, state } = harness();
    p.openSaved({ path: 'report.md' });
    const tick = state.contentTick;

    await p.onFileWritten(file('Report.md', 2));

    expect(state.contentTick).toBe(tick + 1);
    expect(state.path).toBe('report.md');
  });
});

describe('文件栏：收尾卡撤回了一次自动改文件（写文件总板 v1.2 Q7-1，第二轮多审 hy4fh P1-1 回修）', () => {
  it('文件栏正停在这个文件的历史版本上：回到当前版、发重拉信号（撤回是一次新写入，停着的版本号对不上号了）', async () => {
    const { p, state, listCalls } = harness();
    p.openSaved({ path: 'compare.md', version: 2 });
    await p.refreshList();
    const tick = state.contentTick;
    const calls = listCalls();

    await p.onFileUndone('compare.md');

    expect(state.open, '不自动收起、也不当新打开').toBe(true);
    expect(state.mode).toBe('saved');
    expect(state.version).toBeNull();
    expect(state.contentTick).toBe(tick + 1);
    expect(listCalls()).toBe(calls + 1);
  });

  it('已经停在当前版上：也发重拉信号（版本号栏没变，光看它看不出内容换了）', async () => {
    const { p, state } = harness();
    p.openSaved({ path: 'compare.md' });
    await p.refreshList();
    const tick = state.contentTick;

    await p.onFileUndone('COMPARE.md');

    expect(state.version).toBeNull();
    expect(state.contentTick).toBe(tick + 1);
    expect(state.path, '盘上的拼写不改').toBe('compare.md');
  });

  it('停的是别的文件、或根本没开：不发信号，只重拉清单（拿掉的文件别再列着）', async () => {
    const { p, state, listCalls, files } = harness();
    files.splice(0, files.length, file('reports/q3.csv', 1)); // 服务端清单：compare.md 已经被拿掉
    p.openSaved({ path: 'reports/q3.csv' });
    await p.refreshList();
    const tick = state.contentTick;
    const calls = listCalls();

    await p.onFileUndone('compare.md');

    expect(state.contentTick).toBe(tick);
    expect(state.path).toBe('reports/q3.csv');
    expect(state.files.map((f) => f.path)).toEqual(['reports/q3.csv']);
    expect(listCalls()).toBe(calls + 1);
  });
});
