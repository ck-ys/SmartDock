import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../../../..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

/**
 * 工单 D 接线守卫（node 环境读源码）：
 * 防「组件写了没挂 / 页签与子页签没带权限 / 选择器 TODO 没接真实接口」的静默失效。
 */
describe('工单 D 接线守卫 · 专家页挂载与页签权限', () => {
  const page = read('views/smartdock/agent/experts/index.vue');
  const tpl = page.slice(page.indexOf('<template>'), page.lastIndexOf('</template>'));

  it('index.vue 真的挂了 MyExperts 与 ExpertDetailDialog', () => {
    expect(page).toContain("import MyExperts from './MyExperts.vue';");
    expect(page).toContain("import ExpertDetailDialog from './ExpertDetailDialog.vue';");
    expect((tpl.match(/<MyExperts\b/g) ?? []).length).toBe(1);
    expect((tpl.match(/<ExpertDetailDialog\b/g) ?? []).length).toBe(1);
  });

  it('页签：「专家中心」恒有；「我的专家」带数量徽标且仅管理员可见', () => {
    expect(tpl).toContain('专家中心');
    expect(tpl).toContain('我的专家');
    expect(tpl).toMatch(/v-if="canManage"[\s\S]{0,320}我的专家/);
    expect(page).toContain('myCreatedCount');
  });

  it('?tab= 进页签：读 route.query.tab 并在切换时写回 query', () => {
    expect(page).toContain('useRoute');
    expect(page).toContain('route.query');
    expect(page).toMatch(/route\.query[^\n]*tab/);
    expect(page).toContain('router.replace');
  });

  it('成员视角：角色标签、状态筛选仅管理员、页头说明按角色', () => {
    expect(page).toContain('成员视角 · 只读使用');
    expect(page).toContain('点卡片看详情，卡片页脚可直接召唤');
    expect(page).toContain('点卡片看详情，卡片页脚可直接使用');
    expect(page).toMatch(/v-if="canManage"[\s\S]{0,220}全部状态/);
    expect(page).toContain('全部来源');
    expect(page).toContain('位 · 已启用');
    // 2026-12-27 工作包 B（Q3-4）：成员视角计数去「同租户共享」作用域词
    expect(page).not.toContain('同租户');
    expect(page).toContain('return `${list.length} 位`;');
  });

  it('批量：管理员入口、勾选规则、确认框与部分失败提示接线', () => {
    expect(page).toContain('批量操作');
    expect(page).toContain('批量停用');
    expect(page).toContain('批量启用');
    expect(page).toContain('已选');
    expect(page).toContain('全选');
    expect(page).toContain('ElMessageBox.confirm');
    expect(page).toContain('batchToggleExperts');
    expect(page).toContain('成功 ');
    expect(page).toContain('失败 ');
    expect(page).toMatch(/v-if="canManage"[\s\S]{0,220}新建专家/);
  });
});

