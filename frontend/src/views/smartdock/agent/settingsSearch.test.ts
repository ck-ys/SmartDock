import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { filterSettingsSearch, SETTINGS_SECTION_LABEL, SETTINGS_SEARCH_INDEX } from './settingsSearch';

const HERE = path.dirname(fileURLToPath(import.meta.url));

describe('设置页搜索索引', () => {
  it('空查询返回全部，且 id 唯一', () => {
    const all = filterSettingsSearch('   ');
    expect(all.length).toBe(SETTINGS_SEARCH_INDEX.length);
    const ids = all.map((e) => e.id);
    expect(new Set(ids).size).toBe(ids.length);
  });

  it('回答偏好进入搜索：按标题/说明/人设关键词命中', () => {
    expect(filterSettingsSearch('回答偏好').map((e) => e.id)).toContain('answer-preference');
    expect(filterSettingsSearch('人设').map((e) => e.id)).toContain('answer-preference');
    expect(filterSettingsSearch('语气 格式').map((e) => e.id)).toContain('answer-preference');
  });

  it('按标题命中并保持索引顺序', () => {
    const hits = filterSettingsSearch('发送');
    expect(hits[0].id).toBe('send-key');
    expect(hits.some((h) => h.id === 'send-key')).toBe(true);
  });

  it('按说明与关键词命中，且不区分大小写', () => {
    expect(filterSettingsSearch('动画').map((e) => e.id)).toContain('motion');
    expect(filterSettingsSearch('DARK').map((e) => e.id)).toContain('theme-mode');
    expect(filterSettingsSearch('企业后台').map((e) => e.id)).toContain('theme-mode');
    expect(filterSettingsSearch('5 套').map((e) => e.id)).toContain('theme-mode');
    expect(filterSettingsSearch('方案三').map((e) => e.id)).toContain('theme-mode');
    expect(filterSettingsSearch('纸墨').map((e) => e.id)).toContain('theme-mode');
    expect(filterSettingsSearch('冷白').map((e) => e.id)).toContain('theme-mode');
    expect(filterSettingsSearch('默认密码').map((e) => e.id)).toContain('default-pwd-reminder');
    expect(filterSettingsSearch('mcp').map((e) => e.id)).toContain('cap-mcp');
    expect(filterSettingsSearch('记忆 条数').map((e) => e.id)).toContain('memory-usage');
    expect(filterSettingsSearch('沙箱').map((e) => e.id)).toContain('cap-runtime');
    expect(filterSettingsSearch('过程明细').map((e) => e.id)).toContain('tools-open');
  });

  it('外观主题条目与 5 张主题卡口径一致：新描述 + 5 套关键词，不再写旧三选一', () => {
    const entry = SETTINGS_SEARCH_INDEX.find((e) => e.id === 'theme-mode');
    expect(entry?.section).toBe('appearance');
    expect(entry?.title).toBe('主题');
    expect(entry?.desc).toBe('5 套工作台外观主题，只保存本机；企业后台与登录页不跟随');
    for (const kw of ['theme', '主题', '外观', '深色', '浅色', 'dark', 'light', 'zcode', '原版', '方案一', '方案二', '方案三', '纸墨', '冷白']) {
      expect(entry?.keywords ?? '').toContain(kw);
    }
    expect(entry?.desc).not.toContain('跟随系统');
    expect(entry?.keywords).not.toContain('跟随系统');
  });

  it('无匹配返回空数组；全部入口都在设置壳内分节，不再有离开设置壳的外链', () => {
    expect(filterSettingsSearch('不存在的设置xyz')).toEqual([]);
    expect(SETTINGS_SEARCH_INDEX.every((e) => !('to' in e))).toBe(true);
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'deployment-mode')?.section).toBe('deployment');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-subagents')?.section).toBe('subagents');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-behavior')?.section).toBe('behavior');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-skills')?.section).toBe('skills');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-tools')?.section).toBe('tools');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-mcp')?.section).toBe('mcp');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-knowledge')?.section).toBe('knowledge');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-audit')?.section).toBe('audit');
    expect(SETTINGS_SEARCH_INDEX.find((e) => e.id === 'cap-runtime')?.section).toBe('runtime');
  });

  it('知识库进入搜索：按标题/关键词命中，标签齐备', () => {
    expect(filterSettingsSearch('知识库').map((e) => e.id)).toContain('cap-knowledge');
    expect(filterSettingsSearch('WeKnora').map((e) => e.id)).toContain('cap-knowledge');
    expect(filterSettingsSearch('文档 上传').map((e) => e.id)).toContain('cap-knowledge');
    expect(SETTINGS_SECTION_LABEL.knowledge).toBe('知识库');
  });

  it('子智能体与行为与工具进入搜索：按标题/关键词命中，标签齐备', () => {
    expect(filterSettingsSearch('子智能体').map((e) => e.id)).toContain('cap-subagents');
    expect(filterSettingsSearch('后台运行').map((e) => e.id)).toContain('cap-behavior');
    expect(filterSettingsSearch('联网 用量').map((e) => e.id)).toContain('cap-behavior');
    expect(SETTINGS_SECTION_LABEL.subagents).toBe('子智能体');
    expect(SETTINGS_SECTION_LABEL.behavior).toBe('行为与工具');
  });

  it('死 link 分节 / label / 外链字段已清理', () => {
    const source = fs.readFileSync(path.join(HERE, 'settingsSearch.ts'), 'utf8');
    expect(source).not.toContain("| 'link'");
    expect(source).not.toContain("link: '能力中心'");
    expect(source).not.toContain('to?: string');
    expect(Object.keys(SETTINGS_SECTION_LABEL)).not.toContain('link');
    expect(SETTINGS_SEARCH_INDEX.some((e) => (e.section as string) === 'link')).toBe(false);
  });

  it('设置壳只读技能分节支持 ?skill= 深链选中与详情', () => {
    const cap = fs.readFileSync(path.join(HERE, 'SettingsCapabilityPanel.vue'), 'utf8');
    expect(cap).toContain("import { useRoute } from 'vue-router'");
    expect(cap).toContain('route.query.skill');
    expect(cap).toContain('function deepSkillId()');
    expect(cap).toContain('async function openReadSkill(');
    expect(cap).toContain('getAssistantSkillDetailView(');
    expect(cap).toContain('normalizeSkillDetail(');
    expect(cap).toContain('const readSkillId = ref');
    expect(cap).toContain('readSkillId === s.id');
    expect(cap).toContain('v-if="readSkill"');
    expect(cap).toContain('void openReadSkill(prefer)');
  });

  it('搜索按权限过滤：无审计权限不显示审计；环境页隐藏时不显示环境', () => {
    const ids = filterSettingsSearch('', SETTINGS_SEARCH_INDEX, { canAudit: false, runtimeAccess: 'hidden' }).map((e) => e.id);
    expect(ids).not.toContain('cap-audit');
    expect(ids).not.toContain('cap-runtime');
    expect(ids).toContain('deployment-mode');
    const member = filterSettingsSearch('', SETTINGS_SEARCH_INDEX, { canAudit: true, runtimeAccess: 'readonly' }).map((e) => e.id);
    expect(member).toContain('cap-audit');
    expect(member).toContain('cap-runtime');
  });

  it('Q4-1 有意变更：模型设置是真实可进分节，普通成员（canManageModels=false）搜「模型」也能定位到 model-settings', () => {
    const memberAll = filterSettingsSearch('', SETTINGS_SEARCH_INDEX, { canManageModels: false });
    expect(memberAll.some((e) => e.id === 'model-settings' && e.section === 'model')).toBe(true);
    expect(filterSettingsSearch('模型', SETTINGS_SEARCH_INDEX, { canManageModels: false }).map((e) => e.id)).toContain('model-settings');
    expect(filterSettingsSearch('模型设置', SETTINGS_SEARCH_INDEX, { canManageModels: false }).map((e) => e.id)).toContain('model-settings');
    expect(filterSettingsSearch('', SETTINGS_SEARCH_INDEX, { canManageModels: true }).map((e) => e.id)).toContain('model-settings');
  });

  it('每个本页设置项在设置页/内嵌能力面板里都有 data-set-row 锚点（搜索定位不许落空）', () => {
    const source = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    const capSource = fs.readFileSync(path.join(HERE, 'SettingsCapabilityPanel.vue'), 'utf8');
    // 2026-12-27 对齐 ZCode 板 Q8：分享管理是内嵌面板，锚点在 MySharesPanel.vue 根元素上
    const sharesSource = fs.readFileSync(path.join(HERE, 'share/MySharesPanel.vue'), 'utf8');
    const hasAnchor = (id: string) => {
      if (id === 'cap-skills' || id === 'cap-tools' || id === 'cap-mcp') {
        // 智能体六项小样：技能 / 工具 / MCP 由设置页动态锚点定位（settings.vue 的 section 分支）
        return source.includes(':data-set-row="`cap-${agentCapSection}`"');
      }
      if (id === 'cap-audit') {
        return capSource.includes('const anchorId = computed(() => `cap-${props.section}`)') && capSource.includes(':data-set-row="anchorId"');
      }
      if (id === 'cap-runtime') return source.includes('data-set-row="cap-runtime"');
      if (id === 'my-shares') return sharesSource.includes('data-set-row="my-shares"');
      return source.includes(`data-set-row="${id}"`);
    };
    const missing = SETTINGS_SEARCH_INDEX.filter((e) => !hasAnchor(e.id)).map((e) => e.id);
    expect(missing).toEqual([]);
  });

  it('部署形态不回设置左栏：左栏分个人 / 工作区 / 智能体三组（Q4-1），旧管理分节 deployment 不回左栏', () => {
    const source = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    expect(source).not.toContain("section: 'deployment'");
    expect(source).not.toContain("to: '/agent/deployment'");
    expect(source).toContain('buildSettingsNavGroups(');
    expect(source).toContain('v-for="g in navGroups"');
    expect(source).toContain('const next = resolveSettingsRouteSection(rawS)');
  });

  it('搜索入口与弹层已接线（按钮 + 弹层 + 定位高亮），并按权限过滤审计/环境（模型 Q4-1 起全员可见）', () => {
    const source = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    expect(source).toContain('class="set-search"');
    expect(source).toContain('class="ss-dialog"');
    expect(source).toContain('filterSettingsSearch(searchQuery.value');
    expect(source).toContain('canAudit: canAudit.value');
    expect(source).toContain('runtimeAccess: effectiveRuntimeAccess.value');
    expect(source).toMatch(
      /filterSettingsSearch\(searchQuery\.value, SETTINGS_SEARCH_INDEX, \{\s*canAudit: canAudit\.value,\s*\/\/[^\n]*\n\s*runtimeAccess: effectiveRuntimeAccess\.value === 'hidden' \? 'readonly' : effectiveRuntimeAccess\.value,\s*canManageModels: canManageModels\.value\s*\}\)/
    );
    expect(source).toContain('data-set-row');
    expect(source).toContain("classList.add('set-found')");
  });

  it('Q6-1 清空本机缓存进入搜索：缓存 / 清空 / 清空本机缓存都只命中同一行，分节为账号与安全', () => {
    for (const q of ['缓存', '清空', '清空本机缓存', '本机缓存', '清空 缓存', 'CACHE']) {
      const hits = filterSettingsSearch(q);
      expect(hits.map((e) => e.id)).toEqual(['clear-local-cache']);
      expect(hits[0].section).toBe('security');
      expect(hits[0].title).toBe('清空本机缓存');
      expect(hits[0].desc).toBe('定位到本机缓存设置，清空前仍需确认。');
      expect(SETTINGS_SECTION_LABEL[hits[0].section]).toBe('账号与安全');
    }
    expect(filterSettingsSearch('缓存', SETTINGS_SEARCH_INDEX, { canManageModels: false }).map((e) => e.id)).toEqual([
      'clear-local-cache'
    ]);
  });

  it('Q6-1 搜索只定位清空本机缓存行：选中不调用清空或确认，仍由行内按钮二次确认', () => {
    const source = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    const choose = source.slice(source.indexOf('function chooseSearch('), source.indexOf('function onSearchHotkey('));
    expect(choose).toContain('goSection(r.section)');
    expect(choose).toContain('highlightRow(r.id)');
    expect(choose).not.toContain('onClearScopeCache');
    expect(choose).not.toContain('clearScope');
    expect(choose).not.toContain('ElMessageBox');
    const row = source.slice(
      source.indexOf('data-set-row="clear-local-cache"'),
      source.indexOf('data-set-row="data-retention"')
    );
    expect(row).toContain('@click="onClearScopeCache"');
  });

  it('「过程显示」开关已从模型弹层移到设置页（与工作台共用 showThink 单例）', () => {
    const settings = fs.readFileSync(path.join(HERE, 'settings.vue'), 'utf8');
    expect(settings).toContain('data-set-row="show-thinking"');
    expect(settings).toContain('assistant.setThinkShow(v)');
    expect(filterSettingsSearch('思考').map((e) => e.id)).toContain('show-thinking');
    const composer = fs.readFileSync(path.join(HERE, '../../../components/Assistant/Composer.vue'), 'utf8');
    expect(composer).not.toContain('think-show');
    expect(composer).not.toContain('class="apopt tshow"');
  });
});
