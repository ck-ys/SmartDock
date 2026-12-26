import { describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));

import {
  expertTeamErrorMessage,
  filterTeams,
  validateTeamForm,
  type ExpertTeamAvailableExpertVo,
  type ExpertTeamMemberVo,
  type ExpertTeamVo
} from '@/api/smartdock/assistant/expertTeam';
import {
  TEAM_MEMBER_MAX,
  addableMemberOptions,
  buildTeamBo,
  leadOptions,
  memberOptionLabel,
  memberSummary,
  sharedMemberIds,
  teamMemberToOption,
  teamTotalCount,
  teamUnavailableCount,
  teamUnavailableReasons,
  toTeamExpertOption,
  validateTeamExperts,
  type TeamExpertOption
} from './teamHelpers';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (name: string) => fs.readFileSync(path.join(HERE, name), 'utf8').replace(/\r\n/g, '\n');

const INDEX = read('index.vue');
const TAB = read('TeamTab.vue');
const CARD = read('TeamCard.vue');
const DIALOG = read('TeamFormDialog.vue');

/** 取 SFC 的模板区（不含 script/style），源码守卫只看真实渲染内容 */
function tplOf(src: string): string {
  const start = src.indexOf('<template>');
  const end = src.lastIndexOf('</template>');
  return start >= 0 && end > start ? src.slice(start, end) : '';
}
function fnBody(src: string, header: string): string {
  const start = src.indexOf(header);
  if (start < 0) return '';
  const end = src.indexOf('\n}', start);
  return src.slice(start, end > start ? end : start + 600);
}

/* ===================== 纯函数（团队卡 / 弹窗口径） ===================== */

function member(over: Partial<ExpertTeamMemberVo> = {}): ExpertTeamMemberVo {
  return {
    expertId: '2',
    name: '制度问答',
    color: '#7c3aed',
    icon: null,
    category: '行政人事',
    description: '',
    sort: 0,
    available: true,
    unavailableReason: null,
    modelName: '继承默认',
    toolsMode: 'all',
    toolsCount: 3,
    kbName: '制度手册',
    ...over
  };
}

function team(over: Partial<ExpertTeamVo> = {}): ExpertTeamVo {
  const members = over.members ?? [member()];
  return {
    id: 't1',
    name: '经营核查组',
    description: '查销售数据、看合同风险',
    leadExpertId: '1',
    lead: member({ expertId: '1', name: '周报助手', category: '办公效率', kbName: null }),
    members,
    memberCount: members.length,
    sort: 0,
    available: true,
    warnings: [],
    createTime: '2026-12-24 10:00:00',
    updateTime: null,
    ...over
  };
}

function avail(over: Partial<ExpertTeamAvailableExpertVo> = {}): ExpertTeamAvailableExpertVo {
  return {
    id: '1',
    name: '周报助手',
    color: '#22c55e',
    icon: null,
    category: '办公效率',
    description: '',
    publishStatus: 'shared',
    enabled: true,
    available: true,
    unavailableReason: null,
    version: 2,
    modelName: '继承默认',
    toolsMode: 'all',
    toolsCount: 4,
    kbName: null,
    ...over
  };
}

function optionMap(list: TeamExpertOption[]): Map<string, TeamExpertOption> {
  return new Map(list.map((e) => [e.id, e]));
}

