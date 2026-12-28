/**
 * Q7 手机档用户管理接线守卫：
 * 卡片角色标签 + 选择模式（取消 / 全选）+ 受保护用户不可勾 + 底部批量删除（无参 handleDelete）。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');
const page = read('views/system/user/index.vue');

const toolbarStart = page.indexOf('<el-row :gutter="10"');
const toolbarEnd = toolbarStart === -1 ? -1 : page.indexOf('</el-row>', toolbarStart);
const toolbar = toolbarStart === -1 || toolbarEnd === -1 ? '' : page.slice(toolbarStart, toolbarEnd);

const mobileStart = page.indexOf('<div class="user-mobile-list-wrap"');
const mobileEnd = mobileStart === -1 ? -1 : page.indexOf('</mobile-row-list>', mobileStart);
const mobileList = mobileStart === -1 || mobileEnd === -1 ? '' : page.slice(mobileStart, mobileEnd);

const actionsStart = mobileList.indexOf('<template #actions="{ row }">');
const actions = actionsStart === -1 ? '' : mobileList.slice(actionsStart);

const barStart = page.indexOf('<div v-if="mobileSelectMode" class="user-mobile-select-bar">');
const barEnd = barStart === -1 ? -1 : page.indexOf('</el-card>', barStart);
const bar = barStart === -1 || barEnd === -1 ? '' : page.slice(barStart, barEnd);

const script = page.slice(page.indexOf('<script setup name="User"'), page.indexOf('</script>'));
const sliceBetween = (startMarker: string, endMarker: string) => {
  const start = script.indexOf(startMarker);
  const end = start === -1 ? -1 : script.indexOf(endMarker, start + startMarker.length);
  return start === -1 || end === -1 ? '' : script.slice(start, end);
};

describe('Q7 手机档用户管理 · 角色标签', () => {
  it('卡片姓名旁渲染 row.roles 标签，无角色不渲染', () => {
    expect(mobileList).toContain('mobileRoleTags(row)');
    expect(mobileList).toMatch(/v-if="mobileRoleTags\(row\)\.length"/);
    expect(mobileList).toContain('v-for="role in mobileRoleTags(row)"');
    expect(mobileList).toContain(':key="role.roleId"');
    expect(mobileList).toContain('{{ role.roleName }}');
    expect(mobileList).toContain('class="role-tags mobile-role-tags"');
    expect(script).toContain("} from './utils/mobileSelect';");
  });
});

describe('Q7 手机档用户管理 · 选择模式与工具栏', () => {
  it('工具栏新增手机档「选择」按钮，权限 system:user:remove，桌面默认隐藏', () => {
    expect(toolbar).toContain('class="user-toolbar"');
    expect(toolbar).toContain(':class="{ \'is-mobile-selecting\': mobileSelectMode }"');
    const entryStart = toolbar.indexOf('user-mobile-select-entry');
    expect(entryStart).toBeGreaterThan(-1);
    const entry = toolbar.slice(toolbar.lastIndexOf('<el-col', entryStart), toolbar.indexOf('</el-col>', entryStart));
    expect(entry).toContain('v-if="!mobileSelectMode"');
    expect(entry).toContain('v-has-permi="[\'system:user:remove\']"');
    expect(entry).toContain('@click="enterMobileSelectMode"');
    expect(entry).toContain('选择');
    expect(page).toMatch(/\.user-mobile-only\s*\{\s*display:\s*none;/);
    expect(page).toMatch(/@media \(max-width: 992px\)[\s\S]{0,400}\.user-mobile-only\s*\{\s*display:\s*block;/);
  });

  it('进入选择模式工具栏切为「取消 / 全选」，原桌面按钮只在手机选择态隐藏', () => {
    expect((toolbar.match(/class="user-toolbar-main"/g) ?? []).length).toBe(4);
    expect(toolbar).toMatch(/@click="exitMobileSelectMode"[^>]*>\s*取消\s*<\/el-button>/);
    expect(toolbar).toMatch(/@click="toggleMobileSelectAll"[^>]*>\{\{\s*mobileAllSelected \? '取消全选' : '全选'\s*\}\}<\/el-button>/);
    expect(toolbar).toContain(':disabled="!mobileSelectableCount"');
    expect(page).toMatch(/\.user-toolbar\.is-mobile-selecting \.user-toolbar-main\s*\{\s*display:\s*none;/);
  });

  it('进入 / 退出选择模式函数接线，退出与刷新清空已选', () => {
    const enter = sliceBetween('const enterMobileSelectMode = () => {', '};');
    expect(enter).toContain('mobileSelectMode.value = true;');
    const reset = sliceBetween('const resetMobileSelect = () => {', '};');
    expect(reset).toContain('mobileSelectMode.value = false;');
    expect(reset).toContain('mobileSelectedIds.value = [];');
    const exit = sliceBetween('const exitMobileSelectMode = () => {', '};');
    expect(exit).toContain('resetMobileSelect();');
    const clear = sliceBetween('const clearSelection = () => {', '};');
    expect(clear).toContain('resetMobileSelect();');
    const getList = sliceBetween('const getList = async () => {', '};');
    expect(getList).toContain('clearSelection();');
  });
});

describe('Q7 手机档用户管理 · 卡片勾选与受保护用户', () => {
  it('受保护谓词除 isProtectedUser 外还排除当前登录人（后端会拒绝删自己）', () => {
    const m = script.match(/const isMobileSelectProtected\s*=\s*\([^)]*\)\s*=>[\s\S]*?;\n/);
    expect(m, '找不到 isMobileSelectProtected 定义').toBeTruthy();
    expect(m![0]).toContain('isProtectedUser(row)');
    expect(m![0]).toMatch(/String\(row\.userId\)\s*===\s*String\(useUserStore\(\)\.userId\s*\?\?\s*''\)/);
  });

  it('选择模式显示左侧勾选框；受保护用户 disabled 且标「不可选」', () => {
    const checkStart = mobileList.indexOf('<el-checkbox');
    expect(checkStart).toBeGreaterThan(-1);
    const check = mobileList.slice(checkStart, mobileList.indexOf('/>', checkStart));
    expect(check).toContain('v-if="mobileSelectMode"');
    expect(check).toContain(':model-value="isMobileUserSelected(mobileSelectedIds, row)"');
    expect(check).toContain(':disabled="isMobileSelectProtected(row)"');
    expect(check).toContain('@change="handleMobileRowCheck(row, $event === true)"');
    expect(mobileList).toMatch(/v-if="mobileSelectMode && isMobileSelectProtected\(row\)"[\s\S]{0,120}不可选/);
  });

  it('单勾走纯函数且受保护账号不可进入已选；全选只选当前页可勾选用户', () => {
    const rowCheck = sliceBetween('const handleMobileRowCheck = (row: UserVO, checked: boolean) => {', '};');
    expect(rowCheck).toContain('toggleMobileUserSelection(mobileSelectedIds.value, row, isMobileSelectProtected, checked)');
    const selectAll = sliceBetween('const toggleMobileSelectAll = () => {', '};');
    expect(selectAll).toContain('selectableMobileUserIds(userList.value, isMobileSelectProtected)');
    expect(selectAll).toContain('mobileAllSelected.value');
    expect(script).toContain('const mobileSelectedCount = computed(() => countMobileSelection(userList.value, mobileSelectedIds.value, isMobileSelectProtected));');
    expect(script).toContain(
      'const mobileAllSelected = computed(() => isAllMobileSelectableSelected(userList.value, mobileSelectedIds.value, isMobileSelectProtected));'
    );
    expect(script).toContain('const mobileSelectableCount = computed(() => selectableMobileUserIds(userList.value, isMobileSelectProtected).length);');
  });
});

describe('Q7 手机档用户管理 · 与单条操作互斥', () => {
  it('选择模式隐藏卡片底部单条按钮，退出恢复', () => {
    expect(actionsStart).toBeGreaterThan(-1);
    expect(actions).toContain('<template v-if="!mobileSelectMode">');
    const guardIdx = actions.indexOf('<template v-if="!mobileSelectMode">');
    for (const label of ['编辑', '删除', '转交负责人', '离场清理']) {
      expect(actions.indexOf(label)).toBeGreaterThan(guardIdx);
    }
    expect(actions).toContain('</template>');
  });
});

describe('Q7 手机档用户管理 · 底部批量删除条', () => {
  it('底部固定条显示已选人数与批量删除按钮，权限 system:user:remove，N=0 置灰', () => {
    expect(barStart).toBeGreaterThan(-1);
    expect(bar).toContain('已选 {{ mobileSelectedCount }} 人');
    expect(bar).toContain('type="danger" plain');
    expect(bar).toContain('v-has-permi="[\'system:user:remove\']"');
    expect(bar).toContain(':disabled="mobileSelectedCount === 0"');
    expect(bar).toContain('@click="handleMobileBatchDelete"');
    expect(bar).toContain('批量删除');
    expect(page).toMatch(/\.user-mobile-select-bar\s*\{\s*display:\s*none;/);
    expect(page).toMatch(/\.user-mobile-select-bar\s*\{[^}]*position:\s*fixed;/);
    expect(page).toContain('user-mobile-list-wrap');
    expect(page).toContain("'is-selecting': mobileSelectMode");
    expect(page).toMatch(/\.user-mobile-list-wrap\.is-selecting\s*\{[^}]*padding-bottom:/);
    // 390 下右侧给悬浮助手球留位，避免球压住「批量删除」
    expect(page).toMatch(/\.user-mobile-select-bar\s*\{[^}]*padding:\s*var\(--dcs-space-md\)\s*calc\(var\(--dcs-space-lg\)\s*\+\s*80px\)/);
  });

  it('批量删除写入 ids / selectedRows 后调用无参 handleDelete（禁止传数组）', () => {
    const batch = sliceBetween('const handleMobileBatchDelete = async () => {', '};');
    expect(batch).toMatch(/buildMobileBatchDeletePayload(?:<UserVO>)?\(userList\.value, mobileSelectedIds\.value, isMobileSelectProtected\)/);
    expect(batch).toContain('ids.value = payload.ids;');
    expect(batch).toContain('selectedRows.value = payload.rows;');
    expect(batch).toContain('await handleDelete();');
    expect(batch).not.toMatch(/handleDelete\([^)]/);
    expect(script).toContain('const handleDelete = async (row?: UserVO) => {');
    const del = sliceBetween('const handleDelete = async (row?: UserVO) => {', '};');
    expect(del).toContain("buildDeleteConfirmMessage('用户', targets)");
    expect(del).toContain('（共 ${targets.length} 人）');
  });
});

describe('Q7 桌面 1440 表格与工具栏不变', () => {
  it('桌面表格勾选列仍排除受保护用户；工具栏保留原四个入口与右侧工具条', () => {
    expect(page).toContain('<el-table v-loading="loading" class="ui-table dcs-table-only"');
    expect(page).toContain(':selectable="(row: UserVO) => !isProtectedUser(row)"');
    expect(toolbar).toContain('邀请成员');
    expect(toolbar).toContain('修改');
    expect(toolbar).toContain('删除');
    expect(toolbar).toContain('更多');
    expect(toolbar).toContain('<right-toolbar');
    expect(toolbar).toContain('user-mobile-only');
  });

  it('原有 handleSelectionChange / 单条删除逻辑保留', () => {
    expect(script).toContain('const handleSelectionChange = (selection: UserVO[]) => {');
    const sel = sliceBetween('const handleSelectionChange = (selection: UserVO[]) => {', '};');
    expect(sel).toContain('ids.value = selection.map((item) => item.userId);');
    expect(sel).toContain('selectedRows.value = selection;');
    expect(page).toContain('@click="handleDelete(row)"');
    expect(page).toContain('@click="handleDelete()"');
  });
});
