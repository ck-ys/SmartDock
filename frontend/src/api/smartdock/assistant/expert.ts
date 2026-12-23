/**
 * 专家模式一期（2026-12-21 工单 C，2026-12-22 工单 D 扩展）专家目录 API 与展示口径纯函数。
 *
 * 后端契约（前缀 /assistant/subagent/experts，统一走 `@/utils/request`）：
 *   GET    （前缀本身）?category=&status=&q=     列表（smartdock:assistant:use）
 *   GET    /{id}                      详情（smartdock:assistant:use）
 *   POST   /                          新建（smartdock:assistant:subagent:edit）
 *   PUT    /{id}                      编辑（同上，带 lockVersion）
 *   POST   /{id}/submit|withdraw|toggle|review
 *   POST   /batch-toggle              批量启停（subagent:edit）
 *   DELETE /{id}                      删除（subagent:edit）
 *   GET    /{id}/reviews              审核记录（expert:review 或作者）
 *
 * 列表读取与写操作全部 silent：失败由页面 / 弹层自己展示人话与重试（不重复弹全局 toast）。
 * 纯函数（过滤 / 分类 / 头像色 / 权限 / 校验 / 请求体组装 / 文案）放这里方便单测，页面与弹层共用同一口径。
 */
import request from '@/utils/request';

export type ExpertPublishStatus = 'draft' | 'pending' | 'shared' | 'rejected' | 'disabled';
export type ExpertSourceKind = 'manual' | 'builtin' | 'package';
export type ExpertToolsMode = 'all' | 'readonly' | 'custom';
export type ExpertThinkTier = 'fast' | 'balanced' | 'deep';

/** 专家条目（字段与后端 AssistantExpertVo 逐字对齐；ownerId / ownerName 仅管理员条目回传） */
export interface ExpertVo {
  /** 雪花 id：过了 JS 安全整数时后端序列化成字符串（BigNumberSerializer），小 id 仍是数字；比较走 findExpertById */
  id: number | string;
  slug: string;
  name: string;
  color: string | null;
  category: string | null;
  tags: string[];
  quickPrompts: string[];
  description: string | null;
  publishStatus: ExpertPublishStatus;
  sourceKind: ExpertSourceKind;
  builtin: boolean;
  /** 来自专家包时的来源包与版本（二期之三；手工 / 预置专家为空） */
  packageId?: string | number | null;
  packageVersion?: string | null;
  /** 来源包显示名（专家卡片小字行用；旧后端不下发时留空不显示该行） */
  packageDisplayName?: string | null;
  enabled: boolean;
  canEdit: boolean;
  ownerId?: number | string | null;
  ownerName?: string | null;
}

/** 专家详情（列表字段 + 详情专有字段；systemPrompt 等编辑字段仅作者与管理员有值，成员为 null） */
export interface ExpertDetailVo extends ExpertVo {
  lastRejectReason?: string | null;
  lockVersion?: number | string | null;
  publishedAt?: string | null;
  toolsMode?: ExpertToolsMode | null;
  toolCount?: number | null;
  systemPrompt?: string | null;
  modelConfigId?: number | string | null;
  thinkTier?: ExpertThinkTier | null;
  allowedTools?: string[] | null;
  injectConventions?: boolean | null;
}

/** 新建 / 编辑请求体（只含契约字段；编辑时带 lockVersion） */
export interface ExpertBo {
  name: string;
  category: string;
  tags: string[];
  quickPrompts: string[];
  description: string;
  systemPrompt: string;
  modelConfigId: number | string | null;
  thinkTier: ExpertThinkTier | null;
  toolsMode: ExpertToolsMode;
  allowedTools: string[];
  injectConventions: boolean;
  /** 头像颜色（#rrggbb，取自 EXPERT_COLOR_OPTIONS）；2026-12-22 前后端终审后才真正落库 */
  color: string;
  lockVersion?: number | string | null;
}

export interface ExpertListParams {
  category?: string;
  status?: string;
  q?: string;
}

/** 列表接口本体（request 拦截器成功时返回 R 包装 { code, msg, data }） */
export interface ExpertListBody {
  code?: number;
  msg?: string;
  data?: { items?: ExpertVo[] };
}

export interface ExpertReviewBo {
  decision: 'approve' | 'reject';
  reason: string;
  lockVersion?: number | string | null;
}

export interface ExpertBatchFailedItem {
  /** 一律字符串：后端 Long 过了 JS 安全整数范围会序列化成字符串，转 Number 会丢精度（只当标识用，不做算术） */
  id: string;
  reason: string;
}

