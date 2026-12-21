/**
 * 「选一个文件夹，只上传副本」的挑选规则（写文件总板 v1.2 Q13-1）。
 *
 * 板上原文：相对路径最多 3 层、隐藏文件 / 符号链接跳过、每会话最多 50 MB。浏览器的文件夹选择
 * 拿不到符号链接，所以这里只考：隐藏 / 层级 / 类型 / 单个太大 / 加起来超过会话配额。
 */
import { describe, expect, it } from 'vitest';
import {
  FILE_MAX_BYTES,
  SERVED_HINT,
  SESSION_MAX_BYTES,
  asFlatFile,
  flattenName,
  folderUploadSummary,
  planFolderUpload,
  validateFolderUploadFile,
  type PickedEntry
} from './sessionFolderUpload';

const KB = 1024;

describe('planFolderUpload', () => {
  it('正常文件夹：拍平成文件名（会话文件夹不分目录），并累计总量', () => {
    const plan = planFolderUpload([
      { relPath: '项目/说明.md', size: 2 * KB },
      { relPath: '项目/表格/季度.xlsx', size: 3 * KB }
    ]);
    expect(plan.files).toEqual(['说明.md', '季度.xlsx']);
    expect(plan.rejected).toEqual([]);
    expect(plan.totalBytes).toBe(5 * KB);
  });

  it('隐藏文件 / 隐藏文件夹整枝跳过', () => {
    const plan = planFolderUpload([
      { relPath: '.env.txt', size: KB },
      { relPath: '.git/config.json', size: KB },
      { relPath: '正常.md', size: KB }
    ]);
    expect(plan.files).toEqual(['正常.md']);
    expect(plan.rejected.map((r) => r.relPath)).toEqual(['.env.txt', '.git/config.json']);
    expect(plan.rejected[0].reason).toContain('隐藏');
  });

  it('层级：最多 3 层，第 4 层跳过', () => {
    const plan = planFolderUpload([
      { relPath: 'a/b/c.md', size: KB },
      { relPath: 'a/b/c/d.md', size: KB }
    ]);
    expect(plan.files).toEqual(['c.md']);
    expect(plan.rejected).toHaveLength(1);
    expect(plan.rejected[0].reason).toContain('层级太深');
  });

  it('类型不收的跳过（话里带扩展名）；图片收（后端 WorkspacePaths 已放行 png/jpg/jpeg，2026-12-08 W5 回修）', () => {
    const plan = planFolderUpload([
      { relPath: 'run.js', size: KB },
      { relPath: 'image.png', size: KB },
      { relPath: '无扩展名', size: KB }
    ]);
    expect(plan.files).toEqual(['image.png']);
    expect(plan.rejected.map((r) => r.reason)).toEqual([
      '.js 不是会话文件夹收的类型。只支持纯文本（csv / json / md / py / txt）、文档（docx / pdf / ppt / pptx / xlsx）、图片（jpeg / jpg / png）和压缩包（zip）',
      '没有扩展名'
    ]);
  });

  it('单个超过 10 MB 的跳过', () => {
    const plan = planFolderUpload([{ relPath: '大表.xlsx', size: FILE_MAX_BYTES + 1 }]);
    expect(plan.files).toEqual([]);
    expect(plan.rejected[0].reason).toContain('10 MB');
  });

  it('不同子目录里的同名文件：只留先出现的那个，后面的跳过并说清（第二轮多审代 m4 席 P2-2）', () => {
    // 拍平后都叫 report.md——两个都传的话，第二个会把第一个顶成「同一文件的第 2 版」，用户以为传了两份
    const plan = planFolderUpload([
      { relPath: '上半年/report.md', size: 2 * KB },
      { relPath: '下半年/report.md', size: 3 * KB },
      { relPath: '附件/REPORT.md', size: KB },
      { relPath: '下半年/说明.md', size: KB }
    ]);
    expect(plan.files).toEqual(['report.md', '说明.md']);
    expect(plan.rejected.map((r) => r.relPath)).toEqual(['下半年/report.md', '附件/REPORT.md']);
    expect(plan.rejected[0].reason).toContain('同名');
    expect(plan.accepted.map((e) => e.relPath)).toEqual(['上半年/report.md', '下半年/说明.md']);
    expect(plan.totalBytes, '被跳过的不占配额').toBe(3 * KB);
    expect(folderUploadSummary(plan)).toBe('已传 2 个文件（3 KB）到本会话文件夹；跳过 2 个：' + plan.rejected[0].reason);
  });

  it('加起来超过 50 MB：前面的照传，放不下的后面跳过并说清', () => {
    // 每个 9 MB（单文件上限 10 MB 之内）：5 个正好 45 MB，第 6 个会顶到 54 MB → 只拦第 6 个
    const each = 9 * 1024 * KB;
    const entries = Array.from({ length: 6 }, (_, i) => ({ relPath: `f${i + 1}.md`, size: each }));
    const plan = planFolderUpload(entries);
    expect(plan.files).toEqual(['f1.md', 'f2.md', 'f3.md', 'f4.md', 'f5.md']);
    expect(plan.rejected).toHaveLength(1);
    expect(plan.rejected[0].relPath).toBe('f6.md');
    expect(plan.rejected[0].reason).toContain('50 MB');
    expect(plan.totalBytes).toBe(5 * each);
    expect(5 * each).toBeLessThan(SESSION_MAX_BYTES);
    expect(6 * each).toBeGreaterThan(SESSION_MAX_BYTES);
  });

  it('会话已经用掉一部分：按「还剩多少」摆配额（预检传剩余量，不传就按整会话 50 MB）', () => {
    const plan = planFolderUpload(
      [
        { relPath: 'a.md', size: 8 * 1024 * KB },
        { relPath: 'b.md', size: 8 * 1024 * KB }
      ],
      10 * 1024 * KB // 只剩 10 MB
    );
    expect(plan.files).toEqual(['a.md']);
    expect(plan.rejected).toHaveLength(1);
    expect(plan.rejected[0].reason).toContain('还剩 10 MB');
  });

  it('放进项目时（项目工作区上传弹框）：跳过原因里说「项目」不说「会话」；不传第三个参数仍是「会话」', () => {
    // 2026-12-20 F8 真机：项目上传弹框标题写「项目名称」、摘要写「配额上限 50 MB」，跳过原因却写「这个会话的文件放不下了」
    const each = 9 * 1024 * KB;
    const over = Array.from({ length: 6 }, (_, i) => ({ relPath: `f${i + 1}.md`, size: each }));
    expect(planFolderUpload(over, undefined, '项目').rejected[0].reason).toBe('这个项目的文件放不下了（每个项目最多 50 MB）');
    expect(planFolderUpload([{ relPath: 'a.md', size: 8 * 1024 * KB }, { relPath: 'b.md', size: 8 * 1024 * KB }], 10 * 1024 * KB, '项目').rejected[0].reason).toBe(
      '这个项目的文件放不下了（每个项目最多 50 MB，还剩 10 MB）'
    );
    expect(planFolderUpload([{ relPath: 'tool.exe', size: KB }], undefined, '项目').rejected[0].reason).toBe(`.exe 不是项目文件夹收的类型。${SERVED_HINT}`);
    expect(planFolderUpload([{ relPath: 'a/x.md', size: KB }, { relPath: 'b/x.md', size: KB }], undefined, '项目').rejected[0].reason).toBe(
      '和另一个文件同名（项目文件夹不分目录，只留了先出现的那个）'
    );
    // 不传：老会话文件夹的话术一个字不变
    expect(planFolderUpload(over).rejected[0].reason).toBe('这个会话的文件放不下了（每个会话最多 50 MB）');
  });

  it('被接收的条目按原对象带出来（调用方还要拿它去真上传，不能只留文件名）', () => {
    const keep = { relPath: 'x/说明.md', size: KB };
    const plan = planFolderUpload([{ relPath: 'y.md', size: KB }, keep]);
    expect(plan.accepted).toEqual([{ relPath: 'y.md', size: KB }, keep]);
    expect(plan.accepted[1]).toBe(keep);
  });

  it('flattenName / 结果一句话', () => {
    expect(flattenName('报表\\2026\\年度.xlsx')).toBe('年度.xlsx');
    expect(flattenName('单文件.md')).toBe('单文件.md');

    const plan = planFolderUpload([
      { relPath: 'a.md', size: 2 * KB },
      { relPath: '.hidden.md', size: KB },
      { relPath: 'x.rar', size: KB }
    ]);
    const text = folderUploadSummary(plan);
    expect(text).toContain('已传 1 个文件');
    expect(text).toContain('跳过 2 个');
    expect(text).toContain('隐藏');
    expect(folderUploadSummary(planFolderUpload([]))).toBe('这个文件夹里没有可传的文件');
  });

  it('asFlatFile：目录选择的 File 带相对路径（multipart filename 会带目录 → 后端 400）时，包成只留文件名的新 File', async () => {
    const raw = new File(['x'], 'notes.md', { type: 'text/markdown' });
    Object.defineProperty(raw, 'webkitRelativePath', { value: '图标验收资料/notes.md' });
    const flat = asFlatFile(raw, '图标验收资料/notes.md');
    expect(flat).not.toBe(raw);
    expect(flat.name).toBe('notes.md');
    expect((flat as File & { webkitRelativePath?: string }).webkitRelativePath).toBeUndefined();
    expect(flat.type).toBe('text/markdown');
    expect(await flat.text()).toBe('x');

    const plain = new File(['y'], 'a.md');
    expect(asFlatFile(plain, 'a.md')).toBe(plain);
    expect(asFlatFile(new File(['z'], 'x.md'), 'dir/sub/y.md').name).toBe('y.md');
  });

  it('validateFolderUploadFile：会话文件夹按 SERVED_EXT 收（md/csv/json/py/zip…），单个超 10 MB 拒', () => {
    expect(validateFolderUploadFile({ name: 'notes.md', size: 10 })).toEqual({ ok: true });
    expect(validateFolderUploadFile({ name: 'pack.zip', size: 10 }).ok).toBe(true);
    const bad = validateFolderUploadFile({ name: 'tool.exe', size: 10 });
    expect(bad.ok).toBe(false);
    expect((bad as { message?: string }).message || '').toContain('.exe 不是会话文件夹收的类型');
    expect(validateFolderUploadFile({ name: 'big.md', size: 10 * 1024 * 1024 + 1 })).toEqual({
      ok: false,
      kind: 'oversize',
      message: '单个文件超过 10 MB'
    });
  });

  it('W3c（裁定 10）：脚本 .py 和压缩包 .zip 收；.rar 拒且话术与后端 SERVED_HINT 逐字一致', () => {
    const plan = planFolderUpload([
      { relPath: 'script.py', size: KB },
      { relPath: '打包.zip', size: 3 * KB },
      { relPath: '包.rar', size: KB }
    ]);
    expect(plan.files).toEqual(['script.py', '打包.zip']);
    expect(plan.rejected).toHaveLength(1);
    expect(plan.rejected[0].relPath).toBe('包.rar');
    expect(plan.rejected[0].reason).toBe(`.rar 不是会话文件夹收的类型。${SERVED_HINT}`);
  });
});
