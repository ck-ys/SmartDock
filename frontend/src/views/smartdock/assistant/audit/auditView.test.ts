/**
 * Q20/Q22 审计页纯函数 + 接线守卫：
 * - 清理报告字段：表计数 / 文件数 / 自动化转交与取消 / 保留截止日 / 操作人 / 时间（缺失显示占位，不伪造 0）
 * - 跨租户操作日志：真实操作人 / 登录租户 / 目标租户 / 平台管理员标记（旧后端无字段时兼容空值）
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  auditLoginTenantLabel,
  auditOperatorLabel,
  auditTargetTenantLabel,
  cleanupReportRowView,
  formatAutomationCounts,
  formatTableCounts,
  isPlatformAdminAudit
} from './auditView';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');

describe('清理报告字段格式化', () => {
  it('表计数支持对象 / 数组 / JSON 字符串；空值显示占位不伪装成 0', () => {
    expect(formatTableCounts({ assistant_message: 120, assistant_memory: 8 })).toBe('assistant_message 120；assistant_memory 8');
    expect(formatTableCounts([{ tableName: 'assistant_message', count: 1200 }])).toBe('assistant_message 1,200');
    expect(formatTableCounts('{"assistant_conversation":3}')).toBe('assistant_conversation 3');
    expect(formatTableCounts({})).toBe('无');
    expect(formatTableCounts(null)).toBe('—');
    expect(formatTableCounts('not-json')).toBe('not-json');
  });

  it('自动化转交/取消数分开显示，缺失为 --，两者都缺失为 —', () => {
    expect(formatAutomationCounts({ automationTransferredCount: 2, automationCancelledCount: 1 })).toBe('转交 2 / 取消 1');
    expect(formatAutomationCounts({ automationTransferredCount: 0, automationCancelledCount: null })).toBe('转交 0 / 取消 --');
    expect(formatAutomationCounts({})).toBe('—');
  });

  it('整行字段：文件数 / 保留截止日 / 操作人 / 时间都严格格式化', () => {
    const view = cleanupReportRowView({
      id: '1001',
      tableCounts: { assistant_message: 5 },
      fileCount: 3,
      automationTransferredCount: 2,
      automationCancelledCount: 1,
      retentionDeadline: '2027-06-01',
      operatorName: '张三',
      createTime: '2026-12-16 10:00:00'
    });
    expect(view).toEqual({
      id: '1001',
      tableCountsText: 'assistant_message 5',
      fileCountText: '3',
      automationText: '转交 2 / 取消 1',
      retentionDeadlineText: '2027-06-01',
      operatorText: '张三',
      createTimeText: '2026-12-16 10:00:00'
    });
    const empty = cleanupReportRowView({});
    expect(empty.tableCountsText).toBe('—');
    expect(empty.fileCountText).toBe('--');
    expect(empty.automationText).toBe('—');
    expect(empty.retentionDeadlineText).toBe('—');
    expect(empty.operatorText).toBe('—');
    expect(empty.createTimeText).toBe('—');
  });
});

describe('跨租户操作日志字段（Q22）', () => {
  it('真实操作人优先 operatorName，缺失回退 userName / 用户 id / 占位', () => {
    expect(auditOperatorLabel({ operatorName: '平台管理员甲', userName: '旧名' })).toBe('平台管理员甲');
    expect(auditOperatorLabel({ userName: '李四' })).toBe('李四');
    expect(auditOperatorLabel({ userId: 42 })).toBe('用户 42');
    expect(auditOperatorLabel({})).toBe('—');
  });

  it('登录租户 / 目标租户缺失时显示占位；有名称与 ID 时都显示', () => {
    expect(auditLoginTenantLabel({ loginTenantId: '100', loginTenantName: '甲单位' })).toBe('甲单位（100）');
    expect(auditLoginTenantLabel({ loginTenantId: '100' })).toBe('100');
    expect(auditLoginTenantLabel({})).toBe('—');
    expect(auditTargetTenantLabel({ targetTenantId: '200', targetTenantName: '乙单位' })).toBe('乙单位（200）');
    expect(auditTargetTenantLabel({ targetTenantId: '200' })).toBe('200');
    expect(auditTargetTenantLabel({})).toBe('—');
  });

  it('平台管理员标记显式布尔或 operatorRole=platform_admin 才认，不猜', () => {
    expect(isPlatformAdminAudit({ platformAdmin: true })).toBe(true);
    expect(isPlatformAdminAudit({ operatorIsPlatformAdmin: true })).toBe(true);
    expect(isPlatformAdminAudit({ operatorRole: 'platform_admin' })).toBe(true);
    expect(isPlatformAdminAudit({ platformAdmin: false })).toBe(false);
    expect(isPlatformAdminAudit({})).toBe(false);
  });
});

describe('审计页接线：清理报告页签 + 跨租户操作日志列', () => {
  const page = read('./index.vue');
  const api = read('../../../../api/smartdock/assistant/retention.ts');

  it('保留说明 / 清理报告接口路径与导出契约集中在 retention API', () => {
    expect(api).toContain("url: '/assistant/retention/policy'");
    expect(api).toContain("url: '/assistant/retention/reports'");
    expect(api).toContain("download('/assistant/retention/reports/export'");
    expect(api).toContain("url: '/assistant/retention/my-data/delete'");
    expect(api).toContain("download('/assistant/retention/my-data/export'");
  });

  it('审计页新增「清理报告」页签：可查/分页/失败重试/空态/导出', () => {
    expect(page).toContain('清理报告');
    expect(page).toContain('listAssistantRetentionReports');
    expect(page).toContain('exportAssistantRetentionReports');
    expect(page).toContain('reportsError');
    expect(page).toContain('reportsLoading');
    expect(page).toContain('还没有清理报告');
    expect(page).toContain('清理报告暂时读不到');
    expect(page).toContain('导出清理报告');
    for (const field of ['表计数', '文件数', '自动化转交/取消', '保留截止日', '操作人', '时间']) {
      expect(page, `清理报告缺少字段列：${field}`).toContain(field);
    }
  });

  it('清理报告导出带 v-hasPermi 权限门禁；失败显示错误不伪造成功', () => {
    expect(page).toMatch(/v-hasPermi="\['smartdock:assistant:audit:query'\]"[^>]*@click="handleExportReports"/);
    expect(page).toContain('catch');
    expect(page).toContain('清理报告导出失败');
  });

  it('操作日志桌面表 + 手机卡显示真实操作人 / 登录租户 / 目标租户 / 平台管理员标记', () => {
    expect(page).toContain('auditOperatorLabel');
    expect(page).toContain('auditLoginTenantLabel');
    expect(page).toContain('auditTargetTenantLabel');
    expect(page).toContain('isPlatformAdminAudit');
    for (const label of ['登录租户', '目标租户', '平台管理员']) {
      expect(page).toContain(label);
    }
    expect(page).toContain('cleanupReportRowView');
  });

  it('写操作审计 API 类型允许跨租户字段可选（旧后端不下发也能读）', () => {
    const assistantApi = read('../../../../api/smartdock/assistant/index.ts');
    for (const field of ['operatorName', 'loginTenantId', 'targetTenantId', 'platformAdmin']) {
      expect(assistantApi).toContain(field);
    }
  });
});
