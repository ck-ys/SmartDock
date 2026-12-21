import { describe, expect, it } from 'vitest';
import {
  DEFAULT_SUBAGENT_COLOR,
  SUBAGENT_COLOR_OPTIONS,
  buildSubagentDefBo,
  buildWebsearchUsageView,
  canEditBehavior,
  emptySubagentForm,
  filterSubagentDefs,
  modelOptionLabel,
  normalizeSubagentBehavior,
  normalizeSubagentDefs,
  normalizeSubagentOptions,
  resolveToolOptions,
  safeSubagentColor,
  subagentDefToForm,
  subagentInitial,
  thinkTierLabel,
  toggleToolSelection,
  toolSummaryLabel,
  validateSubagentDefForm
} from './subagentSettings';

const DEF_BASE = {
  id: 101,
  slug: 'doc-reader',
  name: '读文档',
  color: '#2f5fd0',
  modelConfigId: 9,
  modelName: 'deepseek/v4.1-flash',
  thinkTier: 'balanced',
  description: '读上传的文档，提炼字段与口径',
  toolsMode: 'custom',
  allowedTools: ['read_file', 'grep_files', 'glob_files'],
  systemPrompt: '你是文档提取助手',
  injectConventions: false,
  enabled: true,
  builtin: false,
  sort: 1,
  canEdit: true
};

describe('子智能体设置纯函数：选项与展示', () => {
  it('颜色 5 选（蓝/绿/橙/紫/青），默认蓝；非法色值回落默认色', () => {
    expect(SUBAGENT_COLOR_OPTIONS.map((c) => c.label)).toEqual(['蓝', '绿', '橙', '紫', '青']);
    expect(SUBAGENT_COLOR_OPTIONS).toHaveLength(5);
    expect(safeSubagentColor('#1f8a5b')).toBe('#1f8a5b');
    expect(safeSubagentColor('bad-color')).toBe('#2f5fd0');
    expect(safeSubagentColor(null)).toBe('#2f5fd0');
  });

  it('safeSubagentColor 接受 3/4/6/8 位十六进制，拒绝 5/7 位、缺 # 与非法字符', () => {
    for (const valid of ['#abc', '#ABCD', '#1f8a5b', '#11223344', '  #2f5fd0  ']) {
      expect(safeSubagentColor(valid)).toBe(valid.trim());
    }
    for (const invalid of ['#12345', '#1234567', '#123456789', '123456', '#gggggg', '#12345z', '#12', '#', '']) {
      expect(safeSubagentColor(invalid)).toBe(DEFAULT_SUBAGENT_COLOR);
    }
  });

  it('推理档文案：继承默认 / 快速 / 平衡 / 深入', () => {
    expect(thinkTierLabel(null)).toBe('继承默认');
    expect(thinkTierLabel('')).toBe('继承默认');
    expect(thinkTierLabel('fast')).toBe('快速');
    expect(thinkTierLabel('balanced')).toBe('平衡');
    expect(thinkTierLabel('deep')).toBe('深入');
  });

  it('首字头像取名称首字；工具数标签按全部/自定义数量显示', () => {
    expect(subagentInitial('读文档')).toBe('读');
    expect(subagentInitial('  explore')).toBe('E');
    expect(subagentInitial('')).toBe('?');
    expect(toolSummaryLabel({ toolsMode: 'all', allowedTools: [] })).toBe('全部工具');
    expect(toolSummaryLabel({ toolsMode: 'custom', allowedTools: ['read_file', 'grep_files'] })).toBe('2 个工具');
  });

  it('模型下拉标签：继承默认 / 选项 label / 回退 modelName', () => {
    const models = [{ configId: 9, modelName: 'deepseek/v4.1-flash', provider: 'deepseek', label: 'DeepSeek V4.1' }];
    expect(modelOptionLabel(null, null, models)).toBe('继承默认');
    expect(modelOptionLabel('9', null, models)).toBe('DeepSeek V4.1');
    expect(modelOptionLabel('99', 'fallback-model', models)).toBe('fallback-model');
    expect(modelOptionLabel('99', null, models)).toBe('模型 99');
  });
});

