/**
 * 项目工作区 F1：文件栏强制刷新（契约 §6 filePanel.refreshList({force}) / 计划 F5）。
 * 守：上传完成后强制刷新能让新文件立刻出现；追加后不因为「已加载过」显示旧清单；
 * 旧的默认行为（在途合并、已加载过 openList 不重拉）保持不变。
 */
import { describe, expect, it } from 'vitest';
import { createFilePanelState } from './filePanel';
import type { WorkspaceFileVo } from '@/api/smartdock/assistant/workspaceFile';

function file(path: string, version = 1): WorkspaceFileVo {
  return {
    path,
    name: path.split('/').pop() ?? path,
    ext: 'md',
    bytes: 20,
    lines: 2,
    version,
    modifiedAt: Date.now()
  };
}

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
  }
}

interface Pending {
  resolve: (files: WorkspaceFileVo[]) => void;
  reject: (err: unknown) => void;
}

function gatedPanel() {
  const pending: Pending[] = [];
  const p = createFilePanelState({
    list: () =>
      new Promise<WorkspaceFileVo[]>((resolve, reject) => {
        pending.push({ resolve, reject });
      })
  });
  return { p, pending, calls: () => pending.length };
}

describe('filePanel：强制刷新（上传完成后新文件立刻出现）', () => {
  it('清单已加载过：refreshList({force:true}) 再拉一次，新上传的文件立刻进清单', async () => {
    let serverFiles = [file('old.md')];
    let calls = 0;
    const p = createFilePanelState({
      list: async () => {
        calls++;
        return serverFiles.slice();
      }
    });
    p.setThread('t1');
    await p.refreshList();
    expect(p.state.listLoaded).toBe(true);
    expect(p.state.files.map((f) => f.path)).toEqual(['old.md']);

    serverFiles = [file('old.md'), file('uploaded.md')];
    await p.refreshList({ force: true });
    expect(calls).toBe(2);
    expect(p.state.files.map((f) => f.path)).toEqual(['old.md', 'uploaded.md']);
  });

  it('强制刷新不等在途请求：另发一次请求，旧的迟到结果不覆盖新清单', async () => {
    const g = gatedPanel();
    g.p.setThread('t1');
    expect(g.calls()).toBe(1);

    const forced = g.p.refreshList({ force: true });
    expect(g.calls()).toBe(2);

    // 新请求先回：带新上传的文件
    g.pending[1].resolve([file('old.md'), file('new.md')]);
    await forced;
    expect(g.p.state.files.map((f) => f.path)).toEqual(['old.md', 'new.md']);
    expect(g.p.state.listLoaded).toBe(true);

    // 旧请求后回：还是追加之前的样子，必须丢弃
    g.pending[0].resolve([file('old.md')]);
    await flush();
    expect(g.p.state.files.map((f) => f.path)).toEqual(['old.md', 'new.md']);
    expect(g.p.state.listLoaded).toBe(true);
  });

  it('旧的在途请求失败也不覆盖新结果（不把 listLoaded / listError 打回去）', async () => {
    const g = gatedPanel();
    g.p.setThread('t1');
    const forced = g.p.refreshList({ force: true });

    g.pending[1].resolve([file('new.md')]);
    await forced;
    g.pending[0].reject(new Error('old failed'));
    await flush();

    expect(g.p.state.listLoaded).toBe(true);
    expect(g.p.state.listError).toBe('');
    expect(g.p.state.files.map((f) => f.path)).toEqual(['new.md']);
  });

  it('强制刷新失败时照实报错，不算已加载', async () => {
    let fail = false;
    const p = createFilePanelState({
      list: async () => {
        if (fail) {
          throw { response: { status: 500, data: { code: 500, msg: '文件清单暂时读不到' } } };
        }
        return [file('old.md')];
      }
    });
    p.setThread('t1');
    await p.refreshList();
    fail = true;
    await p.refreshList({ force: true });
    expect(p.state.listLoaded).toBe(false);
    expect(p.state.listError).toBe('文件清单暂时读不到');
  });

  it('默认 refreshList()（不带 force）仍合并在途请求：不重复发、结果一致', async () => {
    const g = gatedPanel();
    g.p.setThread('t1');
    const a = g.p.refreshList();
    const b = g.p.refreshList();
    expect(g.calls()).toBe(1);
    g.pending[0].resolve([file('a.md')]);
    await Promise.all([a, b]);
    expect(g.p.state.files.map((f) => f.path)).toEqual(['a.md']);
  });
});

describe('filePanel：openList 与「已加载过」', () => {
  it('openList() 默认保持旧行为：清单已加载过就不再发请求', async () => {
    let calls = 0;
    const p = createFilePanelState({
      list: async () => {
        calls++;
        return [file('old.md')];
      }
    });
    p.setThread('t1');
    await p.refreshList();
    expect(calls).toBe(1);
    p.openList();
    await flush();
    expect(calls).toBe(1);
    expect(p.state.open).toBe(true);
    expect(p.state.mode).toBe('list');
  });

  it('openList({force:true}) 即使已加载过也重拉，追加后的新文件不再显示旧清单', async () => {
    let serverFiles = [file('old.md')];
    let calls = 0;
    const p = createFilePanelState({
      list: async () => {
        calls++;
        return serverFiles.slice();
      }
    });
    p.setThread('t1');
    await p.refreshList();
    p.close();

    // 追加上传完成：服务端清单多了一份
    serverFiles = [file('old.md'), file('appended.md')];
    p.openList({ force: true });
    expect(p.state.open).toBe(true);
    expect(p.state.mode).toBe('list');
    await flush();

    expect(calls).toBe(2);
    expect(p.state.files.map((f) => f.path)).toEqual(['old.md', 'appended.md']);
  });

  it('openList() 在还没加载过时照常拉清单；openList({force:true}) 也照常拉', async () => {
    let calls = 0;
    const p = createFilePanelState({
      list: async () => {
        calls++;
        return [file('first.md')];
      }
    });
    p.setThread('t1', { eagerList: false });
    expect(calls).toBe(0);
    p.openList();
    await flush();
    expect(calls).toBe(1);
    expect(p.state.files.map((f) => f.path)).toEqual(['first.md']);

    p.setThread('t2', { eagerList: false });
    p.openList({ force: true });
    await flush();
    expect(calls).toBe(2);
    expect(p.state.files.map((f) => f.path)).toEqual(['first.md']);
  });
});