export interface ExpertBatchToggleResult {
  ok: string[];
  failed: ExpertBatchFailedItem[];
}

export interface ExpertReviewRecord {
  action: string;
  reason: string | null;
  operatorName: string | null;
  createTime: string | null;
}

const EXPERT_ROOT = '/assistant/subagent/experts';

export function listExperts(params?: ExpertListParams) {
  return request<ExpertListBody>({
    url: EXPERT_ROOT,
    method: 'get',
    params: params ?? undefined,
    custom: { silent: true }
  });
}

/** 详情（GET /{id}） */
export function getExpert(id: number | string): Promise<ExpertDetailVo | null> {
  return request({
    url: `${EXPERT_ROOT}/${id}`,
    method: 'get',
    custom: { silent: true }
  }).then((res: unknown) => unwrapExpertDetail(res));
}

export function createExpert(data: ExpertBo): Promise<ExpertDetailVo | null> {
  return request({
    url: EXPERT_ROOT,
    method: 'post',
    data,
    custom: { silent: true }
  }).then((res: unknown) => unwrapExpertDetail(res));
}

export function updateExpert(id: number | string, data: ExpertBo): Promise<ExpertDetailVo | null> {
  return request({
    url: `${EXPERT_ROOT}/${id}`,
    method: 'put',
    data,
    custom: { silent: true }
  }).then((res: unknown) => unwrapExpertDetail(res));
}

export function submitExpert(id: number | string): Promise<ExpertDetailVo | null> {
  return request({
    url: `${EXPERT_ROOT}/${id}/submit`,
    method: 'post',
    custom: { silent: true }
  }).then((res: unknown) => unwrapExpertDetail(res));
}

export function withdrawExpert(id: number | string): Promise<ExpertDetailVo | null> {
  return request({
    url: `${EXPERT_ROOT}/${id}/withdraw`,
    method: 'post',
    custom: { silent: true }
  }).then((res: unknown) => unwrapExpertDetail(res));
}

export function toggleExpert(id: number | string, enabled: boolean): Promise<ExpertDetailVo | null> {
  return request({
    url: `${EXPERT_ROOT}/${id}/toggle`,
    method: 'post',
    data: { enabled },
    custom: { silent: true }
  }).then((res: unknown) => unwrapExpertDetail(res));
}

export function reviewExpert(id: number | string, data: ExpertReviewBo): Promise<ExpertDetailVo | null> {
  return request({
    url: `${EXPERT_ROOT}/${id}/review`,
    method: 'post',
    data,
    custom: { silent: true }
  }).then((res: unknown) => unwrapExpertDetail(res));
}

export function batchToggleExperts(ids: Array<number | string>, enabled: boolean): Promise<ExpertBatchToggleResult> {
  return request({
    url: `${EXPERT_ROOT}/batch-toggle`,
    method: 'post',
    data: { ids, enabled },
    custom: { silent: true }
  }).then((res: unknown) => unwrapBatchToggle(res));
}

export function deleteExpert(id: number | string): Promise<void> {
  return request({
    url: `${EXPERT_ROOT}/${id}`,
    method: 'delete',
    custom: { silent: true }
  }).then(() => undefined);
}

export function getExpertReviews(id: number | string): Promise<ExpertReviewRecord[]> {
  return request({
    url: `${EXPERT_ROOT}/${id}/reviews`,
    method: 'get',
    custom: { silent: true }
  }).then((res: unknown) => unwrapReviews(res));
}

/* ===== 返回体解包（兼容 R 包装 / AxiosResponse 套 R / 裸对象） ===== */

function unwrapPayload(raw: unknown, key: string): unknown {
  let cur: unknown = raw;
  for (let i = 0; i < 4; i++) {
    if (!cur || typeof cur !== 'object') return undefined;
    const obj = cur as Record<string, unknown>;
    if (key in obj) return obj[key];
    cur = obj.data;
  }
  return undefined;
}

export function unwrapExpertDetail(res: unknown): ExpertDetailVo | null {
  let cur: unknown = res;
  for (let i = 0; i < 4; i++) {
    if (!cur || typeof cur !== 'object' || Array.isArray(cur)) return null;
    const obj = cur as Record<string, unknown>;
    if ('id' in obj && (typeof obj.id === 'number' || typeof obj.id === 'string')) {
      return obj as unknown as ExpertDetailVo;
    }
    cur = obj.data;
  }
  return null;
}

