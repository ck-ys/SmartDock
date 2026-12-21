import { describe, expect, it } from 'vitest';
import type { AssistantMemoryRow } from '@/api/smartdock/assistant';
import {
  AUTO_SEEN_KEY,
  AUTO_SEEN_MAX,
  autoCostHint,
  autoQuotaText,
  catalogChars,
  effectiveSource,
  filterMemories,
  memoryAutoOptionEnabled,
  memoryCardTitle,
  memoryErrorText,
  memorySourceLabel,
  memorySummary,
  memoryTitle,
  memoryTypeLabel,
  mergeAutoSeen,
  parseAutoSeen,
  parseRelatedIds,
  recentAutoTitle,
  recentAutoTitles,
  selectMemories,
  sortMemories,
  unseenRecentAuto
} from './memoryView';

function row(
  partial: Partial<AssistantMemoryRow> & { id: number | string; content: string }
): AssistantMemoryRow {
  return { status: 'ACTIVE', memoryType: 'user', source: 'AI', ...partial };
}

const rows: AssistantMemoryRow[] = [
  row({
    id: 1,
    content: '催办默认明天 9 点提醒',
    title: '催办默认时间',
    summary: '创建催办时自动带上',
    why: '用户说以后都这样',
    appliesWhen: '创建催办时',
    memoryType: 'team',
    source: 'AUTO',
    updateTime: '2026-12-17T10:00:00',
    createTime: '2026-12-15T09:00:00',
    lastUsedAt: '2026-12-19T08:00:00'
  }),
  row({
    id: 2,
    content: '周会材料默认放项目目录',
    title: '周会材料目录',
    summary: '周会材料默认放项目目录',
    why: '用户纠正过存放位置',
    appliesWhen: '整理周会材料时',
    memoryType: 'project',
    source: 'AI',
    updateTime: '2026-12-18T10:00:00',
    createTime: '2026-12-16T09:00:00',
    lastUsedAt: null
  }),
  row({
    id: 3,
    content: '对外邮件不要感叹号',
    title: '对外邮件风格',
    summary: '对外邮件先写结论',
    why: '写作参考',
    appliesWhen: '起草对外邮件时',
    memoryType: 'reference',
    source: 'MANUAL',
    updateTime: '2026-12-14T10:00:00',
    createTime: '2026-12-14T09:00:00',
    lastUsedAt: '2026-12-16T08:00:00'
  })
];

const ids = (list: AssistantMemoryRow[]) => list.map((m) => String(m.id));

describe('memoryView 筛选：关键词命中标题 / 摘要 / 正文 / 理由', () => {
  it('命中标题', () => {
    expect(ids(filterMemories(rows, { keyword: '周会材料目录' }))).toEqual(['2']);
  });

  it('命中摘要', () => {
    expect(ids(filterMemories(rows, { keyword: '自动带上' }))).toEqual(['1']);
  });

  it('命中正文', () => {
    expect(ids(filterMemories(rows, { keyword: '明天 9 点' }))).toEqual(['1']);
  });

  it('命中理由（why）', () => {
    expect(ids(filterMemories(rows, { keyword: '以后都这样' }))).toEqual(['1']);
  });

  it('空关键词与大小写不敏感', () => {
    expect(ids(filterMemories(rows, { keyword: '   ' }))).toEqual(['1', '2', '3']);
    const withLatin = [row({ id: 9, content: 'API 默认返回 JSON', title: 'Api 约定' })];
    expect(ids(filterMemories(withLatin, { keyword: 'api' }))).toEqual(['9']);
  });
});

