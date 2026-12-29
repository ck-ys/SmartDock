import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';

const agreement = readFileSync(resolve(__dirname, 'UserAgreement.vue'), 'utf8');
const privacy = readFileSync(resolve(__dirname, 'PrivacyPolicy.vue'), 'utf8');
const login = readFileSync(resolve(__dirname, '../login.vue'), 'utf8');
const register = readFileSync(resolve(__dirname, '../register.vue'), 'utf8');

describe('用户协议 / 隐私政策按现行产品重写（Q8.8）', () => {
  it('两份文件都不再写旧产品名与演示部署方', () => {
    for (const src of [agreement, privacy]) {
      expect(src).not.toContain('多任务智能转发系统');
      expect(src).not.toContain('多级任务转发');
      expect(src).not.toContain('SmartDock 演示部署方');
    }
  });

  it('登录 / 注册页页脚同样不再写演示部署方', () => {
    for (const src of [login, register]) {
      expect(src).not.toContain('SmartDock 演示部署方');
      expect(src).toContain('SmartDock 部署运营方');
    }
  });

  it('运营方使用「部署运营方」占位，并写明联系以部署运营方为准', () => {
    for (const src of [agreement, privacy]) {
      expect(src).toContain('部署运营方');
    }
    expect(agreement).toContain('owner="部署运营方"');
    expect(privacy).toContain('owner="部署运营方"');
  });

  it('协议标题与正文覆盖用户画像 + AI 助手现状', () => {
    expect(agreement).toContain('SmartDock 用户服务协议');
    expect(privacy).toContain('SmartDock 隐私政策');
    for (const src of [agreement, privacy]) {
      expect(src).toContain('用户画像');
      expect(src).toContain('AI 助手');
    }
  });

  it('隐私政策覆盖画像事件与助手会话等数据类别', () => {
    expect(privacy).toContain('行为事件');
    expect(privacy).toContain('对话');
    expect(privacy).toContain('知识库');
  });
});
