/**
 * 专家模式一期：接口层返回体解包（与后端 VO 逐字段对账）。
 *
 * 守：request 拦截器成功时回的是 R 包装 { code, msg, data }；各解包函数必须在 R 包装、
 * AxiosResponse 套 R、裸对象三种形态下都拿到同一份结果。批量启停的后端回包是
 * R{ data: { ok: string[], failed: [{ id, reason }] } }——ok 是「装结果的盒子」上的字段，
 * 不能把它的值（数组）当成整个结果（2026-12-22 实测：原实现恒回空，界面永远显示
 * 「成功 0 个，失败 0 个」，逐条失败原因一条都不出）。
 */
import { describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));

import request from '@/utils/request';
import {
  batchToggleExperts,
  buildExpertBo,
  buildKbBinding,
  createExpert,
  DEFAULT_EXPERT_COLOR,
  defaultKbForm,
  emptyExpertForm,
  expertAvatarBg,
  expertCapabilityText,
  expertDetailToForm,
  expertIconLabel,
  expertIconOrNull,
  expertKbBindingSummary,
  expertSaveErrorMessage,
  findExpertById,
  getExpert,
  getExpertReviews,
  isLockVersionError,
  kbBindingSummary,
  kbBindingToForm,
  kbConnectionLabel,
  kbProviderLabel,
  normalizeKbConnection,
  normalizeKbKnowledgeBases,
  pruneKbBindingToVisible,
  reviewActionLabel,
  unwrapBatchToggle,
  unwrapExpertDetail,
  unwrapExperts,
  unwrapReviews,
  updateExpert,
  validateExpertForm
} from './expert';
import type { ExpertDetailVo } from './expert';

const requestMock = vi.mocked(request);

const BATCH_BODY = {
  ok: ['101', '102'],
  failed: [{ id: 103, reason: '专家不存在' }, { id: 104, reason: '仅已停用的专家可以重新启用（当前状态：草稿）' }]
};
// 解包后失败项的 id 一律是字符串（后端 Long 过了 JS 安全整数范围会序列化成字符串，转 Number 会丢精度）
const BATCH_OUT = {
  ok: ['101', '102'],
  failed: [{ id: '103', reason: '专家不存在' }, { id: '104', reason: '仅已停用的专家可以重新启用（当前状态：草稿）' }]
};
const R = (data: unknown) => ({ code: 200, msg: '操作成功', data });

describe('批量启停解包 · 三种返回形态同一份结果', () => {
  it('R 包装：ok 与 failed 都取 data 里的那份', () => {
    expect(unwrapBatchToggle(R(BATCH_BODY))).toEqual(BATCH_OUT);
  });

  it('裸对象：原样解出', () => {
    expect(unwrapBatchToggle(BATCH_BODY)).toEqual(BATCH_OUT);
  });

  it('AxiosResponse 套 R：往里多走一层', () => {
    expect(unwrapBatchToggle({ data: R(BATCH_BODY) })).toEqual(BATCH_OUT);
  });

  it('失败项 id 是超大整数字符串时原样保留，不转成丢精度的数字（2026-12-22 接口联调实测回包；失败原因的文案是后端回修后的中文状态词）', () => {
    const out = unwrapBatchToggle(R({
      ok: ['2135070491968598018'],
      failed: [{ id: '2135070493293998081', reason: '仅已发布的专家可以停用（当前状态：草稿）' }, { id: 999999999, reason: '专家不存在' }]
    }));
    expect(out.ok).toEqual(['2135070491968598018']);
    expect(out.failed).toEqual([
      { id: '2135070493293998081', reason: '仅已发布的专家可以停用（当前状态：草稿）' },
      { id: '999999999', reason: '专家不存在' }
    ]);
  });

  it('batchToggleExperts 端到端：走统一 request、路径 / 入参正确、结果不是空的', async () => {
    requestMock.mockResolvedValueOnce(R(BATCH_BODY) as never);

    const res = await batchToggleExperts([101, 102, 103, 104], false);

    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/subagent/experts/batch-toggle',
      method: 'post',
      data: { ids: [101, 102, 103, 104], enabled: false },
      custom: { silent: true }
    });
    expect(res.ok).toEqual(['101', '102']);
    expect(res.failed).toEqual([
      { id: '103', reason: '专家不存在' },
      { id: '104', reason: '仅已停用的专家可以重新启用（当前状态：草稿）' }
    ]);
  });
});

describe('批量启停解包 · 容错', () => {
  it('失败项里混进坏数据：丢掉坏项、空原因补「操作失败」', () => {
    const out = unwrapBatchToggle(
      R({
        ok: ['1', 2, null, { x: 1 }],
        failed: [{ id: '7', reason: '  ' }, { id: 'abc', reason: 'x' }, null, 'str', { reason: '没有 id' }]
      })
    );
    expect(out.ok).toEqual(['1', '2']);
    expect(out.failed).toEqual([{ id: '7', reason: '操作失败' }]);
  });

  it('回包里没有结果盒子（空值 / 字符串 / 只有外层）：按空结果处理，不抛错', () => {
    for (const bad of [null, undefined, 'x', 42, [], R(null), R([])]) {
      expect(unwrapBatchToggle(bad)).toEqual({ ok: [], failed: [] });
    }
  });
});