describe('memoryView 筛选：来源与类型', () => {
  it('来源：AI / AUTO / 手动（MANUAL 与老数据都归手动）', () => {
    expect(ids(filterMemories(rows, { source: 'AI' }))).toEqual(['2']);
    expect(ids(filterMemories(rows, { source: 'AUTO' }))).toEqual(['1']);
    const legacy = [...rows, row({ id: 4, content: '老数据没有来源', title: '老数据', source: undefined })];
    expect(ids(filterMemories(legacy, { source: 'MANUAL' }))).toEqual(['3', '4']);
    expect(ids(filterMemories(rows, { source: 'ALL' }))).toEqual(['1', '2', '3']);
  });

  it('类型：user / project / team / reference，空类型按 reference', () => {
    expect(ids(filterMemories(rows, { memoryType: 'project' }))).toEqual(['2']);
    expect(ids(filterMemories(rows, { memoryType: 'team' }))).toEqual(['1']);
    expect(ids(filterMemories(rows, { memoryType: 'reference' }))).toEqual(['3']);
    const noType = [row({ id: 5, content: '没有类型', title: '无类型', memoryType: undefined })];
    expect(ids(filterMemories(noType, { memoryType: 'reference' }))).toEqual(['5']);
    expect(ids(filterMemories(noType, { memoryType: 'user' }))).toEqual([]);
  });

  it('来源 + 类型 + 关键词组合', () => {
    expect(ids(filterMemories(rows, { source: 'AI', memoryType: 'project', keyword: '周会' }))).toEqual(['2']);
    expect(ids(filterMemories(rows, { source: 'AI', memoryType: 'team' }))).toEqual([]);
  });
});

describe('memoryView 排序：最近更新 / 最早记录 / 最近使用', () => {
  it('最近更新：按 updateTime（缺失回落 createTime）倒序', () => {
    expect(ids(sortMemories(rows, 'recent'))).toEqual(['2', '1', '3']);
    const withMissing = [
      ...rows,
      row({ id: 4, content: '没有时间', title: '无时间' })
    ];
    expect(ids(sortMemories(withMissing, 'recent'))).toEqual(['2', '1', '3', '4']);
  });

  it('最早记录：按 createTime 正序', () => {
    expect(ids(sortMemories(rows, 'earliest'))).toEqual(['3', '1', '2']);
  });

  it('最近使用：lastUsedAt 倒序，没用过的排最后', () => {
    expect(ids(sortMemories(rows, 'used'))).toEqual(['1', '3', '2']);
  });

  it('selectMemories = 筛选后排序', () => {
    expect(ids(selectMemories(rows, { keyword: '默认', sort: 'earliest' }))).toEqual(['1', '2']);
    expect(ids(selectMemories(rows, { source: 'AI', sort: 'used' }))).toEqual(['2']);
  });
});

describe('memoryView 文案与老数据兜底', () => {
  it('来源文案：AI 模型记下 / AUTO 自动记下 / MANUAL 手动编辑 / 其它 手动添加', () => {
    expect(memorySourceLabel('AI')).toBe('模型记下');
    expect(memorySourceLabel('AUTO')).toBe('自动记下');
    expect(memorySourceLabel('MANUAL')).toBe('手动编辑');
    expect(memorySourceLabel('USER')).toBe('手动添加');
    expect(memorySourceLabel(undefined)).toBe('手动添加');
  });

  it('类型文案：user 偏好 / project 项目 / team 协作 / reference 参考，缺省参考', () => {
    expect(memoryTypeLabel('user')).toBe('偏好');
    expect(memoryTypeLabel('project')).toBe('项目');
    expect(memoryTypeLabel('team')).toBe('协作');
    expect(memoryTypeLabel('reference')).toBe('参考');
    expect(memoryTypeLabel(undefined)).toBe('参考');
    expect(memoryTypeLabel('unknown')).toBe('参考');
  });

  it('标题：有 title 用 title；没有 title 用正文前 20 个字兜底', () => {
    expect(memoryTitle(row({ id: 1, content: '正文', title: '  标题  ' }))).toBe('标题');
    const long = '一二三四五六七八九十一二三四五六七八九十甲乙丙丁';
    expect(memoryTitle(row({ id: 2, content: long }))).toBe('一二三四五六七八九十一二三四五六七八九十');
    expect(memoryTitle(row({ id: 3, content: '  短正文  ', title: '   ' }))).toBe('短正文');
    expect(memoryTitle(row({ id: 4, content: '' }))).toBe('');
  });

  it('摘要：有 summary 用 summary；没有摘要、标题行没放过正文时才显示正文', () => {
    expect(memorySummary(row({ id: 1, content: '正文', summary: ' 摘要 ' }))).toBe('摘要');
    // 标题是另起的短句、没有摘要：标题 + 正文两行
    expect(memorySummary(row({ id: 2, content: '对外邮件不要感叹号', title: '对外邮件风格', summary: null }))).toBe('对外邮件不要感叹号');
    expect(memorySummary(row({ id: 3, content: '对外邮件不要感叹号', title: '对外邮件风格', summary: '   ' }))).toBe('对外邮件不要感叹号');
  });
});

