/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick, reactive } from 'vue';
import type { App } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import type { ExpertDetailVo } from '@/api/smartdock/assistant/expert';

const api = vi.hoisted(() => ({
  getExpert: vi.fn(),
  toggleExpert: vi.fn()
}));
const routerMock = vi.hoisted(() => ({
  push: vi.fn(() => Promise.resolve())
}));
const ep = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn()
}));

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, ...api };
});
vi.mock('vue-router', async (importOriginal) => {
  const actual = await importOriginal<typeof import('vue-router')>();
  return { ...actual, useRouter: () => ({ push: routerMock.push }) };
});
vi.mock('element-plus', () => ({ ElMessage: { success: ep.success, error: ep.error } }));

import { useUserStore } from '@/store/modules/user';
import { resetExpertBridge, takePendingExpert } from '@/views/smartdock/agent/bridge';
import ExpertDetailDialog from './ExpertDetailDialog.vue';

/** 工单 D：详情弹窗（权限显隐 / 开关失败回滚 / 三格能力文案 / 复制问法 / 不显示 ID）。 */

const DETAIL: ExpertDetailVo = {
  id: 9001,
  slug: 'contract-review',
  name: '合同审阅',
  color: '#e5484d',
  category: '法务合规',
  tags: ['条款风险', '缺失条款'],
  quickPrompts: ['问法一', '问法二'],
  description: '逐条审合同条款',
  publishStatus: 'shared',
  sourceKind: 'manual',
  builtin: false,
  enabled: true,
  canEdit: true,
  ownerId: 7,
  ownerName: '我',
  lastRejectReason: null,
  lockVersion: 3,
  publishedAt: '2026-12-20 10:00:00',
  toolsMode: 'all',
  toolCount: null,
  systemPrompt: '你是合同审阅专家',
  modelConfigId: 9,
  thinkTier: 'balanced',
  allowedTools: ['read_file'],
  injectConventions: true
};

const MEMBER_DETAIL: ExpertDetailVo = {
  ...DETAIL,
  ownerId: 8,
  ownerName: '别人',
  canEdit: false,
  systemPrompt: null,
  modelConfigId: null,
  thinkTier: null,
  allowedTools: null,
  injectConventions: null
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 10): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

function setUser(id: number | string, perms: string[] = ['*:*:*']): void {
  const store = useUserStore();
  store.userId = id;
  store.permissions = perms;
}

async function mount(props: Record<string, unknown> = {}): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(ExpertDetailDialog, { expertId: DETAIL.id, canManage: true, ...props }) });
  app.mount(host);
  await flush();
  return host;
}

beforeEach(() => {
  setActivePinia(createPinia());
  resetExpertBridge();
  vi.clearAllMocks();
  setUser(7);
  api.getExpert.mockResolvedValue(DETAIL);
  api.toggleExpert.mockResolvedValue({ ...DETAIL, enabled: false });
  ep.success.mockReset();
  ep.error.mockReset();
});

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  resetExpertBridge();
  // 清掉可能被测试改写的 clipboard
  try {
    delete (window.navigator as unknown as { clipboard?: unknown }).clipboard;
  } catch {
    /* ignore */
  }
});

describe('ExpertDetailDialog · 成员视角', () => {
  it('成员：无开关、无「查看提示词」，按钮文案「使用」，不渲染专家 ID', async () => {
    api.getExpert.mockResolvedValueOnce(MEMBER_DETAIL);
    const root = await mount({ canManage: false });
    expect(root.querySelector('[role="dialog"]')).not.toBeNull();
    expect(root.querySelector('[role="switch"]')).toBeNull();
    expect(root.textContent ?? '').not.toContain('查看提示词');
    expect(root.querySelector('.exd-call')?.textContent ?? '').toContain('使用');
    const text = root.textContent ?? '';
    expect(text).not.toContain('9001');
    expect(text).not.toContain('contract-review');
    expect(text).not.toContain('ID');
  });
});

