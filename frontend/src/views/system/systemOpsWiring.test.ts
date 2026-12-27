/**
 * 20261227 工单 3 · 系统管理页接线守卫：
 * - OPS-01：14 处 / 13 文件删除确认文案改走纯函数，写名字 / 多选前 3 个 + 等 N 项
 * - M390-01：租户套餐空提示不被裁、左右滑动提示、表头不折行
 * - M390-03：角色 / 菜单 / 岗位 / 客户端 / 租户五页手机档工具条收成一行 + 更多下拉
 * - Q8：用户管理更多筛选弹层「查询」改「搜索」
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('OPS-01 · 系统管理删除确认写名字', () => {
  const cases: Array<{ file: string; label: string; nameExpr: string; idExpr: string; rows?: string }> = [
    { file: 'views/system/client/index.vue', label: '客户端', nameExpr: 'item.clientId || item.clientKey', idExpr: 'item.id' },
    { file: 'views/system/config/index.vue', label: '参数', nameExpr: 'item.configName', idExpr: 'item.configId' },
    { file: 'views/system/dict/index.vue', label: '字典类型', nameExpr: 'item.dictName || item.dictType', idExpr: 'item.dictId', rows: 'selectedTypeRows' },
    { file: 'views/system/dict/index.vue', label: '字典数据', nameExpr: 'item.dictLabel', idExpr: 'item.dictCode', rows: 'selectedDataRows' },
    { file: 'views/system/notice/index.vue', label: '公告', nameExpr: 'item.noticeTitle', idExpr: 'item.noticeId' },
    { file: 'views/system/oss/index.vue', label: '文件', nameExpr: 'item.fileName', idExpr: 'item.ossId' },
    { file: 'views/system/oss/config.vue', label: 'OSS配置', nameExpr: 'item.bucketName || item.configKey', idExpr: 'item.ossConfigId' },
    { file: 'views/system/post/index.vue', label: '岗位', nameExpr: 'item.postName', idExpr: 'item.postId' },
    { file: 'views/system/role/index.vue', label: '角色', nameExpr: 'item.roleName', idExpr: 'item.roleId' },
    { file: 'views/system/tenant/index.vue', label: '租户', nameExpr: 'item.companyName || item.tenantId', idExpr: 'item.id' },
    { file: 'views/system/tenantPackage/index.vue', label: '租户套餐', nameExpr: 'item.packageName', idExpr: 'item.packageId' },
    { file: 'views/system/user/index.vue', label: '用户', nameExpr: 'item.userName || item.nickName', idExpr: 'item.userId' }
  ];

  for (const { file, label, nameExpr, idExpr, rows = 'selectedRows' } of cases) {
    it(`${file} → ${label}：走 buildDeleteConfirmMessage，带名字字段与勾选行`, () => {
      const page = read(file);
      expect(page).toContain("buildDeleteConfirmMessage");
      expect(page).not.toContain('是否确认删除');
      expect(page).not.toContain('是否确认删除参数编号');
      expect(page).toContain(rows);
      expect(page).toContain(`name: ${nameExpr}`);
      expect(page).toContain(`id: ${idExpr}`);
      expect(page).toContain(`buildDeleteConfirmMessage('${label}'`);
      expect(page).toContain(`row ? [row] : ${rows}.value`);
    });
  }

  it('字典页两处（字典类型 / 字典数据）各自维护勾选行', () => {
    const page = read('views/system/dict/index.vue');
    expect(page).toContain('selectedTypeRows');
    expect(page).toContain('selectedDataRows');
    expect(page).toContain('selectedTypeRows.value = selection');
    expect(page).toContain('selectedDataRows.value = selection');
  });

  it('已写名字的参照页（部门 / 菜单）保持不动', () => {
    expect(read('views/system/dept/index.vue')).toContain('是否确认删除名称为"\' + row.deptName + \'"的数据项?');
    expect(read('views/system/menu/index.vue')).toContain('是否确认删除名称为"\' + row.menuName + \'"的数据项?');
  });
});

describe('M390-01 · 租户套餐空提示与左右滑动提示', () => {
  const page = read('views/system/tenantPackage/index.vue');

  it('空列表走容器内居中提示，不再靠 640px 宽表里的空槽被裁', () => {
    expect(page).toContain('暂无租户套餐数据');
    expect(page).not.toContain('<div class="ui-empty">暂无租户套餐</div>');
    expect(page).toMatch(/v-if="!loading && tenantPackageList\.length === 0"[\s\S]{0,160}暂无租户套餐数据/);
  });

  it('表格加左右滑动提示（role-scroll-hint 同款：滚动监听 + 自动收起）', () => {
    expect(page).toContain('tenant-scroll-hint');
    expect(page).toContain('← 左右滑动看更多 →');
    expect(page).toContain('ref="tableWrapRef"');
    expect(page).toContain('@scroll.passive="updateScrollHint"');
    expect(page).toContain('const scrollHint = ref(false);');
    expect(page).toContain('el.scrollWidth - el.clientWidth - el.scrollLeft > 8');
    expect(page).toContain('watch(tenantPackageList, refreshScrollHint)');
    expect(page).toContain("window.addEventListener('resize', refreshScrollHint)");
  });

  it('表格容器可横向滚动且表头不被挤到折行', () => {
    expect(page).toContain('.dcs-ops-table-wrap :deep(.el-table)');
    expect(page).toContain('min-width: 640px');
    expect(page).toMatch(/th\.el-table__cell \.cell[\s\S]{0,80}white-space:\s*nowrap/);
  });
});

describe('M390-03 · 五页手机工具条收成一行 +「更多」下拉', () => {
  const pages: Array<{ file: string; primary: string; moreItems: string[]; perms: string[] }> = [
    { file: 'views/system/role/index.vue', primary: '新增', moreItems: ['修改', '删除', '导出'], perms: ['system:role:add', 'system:role:edit', 'system:role:remove', 'system:role:export'] },
    { file: 'views/system/menu/index.vue', primary: '新增', moreItems: ['级联删除', '展开/折叠'], perms: ['system:menu:add', 'system:menu:remove'] },
    { file: 'views/system/post/index.vue', primary: '新增', moreItems: ['修改', '删除', '导出'], perms: ['system:post:add', 'system:post:edit', 'system:post:remove', 'system:post:export'] },
    { file: 'views/system/client/index.vue', primary: '新增', moreItems: ['修改', '删除', '导出'], perms: ['system:client:add', 'system:client:edit', 'system:client:remove', 'system:client:export'] },
    { file: 'views/system/tenant/index.vue', primary: '新增', moreItems: ['修改', '删除', '导出'], perms: ['system:tenant:add', 'system:tenant:edit', 'system:tenant:remove', 'system:tenant:export'] }
  ];

  for (const { file, primary, moreItems, perms } of pages) {
    it(`${file}：桌面保留平铺，手机保留 1 个主按钮 +「更多」el-dropdown`, () => {
      const page = read(file);
      expect(page).toContain("import { checkPermi } from '@/utils/permission';");
      expect(page).toContain('const { width: viewportWidth } = useWindowSize();');
      expect(page).toContain('const isMobile = computed(() =>');
      expect(page).toMatch(/<= 992/);
      expect(page).toContain('v-if="!isMobile"');
      expect(page).toContain('v-else');
      expect(page).toContain('<el-dropdown');
      expect(page).toContain('el-dropdown-menu');
      expect(page).toContain('el-dropdown-item');
      expect(page).toContain('更多');
      expect(page).toContain(`>新增</el-button>`);
      for (const item of moreItems) {
        expect(page).toContain(item);
      }
      for (const perm of perms.slice(1)) {
        expect(page).toContain(`checkPermi(['${perm}'])`);
      }
      // 手机档主按钮仍带权限指令
      expect(page).toContain(`v-hasPermi="['${perms[0]}']"`);
    });
  }

  it('租户页两条同步按钮仅超级管理员可见（手机下拉保持同一条件）', () => {
    const page = read('views/system/tenant/index.vue');
    expect(page).toMatch(/v-if="userId === 1"[\s\S]{0,120}同步租户字典/);
    expect(page).toMatch(/v-if="userId === 1"[\s\S]{0,140}同步租户参数配置/);
  });
});

describe('Q8 · 用户管理更多筛选弹层按钮叫「搜索」', () => {
  it('弹层动作按钮不再是「查询」', () => {
    const page = read('views/system/user/index.vue');
    expect(page).toMatch(/@click="applyMoreFilters"[^>]*>\s*搜索\s*<\/el-button>/);
    expect(page).not.toMatch(/@click="applyMoreFilters"[^>]*>\s*查询\s*<\/el-button>/);
    expect(page).toMatch(/@click="resetMoreFilters"[^>]*>\s*重置\s*<\/el-button>/);
  });
});

describe('OSS 页签同步（回归审 P1）', () => {
  it('route.query.tab 变化会同步 activeTab；页内「配置管理」按钮同步写回 URL query', () => {
    const page = read('views/system/oss/index.vue');
    expect(page).toMatch(/watch\(\s*\(\) => route\.query\.tab/);
    expect(page).toContain('activeTab.value = resolveTab(tab);');
    expect(page).toMatch(/const handleOssConfig = \(\) => \{[\s\S]{0,220}router\.replace\(\{ path: route\.path, query: \{ \.\.\.route\.query, tab: 'config' \} \}\);/);
  });
});

describe('Q5 手机档宽表横滑提示（视觉审 P2 回修）', () => {
  it('租户 / 客户端 / 岗位 / 菜单四页手机档都有横滑提示', () => {
    for (const file of [
      'views/system/tenant/index.vue',
      'views/system/client/index.vue',
      'views/system/post/index.vue',
      'views/system/menu/index.vue'
    ]) {
      expect(read(file)).toContain('mobile-scroll-hint');
    }
  });
});
