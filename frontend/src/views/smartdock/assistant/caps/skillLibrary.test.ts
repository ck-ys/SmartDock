import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import {
  DOC_SKILLS,
  NOT_PORTED_REASON,
  NOT_PORTED_VIEWERS,
  SKILL_ROLE_LABEL,
  canShowSelfInstallEntry,
  docSkillAttrText,
  docSkillMeta,
  extractLibraryMeta,
  isExternalImportEnabled,
  isSelfInstallEnabled,
  isSourceAllowed,
  needsApproval,
  normalizeAvailableSkills,
  normalizePendingRequests,
  normalizeSelfInstallPolicy,
  normalizeSkillAudit,
  normalizeSources,
  notPortedViewer,
  parseSkillMarkdown,
  skillRoleLabel,
  validateSkillImportForm
} from './skillLibrary';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');

describe('Q14 文档技能与查看器口径', () => {
  it('4 个文档技能以板图注显示名为准，脚本/参考属性按实物如实标注', () => {
    expect(DOC_SKILLS.map((s) => s.id)).toEqual(['docx', 'pdf', 'pptx', 'xlsx']);
    expect(DOC_SKILLS.map((s) => s.name)).toEqual(['文档（Word）', 'PDF', '演示文稿（PPT）', '表格（Excel）']);
    expect(DOC_SKILLS.map((s) => s.fileCount)).toEqual([42, 41, 4, 27]);
    expect(DOC_SKILLS.find((s) => s.id === 'docx')).toMatchObject({ hasScripts: true, hasReferences: true });
    expect(DOC_SKILLS.find((s) => s.id === 'pdf')).toMatchObject({ hasScripts: true, hasReferences: true });
    expect(DOC_SKILLS.find((s) => s.id === 'pptx')).toMatchObject({ hasScripts: false, hasReferences: false });
    expect(DOC_SKILLS.find((s) => s.id === 'xlsx')).toMatchObject({ hasScripts: true, hasReferences: false });
    for (const s of DOC_SKILLS) {
      expect(s.description.trim().length).toBeGreaterThan(0);
    }
    expect(docSkillMeta('docx')?.name).toBe('文档（Word）');
    expect(docSkillMeta('unknown')).toBeNull();
  });

  it('文档技能徽标如实拼接：缺参考不写含参考，pptx 不写含脚本', () => {
    expect(docSkillAttrText(docSkillMeta('docx')!)).toBe('含脚本 · 含参考');
    expect(docSkillAttrText(docSkillMeta('pdf')!)).toBe('含脚本 · 含参考');
    expect(docSkillAttrText(docSkillMeta('xlsx')!)).toBe('含脚本');
    expect(docSkillAttrText(docSkillMeta('pptx')!)).toBe('仅说明文档');
    expect(docSkillAttrText(docSkillMeta('xlsx')!)).not.toContain('参考');
    expect(docSkillAttrText(docSkillMeta('pptx')!)).not.toContain('脚本');
  });

  // 2026-12-27 对齐 ZCode 工作包 B（Q3-5）：原因常量改「暂未提供」，占位卡折成一行说明；显示名与不提供安装不变
  it('4 个查看器使用板图注同款显示名，显式标「暂未提供」且不提供安装', () => {
    expect(NOT_PORTED_VIEWERS.map((v) => v.id)).toEqual(['docx-viewer', 'pdf-viewer', 'pptx-viewer', 'xlsx-viewer']);
    expect(NOT_PORTED_VIEWERS.map((v) => v.name)).toEqual([
      'Word 查看器（docx-viewer）',
      'PDF 查看器（pdf-viewer）',
      'PPT 查看器（pptx-viewer）',
      '表格查看器（xlsx-viewer）'
    ]);
    for (const v of NOT_PORTED_VIEWERS) {
      expect(v.reason).toBe('暂未提供');
      expect(v.detail).toContain('宿主');
    }
    expect(NOT_PORTED_REASON).toBe('暂未提供');
    expect(notPortedViewer('pdf-viewer')?.reason).toBe('暂未提供');
    expect(notPortedViewer('docx')).toBeNull();
  });

  it('技能「谁能用」三档人话标签不再出现「发布人及以上」', () => {
    expect(SKILL_ROLE_LABEL).toEqual({ member: '成员可用', publisher: '发布人可用', admin: '仅管理员' });
    expect(skillRoleLabel('member')).toBe('成员可用');
    expect(skillRoleLabel('publisher')).toBe('发布人可用');
    expect(skillRoleLabel('admin')).toBe('仅管理员');
    expect(skillRoleLabel('unknown')).toBe('成员可用');
    expect(Object.values(SKILL_ROLE_LABEL).join(' ')).not.toContain('发布人及以上');
  });
});

