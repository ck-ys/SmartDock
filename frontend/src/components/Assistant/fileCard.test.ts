import { describe, expect, it } from 'vitest';
import { createSSRApp, h } from 'vue';
import { renderToString } from 'vue/server-renderer';
import FileCard from './FileCard.vue';
import {
  ARCHIVE_PREVIEW_HINT,
  countLines,
  editDiffLines,
  extOf,
  fileBadge,
  fileSubline,
  docShapeLine,
  formatBytes,
  isImagePath,
  isZipPath,
  parseFileResult,
  previewHead
} from './fileCard';

/**
 * 写文件拍板板（2026-12-04）Q9-1：对话里的文件卡（历史版本 / 预览 / 下载）＋ 它用的纯函数。
 * 卡面按板上的模拟图（q9-1 / q13-1 / q14-1）：类型角标、文件名、「新建 · 38 行 · 1.2 KB · 刚刚」
 * 或「修改 2 次 · …」、三个按钮。数字不编：行数 / 大小 / 版本都来自工具返回。
 */
const NOW = 1_765_000_000_000;

describe('文件卡的纯函数', () => {
  it('行数：按换行数，末尾带不带换行一个口径，空文件 0 行', () => {
    expect(countLines('a\nb\n')).toBe(2);
    expect(countLines('a\nb')).toBe(2);
    expect(countLines('')).toBe(0);
    expect(countLines('\n')).toBe(1);
  });

  it('大小：B / KB / MB，一位小数，够整才去小数', () => {
    expect(formatBytes(512)).toBe('512 B');
    expect(formatBytes(1024)).toBe('1.0 KB');
    expect(formatBytes(1229)).toBe('1.2 KB');
    expect(formatBytes(3 * 1024 * 1024)).toBe('3.0 MB');
  });

  it('扩展名与角标', () => {
    expect(extOf('reports/q3.JSON')).toBe('json');
    expect(extOf('README')).toBe('');
    expect(fileBadge('md')).toBe('MD');
    expect(fileBadge('csv')).toBe('CSV');
  });

  it('副标题：第 1 版是「新建」，之后是「修改 N 次」', () => {
    expect(fileSubline(1, 38, 1229, NOW, NOW)).toBe('新建 · 38 行 · 1.2 KB · 刚刚');
    expect(fileSubline(3, 38, 1229, NOW, NOW)).toBe('修改 2 次 · 38 行 · 1.2 KB · 刚刚');
  });

  it('预览标题：超过 6 行说「前 6 行」，不足说「全文」', () => {
    expect(previewHead(38, 6)).toBe('预览 · 前 6 行（共 38 行）');
    expect(previewHead(5, 5)).toBe('预览 · 全文（共 5 行）');
    expect(previewHead(6, 6)).toBe('预览 · 全文（共 6 行）');
  });

  it('改文件的差异行：一行一条，前面带 − / ＋', () => {
    expect(editDiffLines('销售额下降', '销售额上升')).toEqual(['- 销售额下降', '+ 销售额上升']);
  });

  it('工具返回 → 文件卡数据：不是写文件的结果就不认', () => {
    const ok = parseFileResult('{"ok":true,"path":"compare.md","name":"compare.md","bytes":1229,"lines":38,"version":1}');
    expect(ok).toMatchObject({ path: 'compare.md', bytes: 1229, lines: 38, version: 1 });
    // 框架会把字符串结果再包一层 JSON 字符串（parseToolJson 的双层形态）
    const wrapped = parseFileResult(JSON.stringify(JSON.stringify({ ok: true, path: 'a.md', lines: 1, bytes: 1, version: 1 })));
    expect(wrapped?.path).toBe('a.md');
    expect(parseFileResult('{"ok":false,"message":"写入失败"}')).toBeNull();
    expect(parseFileResult('读取失败：不是文件')).toBeNull();
  });
});

