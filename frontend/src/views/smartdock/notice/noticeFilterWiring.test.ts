// @vitest-environment jsdom
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import NoticePage, {
  NOTICE_TYPE_FILTERS,
  filterNoticeRows,
  isArchivedNotice,
  noticeTypeLabel
} from './index.vue';

const src = readFileSync(resolve(__dirname, 'index.vue'), 'utf8');

describe('我的消息按类型筛选 + 归档兼容（Q6.1 / Q6.3）', () => {
  it('类型徽标覆盖后端真实使用的类型，不再把模型异常 / 低分复核显示成通用通知', () => {
    expect(noticeTypeLabel('MODEL_HEALTH_DOWN')).toBe('[模型异常]');
    expect(noticeTypeLabel('PROFILE_REACH')).toBe('[低分复核]');
    expect(noticeTypeLabel('WALLET_RECONCILE_MISMATCH')).toBe('[对账]');
    expect(noticeTypeLabel('WALLET_EXHAUSTED')).toBe('[余额]');
    expect(noticeTypeLabel('DAILY_DIGEST')).toBe('[每日摘要]');
    expect(noticeTypeLabel('CREDIT_BOOST_EXPIRING')).toBe('[加油包到期]');
    expect(noticeTypeLabel('UNKNOWN_CODE')).toBe('[通知]');
  });

  it('后端 CreditAlertScheduler 发出的每种积分告警类型，前端徽标与筛选都必须认识', () => {
    const javaSrc = readFileSync(
      resolve(__dirname, '../../../../../backend/ruoyi-modules/ruoyi-ai-billing/src/main/java/com/smartdock/service/support/CreditAlertScheduler.java'),
      'utf8'
    );
    const types = Array.from(javaSrc.matchAll(/publishCreditAlert\([^,]+,\s*"([A-Z_]+)"/g)).map((m) => m[1]);
    expect(types.length).toBeGreaterThanOrEqual(6);
    expect(types).toContain('CREDIT_BOOST_EXPIRING');
    const filterValues = NOTICE_TYPE_FILTERS.map((o) => o.value);
    for (const type of types) {
      expect(noticeTypeLabel(type), `徽标缺 ${type}`).not.toBe('[通知]');
      expect(filterValues, `筛选缺 ${type}`).toContain(type);
    }
  });

  it('类型筛选下拉选项只显示人话标签，覆盖常见消息类型', () => {
    const values = NOTICE_TYPE_FILTERS.map((o) => o.value);
    expect(values).toEqual(expect.arrayContaining(['PROFILE_REACH', 'WALLET_RECONCILE_MISMATCH', 'MODEL_HEALTH_DOWN', 'DAILY_DIGEST']));
    for (const option of NOTICE_TYPE_FILTERS) {
      expect(option.label.trim().length).toBeGreaterThan(0);
      expect(option.label).not.toContain('_');
    }
  });

  it('归档消息不进入列表（兼容后端新增的归档字段）', () => {
    expect(isArchivedNotice({ archived: true })).toBe(true);
    expect(isArchivedNotice({ archived: '1' })).toBe(true);
    expect(isArchivedNotice({ archiveFlag: '1' })).toBe(true);
    expect(isArchivedNotice({ archive_flag: '1' })).toBe(true);
    expect(isArchivedNotice({ archived: false, readFlag: '0' })).toBe(false);

    const rows = [
      { id: '1', noticeType: 'PROFILE_REACH', title: '复核', readFlag: '0' },
      { id: '2', noticeType: 'PROFILE_REACH', title: '已归档', readFlag: '0', archived: '1' },
      { id: '3', noticeType: 'MODEL_HEALTH_DOWN', title: '模型', readFlag: '0' }
    ] as any[];
    expect(filterNoticeRows(rows, { type: 'PROFILE_REACH' }).map((r) => r.id)).toEqual(['1']);
    expect(filterNoticeRows(rows, {}).map((r) => r.id)).toEqual(['1', '3']);
  });

  it('页面提供类型筛选并随查询参数传给后端', () => {
    expect(src).toContain('v-model="query.noticeType"');
    expect(src).toContain('noticeType: query.noticeType || undefined');
    expect(src).toContain('全部类型');
    expect(src).toContain('onTypeChange');
    expect(src).not.toContain('params.pageSize = 500');
    expect(src).toContain('total.value = res.total');
  });
});