describe('teamHelpers · 摘要 / 选项 / 可用性', () => {
  it('成员摘要「模型 · 工具 N · 知识库」；null 显示「—」，不编造 0', () => {
    expect(memberSummary({ modelName: '继承默认', toolsCount: 3, kbName: '合同模板' })).toBe(
      '模型 继承默认 · 工具 3 · 知识库 合同模板'
    );
    expect(memberSummary({ modelName: null, toolsCount: null, kbName: null })).toBe('模型 — · 工具 — · 知识库 —');
    expect(memberSummary({ modelName: '  ', toolsCount: Number.NaN, kbName: '' })).toBe('模型 — · 工具 — · 知识库 —');
  });

  it('成员下拉选项：可用只写名字；不可用标出原因（默认「已停用」）', () => {
    expect(memberOptionLabel({ name: '合同审阅', available: true, unavailableReason: null })).toBe('合同审阅');
    expect(memberOptionLabel({ name: '制度问答', available: false, unavailableReason: null })).toBe('制度问答（已停用）');
    expect(memberOptionLabel({ name: '制度问答', available: false, unavailableReason: '未共享' })).toBe('制度问答（未共享）');
  });

  it('主理人只列可用专家；成员候选排除主理人与已选，保留不可用项给管理员看见', () => {
    const opts: TeamExpertOption[] = [
      { ...toTeamExpertOption(avail({ id: '1', name: '周报助手' })) },
      { ...toTeamExpertOption(avail({ id: '2', name: '合同审阅' })) },
      { ...toTeamExpertOption(avail({ id: '3', name: '制度问答', available: false, unavailableReason: '已停用' })) }
    ];
    expect(leadOptions(opts).map((e) => e.name)).toEqual(['周报助手', '合同审阅']);
    const addable = addableMemberOptions(opts, ['2'], '1');
    expect(addable.map((e) => e.name)).toEqual(['制度问答']);
    expect(addable[0].available).toBe(false);
  });

  it('toTeamExpertOption / teamMemberToOption 规整空值与数字', () => {
    const o = toTeamExpertOption(avail({ name: ' 合同审阅 ', category: ' ', toolsCount: Number.NaN, kbName: null }));
    expect(o.name).toBe('合同审阅');
    expect(o.category).toBeNull();
    expect(o.toolsCount).toBeNull();
    expect(o.kbName).toBeNull();
    const m = teamMemberToOption(member({ expertId: 9 as unknown as string, name: ' 制度问答 ', unavailableReason: ' 已停用 ' }));
    expect(m.id).toBe('9');
    expect(m.name).toBe('制度问答');
    expect(m.unavailableReason).toBe('已停用');
  });

  it('提交前只保留可用（已共享且启用）成员并去重；validateTeamExperts 拦住停用主理人 / 成员', () => {
    const map = optionMap([
      { ...toTeamExpertOption(avail({ id: '1', name: '周报助手' })) },
      { ...toTeamExpertOption(avail({ id: '2', name: '合同审阅' })) },
      { ...toTeamExpertOption(avail({ id: '3', name: '制度问答', available: false, unavailableReason: '已停用' })) },
      { ...toTeamExpertOption(avail({ id: '4', name: '未共享专家', publishStatus: 'draft' })) },
      { ...toTeamExpertOption(avail({ id: '5', name: '已停用但可用标志为真', enabled: false })) }
    ]);
    expect(sharedMemberIds(['2', '2', '3', '4', '5', 'missing'], map)).toEqual(['2']);
    expect(validateTeamExperts({ leadExpertId: '1', memberExpertIds: ['2'] }, map)).toBeNull();
    expect(validateTeamExperts({ leadExpertId: '3', memberExpertIds: ['2'] }, map)).toContain('主理人「制度问答」已停用');
    expect(validateTeamExperts({ leadExpertId: '1', memberExpertIds: ['2', '3'] }, map)).toContain(
      '成员「制度问答」已停用，不能加入专家团'
    );
    expect(validateTeamExperts({ leadExpertId: '', memberExpertIds: [] }, map)).toContain('主理人「所选专家」暂不可用');
  });

  it('buildTeamBo 只组装可用成员，名称 / 简介 trim 后提交', () => {
    const map = optionMap([
      { ...toTeamExpertOption(avail({ id: '1', name: '周报助手' })) },
      { ...toTeamExpertOption(avail({ id: '2', name: '合同审阅' })) },
      { ...toTeamExpertOption(avail({ id: '3', name: '制度问答', available: false, unavailableReason: '已停用' })) }
    ]);
    const bo = buildTeamBo(
      { name: '  经营核查组  ', description: '  一句话  ', leadExpertId: '1', memberExpertIds: ['2', '3', '2'] },
      map
    );
    expect(bo).toEqual({
      name: '经营核查组',
      description: '一句话',
      leadExpertId: '1',
      memberExpertIds: ['2']
    });
  });

  it('总人数 = 主理人 1 + 成员数；不可用计数与原因（管理员逐条 warnings，成员统一联系管理员）', () => {
    expect(teamTotalCount(team({ memberCount: 3, members: [member(), member(), member()] }))).toBe(4);
    expect(teamTotalCount({ memberCount: 0, members: [] })).toBe(1);
    expect(teamTotalCount({ memberCount: Number.NaN, members: [member(), member()] })).toBe(3);

    const bad = team({
      id: 't2',
      available: false,
      warnings: ['成员「制度问答」已停用，开团前请替换或重新启用']
    });
    expect(teamUnavailableCount([team(), bad, team({ id: 't3', available: false })])).toBe(2);
    expect(teamUnavailableReasons(team(), true)).toEqual([]);
    expect(teamUnavailableReasons(bad, true)).toEqual(['成员「制度问答」已停用，开团前请替换或重新启用']);
    expect(teamUnavailableReasons(bad, false)).toEqual(['暂不可用，请联系管理员']);
    expect(teamUnavailableReasons(team({ available: false, warnings: [] }), true)).toEqual(['暂不可用，请联系管理员']);
  });
});

