import { describe, expect, it, vi } from 'vitest';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));

import {
  ADMIN_AGENTS_COPY,
  canEditExpertRow,
  expertActionLabel,
  expertAdminActions,
  expertFilterCounts,
  expertFilterItems,
  expertOwnerLabel,
  expertStatusTone,
  filterAgents,
  isAgentsReadOnly,
  pendingQueueActions,
  pendingReviewCount,
  shouldSubmitAfterUpdate,
  unlistedSubagentModel,
  validateRejectReason,
  type ExpertAdminAction
} from './adminAgents';
import { ADMIN_TABS, resolveAdminTab } from './tabAlias';
import type { ExpertPublishStatus, ExpertVo } from '@/api/smartdock/assistant/expert';
import type { SubagentModelOptionVo } from '@/api/smartdock/assistant/subagent';

function expert(partial: Partial<ExpertVo> & Pick<ExpertVo, 'id' | 'name' | 'publishStatus'>): ExpertVo {
  return {
    slug: `slug-${partial.id}`,
    color: '#2f5fd0',
    category: '办公效率',
    tags: [],
    quickPrompts: [],
    description: '',
    sourceKind: 'manual',
    builtin: false,
    enabled: true,
    canEdit: true,
    ownerName: '管理员',
    ...partial
  };
}

const rows: ExpertVo[] = [
  expert({ id: 1, name: '合同审阅', publishStatus: 'shared', builtin: true, sourceKind: 'builtin', ownerName: null }),
  expert({ id: 2, name: '周报助手', publishStatus: 'shared', builtin: true, sourceKind: 'builtin', ownerName: null }),
  expert({ id: 3, name: '制度问答', publishStatus: 'shared', builtin: true, sourceKind: 'builtin', ownerName: null }),
  expert({ id: 4, name: '周报润色师', publishStatus: 'shared' }),
  expert({ id: 5, name: '竞品信息摘要', publishStatus: 'disabled' }),
  expert({ id: 6, name: '合同条款比对', publishStatus: 'pending' }),
  expert({ id: 7, name: '面试题出题官', publishStatus: 'pending' }),
  expert({ id: 8, name: '差旅报销顾问', publishStatus: 'rejected' }),
  expert({ id: 9, name: '会议纪要助手', publishStatus: 'draft' })
];

const models: SubagentModelOptionVo[] = [
  { configId: '1', modelName: 'deepseek-chat', provider: 'deepseek', label: 'DeepSeek Chat' }
];

describe('页签别名：新增 agents 第 6 个页签', () => {
  it('ADMIN_TABS 包含 agents，resolveAdminTab 原样返回', () => {
    expect(ADMIN_TABS).toContain('agents');
    expect(resolveAdminTab('agents')).toEqual({ tab: 'agents' });
    expect(resolveAdminTab(' agents ')).toEqual({ tab: 'agents' });
  });
});

describe('专家筛选与计数（全部 / 待审核 / 已停用）', () => {
  it('全部 = 全部状态（含草稿 / 待审核 / 共享 / 已驳回 / 已停用）', () => {
    expect(filterAgents(rows, 'all')).toHaveLength(9);
    expect(filterAgents(rows, 'all').map((r) => r.publishStatus)).toEqual([
      'shared',
      'shared',
      'shared',
      'shared',
      'disabled',
      'pending',
      'pending',
      'rejected',
      'draft'
    ]);
  });

  it('待审核只含 pending，已停用只含 disabled', () => {
    expect(filterAgents(rows, 'pending').map((r) => r.id)).toEqual([6, 7]);
    expect(filterAgents(rows, 'disabled').map((r) => r.id)).toEqual([5]);
  });

  it('计数来自数据：全部 9 / 待审核 2 / 已停用 1，筛选标签顺序固定', () => {
    expect(expertFilterCounts(rows)).toEqual({ all: 9, pending: 2, disabled: 1 });
    expect(expertFilterItems(rows)).toEqual([
      { key: 'all', label: '全部', count: 9 },
      { key: 'pending', label: '待审核', count: 2 },
      { key: 'disabled', label: '已停用', count: 1 }
    ]);
    expect(pendingReviewCount(rows)).toBe(2);
  });
});

