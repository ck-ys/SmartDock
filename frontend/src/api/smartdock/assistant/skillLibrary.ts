/**
 * Q16 技能库自助安装 API（固定契约，全部走 utils/request 封装）。
 *
 * 端点：sources / available / install / import / approve / uninstall / toggle / self-install-policy。
 * 服务端负责租户隔离、来源白名单校验与审批分流；前端只提交声明式数据。
 * 不接收任意 URL、不扫描成员本机目录、不提交 stdio/command。
 */
import request from '@/utils/request';

export interface AssistantSkillLibrarySource {
  sourceId: string;
  name: string;
  description?: string;
  enabled?: boolean;
  official?: boolean;
}

export interface AssistantSkillLibraryAvailableItem {
  skillId: string;
  name: string;
  description?: string;
  sourceId?: string;
  sourceName?: string;
  version?: string;
  sha256?: string;
  hasScripts?: boolean;
  hasReferences?: boolean;
  hasAssets?: boolean;
  hasConnector?: boolean;
  hasMcp?: boolean;
  needsApproval?: boolean;
  installed?: boolean;
  enabled?: boolean;
}

export interface AssistantSkillLibraryPendingRequest {
  requestId: string;
  skillId: string;
  name?: string;
  description?: string;
  source?: string;
  version?: string;
  sha256?: string;
  requestedBy?: string;
  requestedAt?: string;
  riskNote?: string;
}

export interface AssistantSkillLibraryAuditRecord {
  id?: string;
  action?: string;
  skillId: string;
  name?: string;
  operator?: string;
  source?: string;
  version?: string;
  sha256?: string;
  time?: string;
}

export interface AssistantSkillSelfInstallPolicy {
  allowSelfInstall: boolean;
  allowedSourceIds: string[];
  disableExternalImport?: boolean;
}

export function getAssistantSkillLibrarySources() {
  return request<AssistantSkillLibrarySource[]>({
    url: '/assistant/skill/library/sources',
    method: 'get',
    custom: { silent: true }
  });
}

export function getAssistantSkillLibraryAvailable() {
  return request<AssistantSkillLibraryAvailableItem[]>({
    url: '/assistant/skill/library/available',
    method: 'get',
    custom: { silent: true }
  });
}

/** 安装技能（纯提示词直接启用；含脚本/资源/连接器/MCP 进待管理员审批队列） */
export function installAssistantSkillLibrary(data: { skillId: string; sourceId: string }) {
  return request({ url: '/assistant/skill/library/install', method: 'post', data });
}

/** 从外部导入（粘贴 SKILL.md / 清单；≤200KB） */
export function importAssistantSkillLibrary(data: {
  skillId: string;
  name: string;
  description: string;
  content: string;
  source: string;
}) {
  return request({ url: '/assistant/skill/library/import', method: 'post', data });
}

/** 管理员审批（approve=true 批准；false 拒绝） */
export function approveAssistantSkillLibrary(data: { requestId: string; approve: boolean }) {
  return request({ url: '/assistant/skill/library/approve', method: 'post', data });
}

/** 卸载/删除本租户已安装技能 */
export function uninstallAssistantSkillLibrary(data: { skillId: string }) {
  return request({ url: '/assistant/skill/library/uninstall', method: 'post', data });
}

/** 停用/启用本租户已安装技能 */
export function toggleAssistantSkillLibrary(data: { skillId: string; enabled: boolean }) {
  return request({ url: '/assistant/skill/library/toggle', method: 'post', data });
}

export function getAssistantSkillSelfInstallPolicy() {
  return request<AssistantSkillSelfInstallPolicy | null>({
    url: '/assistant/skill/library/self-install-policy',
    method: 'get',
    custom: { silent: true }
  });
}

/** 管理员保存自助安装开关与来源白名单（后端 PolicyBo 字段为 enabled / allowImport，从界面字段映射） */
export function saveAssistantSkillSelfInstallPolicy(data: AssistantSkillSelfInstallPolicy) {
  return request({
    url: '/assistant/skill/library/self-install-policy',
    method: 'post',
    data: {
      enabled: data.allowSelfInstall,
      allowImport: !data.disableExternalImport,
      allowedSourceIds: data.allowedSourceIds
    }
  });
}