describe('子智能体设置纯函数：归一化与过滤', () => {
  it('定义清单归一：兼容 {data:{custom,builtin}} 与直接对象，字段类型稳定', () => {
    const raw = {
      data: {
        custom: [DEF_BASE, { ...DEF_BASE, id: 102, thinkTier: 'weird', systemPrompt: undefined, toolsMode: 'x' }],
        builtin: [
          {
            ...DEF_BASE,
            id: 201,
            slug: 'general-purpose',
            name: '通用执行',
            builtin: true,
            toolsMode: 'all',
            allowedTools: [],
            canEdit: true
          }
        ]
      }
    };
    const list = normalizeSubagentDefs(raw);
    expect(list.custom).toHaveLength(2);
    expect(list.builtin).toHaveLength(1);
    expect(list.custom[0].modelConfigId).toBe('9');
    expect(list.custom[0].allowedTools).toEqual(['read_file', 'grep_files', 'glob_files']);
    expect(list.custom[1].thinkTier).toBeNull();
    expect(list.custom[1].toolsMode).toBe('all');
    expect(list.custom[1].systemPrompt).toBeNull();
    expect(list.builtin[0].builtin).toBe(true);
    expect(list.builtin[0].enabled).toBe(true);
    expect(normalizeSubagentDefs(null)).toEqual({ custom: [], builtin: [] });
  });

  it('选项归一 + 工具默认安全带清单；默认清单不含 execute/doc_toolbox', () => {
    const options = normalizeSubagentOptions({
      data: {
        models: [{ configId: 9, modelName: 'm1', provider: 'p', label: 'L1' }],
        tools: [{ name: 'read_file', label: '读文件', group: 'read' }]
      }
    });
    expect(options.models[0].configId).toBe('9');
    expect(options.tools).toHaveLength(1);
    expect(resolveToolOptions(options.tools).map((t) => t.name)).toEqual(['read_file']);
    const fallback = resolveToolOptions([]);
    expect(fallback.map((t) => t.name)).toEqual([
      'read_file',
      'grep_files',
      'glob_files',
      'list_files',
      'read_attachment',
      'write_file',
      'edit_file',
      'web_search'
    ]);
    expect(fallback.some((t) => /execute|doc_toolbox/.test(t.name))).toBe(false);
    expect(resolveToolOptions(undefined)).toHaveLength(8);
  });

  it('过滤按名称/标识/说明，多词全部命中；空查询原样返回', () => {
    const a = normalizeSubagentDefs({ custom: [DEF_BASE], builtin: [] }).custom;
    const b = normalizeSubagentDefs({
      custom: [{ ...DEF_BASE, id: 102, slug: 'weekly', name: '周报写手', description: '按模板写周报' }],
      builtin: []
    }).custom;
    const custom = [...a, ...b];
    expect(filterSubagentDefs(custom, [], '   ').custom).toHaveLength(2);
    expect(filterSubagentDefs(custom, [], '周报').custom.map((d) => d.slug)).toEqual(['weekly']);
    expect(filterSubagentDefs(custom, [], '文档 口径').custom.map((d) => d.slug)).toEqual(['doc-reader']);
    expect(filterSubagentDefs(custom, [], 'DOC-READER').custom.map((d) => d.slug)).toEqual(['doc-reader']);
  });
});

