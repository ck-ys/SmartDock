import request from '@/utils/request';
import type { AxiosPromise } from 'axios';

export interface DemoSwitchVo {
  enabled: boolean;
}

/** 读取演示模式开关（需 system:config:edit 权限） */
export function getDemoSwitch(): AxiosPromise<DemoSwitchVo> {
  return request({
    url: '/demo/mode/switch',
    method: 'get'
  });
}

/** 拨动演示模式开关（只改 sys_config 的 demo.enabled，立即生效、不重启后端） */
export function updateDemoSwitch(enabled: boolean): AxiosPromise<DemoSwitchVo> {
  return request({
    url: '/demo/mode/switch',
    method: 'put',
    data: { enabled }
  });
}
