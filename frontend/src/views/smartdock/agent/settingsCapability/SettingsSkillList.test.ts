import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const FRONTEND = path.resolve(HERE, '../../../../..');
const read = (...parts: string[]) => fs.readFileSync(path.join(FRONTEND, ...parts), 'utf8');

const skeleton = () => read('src/views/smartdock/agent/SettingsAgentCapabilitySkeleton.vue');
const skillList = () => read('src/views/smartdock/agent/settingsCapability/SettingsSkillList.vue');

describe('设置页技能分节原生列表接线（Q3-1 / Q7-1）', () => {
  it('设置页仍由连字符占位组件承接三节，骨架改成原生清单宿主并挂上三个新列表', () => {
    const settings = read('src/views/smartdock/agent/settings.vue');
    expect(settings).toContain('<SettingsAgentCapabilitySkeleton :section="agentCapSection" :scope="scope" :scope-epoch="scopeEpoch" />');
    const src = skeleton();
    expect(src).toContain("import SettingsSkillList from './settingsCapability/SettingsSkillList.vue';");
    expect(src).toContain("import SettingsToolList from './settingsCapability/SettingsToolList.vue';");
    expect(src).toContain("import SettingsMcpList from './settingsCapability/SettingsMcpList.vue';");
    expect(src).toContain('v-if="section === \'skills\'"');
    expect(src).toContain(':rows="filteredSkills"');
    expect(src).toContain(':sources="librarySources"');
    expect(src).toContain(':policy="libraryPolicy"');
    expect(src).toContain(':can-manage="canManage"');
    expect(src).toContain(':can-edit-skills="canEditSkillPerm"');
    expect(src).toContain('@changed="load"');
    expect(src).toContain('<SettingsToolList v-show="listVisible && section === \'tools\'" :rows="filteredTools" />');
    expect(src).toContain('<SettingsMcpList');
    expect(src).toContain(':rows="filteredMcp"');
    // 工具栏按钮按权限与策略显隐（成员没有写按钮）；MCP 空态隐藏工具栏注册按钮，只留引导卡主按钮（2026-12-27 多审 P2-3）
    expect(src).toContain('v-if="canImportNow"');
    expect(src).toContain('v-if="canCreateNow"');
    expect(src).toContain("v-if=\"section === 'mcp' && canManage && totalCount > 0\"");
    expect(src).toContain('const canImportNow = computed(() => canImportSkills(libraryPolicy.value));');
    expect(src).toContain('const canCreateNow = computed(() => canEditSkillPerm.value);');
    // 底部计数与空态文案
    expect(src).toContain('{{ countText }}');
    expect(src).toContain('还没有可用的技能');
  });

  it('骨架沿用现有接口：目录 + 技能库可安装/来源/策略 + 管理员列表；不直接嵌入旧面板', () => {
    const src = skeleton();
    expect(src).toContain('getAssistantSkillCatalog({ silent: true })');
    expect(src).toContain('getAssistantSkillLibraryAvailable()');
    expect(src).toContain('getAssistantSkillLibrarySources()');
    expect(src).toContain('getAssistantSkillSelfInstallPolicy()');
    expect(src).toContain('listAssistantSkillsAdmin()');
    expect(src).toContain('normalizeSkillCatalog(payload)');
    expect(src).toContain('buildSkillRows({');
    expect(src).toContain('groupSkillRows');
    for (const panel of ['SkillLibrary.vue', 'SkillInstallPanel.vue', 'McpPanel.vue']) {
      expect(src).not.toContain(panel);
      expect(skillList()).not.toContain(panel);
    }
    expect(src).not.toContain('后续批次开放');
  });

  it('技能列表：启停/导入/新建三处写操作各走对应接口，权限不满足时不发请求', () => {
    const src = skillList();
    expect(src).toContain('toggleAssistantSkillLibrary({ skillId: row.id, enabled: next })');
    expect(src).toContain('saveAssistantSkillAdmin({');
    expect(src).toContain('disabled: next ? 0 : 1');
    expect(src).toContain('importAssistantSkillLibrary(form)');
    expect(src).toContain('getAssistantSkillDetailView(row.id)');
    expect(src).toContain('if (!props.canEditSkills) return;');
    expect(src).toContain('if (!canImport.value) return;');
    expect(src).toContain('defineExpose({ openImport, openCreate });');
  });

  it('技能列表：乐观开关走纯函数（失败回滚 + 行内报错），成功 emit changed 触发刷新', () => {
    const src = skillList();
    expect(src).toContain('runOptimisticToggle({');
    expect(src).toContain('refresh: async () => {');
    expect(src).toContain("emit('changed')");
    expect(src).toContain('rowErrors[row.key] = res.error');
    expect(src).toContain('role="alert"');
    // @changed="load" 必须真的挂在 <SettingsSkillList> 标签上（骨架里 MCP 列表也有同名字符串，整文件查找会误绿）
    const host = skeleton();
    const skillTag = host.match(/<SettingsSkillList\b[\s\S]*?\/>/)?.[0] ?? '';
    expect(skillTag).toContain(':rows="filteredSkills"');
    expect(skillTag).toContain('@changed="load"');
  });

  it('技能列表：导入/新建抽屉含必填校验、来源校验、200KB 提示与结果按 status 显示，不造假成功', () => {
    const src = skillList();
    expect(src).toContain('validateSkillImportInput(form)');
    expect(src).toContain('validateImportSource(form.source, props.sources, props.policy)');
    expect(src).toContain('describeLibraryActionResult(raw)');
    expect(src).toContain('validateSkillCreateInput(form)');
    expect(src).toContain('v-model="importForm.source"');
    expect(src).toContain('v-model="importForm.content"');
    expect(src).toContain('v-model="importForm.skillId"');
    expect(src).toContain('v-model="importForm.name"');
    expect(src).toContain('v-model="importForm.description"');
    expect(src).toContain('v-model="createForm.skillId"');
    expect(src).toContain('v-model="createForm.displayName"');
    expect(src).toContain('v-model="createForm.description"');
    expect(src).toContain('v-model="createForm.minRole"');
    expect(src).toContain('v-model="createForm.body"');
    expect(src).toContain('200KB');
    expect(src).toContain('importResult.text');
    expect(src).toContain('createError');
  });

  it('技能列表：分组列表 + 详情抽屉只读可见；?skill= 深链只打开一次', () => {
    const src = skillList();
    expect(src).toContain('groupSkillRows(props.rows)');
    expect(src).toContain('CapabilityDetailDrawer');
    expect(src).toContain('route.query.skill');
    expect(src).toContain('deepHandled');
    expect(src).toContain('v-if="canEditSkills && row.toggleMode !== \'none\'"');
    expect(src).toContain('row.toggleBlockedReason');
    expect(src).toContain('getAssistantSkillDetailView(row.id)');
    expect(src).toContain('技能尚未安装');
  });

  it('技能说明改由后端 summary 提供，不再按技能 id 写死展示对照表', () => {
    const src = skillList();
    expect(src).not.toContain('SKILL_DISPLAY_DESC');
    expect(src).not.toContain('skillDisplayDesc');
    expect(src).not.toContain('读写表格（.xlsx），公式重算与数据整理');
    expect(src).toContain('row.summary || skillDescText(row.description)');
    expect(src).toContain('detail.summary || skillDescText(detail.description)');
  });

  it('内置通用技能组：标题计数、组说明、默认 5 行、只读脚注与展开/收起按钮（Q3-1 / Q8-1）', () => {
    const src = skillList();
    expect(src).toContain("g.key === 'general'");
    // DSFlash D-13：去作用域词（不写「租户」），说明改任务语言
    expect(src).toContain('来自 MIT 许可的开源技能，随应用版本升级；不能改正文，只能停用和调最低角色。');
    expect(src).toContain('只读 · 升级由应用版本带来，无需逐个安装');
    expect(src).not.toContain('租户');
    expect(src).toContain('查看其余');
    expect(src).toContain('收起');
    expect(src).toContain('type="button"');
    expect(src).toContain('min-height: 44px');
    expect(src).toContain('GENERAL_PREVIEW_COUNT = 5');
  });

  it('Q5-1 成员详情：顶部一次原因、用途、开放对象与可折叠的「查看技能正文」', () => {
    const src = skillList();
    // 顶部一条原因横幅，不再在元标签和 dl 里重复「暂不可用」与「谁能用」
    expect(src).toContain('class="cap-detail-reason"');
    expect(src).toContain('detail.disabledReason');
    expect(src).toContain('<dt>用途</dt>');
    expect(src).toContain('<dt>开放对象</dt>');
    expect(src).toContain('skillOpenToText(detail.minRole)');
    expect(src).not.toContain('<dt>谁能用</dt>');
    expect(src).not.toContain('<dt>可用性</dt>');
    expect(src).not.toContain('暂不可用：${');
    // 正文折叠按钮：原生 button + aria-expanded / aria-controls，完整正文仍在
    expect(src).toContain('查看技能正文');
    expect(src).toContain('收起技能正文');
    expect(src).toContain(":aria-expanded=\"detailBodyOpen ? 'true' : 'false'\"");
    expect(src).toContain('aria-controls="cap-skill-detail-body"');
    expect(src).toContain('id="cap-skill-detail-body"');
    expect(src).toContain("detailBody || '这个技能还没有填写正文。'");
    // 权限与原有写操作/开关/footer 保持
    expect(src).toContain("canEditSkills && detail.toggleMode !== 'none'");
  });
});
