import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * 平台转向 B5 / 终审 glm54 P1-2、P1-4：用户管理页必须把部署 owner 与账号 1 一起保护起来，
 * 新增用户默认勾上「首次登录改密」。后端 checkUserAllowed 已同名拦截，这里钉前端入口不再漏画。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.join(HERE, '..', '..', '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

describe('用户管理：部署 owner 保护与首次改密默认值', () => {
  it('页面从部署形态接口读取 ownerUserId，用 isProtectedUser 统一判断，不再只写死 userId === 1', () => {
    const page = read('views/system/user/index.vue');
    expect(page).toContain("import { getDeployment } from '@/api/smartdock/deployment';");
    expect(page).toContain('getDeployment().then');
    expect(page).toContain('ownerUserId.value = data?.ownerUserId ?? null;');
    expect(page).toContain('const isProtectedUser =');
    expect(page).not.toContain('scope.row.userId !== 1');
    expect(page).not.toContain('row.userId !== 1');
    expect(page).not.toContain('v-if="row.userId === 1"');
    expect(page).not.toContain(':disabled="row.userId === 1"');
    expect(page).toContain(':disabled="isProtectedUser(scope.row)"');
    expect(page).toContain(':disabled="isProtectedUser(row)"');
    expect(page).toMatch(/:selectable="\(row: UserVO\) => !isProtectedUser\(row\)"/);
    expect(page).toContain('v-if="!isProtectedUser(scope.row)"');
    expect(page).toContain('v-if="!isProtectedUser(row)"');
  });

  it('新增用户表单带 pwdChangeRequired=true，表单类型声明可选布尔', () => {
    const page = read('views/system/user/index.vue');
    expect(page).toContain('form.value.pwdChangeRequired = true;');
    const types = read('api/system/user/types.ts');
    expect(types).toContain('pwdChangeRequired?: boolean;');
  });
});
