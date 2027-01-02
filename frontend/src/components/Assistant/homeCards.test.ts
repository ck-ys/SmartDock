import { describe, expect, it } from 'vitest';
import { buildCardPool, cardBatch, nextCardOffset, hasNextCardBatch, sortAvailableFirst } from './homeCards';
import { homeCardView } from '@/views/smartdock/agent/homeCardCopy';

describe('homeCards 换一批轮换（Q1-3）', () => {
  const rows = Array.from({ length: 10 }, (_, i) => ({ id: `s${i + 1}` }));

  it('合并池子：最近用过的排前，目录补足且按 id 去重保序', () => {
    const pool = buildCardPool(
      [{ id: 's3' }, { id: 's1' }],
      [{ id: 's1' }, { id: 's2' }, { id: 's3' }, { id: 's4' }]
    );
    expect(pool.map((r) => r.id)).toEqual(['s3', 's1', 's2', 's4']);
  });

  it('每批 4 张；顺延到末尾绕回开头，保持满 4 张不重样', () => {
    expect(cardBatch(rows, 0).map((r) => r.id)).toEqual(['s1', 's2', 's3', 's4']);
    expect(cardBatch(rows, 4).map((r) => r.id)).toEqual(['s5', 's6', 's7', 's8']);
    expect(cardBatch(rows, 8).map((r) => r.id)).toEqual(['s9', 's10', 's1', 's2']);
  });

  it('下一次起点 +4 取模；池子不超过一批就没有下一批可换', () => {
    expect(nextCardOffset(10, 0)).toBe(4);
    expect(nextCardOffset(10, 8)).toBe(2);
    expect(nextCardOffset(0, 0)).toBe(0);
    expect(hasNextCardBatch(10)).toBe(true);
    expect(hasNextCardBatch(4)).toBe(false);
    expect(hasNextCardBatch(3)).toBe(false);
  });

  it('池子不足一批时按实际张数给出，不重复补位', () => {
    expect(cardBatch(rows.slice(0, 3), 0)).toHaveLength(3);
    expect(cardBatch([], 0)).toEqual([]);
  });
});

describe('Q5-1 推荐区同组可用技能靠前（sortAvailableFirst）', () => {
  const row = (id: string, available?: boolean) => ({ id, ...(available === undefined ? {} : { available }) });

  it('同一组里可用的排前、暂不可用的移到末尾，各自保持原顺序，不丢卡不重卡', () => {
    const mixed = [row('u1', false), row('a1', true), row('u2', false), row('a2', true), row('a3', true)];
    const sorted = sortAvailableFirst(mixed);
    expect(sorted.map((r) => r.id)).toEqual(['a1', 'a2', 'a3', 'u1', 'u2']);
    expect(sorted).toHaveLength(mixed.length);
    expect(new Set(sorted.map((r) => r.id)).size).toBe(mixed.length);
  });

  it('全可用 / 全不可用 / 空组都原样返回，不改变数量与相对顺序', () => {
    const allOk = [row('a1', true), row('a2', true), row('a3', true)];
    expect(sortAvailableFirst(allOk).map((r) => r.id)).toEqual(['a1', 'a2', 'a3']);
    const allBad = [row('u1', false), row('u2', false)];
    expect(sortAvailableFirst(allBad).map((r) => r.id)).toEqual(['u1', 'u2']);
    expect(sortAvailableFirst([])).toEqual([]);
  });

  it('缺 available 字段按可用处理，不把旧数据排到后面', () => {
    const legacy = [row('legacy'), row('bad', false), row('ok', true)];
    expect(sortAvailableFirst(legacy).map((r) => r.id)).toEqual(['legacy', 'ok', 'bad']);
  });

  it('换一批跨到末尾再绕回开头时，每一组（每批 4 张）仍可用在前', () => {
    const pool = [row('a1', true), row('a2', true), row('u1', false), row('a3', true), row('u2', false), row('u3', false)];
    const batch0 = sortAvailableFirst(cardBatch(pool, 0));
    expect(batch0.map((r) => r.id)).toEqual(['a1', 'a2', 'a3', 'u1']);
    // 原始第二批从末尾绕回开头（暂不可用在前），重排后组内仍可用在前
    expect(cardBatch(pool, 4).map((r) => r.id)).toEqual(['u2', 'u3', 'a1', 'a2']);
    const batch4 = sortAvailableFirst(cardBatch(pool, 4));
    expect(batch4.map((r) => r.id)).toEqual(['a1', 'a2', 'u2', 'u3']);
    expect(batch4.slice(0, 2).every((r) => r.available === true)).toBe(true);
  });
});

describe('首页卡片文案硬口径（Q1-4）：默认主题不再露出 用户说 / Use this skill / 英文原文', () => {
  const samples = [
    { id: 'create-mission', name: '创建任务', desc: '用户说「帮我建任务/建个任务/新建任务」时，帮我创建任务并拆清责任人' },
    { id: 'xlsx', name: '表格（Excel）', desc: 'Use this skill any time a spreadsheet file is the main input.' },
    { id: 'unknown-en', name: '临时技能', desc: 'Use this skill any time a spreadsheet file is the main input.' },
    { id: 'unknown-plain', name: '另一个技能', desc: 'Convert spreadsheet files into a clean table.' }
  ];

  it('四张卡展示文案不含 用户说 / Use this skill，也没有整段英文原文', () => {
    for (const s of samples) {
      const v = homeCardView(s);
      const text = `${v.title} ${v.desc}`;
      expect(text).not.toContain('用户说');
      expect(text.toLowerCase()).not.toContain('use this skill');
      expect(v.desc).toMatch(/[\u4e00-\u9fff]/);
      expect(v.desc).not.toMatch(/[A-Za-z]{4,}\s+[A-Za-z]{4,}/);
    }
  });

  it('有后端 summary 时优先展示 summary；没有时按中文兜底（不露英文 / 触发词前缀）', () => {
    expect(homeCardView(samples[0])).toEqual({ icon: 'square-check', title: '创建任务', desc: '帮我创建任务并拆清责任人' });
    expect(homeCardView(samples[1])).toEqual({ icon: 'grid', title: '表格（Excel）', desc: '让助手按这个技能帮你做' });
    expect(
      homeCardView({ ...samples[1], summary: '读写表格（.xlsx、.csv），公式重算、图表与数据整理' })
    ).toEqual({ icon: 'grid', title: '表格（Excel）', desc: '读写表格（.xlsx、.csv），公式重算、图表与数据整理' });
    expect(homeCardView(samples[2]).desc).toBe('让助手按这个技能帮你做');
    expect(homeCardView(samples[3]).desc).toBe('让助手按这个技能帮你做');
  });
});