describe('ExpertDetailDialog · 头像图标（2026-12-22 专家二期 Q3-1）', () => {
  it('合法 lucide / emoji 显示图标而不是首字；无图标回落首字', async () => {
    api.getExpert.mockResolvedValueOnce({ ...DETAIL, icon: 'lucide:file-text' });
    const root = await mount({ canManage: true });
    expect(root.querySelector('.exd-av .pico.is-lucide')).not.toBeNull();
    expect(root.querySelector('.exd-av')?.textContent?.trim() ?? '').not.toContain('合');

    app?.unmount();
    host?.remove();
    api.getExpert.mockResolvedValueOnce({ ...DETAIL, icon: '📄' });
    const root2 = await mount({ canManage: true });
    expect(root2.querySelector('.exd-av .pico.is-emoji')?.textContent).toBe('📄');

    app?.unmount();
    host?.remove();
    api.getExpert.mockResolvedValueOnce({ ...DETAIL, icon: null });
    const root3 = await mount({ canManage: true });
    expect(root3.querySelector('.exd-av .pico')).toBeNull();
    expect(root3.querySelector('.exd-av')?.textContent?.trim()).toBe('合');
  });
});

describe('ExpertDetailDialog · 管理员开关', () => {
  it('管理员且非预置：开关调 toggle；失败回滚并提示后端 msg', async () => {
    api.toggleExpert.mockRejectedValueOnce({ msg: '没有权限' });
    const root = await mount({ canManage: true });
    const sw = root.querySelector('[role="switch"]') as HTMLButtonElement;
    expect(sw).not.toBeNull();
    expect(sw.getAttribute('aria-checked')).toBe('true');
    sw.click();
    await flush();
    expect(api.toggleExpert).toHaveBeenCalledWith(9001, false);
    expect(root.querySelector('[role="switch"]')?.getAttribute('aria-checked')).toBe('true');
    expect(root.textContent ?? '').toContain('没有权限');
  });

  it('管理员开关成功：更新为停用并通知父级刷新', async () => {
    const onUpdated = vi.fn();
    const root = await mount({ canManage: true, onUpdated });
    (root.querySelector('[role="switch"]') as HTMLButtonElement).click();
    await flush();
    expect(api.toggleExpert).toHaveBeenCalledWith(9001, false);
    expect(root.querySelector('[role="switch"]')?.getAttribute('aria-checked')).toBe('false');
    expect(onUpdated).toHaveBeenCalled();
  });

  it('预置专家管理员同样有开关（计划 3.4：预置专家可启停不可删；批量启停就能停预置，详情里不给开关两头对不上）', async () => {
    api.getExpert.mockResolvedValueOnce({ ...DETAIL, builtin: true, sourceKind: 'builtin' });
    const root = await mount({ canManage: true });
    const sw = root.querySelector('[role="switch"]');
    expect(sw).not.toBeNull();
    expect(sw?.getAttribute('aria-checked')).toBe('true');
  });

  it('草稿 / 待审 / 已驳回不显示开关', async () => {
    for (const publishStatus of ['draft', 'pending', 'rejected'] as const) {
      app?.unmount();
      host?.remove();
      api.getExpert.mockResolvedValueOnce({ ...DETAIL, publishStatus });
      const root = await mount({ canManage: true });
      expect(root.querySelector('[role="switch"]'), publishStatus).toBeNull();
    }
  });
});