describe('契约纯函数 · 表单校验 / 搜索 / 错误文案', () => {
  it('validateTeamForm：名称必填 ≤40、简介 ≤160、主理人必填、成员 1–4 且不能含主理人', () => {
    expect(validateTeamForm({ name: '', description: '', leadExpertId: '1', memberExpertIds: ['2'] })).toBe(
      '请填写专家团名称'
    );
    expect(validateTeamForm({ name: 'x'.repeat(41), leadExpertId: '1', memberExpertIds: ['2'] })).toBe(
      '专家团名称最多 40 个字'
    );
    expect(
      validateTeamForm({ name: '团', description: 'x'.repeat(161), leadExpertId: '1', memberExpertIds: ['2'] })
    ).toBe('简介最多 160 个字');
    expect(validateTeamForm({ name: '团', leadExpertId: '', memberExpertIds: ['2'] })).toBe('请选择主理人');
    expect(validateTeamForm({ name: '团', leadExpertId: '1', memberExpertIds: [] })).toBe('至少选择 1 位成员');
    const five = ['2', '3', '4', '5', '6'];
    expect(validateTeamForm({ name: '团', leadExpertId: '1', memberExpertIds: five })).toBe('成员最多 4 位');
    expect(validateTeamForm({ name: '团', leadExpertId: '1', memberExpertIds: ['1', '2'] })).toBe(
      '主理人不能再作为成员'
    );
    expect(validateTeamForm({ name: '团', leadExpertId: '1', memberExpertIds: ['2', '3', '4', '5'] })).toBeNull();
    expect(TEAM_MEMBER_MAX).toBe(4);
  });

  it('filterTeams：按团名 / 主理人名 / 成员名过滤（大小写不敏感），空关键词返回全部', () => {
    const a = team({
      id: 'a',
      name: 'Contract Review',
      lead: member({ name: '周报助手' }),
      members: [member({ name: '合同审阅' })]
    });
    const b = team({
      id: 'b',
      name: '经营核查组',
      lead: member({ name: 'Alice' }),
      members: [member({ name: '制度问答' })]
    });
    expect(filterTeams([a, b], '  ')).toHaveLength(2);
    expect(filterTeams([a, b], 'contract').map((t) => t.id)).toEqual(['a']);
    expect(filterTeams([a, b], 'alice').map((t) => t.id)).toEqual(['b']);
    expect(filterTeams([a, b], '制度').map((t) => t.id)).toEqual(['b']);
    expect(filterTeams([a, b], '不存在')).toEqual([]);
  });

  it('expertTeamErrorMessage：优先后端 msg / 对象 msg / message，最后回落兜底', () => {
    expect(expertTeamErrorMessage({ response: { data: { msg: '已有同名的专家团，请换一个名字' } } }, '兜底')).toBe(
      '已有同名的专家团，请换一个名字'
    );
    expect(expertTeamErrorMessage({ msg: '没有管理专家团的权限' }, '兜底')).toBe('没有管理专家团的权限');
    expect(expertTeamErrorMessage({ message: 'Network Error' }, '兜底')).toBe('Network Error');
    expect(expertTeamErrorMessage({}, '兜底')).toBe('兜底');
    expect(expertTeamErrorMessage(null, '兜底')).toBe('兜底');
  });
});

