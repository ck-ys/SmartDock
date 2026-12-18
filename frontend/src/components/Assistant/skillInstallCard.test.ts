import { describe, expect, it } from 'vitest';
import {
  INSTALL_ACTION_ID,
  acceptsInstallAction,
  canSubmitInstall,
  installActionFor,
  installButtonText,
  installErrorMessage,
  interpretInstallResponse,
  isCurrentInstallWaiter,
  makeInstallToken,
  parseSkillInstallResult,
  shortSha256,
  skillInstallCardOfStep,
  type SkillInstallItem
} from './skillInstallCard';

/**
 * Q9（沙箱拍板 ★ 案 1 / 契约 §1.5）：聊天安装确认卡纯函数。
 * 解析只认结构化建议（ok===true + 非空 items），坏 JSON / 空清单回退普通工具行；
 * 三个 installMode 的动作、服务端结果解释、请求令牌与迟到守卫全部在这里钉死。
 */
const ITEM_SELF: SkillInstallItem = {
  skillId: 'prompt-weekly',
  name: '周报助手',
  description: '把待办整理成周报',
  source: 'official',
  version: '1.2.0',
  sha256: 'a'.repeat(64),
  hasScripts: false,
  requiresMcp: false,
  needsApproval: false,
  tenantId: '000000',
  tenantName: '平台默认租户',
  installMode: 'self_install'
};

const ITEM_APPROVAL: SkillInstallItem = {
  ...ITEM_SELF,
  skillId: 'script-heavy',
  name: '含脚本技能',
  hasScripts: true,
  needsApproval: true,
  installMode: 'approval_required'
};

const ITEM_REJECT: SkillInstallItem = {
  ...ITEM_SELF,
  skillId: 'mcp-connector',
  name: 'MCP 连接器',
  requiresMcp: true,
  needsApproval: true,
  installMode: 'reject_direct'
};

function resultJson(items: unknown[], extra: Record<string, unknown> = {}): string {
  return JSON.stringify({ ok: true, tenantId: '000000', items, ...extra });
}

describe('skillInstallCard：解析 search_skill_library 结果', () => {
  it('正常 JSON（含双层编码）：解析出 tenantId 与完整 items', () => {
    const raw = resultJson([ITEM_SELF, ITEM_APPROVAL, ITEM_REJECT]);
    const parsed = parseSkillInstallResult(raw);
    expect(parsed).not.toBeNull();
    expect(parsed!.tenantId).toBe('000000');
    expect(parsed!.items).toHaveLength(3);
    expect(parsed!.items[0]).toMatchObject(ITEM_SELF);
    expect(parsed!.items[1].installMode).toBe('approval_required');
    expect(parsed!.items[2].installMode).toBe('reject_direct');

    const double = parseSkillInstallResult(JSON.stringify(raw));
    expect(double?.items).toHaveLength(3);
  });

  it('步骤识别：只有 search_skill_library 且 ok===true + 非空 items 才出卡', () => {
    expect(skillInstallCardOfStep({ name: 'search_skill_library', resultFull: resultJson([ITEM_SELF]) })).not.toBeNull();
    expect(skillInstallCardOfStep({ name: 'other_tool', resultFull: resultJson([ITEM_SELF]) })).toBeNull();
  });

  it('坏 JSON / 非 ok / 空 items / items 非数组：返回 null（调用方回退普通工具行）', () => {
    expect(parseSkillInstallResult('not json')).toBeNull();
    expect(parseSkillInstallResult(JSON.stringify({ ok: false, tenantId: '000000', items: [ITEM_SELF] }))).toBeNull();
    expect(parseSkillInstallResult(JSON.stringify({ ok: true, tenantId: '000000', items: [] }))).toBeNull();
    expect(parseSkillInstallResult(JSON.stringify({ ok: true, tenantId: '000000', items: 'oops' }))).toBeNull();
    expect(parseSkillInstallResult('')).toBeNull();
  });

  it('字段缺失：缺 installMode / skillId 的条目被丢弃；可缺省字段给安全默认值', () => {
    const raw = resultJson([
      { ...ITEM_SELF, description: undefined, version: undefined, sha256: undefined, tenantId: undefined, tenantName: undefined },
      { name: '没有 skillId', installMode: 'self_install' },
      { ...ITEM_SELF, skillId: 'no-mode', installMode: 'auto_install_please' }
    ]);
    const parsed = parseSkillInstallResult(raw);
    expect(parsed?.items.map((i) => i.skillId)).toEqual(['prompt-weekly']);
    expect(parsed?.items[0]).toMatchObject({
      description: '',
      version: '',
      sha256: '',
      hasScripts: false,
      requiresMcp: false,
      needsApproval: false,
      tenantId: '000000',
      tenantName: ''
    });
    expect(parseSkillInstallResult(resultJson([{ name: 'x', installMode: 'bogus' }]))).toBeNull();
  });
});