describe('Q16 技能库接口归一化与校验', () => {
  it('normalizeSources：数组 / 对象包装 / 字符串都归一', () => {
    expect(normalizeSources([{ sourceId: 'official', name: '官方市场', description: '平台维护', official: true }, { id: 'team', label: '团队源' }])).toEqual([
      { sourceId: 'official', name: '官方市场', description: '平台维护', enabled: true, official: true },
      { sourceId: 'team', name: '团队源', description: '', enabled: true, official: false }
    ]);
    expect(normalizeSources({ sources: ['official', { sourceId: 'disabled-src', enabled: false }] })).toEqual([
      { sourceId: 'official', name: 'official', description: '', enabled: true, official: false },
      { sourceId: 'disabled-src', name: 'disabled-src', description: '', enabled: false, official: false }
    ]);
  });

  it('normalizeAvailableSkills：脚本/参考/资源/连接器/MCP 任一存在都需审批；纯提示词免审', () => {
    const rows = normalizeAvailableSkills({
      available: [
        { skillId: 'template-dashboard', name: '数据看板模板', description: '纯提示词', sourceId: 'official' },
        { skillId: 'docx', name: '文档', description: '含脚本', sourceId: 'team', hasScripts: true, version: '1.0.0', sha256: 'abc' },
        { skillId: 'conn', name: '连接器', description: '接外部', sourceId: 'team', hasConnector: true, hasMcp: true },
        { skillId: 'asset-pack', name: '素材包', sourceId: 'official', assets: ['a.png'], references: ['ref.md'] }
      ]
    });
    expect(rows.map((r) => r.skillId)).toEqual(['template-dashboard', 'docx', 'conn', 'asset-pack']);
    expect(rows[0].needsApproval).toBe(false);
    expect(needsApproval(rows[0])).toBe(false);
    expect(rows[1]).toMatchObject({ hasScripts: true, hasReferences: false, needsApproval: true, version: '1.0.0', sha256: 'abc' });
    expect(rows[2]).toMatchObject({ hasConnector: true, hasMcp: true, needsApproval: true });
    expect(rows[3]).toMatchObject({ hasAssets: true, hasReferences: true, needsApproval: true });
    expect(normalizeAvailableSkills(null)).toEqual([]);
  });

  it('normalizePendingRequests / normalizeSkillAudit 保留审批与审计字段', () => {
    const pending = normalizePendingRequests({
      pending: [{ requestId: 'r1', skillId: 'docx', name: '文档', source: 'official', version: '1.2.0', sha256: 'deadbeef', requestedBy: '成员甲', requestedAt: '2026-12-16 10:00' }]
    });
    expect(pending).toEqual([
      {
        requestId: 'r1',
        skillId: 'docx',
        name: '文档',
        description: '',
        source: 'official',
        version: '1.2.0',
        sha256: 'deadbeef',
        requestedBy: '成员甲',
        requestedAt: '2026-12-16 10:00',
        riskNote: ''
      }
    ]);
    const audit = normalizeSkillAudit({
      audit: [{ id: 'a1', action: 'install', skillId: 'docx', name: '文档', operator: '成员甲', source: 'official', version: '1.2.0', sha256: 'deadbeef', createTime: '2026-12-16 10:01' }]
    });
    expect(audit[0]).toMatchObject({
      id: 'a1',
      action: 'install',
      skillId: 'docx',
      operator: '成员甲',
      source: 'official',
      version: '1.2.0',
      sha256: 'deadbeef',
      time: '2026-12-16 10:01'
    });
  });

  it('normalizeSelfInstallPolicy：默认允许自助，白名单为空=全部启用来源；可关闭/限来源；兼容后端 enabled/allowImport', () => {
    expect(normalizeSelfInstallPolicy(null)).toEqual({ allowSelfInstall: true, allowedSourceIds: [], disableExternalImport: false });
    expect(normalizeSelfInstallPolicy({ allowSelfInstall: false, allowedSourceIds: ['official'], disableExternalImport: true })).toEqual({
      allowSelfInstall: false,
      allowedSourceIds: ['official'],
      disableExternalImport: true
    });
    expect(normalizeSelfInstallPolicy({ enabled: false, allowImport: true, allowedSourceIds: ['official'] })).toEqual({
      allowSelfInstall: false,
      allowedSourceIds: ['official'],
      disableExternalImport: false
    });
    expect(normalizeSelfInstallPolicy({ enabled: true, allowImport: false, allowedSourceIds: ['official'] })).toEqual({
      allowSelfInstall: true,
      allowedSourceIds: ['official'],
      disableExternalImport: true
    });
    expect(normalizeSelfInstallPolicy({ allowImport: false })).toEqual({
      allowSelfInstall: true,
      allowedSourceIds: [],
      disableExternalImport: true
    });
    expect(normalizeSelfInstallPolicy({ sourceWhitelist: [{ sourceId: 'team' }] }).allowedSourceIds).toEqual(['team']);
    const policy = normalizeSelfInstallPolicy({ allowSelfInstall: true, allowedSourceIds: ['official'] });
    expect(isSourceAllowed(policy, 'official')).toBe(true);
    expect(isSourceAllowed(policy, 'team')).toBe(false);
    const all = normalizeSelfInstallPolicy({ allowSelfInstall: true, allowedSourceIds: [] });
    expect(isSourceAllowed(all, 'anything')).toBe(true);
  });

  it('自助安装策略门控：成员在 allowSelfInstall=false 时入口隐藏且安装/导入都不可用；外部导入受 disableExternalImport 约束', () => {
    expect(isSelfInstallEnabled({ allowSelfInstall: false })).toBe(false);
    expect(isSelfInstallEnabled({ allowSelfInstall: true })).toBe(true);
    expect(canShowSelfInstallEntry(false, { allowSelfInstall: false })).toBe(false);
    expect(canShowSelfInstallEntry(false, { allowSelfInstall: true })).toBe(true);
    expect(canShowSelfInstallEntry(true, { allowSelfInstall: false })).toBe(true);
    expect(isExternalImportEnabled({ allowSelfInstall: true, disableExternalImport: false })).toBe(true);
    expect(isExternalImportEnabled({ allowSelfInstall: true, disableExternalImport: true })).toBe(false);
    expect(isExternalImportEnabled({ allowSelfInstall: false, disableExternalImport: false })).toBe(false);
  });

  it('extractLibraryMeta 兼容接口把审批/审计/策略挂在列表返回里', () => {
    const meta = extractLibraryMeta({ sources: [], pendingRequests: [{ requestId: 'r' }], audit: [{ skillId: 's' }], policy: { allowSelfInstall: false } });
    expect(meta).toEqual({ pending: [{ requestId: 'r' }], audit: [{ skillId: 's' }], policy: { allowSelfInstall: false } });
    expect(extractLibraryMeta([])).toEqual({ pending: [], audit: [], policy: null });
  });

  it('validateSkillImportForm：ID 格式 / 描述 / 正文 200KB 上限 / 来源必填', () => {
    const base = { skillId: 'weekly-report', name: '写周报', description: '把本周进展整理成周报', content: '---\nname: weekly-report\n---\n正文', source: 'external' };
    expect(validateSkillImportForm(base)).toBeNull();
    expect(validateSkillImportForm({ ...base, skillId: 'Bad ID' })).toContain('技能标识');
    expect(validateSkillImportForm({ ...base, skillId: '' })).toContain('技能标识');
    expect(validateSkillImportForm({ ...base, name: '  ' })).toContain('技能名');
    expect(validateSkillImportForm({ ...base, description: '' })).toContain('一句话说明');
    expect(validateSkillImportForm({ ...base, content: '' })).toContain('正文');
    expect(validateSkillImportForm({ ...base, content: 'x'.repeat(200 * 1024 + 1) })).toContain('200KB');
    expect(validateSkillImportForm({ ...base, source: '' })).toContain('来源');
  });

  it('validateSkillImportForm：技能名超过 32 字报错，32 字恰好通过（按字符数）', () => {
    const base = { skillId: 'weekly-report', name: '写周报', description: '把本周进展整理成周报', content: '---\nname: weekly-report\n---\n正文', source: 'external' };
    expect(validateSkillImportForm({ ...base, name: '字'.repeat(32) })).toBeNull();
    expect(validateSkillImportForm({ ...base, name: '  ' + '字'.repeat(32) + '  ' })).toBeNull();
    const tooLong = validateSkillImportForm({ ...base, name: '字'.repeat(33) });
    expect(tooLong).toContain('技能名');
    expect(tooLong).toContain('32');
  });

  it('parseSkillMarkdown：解析 frontmatter 的 id/name/description', () => {
    const content = ['---', 'name: docx', 'title: 文档（Word）', 'description: 生成与修改 Word 文档', '---', '正文'].join('\n');
    expect(parseSkillMarkdown(content)).toEqual({ skillId: 'docx', name: '文档（Word）', description: '生成与修改 Word 文档' });
    expect(parseSkillMarkdown('没有 frontmatter')).toEqual({});
  });
});