/* ===================== 专家页接线（index.vue） ===================== */

describe('专家页第三页签「专家团」接线', () => {
  const tpl = tplOf(INDEX);

  it('第三个 .ex-tab「专家团」role="tab" 选中态同现有；只有读取完成后才显示数量徽标', () => {
    expect(INDEX).toContain("type ExpertTab = 'center' | 'mine' | 'teams';");
    expect(tpl).toMatch(/role="tab"[\s\S]{0,160}setTab\('teams'\)/);
    expect(tpl).toMatch(/@click="setTab\('teams'\)"[\s\S]{0,80}专家团/);
    expect(tpl).toMatch(/:aria-selected="activeTab === 'teams' \? 'true' : 'false'"/);
    // 徽标：teamCount 默认 null，读取成功前 / 失败后都不显示未确认数字
    expect(INDEX).toContain('const teamCount = ref<number | null>(null);');
    expect(tpl).toMatch(/专家团 <span v-if="teamCount !== null" class="ex-tab-badge">\{\{ teamCount \}\}<\/span>/);
    expect(fnBody(INDEX, 'function onTeamCount(')).toContain('teamCount.value = n;');
  });

  it('tab=teams 对所有可用成员开放（?tab 刷新保持）；mine 仍只给管理员', () => {
    const fromQuery = fnBody(INDEX, 'function tabFromQuery(');
    expect(fromQuery).toContain("if (t === 'teams') return 'teams';");
    expect(fromQuery.indexOf("t === 'teams'")).toBeLessThan(fromQuery.indexOf("t === 'mine'"));
    const setTab = fnBody(INDEX, 'function setTab(');
    expect(setTab).toContain("if (t === 'mine' && !canManage.value) return;");
    expect(setTab).not.toContain("t === 'teams' && !canManage");
  });

  it('tab==="teams" 渲染 <TeamTab :can-edit="canManage" /> 并接收 count；团队页签隐藏「搜索专家 / 新建专家」', () => {
    expect(INDEX).toContain("import TeamTab from './TeamTab.vue';");
    expect(tpl).toMatch(/<TeamTab\s+v-else-if="activeTab === 'teams'"\s+:can-edit="canManage"\s+@count="onTeamCount"/);
    expect(tpl).toMatch(/<template v-if="activeTab !== 'teams'">[\s\S]{0,420}搜索专家/);
    expect(tpl).toMatch(/<template v-if="activeTab !== 'teams'">[\s\S]{0,520}v-if="canManage"[\s\S]{0,160}新建专家/);
  });

  it('三页签在 390 下压缩间距、不换行溢出', () => {
    const mobile = INDEX.slice(INDEX.indexOf('@media (max-width: 640px)'));
    expect(mobile).toMatch(/\.ex-tabs\s*\{[^}]*overflow-x:\s*auto/);
    expect(mobile).toMatch(/\.ex-tab\s*\{[^}]*flex:\s*none;[^}]*white-space:\s*nowrap/);
  });
});

/* ===================== TeamTab 源码守卫 ===================== */

