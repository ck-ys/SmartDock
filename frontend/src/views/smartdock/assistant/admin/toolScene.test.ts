import { describe, expect, it } from 'vitest';
import {
  SCENE_TOOLS,
  SCENES,
  SCENE_HIDDEN,
  sceneRows,
  type SceneKey
} from './toolScene';

/**
 * 工具面按场景裁剪（运行环境与文档工具链板 R4-1，2026-12-08）——前端镜像对账：
 *
 * 数据真源在后端 ToolScenePolicy（GET /assistant/admin/tool-scene 下发 given/hidden/why），
 * 这份本地镜像与后端同一份词表。单测钉三件事：
 *   ① 三档的 given ∪ hidden 必须等于后端 allToolNames()（23 项，不掉工具）；
 *   ② 每个工具的中文名不空（照 TOOL_META 中文名）；
 *   ③ 不给的工具 why 逐条非空（管理页照原话摆，前端不自己编）。
 */
describe('工具面（按场景裁剪）前端镜像', () => {
  const ALL = SCENE_TOOLS.map((t) => t.name);

  it('三档的 given ∪ hidden 都等于 23 项全量（不掉工具）', () => {
    expect(ALL.length).toBe(23);
    for (const scene of SCENES.map((s) => s.key) as SceneKey[]) {
      const rows = sceneRows(scene);
      expect(rows.length).toBe(23);
      const given = rows.filter((r) => r.given).map((r) => r.name);
      const hidden = rows.filter((r) => !r.given).map((r) => r.name);
      expect([...given, ...hidden].sort()).toEqual([...ALL].sort());
      expect(new Set(given).size + new Set(hidden).size).toBe(23);
      // hidden 与镜像词表一致（后端 ToolScenePolicy 同一份，改两边都要同批）
      expect(hidden.sort()).toEqual([...SCENE_HIDDEN[scene]].sort());
    }
  });

  it('纯聊天档 given 不含任何执行 / 写类', () => {
    const given = sceneRows('chat').filter((r) => r.given).map((r) => r.name);
    for (const name of ['execute', 'job_output', 'doc_toolbox', 'convert_document', 'write_file', 'edit_file',
      'list_files', 'read_file', 'grep_files', 'glob_files', 'read_attachment']) {
      expect(given).not.toContain(name);
    }
  });

  it('手头有文件档 write_file 回来、execute 与 job_output 仍不给', () => {
    const rows = sceneRows('files');
    expect(rows.find((r) => r.name === 'write_file')?.given).toBe(true);
    expect(rows.find((r) => r.name === 'execute')?.given).toBe(false);
    expect(rows.find((r) => r.name === 'job_output')?.given).toBe(false);
  });

  it('要跑脚本档全给', () => {
    for (const r of sceneRows('script')) {
      expect(r.given).toBe(true);
    }
  });

  it('knowledge_search 是第 2 项（紧跟 web_search，与后端 ToolRegistry.SPECS 同序）且三档都给', () => {
    expect(ALL[0]).toBe('web_search');
    expect(ALL[1]).toBe('knowledge_search');
    const row = SCENE_TOOLS.find((t) => t.name === 'knowledge_search');
    expect(row?.displayName).toBe('查询知识库');
    expect(row?.category).toBe('查询');
    for (const scene of SCENES.map((s) => s.key) as SceneKey[]) {
      expect(sceneRows(scene).find((r) => r.name === 'knowledge_search')?.given).toBe(true);
    }
  });

  it('每个工具的中文名不空（照 TOOL_META）', () => {
    for (const t of SCENE_TOOLS) {
      expect(t.displayName.trim().length).toBeGreaterThan(0);
      expect(t.name.trim().length).toBeGreaterThan(0);
    }
  });

  it('不给的工具 why 逐条非空，且行里只挂不给的', () => {
    for (const scene of SCENES.map((s) => s.key) as SceneKey[]) {
      for (const r of sceneRows(scene)) {
        if (!r.given) {
          expect(r.why.trim().length).toBeGreaterThan(0);
        } else {
          expect(r.why).toBe('');
        }
      }
    }
  });

  it('三档场景按钮的档名与人话标题齐全', () => {
    expect(SCENES.map((s) => s.key)).toEqual(['chat', 'files', 'script']);
    for (const s of SCENES) {
      expect(s.label.trim().length).toBeGreaterThan(0);
    }
  });
});
