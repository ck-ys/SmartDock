import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { StorageLike } from '@/utils/scopeContext';

const { getExpertMock } = vi.hoisted(() => ({ getExpertMock: vi.fn() }));

vi.mock('@/api/smartdock/assistant/expert', () => ({
  getExpert: (...args: unknown[]) => getExpertMock(...args)
}));

import {
  cautiousHintText,
  cautiousNoticeSeenKey,
  cleanCautiousText,
  cleanProhibitedList,
  hasSeenCautiousNotice,
  loadCautiousBoundary,
  markCautiousNoticeSeen
} from './cautiousNotice';

function memoryStorage(): StorageLike & { map: Map<string, string> } {
  const map = new Map<string, string>();
  return {
    map,
    getItem: (key) => (map.has(key) ? map.get(key)! : null),
    setItem: (key, value) => {
      map.set(key, value);
    },
    removeItem: (key) => {
      map.delete(key);
    }
  };
}

beforeEach(() => {
  getExpertMock.mockReset();
});

describe('Q6-1 审慎提示纯函数 · 已读键与提示文案', () => {
  it('已读键形状固定：assistant:cautiousNoticeSeen:v1:<tenant>:<user>:<scope>:<expertId>', () => {
    expect(cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u1' }, 'personal', 'exp-1')).toBe('assistant:cautiousNoticeSeen:v1:t1:u1:personal:exp-1');
    expect(cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u1' }, 'company', 9)).toBe('assistant:cautiousNoticeSeen:v1:t1:u1:company:9');
  });

  it('按账号、租户、作用域、专家四项隔离；空专家 id 不生成键', () => {
    const base = cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u1' }, 'personal', 'exp-1');
    expect(cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u2' }, 'personal', 'exp-1')).not.toBe(base);
    expect(cautiousNoticeSeenKey({ tenantId: 't2', userId: 'u1' }, 'personal', 'exp-1')).not.toBe(base);
    expect(cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u1' }, 'tenant', 'exp-1')).not.toBe(base);
    expect(cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u1' }, 'personal', 'exp-2')).not.toBe(base);
    expect(cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u1' }, 'personal', '')).toBe('');
    expect(cautiousNoticeSeenKey({ tenantId: 't1', userId: 'u1' }, 'personal', null)).toBe('');
  });

  it('标记已读写 1：同账号同专家已读；换账号 / 换作用域 / 换专家都未读', () => {
    const store = memoryStorage();
    const id = { tenantId: 't1', userId: 'u1' };
    expect(hasSeenCautiousNotice(id, 'personal', 'exp-1', store)).toBe(false);
    markCautiousNoticeSeen(id, 'personal', 'exp-1', store);
    expect(store.map.get('assistant:cautiousNoticeSeen:v1:t1:u1:personal:exp-1')).toBe('1');
    expect(hasSeenCautiousNotice(id, 'personal', 'exp-1', store)).toBe(true);
    expect(hasSeenCautiousNotice({ tenantId: 't1', userId: 'u2' }, 'personal', 'exp-1', store)).toBe(false);
    expect(hasSeenCautiousNotice(id, 'company', 'exp-1', store)).toBe(false);
    expect(hasSeenCautiousNotice(id, 'personal', 'exp-2', store)).toBe(false);
  });

  it('存储抛错不阻断：标记不抛、已读回退 false；无专家 id 不写', () => {
    const throwing: StorageLike = {
      getItem: () => {
        throw new Error('blocked');
      },
      setItem: () => {
        throw new Error('quota');
      },
      removeItem: () => {
        throw new Error('blocked');
      }
    };
    expect(() => markCautiousNoticeSeen({ tenantId: 't1', userId: 'u1' }, 'personal', 'exp-1', throwing)).not.toThrow();
    expect(hasSeenCautiousNotice({ tenantId: 't1', userId: 'u1' }, 'personal', 'exp-1', throwing)).toBe(false);

    const store = memoryStorage();
    markCautiousNoticeSeen({ tenantId: 't1', userId: 'u1' }, 'personal', '', store);
    expect(store.map.size).toBe(0);
  });

  it('灰字文案严格对齐板面：仅 cautious=true 输出，含专家名与固定免责说明', () => {
    expect(cautiousHintText({ name: '财务分析顾问', cautious: true })).toBe('⚠ 财务分析顾问 · 仅作辅助参考，不替代专业机构或持证人员的判断');
    expect(cautiousHintText({ name: ' 财务分析顾问 ', cautious: true })).toBe('⚠ 财务分析顾问 · 仅作辅助参考，不替代专业机构或持证人员的判断');
    expect(cautiousHintText({ name: '软件工程专家', cautious: false })).toBe('');
    expect(cautiousHintText({ name: '未标审慎' })).toBe('');
    expect(cautiousHintText(null)).toBe('');
    expect(cautiousHintText({ name: '  ', cautious: true })).toBe('⚠ 该专家 · 仅作辅助参考，不替代专业机构或持证人员的判断');
  });

  it('清洗免责声明/禁止项：去首尾空白、过滤空项、兼容字符串禁止项', () => {
    expect(cleanCautiousText('  免责  ')).toBe('免责');
    expect(cleanCautiousText(null)).toBe('');
    expect(cleanProhibitedList([' 不推荐个股 ', '', '  ', 12])).toEqual(['不推荐个股']);
    expect(cleanProhibitedList('单一禁止项')).toEqual(['单一禁止项']);
    expect(cleanProhibitedList(null)).toEqual([]);
  });
});

describe('Q6-1 审慎提示纯函数 · 免责声明/禁止项元数据补取', () => {
  it('列表已带 disclaimer/prohibited：直接用，不请求详情', async () => {
    const res = await loadCautiousBoundary({
      id: 'exp-1',
      name: '财务分析顾问',
      cautious: true,
      disclaimer: ' 免责全文 ',
      prohibited: [' 不承诺收益 ', '']
    });
    expect(res).toEqual({ disclaimer: '免责全文', prohibited: ['不承诺收益'] });
    expect(getExpertMock).not.toHaveBeenCalled();
  });

  it('列表缺 disclaimer/prohibited：按专家 id 调 getExpert 补取并清洗', async () => {
    getExpertMock.mockResolvedValueOnce({
      id: 'exp-2',
      disclaimer: ' 金融分析内容仅作辅助参考 ',
      prohibited: ['不推荐具体个股或基金', '不承诺收益']
    });
    const res = await loadCautiousBoundary({ id: 'exp-2', name: '投研助理', cautious: true });
    expect(getExpertMock).toHaveBeenCalledWith('exp-2');
    expect(res).toEqual({
      disclaimer: '金融分析内容仅作辅助参考',
      prohibited: ['不推荐具体个股或基金', '不承诺收益']
    });
  });

  it('补取失败 / 非审慎 / 无 id：返回空边界不抛错；非审慎不请求详情', async () => {
    getExpertMock.mockRejectedValueOnce(new Error('404'));
    expect(await loadCautiousBoundary({ id: 'exp-3', cautious: true })).toEqual({ disclaimer: '', prohibited: [] });
    expect(getExpertMock).toHaveBeenCalledTimes(1);

    getExpertMock.mockReset();
    expect(await loadCautiousBoundary({ id: 'exp-4', cautious: false })).toEqual({ disclaimer: '', prohibited: [] });
    expect(getExpertMock).not.toHaveBeenCalled();

    expect(await loadCautiousBoundary({ cautious: true })).toEqual({ disclaimer: '', prohibited: [] });
    expect(getExpertMock).not.toHaveBeenCalled();
  });
});
