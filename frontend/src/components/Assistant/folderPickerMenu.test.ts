import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import {
  movePickerIndex,
  pickerNavTargets,
  pickerNoneChecked,
  pickerRows,
  placePickerMenu,
  type PickerFolder
} from './FolderPickerMenu.vue';

const folder = (over: Partial<PickerFolder> & { id: string; name: string }): PickerFolder => ({
  icon: null,
  pinned: false,
  archived: false,
  taskCount: 0,
  ...over
});

const folders: PickerFolder[] = [
  folder({ id: '1', name: '周会材料', taskCount: 3 }),
  folder({ id: '2', name: 'Alpha 项目', archived: true, taskCount: 2 }),
  folder({ id: '3', name: 'alpha 内部', taskCount: 0 }),
  folder({ id: '4', name: '旧归档', archived: true, taskCount: 5 })
];

describe('pickerRows 过滤与分组', () => {
  it('未归档在前、归档在后，保持各自原顺序', () => {
    const rows = pickerRows(folders, '', null);
    expect(rows.map((r) => r.folder.id)).toEqual(['1', '3', '2', '4']);
  });

  it('归档行不可点并给出原因「已归档」', () => {
    const rows = pickerRows(folders, '', null);
    const archived = rows.filter((r) => r.folder.archived);
    expect(archived).toHaveLength(2);
    for (const row of archived) {
      expect(row.disabled).toBe(true);
      expect(row.reason).toBe('已归档');
      expect(row.checked).toBe(false);
    }
    expect(rows.filter((r) => !r.folder.archived).every((r) => !r.disabled && r.reason === '')).toBe(true);
  });

  it('按项目名搜索（忽略大小写与首尾空白），不按任务数等其它字段匹配', () => {
    expect(pickerRows(folders, '  ALPHA ', null).map((r) => r.folder.id)).toEqual(['3', '2']);
    expect(pickerRows(folders, '周会', null).map((r) => r.folder.id)).toEqual(['1']);
    expect(pickerRows(folders, '3', null)).toEqual([]);
  });

  it('当前草稿项目打勾；归档项即使 id 相同也不打勾', () => {
    expect(pickerRows(folders, '', '1').find((r) => r.folder.id === '1')?.checked).toBe(true);
    expect(pickerRows(folders, '', '2').find((r) => r.folder.id === '2')?.checked).toBe(false);
  });

  it('缺省列表按空处理', () => {
    expect(pickerRows(null, '', null)).toEqual([]);
  });
});

describe('pickerNoneChecked', () => {
  it('空白草稿 / null 勾选「不在项目中工作」', () => {
    expect(pickerNoneChecked(null)).toBe(true);
    expect(pickerNoneChecked('')).toBe(true);
    expect(pickerNoneChecked('  ')).toBe(true);
  });
  it('选了项目不勾', () => {
    expect(pickerNoneChecked('123')).toBe(false);
  });
});

describe('键盘导航', () => {
  it('跳过归档行，顺序为项目 → 不在项目中工作 → 上传文件夹', () => {
    const rows = pickerRows(folders, '', null);
    expect(pickerNavTargets(rows)).toEqual([
      { kind: 'row', rowIndex: 0 },
      { kind: 'row', rowIndex: 1 },
      { kind: 'none' },
      { kind: 'upload' }
    ]);
  });

  it('↑↓ 循环移动，首尾相接', () => {
    expect(movePickerIndex(0, 1, 4)).toBe(1);
    expect(movePickerIndex(3, 1, 4)).toBe(0);
    expect(movePickerIndex(0, -1, 4)).toBe(3);
    expect(movePickerIndex(-1, 1, 4)).toBe(0);
    expect(movePickerIndex(-1, -1, 4)).toBe(3);
    expect(movePickerIndex(0, 1, 0)).toBe(-1);
  });
});

