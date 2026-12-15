import { describe, expect, it } from 'vitest';
import {
  approveToastText,
  buildPendingQuery,
  categoryLabel,
  EMPTY_HINT,
  FILE_REVIEW_PAGE_PATH,
  formatSize,
  inboxBanner,
  REJECT_QUICK,
  validateRejectReason
} from './reviewInboxActions';

/**
 * F4 待审文件收件箱：纯函数单测（页面只负责摆，逻辑全在这里）。
 * 覆盖查询形状 / 驳回理由边界 / 通过提示两态 / 类别七种与未知 / 大小三档 / 提示条四情形。
 */

describe('buildPendingQuery', () => {
  it('固定 PENDING 状态，页码页大小原样带入', () => {
    expect(buildPendingQuery(2, 20)).toEqual({ status: 'PENDING', pageNum: 2, pageSize: 20 });
  });
});

describe('validateRejectReason', () => {
  it('空串与 1 个字都要求至少 2 个字', () => {
    expect(validateRejectReason('')).toBe('理由至少 2 个字');
    expect(validateRejectReason('好')).toBe('理由至少 2 个字');
  });

  it('只算去掉首尾空格后的长度（空白填充不算数）', () => {
    expect(validateRejectReason('  好  ')).toBe('理由至少 2 个字');
  });

  it('正好 2 个字通过', () => {
    expect(validateRejectReason('可以')).toBe('');
  });

  it('正好 500 个字通过', () => {
    expect(validateRejectReason('a'.repeat(500))).toBe('');
  });

  it('501 个字提示最多 500 个字', () => {
    expect(validateRejectReason('a'.repeat(501))).toBe('理由最多 500 个字');
  });
});

describe('approveToastText', () => {
  it('有 success 时返回成功提示', () => {
    expect(approveToastText({ success: ['1'], conflict: [] })).toEqual({
      kind: 'success',
      text: '已通过，上传人现在可以下载了'
    });
  });

  it('只落在 conflict 时返回已被处理的警告', () => {
    expect(approveToastText({ success: [], conflict: ['1'] })).toEqual({
      kind: 'warning',
      text: '这个文件已被别人处理'
    });
  });
});

describe('categoryLabel', () => {
  it('七种类别各有中文名', () => {
    expect(categoryLabel('IMAGE')).toBe('图片');
    expect(categoryLabel('VIDEO')).toBe('视频');
    expect(categoryLabel('AUDIO')).toBe('音频');
    expect(categoryLabel('DOCUMENT')).toBe('文档');
    expect(categoryLabel('TEXT')).toBe('文本');
    expect(categoryLabel('ARCHIVE')).toBe('压缩包');
    expect(categoryLabel('OTHER')).toBe('其他');
  });

  it('未知值原样返回', () => {
    expect(categoryLabel('PDF')).toBe('PDF');
  });
});

describe('formatSize', () => {
  it('不足 1KB 显示整数 B', () => {
    expect(formatSize(820)).toBe('820 B');
  });

  it('KB 档保留必要的小数（340.0 收成 340）', () => {
    expect(formatSize(340 * 1024)).toBe('340 KB');
  });

  it('MB 档保留 1 位小数', () => {
    expect(formatSize(Math.round(1.2 * 1024 * 1024))).toBe('1.2 MB');
  });
});

describe('inboxBanner', () => {
  const base = { moduleLoaded: true, moduleOpen: false, canEdit: false, fullPageReachable: false };

  it('模块目录没读出来时不显示提示条', () => {
    expect(inboxBanner({ ...base, moduleLoaded: false })).toBeNull();
  });

  it('模块关着且成员不能开关：只给说明，不给按钮', () => {
    const banner = inboxBanner(base);
    expect(banner?.text).toBe(
      '文件安全模块已关闭：上传 / 下载的审查闸仍然生效，这里只保留通过 / 驳回；检测记录、统计与配置要打开模块后查看。'
    );
    expect(banner?.action).toBeUndefined();
  });

  it('模块关着且能开关：给「去开启」按钮', () => {
    const banner = inboxBanner({ ...base, canEdit: true });
    expect(banner?.action).toEqual({ label: '去开启', to: '/agent/modules' });
  });

  it('模块开着但完整页路由没有：只给说明', () => {
    const banner = inboxBanner({ ...base, moduleOpen: true });
    expect(banner?.text).toBe('文件安全模块已打开：完整的审核中心在「文件安全 → 文件审核」，这里是最小收件箱。');
    expect(banner?.action).toBeUndefined();
  });

  it('模块开着且完整页可达：给「去完整页面」按钮，指向真实路由 /risk/file-review', () => {
    expect(FILE_REVIEW_PAGE_PATH).toBe('/risk/file-review');
    const banner = inboxBanner({ ...base, moduleOpen: true, fullPageReachable: true });
    expect(banner?.action).toEqual({ label: '去完整页面', to: FILE_REVIEW_PAGE_PATH });
  });
});

describe('常量', () => {
  it('快捷理由三句 + 空态提示', () => {
    expect(REJECT_QUICK).toEqual(['文件内容与业务无关', '包含敏感信息', '请补充说明后重新上传']);
    expect(EMPTY_HINT).toBe('被拦下的上传会出现在这里');
  });
});