/**
 * 找「装结果的盒子」——同时带 ok / failed 字段的那一层对象（R 包装在 data 里、AxiosResponse 再套一层）。
 * 不能用 unwrapPayload(res, 'ok')：它返回的是 ok 字段的值（一个数组），不是整个结果。
 */
function findBatchToggleBody(raw: unknown): Record<string, unknown> | null {
  let cur: unknown = raw;
  for (let i = 0; i < 4; i++) {
    if (!cur || typeof cur !== 'object' || Array.isArray(cur)) return null;
    const obj = cur as Record<string, unknown>;
    if ('ok' in obj || 'failed' in obj) return obj;
    cur = obj.data;
  }
  return null;
}

/** 后端 AssistantExpertBatchToggleVo：{ ok: string[], failed: [{ id, reason }] } */
export function unwrapBatchToggle(res: unknown): ExpertBatchToggleResult {
  const body = findBatchToggleBody(res) ?? {};
  const okRaw = Array.isArray(body.ok) ? body.ok : [];
  const failedRaw = Array.isArray(body.failed) ? body.failed : [];
  return {
    ok: okRaw
      .filter((v): v is string | number => typeof v === 'string' || typeof v === 'number')
      .map((v) => String(v)),
    failed: failedRaw
      .map((item): ExpertBatchFailedItem | null => {
        if (!item || typeof item !== 'object') return null;
        const o = item as Record<string, unknown>;
        const id = validFailedId(o.id);
        if (id === null) return null;
        return { id, reason: typeof o.reason === 'string' && o.reason.trim() ? o.reason.trim() : '操作失败' };
      })
      .filter((v): v is ExpertBatchFailedItem => v !== null)
  };
}

/** 失败项 id 合法性：数字，或全是数字的字符串；原样转成字符串保留，不走 Number()。 */
function validFailedId(raw: unknown): string | null {
  if (typeof raw === 'number') return Number.isFinite(raw) ? String(raw) : null;
  if (typeof raw === 'string' && /^\d+$/.test(raw.trim())) return raw.trim();
  return null;
}

export function unwrapReviews(res: unknown): ExpertReviewRecord[] {
  const raw = unwrapPayload(res, 'reviews') ?? res;
  let list: unknown = raw;
  if (raw && typeof raw === 'object' && !Array.isArray(raw)) {
    const obj = raw as Record<string, unknown>;
    if (Array.isArray(obj.items)) list = obj.items;
    else if (Array.isArray(obj.data)) list = obj.data;
  }
  if (!Array.isArray(list)) return [];
  return list
    .filter((item): item is Record<string, unknown> => !!item && typeof item === 'object')
    .map((item) => ({
      action: typeof item.action === 'string' ? item.action : '',
      reason: typeof item.reason === 'string' && item.reason.trim() ? item.reason.trim() : null,
      operatorName: typeof item.operatorName === 'string' && item.operatorName.trim() ? item.operatorName.trim() : null,
      createTime: item.createTime === null || item.createTime === undefined ? null : String(item.createTime)
    }));
}

/** 兼容三种返回形态：R 包装（运行时）/ AxiosResponse 套 R / 裸 { items } */
export function unwrapExperts(res: unknown): ExpertVo[] {
  if (!res || typeof res !== 'object') {
    return [];
  }
  const body = res as { data?: unknown; items?: unknown };
  const candidates: unknown[] = [body, body.data];
  if (body.data && typeof body.data === 'object') {
    candidates.push((body.data as { data?: unknown }).data);
  }
  for (const c of candidates) {
    if (c && typeof c === 'object') {
      const items = (c as { items?: unknown }).items;
      if (Array.isArray(items)) {
        return items as ExpertVo[];
      }
    }
    if (Array.isArray(c)) {
      return c as ExpertVo[];
    }
  }
  return [];
}

/**
 * 按 id 在列表里找专家。id 从两条路来（会话回包的 expertId / 列表回包的 id）：
 * 雪花 id 过了 JS 安全整数时后端给字符串、小 id 给数字，所以统一按字符串比，不用 ===。
 */
export function findExpertById<T extends { id: number | string }>(
  items: readonly T[],
  id: number | string | null | undefined
): T | null {
  if (id === null || id === undefined) return null;
  const key = String(id);
  return items.find((e) => String(e.id) === key) ?? null;
}

/* ===== 错误文案 ===== */

