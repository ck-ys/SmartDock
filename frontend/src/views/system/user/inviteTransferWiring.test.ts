import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 业务走向板 Q5-1 接线守卫：
 * 用户管理页新增「邀请成员」弹窗与 owner 行「转交负责人」入口，API 路径按后端契约。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');
const page = read('views/system/user/index.vue');
const userApi = read('api/system/user/index.ts');

describe('用户管理：邀请成员弹窗', () => {
  it('工具栏入口用 system:user:add 权限，弹窗写明 24 小时一次性邀请与普通成员角色', () => {
    expect(page).toContain('v-has-permi="[\'system:user:add\']"');
    expect(page).toContain('邀请成员');
    expect(page).toContain('邀请链接 24 小时有效、仅可使用一次、注册后自动成为普通成员');
    expect(page).toContain('生成邀请链接');
  });

  it('生成后用 origin + invitePath 拼链接，复制失败保留可手动选中的只读输入框', () => {
    expect(page).toContain('buildInviteLink(window.location.origin');
    expect(page).toContain('inviteLinkInputRef');
    expect(page).toContain('readonly');
    expect(page).toContain('inviteDialog.copyFailed');
    expect(page).toContain('复制链接');
  });

  it('邀请记录表展示状态文字徽章、邀请人、角色、过期/使用时间，支持撤销确认并刷新', () => {
    expect(page).toContain('inviteStatusMeta(scope.row.status)');
    expect(page).toContain('inviterName');
    expect(page).toContain('roleName');
    expect(page).toContain('expireAt');
    expect(page).toContain('usedAt');
    expect(page).toContain('handleRevokeInvite');
    expect(page).toContain('isInviteRevocable');
    expect(page).toContain('ElMessageBox.confirm');
    expect(page).toContain('loadInviteList');
  });
});

describe('用户管理：owner 行转交负责人', () => {
  it('入口只在当前部署 owner 的 owner 行显示，读取 deployment 的 ownerUserId/version', () => {
    expect(page).toContain('deployment.value = data ?? null;');
    expect(page).toContain('canShowTransferOwner(row, deployment.value, useUserStore().userId)');
    expect(page).toContain('canTransferRow');
    expect(page).toContain('转交负责人');
  });

  it('弹窗说明后果，候选经 filterTransferCandidates 过滤并写明数据来源限制', () => {
    expect(page).toContain('旧负责人立即失去 owner 配置权限');
    expect(page).toContain('Org 形态下同时移除旧负责人的平台管理员角色');
    expect(page).toContain('新负责人需要重新登录才能拿到权限');
    expect(page).toContain('filterTransferCandidates');
    expect(page).toContain('最多加载前 200');
  });

  it('提交带 confirmUserName 与 expectedVersion，成功后清本地会话并跳登录页', () => {
    expect(page).toContain('confirmUserName');
    expect(page).toContain('expectedVersion: version');
    expect(page).toContain('clearSession()');
    expect(page).toContain("router.push('/login')");
    expect(page).toContain('负责人已转交');
  });
});

describe('用户邀请与转交 API 契约', () => {
  it('四个接口路径与后端契约一致', () => {
    expect(userApi).toContain("url: '/system/user/invite'");
    expect(userApi).toContain("url: '/system/user/invite/list'");
    expect(userApi).toContain("url: '/system/user/invite/' + id");
    expect(userApi).toContain("url: '/system/user/transferOwner'");
  });
});