describe('其余解包函数 · R 包装形态回归', () => {
  it('详情：取 data 里带 id 的那个对象', () => {
    const detail = { id: 88, slug: 'weekly-report', name: '周报助手', systemPrompt: null };
    expect(unwrapExpertDetail(R(detail))).toEqual(detail);
    expect(unwrapExpertDetail(detail)).toEqual(detail);
    expect(unwrapExpertDetail(R(null))).toBeNull();
  });

  it('审核记录：data 是数组，逐项取 action / reason / operatorName / createTime', () => {
    const rows = [
      { action: 'approve', reason: null, operatorName: '张三', createTime: '2026-12-22 10:00:00' },
      { action: 'reject', reason: '人设不清', operatorName: null, createTime: null }
    ];
    expect(unwrapReviews(R(rows))).toEqual(rows);
    expect(unwrapReviews(R(null))).toEqual([]);
  });

  it('列表：data.items', () => {
    const items = [{ id: 1, slug: 'a', name: '甲' }];
    expect(unwrapExperts({ data: { code: 200, data: { items } } })).toEqual(items);
    expect(unwrapExperts(R({ items }))).toEqual(items);
    expect(unwrapExperts(R(null))).toEqual([]);
  });

  it('getExpert / getExpertReviews：端到端取到 data', async () => {
    requestMock.mockResolvedValueOnce(R({ id: 9, slug: 's', name: 'n' }) as never);
    expect(await getExpert(9)).toEqual({ id: 9, slug: 's', name: 'n' });
    requestMock.mockResolvedValueOnce(R([{ action: 'approve', reason: null, operatorName: null, createTime: null }]) as never);
    expect(await getExpertReviews(9)).toEqual([
      { action: 'approve', reason: null, operatorName: null, createTime: null }
    ]);
  });
});

describe('按 id 找专家 · 会话回包与列表回包的 id 类型不一定一样（2026-12-22 回归半径扫描 R2-H3）', () => {
  // 雪花 id 过了 JS 安全整数，后端 BigNumberSerializer 会写成字符串；小 id 仍是数字
  const list = [
    { id: '1978234567890123456', name: '甲' },
    { id: 12, name: '乙' }
  ];

  it('雪花 id 两边都是字符串：找得到', () => {
    expect(findExpertById(list, '1978234567890123456')?.name).toBe('甲');
  });

  it('一边数字一边字符串（小 id）：按字符串比也找得到，不能用 ===', () => {
    expect(findExpertById(list, '12')?.name).toBe('乙');
    expect(findExpertById(list, 12)?.name).toBe('乙');
  });

  it('空 id / 找不到 / 空列表：回 null，不抛错', () => {
    expect(findExpertById(list, null)).toBeNull();
    expect(findExpertById(list, undefined)).toBeNull();
    expect(findExpertById(list, '999')).toBeNull();
    expect(findExpertById([], 12)).toBeNull();
  });
});

describe('保存失败文案 · 409 要分清「别人改过」和别的原因（2026-12-22 接口联调实测）', () => {
  it('乐观锁冲突（后端原话带「已被其他人修改」或 lockVersion）→ 统一提示「别人刚改过，请刷新后重试」', () => {
    expect(expertSaveErrorMessage({ code: 409, msg: '专家已被其他人修改，请刷新后重试' })).toBe('别人刚改过，请刷新后重试');
    expect(expertSaveErrorMessage({ response: { status: 409, data: { code: 409, msg: 'lockVersion 已过期' } } }))
      .toBe('别人刚改过，请刷新后重试');
    expect(isLockVersionError({ code: 409, msg: 'lockVersion 已过期' })).toBe(true);
  });

  it('只有一个 409 状态码、没有后端原话：按锁冲突处理（保留旧行为）', () => {
    expect(isLockVersionError({ response: { status: 409 } })).toBe(true);
    expect(isLockVersionError({ status: 409 })).toBe(true);
  });

  it('409 但原因是别的（标识被占用 / 状态不允许）→ 显示后端原话，不许说成「别人刚改过」', () => {
    expect(expertSaveErrorMessage({ code: 409, msg: '专家标识「qa」已被占用，请更换名称' }, '保存失败'))
      .toBe('专家标识「qa」已被占用，请更换名称');
    expect(expertSaveErrorMessage({ code: 409, msg: '自动生成专家标识失败，请更换名称后重试' }, '保存失败'))
      .toBe('自动生成专家标识失败，请更换名称后重试');
    expect(expertSaveErrorMessage({ code: 409, msg: '专家状态已变化，请刷新后重试' }, '保存失败'))
      .toBe('专家状态已变化，请刷新后重试');
    expect(isLockVersionError({ code: 409, msg: '专家标识「qa」已被占用，请更换名称' })).toBe(false);
  });

  it('非 409：显示后端原话；没有原话用兜底', () => {
    expect(expertSaveErrorMessage({ code: 400, msg: '名称不能为空' }, '保存失败')).toBe('名称不能为空');
    expect(expertSaveErrorMessage({}, '保存失败')).toBe('保存失败');
    expect(expertSaveErrorMessage('plain text', '保存失败')).toBe('plain text');
    expect(isLockVersionError({ code: 400, msg: '名称不能为空' })).toBe(false);
  });
});

describe('审核记录动作文案 · 启停也进审核日志（2026-12-22 字面一致性核对 R3-P2-17）', () => {
  // 后端 toggle 会往 assistant_expert_review 追加 action = enable / disable，审核记录列表会显示这两行
  it('六个动作都是中文，不漏英文原值', () => {
    expect(reviewActionLabel('submit')).toBe('提交审核');
    expect(reviewActionLabel('approve')).toBe('通过');
    expect(reviewActionLabel('reject')).toBe('驳回');
    expect(reviewActionLabel('withdraw')).toBe('撤回');
    expect(reviewActionLabel('enable')).toBe('启用');
    expect(reviewActionLabel('disable')).toBe('停用');
    expect(reviewActionLabel(' Enable ')).toBe('启用');
  });

  it('不认识的动作原样显示；空值显示「操作」', () => {
    expect(reviewActionLabel('archive')).toBe('archive');
    expect(reviewActionLabel('')).toBe('操作');
    expect(reviewActionLabel(undefined as unknown as string)).toBe('操作');
  });
});