describe('memoryView 老数据卡片不把同一句话放两遍（标题是从正文开头截出来的时候只放一行）', () => {
  const long = '【记忆验收】代码评审先看测试再看实现，评审意见按严重程度排序';

  it('标题 = 正文前 20 字（迁移回填）且没有摘要：标题行放整条正文，摘要行为空', () => {
    const legacy = row({ id: 1, content: long, title: long.slice(0, 20), summary: null });
    expect(memoryCardTitle(legacy)).toBe(long);
    expect(memorySummary(legacy)).toBe('');
  });

  it('正文不到 20 个字（标题 = 整条正文）：只放一行，不会原样重复两遍', () => {
    const short = '【记忆验收】以后叫我老陈，不用叫陈工';
    const legacy = row({ id: 2, content: short, title: short });
    expect(memoryCardTitle(legacy)).toBe(short);
    expect(memorySummary(legacy)).toBe('');
  });

  it('标题和摘要都没有：同样只放一行正文', () => {
    const bare = row({ id: 3, content: long, title: null, summary: undefined });
    expect(memoryCardTitle(bare)).toBe(long);
    expect(memorySummary(bare)).toBe('');
  });

  it('标题是从正文截的、但有摘要：照常两行（标题 + 摘要）', () => {
    const withSummary = row({ id: 4, content: long, title: long.slice(0, 20), summary: '评审先看测试' });
    expect(memoryCardTitle(withSummary)).toBe(long.slice(0, 20));
    expect(memorySummary(withSummary)).toBe('评审先看测试');
  });

  it('有独立标题、没有摘要：标题 + 正文两行', () => {
    const titled = row({ id: 5, content: long, title: '代码评审顺序', summary: null });
    expect(memoryCardTitle(titled)).toBe('代码评审顺序');
    expect(memorySummary(titled)).toBe(long);
  });

  it('短标签（关联下拉、详情里的关联链接）仍按 20 个字兜底，不放整条正文', () => {
    expect(memoryTitle(row({ id: 6, content: long, title: long.slice(0, 20) }))).toBe(long.slice(0, 20));
  });
});

describe('memoryView relatedIds 文本解析（坏 JSON → 空）', () => {
  it('正常 JSON 数组文本 → 编号字符串数组', () => {
    expect(parseRelatedIds('["7202","7203"]')).toEqual(['7202', '7203']);
    expect(parseRelatedIds('[7202, "7203"]')).toEqual(['7202', '7203']);
  });

  it('坏 JSON / 非数组 / 空值 → 空数组', () => {
    expect(parseRelatedIds('not json')).toEqual([]);
    expect(parseRelatedIds('{"a":1}')).toEqual([]);
    expect(parseRelatedIds('123')).toEqual([]);
    expect(parseRelatedIds('')).toEqual([]);
    expect(parseRelatedIds(null)).toEqual([]);
    expect(parseRelatedIds(undefined)).toEqual([]);
  });

  it('数组里的杂质项被丢弃', () => {
    expect(parseRelatedIds('["7202", null, " ", {}, " 7203 "]')).toEqual(['7202', '7203']);
  });

  it('19 位雪花编号按字符串保留，不被 JSON.parse 转成浮点数丢精度', () => {
    expect(parseRelatedIds('[7202612200000000001,7202612200000000002]')).toEqual([
      '7202612200000000001',
      '7202612200000000002'
    ]);
    expect(parseRelatedIds('["7202612200000000001"]')).toEqual(['7202612200000000001']);
  });

  it('方括号没闭合 / 缺括号 → 当空，不抛异常', () => {
    expect(parseRelatedIds('[7202, 7203')).toEqual([]);
    expect(parseRelatedIds('7202, 7203')).toEqual([]);
  });
});