describe('Q14/Q16 页面接线与 API 契约', () => {
  const library = read('./SkillLibrary.vue');
  const caps = read('./index.vue');
  const panel = read('./SkillInstallPanel.vue');
  const api = fs.readFileSync(path.resolve(HERE, '../../../../api/smartdock/assistant/skillLibrary.ts'), 'utf8');

  it('技能库展示 4 个文档技能 + 4 个查看器折成一行「暂未提供」说明 + 如实脚本/参考徽标 + 模块未开原因', () => {
    expect(library).toContain('DOC_SKILLS');
    expect(library).toContain('NOT_PORTED_VIEWERS');
    expect(library).toContain('NOT_PORTED_REASON');
    expect(library).toContain('docSkillAttrText(d)');
    expect(library).not.toContain('含脚本/参考');
    expect(caps).toContain('docSkillAttrText(d)');
    expect(caps).not.toContain('含脚本/参考');
    expect(library).toContain('rowUnavailable(row.skillId)');
    expect(library).toContain('rowDisabledReason(row.skillId)');
  });

  it('页面接入成员自助安装面板与管理员治理入口', () => {
    expect(library).toContain('SkillInstallPanel');
    expect(panel).toContain('安装技能');
    expect(panel).toContain('从外部导入');
    expect(panel).toContain('新建技能（$skill-creator）');
    expect(panel).toContain('待管理员审批');
    expect(panel).toContain('允许成员自助安装');
    expect(panel).toContain('来源白名单');
    expect(panel).toContain('安装与启停记录');
    // D-13：界面不展示 sha256 内部字段（只展示操作人 / 来源 / 版本 / 时间）
    expect(panel).not.toContain('sha256');
    expect(panel).toContain('operator');
    expect(caps).toContain('SkillInstallPanel');
  });

  it('G-04 成员自助安装入口与安装列表受 allowSelfInstall 控制，外部导入受 disableExternalImport 门控', () => {
    expect(panel).toContain('canShowSelfInstallEntry');
    expect(panel).toContain('isSelfInstallEnabled');
    expect(panel).toContain('isExternalImportEnabled');
    expect(panel).toContain('showInstallEntry');
    expect(panel).toContain('selfInstallEnabled');
    expect(panel).toContain('v-if="showInstallEntry && selfInstallEnabled"');
    expect(panel).toContain('v-if="installOpen && showInstallEntry && selfInstallEnabled"');
    expect(panel).toContain('管理员已关闭成员自助安装');
    const openImportFn = panel.slice(panel.indexOf('function openImport()'), panel.indexOf('function onParseMarkdown()'));
    expect(openImportFn).toContain('isSelfInstallEnabled(policy.value)');
    expect(openImportFn).toContain('isExternalImportEnabled(policy.value)');
    const onImportFn = panel.slice(panel.indexOf('async function onImport()'), panel.indexOf('function goSkillCreator()'));
    expect(onImportFn).toContain('isExternalImportEnabled(policy.value)');
    expect(onImportFn).toContain('ElMessage.warning');
  });

  it('SkillInstallPanel 删掉空 watch（canManage 只影响模板渲染），不再导入未用的 watch', () => {
    expect(panel).not.toMatch(/watch\(\s*\(\) => props\.canManage/);
    expect(panel).not.toMatch(/import \{[^}]*\bwatch\b[^}]*\} from 'vue'/);
    expect(panel).toMatch(/import \{ computed, onMounted, reactive, ref \} from 'vue';/);
  });

  it('策略保存契约兼容后端 PolicyVo/PolicyBo（enabled / allowImport），避免开关写入被忽略', () => {
    const saveFn = api.slice(api.indexOf('export function saveAssistantSkillSelfInstallPolicy'));
    expect(saveFn).toContain('enabled:');
    expect(saveFn).toContain('allowImport:');
    expect(saveFn).toContain('allowSelfInstall');
    expect(saveFn).toContain('disableExternalImport');
    expect(saveFn).toContain('allowedSourceIds');
  });

  it('API 封装覆盖固定契约的 8 个端点（全部走 utils/request）', () => {
    expect(api).toContain("from '@/utils/request'");
    for (const ep of [
      '/assistant/skill/library/sources',
      '/assistant/skill/library/available',
      '/assistant/skill/library/install',
      '/assistant/skill/library/import',
      '/assistant/skill/library/approve',
      '/assistant/skill/library/uninstall',
      '/assistant/skill/library/toggle',
      '/assistant/skill/library/self-install-policy'
    ]) {
      expect(api, `缺少端点 ${ep}`).toContain(ep);
    }
    for (const fn of [
      'getAssistantSkillLibrarySources',
      'getAssistantSkillLibraryAvailable',
      'installAssistantSkillLibrary',
      'importAssistantSkillLibrary',
      'approveAssistantSkillLibrary',
      'uninstallAssistantSkillLibrary',
      'toggleAssistantSkillLibrary',
      'getAssistantSkillSelfInstallPolicy',
      'saveAssistantSkillSelfInstallPolicy'
    ]) {
      expect(api, `缺少 API 函数 ${fn}`).toContain(fn);
    }
  });
});
