import request from '@/utils/request';
import type { AxiosPromise } from 'axios';

/**
 * 部署形态（平台主批 F2）：Solo / Shared / Org 只决定显示哪些管理入口，
 * 不换代码、不换表、不迁数据。字段名与后端 DeploymentVo 一字不差。
 */
export type DeployMode = 'solo' | 'shared' | 'org';

export interface DowngradeCheck {
  key: 'members' | 'tenants' | 'roles';
  label: string;
  value: number | string;
  ok: boolean;
  hint: string;
}

export interface DeploymentVo {
  mode: DeployMode;
  modeLabel: string;
  ownerUserId?: number | null;
  owner: boolean;
  canChange: boolean;
  tenantCount: number;
  userCount: number;
  version: number;
  updatedAt?: string;
  setupPending: boolean;
  suggestedMode: DeployMode;
  downgrade: {
    allowed: boolean;
    target: DeployMode | null;
    checks: DowngradeCheck[];
  };
}

/** 读取部署形态（登录即可） */
export const getDeployment = (): AxiosPromise<DeploymentVo> =>
  request({ url: '/smartdock/deployment', method: 'get' });

/** 切换部署形态；成功即代表「已确认」，setupPending 变 false */
export const changeDeploymentMode = (data: { mode: DeployMode; expectedVersion?: number }): AxiosPromise<DeploymentVo> =>
  request({ url: '/smartdock/deployment/mode', method: 'put', data });
