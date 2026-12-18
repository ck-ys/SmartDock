/**
 * @vitest-environment jsdom
 */
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, ref } from 'vue';
import type { App } from 'vue';
import SkillInstallConfirmCard from './SkillInstallConfirmCard.vue';
import type { SkillInstallCardData, SkillInstallItem } from './skillInstallCard';

/**
 * Q9 聊天安装确认卡组件行为：
 * 字段齐全；self_install / approval_required / reject_direct 按钮与文案；
 * 同一项防重复点击；迟到应答 / 卸载 / 切换会话不更新状态；服务端 installed / pending / 失败三态。
 */
vi.mock('@/api/smartdock/assistant/skillLibrary', () => ({
  installAssistantSkillLibrary: vi.fn()
}));

import { installAssistantSkillLibrary } from '@/api/smartdock/assistant/skillLibrary';

const installMock = installAssistantSkillLibrary as unknown as ReturnType<typeof vi.fn>;

const FULL_SHA = 'abcdef0123456789'.repeat(4);

function item(over: Partial<SkillInstallItem> = {}): SkillInstallItem {
  return {
    skillId: 'prompt-weekly',
    name: '周报助手',
    description: '把待办整理成周报',
    source: 'official',
    version: '1.2.0',
    sha256: FULL_SHA,
    hasScripts: false,
    requiresMcp: false,
    needsApproval: false,
    tenantId: '000000',
    tenantName: '平台默认租户',
    installMode: 'self_install',
    ...over
  };
}

const CARD: SkillInstallCardData = {
  tenantId: '000000',
  tenantName: '平台默认租户',
  items: [
    item(),
    item({
      skillId: 'script-heavy',
      name: '含脚本技能',
      description: '带脚本的技能',
      hasScripts: true,
      needsApproval: true,
      installMode: 'approval_required'
    }),
    item({
      skillId: 'mcp-connector',
      name: 'MCP 连接器',
      description: '连接器',
      requiresMcp: true,
      needsApproval: true,
      installMode: 'reject_direct'
    })
  ]
};

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 8): Promise<void> {
  for (let i = 0; i < times; i++) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(card: SkillInstallCardData = CARD, threadId = 't-card'): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({
    render: () => h(SkillInstallConfirmCard, { card, stepId: 'step-skill-1', threadId })
  });
  app.mount(host);
  await flush();
  return host;
}

function text(el: Element | null): string {
  return ((el as HTMLElement | null)?.textContent ?? '').replace(/\s+/g, ' ');
}

function actionOf(root: HTMLElement, mode: string): HTMLButtonElement | null {
  return root.querySelector(`.sic-item[data-mode="${mode}"] .sic-act`) as HTMLButtonElement | null;
}

function itemOf(root: HTMLElement, mode: string): HTMLElement {
  return root.querySelector(`.sic-item[data-mode="${mode}"]`) as HTMLElement;
}

beforeEach(() => {
  vi.clearAllMocks();
});

afterEach(() => {
  app?.unmount();
  app = null;
  if (host) host.remove();
  host = null;
  document.body.innerHTML = '';
});