describe('memoryView 清单字数估算（与后端 catalogLine 同口径：无摘要不带分隔符、3000 字封顶）', () => {
  it('单条有摘要：#编号 标题｜摘要 + 1', () => {
    expect(catalogChars([row({ id: 1, content: '正文', title: '标题', summary: '摘要' })])).toBe(
      '#1 标题｜摘要'.length + 1
    );
  });

  it('摘要为空只算 #编号 标题 + 1（不拿正文冒充摘要）；标题空按正文前 20 字兜底', () => {
    expect(catalogChars([row({ id: 7, content: '正文', title: '标题', summary: null })])).toBe(
      '#7 标题'.length + 1
    );
    const content = '一二三四五六七八九十一二三四五六七八九十甲乙丙丁';
    const line = `#8 ${content.slice(0, 20)}`;
    expect(catalogChars([row({ id: 8, content, title: '  ', summary: '' })])).toBe(line.length + 1);
  });

  it('标题与正文都为空的行不计入；多条逐条累加', () => {
    expect(catalogChars([row({ id: 9, content: '', title: '' })])).toBe(0);
    const list = [
      row({ id: 10, content: '正文一', title: '标题一', summary: '摘要一' }),
      row({ id: 11, content: '正文二很长', summary: null })
    ];
    const expected = '#10 标题一｜摘要一'.length + 1 + '#11 正文二很长'.length + 1;
    expect(catalogChars(list)).toBe(expected);
    expect(catalogChars([])).toBe(0);
  });

  it('累计超过 3000 字时整行不再收（跨线的行跳过并停止）', () => {
    const title = 'x'.repeat(40);
    const summary = 'y'.repeat(40);
    // 用等宽编号（5 位）保证每行长度一致，才能精确算出装得下几条
    const lineChars = `#${10000} ${title}｜${summary}`.length + 1;
    const fit = Math.floor(3000 / lineChars);
    const rows = Array.from({ length: fit + 3 }, (_, i) =>
      row({ id: 10000 + i, content: '正文', title, summary })
    );
    expect(catalogChars(rows)).toBe(fit * lineChars);
  });
});

describe('读取 / 保存失败的提示语：后端给的中文说明原样显示，网络层英文原文换成固定人话', () => {
  const fallback = '记忆信息读取失败，请稍后再试';

  it('Network Error / timeout 这类英文原文不直接给用户看', () => {
    expect(memoryErrorText(new Error('Network Error'), fallback)).toBe(fallback);
    expect(memoryErrorText(new Error('timeout of 10000ms exceeded'), fallback)).toBe(fallback);
  });

  it('后端给的中文说明（没权限、开关没开等）原样显示', () => {
    expect(memoryErrorText(new Error('没有访问权限，请联系管理员授权'), fallback)).toBe('没有访问权限，请联系管理员授权');
    expect(memoryErrorText(new Error('  长期记忆未开启  '), fallback)).toBe('长期记忆未开启');
  });

  it('没有错误对象、或错误里没有文字时用兜底句', () => {
    expect(memoryErrorText(undefined, fallback)).toBe(fallback);
    expect(memoryErrorText({}, fallback)).toBe(fallback);
    expect(memoryErrorText(new Error(''), fallback)).toBe(fallback);
  });
});

function recentItem(
  partial: Partial<import('@/api/smartdock/assistant').AssistantMemoryRecentAuto> & {
    memoryId: number | string;
  }
) {
  return { createTime: '2026-12-20T10:40:00', ...partial };
}