describe('子智能体设置纯函数：表单校验与提交', () => {
  it('新建表单默认值；从定义回填表单（null 模型/档转空串）', () => {
    expect(emptySubagentForm()).toMatchObject({
      name: '',
      color: '#2f5fd0',
      modelConfigId: '',
      thinkTier: '',
      toolsMode: 'all',
      allowedTools: [],
      systemPrompt: '',
      injectConventions: false,
      enabled: true
    });
    const def = normalizeSubagentDefs({ custom: [DEF_BASE], builtin: [] }).custom[0];
    const form = subagentDefToForm(def);
    expect(form.modelConfigId).toBe('9');
    expect(form.thinkTier).toBe('balanced');
    expect(form.allowedTools).toEqual(['read_file', 'grep_files', 'glob_files']);
  });

  it('校验：名称必填且 1-40 字；系统提示词 ≤8000 字；描述 ≤1024 字', () => {
    const empty = emptySubagentForm();
    expect(validateSubagentDefForm(empty, null)).toBe('请填写名称');
    expect(validateSubagentDefForm({ ...empty, name: 'a'.repeat(41) }, null)).toBe('名称最多 40 个字');
    expect(validateSubagentDefForm({ ...empty, name: '读文档', systemPrompt: 'x'.repeat(8001) }, null)).toBe('系统提示词最多 8000 个字');
    expect(validateSubagentDefForm({ ...empty, name: '读文档', description: 'd'.repeat(1025) }, null)).toBe('描述最多 1024 个字');
    expect(validateSubagentDefForm({ ...empty, name: '读文档' }, null)).toBeNull();
  });

  it('提交体：新建不带 slug；编辑带 slug；内置只保留模型/档/启用，其余用原定义值', () => {
    const def = normalizeSubagentDefs({ custom: [DEF_BASE], builtin: [] }).custom[0];
    const form = subagentDefToForm(def);
    const createBo = buildSubagentDefBo({ ...form, name: '  新助手  ' }, null);
    expect('slug' in createBo).toBe(false);
    expect(createBo.name).toBe('新助手');
    expect(createBo.modelConfigId).toBe('9');
    expect(createBo.thinkTier).toBe('balanced');

    const updateBo = buildSubagentDefBo({ ...form, name: '读文档2', modelConfigId: '', thinkTier: '' }, def);
    expect(updateBo.slug).toBe('doc-reader');
    expect(updateBo.name).toBe('读文档2');
    expect(updateBo.modelConfigId).toBeNull();
    expect(updateBo.thinkTier).toBeNull();

    const builtin = normalizeSubagentDefs({
      builtin: [
        {
          ...DEF_BASE,
          id: 201,
          slug: 'general-purpose',
          name: '通用执行',
          builtin: true,
          toolsMode: 'all',
          allowedTools: [],
          description: '原描述',
          systemPrompt: '原提示词'
        }
      ],
      custom: []
    }).builtin[0];
    const builtinBo = buildSubagentDefBo(
      {
        ...subagentDefToForm(builtin),
        name: '被改坏的名字',
        description: '被改坏的描述',
        systemPrompt: '被改坏的提示词',
        modelConfigId: '9',
        thinkTier: 'deep',
        enabled: false
      },
      builtin
    );
    expect(builtinBo.name).toBe('通用执行');
    expect(builtinBo.description).toBe('原描述');
    expect(builtinBo.systemPrompt).toBe('原提示词');
    expect(builtinBo.modelConfigId).toBe('9');
    expect(builtinBo.thinkTier).toBe('deep');
    expect(builtinBo.enabled).toBe(false);
  });

  it('勾选工具是纯函数切换：不修改入参', () => {
    const before = ['read_file'];
    const added = toggleToolSelection(before, 'grep_files');
    expect(before).toEqual(['read_file']);
    expect(added).toEqual(['read_file', 'grep_files']);
    expect(toggleToolSelection(added, 'read_file')).toEqual(['grep_files']);
  });
});

