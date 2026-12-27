/**
 * @vitest-environment jsdom
 *
 * 专家包接线守卫（二期之三 WP4）：读源码钉住「新代码真的接上了入口」与安全约束。
 *
 * - 设置 › 技能 的真实渲染宿主（SettingsAgentCapabilitySkeleton）与兼容宿主（SettingsCapabilityPanel）
 *   都挂了「技能库 / 专家包」两个页签，成员只读也能看到专家包；
 * - 面板 / 三个弹窗走 API 模块（不裸写 URL、不直接 request/axios），管理员按钮全由 canManage 守卫；
 * - 导入向导 scanToken 只进 confirm 请求体、不落 localStorage；确认必须人工勾选；
 * - 更新确认两个勾选默认勾上；详情回滚仅管理员可见且必须二次确认；
 * - 专家卡片 / 详情能显示「来自专家包 · vX」来源标签。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { expertPackageSourceLabel, expertSourceLabel, expertTypeLabel } from '@/api/smartdock/assistant/expert';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../../../..');
const read = (rel: string): string => fs.readFileSync(path.resolve(ROOT, rel), 'utf8').replace(/\r\n/g, '\n');

const PANEL = 'src/views/smartdock/agent/expertPackage/ExpertPackagePanel.vue';
const IMPORT = 'src/views/smartdock/agent/expertPackage/PackageImportDialog.vue';
const DETAIL_DLG = 'src/views/smartdock/agent/expertPackage/PackageDetailDialog.vue';
const UPDATE_DLG = 'src/views/smartdock/agent/expertPackage/PackageUpdateDialog.vue';
const CAP_PANEL = 'src/views/smartdock/agent/SettingsCapabilityPanel.vue';
const SKELETON = 'src/views/smartdock/agent/SettingsAgentCapabilitySkeleton.vue';
const EXPERT_API = 'src/api/smartdock/assistant/expert.ts';
const EXPERT_DETAIL = 'src/views/smartdock/agent/experts/ExpertDetailDialog.vue';
const EXPERT_CARD = 'src/views/smartdock/agent/experts/ExpertCard.vue';

function blockBetween(src: string, start: string, end: string): string {
  const a = src.indexOf(start);
  if (a < 0) return '';
  const b = src.indexOf(end, a + start.length);
  return b < 0 ? src.slice(a) : src.slice(a, b);
}

describe('设置 › 技能 › 技能库 / 专家包 页签接线', () => {
  it('SettingsCapabilityPanel：skills 分节两个页签，成员只读分支也渲染专家包（不靠 editableSkills）', () => {
    const src = read(CAP_PANEL);
    expect(src).toContain("import ExpertPackagePanel from './expertPackage/ExpertPackagePanel.vue';");
    expect(src).toContain('role="tablist"');
    expect(src).toContain('技能库');
    expect(src).toContain('专家包');
    expect(src).toContain("skillTab = ref<'library' | 'package'>('library')");
    expect(src).toContain("skillTab.value = 'library'");
    expect(src).toContain("<template v-if=\"section === 'skills'\">");
    expect(src).toContain("<template v-if=\"skillTab === 'library'\">");
    // 专家包页签不走 editableSkills（那是 SkillLibrary 的配置+编辑权限）；canManage 用 skill:edit
    expect(src).toContain(
      "<div v-show=\"skillTab === 'package'\" class=\"cap-card\">"
    );
    expect(src).toContain(
      '<ExpertPackagePanel :key="`expert-package:${scope}:${scopeEpoch}`" :can-manage="canEditSkills" @switch-to-skills="skillTab = \'library\'" @count="packageCount = $event" />'
    );
    expect(src).toContain("const canEditSkills = computed(() => can('smartdock:assistant:skill:edit'));");
    expect(src).toContain(':style="tabStyle(skillTab === \'library\')"');
    expect(src).toContain(':aria-selected="skillTab === \'library\' ? \'true\' : \'false\'"');
    expect(src).toContain("color: on ? 'var(--app-text)' : 'var(--app-muted)'");
    expect(src).toContain("borderBottomWidth: '2px'");
    const packageBranch = blockBetween(src, '<div v-show="skillTab === \'package\'" class="cap-card">', '</template>');
    expect(packageBranch).toContain('<ExpertPackagePanel');
    expect(packageBranch).not.toContain('editableSkills');
    expect(packageBranch).not.toContain('canConfig');
  });

  it('实际渲染宿主 SettingsAgentCapabilitySkeleton：skills 分节有同样两个页签，成员只读也可见', () => {
    const src = read(SKELETON);
    expect(src).toContain("import ExpertPackagePanel from './expertPackage/ExpertPackagePanel.vue';");
    expect(src).toContain('v-if="section === \'skills\'" class="sk-tabs" role="tablist"');
    expect(src).toContain("skillTab = ref<'library' | 'package'>('library')");
    expect(src).toContain("skillTab.value = 'library'");
    expect(src).toContain('技能库');
    expect(src).toContain('专家包');
    expect(src).toContain('<template v-if="section !== \'skills\' || skillTab === \'library\'">');
    expect(src).toContain(
      '<ExpertPackagePanel :key="`expert-package:${scope}:${scopeEpoch}`" v-show="skillTab === \'package\'" :can-manage="canEditSkillPerm" @switch-to-skills="skillTab = \'library\'" @count="packageCount = $event" />'
    );
    // 页签计数在技能库页也先挂载专家包面板回传（读取中 / 失败回 null，只显示「专家包」）
    expect(src).toContain("hasSettingsPerm(perms, 'smartdock:assistant:skill:edit')");
    // 页签计数：技能库取清单总数（未读出不显示数字），专家包取面板回传已安装数（失败回 null）
    expect(src).toContain('known ? `技能库 ${totalCount.value}` : \'技能库\'');
    expect(src).toContain("packageCount.value === null ? '专家包' : `专家包 ${packageCount.value}`");
    // 不把专家包页签接到 canManage（管理员才看）或 canConfig 上
    expect(src).not.toContain('v-if="canManage" class="sk-tabs"');
  });

  it('两个宿主都不新增导航 / 路由 / 菜单', () => {
    // ExpertDetailDialog 是既有页面组件（召唤按钮本来就 useRouter），不在此列；本批未加任何新路由
    for (const rel of [PANEL, IMPORT, DETAIL_DLG, UPDATE_DLG, CAP_PANEL, SKELETON]) {
      const src = read(rel);
      expect(src, rel).not.toContain('useRouter(');
      expect(src, rel).not.toContain('router.push');
      expect(src, rel).not.toContain('sys_menu');
    }
  });
});

describe('ExpertPackagePanel 面板守卫', () => {
  const src = read(PANEL);

  it('只走 API 模块（不裸写 URL / 不直接 request / axios / fetch）', () => {
    expect(src).toContain("import {\n  formatPackageDate,\n  installExpertPackage,\n  listExpertPackages,");
    for (const fn of ['installExpertPackage', 'listExpertPackages']) {
      expect(src).toContain(fn);
    }
    expect(src).not.toContain('/assistant/expert-package');
    expect(src).not.toContain("from '@/utils/request'");
    expect(src).not.toContain('axios');
    expect(src).not.toContain('fetch(');
  });

  it('管理员写操作全部由 canManage 守卫；成员只读提示是文字不是只靠颜色', () => {
    expect(src).toContain("const props = withDefaults(defineProps<{ canManage?: boolean }>(), { canManage: false });");
    const onInstall = blockBetween(src, 'async function onInstall', 'async function runInstall');
    expect(onInstall).toContain('if (!props.canManage || busyKey.value) return;');
    expect(blockBetween(src, 'function openImport', 'function onImported')).toContain('if (!props.canManage || loading.value) return;');
    expect(blockBetween(src, 'function openUpdate', 'function closeUpdate')).toContain('if (!props.canManage || busyKey.value) return;');
    // 模板里管理员写操作全部由 canManage 守卫：导入 ZIP、安装 / 更新、空态操作、已安装行操作
    const tpl = src.slice(0, src.indexOf('<script'));
    expect(tpl.match(/v-if="canManage"/g)?.length ?? 0).toBeGreaterThanOrEqual(3);
    expect(tpl).toContain('v-if="canManage && !p.installed"');
    expect(tpl).toContain('v-else-if="canManage && p.installed && p.hasUpdate === true"');
    expect(tpl).toContain('<template v-if="canManage">');
    expect(src).toContain('由管理员安装');
    expect(tpl).toContain('只读');
    expect(src).toContain('确认安装审慎专家包');
    // 推荐包 4 列 / 手机 2 列
    expect(src).toContain('grid-template-columns: repeat(4, minmax(0, 1fr));');
    expect(src).toContain('grid-template-columns: repeat(2, minmax(0, 1fr));');
  });

  it('加载 / 失败 / 空态齐全；内置 4 个 + 其余去技能库；导入完成前不关闭弹窗', () => {
    expect(src).toContain('正在读取专家包…');
    expect(src).toContain('专家包没读出来');
    expect(src).toContain('role="alert"');
    expect(src).toContain('还没有安装专家包');
    expect(src).toContain('推荐专家包由管理员按需安装；也可以导入标准 ZIP 包。');
    expect(src).toContain('查看全部 ›');
    expect(src).not.toContain('在技能库查看全部');
    expect(src).not.toContain('另有');
    expect(src).toContain('slice(0, 4)');
    expect(src).toContain("emit('switch-to-skills')");
    expect(src).toContain("installExpertPackage(pkg.packageId, { cautiousConfirmed: true })");
    expect(src).toContain('installExpertPackage(pkg.packageId);');
    expect(src).toContain('导入技能 ${res.importedSkills} 个 · 专家草稿 ${res.draftExperts} 位');
    const onImported = blockBetween(src, 'function onImported', 'async function onInstall');
    expect(onImported).not.toContain('importOpen.value = false');
    expect(onImported).toContain('导入技能 ${result.importedSkills} 个');
    expect(src).toContain('<PackageImportDialog v-if="importOpen" @close="importOpen = false" @imported="onImported" />');
    expect(src).toContain('<PackageDetailDialog');
    expect(src).toContain('<PackageUpdateDialog');
  });
});

describe('三个弹窗守卫', () => {
  it('导入向导：四步、一次性 scanToken 只进 confirm、必须勾选、硬性问题拒收', () => {
    const src = read(IMPORT);
    expect(src).toContain("const STEP_LABELS = ['选择文件', '结构检查', '扫描确认', '导入完成'] as const;");
    expect(src).toContain('scanExpertPackageImport(file)');
    expect(src).toContain('confirmExpertPackageImport(');
    expect(src).toContain('buildImportConfirmBo(');
    expect(src).toContain('scanToken: cur.scanToken');
    expect(src).toContain('confirmed: true');
    expect(src).not.toContain('cautiousConfirmed');
    expect(src).toContain("phase.value = 'rejected';");
    expect(src).toContain('rejectSummaryText(');
    expect(src).toContain('rejectAdviceText(');
    expect(src).toContain('findingPlain(');
    expect(src).toContain('class="epi-reject-bar"');
    expect(src).toContain('class="epi-kv-list"');
    expect(src.match(/class="epi-kv-row"/g)?.length).toBe(3);
    // 模板里没有「继续导入」类按钮（注释里的说明不算）
    const tpl = src.slice(0, src.indexOf('</template>'));
    expect(src).not.toMatch(/>\s*继续导入\s*</);
    expect(src).toContain('未读取包内任何可执行内容');
    expect(src).toContain('扫描完成：可以导入为草稿。没有硬性问题；');
    expect(src).toContain('class="epi-check-list"');
    expect(src).toContain("key: 'status', text: '技能进技能库；专家先进草稿，管理员审核后才共享'");
    expect(src).toContain('class="epi-assets"');
    expect(src).toContain('class="epi-asset-hash"');
    expect(src).toContain('shortFingerprint(scan?.contentHash)');
    expect(src).toContain('accept=".zip,application/zip"');
    expect(src).toContain('validatePackageFile(file)');
    expect(src).toContain('confirmChecked.value');
    expect(src).not.toContain('epi-cautious');
    expect(src).toContain('v-model="confirmChecked"');
    expect(src).not.toContain('localStorage');
    expect(src).not.toContain('sessionStorage');
    // 模板不直接渲染 scanToken
    expect(tpl).not.toContain('scanToken');
  });

  it('详情弹窗：成员无回滚按钮；回滚必须二次确认并带 confirmed:true', () => {
    const src = read(DETAIL_DLG);
    expect(src).toContain('getExpertPackageDetail(props.packageId)');
    expect(src).toContain('v-if="canManage && !v.current"');
    expect(src).toContain('rollbackTarget');
    expect(src).toContain('aria-label="回滚专家包"');
    expect(src).toContain('class="epd-rb-dialog"');
    expect(src).toContain('备份当前并回滚');
    expect(src).toContain('回滚不重新下载，直接切回旧快照');
    expect(src).toContain('currentVersionInfo');
    expect(src).toContain('rollbackExpertPackage({ packageId: d.packageId, version: target.version, contentHash: target.contentHash || undefined, confirmed: true })');
    expect(src).toContain('res?.upToDate');
    expect(src).toContain('pendingScrollToVersions');
    expect(src).toContain('版本快照');
    expect(src).toContain('内容指纹');
    expect(src).toContain('shortFingerprint(detail.contentHash)');
    expect(src).toContain('shortFingerprint(currentVersionInfo.contentHash)');
    expect(src).toContain('本地已修改');
    expect(src).toContain('class="epd-content"');
    expect(src).toContain('BUILTIN_SKILL_HINT');
    expect(src).toContain('应用内置');
    expect(src).not.toContain('通知相关管理员');
    expect(src).not.toContain('localStorage');
  });

  it('更新弹窗：预览 / 确认接口、两个勾选默认勾上、备份不勾时文案改「更新」', () => {
    const src = read(UPDATE_DLG);
    expect(src).toContain('previewExpertPackageUpdate({ packageId: props.packageId, file })');
    expect(src).toContain('confirmExpertPackageUpdate(');
    expect(src).toContain('buildUpdateConfirmBo(');
    expect(src).toContain('const backupChecked = ref(true);');
    expect(src).toContain('const ackChecked = ref(true);');
    // 两个勾选始终展示（无已发布专家时也保留「知悉」默认勾选）
    expect(src).not.toContain('v-if="hasCurrent || publishedCount > 0" class="epu-checks"');
    expect(src).not.toContain('v-if="hasCurrent" class="epu-check"');
    expect(src).not.toContain('if (hasCurrent.value && !backupChecked.value) return true;');
    expect(src).toContain('if (!ackChecked.value) return true;');
    expect(src).toContain("hasCurrent.value && backupChecked.value ? '备份并更新' : '更新'");
    expect(src).toContain('扫描完成，可以更新。');
    expect(src).toContain('updateSummaryRows(preview.value');
    expect(src).toContain('class="epu-hashline"');
    expect(src).toContain('旧版 {{ shortFingerprint(preview.currentHash) }} · 新版 {{ shortFingerprint(preview.targetHash) }}');
    expect(src).toContain('p.upToDate');
    expect(src).toContain('已是最新');
    expect(src).toContain('validatePackageFile(selected.value)');
    expect(src).not.toContain('localStorage');
  });
});

describe('包级启停已撤（拍板板：已安装包行只有详情 / 更新 / 检查更新，没有包级停用）', () => {
  it('ExpertPackagePanel 不含启停按钮 / 已停用标签 / toggle 接口 / 行内 enabled 使用', () => {
    const src = read(PANEL);
    expect(src).not.toContain('ep-toggle');
    expect(src).not.toContain('toggleExpertPackage');
    expect(src).not.toContain('已停用「');
    expect(src).not.toContain('已停用');
    expect(src).not.toContain('onToggle');
    expect(src).not.toContain('row.enabled');
  });

  it('expertPackage.ts 模块导出没有 toggleExpertPackage / TogglePackageBo，也不再读 enabled', async () => {
    const mod = await import('@/api/smartdock/assistant/expertPackage');
    expect('toggleExpertPackage' in mod).toBe(false);
    const src = read('src/api/smartdock/assistant/expertPackage.ts');
    expect(src).not.toContain('toggleExpertPackage');
    expect(src).not.toContain('TogglePackageBo');
    expect(src).not.toContain('/toggle');
    expect(src).not.toMatch(/\benabled\b/);
  });
});

describe('专家来源标签接线（来自专家包 · vX）', () => {
  it('expert.ts：来源类型 / 字段 / 标签函数', () => {
    const src = read(EXPERT_API);
    expect(src).toContain("export type ExpertSourceKind = 'manual' | 'builtin' | 'package';");
    expect(src).toContain('packageId?: string | number | null;');
    expect(src).toContain('packageVersion?: string | null;');
    expect(src).toContain('packageDisplayName?: string | null;');
    expect(src).toContain('export function expertPackageSourceLabel(');
    expect(src).toContain('来自专家包 · v${ver}');
    expect(src).toContain("if (e.sourceKind === 'package') return '专家包';");
  });

  // 2026-12-27 工作包 B（Q3-4）：手工专家的来源小字去作用域词「同租户共享」→「自建」（与来源筛选同词）
  it('纯函数行为：专家包版本 / 无版本 / 其余来源', () => {
    expect(expertPackageSourceLabel({ sourceKind: 'package', builtin: false, packageVersion: '1.0.0' })).toBe('来自专家包 · v1.0.0');
    expect(expertPackageSourceLabel({ sourceKind: 'package', builtin: false, packageVersion: 'v2.0' })).toBe('来自专家包 · v2.0');
    expect(expertPackageSourceLabel({ sourceKind: 'package', builtin: false, packageVersion: null })).toBe('来自专家包');
    expect(expertPackageSourceLabel({ sourceKind: 'manual', builtin: false, packageVersion: '1.0.0' })).toBe('');
    expect(expertSourceLabel({ sourceKind: 'package', builtin: false, packageVersion: '1.0.0' })).toBe('来自专家包 · v1.0.0');
    expect(expertSourceLabel({ sourceKind: 'builtin', builtin: true })).toBe('预置专家');
    expect(expertSourceLabel({ sourceKind: 'manual', builtin: false })).toBe('自建');
    expect(expertTypeLabel({ sourceKind: 'package', builtin: false })).toBe('专家包');
    expect(expertTypeLabel({ sourceKind: 'builtin', builtin: true })).toBe('预置专家');
    expect(expertTypeLabel({ sourceKind: 'manual', builtin: false })).toBe('自建');
  });

  it('专家卡片沿用 expertSourceLabel，详情头部新增来源标签', () => {
    const card = read(EXPERT_CARD);
    expect(card).toContain('expertSourceLabel(props.expert)');
    expect(card).toContain('packageDisplayName');
    expect(card).toContain('class="ex-tag ex-tag-pkg"');
    expect(card).toContain('专家包');
    expect(card).toContain("if (s === 'shared') return { text: '已审核', cls: 'ex-tag-ok' };");
    expect(card).toContain("if (s === 'draft' || s === 'pending' || s === 'rejected') return { text: '草稿', cls: 'ex-tag-warn' };");
    const dialog = read(EXPERT_DETAIL);
    expect(dialog).toContain('expertPackageSourceLabel,');
    expect(dialog).toContain('const packageSourceTag = computed(() => (detail.value ? expertPackageSourceLabel(detail.value) : \'\'));');
    expect(dialog).toContain('v-if="packageSourceTag" class="exd-pkg"');
    expect(read(EXPERT_API)).toContain('expertSourceLabel');
  });
});