describe('TeamTab · 状态文案与管理员 / 成员分支', () => {
  const tpl = tplOf(TAB);

  it('加载 / 失败 / 空态文案与状态图一致', () => {
    expect(TAB).toContain('v-for="i in 2"');
    expect(TAB).toContain('正在加载专家团…');
    expect(TAB).toContain('专家团加载失败，已有专家不受影响');
    expect(TAB).toContain('<b>加载失败</b>');
    expect(TAB).toContain('重试');
    expect(TAB).toContain('@click="load"');
    expect(TAB).toContain('还没有专家团');
    expect(TAB).toContain('把 1 位主理人和 1–4 位成员配在一起，就能在新任务里选团提问');
  });

  it('普通成员（canEdit=false）无新建 / 编辑 / 删除：横幅 + 空态无按钮；查看成员在卡片里', () => {
    expect(TAB).toContain('专家团由管理员维护，可直接在新任务里选择使用');
    expect(tpl).toMatch(/v-if="!canEdit"[\s\S]{0,200}专家团由管理员维护/);
    // 空态的新建按钮只在 canEdit 时渲染
    expect(tpl).toMatch(/<button v-if="canEdit"[\s\S]{0,160}新建专家团/);
    // 管理员工具条（搜索 + 新建）整块由 canEdit 控制
    expect(tpl).toMatch(/v-if="canEdit && loaded && !errorText && teams\.length > 0"[\s\S]{0,420}搜索专家团/);
    // 新建 / 编辑在事件处理函数里还有第二道 canEdit 闸
    expect(fnBody(TAB, 'function openCreate(')).toContain('if (!canEdit.value) return;');
    expect(fnBody(TAB, 'function openEdit(')).toContain('if (!canEdit.value) return;');
    expect(fnBody(TAB, 'async function onDelete(')).toContain('if (!canEdit.value || deletingId.value) return;');
    // TeamTab 自己不渲染编辑 / 删除按钮（都在 TeamCard 里按 canEdit 分支）
    expect(tpl).not.toMatch(/<button[^>]*>\s*编辑\s*<\/button>/);
    expect(tpl).not.toMatch(/<button[^>]*>\s*删除\s*<\/button>/);
    expect(tpl).toContain(':can-edit="canEdit"');
  });

  it('管理员有不可用团时显示黄色横幅「有 N 个专家团暂不可用」', () => {
    expect(tpl).toMatch(/v-if="canEdit && unavailableCount > 0"[\s\S]{0,200}有 \{\{ unavailableCount \}\} 个专家团暂不可用/);
    expect(TAB).toContain('teamUnavailableCount(teams.value)');
  });

  it('搜索 300ms 防抖 + 前端 filterTeams；空结果有提示', () => {
    expect(TAB).toContain('filterTeams(teams.value, q.value)');
    const watchBlock = fnBody(TAB, 'watch(qRaw');
    expect(watchBlock).toContain('setTimeout');
    expect(watchBlock).toMatch(/300\s*\)/);
    expect(TAB).toContain('没有找到匹配的专家团');
    expect(TAB).toContain('aria-label="搜索专家团"');
  });

  it('删除走 ElMessageBox.confirm 二次确认，文案「删除后不影响历史会话和开团记录」+ deleteExpertTeam', () => {
    expect(TAB).toMatch(/ElMessageBox\.confirm\('删除后不影响历史会话和开团记录'/);
    expect(fnBody(TAB, 'async function onDelete(')).toContain('deleteExpertTeam(String(team.id))');
    expect(TAB).toContain('expertTeamErrorMessage(');
    expect(TAB).toContain('unwrapTeamList(res)');
    expect(TAB).toContain('listExpertTeams()');
    expect(TAB).not.toMatch(/from 'axios'|axios\./);
  });

  it('页签数量只在读取成功后 emit 真实条数；加载开始 / 失败 emit null（不显示未确认数字）', () => {
    const load = fnBody(TAB, 'async function load(');
    const emitNullAt = load.indexOf("emit('count', null)");
    const emitCountAt = load.indexOf("emit('count', data.items.length)");
    expect(emitNullAt).toBeGreaterThan(-1);
    expect(emitCountAt).toBeGreaterThan(emitNullAt);
    const catchAt = load.indexOf('catch');
    expect(load.slice(catchAt)).toContain("emit('count', null)");
    expect(TAB).toContain("const loading = ref(true);");
  });
});

/* ===================== TeamCard 源码守卫 ===================== */