describe('文件卡的渲染', () => {
  async function html(props: Record<string, unknown>): Promise<string> {
    const app = createSSRApp({ render: () => h(FileCard, props as never) });
    return renderToString(app);
  }

  it('第 1 版：角标、文件名、「新建 · 38 行 · 1.2 KB · 刚刚」、三个按钮', async () => {
    const out = await html({ path: 'compare.md', version: 1, lines: 38, bytes: 1229, writtenAt: Date.now() });
    expect(out).toContain('MD');
    expect(out).toContain('compare.md');
    expect(out).toContain('新建 · 38 行 · 1.2 KB · 刚刚');
    expect(out).toContain('历史版本 1');
    expect(out).toContain('预览');
    expect(out).toContain('下载');
  });

  it('第 3 版：「修改 2 次」、按钮写「历史版本 3」', async () => {
    const out = await html({ path: 'compare.md', version: 3, lines: 38, bytes: 1229, writtenAt: Date.now() });
    expect(out).toContain('修改 2 次 · 38 行 · 1.2 KB · 刚刚');
    expect(out).toContain('历史版本 3');
  });

  it('子目录里的文件：名字只显示文件名，标题里带完整路径', async () => {
    const out = await html({ path: 'reports/q3-总结.csv', version: 1, lines: 3, bytes: 4096, writtenAt: Date.now() });
    expect(out).toContain('q3-总结.csv');
    expect(out).toContain('title="reports/q3-总结.csv"');
    expect(out).toContain('CSV');
  });
});

describe('文档的形状行（写文件总板 v1.2 Q1-2 / Q9-1，2026-12-06）', () => {
  it('Excel：几张表、第一张几行几列（表头那行也算）', () => {
    expect(docShapeLine({ sheets: [{ rows: 186, cols: 12 }] })).toBe('1 张工作表 · 186 行 × 12 列');
    expect(docShapeLine({ sheets: [{ rows: 3, cols: 5 }, { rows: 9, cols: 2 }, { rows: 1, cols: 1 }] })).toBe(
      '3 张工作表 · 3 行 × 5 列（共 3 张表）'
    );
  });

  it('Word / PPT / PDF：段落 / 页', () => {
    expect(docShapeLine({ paragraphs: 23 })).toBe('23 段');
    expect(docShapeLine({ slides: 12 })).toBe('12 页幻灯片');
    expect(docShapeLine({ pages: 8 })).toBe('8 页');
  });

  it('算不出来（note / 空形状）：空串——不瞎编数字', () => {
    expect(docShapeLine(null)).toBe('');
    expect(docShapeLine({})).toBe('');
    expect(docShapeLine({ note: '整本太大，形状没算出来' })).toBe('');
  });

  it('文档的结果卡不写「0 行」（行数是文本文件的概念）', () => {
    expect(fileSubline(1, 0, 43008, NOW, NOW)).toBe('新建 · 42.0 KB · 刚刚');
    expect(fileSubline(2, 38, 1229, NOW, NOW)).toBe('修改 1 次 · 38 行 · 1.2 KB · 刚刚');
  });
});

/** 预览页重做 Q8-3（2026-12-07）：图片路径判据与后端 WorkspacePaths.IMAGE_EXTENSIONS 同一份 */
describe('isImagePath（Q8-3）', () => {
  it('认 png / jpg / jpeg，大小写与子目录都行', () => {
    expect(isImagePath('架构图.png')).toBe(true);
    expect(isImagePath('pics/截图.JPG')).toBe(true);
    expect(isImagePath('a.jpeg')).toBe(true);
  });

  it('svg / gif / md / 无后缀都不算图片（后端白名单不收它们）', () => {
    expect(isImagePath('图.svg')).toBe(false);
    expect(isImagePath('动图.gif')).toBe(false);
    expect(isImagePath('说明.md')).toBe(false);
    expect(isImagePath('无后缀')).toBe(false);
  });
});

/** W3c / 运行环境板裁定 10（2026-12-08）：压缩包判据与预览区那句话 */
describe('isZipPath / ARCHIVE_PREVIEW_HINT（W3c）', () => {
  it('认 zip（大小写与子目录都行），py / rar / 无后缀不算', () => {
    expect(isZipPath('打包.zip')).toBe(true);
    expect(isZipPath('归档/报表.ZIP')).toBe(true);
    expect(isZipPath('script.py')).toBe(false);
    expect(isZipPath('包.rar')).toBe(false);
    expect(isZipPath('无后缀')).toBe(false);
  });

  it('预览区只给这一句人话（下载按钮由预览区自己画）', () => {
    expect(ARCHIVE_PREVIEW_HINT).toBe('压缩包不能在这里预览，下载后解开看');
  });
});