describe('memoryView P1：「只看自动记下」有效来源筛选', () => {
  it('打开时固定 AUTO，忽略当前来源；关掉回到打开前的来源筛选', () => {
    expect(effectiveSource(true, 'AI')).toBe('AUTO');
    expect(effectiveSource(true, 'MANUAL')).toBe('AUTO');
    expect(effectiveSource(true, 'ALL')).toBe('AUTO');
    expect(effectiveSource(true, undefined)).toBe('AUTO');
    expect(effectiveSource(false, 'AI')).toBe('AI');
    expect(effectiveSource(false, 'ALL')).toBe('ALL');
    expect(effectiveSource(false, undefined)).toBe('ALL');
    expect(effectiveSource(false, '')).toBe('ALL');
  });
});

describe('memoryView P1：本地已看过编号的解析与合并', () => {
  it('存储键与上限固定', () => {
    expect(AUTO_SEEN_KEY).toBe('sd.memory.auto.seen');
    expect(AUTO_SEEN_MAX).toBe(100);
  });

  it('parseAutoSeen：正常 JSON 数组文本 → 字符串数组；数字转字符串、去空白、去空项', () => {
    expect(parseAutoSeen('["101","102"]')).toEqual(['101', '102']);
    expect(parseAutoSeen('[101, " 102 "]')).toEqual(['101', '102']);
    expect(parseAutoSeen('["", null, "103"]')).toEqual(['103']);
  });

  it('parseAutoSeen：坏 JSON / 非数组 / 空值 → 空数组，不抛异常', () => {
    expect(parseAutoSeen('not json')).toEqual([]);
    expect(parseAutoSeen('{"a":1}')).toEqual([]);
    expect(parseAutoSeen('123')).toEqual([]);
    expect(parseAutoSeen('')).toEqual([]);
    expect(parseAutoSeen(null)).toEqual([]);
    expect(parseAutoSeen(undefined)).toEqual([]);
  });

  it('mergeAutoSeen：去重合并，保留最近 max 条（新的在末尾，超出丢最旧）', () => {
    expect(mergeAutoSeen(['101', '102'], ['102', '103'])).toEqual(['101', '102', '103']);
    expect(mergeAutoSeen(['101', '102'], ['103', '104'], 3)).toEqual(['102', '103', '104']);
    expect(mergeAutoSeen(null, ['101'])).toEqual(['101']);
    expect(mergeAutoSeen(['101'], null)).toEqual(['101']);
    expect(mergeAutoSeen(['101'], ['102'], 0)).toEqual([]);
  });

  it('mergeAutoSeen：默认上限 100 条，超过时丢最旧的', () => {
    const seen = Array.from({ length: 100 }, (_, i) => String(i));
    const merged = mergeAutoSeen(seen, ['new']);
    expect(merged).toHaveLength(100);
    expect(merged[0]).toBe('1');
    expect(merged[merged.length - 1]).toBe('new');
  });
});