describe('ExpertDetailDialog · 三格说明与文案', () => {
  it('all / readonly / custom 三种能力文案与类型、可用范围', async () => {
    const root = await mount({ canManage: true });
    expect(root.querySelector('.exd-facts')?.textContent ?? '').toContain('全部工具');
    expect(root.querySelector('.exd-facts')?.textContent ?? '').toContain('自建');
    // DSFlash D-11：去词不是换词——去掉「可用范围」整格，不再换成「全单位共用 / 可用范围」等新作用域词
    const factsText = root.querySelector('.exd-facts')?.textContent ?? '';
    expect(factsText).not.toContain('同租户');
    expect(factsText).not.toContain('可见范围');
    expect(factsText).not.toContain('可用范围');
    expect(factsText).not.toContain('全单位共用');
    expect(root.querySelectorAll('.exd-fact').length).toBe(2);

    app?.unmount();
    host?.remove();
    api.getExpert.mockResolvedValueOnce({ ...DETAIL, toolsMode: 'readonly', toolCount: null });
    const root2 = await mount({ canManage: true });
    expect(root2.querySelector('.exd-facts')?.textContent ?? '').toContain('只读工具');

    app?.unmount();
    host?.remove();
    api.getExpert.mockResolvedValueOnce({ ...DETAIL, toolsMode: 'custom', toolCount: 3 });
    const root3 = await mount({ canManage: true });
    // 示意图 hy-detail：自定义工具只写「3 项」——下面一行本来就是标签「能力」，值里再写一遍「· 能力」是重复
    const facts3 = root3.querySelector('.exd-facts')?.textContent ?? '';
    expect(facts3).toContain('3 项');
    expect(facts3).not.toContain('· 能力');
  });

  it('底部一行：示例问法 N 条 · 状态徽标（去「同租户可见」）', async () => {
    const root = await mount({ canManage: true });
    const foot = root.querySelector('.exd-foot')?.textContent ?? '';
    expect(foot).toContain('示例问法：2 条');
    expect(foot).toContain('已共享');
    // 2026-12-27 工作包 B（Q3-4）：底部不再写「同租户可见」
    expect(foot).not.toContain('同租户');
  });

  it('作者（非管理员）也能看到「查看提示词」并展开提示词', async () => {
    setUser(7, ['smartdock:assistant:use']);
    const root = await mount({ canManage: false });
    const btn = root.querySelector('.exd-prompt-btn') as HTMLButtonElement;
    expect(btn).not.toBeNull();
    btn.click();
    await flush();
    expect(root.textContent ?? '').toContain('你是合同审阅专家');
  });
});

