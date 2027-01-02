import { describe, expect, it } from 'vitest';
import { scopedAssistantKey } from '@/utils/scopeContext';
import {
  adoptLegacyModelPin,
  healModelPin,
  modelPickerHint,
  modelRowTag,
  modelRowTagLabel,
  nextModelPin
} from './modelPicker';

describe('Q5 模型选择器标签', () => {
  it('默认行只显示「默认」，即使 pin 正好是默认行也不叠「上次使用」', () => {
    expect(modelRowTag('900', '900', null)).toBe('default');
    expect(modelRowTag('900', '900', '900')).toBe('default');
    expect(modelRowTagLabel(modelRowTag('900', '900', '900'))).toBe('默认');
  });

  it('手选 pin 的非默认行显示「上次使用」；其它行不显示', () => {
    expect(modelRowTag('100', '900', '100')).toBe('last');
    expect(modelRowTagLabel('last')).toBe('上次使用');
    expect(modelRowTag('200', '900', '100')).toBe('');
    expect(modelRowTagLabel('')).toBe('');
  });

  it('无 pin 时非默认行没有任何标签', () => {
    expect(modelRowTag('100', '900', null)).toBe('');
    expect(modelRowTag('900', '900', null)).toBe('default');
  });
});

describe('Q5 pin 写入与自愈纯逻辑', () => {
  it('点默认行（或选默认模型）= 清 pin 恢复跟随', () => {
    expect(nextModelPin('900', '900')).toBeNull();
    expect(nextModelPin('100', '900')).toBe('100');
    expect(nextModelPin(null, '900')).toBeNull();
  });

  it('pin 失效自愈：选项已加载且命中保留，未命中清空；清单未加载不误删', () => {
    expect(healModelPin('900', ['100', '900'])).toBe('900');
    expect(healModelPin('900', ['100', '200'])).toBeNull();
    expect(healModelPin('900', [])).toBe('900');
    expect(healModelPin(null, ['100'])).toBeNull();
  });

  it('新 key 形状 = 租户 + 账号 + 范围（无 threadId）', () => {
    expect(scopedAssistantKey('modelPin', { tenantId: 't1', userId: '7' }, 'personal')).toBe(
      'assistant:modelPin:t1:7:personal'
    );
    expect(scopedAssistantKey('modelPin', { tenantId: 't2', userId: '7' }, 'company')).toBe(
      'assistant:modelPin:t2:7:company'
    );
  });

  it('旧 per-thread 键升级兼容：新键为空时收回最近非空 pin，且只认同账号同范围旧键', () => {
    const base = 'assistant:modelPin:t1:7:personal';
    const makeStorage = (entries: Record<string, string>) => {
      const keys = Object.keys(entries);
      return {
        get length() {
          return keys.length;
        },
        key: (i: number) => keys[i] ?? null,
        getItem: (k: string) => entries[k] ?? null
      };
    };
    expect(adoptLegacyModelPin(base, makeStorage({ [base]: '900' }))).toBeNull();
    expect(adoptLegacyModelPin(base, makeStorage({ 'assistant:modelPin:t1:8:personal:th1': '500' }))).toBeNull();
    expect(adoptLegacyModelPin(base, makeStorage({ 'assistant:modelPin:t1:7:company:th1': '500' }))).toBeNull();
    const hit = adoptLegacyModelPin(
      base,
      makeStorage({
        'assistant:modelPin:t1:7:personal:th1': '100',
        'assistant:modelPin:t1:7:personal:th2': '200',
        'assistant:modelPin:t1:7:personal:th3': '',
        'assistant:modelPin:t1:8:personal:th1': '500'
      })
    );
    expect(hit).toEqual({
      pin: '200',
      legacyKeys: [
        'assistant:modelPin:t1:7:personal:th1',
        'assistant:modelPin:t1:7:personal:th2',
        'assistant:modelPin:t1:7:personal:th3'
      ]
    });
  });
});

describe('Q4/Q5 模型选择器底部说明行', () => {
  it('从 Q4「换一个模型」打开：优先显示切换说明，不堆 Q5 说明', () => {
    const text = modelPickerHint({ mode: 'switch', hasPin: true, defaultProviderLabel: 'OpenRouter' });
    expect(text).toBe('选中只切换模型，不自动重发；回到卡片点「再问一次」');
    expect(text).not.toContain('上次使用');
    expect(text).not.toContain('新任务会');
  });

  it('普通打开且有非默认 pin：说明沿用「上次使用」并指出默认厂商与默认标签行', () => {
    const text = modelPickerHint({ mode: 'normal', hasPin: true, defaultProviderLabel: 'OpenRouter' });
    expect(text).toContain('新任务会沿用「上次使用」这一行');
    expect(text).toContain('OpenRouter');
    expect(text).toContain('带「默认」标签的那一行');
  });

  it('普通打开但没有 pin（默认即当前）：给简短跟随默认文案', () => {
    expect(modelPickerHint({ mode: 'normal', hasPin: false, defaultProviderLabel: 'OpenRouter' })).toBe(
      '新任务会跟随管理员设的默认模型'
    );
  });

  it('默认厂商名拿不到时仍说清去哪点，不编造厂商名', () => {
    const text = modelPickerHint({ mode: 'normal', hasPin: true, defaultProviderLabel: '' });
    expect(text).toContain('新任务会沿用「上次使用」这一行');
    expect(text).toContain('厂商里切到默认模型所在厂商');
  });

  it('默认行就在当前视图厂商里：说明点它即回默认、不点则沿用当前厂商的「上次使用」', () => {
    const text = modelPickerHint({ mode: 'normal', hasPin: true, defaultInView: true, viewProviderLabel: 'Magpie' });
    expect(text).toBe('这一行是管理员设的默认模型。点它就回到默认；不点的话，新任务会沿用你在 Magpie 里「上次使用」的那一行。');
    const noName = modelPickerHint({ mode: 'normal', hasPin: true, defaultInView: true });
    expect(noName).toBe('这一行是管理员设的默认模型。点它就回到默认；不点的话，新任务会沿用当前厂商里「上次使用」的那一行。');
  });
});
