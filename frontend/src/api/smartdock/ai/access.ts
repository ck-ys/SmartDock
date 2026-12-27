import request from '@/utils/request';
import { AxiosPromise } from 'axios';
import type { AiProviderAccessVO } from './types';

/** 全租户厂商钥匙总览（只读、仅掩码）：用于厂商列表并集——0 模型但有钥匙的厂商仍可见 */
export const listAllAiProviderAccessKeys = (params: { tenantId: string }): AxiosPromise<AiProviderAccessVO[]> =>
  request({ url: '/ai-config/access/list-all', method: 'get', params });