describe('TeamCard · 卡片字段 / 成员只读 / 不可用原因', () => {
  const tpl = tplOf(CARD);

  it('卡片显示团名、主理人、成员（最多 4 + 溢出 +N）、成员数、可用 / 暂不可用标签', () => {
    expect(tpl).toContain('{{ team.name }}');
    expect(tpl).toContain('{{ memberCount }} 位成员');
    expect(tpl).toContain('主理人');
    expect(tpl).toContain('{{ lead.name }}');
    expect(tpl).toContain('v-for="m in shownMembers"');
    expect(CARD).toContain('members.value.slice(0, 4)');
    expect(tpl).toContain('+{{ moreCount }}');
    expect(tpl).toContain("{{ available ? '可用' : '暂不可用' }}");
    expect(tpl).toMatch(/<ExpertAvatar[^>]*:name="lead\.name"[^>]*:color="lead\.color"[^>]*:icon="lead\.icon"/);
    expect(tpl).toMatch(/<ExpertAvatar[^>]*:name="m\.name"[^>]*:color="m\.color"[^>]*:icon="m\.icon"/);
  });

  it('管理员才渲染「编辑 / 删除」；普通成员只渲染「查看成员」展开只读名单（源码与纯函数双证）', () => {
    const gated = tpl.match(/<template v-if="canEdit">([\s\S]*?)<\/template>/);
    expect(gated, '编辑 / 删除必须包在 <template v-if="canEdit"> 里').not.toBeNull();
    expect(gated![1]).toContain("emit('edit', team)");
    expect(gated![1]).toContain("emit('delete', team)");
    expect(gated![1]).toContain('编辑');
    expect(gated![1]).toContain('删除');
    const rest = tpl.replace(gated![0], '');
    expect(rest).not.toContain("emit('edit'");
    expect(rest).not.toContain("emit('delete'");
    expect(rest).not.toMatch(/>\s*编辑\s*</);
    expect(rest).not.toMatch(/>\s*删除\s*</);
    expect(tpl).toMatch(/v-else[\s\S]{0,200}查看成员/);
    expect(tpl).toMatch(/v-if="!canEdit && expanded"[\s\S]{0,320}v-for="p in people"/);
    // 纯函数口径：成员视角原因是「暂不可用，请联系管理员」，管理员是逐条 warnings
    const bad = team({ available: false, warnings: ['成员「制度问答」已停用，开团前请替换或重新启用'] });
    expect(teamUnavailableReasons(bad, false)).toEqual(['暂不可用，请联系管理员']);
    expect(teamUnavailableReasons(bad, true)).toEqual(['成员「制度问答」已停用，开团前请替换或重新启用']);
  });

  it('不可用原因渲染 warnings（管理员）/ 成员兜底文案，且文字换行不溢出', () => {
    expect(tpl).toContain('v-if="!available"');
    expect(tpl).toContain('v-for="(w, i) in reasonLines"');
    expect(CARD).toContain('teamUnavailableReasons(props.team, props.canEdit === true)');
    expect(CARD).toMatch(/\.et-warn-row\s*\{[^}]*overflow-wrap:\s*anywhere/);
  });
});

/* ===================== TeamFormDialog 源码守卫 ===================== */