describe('placePickerMenu 位置翻转', () => {
  it('390 / 窄屏变贴底全宽面板', () => {
    const pos = placePickerMenu({ left: 10, top: 300, bottom: 330 }, { width: 390, height: 844 });
    expect(pos.placement).toBe('sheet');
    expect(pos.style).toEqual({});
  });

  it('下方空间足够 → 向下弹，宽度不超过 300 且留 8px 边距', () => {
    const pos = placePickerMenu({ left: 20, top: 100, bottom: 130 }, { width: 1200, height: 900 });
    expect(pos.placement).toBe('below');
    expect(pos.style).toEqual({ left: '20px', top: '136px', width: '300px' });
  });

  it('下方空间不够、上方够 → 向上翻', () => {
    const pos = placePickerMenu({ left: 200, top: 760, bottom: 800 }, { width: 1200, height: 900 });
    expect(pos.placement).toBe('above');
    expect(pos.style.left).toBe('200px');
    expect(pos.style.bottom).toBe('146px');
    expect(pos.style.width).toBe('300px');
  });

  it('靠近右边缘时向左收，不超出视口', () => {
    const pos = placePickerMenu({ left: 1100, top: 100, bottom: 130 }, { width: 1200, height: 900 });
    expect(pos.style.left).toBe('892px');
  });

  it('宽度窄于 320 时宽度跟随视口减 16', () => {
    const pos = placePickerMenu({ left: 20, top: 100, bottom: 130 }, { width: 700, height: 900 });
    expect(pos.style.width).toBe('300px');
    const narrow = placePickerMenu({ left: 20, top: 100, bottom: 130 }, { width: 641, height: 900 });
    expect(narrow.style.width).toBe('300px');
    expect(narrow.placement).toBe('below');
  });

  it('无 anchor 回退贴底面板', () => {
    expect(placePickerMenu(null, { width: 1200, height: 900 }).placement).toBe('sheet');
  });

  it('矮窗口上下都放不下一整张：按所选方向的实际可用空间限高（1280×620 实测底部被裁 46px）', () => {
    // 触发按钮在屏幕中部：下方 360、上方 192，都小于 420 → 仍向下弹，但最高只能到离屏底 8px
    const below = placePickerMenu({ left: 468, top: 214, bottom: 246 }, { width: 1280, height: 620 });
    expect(below.placement).toBe('below');
    expect(below.style.top).toBe('252px');
    expect(below.style.maxHeight).toBe('360px');
    // 菜单顶 + 限高 = 252 + 360 = 612 = 620 - 8（不超出视口）
    expect(252 + Number.parseInt(below.style.maxHeight!, 10)).toBe(620 - 8);
  });

  it('矮窗口上方更宽裕：向上翻时同样按上方可用空间限高（上缘离屏顶 8px）', () => {
    const above = placePickerMenu({ left: 100, top: 380, bottom: 412 }, { width: 1280, height: 620 });
    expect(above.placement).toBe('above');
    expect(above.style.maxHeight).toBe('366px');
    expect(above.style.bottom).toBe(`${620 - 380 + 6}px`);
    // 菜单底边 = 620 - 246 = 374；再减限高 366 = 8 = 上边距
    expect(620 - Number.parseInt(above.style.bottom!, 10) - Number.parseInt(above.style.maxHeight!, 10)).toBe(8);
  });

  it('空间够时不写 maxHeight（交给 CSS 的 min(420px, 100vh - 160px)），不改变原有定位', () => {
    const ok = placePickerMenu({ left: 20, top: 100, bottom: 130 }, { width: 1200, height: 900 });
    expect(ok.style).not.toHaveProperty('maxHeight');
  });
});

describe('FolderPickerMenu.vue 接线守卫', () => {
  const src = readFileSync(resolve(__dirname, 'FolderPickerMenu.vue'), 'utf8');

  it('Teleport 到 body + 固定定位 + 尺寸公式', () => {
    expect(src).toContain('<Teleport to="body">');
    expect(src).toMatch(/\.fpm \{[\s\S]{0,200}position: fixed;/);
    expect(src).toContain('width: min(300px, 100vw - 16px);');
    expect(src).toContain('max-height: min(420px, calc(100vh - 160px));');
  });

  it('可访问性：menu / menuitem / aria-checked / 搜索框阻止冒泡', () => {
    expect(src).toContain('role="menu"');
    expect(src).toContain('role="menuitem"');
    expect(src).toContain(':aria-checked="row.checked"');
    expect(src).toContain(':aria-checked="noneChecked"');
    expect(src).toContain('@keydown.stop="onSearchKeydown"');
    expect(src).toContain('placeholder="搜索项目"');
  });

  it('文案齐全且底部动作同时发 upload 与 pick(null)', () => {
    expect(src).toContain('在已有项目里新开任务');
    expect(src).toContain('没有匹配的项目，试试清空搜索');
    expect(src).toContain('清空搜索');
    expect(src).toContain('不在项目中工作（只提问）');
    expect(src).toContain('上传文件夹，创建项目并新开任务…');
    expect(src).toContain('只传副本，原目录不变 · 配额上限 50 MB');
    expect(src).toMatch(/function pickUpload\(\): void \{[\s\S]{0,120}emit\('upload'\);[\s\S]{0,80}emit\('pick', null\);/);
  });

  it('展示件：不直连共享 store、不用 v-html、有 error 重试与空搜索结果', () => {
    expect(src).not.toContain('folderWorkspace');
    expect(src).not.toContain('v-html');
    expect(src).toContain("emit('retry')");
    expect(src).toContain('row.folder.taskCount');
  });

  it('搜索只按项目名（不拼任务搜索请求）', () => {
    expect(src).not.toContain('listFolderTasks');
    expect(src).not.toContain('搜索项目或任务');
  });
});