export function expertErrorMessage(err: unknown, fallback: string): string {
  if (typeof err === 'string' && err.trim()) return err.trim();
  if (err && typeof err === 'object') {
    const e = err as {
      response?: { data?: { msg?: unknown } };
      msg?: unknown;
      message?: unknown;
    };
    const backendMsg = e.response?.data?.msg;
    if (typeof backendMsg === 'string' && backendMsg.trim()) return backendMsg.trim();
    if (typeof e.msg === 'string' && e.msg.trim()) return e.msg.trim();
    if (typeof e.message === 'string' && e.message.trim()) return e.message.trim();
  }
  return fallback;
}

/**
 * 乐观锁 / 并发冲突（PUT 时 lockVersion 过期）判定。
 * 409 不等于锁冲突：后端对「状态不允许」「标识被占用」同样回 409（2026-12-22 接口联调实测）。
 * 有后端原话时，必须原话像锁冲突才算；只有一个 409 状态码、没有任何原话时才按锁冲突处理。
 */
export function isLockVersionError(err: unknown): boolean {
  if (!err || typeof err !== 'object') return false;
  const e = err as {
    code?: unknown;
    status?: unknown;
    response?: { status?: unknown; data?: { code?: unknown; msg?: unknown } };
    msg?: unknown;
    message?: unknown;
  };
  const texts = [e.msg, e.message, e.response?.data?.msg]
    .filter((v): v is string => typeof v === 'string' && v.trim() !== '');
  const text = texts.join(' ');
  if (/lockVersion|版本.*(过期|冲突|变化|不一致)|已被.*(修改|改过)|刚改过|并发/i.test(text)) return true;
  const code = Number(e.code ?? e.response?.data?.code ?? e.status ?? e.response?.status ?? NaN);
  return code === 409 && texts.length === 0;
}

export function expertSaveErrorMessage(err: unknown, fallback = '保存失败，请稍后重试'): string {
  if (isLockVersionError(err)) return '别人刚改过，请刷新后重试';
  return expertErrorMessage(err, fallback);
}

/* ===== 权限（超管 *:*:* 或指定权限点；与 agentNav.ts / 专家页同一口径） ===== */

export const EXPERT_PERM_USE = 'smartdock:assistant:use';
export const EXPERT_PERM_EDIT = 'smartdock:assistant:subagent:edit';
export const EXPERT_PERM_REVIEW = 'smartdock:assistant:expert:review';

export function hasExpertPerm(permissions: readonly string[] | null | undefined, perm: string): boolean {
  const perms = permissions || [];
  return perms.includes('*:*:*') || perms.includes(perm);
}

export function canUseExperts(permissions: readonly string[] | null | undefined): boolean {
  return hasExpertPerm(permissions, EXPERT_PERM_USE);
}

export function canManageExperts(permissions: readonly string[] | null | undefined): boolean {
  return hasExpertPerm(permissions, EXPERT_PERM_EDIT);
}

export function canReviewExperts(permissions: readonly string[] | null | undefined): boolean {
  return hasExpertPerm(permissions, EXPERT_PERM_REVIEW);
}

/* ===== 过滤与分类（纯前端） ===== */

/** 专家页 / 选择器共用的前端过滤：关键词匹配名称 / 简介 / 标签（大小写不敏感），分类精确匹配 */
export function filterExperts(items: readonly ExpertVo[], q: string, category: string): ExpertVo[] {
  const kw = (q || '').trim().toLowerCase();
  const cat = (category || '').trim();
  return items.filter((e) => {
    if (cat && (e.category || '').trim() !== cat) {
      return false;
    }
    if (!kw) {
      return true;
    }
    const hay = [e.name || '', e.description || '', ...(Array.isArray(e.tags) ? e.tags : [])].join(' ').toLowerCase();
    return hay.includes(kw);
  });
}

/** 专家中心可见范围：草稿 / 待审核 / 已驳回只进「我的专家」；管理员额外看到已停用，成员看不到 */
export function expertCenterVisible(items: readonly ExpertVo[], canManage: boolean): ExpertVo[] {
  return items.filter((e) => {
    if (e.publishStatus === 'shared') return true;
    if (canManage && e.publishStatus === 'disabled') return true;
    return false;
  });
}

export interface ExpertCenterFilter {
  q?: string;
  category?: string;
  source?: '' | 'builtin' | 'manual';
  status?: '' | 'enabled' | 'disabled';
}

/** 专家中心筛选：关键词 / 分类 / 来源（预置 / 自建）/ 状态（已启用 / 已停用，仅管理员可见） */
export function filterCenterExperts(items: readonly ExpertVo[], f: ExpertCenterFilter): ExpertVo[] {
  let out = filterExperts(items, f.q || '', f.category || '');
  const source = f.source || '';
  if (source === 'builtin') {
    out = out.filter((e) => isBuiltinExpert(e));
  } else if (source === 'manual') {
    out = out.filter((e) => !isBuiltinExpert(e));
  }
  const status = f.status || '';
  if (status === 'enabled') {
    out = out.filter((e) => e.enabled === true && e.publishStatus !== 'disabled');
  } else if (status === 'disabled') {
    out = out.filter((e) => e.enabled === false || e.publishStatus === 'disabled');
  }
  return out;
}