describe('专家能力文案 · expertCapabilityText 各分支（2026-12-22 加固）', () => {
  it('全部工具 / 只读工具 / 自定义 3 项 各出对应文案', () => {
    expect(expertCapabilityText({ toolsMode: 'all', toolCount: null })).toBe('全部工具');
    expect(expertCapabilityText({ toolsMode: 'readonly', toolCount: null })).toBe('只读工具');
    expect(expertCapabilityText({ toolsMode: 'custom', toolCount: 3 })).toBe('3 项');
  });

  it('自定义 0 项写「0 项」不落兜底；缺数字 / 非有限数落「自定义工具」；缺模式按全部工具', () => {
    expect(expertCapabilityText({ toolsMode: 'custom', toolCount: 0 })).toBe('0 项');
    expect(expertCapabilityText({ toolsMode: 'custom', toolCount: null })).toBe('自定义工具');
    expect(expertCapabilityText({ toolsMode: 'custom', toolCount: undefined })).toBe('自定义工具');
    expect(expertCapabilityText({ toolsMode: 'custom', toolCount: Number.NaN })).toBe('自定义工具');
    expect(expertCapabilityText({ toolsMode: undefined, toolCount: 5 })).toBe('全部工具');
  });
});

describe('批量回包解包 · 成功 / 全失败 / 部分失败 / 空回包 / 超大 id', () => {
  it('全部成功：ok 全在、failed 为空', () => {
    expect(unwrapBatchToggle(R({ ok: ['1', '2'], failed: [] }))).toEqual({ ok: ['1', '2'], failed: [] });
    expect(unwrapBatchToggle({ ok: [3], failed: [] })).toEqual({ ok: ['3'], failed: [] });
  });

  it('全部失败：ok 为空、每条 failed 都带字符串 id 与原话原因', () => {
    expect(
      unwrapBatchToggle(
        R({
          ok: [],
          failed: [
            { id: 5, reason: '仅已停用的专家可以重新启用（当前状态：草稿）' },
            { id: '6', reason: '仅已发布的专家可以停用（当前状态：草稿）' }
          ]
        })
      )
    ).toEqual({
      ok: [],
      failed: [
        { id: '5', reason: '仅已停用的专家可以重新启用（当前状态：草稿）' },
        { id: '6', reason: '仅已发布的专家可以停用（当前状态：草稿）' }
      ]
    });
  });

  it('部分失败：成功列表与失败明细都保留', () => {
    expect(unwrapBatchToggle(R({ ok: ['11'], failed: [{ id: 12, reason: '专家不存在' }] }))).toEqual({
      ok: ['11'],
      failed: [{ id: '12', reason: '专家不存在' }]
    });
  });

  it('空回包：R({}) / { ok: [] } / null / undefined 都解成空结果不抛错', () => {
    for (const bad of [R({}), { ok: [] }, null, undefined]) {
      expect(unwrapBatchToggle(bad)).toEqual({ ok: [], failed: [] });
    }
  });

  it('超出安全整数的雪花号 id：原样保留为字符串，不转成 Number 丢精度', () => {
    const snowflake = '2135070493293998081';
    const out = unwrapBatchToggle(R({ ok: ['2135070491968598018'], failed: [{ id: snowflake, reason: '仅已发布的专家可以停用（当前状态：草稿）' }] }));
    expect(out.ok).toEqual(['2135070491968598018']);
    expect(out.failed).toHaveLength(1);
    expect(typeof out.failed[0].id).toBe('string');
    expect(out.failed[0].id).toBe(snowflake);
    expect(Number.isSafeInteger(Number(out.failed[0].id))).toBe(false);
  });
});

describe('409 识别 · 锁冲突与其它 409 再分界', () => {
  it('response.data.msg 说「已被其他人修改」算锁冲突；通用 409 状态文案不算锁冲突，也不能说成「别人刚改过」', () => {
    expect(isLockVersionError({ response: { status: 409, data: { code: 409, msg: '专家已被其他人修改，请刷新后重试' } } })).toBe(true);
    expect(
      expertSaveErrorMessage({ response: { status: 409, data: { code: 409, msg: '专家已被其他人修改，请刷新后重试' } } }, '保存失败')
    ).toBe('别人刚改过，请刷新后重试');
    expect(isLockVersionError({ status: 409, message: 'Request failed with status code 409' })).toBe(false);
    expect(expertSaveErrorMessage({ status: 409, message: 'Request failed with status code 409' }, '保存失败')).toBe(
      'Request failed with status code 409'
    );
  });
});

describe('表单校验边界 · validateExpertForm', () => {
  const base = () => ({ ...emptyExpertForm(), name: '合同审阅', systemPrompt: '你是合同审阅专家' });

  it('名称 30 收 31 拒、分类 32 收 33 拒、简介 120 收 121 拒', () => {
    expect(validateExpertForm({ ...base(), name: '名'.repeat(30) })).toEqual({});
    expect(validateExpertForm({ ...base(), name: '名'.repeat(31) }).name).toBe('名称最多 30 个字');
    expect(validateExpertForm({ ...base(), category: '类'.repeat(32) })).toEqual({});
    expect(validateExpertForm({ ...base(), category: '类'.repeat(33) }).category).toBe('分类最多 32 个字');
    expect(validateExpertForm({ ...base(), description: '简'.repeat(120) })).toEqual({});
    expect(validateExpertForm({ ...base(), description: '简'.repeat(121) }).description).toBe('简介最多 120 个字');
  });

  it('标签 6 个 × 12 字收、7 个或任一 13 字拒；示例问法 5 条收 6 条拒', () => {
    const six = Array.from({ length: 6 }, (_, i) => '标'.repeat(11) + String(i));
    expect(six.every((t) => t.length === 12)).toBe(true);
    expect(validateExpertForm({ ...base(), tags: six })).toEqual({});
    expect(validateExpertForm({ ...base(), tags: [...six, '额外标签'] }).tags).toBe('标签最多 6 个');
    expect(validateExpertForm({ ...base(), tags: [...six.slice(0, 5), '标'.repeat(13)] }).tags).toBe('每个标签最多 12 个字');
    expect(validateExpertForm({ ...base(), quickPrompts: ['一', '二', '三', '四', '五'].join('\n') })).toEqual({});
    expect(validateExpertForm({ ...base(), quickPrompts: ['一', '二', '三', '四', '五', '六'].join('\n') }).quickPrompts).toBe(
      '示例问法最多 5 条'
    );
  });

  it('人设：空拒、4000 字收、4001 字拒', () => {
    expect(validateExpertForm({ ...base(), systemPrompt: '' }).systemPrompt).toBe('请填写人设');
    expect(validateExpertForm({ ...base(), systemPrompt: '人'.repeat(4000) })).toEqual({});
    expect(validateExpertForm({ ...base(), systemPrompt: '人'.repeat(4001) }).systemPrompt).toBe('人设最多 4000 个字');
  });
});