describe('工单 D 接线守卫 · 我的专家 / 表单 / 审核 / 详情', () => {
  const mine = read('views/smartdock/agent/experts/MyExperts.vue');
  const form = read('views/smartdock/agent/experts/ExpertForm.vue');
  const review = read('views/smartdock/agent/experts/ReviewPanel.vue');
  const dialog = read('views/smartdock/agent/experts/ExpertDetailDialog.vue');

  it('MyExperts：挂 ExpertForm 与 ReviewPanel，待审核子页签带权限判断与数量', () => {
    expect(mine).toContain("import ExpertForm from './ExpertForm.vue';");
    expect(mine).toContain("import ReviewPanel from './ReviewPanel.vue';");
    expect(mine).toContain('<ExpertForm');
    expect(mine).toContain('<ReviewPanel');
    expect(mine).toContain('待审核');
    expect(mine).toMatch(/v-if="canReview"[\s\S]{0,420}待审核/);
    expect(mine).toContain('pendingRows.length');
    expect(mine).toContain('草稿 / 待审核 / 已驳回不进专家中心；审核通过后才向租户共享。');
    expect(mine).toContain('还没有自建专家');
  });

  it('ExpertForm：走 /defs/options 选项、校验与请求体组装、已共享提示与按钮齐全', () => {
    expect(form).toContain('getSubagentOptions');
    expect(form).toContain('validateExpertForm');
    expect(form).toContain('buildExpertBo');
    expect(form).toContain('保存草稿');
    expect(form).toContain('保存并提交审核');
    expect(form).toContain('取消');
    expect(form).toContain('保存后会回到待审核，审核通过前大家暂时用不了这位专家');
    // 不带「是否注入工作约定」开关：它对专家会话不起作用（主会话总是自动读 AGENTS.md），2026-12-22 R3-P2-09 去掉
    expect(form).not.toContain('是否注入工作约定');
    expect(form).toContain('仅只读');
    expect(form).toContain('自定义白名单');
  });

  it('ReviewPanel：通过 / 驳回先取详情拿 lockVersion，驳回必填原因，审核记录按需拉取', () => {
    expect(review).toContain('getExpert(');
    expect(review).toContain('reviewExpert(');
    expect(review).toContain('getExpertReviews(');
    expect(review).toContain('请填写驳回原因');
    expect(review).toContain('lockVersion');
    expect(review).toContain('没有待审核的专家');
    expect(review).toContain('审核记录');
  });

  it('ExpertDetailDialog：权限显隐、开关、提示词、问法只可复制、召唤走专家预填通道、不显示 ID', () => {
    expect(dialog).toContain('toggleExpert(');
    expect(dialog).toContain('查看提示词');
    expect(dialog).toContain('setPendingExpert(');
    expect(dialog).toContain("router.push('/agent')");
    expect(dialog).toContain('expertCapabilityText(');
    expect(dialog).toContain('expertTypeLabel(');
    expect(dialog).toContain('示例问法');
    expect(dialog).not.toContain('专家 ID');
  });
});