export function isBuiltinExpert(e: Pick<ExpertVo, 'sourceKind' | 'builtin'>): boolean {
  return e.builtin === true || e.sourceKind === 'builtin';
}

/** 「我创建的」：当前用户的自建专家（预置不出现） */
export function myCreatedExperts(items: readonly ExpertVo[], userId: number | string | null | undefined): ExpertVo[] {
  const uid = String(userId ?? '').trim();
  if (!uid) return [];
  return items.filter((e) => {
    if (e.builtin || isBuiltinExpert(e)) return false;
    if (e.ownerId === null || e.ownerId === undefined) return false;
    return String(e.ownerId) === uid;
  });
}

/** 待审核列表：列表里 publishStatus === 'pending' 的条目 */
export function pendingExperts(items: readonly ExpertVo[]): ExpertVo[] {
  return items.filter((e) => e.publishStatus === 'pending');
}

/** 分类列表（当前数据里去重，保留首次出现顺序；null/空串不算分类） */
export function expertCategories(items: readonly ExpertVo[]): string[] {
  const out: string[] = [];
  for (const e of items) {
    const c = (e.category || '').trim();
    if (c && !out.includes(c)) {
      out.push(c);
    }
  }
  return out;
}

/** 头像显示的名称首字（空名兜底「专」） */
export function expertInitial(name: string): string {
  const s = (name || '').trim();
  return s ? s.slice(0, 1) : '专';
}

/** 头像底色：有 color 用数据色做渐变，没有 / 不合法回落专家默认蓝。
 *  2026-12-22 起颜色先过 expertColorOr（不是 #rrggbb 的脏值不拼进样式），再压暗到白字对比度 ≥ 4.5:1（expertAvatarSafeColor）；
 *  渐变第二端向纯黑混 28% —— 不混主题文字色：暗色主题下 --app-text 是浅色，旧写法第二端越混越亮（白字掉到 3 以下），
 *  且亮暗主题下渲染结果应一致。 */
export function expertAvatarBg(color: string | null | undefined): string {
  const c = expertColorOr(color, '');
  const safe = expertAvatarSafeColor(c || DEFAULT_EXPERT_COLOR);
  return `linear-gradient(135deg, ${safe}, color-mix(in srgb, ${safe} 72%, #000))`;
}

