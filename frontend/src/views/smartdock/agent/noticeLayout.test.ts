import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { noticeHeightPx } from './noticeLayout';

describe('工作台提示条高度（Q9 确认态不能把页面顶出 34px）', () => {
  it('无提示条为 0px；每条 34px；默认密码确认态仍占 34px', () => {
    expect(noticeHeightPx({ deepLinkError: false, pwdNotice: false, billingNotice: false })).toBe('0px');
    expect(noticeHeightPx({ deepLinkError: false, pwdNotice: true, billingNotice: false })).toBe('34px');
    expect(noticeHeightPx({ deepLinkError: false, pwdNotice: false, pwdConfirming: true, billingNotice: false })).toBe('34px');
    expect(noticeHeightPx({ deepLinkError: true, pwdNotice: true, pwdConfirming: true, billingNotice: true })).toBe('102px');
  });
  it('演示环境细条是 36px（拍板页 Q7-1 定的高度，与其它三条的 34px 不同），可与其它提示条叠加', () => {
    expect(noticeHeightPx({ deepLinkError: false, pwdNotice: false, billingNotice: false, demoNotice: false })).toBe('0px');
    expect(noticeHeightPx({ deepLinkError: false, pwdNotice: false, billingNotice: false, demoNotice: true })).toBe('36px');
    expect(noticeHeightPx({ deepLinkError: true, pwdNotice: true, billingNotice: true, demoNotice: true })).toBe('138px');
  });
});

const HERE = __dirname;
const read = (rel: string) => readFileSync(resolve(HERE, rel), 'utf8');
const agentPage = read('index.vue');
const pwdNotice = read('../../../components/PwdChangeGate/DefaultPwdNotice.vue');

describe('接线守卫：确认态高度与旧页兼容（多席审查 F1/F2/F3）', () => {
  it('DefaultPwdNotice 点 × 进入确认态会 emit confirming-change，工作台把它计入 noticeHeight', () => {
    expect(pwdNotice).toContain("'confirming-change'");
    expect(pwdNotice).toContain('setConfirming(true)');
    expect(agentPage).toContain('@confirming-change="pwdNoticeConfirming = $event"');
    expect(agentPage).toContain('pwdConfirming: pwdNoticeConfirming.value');
  });

  it('旧后台抽屉的 .dcs-dw 仍被常亮规则覆盖，且仅在未挂 ZCode 色板时生效', () => {
    const framed = read('../../../assets/styles/theme-framed.scss');
    expect(framed).toContain(':where(html:not([data-palette=\'zcode\'])) .dcs-dw {');
    expect(framed).toContain('--app-ground: #fafafa;');
  });

  it('Q4 上下文浮层新结构只在工作台宿主渲染，旧页保留「展开全部」分支', () => {
    const composer = read('../../../components/Assistant/Composer.vue');
    const workspace = read('../../../components/Assistant/AssistantWorkspace.vue');
    expect(composer).toContain('<template v-if="props.agentWorkspace">');
    expect(composer).toContain('ctxDetailOpen');
    expect(composer).toContain('展开全部 ${ctxDetailCount} 项');
    expect(workspace).toContain(':agent-workspace="variant === \'agent\'"');
  });

  it('共享 Composer 的 ZCode 样式带旧页回退值（round-btn / ctxpop / cbar）', () => {
    const composer = read('../../../components/Assistant/Composer.vue');
    expect(composer).toContain('html[data-palette=\'zcode\'] .dcs-comp {');
    expect(composer).toContain('--composer-send-radius: 8px;');
    expect(composer).toContain('--ctxpop-radius: 10px;');
    expect(composer).toContain('border-radius: var(--composer-send-radius);');
    expect(composer).toContain('background: var(--color-primary, #1f2937);');
    expect(composer).toContain('padding: var(--ctxpop-pad, 11px 13px);');
    expect(composer).toContain('background: var(--color-success, var(--el-color-primary));');
  });
});