describe('归属与状态展示口径', () => {
  it('归属优先 ownerName；预置空归属显示「预置」；其余空归属显示「—」', () => {
    expect(expertOwnerLabel(rows[0])).toBe('预置');
    expect(expertOwnerLabel(rows[3])).toBe('管理员');
    expect(expertOwnerLabel(expert({ id: 20, name: '空归属', publishStatus: 'shared', ownerName: null }))).toBe('—');
    expect(expertOwnerLabel(expert({ id: 21, name: '空串归属', publishStatus: 'shared', ownerName: '  ' }))).toBe('—');
  });

  it('状态文字徽标色档：共享绿 / 待审核橙 / 已驳回红 / 停用与草稿灰', () => {
    expect(expertStatusTone('shared')).toBe('ok');
    expect(expertStatusTone('pending')).toBe('warn');
    expect(expertStatusTone('rejected')).toBe('bad');
    expect(expertStatusTone('disabled')).toBe('muted');
    expect(expertStatusTone('draft')).toBe('muted');
  });
});

describe('权限与只读态', () => {
  it('只读态 = 既无 subagent:edit 也无 expert:review（config 不算写权限）', () => {
    expect(isAgentsReadOnly([])).toBe(true);
    expect(isAgentsReadOnly(['smartdock:assistant:config'])).toBe(true);
    expect(isAgentsReadOnly(['smartdock:assistant:subagent:edit'])).toBe(false);
    expect(isAgentsReadOnly(['smartdock:assistant:expert:review'])).toBe(false);
    expect(isAgentsReadOnly(['*:*:*'])).toBe(false);
  });

  it('行内可写 = 全局 subagent:edit && row.canEdit', () => {
    expect(canEditExpertRow({ canEdit: true }, true)).toBe(true);
    expect(canEditExpertRow({ canEdit: false }, true)).toBe(false);
    expect(canEditExpertRow({ canEdit: true }, false)).toBe(false);
  });
});

describe('专家操作列：按状态与权限出按钮（对齐模拟图）', () => {
  const edit = { canEdit: true, canReview: false, readOnly: false };
  const review = { canEdit: false, canReview: true, readOnly: false };
  const both = { canEdit: true, canReview: true, readOnly: false };
  const readonly = { canEdit: false, canReview: false, readOnly: true };

  it('已共享：编辑 / 停用；已停用：编辑 / 重新启用', () => {
    expect(expertAdminActions('shared', edit)).toEqual(['edit', 'disable']);
    expect(expertAdminActions('disabled', edit)).toEqual(['edit', 'enable']);
  });

  it('待审核：通过 / 驳回 / 审核记录 / 编辑（缺权限就不摆）', () => {
    expect(expertAdminActions('pending', both)).toEqual(['approve', 'reject', 'reviews', 'edit']);
    expect(expertAdminActions('pending', review)).toEqual(['approve', 'reject', 'reviews']);
    expect(expertAdminActions('pending', edit)).toEqual(['edit']);
  });

  it('已驳回：编辑；草稿：查看；只读态：只留去工作台处理', () => {
    expect(expertAdminActions('rejected', edit)).toEqual(['edit']);
    expect(expertAdminActions('draft', edit)).toEqual(['view']);
    for (const status of ['shared', 'disabled', 'pending', 'rejected', 'draft'] as const) {
      expect(expertAdminActions(status, readonly)).toEqual(['goto-workbench']);
    }
  });

  it('有待审核权但没有编辑权的共享行：落不到按钮时回落去工作台处理', () => {
    expect(expertAdminActions('shared', review)).toEqual(['goto-workbench']);
    expect(expertAdminActions('rejected', review)).toEqual(['goto-workbench']);
  });

  it('按钮文案与待审核队列顺序', () => {
    expect(expertActionLabel('view')).toBe('查看');
    expect(expertActionLabel('approve')).toBe('通过');
    expect(expertActionLabel('reject')).toBe('驳回');
    expect(expertActionLabel('reviews')).toBe('审核记录');
    expect(expertActionLabel('edit')).toBe('编辑');
    expect(expertActionLabel('disable')).toBe('停用');
    expect(expertActionLabel('enable')).toBe('重新启用');
    expect(expertActionLabel('goto-workbench')).toBe('去工作台处理 →');
    expect(pendingQueueActions(false)).toEqual(['view', 'reviews', 'reject', 'approve']);
    expect(pendingQueueActions(false, true)).toEqual(['view', 'reviews', 'reject', 'approve']);
    expect(pendingQueueActions(false, false)).toEqual(['view', 'goto-workbench']);
    expect(pendingQueueActions(true)).toEqual(['view', 'goto-workbench']);
  });
});