describe('行为与工具纯函数：行为归一与联网用量文案', () => {
  it('行为归一：缺省总后台=true、限额兜底 8/40/10；读取 data 包装', () => {
    const b = normalizeSubagentBehavior({
      data: { alwaysBackground: false, canEdit: true, limits: { perTurn: 6, perSession: 30, cacheMinutes: 5, perDay: 100 } }
    });
    expect(b).toEqual({
      alwaysBackground: false,
      canEdit: true,
      limits: { perTurn: 6, perSession: 30, cacheMinutes: 5, perDay: 100 }
    });
    expect(normalizeSubagentBehavior({})).toEqual({
      alwaysBackground: true,
      canEdit: true,
      limits: { perTurn: 8, perSession: 40, cacheMinutes: 10, perDay: -1 }
    });
    expect(normalizeSubagentBehavior(null)).toBeNull();
  });

  it('用量文案：正数显示已用/每日上限；-1 显示不限；0 显示未开放', () => {
    const positive = buildWebsearchUsageView(
      { data: { websearchUsedToday: 3, websearchLimit: 20 } },
      { perTurn: 8, perSession: 40, cacheMinutes: 10, perDay: 20 }
    );
    expect(positive.dailyText).toBe('今日已用 3 / 每日上限 20');
    expect(positive.limitState).toBe('limited');
    expect(positive.turnText).toBe('每回合 8 次');
    expect(positive.sessionText).toBe('每会话 40 次');
    expect(positive.cacheText).toBe('同问题 10 分钟复用');

    const unlimited = buildWebsearchUsageView({ websearchUsedToday: 5, websearchLimit: -1 });
    expect(unlimited.dailyText).toBe('今日已用 5 / 不限');
    expect(unlimited.limitState).toBe('unlimited');

    const closed = buildWebsearchUsageView({ websearchUsedToday: 0, websearchLimit: 0 });
    expect(closed.dailyText).toBe('今日已用 0 / 未开放');
    expect(closed.limitState).toBe('closed');
  });

  it('限额优先读 status 字段，其次行为接口 limits，最后常量 8/40/10', () => {
    const fromStatus = buildWebsearchUsageView(
      { websearchUsedToday: 1, websearchLimit: 50, websearchTurnLimit: 5, websearchSessionLimit: 25, websearchCacheMinutes: 15 },
      { perTurn: 8, perSession: 40, cacheMinutes: 10, perDay: 50 }
    );
    expect(fromStatus.turnText).toBe('每回合 5 次');
    expect(fromStatus.sessionText).toBe('每会话 25 次');
    expect(fromStatus.cacheText).toBe('同问题 15 分钟复用');

    const fromBehavior = buildWebsearchUsageView(
      { websearchUsedToday: 1, websearchLimit: 50 },
      { perTurn: 6, perSession: 30, cacheMinutes: 5, perDay: 50 }
    );
    expect(fromBehavior.turnText).toBe('每回合 6 次');
    expect(fromBehavior.sessionText).toBe('每会话 30 次');
    expect(fromBehavior.cacheText).toBe('同问题 5 分钟复用');

    const fromDefault = buildWebsearchUsageView({ websearchUsedToday: 1, websearchLimit: 50 }, null);
    expect(fromDefault.turnText).toBe('每回合 8 次');
    expect(fromDefault.sessionText).toBe('每会话 40 次');
    expect(fromDefault.cacheText).toBe('同问题 10 分钟复用');
  });

  it('状态缺字段时如实显示占位；可编辑判定同时看页面权限与后端 canEdit', () => {
    const unknown = buildWebsearchUsageView({}, null);
    expect(unknown.limitState).toBe('unknown');
    expect(unknown.dailyText).toContain('—');

    expect(canEditBehavior(true, normalizeSubagentBehavior({ alwaysBackground: true, canEdit: true }))).toBe(true);
    expect(canEditBehavior(true, normalizeSubagentBehavior({ alwaysBackground: true, canEdit: false }))).toBe(false);
    expect(canEditBehavior(false, normalizeSubagentBehavior({ alwaysBackground: true, canEdit: true }))).toBe(false);
    expect(canEditBehavior(true, null)).toBe(false);
  });
});
