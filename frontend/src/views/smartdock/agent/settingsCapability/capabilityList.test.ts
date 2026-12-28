import { describe, expect, it } from 'vitest';
import {
  buildMcpSavePayload,
  buildSkillRows,
  canImportSkills,
  describeLibraryActionResult,
  filterCapabilityRows,
  groupSkillRows,
  isPolicySourceAllowed,
  isSkillStopped,
  mcpCountText,
  mcpSearchText,
  mcpTransportLabel,
  normalizeLibraryAvailableEnvelope,
  normalizeMcpAdminRows,
  normalizeMcpMemberRows,
  normalizeSkillAdminRows,
  normalizeSkillLibraryAvailable,
  normalizeSkillLibraryPolicy,
  normalizeSkillLibrarySources,
  normalizeToolCatalog,
  parseSkillMarkdown,
  resolveErrorMessage,
  runOptimisticToggle,
  skillCountText,
  skillFlagTags,
  skillRoleText,
  skillSearchText,
  skillStatusView,
  skillVersionTag,
  toolCountText,
  toolRiskClass,
  toolRiskText,
  toolSearchText,
  toolStatusClass,
  validateImportSource,
  validateMcpServerInput,
  validateSkillCreateInput,
  validateSkillImportInput,
  type SkillAdminRowView,
  type SkillCatalogLike,
  type SkillLibraryItemView,
  type SkillLibraryPolicyView,
  type SkillListRow,
  type SkillSourceView
} from './capabilityList';

const policy = (over: Partial<SkillLibraryPolicyView> = {}): SkillLibraryPolicyView => ({
  allowSelfInstall: true,
  allowedSourceIds: [],
  disableExternalImport: false,
  ...over
});

const source = (over: Partial<SkillSourceView> = {}): SkillSourceView => ({
  sourceId: 'official',
  name: '平台官方技能',
  description: '',
  enabled: true,
  official: true,
  allowed: true,
  ...over
});

const catalog = (over: Partial<SkillCatalogLike> = {}): SkillCatalogLike => ({
  id: 'weekly-report',
  name: '周报助手',
  desc: '生成周报',
  minRole: 'member',
  available: true,
  disabledReason: '',
  moduleKey: 'core',
  ...over
});

const libItem = (over: Partial<SkillLibraryItemView> = {}): SkillLibraryItemView => ({
  skillId: 'weekly-report',
  name: '周报助手',
  description: '生成周报',
  sourceId: 'official',
  sourceName: '平台官方技能',
  version: '1.0.0',
  sha256: 'abc',
  hasScripts: false,
  requiresMcp: false,
  needsApproval: false,
  installed: true,
  enabled: true,
  status: 'enabled',
  ...over
});

const adminRow = (over: Partial<SkillAdminRowView> = {}): SkillAdminRowView => ({
  skillId: 'weekly-report',
  displayName: '周报助手',
  description: '生成周报',
  minRole: 'member',
  body: '正文内容',
  source: 'builtin',
  builtinMinRole: 'member',
  useCount: 0,
  lastUsedAt: '',
  ...over
});