/** WCAG 相对亮度（输入 #rrggbb） */
function hexLuminance(hex: string): number {
  const lin = (v: number) => (v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
  const ch = (i: number) => parseInt(hex.slice(i, i + 2), 16) / 255;
  return 0.2126 * lin(ch(1)) + 0.7152 * lin(ch(3)) + 0.0722 * lin(ch(5));
}

/** 白字对比度 ≥ 4.5:1 时背景相对亮度的上限：1.05 / 4.5 - 0.05 */
const AVATAR_LUM_MAX = 1.05 / 4.5 - 0.05;

/**
 * 头像用色：传入已校验的 #rrggbb；白字压上去对比度不够时按同比例压暗三通道（色相不变），每次 1%，最多 60%。
 * 已经够深的原样返回。预置 8 色里 绿 / 橙 / 青 / 红 四个会被压暗，其余不变。
 */
export function expertAvatarSafeColor(color: string): string {
  if (hexLuminance(color) <= AVATAR_LUM_MAX) return color;
  const base = [1, 3, 5].map((i) => parseInt(color.slice(i, i + 2), 16));
  for (let step = 1; step <= 60; step++) {
    const hex = '#' + base.map((v) => Math.round(v * (1 - step / 100)).toString(16).padStart(2, '0')).join('');
    if (hexLuminance(hex) <= AVATAR_LUM_MAX) return hex;
  }
  return '#000000';
}

/* ===== 展示口径（唯一来源，卡片 / 列表 / 详情共用） ===== */

/** 来自专家包时的来源标签（如「来自专家包 · v1.0.0」）；非专家包返回空串 */
export function expertPackageSourceLabel(
  e: Pick<ExpertVo, 'sourceKind' | 'builtin'> & { packageVersion?: string | null }
): string {
  if (e.sourceKind !== 'package') return '';
  const ver = typeof e.packageVersion === 'string' ? e.packageVersion.trim().replace(/^[vV]/, '') : '';
  return ver ? `来自专家包 · v${ver}` : '来自专家包';
}

/** 卡片副标题「分类 · 来源」里的来源文案：预置专家 / 同租户共享 / 来自专家包 · v1.0.0 */
export function expertSourceLabel(e: Pick<ExpertVo, 'sourceKind' | 'builtin'> & { packageVersion?: string | null }): string {
  const pkgLabel = expertPackageSourceLabel(e);
  if (pkgLabel) return pkgLabel;
  return isBuiltinExpert(e) ? '预置专家' : '同租户共享';
}

/** 卡片底部状态文案（文字标识，不仅靠颜色）：已启用 · 同租户可用 / 已停用 */
export function expertStatusText(status: ExpertPublishStatus): string {
  switch (status) {
    case 'shared':
      return '已启用 · 同租户可用';
    case 'disabled':
      return '已停用';
    case 'pending':
      return '待审核';
    case 'rejected':
      return '已驳回';
    case 'draft':
      return '草稿';
    default:
      return '已停用';
  }
}

/** 管理列表 / 详情底部状态徽标文案：草稿 / 待审核 / 已共享 / 已驳回 / 已停用 */
export function expertBadgeText(status: ExpertPublishStatus): string {
  switch (status) {
    case 'shared':
      return '已共享';
    case 'disabled':
      return '已停用';
    case 'pending':
      return '待审核';
    case 'rejected':
      return '已驳回';
    case 'draft':
      return '草稿';
    default:
      return '已停用';
  }
}

/** 详情三格说明里的「类型」文案：预置专家 / 自建 / 专家包 */
export function expertTypeLabel(e: Pick<ExpertVo, 'sourceKind' | 'builtin'>): string {
  if (e.sourceKind === 'package') return '专家包';
  return isBuiltinExpert(e) ? '预置专家' : '自建';
}

/**
 * 详情三格说明里的「能力」文案：all=全部工具 / readonly=只读工具 / custom=N 项
 * （格子下面本来就有标签「能力」，值里不再重复写「· 能力」——同示意图 hy-detail；2026-12-22 真机读图改）
 */
export function expertCapabilityText(e: Pick<ExpertDetailVo, 'toolsMode' | 'toolCount'>): string {
  if (e.toolsMode === 'all') return '全部工具';
  if (e.toolsMode === 'readonly') return '只读工具';
  if (e.toolsMode === 'custom') {
    return typeof e.toolCount === 'number' && Number.isFinite(e.toolCount) ? `${e.toolCount} 项` : '自定义工具';
  }
  return '全部工具';
}

/** 详情弹窗底部一行：示例问法 N 条 · 状态徽标 · 同租户可见 */
export function expertDetailFooterText(e: Pick<ExpertDetailVo, 'quickPrompts' | 'publishStatus'>): string {
  const n = Array.isArray(e.quickPrompts) ? e.quickPrompts.filter(Boolean).length : 0;
  return `示例问法：${n} 条 · ${expertBadgeText(e.publishStatus)} · 同租户可见`;
}

/** 能不能召唤：只对已共享且启用的专家出「召唤 / 使用」按钮 */
export function isExpertCallable(e: Pick<ExpertVo, 'publishStatus' | 'enabled'>): boolean {
  return e.publishStatus === 'shared' && e.enabled === true;
}

/** 召唤按钮文案：管理员视角「召唤」，成员视角「使用」 */
export function expertCallLabel(canManage: boolean): string {
  return canManage ? '召唤' : '使用';
}

/* ===== 我的专家行内操作 ===== */

export type ExpertRowAction = 'submit' | 'edit' | 'delete' | 'edit-submit' | 'view' | 'withdraw';

/** 按状态决定行内操作按钮顺序（草稿 / 已驳回另有删除） */
export function expertRowActions(status: ExpertPublishStatus): ExpertRowAction[] {
  switch (status) {
    case 'draft':
      return ['submit', 'edit', 'delete'];
    case 'rejected':
      return ['edit-submit', 'view', 'delete'];
    case 'pending':
      return ['withdraw', 'view'];
    case 'shared':
    case 'disabled':
      return ['edit', 'view'];
    default:
      return ['view'];
  }
}

export function expertRowActionLabel(action: ExpertRowAction): string {
  switch (action) {
    case 'submit':
      return '提交审核';
    case 'edit':
      return '编辑';
    case 'delete':
      return '删除';
    case 'edit-submit':
      return '编辑并提交';
    case 'view':
      return '查看';
    case 'withdraw':
      return '撤回';
    default:
      return action;
  }
}

/** 审核记录动作文案 */
export function reviewActionLabel(action: string): string {
  switch ((action || '').trim().toLowerCase()) {
    case 'approve':
    case 'approved':
      return '通过';
    case 'reject':
    case 'rejected':
      return '驳回';
    case 'submit':
    case 'submitted':
      return '提交审核';
    case 'withdraw':
    case 'withdrawn':
      return '撤回';
    // 启用 / 停用也进审核日志（后端 toggle 每次追加一行 action = enable / disable），不能漏成英文原值
    case 'enable':
    case 'enabled':
      return '启用';
    case 'disable':
    case 'disabled':
      return '停用';
    default:
      return action || '操作';
  }
}

/* ===== 页内表单（纯函数） ===== */

export interface ExpertColorOption {
  value: string;
  label: string;
}

/** 头像颜色 8 预设（与后端 color 字段 varchar(16) 兼容的短 hex 数据值；不是样式色） */
export const EXPERT_COLOR_OPTIONS: readonly ExpertColorOption[] = [
  { value: '#2f5fd0', label: '蓝' },
  { value: '#1f8a5b', label: '绿' },
  { value: '#d97706', label: '橙' },
  { value: '#7c3aed', label: '紫' },
  { value: '#0891b2', label: '青' },
  { value: '#e5484d', label: '红' },
  { value: '#db2777', label: '粉' },
  { value: '#64748b', label: '灰' }
];
export const DEFAULT_EXPERT_COLOR = EXPERT_COLOR_OPTIONS[0].value;

const EXPERT_COLOR_PATTERN = /^#[0-9a-f]{6}$/;

/** 头像颜色规整：#RRGGBB 转小写后放行，空值 / 脏值（不是六位十六进制）回落 fallback，不往外发 */
export function expertColorOr(raw: string | null | undefined, fallback: string): string {
  const color = String(raw ?? '').trim().toLowerCase();
  return EXPERT_COLOR_PATTERN.test(color) ? color : fallback;
}

export const EXPERT_LIMITS = {
  nameMax: 30,
  categoryMax: 32,
  tagsMax: 6,
  tagLenMax: 12,
  quickPromptsMax: 5,
  descriptionMax: 120,
  systemPromptMax: 4000
} as const;

export interface ExpertFormModel {
  name: string;
  category: string;
  color: string;
  tags: string[];
  /** 每行一条示例问法（提交时按行拆成数组） */
  quickPrompts: string;
  description: string;
  systemPrompt: string;
  /** '' = 继承默认（提交转 null） */
  modelConfigId: string;
  /** '' = 继承默认（提交转 null） */
  thinkTier: ExpertThinkTier | '';
  toolsMode: ExpertToolsMode;
  allowedTools: string[];
  injectConventions: boolean;
}

export interface ExpertFormErrors {
  name?: string;
  category?: string;
  tags?: string;
  quickPrompts?: string;
  description?: string;
  systemPrompt?: string;
  allowedTools?: string;
}

export function emptyExpertForm(): ExpertFormModel {
  return {
    name: '',
    category: '',
    color: DEFAULT_EXPERT_COLOR,
    tags: [],
    quickPrompts: '',
    description: '',
    systemPrompt: '',
    modelConfigId: '',
    thinkTier: '',
    toolsMode: 'all',
    allowedTools: [],
    // 快照固定字段之一，但对专家会话不起作用（主会话总会自动读 AGENTS.md；这个标记只管派活子体，专家不是派活目标）。
    // 表单没有开关，固定按后端新建默认值 / 预置专家的口径带 false。
    injectConventions: false
  };
}

export function expertDetailToForm(d: ExpertDetailVo): ExpertFormModel {
  const color = (d.color || '').trim() || DEFAULT_EXPERT_COLOR;
  const toolsMode: ExpertToolsMode = d.toolsMode === 'readonly' || d.toolsMode === 'custom' ? d.toolsMode : 'all';
  return {
    name: d.name || '',
    category: (d.category || '').trim(),
    color,
    tags: Array.isArray(d.tags) ? d.tags.filter(Boolean).slice(0, EXPERT_LIMITS.tagsMax) : [],
    quickPrompts: Array.isArray(d.quickPrompts) ? d.quickPrompts.filter(Boolean).join('\n') : '',
    description: d.description || '',
    systemPrompt: d.systemPrompt || '',
    modelConfigId: d.modelConfigId === null || d.modelConfigId === undefined ? '' : String(d.modelConfigId),
    thinkTier: d.thinkTier === 'fast' || d.thinkTier === 'balanced' || d.thinkTier === 'deep' ? d.thinkTier : '',
    toolsMode,
    allowedTools: Array.isArray(d.allowedTools) ? [...d.allowedTools] : [],
    injectConventions: d.injectConventions === true
  };
}

/** 示例问法文本 → 数组（按行拆、去空白、丢空行） */
export function parseQuickPrompts(text: string): string[] {
  return String(text ?? '')
    .split(/\r?\n/)
    .map((s) => s.trim())
    .filter(Boolean);
}

/** 标签输入：回车添加；空 / 重复忽略；超长 / 超数量返回错误 */
export function addExpertTag(tags: readonly string[], raw: string): { tags: string[]; error: string } {
  const value = String(raw ?? '').trim();
  const current = [...tags];
  if (!value) return { tags: current, error: '' };
  if (value.length > EXPERT_LIMITS.tagLenMax) {
    return { tags: current, error: `每个标签最多 ${EXPERT_LIMITS.tagLenMax} 个字` };
  }
  if (current.includes(value)) return { tags: current, error: '' };
  if (current.length >= EXPERT_LIMITS.tagsMax) {
    return { tags: current, error: `标签最多 ${EXPERT_LIMITS.tagsMax} 个` };
  }
  return { tags: [...current, value], error: '' };
}

export function validateExpertForm(form: ExpertFormModel): ExpertFormErrors {
  const errors: ExpertFormErrors = {};
  const name = (form.name ?? '').trim();
  if (!name) errors.name = '请填写名称';
  else if (name.length > EXPERT_LIMITS.nameMax) errors.name = `名称最多 ${EXPERT_LIMITS.nameMax} 个字`;

  const category = (form.category ?? '').trim();
  if (category.length > EXPERT_LIMITS.categoryMax) errors.category = `分类最多 ${EXPERT_LIMITS.categoryMax} 个字`;

  const tags = Array.isArray(form.tags) ? form.tags : [];
  if (tags.length > EXPERT_LIMITS.tagsMax) errors.tags = `标签最多 ${EXPERT_LIMITS.tagsMax} 个`;
  else if (tags.some((t) => t.trim().length > EXPERT_LIMITS.tagLenMax)) {
    errors.tags = `每个标签最多 ${EXPERT_LIMITS.tagLenMax} 个字`;
  }

  const prompts = parseQuickPrompts(form.quickPrompts);
  if (prompts.length > EXPERT_LIMITS.quickPromptsMax) {
    errors.quickPrompts = `示例问法最多 ${EXPERT_LIMITS.quickPromptsMax} 条`;
  }

  if ((form.description ?? '').length > EXPERT_LIMITS.descriptionMax) {
    errors.description = `简介最多 ${EXPERT_LIMITS.descriptionMax} 个字`;
  }

  const prompt = (form.systemPrompt ?? '').trim();
  if (!prompt) errors.systemPrompt = '请填写人设';
  else if (prompt.length > EXPERT_LIMITS.systemPromptMax) {
    errors.systemPrompt = `人设最多 ${EXPERT_LIMITS.systemPromptMax} 个字`;
  }

  return errors;
}

/** 组装请求体：只含契约字段，不带 ownerId / publishStatus / version；编辑时才带 lockVersion */
export function buildExpertBo(form: ExpertFormModel, lockVersion?: number | string | null): ExpertBo {
  const bo: ExpertBo = {
    name: (form.name ?? '').trim(),
    category: (form.category ?? '').trim(),
    tags: (Array.isArray(form.tags) ? form.tags : []).map((t) => String(t).trim()).filter(Boolean),
    quickPrompts: parseQuickPrompts(form.quickPrompts),
    description: (form.description ?? '').trim(),
    systemPrompt: form.systemPrompt ?? '',
    modelConfigId: form.modelConfigId === '' ? null : form.modelConfigId,
    thinkTier: form.thinkTier === '' ? null : form.thinkTier,
    toolsMode: form.toolsMode === 'readonly' || form.toolsMode === 'custom' ? form.toolsMode : 'all',
    allowedTools: form.toolsMode === 'custom' ? [...(form.allowedTools ?? [])] : [],
    injectConventions: form.injectConventions === true,
    color: expertColorOr(form.color, DEFAULT_EXPERT_COLOR)
  };
  if (lockVersion !== undefined && lockVersion !== null && lockVersion !== '') {
    bo.lockVersion = lockVersion;
  }
  return bo;
}