describe('请求体组装 · buildExpertBo', () => {
  it('只含契约字段，不带 ownerId / sourceKind / version / publishStatus / builtin；编辑才带 lockVersion', () => {
    const form = {
      ...emptyExpertForm(),
      name: ' 合同审阅 ',
      category: ' 法务合规 ',
      tags: [' 条款 ', ''],
      quickPrompts: '帮我审合同\n\n列出风险\n',
      description: ' 逐条审 ',
      systemPrompt: ' 你是合同审阅专家 '
    };
    const createBo = buildExpertBo(form);
    expect(Object.keys(createBo).sort()).toEqual(
      [
        'allowedTools',
        'category',
        'color',
        'description',
        'icon',
        'injectConventions',
        'kbBinding',
        'modelConfigId',
        'name',
        'quickPrompts',
        'systemPrompt',
        'tags',
        'thinkTier',
        'toolsMode'
      ].sort()
    );
    for (const forbidden of ['ownerId', 'sourceKind', 'version', 'publishStatus', 'builtin', 'lockVersion']) {
      expect(createBo).not.toHaveProperty(forbidden);
    }
    expect(createBo.name).toBe('合同审阅');
    expect(createBo.category).toBe('法务合规');
    expect(createBo.tags).toEqual(['条款']);
    expect(createBo.quickPrompts).toEqual(['帮我审合同', '列出风险']);
    expect(createBo.modelConfigId).toBeNull();
    expect(createBo.thinkTier).toBeNull();
    expect(createBo.allowedTools).toEqual([]);
    // 头像颜色必须进请求体（2026-12-22 前后端终审 R5：此前表单能选、请求体不带，存不下）
    expect(createBo.color).toBe(form.color);

    expect(buildExpertBo(form, 5).lockVersion).toBe(5);
    expect(buildExpertBo(form, '')).not.toHaveProperty('lockVersion');
  });

  it('头像颜色：表单选了哪个就带哪个；空值回落默认蓝，非 #rrggbb 的脏值不往外发', () => {
    const form = { ...emptyExpertForm(), name: '甲', systemPrompt: '人设' };
    expect(buildExpertBo({ ...form, color: '#1f8a5b' }).color).toBe('#1f8a5b');
    expect(buildExpertBo({ ...form, color: '' }).color).toBe(DEFAULT_EXPERT_COLOR);
    expect(buildExpertBo({ ...form, color: 'red' }).color).toBe(DEFAULT_EXPERT_COLOR);
    expect(buildExpertBo({ ...form, color: '#AA3366' }).color).toBe('#aa3366');
  });

  it('模型 / 档位：空串转 null，有值原样；toolsMode=custom 只带勾选白名单，非 custom 清空白名单', () => {
    const form = {
      ...emptyExpertForm(),
      name: '甲',
      systemPrompt: '人设',
      modelConfigId: '9',
      thinkTier: 'deep' as const,
      toolsMode: 'custom' as const,
      allowedTools: ['read_file']
    };
    const bo = buildExpertBo(form);
    expect(bo.modelConfigId).toBe('9');
    expect(bo.thinkTier).toBe('deep');
    expect(bo.toolsMode).toBe('custom');
    expect(bo.allowedTools).toEqual(['read_file']);
    const all = buildExpertBo({ ...form, toolsMode: 'all' });
    expect(all.toolsMode).toBe('all');
    expect(all.allowedTools).toEqual([]);
  });
});