describe('SkillInstallConfirmCard：字段与三 installMode', () => {
  it('字段齐全：名称/摘要/来源/版本/sha256（截断显示+title 全量）/脚本/连接/审批/租户/安装方式 + 安装≠授权执行', async () => {
    const root = await mount();
    const self = itemOf(root, 'self_install');
    const t = text(self);
    expect(t).toContain('周报助手');
    expect(t).toContain('把待办整理成周报');
    expect(t).toContain('official');
    expect(t).toContain('1.2.0');
    expect(t).toContain('不含脚本');
    expect(t).toContain('不需要连接');
    expect(t).toContain('可自助');
    expect(t).toContain('平台默认租户');
    expect(t).toContain('可自助安装');
    const sha = self.querySelector('.sic-sha') as HTMLElement;
    expect(sha.getAttribute('title')).toBe(FULL_SHA);
    expect(sha.textContent!.length).toBeLessThan(FULL_SHA.length);
    expect(sha.textContent).toContain('…');

    const approvalText = text(itemOf(root, 'approval_required'));
    expect(approvalText).toContain('含脚本');
    expect(approvalText).toContain('需审批');
    expect(approvalText).toContain('需审批（只生成申请）');

    const rejectText = text(itemOf(root, 'reject_direct'));
    expect(rejectText).toContain('需要连接（MCP）');

    const all = text(root);
    expect(all).toContain('安装 ≠ 授权执行');
    expect(all).toContain('租户：平台默认租户');
    expect(actionOf(root, 'self_install')!.textContent).toContain('安装并启用');
    expect(actionOf(root, 'approval_required')!.textContent).toContain('生成申请');
    expect(actionOf(root, 'reject_direct')).toBeNull();
    expect(text(itemOf(root, 'reject_direct'))).toContain(
      'MCP / 连接器不在聊天框直装，请到技能库提交申请，由平台管理员审批'
    );
  });

  it('self_install：点「安装并启用」调同一接口；防重复点击只发 1 次；服务端 installed 才显示已安装并启用', async () => {
    let resolveReq!: (v: unknown) => void;
    installMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveReq = resolve;
        })
    );
    const root = await mount();
    const btn = actionOf(root, 'self_install')!;
    btn.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(1);
    expect(installMock).toHaveBeenCalledWith({ skillId: 'prompt-weekly', sourceId: 'official' });
    expect(btn.disabled).toBe(true);
    expect(btn.textContent).toContain('提交中');

    btn.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(1);

    resolveReq({ code: 200, data: { status: 'installed', installed: true, enabled: true, message: '已安装并启用' } });
    await flush();
    const t = text(itemOf(root, 'self_install'));
    expect(t).toContain('已安装并启用');
    expect(t).toContain('安装不等于授权执行');
    expect(t).toContain('工具权限仍受现有审批/租户开关限制');
    expect(actionOf(root, 'self_install')!.disabled).toBe(true);
    actionOf(root, 'self_install')!.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(1);
  });

  it('approval_required：点「生成申请」调同一接口；服务端 pending_approval 显示等平台管理员审批（尚未启用）', async () => {
    installMock.mockResolvedValueOnce({ code: 200, data: { status: 'pending_approval', requestId: 'skreq-9' } });
    const root = await mount();
    actionOf(root, 'approval_required')!.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(1);
    expect(installMock).toHaveBeenCalledWith({ skillId: 'script-heavy', sourceId: 'official' });
    const t = text(itemOf(root, 'approval_required'));
    expect(t).toContain('等平台管理员审批');
    expect(t).toContain('尚未启用');
    expect(actionOf(root, 'approval_required')!.disabled).toBe(true);
  });

  it('reject_direct：不提供直装按钮，点击/未知动作都不发写请求', async () => {
    const root = await mount();
    expect(actionOf(root, 'reject_direct')).toBeNull();
    expect(installMock).not.toHaveBeenCalled();
  });

  it('失败/其它状态显示人话原因、按钮可重试；重试成功才显示已安装', async () => {
    installMock.mockRejectedValueOnce({ response: { data: { msg: '来源不在白名单' } } });
    const root = await mount();
    actionOf(root, 'self_install')!.click();
    await flush();
    expect(text(itemOf(root, 'self_install'))).toContain('来源不在白名单');
    expect(actionOf(root, 'self_install')!.textContent).toContain('重试');
    expect(actionOf(root, 'self_install')!.disabled).toBe(false);

    installMock.mockResolvedValueOnce({ data: { status: 'unexpected', message: '服务端未生效' } });
    actionOf(root, 'self_install')!.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(2);
    expect(text(itemOf(root, 'self_install'))).toContain('服务端未生效');
    expect(text(itemOf(root, 'self_install'))).not.toContain('已安装并启用');
    expect(actionOf(root, 'self_install')!.disabled).toBe(false);

    installMock.mockResolvedValueOnce({ data: { status: 'installed', installed: true, enabled: true } });
    actionOf(root, 'self_install')!.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(3);
    expect(text(itemOf(root, 'self_install'))).toContain('已安装并启用');
  });
});

describe('SkillInstallConfirmCard：迟到应答不落状态', () => {
  it('切换会话后迟到的 installed 应答被忽略（不显示已安装，按钮恢复可点）', async () => {
    let resolveReq!: (v: unknown) => void;
    installMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveReq = resolve;
        })
    );
    const threadId = ref('t-1');
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({
      render: () => h(SkillInstallConfirmCard, { card: CARD, stepId: 'step-skill-1', threadId: threadId.value })
    });
    app.mount(host);
    await flush();
    const root = host;
    actionOf(root, 'self_install')!.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(1);

    threadId.value = 't-2';
    await flush();
    resolveReq({ data: { status: 'installed', installed: true, enabled: true } });
    await flush();
    expect(text(itemOf(root, 'self_install'))).not.toContain('已安装并启用');
    expect(actionOf(root, 'self_install')!.textContent).toContain('安装并启用');
    expect(actionOf(root, 'self_install')!.disabled).toBe(false);
  });

  it('组件卸载后迟到的应答不抛错、不改状态', async () => {
    let resolveReq!: (v: unknown) => void;
    installMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveReq = resolve;
        })
    );
    const root = await mount();
    actionOf(root, 'self_install')!.click();
    await flush();
    expect(installMock).toHaveBeenCalledTimes(1);
    app?.unmount();
    app = null;
    resolveReq({ data: { status: 'installed', installed: true, enabled: true } });
    await flush();
    expect(installMock).toHaveBeenCalledTimes(1);
  });
});