describe('memoryView P1：「刚刚自动记下」条目的筛选与标题', () => {
  const items = [
    recentItem({ memoryId: '101', actionId: '901', title: '周会材料目录' }),
    recentItem({ memoryId: '102', actionId: '902', title: '周报结构' }),
    recentItem({ memoryId: '103', actionId: '903', title: '' }),
    recentItem({ memoryId: '104', title: '没有账本编号' }),
    recentItem({ memoryId: '105', actionId: '   ', title: '空白动作编号' }),
    recentItem({ memoryId: '', actionId: '906', title: '没有记忆编号' })
  ];

  it('recentAuto 为 null / undefined / 空数组 → 空数组（不显示条）', () => {
    expect(unseenRecentAuto(null, [])).toEqual([]);
    expect(unseenRecentAuto(undefined, [])).toEqual([]);
    expect(unseenRecentAuto([], [])).toEqual([]);
  });

  it('没有 actionId 的项跳过不显示也不计数；已看过的 memoryId 滤掉', () => {
    const all = unseenRecentAuto(items, []);
    expect(all.map((it) => String(it.memoryId))).toEqual(['101', '102', '103']);
    const afterSeen = unseenRecentAuto(items, ['101', '103']);
    expect(afterSeen.map((it) => String(it.memoryId))).toEqual(['102']);
    expect(unseenRecentAuto(items, ['101', '102', '103'])).toEqual([]);
  });

  it('recentAutoTitle：有标题用标题（超过 20 字截断加省略号），没有标题用 #编号', () => {
    expect(recentAutoTitle(recentItem({ memoryId: '101', actionId: '901', title: '  周会材料目录  ' }))).toBe(
      '周会材料目录'
    );
    const long = '一二三四五六七八九十一二三四五六七八九十甲乙丙';
    expect(recentAutoTitle(recentItem({ memoryId: '101', actionId: '901', title: long }))).toBe(
      long.slice(0, 20) + '…'
    );
    expect(recentAutoTitle(recentItem({ memoryId: '103', actionId: '903', title: '' }))).toBe('#103');
    expect(recentAutoTitle(recentItem({ memoryId: '103', actionId: '903', title: null }))).toBe('#103');
  });

  it('recentAutoTitles：最多列前 3 条，更多加「等」；空列表返回空串', () => {
    const three = items.slice(0, 3);
    expect(recentAutoTitles(three)).toBe('周会材料目录、周报结构、#103');
    const four = [
      recentItem({ memoryId: '1', actionId: 'a1', title: '甲' }),
      recentItem({ memoryId: '2', actionId: 'a2', title: '乙' }),
      recentItem({ memoryId: '3', actionId: 'a3', title: '丙' }),
      recentItem({ memoryId: '4', actionId: 'a4', title: '丁' })
    ];
    expect(recentAutoTitles(four)).toBe('甲、乙、丙 等');
    expect(recentAutoTitles(four, 2)).toBe('甲、乙 等');
    expect(recentAutoTitles([])).toBe('');
    expect(recentAutoTitles(null)).toBe('');
  });
});

describe('memoryView P1：今日自动调用文案与成本提示', () => {
  it('autoQuotaText：两个都是数字才显示；null / undefined / 非数字返回空串', () => {
    expect(autoQuotaText(6, 60)).toBe('今日自动调用 6/60');
    expect(autoQuotaText(0, 60)).toBe('今日自动调用 0/60');
    expect(autoQuotaText(0, 0)).toBe('今日自动调用 0/0');
    expect(autoQuotaText(null, 60)).toBe('');
    expect(autoQuotaText(6, null)).toBe('');
    expect(autoQuotaText(undefined, 60)).toBe('');
    expect(autoQuotaText(6, undefined)).toBe('');
    expect(autoQuotaText(null, null)).toBe('');
    expect(autoQuotaText('6' as unknown as number, 60)).toBe('');
    expect(autoQuotaText(Number.NaN, 60)).toBe('');
  });

  it('autoCostHint：true 解释自动记下；false 写管理员未开启；null / undefined 不显示', () => {
    const on = autoCostHint(true);
    expect(on).toContain('回合结束后会自动记下');
    expect(on).toContain('通常调用 1 次模型，解析失败会再试 1 次');
    expect(autoCostHint(false)).toBe('管理员未开启自动记下');
    expect(autoCostHint(null)).toBe('');
    expect(autoCostHint(undefined)).toBe('');
  });

  it('memoryAutoOptionEnabled：只有 auto 是 "0" 才关，缺键 / 其它值 / 空对象默认开', () => {
    expect(memoryAutoOptionEnabled(undefined)).toBe(true);
    expect(memoryAutoOptionEnabled(null)).toBe(true);
    expect(memoryAutoOptionEnabled({})).toBe(true);
    expect(memoryAutoOptionEnabled({ auto: '1' })).toBe(true);
    expect(memoryAutoOptionEnabled({ auto: '0' })).toBe(false);
    expect(memoryAutoOptionEnabled({ auto: 'yes' })).toBe(true);
    expect(memoryAutoOptionEnabled({ recall: '0' })).toBe(true);
  });
});
