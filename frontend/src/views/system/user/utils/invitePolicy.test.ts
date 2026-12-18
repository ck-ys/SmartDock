import { describe, expect, it } from 'vitest';
import {
  buildInviteLink,
  canShowTransferOwner,
  filterTransferCandidates,
  inviteStatusMeta,
  isInviteRevocable,
  isTransferConfirmed
} from './invitePolicy';

describe('邀请链接拼装与状态文案', () => {
  it('用站点 origin + invitePath 拼完整链接，去重斜杠', () => {
    expect(buildInviteLink('https://sd.example.com/', { token: 't1', invitePath: '/register?invite=t1' })).toBe(
      'https://sd.example.com/register?invite=t1'
    );
    expect(buildInviteLink('https://sd.example.com', { invitePath: 'register?invite=t1' })).toBe(
      'https://sd.example.com/register?invite=t1'
    );
  });

  it('invitePath 缺失时用 token 兜底，并做 URL 编码；两者都空返回空串', () => {
    expect(buildInviteLink('https://sd.example.com', { token: 'a+b/c=' })).toBe(
      'https://sd.example.com/register?invite=a%2Bb%2Fc%3D'
    );
    expect(buildInviteLink('https://sd.example.com', { token: '', invitePath: '' })).toBe('');
  });

  it('状态映射为可读文字，仅 PENDING 可撤销，未知状态不崩', () => {
    expect(inviteStatusMeta('PENDING')).toEqual({ label: '待使用', tagType: 'warning' });
    expect(inviteStatusMeta('USED')).toEqual({ label: '已使用', tagType: 'success' });
    expect(inviteStatusMeta('EXPIRED')).toEqual({ label: '已过期', tagType: 'info' });
    expect(inviteStatusMeta('REVOKED')).toEqual({ label: '已撤销', tagType: 'danger' });
    expect(inviteStatusMeta('WHATEVER')).toEqual({ label: 'WHATEVER', tagType: 'info' });
    expect(isInviteRevocable('PENDING')).toBe(true);
    expect(isInviteRevocable('USED')).toBe(false);
    expect(isInviteRevocable('EXPIRED')).toBe(false);
    expect(isInviteRevocable('REVOKED')).toBe(false);
  });
});

describe('转交负责人入口与候选成员', () => {
  const ownerRow = { userId: 7, userName: 'owner' };
  const deployment = { owner: true, ownerUserId: 7, version: 3 };

  it('仅当前部署 owner 且 owner/version 数据齐全时，owner 行才显示转交入口', () => {
    expect(canShowTransferOwner(ownerRow, deployment, 7)).toBe(true);
    expect(canShowTransferOwner(ownerRow, { ...deployment, version: null }, 7)).toBe(false);
    expect(canShowTransferOwner(ownerRow, { ...deployment, version: undefined }, 7)).toBe(false);
    expect(canShowTransferOwner(ownerRow, { ...deployment, ownerUserId: null }, 7)).toBe(false);
    expect(canShowTransferOwner(ownerRow, { ...deployment, owner: false }, 7)).toBe(false);
    expect(canShowTransferOwner({ userId: 8 }, deployment, 7)).toBe(false);
    expect(canShowTransferOwner(ownerRow, deployment, 8)).toBe(false);
    expect(canShowTransferOwner(ownerRow, null, 7)).toBe(false);
  });

  it('候选只保留启用、非本人、非当前 owner 的成员，且不改原数组', () => {
    const users = [
      { userId: 7, userName: 'owner', status: '0', nickName: '负责人' },
      { userId: 8, userName: 'me', status: '0', nickName: '我' },
      { userId: 9, userName: 'disabled', status: '1', nickName: '停用' },
      { userId: 10, userName: 'ok', status: '0', nickName: '可转交' }
    ];
    const result = filterTransferCandidates(users, 7, 8);
    expect(result.map((u) => u.userId)).toEqual([10]);
    expect(users).toHaveLength(4);
  });

  it('二次确认必须与目标登录账号完全一致（忽略首尾空格）', () => {
    expect(isTransferConfirmed(' ok ', 'ok')).toBe(true);
    expect(isTransferConfirmed('OK', 'ok')).toBe(false);
    expect(isTransferConfirmed('', 'ok')).toBe(false);
  });
});