describe('头像底色 expertAvatarBg（2026-12-22 宿主自审 + V1 视觉复核回源 + H 席暗色复核回修）', () => {
  const PALETTE = ['#2f5fd0', '#1f8a5b', '#d97706', '#7c3aed', '#0891b2', '#e5484d', '#db2777', '#64748b'];
  const lin = (v: number) => {
    v /= 255;
    return v <= 0.03928 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
  };
  const lum = (rgb: number[]) => 0.2126 * lin(rgb[0]) + 0.7152 * lin(rgb[1]) + 0.0722 * lin(rgb[2]);
  const hex2 = (h: string) => [1, 3, 5].map((i) => parseInt(h.slice(i, i + 2), 16));
  /** 白字压在这个颜色上的对比度 */
  const onWhite = (h: string) => 1.05 / (lum(hex2(h)) + 0.05);
  /** 渐变两端的色值：第一端 #rrggbb；第二端 = color-mix(… X 72%, #000) 按 72% 混黑算回 #rrggbb。
   *  第二端基色必须与第一端相同（否则只校验第一端、拿第一端推算第二端，会把第二端基色写错蒙混过关——2026-12-22 K 席复核）。 */
  const stops = (bg: string): [string, string] => {
    const m = bg.match(/^linear-gradient\(135deg, (#[0-9a-f]{6}), color-mix\(in srgb, (#[0-9a-f]{6}) 72%, #000\)\)$/);
    if (!m) throw new Error('渐变格式不对（第二端必须向纯黑混，不能混主题文字色）：' + bg);
    const first = m[1];
    const mixBase = m[2];
    if (mixBase !== first) throw new Error('渐变第二端基色必须与第一端一致：' + bg);
    const second = '#' + hex2(mixBase).map((v) => Math.round(v * 0.72).toString(16).padStart(2, '0')).join('');
    return [first, second];
  };

  it('空值 / 不合法回落专家默认蓝（不是主题色令牌：暗色主题下主色令牌是白色，白字会看不见）', () => {
    const fallback = 'linear-gradient(135deg, #2f5fd0, color-mix(in srgb, #2f5fd0 72%, #000))';
    expect(expertAvatarBg(null)).toBe(fallback);
    expect(expertAvatarBg(undefined)).toBe(fallback);
    expect(expertAvatarBg('')).toBe(fallback);
    expect(expertAvatarBg('   ')).toBe(fallback);
    expect(expertAvatarBg('red; } body { background: red')).toBe(fallback);
    expect(expertAvatarBg('#2f5fd0; color: red')).toBe(fallback);
    expect(expertAvatarBg('#abc')).toBe(fallback);
    expect(expertAvatarBg('rgb(1,2,3)')).toBe(fallback);
  });

  it('8 个色板值：渐变两端白字对比度都 ≥ 4.5:1（第一端压暗到阈值，第二端向纯黑混 28% 只会更深）', () => {
    for (const c of PALETTE) {
      const [first, second] = stops(expertAvatarBg(c));
      expect(onWhite(first), `${c} → 第一端 ${first}`).toBeGreaterThanOrEqual(4.5);
      expect(onWhite(second), `${c} → 第二端 ${second}`).toBeGreaterThanOrEqual(4.5);
      // 第二端不浅于第一端：暗色主题把 --app-text 变浅色时，旧写法（混 var(--app-text)）第二端会掉到 3 以下
      expect(onWhite(second), `${c} 第二端应比第一端更深`).toBeGreaterThanOrEqual(onWhite(first));
    }
  });

  it('渐变只用算好的十六进制色，不引用任何主题变量（亮 / 暗主题下渲染结果一致）', () => {
    for (const c of [...PALETTE, null, '', 'not-a-color']) {
      const bg = expertAvatarBg(c);
      expect(bg).not.toContain('var(--');
      expect(bg).not.toContain('--app-text');
    }
  });

  it('本来就达标的颜色原样用（蓝 / 紫 / 粉 / 灰不变形）', () => {
    expect(stops(expertAvatarBg('#2f5fd0'))[0]).toBe('#2f5fd0');
    expect(stops(expertAvatarBg('#7c3aed'))[0]).toBe('#7c3aed');
    expect(stops(expertAvatarBg('#db2777'))[0]).toBe('#db2777');
    expect(stops(expertAvatarBg('#64748b'))[0]).toBe('#64748b');
  });

  it('压暗后的颜色仍是原来的色相（橙还是橙、绿还是绿）', () => {
    const orange = hex2(stops(expertAvatarBg('#d97706'))[0]);
    expect(orange[0]).toBeGreaterThan(orange[1]);
    expect(orange[1]).toBeGreaterThan(orange[2]);
    const green = hex2(stops(expertAvatarBg('#1f8a5b'))[0]);
    expect(green[1]).toBeGreaterThan(green[0]);
    expect(green[1]).toBeGreaterThan(green[2]);
  });

  it('大小写 / 两侧空白：规整后照常生效', () => {
    expect(stops(expertAvatarBg('  #D97706 '))[0]).toBe(stops(expertAvatarBg('#d97706'))[0]);
  });
});

describe('专家图标 · 表单与请求体（2026-12-22 专家二期 Q1-1 / Q2-1 / Q3-1）', () => {
  const DETAIL_BASE: ExpertDetailVo = {
    id: 1,
    slug: 'demo',
    name: '合同审阅',
    color: '#2f5fd0',
    category: null,
    tags: [],
    quickPrompts: [],
    description: null,
    publishStatus: 'shared',
    sourceKind: 'manual',
    builtin: false,
    enabled: true,
    canEdit: true
  };

  it('emptyExpertForm().icon === null（新建默认无图标）', () => {
    expect(emptyExpertForm().icon).toBeNull();
  });

  it('expertDetailToForm：合法 lucide / emoji 原样保留；空值、缺省与非法值回落 null', () => {
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: 'lucide:file-text' }).icon).toBe('lucide:file-text');
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: '📄' }).icon).toBe('📄');
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: 'lucide:not-real' }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: '<svg></svg>' }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: ' lucide:file-text ' }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: '' }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: null }).icon).toBeNull();
    expect(expertDetailToForm(DETAIL_BASE).icon).toBeNull();
  });

  it('buildExpertBo：icon 字段永远在请求体里（null 也带，不省略）；合法值原样；非法值按 null 发', () => {
    const form = { ...emptyExpertForm(), name: '甲', systemPrompt: '人设' };
    const boNull = buildExpertBo(form);
    expect(Object.prototype.hasOwnProperty.call(boNull, 'icon')).toBe(true);
    expect(boNull.icon).toBeNull();
    expect(buildExpertBo({ ...form, icon: 'lucide:file-text' }).icon).toBe('lucide:file-text');
    expect(buildExpertBo({ ...form, icon: '📄' }).icon).toBe('📄');
    expect(buildExpertBo({ ...form, icon: 'lucide:nope' }).icon).toBeNull();
    expect(buildExpertBo({ ...form, icon: '' }).icon).toBeNull();
  });

  it('expertIconOrNull：与 projectIcon.ts 同一值域口径', () => {
    expect(expertIconOrNull('lucide:file-text')).toBe('lucide:file-text');
    expect(expertIconOrNull('📄')).toBe('📄');
    expect(expertIconOrNull('lucide:unknown')).toBeNull();
    expect(expertIconOrNull('hello')).toBeNull();
    expect(expertIconOrNull('')).toBeNull();
    expect(expertIconOrNull(null)).toBeNull();
    expect(expertIconOrNull(undefined)).toBeNull();
  });

  it('expertIconLabel：lucide / emoji 用中文名，空值与非法值返回 null', () => {
    expect(expertIconLabel('lucide:file-text')).toBe('内置图标 · 文本文档');
    expect(expertIconLabel('lucide:briefcase')).toBe('内置图标 · 公文包');
    expect(expertIconLabel('📄')).toBe('表情 · 文档');
    expect(expertIconLabel(null)).toBeNull();
    expect(expertIconLabel('')).toBeNull();
    expect(expertIconLabel('lucide:not-real')).toBeNull();
    expect(expertIconLabel('not-an-icon')).toBeNull();
  });

  it('expertIconOrNull 边界：白名单外 lucide / 超长 / 空白包裹 / 超长表情回落 null；组合表情原样保留', () => {
    expect(expertIconOrNull('lucide:scale')).toBeNull();
    expect(expertIconOrNull('lucide:hammer')).toBe('lucide:hammer');
    expect(expertIconOrNull('lucide:trash-2')).toBe('lucide:trash-2');
    expect(expertIconOrNull('lucide:' + 'a'.repeat(60))).toBeNull();
    expect(expertIconOrNull(' lucide:file-text')).toBeNull();
    expect(expertIconOrNull('lucide:file-text ')).toBeNull();
    expect(expertIconOrNull(' 📄 ')).toBeNull();
    expect(expertIconOrNull('😀'.repeat(17))).toBeNull();
    expect(expertIconOrNull('👨‍👩‍👧‍👦')).toBe('👨‍👩‍👧‍👦');
    expect(expertIconOrNull('👍🏽')).toBe('👍🏽');
  });

  it('expertIconLabel 边界：组合表情用中文名、白名单外合法表情回退表情本身；空白 / 大小写 / 超长 / 空 key 返回 null', () => {
    expect(expertIconLabel('👨‍👩‍👧‍👦')).toBe('表情 · 家庭');
    expect(expertIconLabel('👍🏽')).toBe('表情 · 点赞（肤色）');
    expect(expertIconLabel('🦄')).toBe('表情 · 🦄');
    expect(expertIconLabel(' lucide:file-text ')).toBeNull();
    expect(expertIconLabel('lucide:Hammer')).toBeNull();
    expect(expertIconLabel('lucide:')).toBeNull();
    expect(expertIconLabel('😀'.repeat(17))).toBeNull();
    expect(expertIconLabel(undefined)).toBeNull();
  });

  it('expertDetailToForm：icon 为白名单外 lucide / 超长 / 空白包裹 / undefined 均回落 null；组合表情保留', () => {
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: 'lucide:scale' }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: '😀'.repeat(17) }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: ' 📄 ' }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: undefined }).icon).toBeNull();
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: '👨‍👩‍👧‍👦' }).icon).toBe('👨‍👩‍👧‍👦');
    expect(expertDetailToForm({ ...DETAIL_BASE, icon: 'lucide:trash-2' }).icon).toBe('lucide:trash-2');
  });

  it('buildExpertBo：icon 为 undefined / 白名单外 lucide / 空白包裹时仍带 icon 键且发 null；组合表情与带数字 key 原样发', () => {
    const form = { ...emptyExpertForm(), name: '甲', systemPrompt: '人设' };
    const boUndefined = buildExpertBo({ ...form, icon: undefined as unknown as string | null });
    expect(Object.prototype.hasOwnProperty.call(boUndefined, 'icon')).toBe(true);
    expect(boUndefined.icon).toBeNull();
    const boScale = buildExpertBo({ ...form, icon: 'lucide:scale' });
    expect(Object.prototype.hasOwnProperty.call(boScale, 'icon')).toBe(true);
    expect(boScale.icon).toBeNull();
    expect(buildExpertBo({ ...form, icon: ' 📄 ' }).icon).toBeNull();
    expect(buildExpertBo({ ...form, icon: '👨‍👩‍👧‍👦' }).icon).toBe('👨‍👩‍👧‍👦');
    expect(buildExpertBo({ ...form, icon: 'lucide:trash-2' }).icon).toBe('lucide:trash-2');
  });
});