describe('skillInstallCard：三 installMode 动作与守卫', () => {
  it('self_install / approval_required 走同一接口动作；reject_direct 不提供直装动作', () => {
    expect(installActionFor('self_install')).toMatchObject({
      actionId: INSTALL_ACTION_ID,
      label: '安装并启用',
      callApi: true,
      notice: ''
    });
    expect(installActionFor('approval_required')).toMatchObject({
      actionId: INSTALL_ACTION_ID,
      label: '生成申请',
      callApi: true,
      notice: ''
    });
    const reject = installActionFor('reject_direct');
    expect(reject.callApi).toBe(false);
    expect(reject.actionId).toBeNull();
    expect(reject.notice).toBe('MCP / 连接器不在聊天框直装，请到技能库提交申请，由平台管理员审批');

    expect(acceptsInstallAction(INSTALL_ACTION_ID, 'self_install')).toBe(true);
    expect(acceptsInstallAction(INSTALL_ACTION_ID, 'approval_required')).toBe(true);
    expect(acceptsInstallAction(INSTALL_ACTION_ID, 'reject_direct')).toBe(false);
    expect(acceptsInstallAction('install_now', 'self_install')).toBe(false);
    expect(acceptsInstallAction('unknown', 'reject_direct')).toBe(false);
  });

  it('按钮文案随状态变化；submitting/done 不再可点，error 可重试', () => {
    expect(installButtonText('self_install', 'idle')).toBe('安装并启用');
    expect(installButtonText('approval_required', 'idle')).toBe('生成申请');
    expect(installButtonText('self_install', 'submitting')).toContain('提交中');
    expect(installButtonText('self_install', 'error')).toBe('重试');
    expect(installButtonText('self_install', 'installed')).toBe('已安装并启用');
    expect(installButtonText('approval_required', 'pending_approval')).toBe('已生成申请');

    expect(canSubmitInstall('idle')).toBe(true);
    expect(canSubmitInstall('error')).toBe(true);
    expect(canSubmitInstall('submitting')).toBe(false);
    expect(canSubmitInstall('installed')).toBe(false);
    expect(canSubmitInstall('pending_approval')).toBe(false);
  });
});

describe('skillInstallCard：服务端结果与迟到守卫', () => {
  it('只认服务端 status：installed / pending_approval / 其它视为错误', () => {
    const installed = interpretInstallResponse({ code: 200, data: { status: 'installed', installed: true, enabled: true } });
    expect(installed.kind).toBe('installed');
    expect(installed.message).toContain('已安装并启用');
    expect(installed.message).toContain('安装不等于授权执行');
    expect(installed.message).toContain('工具权限仍受现有审批/租户开关限制');

    const pending = interpretInstallResponse({ status: 'pending_approval', requestId: 'skreq-1' });
    expect(pending.kind).toBe('pending_approval');
    expect(pending.requestId).toBe('skreq-1');
    expect(pending.message).toContain('等平台管理员审批');
    expect(pending.message).toContain('尚未启用');

    const other = interpretInstallResponse({ data: { status: 'weird', message: '状态不认识' } });
    expect(other.kind).toBe('error');
    expect(other.message).toContain('状态不认识');
    expect(other.message).not.toContain('已安装并启用');

    const empty = interpretInstallResponse(null);
    expect(empty.kind).toBe('error');
    expect(empty.message).toContain('未生效');
  });

  it('失败原因优先取后端 msg，取不到给人话兜底', () => {
    expect(installErrorMessage({ response: { data: { msg: '来源不在白名单' } } })).toContain('来源不在白名单');
    expect(installErrorMessage(new Error('network'))).toContain('network');
    expect(installErrorMessage(null)).toContain('重试');
  });

  it('请求令牌包含 stepId + skillId + 序号；只有仍匹配当前等待项且未卸载/未换会话才落状态', () => {
    const a = makeInstallToken('step-1', 'prompt-weekly', 1);
    const b = makeInstallToken('step-1', 'prompt-weekly', 2);
    expect(a).toContain('step-1');
    expect(a).toContain('prompt-weekly');
    expect(a).not.toBe(b);

    const waiter = { phase: 'submitting' as const, token: a, message: '' };
    expect(isCurrentInstallWaiter(waiter, a, true, true)).toBe(true);
    expect(isCurrentInstallWaiter(waiter, b, true, true)).toBe(false);
    expect(isCurrentInstallWaiter(waiter, a, false, true)).toBe(false); // 组件已卸载
    expect(isCurrentInstallWaiter(waiter, a, true, false)).toBe(false); // 已切换会话
    expect(isCurrentInstallWaiter({ ...waiter, phase: 'installed' }, a, true, true)).toBe(false); // 已不是等待中
    expect(isCurrentInstallWaiter(undefined, a, true, true)).toBe(false);
  });

  it('sha256 展示用截断且空值有兜底', () => {
    expect(shortSha256('')).toBe('—');
    expect(shortSha256('abcdef')).toBe('abcdef');
    const s = shortSha256('a'.repeat(64));
    expect(s.length).toBeLessThan(64);
    expect(s).toContain('…');
  });
});