describe('技能库响应归一化：兼容 {available,pendingRequests,audit,policy} 包装与裸数组', () => {
  it('解包 data.available 并映射 requiresMcp / approvalRequired / disabled 状态', () => {
    const raw = {
      code: 200,
      msg: 'ok',
      data: {
        available: [
          {
            skillId: 'docx',
            displayName: '文档（Word）',
            description: '生成文档',
            sourceId: 'official',
            sourceName: '平台官方技能',
            version: '1.0',
            sha256: 'deadbeef',
            hasScripts: true,
            requiresMcp: true,
            installed: true,
            enabled: false,
            approvalRequired: true,
            status: 'disabled'
          }
        ],
        pendingRequests: [{ requestId: 'r1' }, { requestId: 'r2' }],
        audit: [],
        policy: { enabled: true, allowImport: false, allowedSourceIds: ['official'] }
      }
    };
    const env = normalizeLibraryAvailableEnvelope(raw);
    expect(env.pendingCount).toBe(2);
    expect(env.items).toHaveLength(1);
    expect(env.items[0]).toMatchObject({
      skillId: 'docx',
      name: '文档（Word）',
      hasScripts: true,
      requiresMcp: true,
      needsApproval: true,
      installed: true,
      enabled: false
    });
    expect(normalizeSkillLibraryPolicy(env.policyRaw)).toEqual({
      allowSelfInstall: true,
      allowedSourceIds: ['official'],
      disableExternalImport: true
    });
  });

  it('裸数组也能归一；缺字段的坏行丢弃；缺省按未安装处理', () => {
    const items = normalizeSkillLibraryAvailable([
      { skillId: 'a', name: 'A', enabled: false },
      { name: 'no-id' },
      null
    ]);
    expect(items).toHaveLength(1);
    expect(items[0]).toMatchObject({ skillId: 'a', name: 'A', installed: false, enabled: false });
    expect(normalizeSkillLibraryAvailable({ data: [] })).toEqual([]);
    expect(normalizeSkillLibraryAvailable(null)).toEqual([]);
  });

  it('来源归一化：兼容数组与对象包装，保留 enabled/official/allowed', () => {
    const list = normalizeSkillLibrarySources({
      data: [
        { sourceId: 'official', name: '平台官方技能', kind: 'official', enabled: true, official: true, allowed: true },
        { sourceId: 'team', name: '团队来源', enabled: 0, allowed: false },
        'bare-source'
      ]
    });
    expect(list.map((s) => s.sourceId)).toEqual(['official', 'team', 'bare-source']);
    expect(list[0]).toMatchObject({ official: true, enabled: true, allowed: true });
    expect(list[1]).toMatchObject({ enabled: false, allowed: false, official: false });
    expect(list[2]).toMatchObject({ name: 'bare-source', enabled: true, allowed: true });
  });

  it('策略归一化：enabled=false 视为关闭自助安装；缺省允许', () => {
    expect(normalizeSkillLibraryPolicy(null)).toEqual(policy());
    expect(normalizeSkillLibraryPolicy({ allowSelfInstall: false, allowedSourceIds: ['a', 'a', 'b'], disableExternalImport: true })).toEqual({
      allowSelfInstall: false,
      allowedSourceIds: ['a', 'b'],
      disableExternalImport: true
    });
    expect(normalizeSkillLibraryPolicy({ enabled: 0, allowImport: 0, allowedSourceIds: null })).toEqual({
      allowSelfInstall: false,
      allowedSourceIds: [],
      disableExternalImport: true
    });
  });

  it('管理列表行归一化：兼容 {data:[]} 与字段缺省，透传 summary', () => {
    const rows = normalizeSkillAdminRows({
      data: [
        { skillId: 's1', displayName: '', description: '说明', summary: '  一句话摘要  ', minRole: 'admin', body: 'B', source: 'online-new', useCount: 3, lastUsedAt: '2026-12-17' },
        { skillId: 's2', displayName: '技能二', description: '说明二', minRole: 'member', body: 'B', source: 'builtin' },
        { displayName: '无 id' }
      ]
    });
    expect(rows).toHaveLength(2);
    expect(rows[0]).toMatchObject({ skillId: 's1', displayName: 's1', description: '说明', summary: '一句话摘要', minRole: 'admin', body: 'B', source: 'online-new', useCount: 3 });
    expect(rows[1].summary).toBe('');
  });
});