describe('TeamFormDialog · 字段 / 只提交共享专家 / 1–4 成员校验', () => {
  const tpl = tplOf(DIALOG);

  it('el-dialog 白底轻分隔去标题分隔线；字段名称 / 简介 / 主理人 / 成员与底部说明、按钮齐全', () => {
    expect(tpl).toMatch(/<el-dialog[\s\S]{0,260}class="et-dialog"/);
    expect(DIALOG).toContain('.et-dialog .el-dialog__header');
    expect(DIALOG).toMatch(/\.et-dialog \.el-dialog__header\s*\{[^}]*border-bottom:\s*0/);
    expect(tpl).toContain('v-model="name"');
    expect(tpl).toContain(':maxlength="TEAM_NAME_MAX"');
    expect(tpl).toContain('v-model="description"');
    expect(tpl).toContain(':maxlength="TEAM_DESC_MAX"');
    expect(tpl).toContain('主理人');
    expect(tpl).toContain('成员 {{ selectedIds.length }} / {{ TEAM_MEMBER_MAX }}');
    expect(tpl).toContain('memberSummary(m)');
    expect(tpl).toContain('保留自己已审核的专家配置，主理人不能加权');
    expect(tpl).toContain('取消');
    expect(tpl).toContain('保存专家团');
    expect(tpl).toContain(':title="isEdit ? \'编辑专家团\' : \'新建专家团\'"');
  });

  it('主理人只列可用专家；成员候选仍列出停用项但禁用并标「已停用」', () => {
    expect(DIALOG).toContain('const leadOptionsList = computed(() => leadOptions(expertOptions.value));');
    expect(tpl).toMatch(/v-for="e in leadOptionsList"/);
    expect(tpl).toMatch(/v-for="e in addableList"[\s\S]{0,200}:disabled="!e\.available"/);
    expect(tpl).toContain('memberOptionLabel(e)');
    expect(tpl).toContain("{{ m.unavailableReason || '已停用' }}");
    expect(tpl).toMatch(/v-if="!m\.available" class="et-tag-warn"/);
  });

  it('保存调用契约 validateTeamForm + 可用性校验 + 只提交可用共享专家', () => {
    const save = fnBody(DIALOG, 'async function onSave(');
    expect(save).toContain('validateTeamForm(form)');
    expect(save).toContain('validateTeamExperts(form, expertById.value)');
    expect(save).toContain('buildTeamBo(form, expertById.value)');
    expect(save).toContain('createExpertTeam(bo)');
    expect(save).toContain('updateExpertTeam(String(props.team.id), bo)');
    expect(save).toContain("ElMessage.success('专家团已保存')");
    expect(save).toContain("emit('saved')");
    expect(save).toContain("expertTeamErrorMessage(e, '保存失败，请稍后重试')");
    expect(DIALOG).toContain('listAvailableExpertsForTeam()');
    expect(DIALOG).toContain('unwrapAvailableExperts(res)');
    expect(DIALOG).not.toMatch(/from 'axios'|axios\./);
    // 每位成员摘要行 + 移除
    expect(tpl).toMatch(/v-for="m in selectedMembers"[\s\S]{0,700}memberSummary\(m\)/);
    expect(tpl).toContain('@click="removeMember(m.id)"');
  });

  it('编辑回填名称 / 简介 / 主理人 / 成员；成员上限 4 防超选', () => {
    const init = fnBody(DIALOG, 'function initForm(');
    expect(init).toContain('props.team.name');
    expect(init).toContain('props.team.description');
    expect(init).toContain('props.team.leadExpertId');
    expect(init).toContain('props.team.members');
    expect(DIALOG).toContain('watch(');
    expect(DIALOG).toContain('if (!open) return;');
    expect(DIALOG).toContain('initForm();');
    expect(DIALOG).toContain('void loadExperts();');
    const add = fnBody(DIALOG, 'function onAddMember(');
    expect(add).toContain('selectedIds.value.length >= TEAM_MEMBER_MAX');
    expect(add).toContain("errorText.value = `成员最多 ${TEAM_MEMBER_MAX} 位`");
    expect(tpl).toMatch(/:disabled="[^"]*selectedIds\.length >= TEAM_MEMBER_MAX/);
    // 加完成员后重建 select：否则被移除的已选项让浏览器回落到首个候选项，看起来像「没加进去」
    expect(tpl).toContain(':key="\'add-\' + selectedIds.length"');
  });

  it('布局：1440 名称列 220px、简介放宽；390 单列不横溢', () => {
    expect(DIALOG).toMatch(/\.et-form-grid\s*\{[^}]*grid-template-columns:\s*220px minmax\(0, 1fr\)/);
    expect(DIALOG).toMatch(/@media \(max-width: 767px\)\s*\{[\s\S]{0,120}\.et-form-grid\s*\{\s*grid-template-columns:\s*1fr;/);
    expect(DIALOG).toMatch(/\.et-member-sum\s*\{[^}]*overflow-wrap:\s*anywhere/);
  });
});