describe('驳回原因校验与保存状态机', () => {
  it('空原因 / 纯空白不允许提交，超 500 字报错，合法原因通过', () => {
    expect(validateRejectReason('')).toBe('请填写驳回原因');
    expect(validateRejectReason('   ')).toBe('请填写驳回原因');
    expect(validateRejectReason('x'.repeat(501))).toBe('驳回原因最多 500 个字');
    expect(validateRejectReason('缺少风险条款说明')).toBe('');
  });

  it('update 后状态不是 pending 才需要再调 submitExpert', () => {
    expect(shouldSubmitAfterUpdate('pending')).toBe(false);
    expect(shouldSubmitAfterUpdate('shared')).toBe(true);
    expect(shouldSubmitAfterUpdate('disabled')).toBe(true);
    expect(shouldSubmitAfterUpdate('draft')).toBe(true);
    expect(shouldSubmitAfterUpdate('rejected')).toBe(true);
  });
});

describe('子智能体模型下拉兜底选项', () => {
  it('模型下拉未列出的模型选项需要补一个兜底项判定', () => {
    expect(unlistedSubagentModel({ modelConfigId: null }, models)).toBe(false);
    expect(unlistedSubagentModel({ modelConfigId: '1' }, models)).toBe(false);
    expect(unlistedSubagentModel({ modelConfigId: '9' }, models)).toBe(true);
  });
});

describe('边界补强（2026-12-22 WP5）', () => {
  it('expertOwnerLabel：只有 sourceKind=builtin 或只有 builtin=true 都算预置；ownerName 去空白且优先', () => {
    expect(expertOwnerLabel({ ownerName: null, builtin: false, sourceKind: 'builtin' })).toBe('预置');
    expect(expertOwnerLabel({ ownerName: null, builtin: true, sourceKind: 'manual' })).toBe('预置');
    expect(expertOwnerLabel({ ownerName: ' 管理员 ', builtin: true, sourceKind: 'builtin' })).toBe('管理员');
    expect(expertOwnerLabel({ ownerName: '   ', builtin: false, sourceKind: 'manual' })).toBe('—');
  });

  it('isAgentsReadOnly：null / undefined 权限按只读；config + 任一写权限即可写', () => {
    expect(isAgentsReadOnly(null)).toBe(true);
    expect(isAgentsReadOnly(undefined)).toBe(true);
    expect(isAgentsReadOnly(['smartdock:assistant:config', 'smartdock:assistant:expert:review'])).toBe(false);
    expect(isAgentsReadOnly(['smartdock:assistant:config', 'smartdock:assistant:subagent:edit'])).toBe(false);
    expect(isAgentsReadOnly(['smartdock:assistant:config', 'smartdock:assistant:expert:review', 'smartdock:assistant:subagent:edit'])).toBe(false);
  });

  it('canEditExpertRow：只有严格 true 才算可编辑（truthy 非布尔值不放行）', () => {
    expect(canEditExpertRow({ canEdit: 1 as unknown as boolean }, true)).toBe(false);
    expect(canEditExpertRow({ canEdit: 'true' as unknown as boolean }, true)).toBe(false);
    expect(canEditExpertRow({ canEdit: false }, false)).toBe(false);
  });

  it('expertAdminActions：无任何权限时回落去工作台；草稿 / 未知状态只给查看；只读态优先于状态', () => {
    const none = { canEdit: false, canReview: false, readOnly: false };
    const review = { canEdit: false, canReview: true, readOnly: false };
    const edit = { canEdit: true, canReview: false, readOnly: false };
    const readonly = { canEdit: false, canReview: false, readOnly: true };

    expect(expertAdminActions('shared', none)).toEqual(['goto-workbench']);
    expect(expertAdminActions('disabled', review)).toEqual(['goto-workbench']);
    expect(expertAdminActions('pending', none)).toEqual(['goto-workbench']);
    expect(expertAdminActions('draft', none)).toEqual(['view']);
    expect(expertAdminActions('draft', review)).toEqual(['view']);
    expect(expertAdminActions('weird' as ExpertPublishStatus, edit)).toEqual(['view']);
    expect(expertAdminActions('weird' as ExpertPublishStatus, readonly)).toEqual(['goto-workbench']);
    expect(expertActionLabel('archive' as ExpertAdminAction)).toBe('archive');
  });

  it('validateRejectReason：恰好 500 字收；两侧空白 trim 后按实际长度算；中文 500 收 501 拒', () => {
    expect(validateRejectReason('x'.repeat(500))).toBe('');
    expect(validateRejectReason(' ' + 'x'.repeat(500) + ' ')).toBe('');
    expect(validateRejectReason('驳'.repeat(500))).toBe('');
    expect(validateRejectReason('驳'.repeat(501))).toBe('驳回原因最多 500 个字');
  });

  it('shouldSubmitAfterUpdate：null / undefined 按非 pending 处理（需要补提交）', () => {
    expect(shouldSubmitAfterUpdate(null)).toBe(true);
    expect(shouldSubmitAfterUpdate(undefined)).toBe(true);
  });

  it('unlistedSubagentModel：数字与字符串 configId 按字符串比较；空值不补兜底项；空选项列表要补', () => {
    expect(unlistedSubagentModel({ modelConfigId: 1 }, models)).toBe(false);
    expect(unlistedSubagentModel({ modelConfigId: '1' }, [{ ...models[0], configId: 1 }])).toBe(false);
    expect(unlistedSubagentModel({ modelConfigId: undefined }, models)).toBe(false);
    expect(unlistedSubagentModel({ modelConfigId: '' }, models)).toBe(false);
    expect(unlistedSubagentModel({ modelConfigId: '9' }, [])).toBe(true);
  });

});

