import { describe, expect, it } from 'vitest';
import {
  FINDING_ROWS,
  findingPlain,
  findingRowKey,
  rejectAdviceText,
  rejectSummaryText,
  type FindingRowKey
} from './findingPlain';

/** 工单 C §4 / F4a 列出的全部代码 + 后端当前实际代码（DECLARATIVE_TOO_LARGE） */
const ALL_CODES = [
  'SCRIPTS_NOT_EXECUTED',
  'MCP_NOT_MOUNTED',
  'HOOKS_NOT_EXECUTED',
  'BINARY_IGNORED',
  'UNKNOWN_MANIFEST_FIELD',
  'INVALID_MANIFEST_FIELD',
  'UNKNOWN_EXTENSION',
  'SKILL_NAME_MISMATCH',
  'SKILL_MIN_ROLE_INVALID',
  'ICON_TOO_LARGE',
  'ICON_INVALID',
  'BUILTIN_SKILL_KEPT',
  'PATH_TRAVERSAL',
  'ABSOLUTE_PATH',
  'PATH_BACKSLASH',
  'INVALID_PATH',
  'LINK_OR_DEVICE_FILE',
  'NESTED_ARCHIVE',
  'DUPLICATE_ENTRY',
  'ENCRYPTED_ENTRY',
  'UNSUPPORTED_COMPRESSION',
  'ZIP_SIZE_MISMATCH',
  'ZIP_CRC_MISMATCH',
  'ZIP_INVALID',
  'ARCHIVE_TOO_LARGE',
  'ENTRY_COUNT_LIMIT',
  'UNCOMPRESSED_TOO_LARGE',
  'COMPRESSION_RATIO_LIMIT',
  'MISSING_LICENSE',
  'MISSING_PLUGIN_JSON',
  'PRIVATE_FORMAT',
  'PLUGIN_JSON_INVALID',
  'INVALID_PACKAGE_ID',
  'INVALID_VERSION',
  'MISSING_MANIFEST_FIELD',
  'INVALID_EXTENSION',
  'EXTENSION_PATH_OUTSIDE',
  'HIDDEN_UNICODE',
  'SUSPECTED_SECRET',
  'DUPLICATE_EXPERT_NAME',
  'SKILL_BODY_TOO_LARGE',
  'INVALID_SKILL',
  'INVALID_EXPERT',
  'INVALID_SKILL_ID',
  'DECLARATIVE_TOO_LARGE'
] as const;

const ROWS: FindingRowKey[] = ['archive', 'path', 'license', 'script', 'mcp', 'hook', 'other'];

