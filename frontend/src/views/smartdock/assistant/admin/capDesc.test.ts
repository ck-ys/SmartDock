import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = fs.readFileSync(path.resolve(HERE, 'index.vue'), 'utf8');

/**
 * 写文件拍板板（2026-12-04）Q3-2：管理页「能力」要能看见写文件 / 改文件 / 列目录三行，
 * 且每行要有一句人话说明。说明写在前端 CAP_DESC 表里（平台工具不走红框备注），
 * 漏登记的后果是页面显示「这项能力没有额外说明。」（2026-12-04 活体行 18 抓到）。
 */
describe('管理页能力表：写文件三件有一句话说明', () => {
  const block = SRC.match(/const CAP_DESC: Record<string, string> = \{([\s\S]*?)\n\};/);

  it('CAP_DESC 表存在', () => {
    expect(block, '找到 CAP_DESC 常量表').not.toBeNull();
  });

  /**
   * 写文件总板 v1.2（2026-12-05）Q6-1：文档工具箱「每次都问」，管理页能力表也得有一句人话说明。
   */
  it.each(['write_file', 'edit_file', 'list_files', 'doc_toolbox'])('%s 在 CAP_DESC 里登记了说明', (tool) => {
    expect(block![1]).toMatch(new RegExp(`^\\s*${tool}:\\s*'[^']{8,}'`, 'm'));
  });

  /**
   * 写文件总板 v1.2（2026-12-05）Q3-2：读文件 / 搜内容 / 找文件三件也登记说明；
   * read_file 换了官方底座，说明不能再写「只回读归档」——它也读本会话文件夹里的文件。
   */
  it.each(['read_file', 'grep_files', 'glob_files'])('%s 在 CAP_DESC 里登记了说明', (tool) => {
    expect(block![1]).toMatch(new RegExp(`^\\s*${tool}:\\s*'[^']{8,}'`, 'm'));
  });

  it('read_file 的说明写的是现在的工作范围（读本会话文件夹），不是旧话「只回读归档」', () => {
    const line = block![1].split('\n').find((l) => /^\s*read_file:/.test(l)) ?? '';
    expect(line).toContain('本会话文件夹');
    expect(line).not.toContain('回读助手工作区');
  });
});
