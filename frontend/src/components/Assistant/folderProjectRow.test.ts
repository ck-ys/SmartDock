/**
 * 项目工作区 F3（FE-3，2026-12-20）：项目行纯逻辑（node 环境）。
 * - 菜单 fixed 定位：贴按钮下方，放不下翻上方，左右夹在视口内；
 * - 上传进度文案：只在排队 / 上传中显示「上传中 X/Y」+ 百分比；其它状态不显示。
 */
import { describe, expect, it } from 'vitest';
import { placeFixedMenu, projectUploadView } from './FolderProjectRow.vue';

describe('FolderProjectRow 菜单定位 placeFixedMenu', () => {
  const viewport = { width: 1280, height: 800 };
  const size = { width: 160, height: 172 };

  it('下方放得下：贴在按钮下方 gap 处，左侧与按钮对齐', () => {
    expect(
      placeFixedMenu({ left: 40, top: 100, bottom: 132 }, viewport, size)
    ).toEqual({ left: 40, top: 136 });
  });

  it('下方放不下：翻到按钮上方', () => {
    const pos = placeFixedMenu({ left: 40, top: 700, bottom: 732 }, viewport, size);
    expect(pos.top).toBe(700 - 4 - 172);
    expect(pos.left).toBe(40);
  });

  it('右侧超出视口：向左夹回视口内', () => {
    const pos = placeFixedMenu({ left: 1260, top: 100, bottom: 132 }, viewport, size);
    expect(pos.left).toBe(1280 - 160 - 4);
  });

  it('上下都放不下：夹在视口内，不出界', () => {
    const tiny = { width: 300, height: 200 };
    const pos = placeFixedMenu({ left: 10, top: 20, bottom: 52 }, tiny, size);
    expect(pos.top).toBeGreaterThanOrEqual(4);
    expect(pos.top).toBeLessThanOrEqual(200 - 172 - 4);
    expect(pos.left).toBeGreaterThanOrEqual(4);
  });
});

describe('FolderProjectRow 上传进度文案 projectUploadView', () => {
  it('上传中：显示「上传中 2/3」与百分比', () => {
    expect(projectUploadView({ status: 'uploading', done: 2, total: 3, percent: 66.6 })).toEqual({
      label: '上传中 2/3',
      percent: 67
    });
  });

  it('排队中：同样显示「上传中 X/Y」', () => {
    expect(projectUploadView({ status: 'queued', done: 0, total: 4, percent: 0 })).toEqual({
      label: '上传中 0/4',
      percent: 0
    });
  });

  it('完成 / 失败 / 没有批次：不显示', () => {
    expect(projectUploadView({ status: 'done', done: 3, total: 3, percent: 100 })).toBeNull();
    expect(projectUploadView({ status: 'failed', done: 1, total: 3, percent: 33 })).toBeNull();
    expect(projectUploadView(null)).toBeNull();
    expect(projectUploadView(undefined)).toBeNull();
  });

  it('百分比夹在 0–100，脏数按 0', () => {
    expect(projectUploadView({ status: 'uploading', done: 1, total: 2, percent: 180 })?.percent).toBe(100);
    expect(projectUploadView({ status: 'uploading', done: 1, total: 2, percent: -5 })?.percent).toBe(0);
    expect(projectUploadView({ status: 'uploading', done: 0, total: 0, percent: Number.NaN })?.percent).toBe(0);
  });
});