describe('页面文案常量（逐字对齐板面 / 模拟图）', () => {
  it('顶部说明、只读提示、错误提示、编辑提示与页脚', () => {
    expect(ADMIN_AGENTS_COPY.topTip).toBe(
      '子智能体与专家集中在这里：查看全部、审核、编辑、启停；工作台「设置 → 子智能体」与「专家」页保留，两边同一份数据。'
    );
    expect(ADMIN_AGENTS_COPY.readonlyTip).toBe(
      '当前账号只读：可以查看清单与状态；审核、编辑、停用需要对应的管理权限，请回工作台处理。'
    );
    expect(ADMIN_AGENTS_COPY.readonlyExpertFooter).toBe(
      '当前账号只读：只展示清单与状态；审核 / 编辑 / 停用请回工作台「专家」页。'
    );
    expect(ADMIN_AGENTS_COPY.errorText).toBe('智能体与专家清单没读出来 · 请稍后重试；已加载的内容不会丢。');
    expect(ADMIN_AGENTS_COPY.subagentFooter).toBe(
      '后台只做轻治理：直接改模型 / 推理档 / 启用；名称、描述、工具范围与提示词请回工作台「设置 → 子智能体」。'
    );
    expect(ADMIN_AGENTS_COPY.expertFooter).toBe(
      '后台做治理：查看、审核、编辑、停用；新建与「我的专家」请回工作台「专家」页。'
    );
    expect(ADMIN_AGENTS_COPY.subagentEmptyTitle).toBe('还没有子智能体');
    expect(ADMIN_AGENTS_COPY.subagentEmptyText).toBe(
      '内置的两个（通用执行 / 只读探索）已可用；需要更多请回工作台「设置 → 子智能体」新建。'
    );
    expect(ADMIN_AGENTS_COPY.expertEmptyTitle).toBe('还没有可用的专家');
    expect(ADMIN_AGENTS_COPY.expertEmptyText).toBe(
      '审核通过的专家会出现在这里；新建与提交审核请回工作台「专家」页。'
    );
    expect(ADMIN_AGENTS_COPY.editPendingNotice).toBe('保存后会回到待审核，审核通过前大家暂时用不了这位专家');
  });
});