describe('ExpertDetailDialog · 复制与召唤', () => {
  it('复制问法：写入剪贴板并出轻提示', async () => {
    const writeText = vi.fn(() => Promise.resolve());
    Object.defineProperty(window.navigator, 'clipboard', { value: { writeText }, configurable: true });
    const root = await mount({ canManage: true });
    const copyBtn = root.querySelector('.exd-copy') as HTMLButtonElement;
    copyBtn.click();
    await flush();
    expect(writeText).toHaveBeenCalledWith('问法一');
    expect(ep.success).toHaveBeenCalledWith('已复制');
  });

  it('点「召唤」：关闭弹窗、写入待选专家并回 /agent 新任务', async () => {
    const onClose = vi.fn();
    const root = await mount({ canManage: true, onClose });
    (root.querySelector('.exd-call') as HTMLButtonElement).click();
    await flush();
    expect(onClose).toHaveBeenCalled();
    expect(routerMock.push).toHaveBeenCalledWith('/agent');
    const pending = takePendingExpert();
    expect(pending?.id).toBe(9001);
    expect(pending?.name).toBe('合同审阅');
  });

  it('示例问法文字不可点：只有右侧复制按钮（板上只授权了「可复制」，点文字就跳走是板外交互）', async () => {
    const onClose = vi.fn();
    const root = await mount({ canManage: true, onClose });
    const text = root.querySelector('.exd-prompt') as HTMLElement;
    expect(text.tagName).toBe('SPAN');
    expect(getComputedStyle(text).cursor).not.toBe('pointer');
    text.click();
    await flush();
    expect(onClose).not.toHaveBeenCalled();
    expect(routerMock.push).not.toHaveBeenCalled();
    expect(takePendingExpert()).toBeNull();
    expect(root.querySelectorAll('.exd-copy')).toHaveLength(2);
  });

  it('详情加载失败：显示后端 msg 与重试', async () => {
    api.getExpert.mockRejectedValueOnce({ msg: '详情读取失败' });
    const root = await mount({ canManage: true });
    expect(root.textContent ?? '').toContain('详情读取失败');
    api.getExpert.mockResolvedValueOnce(DETAIL);
    (root.querySelector('.exd-retry') as HTMLButtonElement).click();
    await flush();
    expect(root.textContent ?? '').toContain('合同审阅');
  });

  it('读取中 / 失败态也有关闭按钮（2026-12-22 真机：失败态只有「重试」，遮罩关不掉）', async () => {
    let reject!: (e: unknown) => void;
    api.getExpert.mockImplementationOnce(() => new Promise((_, rj) => {
      reject = rj;
    }));
    const onClose = vi.fn();
    const root = await mount({ onClose });
    expect(root.textContent).toContain('正在读取');
    expect(root.querySelectorAll('.exd-close')).toHaveLength(1);
    (root.querySelector('.exd-close') as HTMLElement).click();
    await flush();
    expect(onClose).toHaveBeenCalledTimes(1);
    reject({ msg: '详情读取失败' });
    await flush();
    expect(root.textContent).toContain('详情读取失败');
    expect(root.querySelectorAll('.exd-close')).toHaveLength(1);
    (root.querySelector('.exd-close') as HTMLElement).click();
    await flush();
    expect(onClose).toHaveBeenCalledTimes(2);
  });

  it('焦点圈与归还：打开聚焦详情弹窗、Tab/Shift+Tab 圈内循环，Esc 关闭后焦点回到触发钮', async () => {
    const trigger = document.createElement('button');
    trigger.textContent = '打开详情';
    document.body.appendChild(trigger);
    trigger.focus();
    host = document.createElement('div');
    document.body.appendChild(host);
    const state = reactive<{ expertId: number | string | null }>({ expertId: DETAIL.id });
    app = createApp({
      render: () =>
        h(ExpertDetailDialog, { expertId: state.expertId, canManage: true, onClose: () => (state.expertId = null) })
    });
    app.mount(host);
    await flush();
    const dialog = host.querySelector('.exd-dialog') as HTMLElement;
    expect(document.activeElement).toBe(dialog);
    const focusables = Array.from(
      dialog.querySelectorAll<HTMLElement>(
        'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
      )
    );
    expect(focusables.length).toBeGreaterThan(1);
    const first = focusables[0];
    const last = focusables[focusables.length - 1];
    last.focus();
    dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(first);
    first.focus();
    dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Tab', shiftKey: true, bubbles: true, cancelable: true }));
    expect(document.activeElement).toBe(last);

    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }));
    await flush();
    expect(state.expertId).toBeNull();
    expect(document.activeElement).toBe(trigger);
    trigger.remove();
  });

  it('Esc 关弹窗；提示词展开时第一次 Esc 只收起提示词', async () => {
    const onClose = vi.fn();
    const root = await mount({ onClose });
    (root.querySelector('.exd-prompt-btn') as HTMLButtonElement).click();
    await flush();
    expect(root.querySelector('.exd-system')).toBeTruthy();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await flush();
    expect(root.querySelector('.exd-system')).toBeNull();
    expect(onClose).not.toHaveBeenCalled();
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
    await flush();
    expect(onClose).toHaveBeenCalledTimes(1);
  });
});

describe('ExpertDetailDialog · 头部关闭钮结构（2026-12-22 加固）', () => {
  it('关闭钮是 .exd-head-ops 的兄弟节点而不是子节点（手机档操作区换行时关闭钮仍留在右上角）', async () => {
    const root = await mount({ canManage: true });
    const head = root.querySelector('.exd-head') as HTMLElement;
    const ops = root.querySelector('.exd-head-ops') as HTMLElement;
    const close = head.querySelector('.exd-close') as HTMLButtonElement;
    expect(ops).not.toBeNull();
    expect(close).not.toBeNull();
    expect(close.parentElement).toBe(head);
    expect(ops.contains(close)).toBe(false);
    expect(close.previousElementSibling).toBe(ops);
    close.click();
    await flush();
  });

  it('管理员 + 已停用（非预置）：同样显示开关，aria-checked=false', async () => {
    api.getExpert.mockResolvedValueOnce({ ...DETAIL, publishStatus: 'disabled', enabled: false });
    const root = await mount({ canManage: true });
    const sw = root.querySelector('[role="switch"]');
    expect(sw).not.toBeNull();
    expect(sw?.getAttribute('aria-checked')).toBe('false');
    expect(root.querySelector('.exd-toggle-label')?.textContent?.trim()).toBe('已停用');
  });
});

