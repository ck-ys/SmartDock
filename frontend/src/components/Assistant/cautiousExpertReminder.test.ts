/**
 * @vitest-environment jsdom
 *
 * Q6-1 审慎提示改版：非模态首次提醒卡 + 输入框下方灰字行 + 工作台源码接线守卫（2026-12-31 拍板 Q6-1）。
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, reactive } from 'vue';
import type { App } from 'vue';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const { getExpertMock } = vi.hoisted(() => ({ getExpertMock: vi.fn() }));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, getExpert: (...args: unknown[]) => getExpertMock(...args) };
});

import CautiousExpertReminder from './CautiousExpertReminder.vue';
import type { ScopeKey } from '@/utils/scopeContext';

const HERE = path.dirname(fileURLToPath(import.meta.url));

interface ReminderExposed {
  open: () => Promise<void> | void;
}

interface ReminderExpert {
  id?: number | string | null;
  name?: string | null;
  cautious?: boolean | null;
  disclaimer?: string | null;
  prohibited?: string[] | null;
}

const IDENTITY_A = { tenantId: 't1', userId: 'u1' };
const IDENTITY_B = { tenantId: 't1', userId: 'u2' };
const SEEN_KEY_A = 'assistant:cautiousNoticeSeen:v1:t1:u1:personal:exp-1';

const FULL_EXPERT: ReminderExpert = {
  id: 'exp-1',
  name: '财务分析顾问',
  cautious: true,
  disclaimer: '金融分析内容仅作辅助参考，不构成投资建议，不替代持牌投资顾问判断。',
  prohibited: ['不推荐具体个股或基金', '不承诺收益']
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

function unmount(): void {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
}

function mountReminder(opts: { expert?: ReminderExpert | null; identity?: { tenantId: string; userId: string }; scope?: ScopeKey }) {
  const state = reactive({
    expert: (opts.expert ?? null) as ReminderExpert | null,
    identity: opts.identity ?? IDENTITY_A,
    scope: (opts.scope ?? 'personal') as ScopeKey
  });
  let exposed: ReminderExposed | null = null;
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    setup() {
      return () =>
        h(CautiousExpertReminder, {
          expert: state.expert,
          identity: state.identity,
          scope: state.scope,
          ref: (el: unknown) => {
            exposed = el as ReminderExposed | null;
          }
        });
    }
  });
  app.mount(host);
  return {
    state,
    root: host,
    get exposed() {
      return exposed;
    }
  };
}

function cardIn(root: HTMLElement): HTMLElement | null {
  return root.querySelector<HTMLElement>('[data-cautious-reminder]');
}

function ackIn(card: HTMLElement): HTMLButtonElement {
  return card.querySelector<HTMLButtonElement>('[data-cautious-ack]') as HTMLButtonElement;
}

beforeEach(() => {
  localStorage.clear();
  getExpertMock.mockReset();
});

afterEach(() => {
  unmount();
  localStorage.clear();
  getExpertMock.mockReset();
});

describe('Q6-1 CautiousExpertReminder · 首次选中非模态提醒卡', () => {
  it('cautious=true 且元数据齐：首次选中直接显示提醒卡（标题含专家名 / 免责声明全文 / 禁止项 / 我知道了），不请求详情，不遮罩不抢焦点', async () => {
    const m = mountReminder({ expert: FULL_EXPERT });
    await flush();

    const card = cardIn(m.root);
    expect(card).not.toBeNull();
    expect(card!.textContent).toContain('审慎提示 · 财务分析顾问');
    expect(card!.textContent).toContain('免责声明');
    expect(card!.textContent).toContain(FULL_EXPERT.disclaimer);
    expect(card!.textContent).toContain('禁止项');
    expect(card!.textContent).toContain('不推荐具体个股或基金');
    expect(card!.textContent).toContain('不承诺收益');
    expect(ackIn(card!).textContent?.trim()).toBe('我知道了');
    expect(getExpertMock).not.toHaveBeenCalled();

    // 非模态：无 dialog / aria-modal / 遮罩，按钮不自动聚焦
    expect(card!.getAttribute('aria-modal')).toBeNull();
    expect(card!.getAttribute('role')).toBe('note');
    expect(document.querySelector('[role="dialog"], [aria-modal="true"], .mask, .overlay')).toBeNull();
    expect(ackIn(card!).hasAttribute('autofocus')).toBe(false);
    expect(document.activeElement).not.toBe(ackIn(card!));
  });

  it('列表缺 disclaimer/prohibited：等详情补取完成再显示一次（不先弹空卡），且只请求一次详情', async () => {
    let resolveDetail!: (v: unknown) => void;
    getExpertMock.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveDetail = resolve;
      })
    );
    const m = mountReminder({ expert: { id: 'exp-2', name: '投研助理', cautious: true } });
    await flush();

    // 详情未回来前不显示空白提醒卡（不闪）
    expect(cardIn(m.root)).toBeNull();
    expect(getExpertMock).toHaveBeenCalledTimes(1);
    expect(getExpertMock).toHaveBeenCalledWith('exp-2');

    resolveDetail({
      id: 'exp-2',
      disclaimer: '金融分析内容仅作辅助参考，不替代持牌投资顾问判断。',
      prohibited: ['不推荐具体个股或基金']
    });
    await flush();

    const card = cardIn(m.root);
    expect(card).not.toBeNull();
    expect(card!.textContent).toContain('审慎提示 · 投研助理');
    expect(card!.textContent).toContain('不替代持牌投资顾问判断');
    expect(card!.textContent).toContain('不推荐具体个股或基金');
    expect(getExpertMock).toHaveBeenCalledTimes(1);

    // 同一专家的元数据后到（父组件补上字段）不触发第二次补判/第二次请求，屏上仍只有一张卡
    m.state.expert = {
      id: 'exp-2',
      name: '投研助理',
      cautious: true,
      disclaimer: '金融分析内容仅作辅助参考，不替代持牌投资顾问判断。',
      prohibited: ['不推荐具体个股或基金']
    };
    await flush();
    expect(getExpertMock).toHaveBeenCalledTimes(1);
    expect(m.root.querySelectorAll('[data-cautious-reminder]').length).toBe(1);
  });

  it('点「我知道了」：关闭并写入本机已读键；重新挂载同账号同专家不再自动弹、不再请求详情', async () => {
    const first = mountReminder({ expert: FULL_EXPERT });
    await flush();
    const card = cardIn(first.root);
    expect(card).not.toBeNull();
    ackIn(card!).click();
    await flush();

    expect(cardIn(first.root)).toBeNull();
    expect(localStorage.getItem(SEEN_KEY_A)).toBe('1');

    unmount();
    getExpertMock.mockReset();
    const second = mountReminder({ expert: FULL_EXPERT });
    await flush();
    expect(cardIn(second.root)).toBeNull();
    expect(getExpertMock).not.toHaveBeenCalled();
  });

  it('已读后手动 open()（灰字「详情 ›」入口）仍可打开完整卡片；点我知道了关闭', async () => {
    localStorage.setItem(SEEN_KEY_A, '1');
    const m = mountReminder({ expert: FULL_EXPERT });
    await flush();
    expect(cardIn(m.root)).toBeNull();

    await m.exposed!.open();
    await flush();
    const card = cardIn(m.root);
    expect(card).not.toBeNull();
    expect(card!.textContent).toContain('审慎提示 · 财务分析顾问');
    expect(card!.textContent).toContain('免责声明');
    expect(card!.textContent).toContain(FULL_EXPERT.disclaimer);
    expect(card!.textContent).toContain('不承诺收益');

    ackIn(card!).click();
    await flush();
    expect(cardIn(m.root)).toBeNull();
  });

  it('已读后手动 open() 且列表元数据缺省：按需补取详情后展示免责声明/禁止项', async () => {
    localStorage.setItem('assistant:cautiousNoticeSeen:v1:t1:u1:personal:exp-2', '1');
    getExpertMock.mockResolvedValueOnce({
      id: 'exp-2',
      disclaimer: '健康建议仅作辅助参考。',
      prohibited: ['不替代医生诊断']
    });
    const m = mountReminder({ expert: { id: 'exp-2', name: '健康顾问', cautious: true } });
    await flush();
    expect(cardIn(m.root)).toBeNull();
    expect(getExpertMock).not.toHaveBeenCalled();

    await m.exposed!.open();
    await flush();
    const card = cardIn(m.root);
    expect(card).not.toBeNull();
    expect(card!.textContent).toContain('健康建议仅作辅助参考。');
    expect(card!.textContent).toContain('不替代医生诊断');
    expect(getExpertMock).toHaveBeenCalledTimes(1);
  });

  it('非审慎专家不显示提醒卡、不请求详情；从审慎切到非审慎立即隐藏', async () => {
    const nonCautious = mountReminder({ expert: { id: 'exp-5', name: '软件工程专家', cautious: false } });
    await flush();
    expect(cardIn(nonCautious.root)).toBeNull();
    expect(getExpertMock).not.toHaveBeenCalled();
    unmount();

    const m = mountReminder({ expert: FULL_EXPERT });
    await flush();
    expect(cardIn(m.root)).not.toBeNull();
    m.state.expert = { id: 'exp-6', name: '软件工程专家', cautious: false };
    await flush();
    expect(cardIn(m.root)).toBeNull();
    expect(getExpertMock).not.toHaveBeenCalled();
  });

  it('详情补取失败：卡片仍显示标题与「我知道了」，但不渲染空免责声明/禁止项块', async () => {
    getExpertMock.mockRejectedValueOnce(new Error('404'));
    const m = mountReminder({ expert: { id: 'exp-3', name: '社工顾问', cautious: true } });
    await flush();
    const card = cardIn(m.root);
    expect(card).not.toBeNull();
    expect(card!.textContent).toContain('审慎提示 · 社工顾问');
    expect(ackIn(card!)).not.toBeNull();
    expect(card!.querySelector('[data-cautious-disclaimer]')).toBeNull();
    expect(card!.querySelector('[data-cautious-prohibited]')).toBeNull();
  });

  it('按账号与专家隔离：账号 A 已读不影响账号 B；专家 A 已读不影响专家 B', async () => {
    const a = mountReminder({ expert: FULL_EXPERT, identity: IDENTITY_A });
    await flush();
    ackIn(cardIn(a.root)!).click();
    await flush();
    expect(cardIn(a.root)).toBeNull();
    unmount();

    const b = mountReminder({ expert: FULL_EXPERT, identity: IDENTITY_B });
    await flush();
    const cardB = cardIn(b.root);
    expect(cardB).not.toBeNull();
    ackIn(cardB!).click();
    await flush();
    expect(cardIn(b.root)).toBeNull();

    // 同一账号换另一个审慎专家：未读过 → 再弹一次
    b.state.expert = {
      id: 'exp-9',
      name: '健康顾问',
      cautious: true,
      disclaimer: '健康建议仅作辅助参考。',
      prohibited: ['不替代医生诊断']
    };
    await flush();
    expect(cardIn(b.root)).not.toBeNull();
    expect(localStorage.getItem('assistant:cautiousNoticeSeen:v1:t1:u2:personal:exp-1')).toBe('1');
    expect(localStorage.getItem('assistant:cautiousNoticeSeen:v1:t1:u2:personal:exp-9')).toBeNull();
  });
});

describe('Q6-1 源码接线守卫 · 去顶部横幅 / 输入框下灰字行 / 非模态提醒卡', () => {
  const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');
  const COMPOSER = read('Composer.vue');
  const WORKSPACE = read('AssistantWorkspace.vue');
  const REMINDER = read('CautiousExpertReminder.vue');
  const NOTICE = read('cautiousNotice.ts');

  it('AssistantWorkspace 不再导入/渲染顶部 CautiousExpertBanner（agent 与非 agent 两处均为 0），改挂提醒卡并接灰字 props/emit', () => {
    expect(WORKSPACE).not.toContain('CautiousExpertBanner');
    expect((WORKSPACE.match(/<CautiousExpertBanner\b/g) ?? []).length).toBe(0);
    expect(WORKSPACE).toContain("import CautiousExpertReminder from './CautiousExpertReminder.vue';");
    expect((WORKSPACE.match(/<CautiousExpertReminder\b/g) ?? []).length).toBe(1);
    expect(WORKSPACE).toContain(':expert="selectedExpert"');
    expect(WORKSPACE).toContain(':cautious-expert="selectedExpert"');
    expect(WORKSPACE).toContain('@cautious-detail="openCautiousReminder"');
    expect(WORKSPACE).toContain('function openCautiousReminder()');
    expect(WORKSPACE).toContain('cautiousReminderRef.value?.open()');
    // 提醒卡挂在输入区上方（composer 之前），不挡输入
    const reminderAt = WORKSPACE.indexOf('<CautiousExpertReminder');
    const composerAt = WORKSPACE.indexOf('<composer', reminderAt);
    expect(reminderAt).toBeGreaterThan(-1);
    expect(composerAt).toBeGreaterThan(reminderAt);
  });

  it('Composer 现有 hint 文案不变，其下新增仅 cautious 专家显示的灰字行 + 可聚焦「详情 ›」按钮', () => {
    expect(COMPOSER).toContain('<p class="hint">内容由 AI 生成，请注意核对</p>');
    const hintAt = COMPOSER.indexOf('<p class="hint">内容由 AI 生成，请注意核对</p>');
    const cautiousAt = COMPOSER.indexOf('class="hint cautious-hint"');
    const inputAt = COMPOSER.indexOf('<input ref="fileInputRef"');
    expect(cautiousAt).toBeGreaterThan(hintAt);
    expect(cautiousAt).toBeLessThan(inputAt);
    expect(COMPOSER).toContain('data-cautious-hint');
    expect(COMPOSER).toContain('{{ cautiousHint }}');
    expect(COMPOSER).toContain('data-cautious-detail');
    expect(COMPOSER).toContain('@click="emit(\'cautious-detail\')"');
    expect(COMPOSER).toContain('>详情 ›</button>');
    expect(COMPOSER).toContain('v-if="cautiousHint"');
    expect(COMPOSER).toMatch(/import \{[^}]*cautiousHintText[^}]*\} from '\.\/cautiousNotice';/);
    expect(COMPOSER).toContain('type CautiousExpertLike');
    expect(COMPOSER).toContain('cautiousExpert?: CautiousExpertLike | null;');
    expect(COMPOSER).toContain("'cautious-detail': [];");
    // 灰字样式只用设计令牌，不写字面色值/档外字号；窄屏可折行不横向溢出
    const styleAt = COMPOSER.indexOf('.cautious-hint {');
    expect(styleAt).toBeGreaterThan(-1);
    const styleBlock = COMPOSER.slice(styleAt, styleAt + 900);
    expect(styleBlock).toContain('font-size: var(--dcs-font-xs);');
    expect(styleBlock).toContain('color: var(--dcs-text-secondary);');
    expect(styleBlock).toContain('line-height: 1.5;');
    expect(styleBlock).toContain('overflow-wrap: anywhere;');
    expect(styleBlock).not.toMatch(/font-size:\s*\d+px/);
  });

  it('CautiousExpertReminder 是非模态卡片：复用元数据补取、已读读写、标题/免责声明/禁止项/「我知道了」，无遮罩无自动聚焦', () => {
    expect(REMINDER).toContain("from './cautiousNotice'");
    expect(REMINDER).toContain('loadCautiousBoundary');
    expect(REMINDER).toContain('hasSeenCautiousNotice');
    expect(REMINDER).toContain('markCautiousNoticeSeen');
    expect(REMINDER).toContain('审慎提示 · {{ expertName }}');
    expect(REMINDER).toContain('免责声明');
    expect(REMINDER).toContain('禁止项');
    expect(REMINDER).toContain('我知道了');
    expect(REMINDER).toContain('defineExpose({ open, acknowledge })');
    expect(REMINDER).not.toMatch(/aria-modal/);
    expect(REMINDER).not.toMatch(/position:\s*fixed/);
    expect(REMINDER).not.toMatch(/autofocus/i);
    expect(REMINDER).not.toContain('ElMessageBox');
    // 共用纯函数模块保留详情补取逻辑，且既有文案取自专家元数据不改写
    expect(NOTICE).toContain('getExpert(');
    expect(NOTICE).toContain('assistant:cautiousNoticeSeen:v1:');
    expect(REMINDER).not.toContain('不推荐具体个股或基金');
    // 补取失败/空结果不缓存：手动点「详情 ›」可重试，不被空结果锁死
    expect(REMINDER).toContain('loadCache.promise === promise');
    expect(REMINDER).toContain('loadCache = null;');
    expect(REMINDER).toContain('!boundary.disclaimer && !boundary.prohibited.length');
  });
});
