import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.resolve(HERE, name), 'utf8');

/**
 * 三张板并行 · 对话卡片接线守卫（node 环境读源码）：
 * 1) Q4：TurnBlock 去掉 ElMessageBox.confirm 直接回滚；点回滚走只读预检（只调版本接口），
 *    弹窗确认后才在 confirmRollbackFiles 里逐文件 restore；
 * 2) Q1：本轮改动摘要标题旁「审查」按钮调用 filePanel.openReview()；
 * 3) Q9：search_skill_library 结果在工具循环里渲染 SkillInstallConfirmCard，并排除在普通工具组外。
 */
describe('TurnBlock 对话卡片接线守卫', () => {
  it('Q4 回滚：先只读预检、再弹窗确认写入，不再用 ElMessageBox.confirm', () => {
    const src = read('TurnBlock.vue');
    expect(src).not.toContain('ElMessageBox');
    expect(src).toContain("from './rollbackPrecheck'");
    expect(src).toContain("import RollbackPrecheckDialog from './RollbackPrecheckDialog.vue'");
    expect(src).toContain('<rollback-precheck-dialog');
    expect(src).toContain('v-model="tfPrecheckOpen"');
    expect(src).toContain('@confirm="confirmRollbackFiles"');
    expect(src).toContain('@cancel="onRollbackDialogCancel"');
    // rollbackTurnFiles 只做只读预检，不写文件
    const start = src.indexOf('async function rollbackTurnFiles');
    expect(start).toBeGreaterThan(-1);
    const precheckFn = src.slice(start, src.indexOf('\n}', src.indexOf('async function rollbackTurnFiles')));
    expect(precheckFn).toContain('listWorkspaceFileVersions');
    expect(precheckFn).not.toContain('restoreWorkspaceFile(');
    expect(precheckFn).toContain('buildRollbackPrecheck');
    // 写入只在 confirmRollbackFiles，且只在 canConfirm 时逐文件 restore
    const confirmStart = src.indexOf('async function confirmRollbackFiles');
    expect(confirmStart).toBeGreaterThan(-1);
    const confirmFn = src.slice(confirmStart, src.indexOf('\n}', confirmStart));
    expect(confirmFn).toContain('result.canConfirm');
    expect(confirmFn).toContain('restoreWorkspaceFile(threadId, item.path, item.baseVersion, item.lastVersion)');
    expect(confirmFn).toContain('filePanel.onFileUndone');
    // 取消只提示，不写文件
    const cancelStart = src.indexOf('function onRollbackDialogCancel');
    expect(cancelStart).toBeGreaterThan(-1);
    const cancelFn = src.slice(cancelStart, src.indexOf('\n}', cancelStart));
    expect(cancelFn).toContain('已整批取消，未写入任何文件');
    expect(cancelFn).not.toContain('restoreWorkspaceFile');
    // 读取 blockedPaths 按 FilePanelApi 类型直接读：接口一旦改名，编译期就报错（不再用类型断言绕过检查）
    expect(src).toContain('filePanel.state.blockedPaths');
    expect(src).not.toContain('blockedPaths?: Record<string, string>');
  });

  it('Q4 预检弹窗：确认按钮受 confirmDisabled 控制，含不能安全撤销时明示「未写入任何文件」', () => {
    const src = read('RollbackPrecheckDialog.vue');
    expect(src).toContain(':disabled="confirmDisabled"');
    expect(src).toContain('!props.result.canConfirm');
    expect(src).toContain('未写入任何文件');
    expect(src).toContain('已忽略');
    expect(src).toContain('不会随回滚删除');
    expect(src).toContain("import type { RollbackPrecheckResult } from './rollbackPrecheck'");
  });

  it('Q1 审查直达：摘要头部旁有「审查」按钮，点击调用 filePanel.openReview()', () => {
    const src = read('TurnBlock.vue');
    expect(src).toContain('class="tfc-review"');
    expect(src).toContain('title="在右栏打开审查页签"');
    expect(src).toContain('@click="openReviewPanel"');
    const fnStart = src.indexOf('function openReviewPanel');
    expect(fnStart).toBeGreaterThan(-1);
    const fn = src.slice(fnStart, src.indexOf('\n}', fnStart));
    // 直接调用契约方法；改回「可选调用 + 类型断言」会让接口改名时静默失效，这里必须红
    expect(fn).toContain('filePanel.openReview()');
    expect(fn).not.toContain('as unknown as');
    // 审查按钮独立于展开/收起按钮，不在 .tfc-head 内
    const headStart = src.indexOf('<button type="button" class="tfc-head"');
    const headEnd = src.indexOf('</button>', headStart);
    expect(headStart).toBeGreaterThan(-1);
    const headBtn = src.slice(headStart, headEnd);
    expect(headBtn).not.toContain('tfc-review');
    const reviewStart = src.indexOf('<button type="button" class="tfc-review"', headEnd);
    expect(reviewStart).toBeGreaterThan(headEnd);
    expect(reviewStart).toBeLessThan(headEnd + 200);
  });

  it('Q9 技能安装卡：工具循环识别 search_skill_library，替代普通工具行，不进普通工具组', () => {
    const src = read('TurnBlock.vue');
    expect(src).toContain("import SkillInstallConfirmCard from './SkillInstallConfirmCard.vue'");
    expect(src).toContain('skillInstallCardOfStep as skillInstallCardOf');
    expect(src).toContain('v-else-if="skillInstallCardOf(it.step)"');
    expect(src).toContain('<skill-install-confirm-card');
    expect(src).toContain(':step-id="it.step.id"');
    expect(src).toContain(':thread-id="props.threadId ?? \'\'"');
    const specialStart = src.indexOf('function isSpecialTrace');
    const special = src.slice(specialStart, src.indexOf('\n}', specialStart));
    expect(special).toContain('skillInstallCardOf(s)');
  });

  it('Q9 安装卡组件：走同一安装接口、三模式动作与令牌/迟到守卫都从纯函数接入', () => {
    const src = read('SkillInstallConfirmCard.vue');
    expect(src).toContain("from '@/api/smartdock/assistant/skillLibrary'");
    expect(src).toContain('installAssistantSkillLibrary');
    expect(src).toContain('installActionFor');
    expect(src).toContain('acceptsInstallAction');
    expect(src).toContain('canSubmitInstall');
    expect(src).toContain('interpretInstallResponse');
    expect(src).toContain('isCurrentInstallWaiter');
    expect(src).toContain('makeInstallToken');
    expect(src).toContain('onBeforeUnmount');
    expect(src).toContain('aria-busy');
    expect(src).toContain('安装 ≠ 授权执行');
    expect(src).toContain('installButtonText');
  });

  it('Q9 纯函数：识别 search_skill_library、三 installMode、令牌含 stepId + skillId + 序号', () => {
    const src = read('skillInstallCard.ts');
    expect(src).toContain("export const SKILL_SEARCH_TOOL = 'search_skill_library'");
    expect(src).toContain("mode === 'self_install'");
    expect(src).toContain("mode === 'approval_required'");
    expect(src).toContain("mode === 'reject_direct'");
    expect(src).toContain('MCP / 连接器不在聊天框直装，请到技能库提交申请，由平台管理员审批');
    expect(src).toContain('${stepId}:${skillId}:${seq}');
    expect(src).toContain("status === 'installed'");
    expect(src).toContain("status === 'pending_approval'");
  });
});
