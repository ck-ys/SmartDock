/**
 * 没接入模型时的进门引导（平台转向 STEP 3；计划 §4.6「没配模型时聊天页空状态引导，
 * 不挡着进后台，不出现空白输入框」）。
 * 只算「状态怎么归类、引导页给谁什么按钮、地址到不到得了」，不发请求、不碰路由实例。
 */

export const NO_MODEL_TITLE = '还没接入模型';
export const NO_MODEL_SUB = '接一个模型就能开始对话：填厂商的钥匙，或者一个兼容 OpenAI 的地址。';
/** 打开着旧会话时的说明（输入框原位那条）：先说清现在不能聊、记录还在，再指路接入 */
export const NO_MODEL_THREAD_SUB = '接好之后才能继续对话；之前的记录照常可看。';
/** 与落地页同一顺序的三步（落地页措辞：建 owner · 强制改密 / 接一个模型（可跳过）/ 开始对话） */
export const NO_MODEL_STEPS = ['负责人建好账号', '接一个模型', '回来开始对话'];

export type ModelGate = 'ready' | 'no-model' | 'assistant-off' | 'unknown';

/** /assistant/status 的两个布尔怎么归类。任一字段不是布尔（缺失 / null）= 读不出来 = unknown——
 *  不能把「不知道」说成「没模型」 */
export function modelGateOf(status: { enabled?: boolean; modelConfigured?: boolean | null } | null | undefined): ModelGate {
  if (!status || typeof status.enabled !== 'boolean') return 'unknown';
  if (!status.enabled) return 'assistant-off';
  if (typeof status.modelConfigured !== 'boolean') return 'unknown';
  if (!status.modelConfigured) return 'no-model';
  return 'ready';
}

/**
 * 能不能自己接模型：与后端写接口同一判据（AiConfigController 的 add/edit 权限点），
 * 不是部署形态 owner。add=新建模型；edit=改已有/启用已停用的模型，两者都能让「没模型」变「有」。
 */
export function canConfigureModels(permissions: readonly string[] | null | undefined): boolean {
  const list = permissions ?? [];
  return list.includes('*:*:*') || list.includes('smartdock:ai:add') || list.includes('smartdock:ai:edit');
}

export interface NoModelActions {
  /** 主按钮去哪；null = 不摆主按钮 */
  primary: 'configure' | 'backend' | null;
  hint: string;
}

/**
 * 引导页给谁什么按钮。能进「模型与钥匙」的人自己去接；进不了配置页的成员只说明由谁接——
 * 不摆一个点不动的按钮。能进企业后台的成员给一个出口（「不挡着进后台」）。
 */
export function noModelActions(input: { canConfigure: boolean; canEnterBackend: boolean }): NoModelActions {
  if (input.canConfigure) {
    return { primary: 'configure', hint: '大约两分钟：选厂商 → 填钥匙 → 设为默认模型。' };
  }
  return {
    primary: input.canEnterBackend ? 'backend' : null,
    hint: '由 owner 在「模型与钥匙」里接入模型；接好后点「我已配好」。'
  };
}

export interface RouteMatchLike {
  path: string;
}

/**
 * 这个人到不到得了这个地址（旧后台页面按菜单权限）：解析不出叶子、落到 404 兜底、
 * 路由名是 NotFound 都算到不了。工作台自己的 /agent* 地址不用问权限，调用方自己放行。
 */
export function routeReachable(
  resolved: { matched: RouteMatchLike[]; name?: unknown } | null | undefined,
  notFoundPath: string
): boolean {
  if (!resolved || !Array.isArray(resolved.matched) || resolved.matched.length === 0) return false;
  const leaf = resolved.matched[resolved.matched.length - 1];
  const name = resolved.name?.toString() ?? '';
  return !!leaf && leaf.path !== notFoundPath && !name.startsWith('NotFound');
}