describe('接口契约注释（2026-12-22 宿主自审）', () => {
  it('列表接口那一行写明是「前缀本身」：原来写成 GET /?category=…，读起来像多一层空路径', () => {
    const src = fs.readFileSync(path.resolve(path.dirname(fileURLToPath(import.meta.url)), 'expert.ts'), 'utf8');
    expect(src).toContain('GET    （前缀本身）?category=&status=&q=');
    expect(src).not.toContain('GET    /?category=&status=&q=');
  });
});

describe('知识来源 · 表单模型 / 校验 / 请求体（2026-12-23 二期之二）', () => {
  const base = () => ({ ...emptyExpertForm(), name: '制度问答', systemPrompt: '你是制度问答专家' });
  const enabledKb = () => ({
    ...defaultKbForm(),
    enabled: true,
    connectionId: '123',
    kbIds: ['kb-1', 'kb-2']
  });

  it('新建默认：未启用、每次最多取 5、相似度门槛 0.3、故障策略 DEGRADE', () => {
    expect(emptyExpertForm().kb).toEqual({
      enabled: false,
      connectionId: '',
      kbIds: [],
      topK: '5',
      scoreThreshold: '0.3',
      failurePolicy: 'DEGRADE'
    });
  });

  it('详情回填：kbBinding 有值原样回填；null / 缺省 / 脏值回落默认', () => {
    const form = expertDetailToForm({
      id: 1,
      slug: 'demo',
      name: '制度问答',
      color: null,
      category: null,
      tags: [],
      quickPrompts: [],
      description: null,
      publishStatus: 'shared',
      sourceKind: 'manual',
      builtin: false,
      enabled: true,
      canEdit: true,
      kbBinding: {
        connectionId: 123,
        kbIds: ['kb-1', 'kb-2'],
        topK: 7,
        scoreThreshold: 0.35,
        failurePolicy: 'BLOCK',
        enabled: true
      }
    });
    expect(form.kb).toEqual({
      enabled: true,
      connectionId: '123',
      kbIds: ['kb-1', 'kb-2'],
      topK: '7',
      scoreThreshold: '0.35',
      failurePolicy: 'BLOCK'
    });
    const empty = expertDetailToForm({
      id: 1,
      slug: 'demo',
      name: '制度问答',
      color: null,
      category: null,
      tags: [],
      quickPrompts: [],
      description: null,
      publishStatus: 'shared',
      sourceKind: 'manual',
      builtin: false,
      enabled: true,
      canEdit: true,
      kbBinding: null
    });
    expect(empty.kb).toEqual(defaultKbForm());
    expect(kbBindingToForm(undefined)).toEqual(defaultKbForm());
    expect(
      kbBindingToForm({ enabled: true, connectionId: null, kbIds: [], topK: 99, scoreThreshold: 9, failurePolicy: 'X' } as never)
    ).toEqual({
      enabled: true,
      connectionId: '',
      kbIds: [],
      topK: '5',
      scoreThreshold: '0.3',
      failurePolicy: 'DEGRADE'
    });
  });

  it('校验：启用时才校验连接 / 选库 / 每次最多取 / 相似度门槛 / 故障策略', () => {
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), connectionId: '' } }).kbConnectionId).toBe('请选择知识库连接');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), kbIds: [] } }).kbIds).toBe('请至少选择一个知识库');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), topK: '0' } }).kbTopK).toContain('1–10');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), topK: '11' } }).kbTopK).toContain('1–10');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), topK: '1.5' } }).kbTopK).toContain('1–10');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), topK: 'abc' } }).kbTopK).toContain('1–10');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), topK: '1' } }).kbTopK).toBeUndefined();
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), topK: '10' } }).kbTopK).toBeUndefined();
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), scoreThreshold: '-0.1' } }).kbScoreThreshold).toContain('0 到 1');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), scoreThreshold: '1.1' } }).kbScoreThreshold).toContain('0 到 1');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), scoreThreshold: '' } }).kbScoreThreshold).toContain('0 到 1');
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), scoreThreshold: '0' } }).kbScoreThreshold).toBeUndefined();
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), scoreThreshold: '1' } }).kbScoreThreshold).toBeUndefined();
    expect(validateExpertForm({ ...base(), kb: { ...enabledKb(), failurePolicy: 'OTHER' as never } }).kbFailurePolicy).toBe('请选择故障策略');
    expect(validateExpertForm({ ...base(), kb: { ...defaultKbForm(), connectionId: '', kbIds: [] } })).toEqual({});
  });

  it('组装 kbBinding：启用且选库才组装；关闭 / 未选库 / 未选连接一律 null', () => {
    expect(buildKbBinding(enabledKb())).toEqual({
      connectionId: 123,
      kbIds: ['kb-1', 'kb-2'],
      topK: 5,
      scoreThreshold: 0.3,
      failurePolicy: 'DEGRADE',
      enabled: true
    });
    expect(buildKbBinding({ ...enabledKb(), failurePolicy: 'BLOCK', topK: '8', scoreThreshold: '0.55' })).toEqual({
      connectionId: 123,
      kbIds: ['kb-1', 'kb-2'],
      topK: 8,
      scoreThreshold: 0.55,
      failurePolicy: 'BLOCK',
      enabled: true
    });
    expect(buildKbBinding({ ...enabledKb(), enabled: false })).toBeNull();
    expect(buildKbBinding({ ...enabledKb(), kbIds: [] })).toBeNull();
    expect(buildKbBinding({ ...enabledKb(), connectionId: '' })).toBeNull();
    expect(buildKbBinding(null)).toBeNull();
    expect(buildKbBinding(undefined)).toBeNull();
    expect(buildKbBinding({ ...enabledKb(), connectionId: '2135070493293998081' })?.connectionId).toBe('2135070493293998081');
    expect(buildKbBinding({ ...enabledKb(), kbIds: [' kb-1 ', 'kb-1', '', 'kb-2'] })?.kbIds).toEqual(['kb-1', 'kb-2']);
  });

  it('pruneKbBindingToVisible：裁掉不可见知识库，保留可见项并去重', () => {
    const pruned = pruneKbBindingToVisible(
      { ...enabledKb(), kbIds: ['kb-hidden', ' kb-1 ', 'kb-2', 'kb-1'] },
      ['kb-1', 'kb-2']
    );
    expect(pruned.kbIds).toEqual(['kb-1', 'kb-2']);
    expect(pruned.enabled).toBe(true);
    expect(pruned.connectionId).toBe('123');
    expect(pruneKbBindingToVisible(enabledKb(), []).kbIds).toEqual([]);
    expect(pruneKbBindingToVisible({ ...enabledKb(), enabled: false }, ['kb-1']).enabled).toBe(false);
  });

  it('buildExpertBo：kbBinding 永远在请求体里（未启用发 null，启用且选库发绑定）', () => {
    const off = buildExpertBo({ ...base(), kb: defaultKbForm() });
    expect(Object.prototype.hasOwnProperty.call(off, 'kbBinding')).toBe(true);
    expect(off.kbBinding).toBeNull();
    const on = buildExpertBo({ ...base(), kb: enabledKb() });
    expect(on.kbBinding).toEqual({
      connectionId: 123,
      kbIds: ['kb-1', 'kb-2'],
      topK: 5,
      scoreThreshold: 0.3,
      failurePolicy: 'DEGRADE',
      enabled: true
    });
  });

  it('接口契约：详情回包保留 kbBinding；新建 / 编辑请求体带 kbBinding（null 也带）', async () => {
    const binding = { connectionId: 123, kbIds: ['kb-1'], topK: 5, scoreThreshold: 0.3, failurePolicy: 'DEGRADE', enabled: true };
    requestMock.mockResolvedValueOnce(R({ id: 9, slug: 's', name: 'n', kbBinding: binding }) as never);
    expect((await getExpert(9))?.kbBinding).toEqual(binding);

    const bo = buildExpertBo({ ...base(), kb: defaultKbForm() });
    requestMock.mockResolvedValueOnce(R({ id: 10, slug: 's', name: 'n', kbBinding: null }) as never);
    await createExpert(bo);
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/subagent/experts',
      method: 'post',
      data: bo,
      custom: { silent: true }
    });
    expect(Object.prototype.hasOwnProperty.call(bo, 'kbBinding')).toBe(true);
    expect(bo.kbBinding).toBeNull();

    const boOn = buildExpertBo({ ...base(), kb: enabledKb() }, 3);
    requestMock.mockResolvedValueOnce(R({ id: 10, slug: 's', name: 'n', kbBinding: boOn.kbBinding }) as never);
    await updateExpert(10, boOn);
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/subagent/experts/10',
      method: 'put',
      data: boOn,
      custom: { silent: true }
    });
    expect(boOn.kbBinding).toEqual({ ...binding, kbIds: ['kb-1', 'kb-2'] });
  });
});

