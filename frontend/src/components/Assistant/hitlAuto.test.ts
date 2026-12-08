import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { ALWAYS_ASK_TOOLS, autoResolveAllowed } from './hitlAuto';

/**
 * 写文件拍板板（2026-12-04）Q7-1「写文件永远弹卡」的前端一半。
 *
 * 前端有一道「替你点确认」（useAssistant 的 autoOk）：档位是全自动、或者你勾过「本会话内同类
 * 不再确认」时，它会自动点确认。只靠后端发卡挡不住全自动档——所以名单里的工具要在 autoOk
 * 这一关被跳过。名单与后端 ToolRegistryGuardTest 的「每次都问」名单同源，两边各守一头。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('不自动放行名单：写文件三件 + 文档工具箱 + 运行脚本', () => {
  it('名单与后端 ToolRegistryGuardTest 同源（多一个少一个都红）', () => {
    expect([...ALWAYS_ASK_TOOLS].sort()).toEqual(['doc_toolbox', 'edit_file', 'execute', 'list_files', 'write_file']);
  });

  it('名单里的工具不许被「替你点确认」放行', () => {
    for (const tool of ALWAYS_ASK_TOOLS) {
      expect(autoResolveAllowed(tool), tool).toBe(false);
    }
  });

  it('名单外的工具照旧（由档位和已确认记录决定）', () => {
    for (const tool of ['act_remind', 'act_forward', 'web_search', 'save_memory', 'read_file', 'ask_user']) {
      expect(autoResolveAllowed(tool), tool).toBe(true);
    }
  });

  it('名字拿不到（既没有 toolName 也没有 reason）：不替你点——证明不了它不是写文件（多审 3 席 fail-open 边界）', () => {
    expect(autoResolveAllowed(undefined)).toBe(false);
    expect(autoResolveAllowed('')).toBe(false);
    expect(autoResolveAllowed(undefined, undefined)).toBe(false);
    expect(autoResolveAllowed(undefined, '')).toBe(false);
  });

  it('卡上没带 toolName 时按 reason 认工具：reason 是写文件三件 → 不放行；是别的 → 照旧', () => {
    for (const tool of ALWAYS_ASK_TOOLS) {
      expect(autoResolveAllowed(undefined, tool), tool).toBe(false);
    }
    expect(autoResolveAllowed(undefined, 'act_remind')).toBe(true);
    expect(autoResolveAllowed(undefined, '确认执行')).toBe(true);
    // 两个都有：toolName 说了算
    expect(autoResolveAllowed('read_file', 'write_file')).toBe(true);
    expect(autoResolveAllowed('write_file', 'read_file')).toBe(false);
  });

  it('useAssistant 的 autoOk 真的接上了这道闸（源码守卫：函数存在但没接上等于没做；写成取反 / 或 同样红）', () => {
    const src = fs.readFileSync(path.resolve(HERE, 'useAssistant.ts'), 'utf8');
    const start = src.indexOf('const autoOk =');
    expect(start, '找不到 autoOk 定义').toBeGreaterThan(-1);
    const use = src.indexOf("if (result === 'finished' && autoOk)", start);
    expect(use, '找不到 autoOk 的使用处').toBeGreaterThan(start);
    const definition = src.slice(start, use);
    // 必须是「且」链上的一环（前面紧挨 &&、中间没有取反；夹几行注释可以），toolName 和 reason 都要传
    expect(definition).toMatch(/&&\s*(?:\/\/[^\n]*\n\s*)*autoResolveAllowed\(lastTurn\.hitl\.toolName,\s*lastTurn\.hitl\.reason\)\s*&&/);
  });
});