describe('专家图标接线守卫（2026-12-22 专家二期 Q1-1 / Q2-1 / Q3-1）', () => {
  const AVATAR_CALLERS = [
    'views/smartdock/agent/experts/ExpertCard.vue',
    'views/smartdock/agent/experts/ExpertDetailDialog.vue',
    'views/smartdock/agent/experts/ExpertForm.vue',
    'views/smartdock/agent/experts/MyExperts.vue',
    'views/smartdock/agent/experts/ReviewPanel.vue',
    'components/Assistant/ExpertChip.vue',
    'components/Assistant/ExpertPicker.vue'
  ];

  it('7 处调用点都用 ExpertAvatar，模板里不再直接渲染 expertInitial(', () => {
    for (const rel of AVATAR_CALLERS) {
      const src = read(rel);
      expect(src, rel).toContain('ExpertAvatar');
      expect(src, rel).toMatch(/<ExpertAvatar\b/);
      const tpl = src.slice(src.indexOf('<template>'), src.lastIndexOf('</template>'));
      expect(tpl, rel).not.toContain('expertInitial(');
      expect(tpl, rel).toContain(':icon=');
    }
  });

  it('7 处调用点的 <ExpertAvatar> 标签自身都带 :icon（不只 ExpertCard），且这些文件不再引用 expertInitial', () => {
    const expected: Record<string, { count: number; icon: string }> = {
      'views/smartdock/agent/experts/ExpertCard.vue': { count: 1, icon: 'expert.icon' },
      'views/smartdock/agent/experts/ExpertDetailDialog.vue': { count: 1, icon: 'detail.icon' },
      'views/smartdock/agent/experts/ExpertForm.vue': { count: 2, icon: 'form.icon' },
      'views/smartdock/agent/experts/MyExperts.vue': { count: 1, icon: 'row.icon' },
      'views/smartdock/agent/experts/ReviewPanel.vue': { count: 1, icon: 'row.icon' },
      'components/Assistant/ExpertChip.vue': { count: 1, icon: 'selectedExpert.icon' },
      'components/Assistant/ExpertPicker.vue': { count: 1, icon: 'row.expert.icon' }
    };
    const problems: string[] = [];
    for (const rel of AVATAR_CALLERS) {
      const src = read(rel);
      const tpl = src.slice(src.indexOf('<template>'), src.lastIndexOf('</template>'));
      const tags = tpl.match(/<ExpertAvatar\b[^>]*\/>/g) ?? [];
      if (tags.length !== expected[rel].count) problems.push(`${rel}: ExpertAvatar 标签数 ${tags.length}，期望 ${expected[rel].count}`);
      for (const tag of tags) {
        if (!tag.includes(`:icon="${expected[rel].icon}"`)) problems.push(`${rel}: ${tag} 缺 :icon="${expected[rel].icon}"`);
        if (!/:name="/.test(tag)) problems.push(`${rel}: ${tag} 缺 :name`);
        if (!/:color="/.test(tag)) problems.push(`${rel}: ${tag} 缺 :color`);
      }
      if (!/import ExpertAvatar from '(?:@\/components\/Assistant\/ExpertAvatar\.vue|\.\/ExpertAvatar\.vue)';/.test(src)) {
        problems.push(`${rel}: 未 import ExpertAvatar`);
      }
      if (src.includes('expertInitial')) problems.push(`${rel}: 仍引用 expertInitial`);
    }
    expect(problems, problems.join('\n')).toEqual([]);
  });

  it('ExpertForm：头像块有「选择图标」「恢复默认」、接 ProjectIconPicker 并把 icon 传给头像', () => {
    const form = read('views/smartdock/agent/experts/ExpertForm.vue');
    expect(form).toContain('选择图标');
    expect(form).toContain('恢复默认');
    expect(form).toContain('未选择（默认色块 + 名字首字）');
    expect(form).toContain('不选图标时显示色块 + 名字首字');
    expect(form).toContain('ProjectIconPicker');
    expect(form).toContain('expertIconLabel');
    expect(form).toContain(':icon="form.icon"');
    expect(form).toContain('form.icon = next');
  });

  it('ExpertAvatar 源码：按尺寸比例渲染图标、aria-hidden 默认保留、不按尺寸藏图标、白字覆盖 ProjectIcon 默认灰', () => {
    const avatar = read('components/Assistant/ExpertAvatar.vue');
    expect(avatar).toContain('classifyProjectIcon');
    expect(avatar).toContain('aria-hidden="true"');
    expect(avatar).toContain('ProjectIcon');
    expect(avatar).toMatch(/0\.55/);
    expect(avatar).toContain(':deep(.pico)');
    expect(avatar).toContain('var(--el-color-white)');
  });
});

describe('工单 D 接线守卫 · API 与选择器 TODO', () => {
  const api = read('api/smartdock/assistant/expert.ts');
  const picker = read('components/Assistant/ExpertPicker.vue');

  it('expert.ts 追加详情 / 写接口 / 批量 / 审核 / 审核记录，全部走统一 request', () => {
    expect(api).toContain("import request from '@/utils/request';");
    for (const piece of ['getExpert', 'createExpert', 'updateExpert', 'submitExpert', 'withdrawExpert', 'toggleExpert', 'reviewExpert', 'batchToggleExperts', 'deleteExpert', 'getExpertReviews']) {
      expect(api).toContain(`export function ${piece}`);
    }
    for (const piece of ['/submit', '/withdraw', '/toggle', '/review', '/batch-toggle', '/reviews']) {
      expect(api).toContain(piece);
    }
    expect(api).toContain("method: 'delete'");
    expect(api).toContain('ownerId');
    expect(api).toContain('ownerName');
    expect(api).toContain('lockVersion');
    expect(api).toContain('toolsMode');
    expect(api).toContain('toolCount');
    expect(api).toContain('lastRejectReason');
    expect(api).not.toMatch(/from 'axios'|axios\./);
  });

  it('ExpertPicker：「TODO(工单 D)」已清零，「启用并选择」真的调 toggle', () => {
    expect(picker).not.toContain('TODO(工单 D)');
    expect(picker).toContain('启用并选择');
    expect(picker).toContain('toggleExpert(');
    expect(picker).toMatch(/toggleExpert\(\s*row\.expert\.id\s*,\s*true\s*\)/);
  });
});