describe('扫描提示 → 七类大白话映射（findingPlain）', () => {
  it('七类检查清单行键齐全（六类扫描行 + 其他）', () => {
    expect(FINDING_ROWS).toEqual(['archive', 'path', 'license', 'script', 'mcp', 'hook', 'other']);
  });

  it('每个后端代码都有映射：归到合法类别 + 有大白话主句', () => {
    for (const code of ALL_CODES) {
      const m = findingPlain({ code, message: '后端原句', path: 'x' });
      expect(ROWS, code).toContain(m.row);
      expect(m.row, code).toBe(findingRowKey(code));
      expect(m.plain.length, code).toBeGreaterThan(0);
      expect(m.plain, code).not.toBe('后端原句');
      // 主句里不出现技术术语（后端原句留给「技术细节」小字）
      for (const word of ['frontmatter', 'UTF-8', 'plugin.json#', 'sha256']) {
        expect(m.plain, `${code} 主句不应出现 ${word}`).not.toContain(word);
      }
    }
  });

  it('关键代码的大白话句子与类别固定', () => {
    expect(findingPlain({ code: 'MISSING_LICENSE', message: 'raw' })).toMatchObject({
      row: 'license',
      plain: '包里没有声明许可证'
    });
    expect(findingPlain({ code: 'SCRIPTS_NOT_EXECUTED', message: 'raw' }).row).toBe('script');
    expect(findingPlain({ code: 'SCRIPTS_NOT_EXECUTED', message: 'raw' }).plain).toContain('只展示、不执行');
    expect(findingPlain({ code: 'MCP_NOT_MOUNTED', message: 'raw' })).toMatchObject({ row: 'mcp' });
    expect(findingPlain({ code: 'MCP_NOT_MOUNTED', message: 'raw' }).plain).toContain('不会挂载');
    expect(findingPlain({ code: 'HOOKS_NOT_EXECUTED', message: 'raw' }).row).toBe('hook');
    expect(findingPlain({ code: 'BINARY_IGNORED', message: 'raw' })).toMatchObject({
      row: 'other',
      plain: '包里带多余的二进制文件，已忽略，不会导入'
    });
    expect(findingPlain({ code: 'SKILL_NAME_MISMATCH', message: 'raw' }).plain).toBe('技能文件夹名与清单里的名字不一致，已按文件夹名登记');
    expect(findingPlain({ code: 'SKILL_MIN_ROLE_INVALID', message: 'raw' }).plain).toBe('技能里写的「谁能用」不是有效档位，已按成员可用处理');
    expect(findingPlain({ code: 'UNKNOWN_MANIFEST_FIELD', message: 'raw' }).plain).toBe('包清单里有系统不认识的字段，已忽略');
    expect(findingPlain({ code: 'INVALID_MANIFEST_FIELD', message: 'raw' }).plain).toBe('包清单里有字段格式不对，已忽略');
    expect(findingPlain({ code: 'ICON_TOO_LARGE', message: 'raw' }).plain).toBe('包图标超过 256 KB，已忽略');
    expect(findingPlain({ code: 'ICON_INVALID', message: 'raw' }).plain).toBe('包图标不是有效的 PNG，已忽略');
    expect(findingPlain({ code: 'PATH_TRAVERSAL', message: 'raw' }).row).toBe('path');
    expect(findingPlain({ code: 'MISSING_PLUGIN_JSON', message: 'raw' }).detail).toBe('raw');
  });

  it('技术细节保留后端原句与路径；缺 message 时给中性说明', () => {
    expect(findingPlain({ code: 'MCP_NOT_MOUNTED', message: '包含 MCP 配置', path: 'mcp.json' })).toMatchObject({
      detail: '包含 MCP 配置 · mcp.json'
    });
    expect(findingPlain({ code: 'MCP_NOT_MOUNTED', message: '', path: '' }).detail).toBe('');
    expect(findingPlain({ code: 'MCP_NOT_MOUNTED', message: '   ', path: null }).detail).toBe('');
  });

  it('未知代码不崩：归「其他」，主句原样用后端句子（空则兜底）', () => {
    expect(findingPlain({ code: 'WHATEVER_NEW_CODE', message: '未知的新提示' })).toMatchObject({
      row: 'other',
      plain: '未知的新提示',
      detail: '未知的新提示'
    });
    expect(findingPlain({ code: '', message: '' }).plain.length).toBeGreaterThan(0);
    expect(findingPlain({ code: 'WHATEVER', message: '' }).plain).toBe('扫描发现一条需要留意的提示');
    expect(findingRowKey('WHATEVER_NEW_CODE')).toBe('other');
    expect(findingRowKey('')).toBe('other');
    expect(findingRowKey(null)).toBe('other');
  });

  it('拒收总述与建议按第一条硬性问题类别生成', () => {
    expect(rejectSummaryText([{ code: 'MISSING_PLUGIN_JSON', message: '缺清单' }])).toBe('这个 ZIP 不是标准专家包：根目录没有清单文件。');
    expect(rejectSummaryText([{ code: 'PATH_TRAVERSAL', message: '越界' }])).toBe('这个 ZIP 里有放到包外面的文件，不能导入。');
    expect(rejectSummaryText([{ code: 'SUSPECTED_SECRET', message: '疑似密钥' }])).toBe('扫描发现不能放行的问题，整包不会导入。');
    expect(rejectSummaryText([])).toBe('扫描发现不能放行的问题，整包不会导入。');

    expect(rejectAdviceText([{ code: 'MISSING_PLUGIN_JSON', message: '' }])).toContain('Agent Plugins 1.1.0 标准包');
    expect(rejectAdviceText([{ code: 'ABSOLUTE_PATH', message: '' }])).toBe('请包作者去掉带 ../、绝对路径或符号链接的条目后重新打包');
    expect(rejectAdviceText([{ code: 'SUSPECTED_SECRET', message: '' }])).toBe('请包作者去掉密钥和不可见字符后重新打包');
    expect(rejectAdviceText([{ code: 'HIDDEN_UNICODE', message: '' }])).toBe('请包作者去掉密钥和不可见字符后重新打包');
    expect(rejectAdviceText([{ code: 'ZIP_INVALID', message: '' }])).toBe('请按上面的检查结果修正后重新上传');
    expect(rejectAdviceText([{ code: 'WHATEVER', message: '' }])).toBe('请按上面的检查结果修正后重新上传');
  });
});
