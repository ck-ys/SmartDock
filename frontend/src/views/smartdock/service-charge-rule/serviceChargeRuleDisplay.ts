/**
 * 余额兜底策略页展示口径（Q4.1 / Q4.19）：
 * - 服务码列复用共享字典 domainLabels 的 serviceCodeLabel；
 * - 搜索框输入中文服务名时映射回后端 service_code（后端按精确值匹配）；
 * - 服务名去掉内部阶段备注「(Phase4相似检索)」。
 */
import { SERVICE_CODE_LABELS, serviceCodeLabel } from '@/utils/domainLabels';

export { serviceCodeLabel };

export const serviceCodeQueryValue = (input?: string | null): string => {
  const raw = String(input ?? '').trim();
  if (!raw) return '';
  const hit = Object.entries(SERVICE_CODE_LABELS).find(([, label]) => label === raw);
  return hit ? hit[0] : raw;
};

export const serviceNameLabel = (name?: string | null): string => {
  const raw = String(name ?? '').trim();
  if (!raw) return '';
  return raw.replace(/[（(]Phase4相似检索[)）]/g, '').trim();
};
