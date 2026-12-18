/**
 * 自托管默认不展示套餐 / 充值 / 购买入口（业务走向板 Q1-1 / Q4-1）。
 *
 * 当前三种部署形态（Solo / Shared / Org）都是自托管；将来若另开商业部署形态，
 * 只改这里的判定，不要在页面里散写 `mode === 'solo'`。
 */
import type { DeployMode } from '@/api/smartdock/deployment';

const SELF_HOSTED_MODES: readonly string[] = ['solo', 'shared', 'org'];

/** 是否自托管部署；形态未读到时按默认自托管处理（先隐藏，避免闪出购买入口） */
export function isSelfHostedDeployment(mode: DeployMode | null | undefined): boolean {
  if (mode === null || mode === undefined) return true;
  return SELF_HOSTED_MODES.includes(String(mode));
}

/** 商用购买 / 充值入口是否展示：自托管默认隐藏；只有非自托管形态且具备对应权限才放行 */
export function canShowCommercialEntry(
  mode: DeployMode | null | undefined,
  permissions: readonly string[] | null | undefined
): boolean {
  if (isSelfHostedDeployment(mode)) return false;
  const list = permissions ?? [];
  return (
    list.includes('*:*:*') ||
    list.includes('smartdock:wallet:recharge') ||
    list.includes('smartdock:aicredit:subscribe')
  );
}