describe('知识来源 · 连接 / 知识库回包规整与文案（2026-12-23 二期之二）', () => {
  it('normalizeKbConnection：R 包装 / 裸对象都取到 id、连接名称、类型；未配置返回 null', () => {
    expect(normalizeKbConnection(R({ id: 123, displayName: '公司制度库', provider: 'WEKNORA', enabled: true }))).toEqual({
      id: '123',
      displayName: '公司制度库',
      provider: 'WEKNORA',
      enabled: true,
      allowedKbIds: null
    });
    expect(normalizeKbConnection({ id: '2135070493293998081', name: '合同库', providerType: 'WEKNORA' })).toEqual({
      id: '2135070493293998081',
      displayName: '合同库',
      provider: 'WEKNORA',
      enabled: undefined,
      allowedKbIds: null
    });
    expect(
      normalizeKbConnection({ id: 100, displayName: '公司制度库', provider: 'WEKNORA', enabled: false, allowedKbIds: ['kb-1', 'kb-1', '', ' kb-2 '] })
    ).toEqual({
      id: '100',
      displayName: '公司制度库',
      provider: 'WEKNORA',
      enabled: false,
      allowedKbIds: ['kb-1', 'kb-2']
    });
    expect(normalizeKbConnection(R(null))).toBeNull();
    expect(normalizeKbConnection({})).toBeNull();
    expect(normalizeKbConnection({ data: {} })).toBeNull();
    expect(normalizeKbConnection('bad')).toBeNull();
  });

  it('normalizeKbKnowledgeBases：数组 / items / list / data 包装都解出；坏项丢弃', () => {
    const rows = [
      { id: 'kb-1', name: '制度手册', documentCount: 48 },
      { kbId: 'kb-2', title: '合同模板', docCount: '23' },
      { name: '没有 id' },
      null
    ];
    const expected = [
      { id: 'kb-1', name: '制度手册', documentCount: 48 },
      { id: 'kb-2', name: '合同模板', documentCount: 23 }
    ];
    expect(normalizeKbKnowledgeBases(rows)).toEqual(expected);
    expect(normalizeKbKnowledgeBases(R({ items: rows }))).toEqual(expected);
    expect(normalizeKbKnowledgeBases(R({ list: rows }))).toEqual(expected);
    expect(normalizeKbKnowledgeBases(R(rows))).toEqual(expected);
    expect(normalizeKbKnowledgeBases(R(null))).toEqual([]);
    expect(normalizeKbKnowledgeBases('bad')).toEqual([]);
  });

  it('文案：类型显示名 / 连接下拉 / 故障策略概要', () => {
    expect(kbProviderLabel('WEKNORA')).toBe('WeKnora');
    expect(kbProviderLabel('RAGFLOW')).toBe('RAGFlow');
    expect(kbProviderLabel('MAXKB')).toBe('MaxKB');
    expect(kbProviderLabel('LANGCHAIN_CHATCHAT')).toBe('Langchain-Chatchat');
    expect(kbProviderLabel('QANYTHING')).toBe('QAnything');
    expect(kbProviderLabel('')).toBe('');
    expect(kbConnectionLabel({ id: '123', displayName: '公司制度库', provider: 'WEKNORA' })).toBe('公司制度库（WeKnora）');
    expect(kbConnectionLabel({ id: '123', displayName: '知识库连接', provider: '' })).toBe('知识库连接');
    expect(kbConnectionLabel(null)).toBe('');
    expect(kbBindingSummary(defaultKbForm())).toBe('未启用知识来源');
    expect(kbBindingSummary({ ...defaultKbForm(), enabled: true, kbIds: ['kb-1', 'kb-2'] })).toBe(
      '已启用 · 2 个知识库 · 知识库不可用时继续回答并说明'
    );
    expect(kbBindingSummary({ ...defaultKbForm(), enabled: true, kbIds: ['kb-1'], failurePolicy: 'BLOCK' })).toBe(
      '已启用 · 1 个知识库 · 不回答并提示稍后重试'
    );
    expect(expertKbBindingSummary(null)).toBe('');
    expect(
      expertKbBindingSummary({ connectionId: 1, kbIds: ['a'], topK: 5, scoreThreshold: 0.3, failurePolicy: 'BLOCK', enabled: true })
    ).toBe('已启用 · 1 个知识库 · 不回答并提示稍后重试');
  });
});
