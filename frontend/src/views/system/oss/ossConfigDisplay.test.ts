/**
 * Q4.11 OSS 配置列表中文标签 + Q7.1 文件管理 / 文件配置手机档横滑提示。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { ossAccessPolicyLabel } from './ossConfigDisplay';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const configPage = fs.readFileSync(path.join(HERE, 'config.vue'), 'utf8').replace(/\r\n/g, '\n');
const indexPage = fs.readFileSync(path.join(HERE, 'index.vue'), 'utf8').replace(/\r\n/g, '\n');

describe('Q4.11 OSS 桶权限类型中文', () => {
  it('0/1/2 分别显示私有读 / 公开读 / 自定义，未知值保留原文', () => {
    expect(ossAccessPolicyLabel('0')).toBe('私有读');
    expect(ossAccessPolicyLabel('1')).toBe('公开读');
    expect(ossAccessPolicyLabel('2')).toBe('自定义');
    expect(ossAccessPolicyLabel('')).toBe('—');
    expect(ossAccessPolicyLabel('9')).toBe('9');
  });
});

describe('Q4.11 OSS 配置列表与表单标签', () => {
  it('不再有配置key / 访问站点 / accessKey / secretKey / 桶权限类型 等原始标签', () => {
    for (const raw of [
      'label="配置key"',
      'label="访问站点"',
      'label="桶权限类型"',
      'label="accessKey"',
      'label="secretKey"',
      '>private</el-radio>',
      '>public</el-radio>',
      '>custom</el-radio>'
    ]) {
      expect(configPage, `不应再出现 ${raw}`).not.toContain(raw);
    }
  });

  it('列表与表单使用中文标签与「公开读 / 私有读 / 自定义」', () => {
    for (const label of ['配置标识', '访问地址', '存储桶', '路径前缀', '区域', '访问权限', '公开读', '私有读', '自定义']) {
      expect(configPage, `缺少中文标签 ${label}`).toContain(label);
    }
    expect(configPage).toContain('访问密钥 ID');
    expect(configPage).toContain('访问密钥');
    expect(configPage).toContain('ossAccessPolicyLabel(scope.row.accessPolicy)');
  });
});

describe('Q7.1 文件管理 / 文件配置 390 横滑提示', () => {
  it('文件配置表格有统一横滑提示与右侧渐隐', () => {
    expect(configPage).toContain('mobile-scroll-hint');
    expect(configPage).toContain('← 左右滑动查看全部列 →');
    expect(configPage).toContain('mobile-table-fade');
  });

  it('文件管理表格有统一横滑提示与右侧渐隐', () => {
    expect(indexPage).toContain('mobile-scroll-hint');
    expect(indexPage).toContain('← 左右滑动查看全部列 →');
    expect(indexPage).toContain('mobile-table-fade');
  });
});
