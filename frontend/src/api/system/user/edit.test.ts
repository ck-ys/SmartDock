import { beforeEach, describe, expect, it, vi } from 'vitest';
import { addUser, updateUser } from './index';
import request from '@/utils/request';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));
vi.mock('@/utils/ruoyi', () => ({ parseStrEmpty: String }));

const editable = {
  userId: '2138630000000000999', userName: 'ops_demo', nickName: '资料协作', deptId: 303,
  phonenumber: '', email: '', sex: '2', userLevel: '2', status: '0', remark: '备注', roleIds: ['301'], postIds: ['302']
};

describe('用户编辑请求', () => {
  beforeEach(() => vi.clearAllMocks());

  it.each(['0', '1'])('详情的改密标记为 %s，修改昵称只发送可编辑项', async (flag) => {
    const form = { ...editable, password: '', tenantId: 'tenant', roles: [], deptName: '资料整理组' };
    Object.assign(form, { pwdChangeRequired: flag });
    await updateUser(form);
    expect(vi.mocked(request).mock.calls[0][0]).toEqual({ url: '/system/user', method: 'put', data: editable });
    expect(form).toHaveProperty('pwdChangeRequired', flag);
  });

  it.each([true, false])('新增仍提交布尔改密选项 %s', async (pwdChangeRequired) => {
    const form = { ...editable, userId: undefined, password: '', pwdChangeRequired };
    await addUser(form);
    expect(request).toHaveBeenCalledWith({ url: '/system/user', method: 'post', data: form });
    expect(form.pwdChangeRequired).toBe(pwdChangeRequired);
  });
});