describe('ExpertDetailDialog · 能力格三态不重复「· 能力」', () => {
  it('all / readonly / custom(0 项) 的能力值各自正确且都不自带「· 能力」', async () => {
    const cases: Array<[Partial<ExpertDetailVo>, string]> = [
      [{ toolsMode: 'all', toolCount: null }, '全部工具'],
      [{ toolsMode: 'readonly', toolCount: null }, '只读工具'],
      [{ toolsMode: 'custom', toolCount: 0 }, '0 项']
    ];
    for (const [patch, expected] of cases) {
      api.getExpert.mockResolvedValueOnce({ ...DETAIL, ...patch });
      const root = await mount({ canManage: true });
      const facts = root.querySelector('.exd-facts')?.textContent ?? '';
      expect(facts).toContain(expected);
      expect(facts).not.toContain('· 能力');
      app?.unmount();
      app = null;
      host?.remove();
      host = null;
    }
  });
});

const HERE = path.dirname(fileURLToPath(import.meta.url));
const DIALOG_SRC = fs.readFileSync(path.resolve(HERE, 'ExpertDetailDialog.vue'), 'utf8');

/** 按花括号配对取块（CSS/SCSS 里没有字符串花括号）。 */
function braceBlock(src: string, head: string): string {
  const at = src.indexOf(head);
  if (at < 0) throw new Error(`找不到块：${head}`);
  const open = src.indexOf('{', at);
  let depth = 0;
  for (let i = open; i < src.length; i++) {
    if (src[i] === '{') depth++;
    else if (src[i] === '}') {
      depth--;
      if (depth === 0) return src.slice(open + 1, i);
    }
  }
  throw new Error(`括号不配对：${head}`);
}

/** 取包含指定声明的规则块的选择器头（从上一个块边界到 `{`）。 */
function ruleHeadOf(src: string, decl: string): string {
  const at = src.indexOf(decl);
  if (at < 0) throw new Error(`找不到声明：${decl}`);
  const open = src.lastIndexOf('{', at);
  let start = open;
  while (start > 0 && src[start - 1] !== '}' && src[start - 1] !== '{') start--;
  return src.slice(start, open).trim();
}

describe('ExpertDetailDialog · 手机档开关（源码守卫）', () => {
  const MOBILE_HEAD = '@media (max-width: 640px)';
  const mobile = braceBlock(DIALOG_SRC, MOBILE_HEAD);
  const base = DIALOG_SRC.slice(0, DIALOG_SRC.indexOf(MOBILE_HEAD));

  it('胶囊开关规则（宽 52 × 高 30）写在手机档媒体查询里；桌面档仍是 32 × 18', () => {
    const mobileSwitch = braceBlock(mobile, '.exd-switch {');
    expect(mobileSwitch).toMatch(/width:\s*52px/);
    expect(mobileSwitch).toMatch(/height:\s*30px/);
    const baseSwitch = braceBlock(base, '.exd-switch {');
    expect(baseSwitch).toMatch(/width:\s*32px/);
    expect(baseSwitch).toMatch(/height:\s*18px/);
  });

  it('44px 最小点按高度分组含关闭钮、不含开关', () => {
    const groupHead = ruleHeadOf(mobile, 'min-height: 44px');
    expect(groupHead).toContain('.exd-close');
    expect(groupHead).not.toContain('.exd-switch');
    const group = braceBlock(mobile, groupHead);
    expect(group).toMatch(/min-height:\s*44px/);
    expect(mobile).toMatch(/\.exd-close\s*\{\s*width:\s*44px;\s*height:\s*44px;/);
  });
});

describe('ExpertDetailDialog · 图标按钮字号收口（源码守卫，2026-12-22 V1-04）', () => {
  const MOBILE_HEAD = '@media (max-width: 640px)';
  const base = DIALOG_SRC.slice(0, DIALOG_SRC.indexOf(MOBILE_HEAD));

  it.each(['.exd-switch {', '.exd-close {', '.exd-copy {'])(
    '%s 基础规则带 font-size: inherit（UA 默认 13.3333px 落在六档字号外）',
    (selector) => {
      expect(braceBlock(base, selector)).toMatch(/font-size:\s*inherit/);
    }
  );
});