describe('技能行合并、可用性/权限归一与启停判定', () => {
  it('内置技能：管理员同时有 skill:edit 与配置权限时走 admin-save；启用态', () => {
    const rows = buildSkillRows({
      catalog: [catalog()],
      library: [],
      adminRows: [adminRow({ source: 'builtin', body: '内置正文' })],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({
      id: 'weekly-report',
      name: '周报助手',
      installed: true,
      enabled: true,
      group: 'installed',
      sourceLabel: '随版内置',
      toggleMode: 'admin-save',
      toggleBlockedReason: '',
      adminBody: '内置正文'
    });
    expect(skillStatusView(rows[0])).toEqual({ text: '已启用', cls: 'is-ok' });
  });

  it('说明摘要 summary：目录优先，其次管理行，缺省空串；搜索文本包含摘要', () => {
    const rows = buildSkillRows({
      catalog: [catalog({ id: 'xlsx', name: '表格（Excel）', desc: 'English description', summary: '读写表格' })],
      library: [],
      adminRows: [
        adminRow({ skillId: 'xlsx', displayName: '表格（Excel）', description: 'English description', summary: '管理行摘要' }),
        adminRow({ skillId: 'weekly-report', displayName: '周报助手', description: '生成周报', summary: '周报摘要' }),
        adminRow({ skillId: 'plain', displayName: '普通', description: '说明', summary: '' })
      ],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    const byId = Object.fromEntries(rows.map((r) => [r.id, r]));
    expect(byId.xlsx.summary).toBe('读写表格');
    expect(byId['weekly-report'].summary).toBe('周报摘要');
    expect(byId.plain.summary).toBe('');
    expect(skillSearchText(byId.xlsx)).toContain('读写表格');
  });

  it('技能库已安装项被停用：管理员用 library 启停；成员只见只读与原因', () => {
    const base = {
      catalog: [] as SkillCatalogLike[],
      library: [libItem({ installed: true, enabled: false, status: 'disabled' })],
      adminRows: [] as SkillAdminRowView[],
      adminLoaded: false,
      canConfig: false
    };
    const adminRows = buildSkillRows({ ...base, canManage: true, canEditSkills: true });
    expect(adminRows[0]).toMatchObject({ installed: true, enabled: false, group: 'installed', toggleMode: 'library' });
    expect(skillStatusView(adminRows[0])).toEqual({ text: '已停用', cls: 'is-off' });

    const memberRows = buildSkillRows({ ...base, canManage: false, canEditSkills: false });
    expect(memberRows[0]).toMatchObject({ toggleMode: 'none', toggleBlockedReason: '由管理员管理' });
  });

  it('管理员缺 skill:edit 或内置启停状态未读出时不给假开关，写明原因', () => {
    const noEdit = buildSkillRows({
      catalog: [catalog()],
      library: [],
      adminRows: [adminRow()],
      adminLoaded: true,
      canManage: true,
      canEditSkills: false,
      canConfig: true
    });
    expect(noEdit[0].toggleMode).toBe('none');
    expect(noEdit[0].toggleBlockedReason).toContain('技能编辑');

    const noConfig = buildSkillRows({
      catalog: [catalog()],
      library: [],
      adminRows: [],
      adminLoaded: false,
      canManage: true,
      canEditSkills: true,
      canConfig: false
    });
    expect(noConfig[0].toggleMode).toBe('none');
    expect(noConfig[0].toggleBlockedReason).toContain('助手配置权限');
  });

  it('可安装但未安装的技能库项：归可安装组、不画开关，如实标含脚本/需连接/需审批', () => {
    const rows = buildSkillRows({
      catalog: [],
      library: [libItem({ installed: false, enabled: false, status: 'available', name: '文档（Word）', skillId: 'docx', hasScripts: true, requiresMcp: true, needsApproval: true })],
      adminRows: [],
      adminLoaded: false,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(rows[0]).toMatchObject({ installed: false, enabled: false, group: 'available', toggleMode: 'none', toggleBlockedReason: '未安装' });
    expect(skillStatusView(rows[0])).toEqual({ text: '未安装', cls: 'is-off' });
    expect(skillFlagTags(rows[0]).map((t) => t.text)).toEqual(['含脚本', '需连接 MCP', '需审批']);
    expect(groupSkillRows(rows).map((g) => [g.key, g.title, g.rows.length])).toEqual([['available', '可安装技能', 1]]);
  });

  it('目录技能不可用（模块未开）标灰并带原因；已停用管理行不算启用', () => {
    const rows = buildSkillRows({
      catalog: [catalog({ available: false, disabledReason: '需开启任务模块' })],
      library: [],
      adminRows: [adminRow({ source: 'builtin-disabled' })],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(rows[0].enabled).toBe(false);
    expect(skillStatusView(rows[0])).toEqual({ text: '已停用', cls: 'is-off' });
    expect(rows[0].available).toBe(false);

    const grey = buildSkillRows({
      catalog: [catalog({ available: false, disabledReason: '需开启任务模块' })],
      library: [],
      adminRows: [adminRow({ source: 'builtin' })],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(skillStatusView(grey[0])).toEqual({ text: '暂不可用 · 需开启任务模块', cls: 'is-warn' });
  });

  it('分组与筛选：已安装在先、可安装在次；多关键词 AND 且不区分大小写', () => {
    const rows: SkillListRow[] = buildSkillRows({
      catalog: [catalog({ id: 'weekly-report', name: '周报助手', desc: '生成周报' })],
      library: [libItem({ skillId: 'docx', name: '文档（Word）', description: '生成 Word', installed: false, enabled: false, sourceId: 'official', sourceName: '平台官方技能' })],
      adminRows: [adminRow({ skillId: 'weekly-report' })],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    const grouped = groupSkillRows(rows);
    expect(grouped.map((g) => g.key)).toEqual(['installed', 'available']);
    expect(grouped[0].rows.map((r) => r.id)).toEqual(['weekly-report']);
    expect(grouped[1].rows.map((r) => r.id)).toEqual(['docx']);

    expect(filterCapabilityRows(rows, '', skillSearchText).map((r) => r.id)).toEqual(['weekly-report', 'docx']);
    expect(filterCapabilityRows(rows, 'WORD 官方', skillSearchText).map((r) => r.id)).toEqual(['docx']);
    expect(filterCapabilityRows(rows, '周报 内置', skillSearchText).map((r) => r.id)).toEqual(['weekly-report']);
    expect(filterCapabilityRows(rows, '不存在的技能', skillSearchText)).toEqual([]);
    expect(skillCountText(rows)).toBe('共 2 个 · 1 个已启用');
    expect(skillRoleText('publisher')).toBe('发布人可用');
  });
});

describe('导入 / 新建表单校验与来源校验', () => {
  const validImport = {
    source: 'external',
    content: '---\nname: weekly\n---\n# 周报',
    skillId: 'weekly-report',
    name: '周报助手',
    description: '生成周报'
  };

  it('导入表单：必填、标识格式、名称上限、内容 200KB 字节上限', () => {
    expect(validateSkillImportInput(validImport)).toBeNull();
    expect(validateSkillImportInput({ ...validImport, skillId: 'Bad_ID' })).toContain('技能标识');
    expect(validateSkillImportInput({ ...validImport, name: '' })).toContain('技能名');
    expect(validateSkillImportInput({ ...validImport, name: '字'.repeat(33) })).toContain('32');
    expect(validateSkillImportInput({ ...validImport, description: '   ' })).toContain('一句话说明');
    expect(validateSkillImportInput({ ...validImport, content: '  ' })).toContain('SKILL.md');
    expect(validateSkillImportInput({ ...validImport, content: '字'.repeat(70000) })).toContain('200KB');
    expect(validateSkillImportInput({ ...validImport, source: '' })).toContain('来源');
  });

  it('来源校验：external 受策略开关管；目录来源须启用且在白名单内', () => {
    expect(validateImportSource('external', [source()], policy())).toBeNull();
    expect(validateImportSource('external', [source()], policy({ allowSelfInstall: false }))).toContain('关闭');
    expect(validateImportSource('external', [source()], policy({ disableExternalImport: true }))).toContain('外部导入');
    expect(validateImportSource('official', [source()], policy())).toBeNull();
    expect(validateImportSource('official', [source()], policy({ allowedSourceIds: ['team'] }))).toContain('白名单');
    expect(validateImportSource('official', [source({ enabled: false })], policy())).toContain('不可用');
    expect(validateImportSource('missing', [source()], policy())).toContain('不可用');
    expect(validateImportSource('', [source()], policy())).toContain('来源');
    expect(isPolicySourceAllowed(policy({ allowedSourceIds: ['a'] }), 'a')).toBe(true);
    expect(isPolicySourceAllowed(policy({ allowedSourceIds: ['a'] }), 'b')).toBe(false);
    expect(canImportSkills(policy())).toBe(true);
    expect(canImportSkills(policy({ disableExternalImport: true }))).toBe(false);
    expect(canImportSkills(policy({ allowSelfInstall: false }))).toBe(false);
  });

  it('新建技能表单：标识/显示名/说明/角色/正文上限', () => {
    const valid = { skillId: 'weekly-report', displayName: '周报助手', description: '生成周报', minRole: 'member', body: '正文' };
    expect(validateSkillCreateInput(valid)).toBeNull();
    expect(validateSkillCreateInput({ ...valid, skillId: 'Bad' })).toContain('技能标识');
    expect(validateSkillCreateInput({ ...valid, displayName: '' })).toContain('技能名');
    expect(validateSkillCreateInput({ ...valid, displayName: '字'.repeat(33) })).toContain('32');
    expect(validateSkillCreateInput({ ...valid, description: '' })).toContain('一句话说明');
    expect(validateSkillCreateInput({ ...valid, minRole: 'owner' })).toContain('谁能用');
    expect(validateSkillCreateInput({ ...valid, body: '' })).toContain('正文');
    expect(validateSkillCreateInput({ ...valid, body: 'a'.repeat(20001) })).toContain('2 万字');
  });

  it('粘贴内容 frontmatter 识别 + 动作结果文案按 status 分流', () => {
    expect(parseSkillMarkdown('---\nname: 周报\ndescription: 生成周报\n---\n# body')).toEqual({ skillId: '周报', name: '周报', description: '生成周报' });
    expect(parseSkillMarkdown('no frontmatter')).toEqual({});
    expect(describeLibraryActionResult({ data: { status: 'installed', installed: true, enabled: true } })).toEqual({
      ok: true,
      status: 'installed',
      text: '已安装并启用'
    });
    expect(describeLibraryActionResult({ data: { status: 'pending_approval', requestId: 'r1' } })).toEqual({
      ok: true,
      status: 'pending_approval',
      text: '已生成申请，等平台管理员审批'
    });
    expect(describeLibraryActionResult({ data: { status: 'rejected', message: '不能导入官方来源' } })).toEqual({
      ok: false,
      status: 'rejected',
      text: '不能导入官方来源'
    });
    expect(describeLibraryActionResult({ data: { installed: true } })).toEqual({ ok: true, status: 'installed', text: '已安装并启用' });
    expect(describeLibraryActionResult({ data: {} })).toEqual({ ok: false, status: '', text: '服务端没有返回处理结果，请刷新列表确认' });
  });
});

describe('开关乐观更新：成功刷新、失败回滚并给内联错误', () => {
  it('成功：先切换 → 发请求 → 刷新；结果 ok', async () => {
    const calls: string[] = [];
    let state = false;
    const res = await runOptimisticToggle({
      current: false,
      next: true,
      apply: (v) => {
        state = v;
        calls.push(`apply:${v}`);
      },
      request: async (next) => {
        calls.push(`request:${next}`);
      },
      refresh: async () => {
        calls.push('refresh');
      }
    });
    expect(calls).toEqual(['apply:true', 'request:true', 'refresh']);
    expect(state).toBe(true);
    expect(res).toEqual({ ok: true, value: true, error: '' });
  });

  it('失败：回滚到原值、不刷新、错误文案取请求错误 message', async () => {
    const calls: string[] = [];
    let state = false;
    const res = await runOptimisticToggle({
      current: false,
      next: true,
      apply: (v) => {
        state = v;
        calls.push(`apply:${v}`);
      },
      request: async (next) => {
        calls.push(`request:${next}`);
        throw new Error('保存失败：无权限');
      },
      refresh: async () => {
        calls.push('refresh');
      }
    });
    expect(calls).toEqual(['apply:true', 'request:true', 'apply:false']);
    expect(state).toBe(false);
    expect(res).toEqual({ ok: false, value: false, error: '保存失败：无权限' });
  });

  it('请求成功但刷新失败不回滚（写已成功）；错误文案兼容字符串/obj.msg/兜底', async () => {
    let state = false;
    const res = await runOptimisticToggle({
      current: false,
      next: true,
      apply: (v) => {
        state = v;
      },
      request: async () => undefined,
      refresh: async () => {
        throw new Error('refresh failed');
      }
    });
    expect(state).toBe(true);
    expect(res.ok).toBe(true);
    expect(resolveErrorMessage('字符串错误', '兜底')).toBe('字符串错误');
    expect(resolveErrorMessage({ msg: '后端 msg' }, '兜底')).toBe('后端 msg');
    expect(resolveErrorMessage(null, '兜底')).toBe('兜底');
  });
});

describe('工具清单：只读状态/风险映射、筛选与计数', () => {
  const raw = {
    data: [
      {
        key: 'profile.query',
        displayName: '查画像',
        userDesc: '按条件查画像',
        category: '画像',
        riskLevel: 'low',
        status: 'ready',
        statusText: '可用',
        whoCanUse: '成员',
        kind: 'platform',
        calls: null
      },
      {
        key: 'mcp:weather',
        displayName: '天气查询',
        userDesc: '查询天气',
        category: '外部服务',
        riskLevel: 'mid',
        status: 'admin',
        statusText: '管理员限定',
        whoCanUse: '管理员',
        kind: 'mcp',
        calls: 5
      },
      {
        key: 'odd',
        displayName: '',
        userDesc: '',
        category: '',
        riskLevel: 'unknown-level',
        status: 'weird',
        statusText: '',
        whoCanUse: '',
        kind: 'platform',
        calls: null
      }
    ]
  };

  it('归一化：状态兜底与配色按批次 1 映射；未知风险不冒充低风险', () => {
    const rows = normalizeToolCatalog(raw);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toMatchObject({ key: 'profile.query', displayName: '查画像', riskLevel: 'low', status: 'ready', calls: null });
    expect(rows[1]).toMatchObject({ key: 'mcp:weather', riskLevel: 'mid', status: 'admin', calls: 5, kind: 'mcp' });
    expect(rows[2]).toMatchObject({ key: 'odd', displayName: 'odd', riskLevel: 'unknown', status: 'off', statusText: '已停用', kind: 'platform' });
    expect(toolStatusClass('ready')).toBe('is-ok');
    expect(toolStatusClass('waiting')).toBe('is-warn');
    expect(toolStatusClass('admin')).toBe('is-warn');
    expect(toolStatusClass('off')).toBe('is-off');
    expect(toolRiskText('low')).toBe('低风险');
    expect(toolRiskText('mid')).toBe('中风险');
    expect(toolRiskText('high')).toBe('高风险');
    expect(toolRiskText('unknown')).toBe('风险未标');
    expect(toolRiskClass('high')).toBe('is-danger');
  });

  it('筛选按名称/说明/状态/谁能用，多词 AND；计数只把 ready 算可用', () => {
    const rows = normalizeToolCatalog(raw);
    expect(filterCapabilityRows(rows, '画像 成员', toolSearchText).map((r) => r.key)).toEqual(['profile.query']);
    expect(filterCapabilityRows(rows, 'WEATHER', toolSearchText).map((r) => r.key)).toEqual(['mcp:weather']);
    expect(toolCountText(rows)).toBe('共 3 个 · 1 个可用');
  });
});

describe('MCP 服务：管理员/成员两套行归一与计数', () => {
  it('管理员行：状态借工具清单 mcp:<serverName> 行；停用优先；命令摘要截断；仅回键名', () => {
    const servers = {
      data: [
        {
          id: '11',
          serverName: 'weather_demo',
          displayName: '天气查询',
          transportType: 'STDIO',
          command: 'node',
          args: JSON.stringify(['D:/some/very/long/path/for/testing/truncation/weather-server.mjs']),
          url: null,
          headerKeys: 'Authorization,X-Api-Key',
          enabled: '1',
          readOnly: '1',
          remark: '试点',
          updateTime: '1700000000000'
        },
        {
          id: '12',
          serverName: 'docs_http',
          displayName: null,
          transportType: 'STREAMABLE_HTTP',
          command: null,
          args: null,
          url: 'http://127.0.0.1:3000/mcp',
          headerKeys: '',
          enabled: '0',
          readOnly: '0',
          remark: null,
          updateTime: null
        }
      ]
    };
    const tools = [{ key: 'mcp:weather_demo', status: 'ready' as const, statusText: '可用' }];
    const rows = normalizeMcpAdminRows(servers, tools);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toMatchObject({
      id: '11',
      serverName: 'weather_demo',
      title: '天气查询',
      enabled: true,
      statusText: '可用',
      statusClass: 'is-ok',
      transportLabel: '本地脚本',
      readOnlyLabel: '只读',
      headerKeys: 'Authorization,X-Api-Key',
      admin: true
    });
    expect(rows[0].cmdSummary.length).toBe(64);
    expect(rows[0].cmdSummary.endsWith('…')).toBe(true);
    expect(rows[0].desc).toContain('试点');
    expect(rows[1]).toMatchObject({
      id: '12',
      serverName: 'docs_http',
      title: 'docs_http',
      enabled: false,
      statusText: '已停用',
      statusClass: 'is-off',
      transportLabel: '网络服务',
      readOnlyLabel: '可写',
      admin: true
    });
    expect(rows[1].cmdSummary).toBe('http://127.0.0.1:3000/mcp');
    expect(mcpTransportLabel('SSE')).toBe('网络服务');
  });

  it('成员行：状态/只读/谁能用/带来的工具；停用不计入已启用', () => {
    const rows = normalizeMcpMemberRows({
      data: [
        {
          serverName: 'weather_demo',
          displayName: '天气查询',
          transportType: 'STREAMABLE_HTTP',
          readOnly: '1',
          status: 'ready',
          statusText: '可用',
          whoCanUse: '成员',
          tools: ['weather.now', 'weather.forecast']
        },
        {
          serverName: 'docs_mcp',
          displayName: '',
          transportType: 'STDIO',
          readOnly: '0',
          status: 'off',
          statusText: '已停用',
          whoCanUse: '—',
          tools: []
        }
      ]
    });
    expect(rows[0]).toMatchObject({ serverName: 'weather_demo', title: '天气查询', enabled: true, statusClass: 'is-ok', readOnlyLabel: '只读', desc: '只读外部服务', admin: false });
    expect(rows[0].tools).toEqual(['weather.now', 'weather.forecast']);
    expect(rows[0].meta).toContain('能用的人：成员');
    expect(rows[0].meta).toContain('weather.now');
    expect(rows[1]).toMatchObject({ serverName: 'docs_mcp', title: 'docs_mcp', enabled: false, statusClass: 'is-off', readOnlyLabel: '可写', admin: false });
    expect(rows[1].desc).toContain('可写外部服务');
    expect(rows[1].meta).toContain('还没有调用过');
    expect(mcpCountText(rows)).toBe('共 2 个 · 1 个已启用');
    expect(filterCapabilityRows(rows, 'weather forecast', mcpSearchText).map((r) => r.serverName)).toEqual(['weather_demo']);
  });
});

describe('MCP 表单校验与保存载荷', () => {
  const base = {
    serverName: 'weather_demo',
    displayName: '天气查询',
    transportType: 'STDIO',
    argsJson: '["D:/allowed/weather-server.mjs"]',
    url: '',
    headers: '',
    remark: ''
  };

  it('服务名校验与传输类型分支', () => {
    expect(validateMcpServerInput(base)).toBeNull();
    expect(validateMcpServerInput({ ...base, serverName: '' })).toContain('服务名');
    expect(validateMcpServerInput({ ...base, serverName: '1bad' })).toContain('小写字母');
    expect(validateMcpServerInput({ ...base, transportType: 'GRPC' })).toContain('传输类型');
    expect(validateMcpServerInput({ ...base, argsJson: '' })).toContain('脚本路径');
    expect(validateMcpServerInput({ ...base, argsJson: '{"a":1}' })).toContain('JSON 数组');
    expect(validateMcpServerInput({ ...base, argsJson: '[""]' })).toContain('非空');
    const http = { ...base, transportType: 'STREAMABLE_HTTP', argsJson: '', url: 'http://127.0.0.1:3000/mcp' };
    expect(validateMcpServerInput(http)).toBeNull();
    expect(validateMcpServerInput({ ...http, url: '' })).toContain('服务地址');
    expect(validateMcpServerInput({ ...http, url: 'ftp://x/mcp' })).toContain('http');
    expect(validateMcpServerInput({ ...http, url: 'not a url' })).toContain('格式');
    expect(validateMcpServerInput({ ...http, headers: 'Bearer x' })).toContain('JSON');
    expect(validateMcpServerInput({ ...http, headers: '[1,2]' })).toContain('JSON 对象');
    expect(validateMcpServerInput({ ...http, headers: '{"Authorization":"Bearer x"}' })).toBeNull();
  });

  it('保存载荷：STDIO 固定 node 命令带 args；网络服务带 url 与可选 headers；enabled 转 1/0', () => {
    expect(
      buildMcpSavePayload({ ...base, id: '11', enabled: true, serverName: ' weather_demo ', displayName: ' 天气查询 ', remark: ' 备注 ', argsJson: ' ["a.mjs"] ' })
    ).toEqual({
      id: '11',
      serverName: 'weather_demo',
      displayName: '天气查询',
      transportType: 'STDIO',
      command: 'node',
      args: '["a.mjs"]',
      url: undefined,
      headers: undefined,
      remark: '备注',
      enabled: '1'
    });
    expect(
      buildMcpSavePayload({
        serverName: 'docs_http',
        displayName: '',
        transportType: 'STREAMABLE_HTTP',
        argsJson: '',
        url: ' http://127.0.0.1:3000/mcp ',
        headers: ' {"Authorization":"Bearer x"} ',
        remark: '',
        enabled: false
      })
    ).toEqual({
      id: undefined,
      serverName: 'docs_http',
      displayName: '',
      transportType: 'STREAMABLE_HTTP',
      command: undefined,
      args: undefined,
      url: 'http://127.0.0.1:3000/mcp',
      headers: '{"Authorization":"Bearer x"}',
      remark: '',
      enabled: '0'
    });
  });
});

describe('内置通用技能分组（Q3-1 / Q8-1）', () => {
  const generalIds = Array.from({ length: 16 }, (_, i) => `general-${i + 1}`);
  const builtinIds = Array.from({ length: 14 }, (_, i) => `builtin-${i + 1}`);
  const onlineId = 'online-1';

  const generalCatalog = generalIds.map((id, i) => catalog({ id, name: `通用技能${i + 1}`, desc: `通用说明${i + 1}`, generalBuiltin: true }));
  const builtinCatalog = builtinIds.map((id, i) => catalog({ id, name: `内置技能${i + 1}`, desc: `内置说明${i + 1}` }));
  const onlineCatalog = [catalog({ id: onlineId, name: '在线技能', desc: '在线说明' })];

  function makeRows(extraCatalog: SkillCatalogLike[] = [], extraLibrary: SkillLibraryItemView[] = []) {
    return buildSkillRows({
      catalog: [...generalCatalog, ...builtinCatalog, ...onlineCatalog, ...extraCatalog],
      library: [...extraLibrary],
      adminRows: [
        ...builtinIds.map((id) => adminRow({ skillId: id, displayName: id, source: 'builtin' })),
        adminRow({ skillId: onlineId, displayName: '在线技能', source: 'online-new' })
      ],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
  }

  it('16 条 generalBuiltin + 14 条内置 + 1 条在线：顺序 内置通用技能 → 已安装技能 → 可安装技能，空组不输出', () => {
    const rows = makeRows();
    expect(rows.filter((r) => r.group === 'general')).toHaveLength(16);
    expect(rows.filter((r) => r.group === 'installed')).toHaveLength(15);
    expect(rows.filter((r) => r.group === 'available')).toHaveLength(0);
    expect(groupSkillRows(rows).map((g) => [g.key, g.title, g.rows.length])).toEqual([
      ['general', '内置通用技能', 16],
      ['installed', '已安装技能', 15]
    ]);

    // 可安装组非空时排最后（三组顺序完整）
    const withAvailable = makeRows([], [libItem({ skillId: 'docx', name: '文档（Word）', installed: false, enabled: false, status: 'available' })]);
    expect(groupSkillRows(withAvailable).map((g) => [g.key, g.title, g.rows.length])).toEqual([
      ['general', '内置通用技能', 16],
      ['installed', '已安装技能', 15],
      ['available', '可安装技能', 1]
    ]);

    // 搜索与计数对三组都正常
    expect(filterCapabilityRows(withAvailable, '通用技能3', skillSearchText).map((r) => r.id)).toEqual(['general-3']);
    expect(filterCapabilityRows(withAvailable, 'WORD', skillSearchText).map((r) => r.id)).toEqual(['docx']);
    expect(skillCountText(rows)).toBe('共 31 个 · 31 个已启用');
  });

  it('字段缺失时与旧行为一致：只有已安装技能一组、15 条；无 generalBuiltin 的目录行留在已安装组', () => {
    const rows = buildSkillRows({
      catalog: [...builtinCatalog, ...onlineCatalog],
      library: [],
      adminRows: [
        ...builtinIds.map((id) => adminRow({ skillId: id, displayName: id, source: 'builtin' })),
        adminRow({ skillId: onlineId, displayName: '在线技能', source: 'online-new' })
      ],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(rows.every((r) => r.group !== 'general')).toBe(true);
    expect(groupSkillRows(rows).map((g) => [g.key, g.title, g.rows.length])).toEqual([['installed', '已安装技能', 15]]);

    const plain = buildSkillRows({
      catalog: [catalog({ id: 'legacy-builtin' })],
      library: [],
      adminRows: [adminRow({ skillId: 'legacy-builtin', source: 'builtin' })],
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(plain[0].group).toBe('installed');
  });

  it('管理行 generalBuiltin / general_builtin 归一为内置通用技能组（兼容下划线）', () => {
    const adminRows = normalizeSkillAdminRows({
      data: [
        { skillId: 'g-1', displayName: '通用一', source: 'builtin', generalBuiltin: true },
        { skill_id: 'g-2', display_name: '通用二', source: 'builtin', general_builtin: true },
        { skillId: 'b-1', displayName: '普通内置', source: 'builtin' },
        { skillId: 'b-2', displayName: '明确非通用', source: 'builtin', generalBuiltin: false }
      ]
    });
    expect(adminRows.map((r) => r.generalBuiltin === true)).toEqual([true, true, false, false]);
    const rows = buildSkillRows({
      catalog: [],
      library: [],
      adminRows,
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(rows.map((r) => [r.id, r.group])).toEqual([
      ['g-1', 'general'],
      ['g-2', 'general'],
      ['b-1', 'installed'],
      ['b-2', 'installed']
    ]);
    expect(groupSkillRows(rows).map((g) => [g.key, g.title, g.rows.length])).toEqual([
      ['general', '内置通用技能', 2],
      ['installed', '已安装技能', 2]
    ]);
  });

  it('行内版本号取管理行 version（缺省不显示），停用标签由 installed + enabled 派生（工单 C §7）', () => {
    const adminRows = normalizeSkillAdminRows({
      data: [
        { skillId: 'g-1', displayName: '通用一', source: 'builtin', generalBuiltin: true, version: '1.0.0' },
        { skillId: 'g-2', displayName: '通用二', source: 'builtin', generalBuiltin: true }
      ]
    });
    expect(adminRows.map((r) => r.version)).toEqual(['1.0.0', '']);
    const rows = buildSkillRows({
      catalog: [],
      library: [],
      adminRows,
      adminLoaded: true,
      canManage: true,
      canEditSkills: true,
      canConfig: true
    });
    expect(rows.map((r) => skillVersionTag(r.version))).toEqual(['v1.0.0', '']);
    expect(skillVersionTag('v2.1')).toBe('v2.1');
    expect(skillVersionTag(' V3.0 ')).toBe('v3.0');
    expect(skillVersionTag('')).toBe('');
    expect(skillVersionTag(null)).toBe('');

    expect(isSkillStopped({ installed: true, enabled: false })).toBe(true);
    expect(isSkillStopped({ installed: true, enabled: true })).toBe(false);
    expect(isSkillStopped({ installed: false, enabled: false })).toBe(false);
  });
});
