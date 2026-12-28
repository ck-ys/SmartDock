/**
 * 专家包 API（二期之三 WP4）：契约请求 + 解包归一 + 纯函数判定。
 *
 * 守三件事：
 * 1. 每个接口的 URL / method / body 与计划 §3.5 逐字一致（安装走 POST /install body { packageId }）；
 * 2. 上传 ZIP 用 FormData + `headers.repeatSubmit=false`（否则 request 的 500ms 防重门会把不同文件当重复提交）；
 * 3. R 包装 / AxiosResponse 套壳 / 裸对象 / 下划线字段都能归一，坏输入不炸。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import { fileURLToPath } from 'node:url';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));

import request from '@/utils/request';
import {
  buildImportConfirmBo,
  buildInstallBo,
  buildUpdateConfirmBo,
  confirmExpertPackageImport,
  confirmExpertPackageUpdate,
  findingLevelText,
  formatPackageDate,
  formatPackageSize,
  getExpertPackageDetail,
  installExpertPackage,
  listExpertPackages,
  MAX_PACKAGE_BYTES,
  normalizeDetail,
  normalizeFindings,
  normalizeListResult,
  normalizeRollbackResult,
  normalizeScanResult,
  normalizeUpdatePreview,
  packageCategoryLabel,
  packageCertificationLabel,
  packageErrorMessage,
  packageSourceKindLabel,
  packageUpdateStatusText,
  packageVersionTag,
  previewExpertPackageUpdate,
  rollbackExpertPackage,
  scanExpertPackageImport,
  shortFingerprint,
  splitFindings,
  updateSummaryRows,
  validatePackageFile
} from './expertPackage';

const requestMock = vi.mocked(request);

afterEach(() => {
  requestMock.mockReset();
});

function callArg(index = 0): Record<string, unknown> {
  return (requestMock.mock.calls[index]?.[0] ?? {}) as Record<string, unknown>;
}

describe('专家包纯函数', () => {
  it('validatePackageFile 只放行 .zip 且 ≤32MB', () => {
    expect(validatePackageFile(null).ok).toBe(false);
    expect(validatePackageFile({ name: '  ', size: 100 }).error).toContain('请选择');
    expect(validatePackageFile({ name: 'pkg.tar.gz', size: 100 }).error).toContain('.zip');
    expect(validatePackageFile({ name: 'pkg.zip', size: 0 }).error).toContain('为空');
    expect(validatePackageFile({ name: 'pkg.zip', size: NaN }).error).toContain('大小未知');
    expect(validatePackageFile({ name: 'pkg.zip', size: MAX_PACKAGE_BYTES + 1 }).error).toContain('32 MB');
    expect(validatePackageFile({ name: 'pkg.zip', size: MAX_PACKAGE_BYTES }).ok).toBe(true);
    expect(validatePackageFile({ name: 'PKG.ZIP', size: 2048 }).ok).toBe(true);
  });

  it('formatPackageSize / formatPackageDate / packageVersionTag', () => {
    expect(formatPackageSize(512)).toBe('512 B');
    expect(formatPackageSize(2048)).toBe('2.0 KB');
    expect(formatPackageSize(MAX_PACKAGE_BYTES)).toBe('32.0 MB');
    expect(formatPackageSize(-5)).toBe('0 B');
    expect(formatPackageDate('2026-12-23 10:05:00')).toBe('2026-12-23 10:05');
    expect(formatPackageDate('2026-12-23T10:05:00+08:00')).toBe('2026-12-23 10:05');
    expect(formatPackageDate('2026-12-23')).toBe('2026-12-23');
    expect(formatPackageDate('')).toBe('—');
    expect(packageVersionTag('v1.2.0')).toBe('v1.2.0');
    expect(packageVersionTag('1.2.0')).toBe('v1.2.0');
    expect(packageVersionTag('')).toBe('');
  });

  it('findingLevelText / splitFindings / packageSourceKindLabel / packageUpdateStatusText', () => {
    expect(findingLevelText('hard')).toBe('硬性拒收');
    expect(findingLevelText('warn')).toBe('需确认');
    expect(findingLevelText('info')).toBe('提示');
    const split = splitFindings([
      { level: 'warn', code: 'SCRIPT', message: '含脚本', path: 'scripts/a.js' },
      { level: 'hard', code: 'ZIP', message: '压缩炸弹', path: null },
      { level: 'info', code: '', message: '提示', path: null }
    ]);
    expect(split.hard).toHaveLength(1);
    expect(split.warn).toHaveLength(1);
    expect(split.info).toHaveLength(1);
    expect(splitFindings(null)).toEqual({ hard: [], warn: [], info: [] });
    expect(packageSourceKindLabel('builtin')).toBe('随应用内置');
    expect(packageSourceKindLabel('zip')).toBe('上传 ZIP');
    expect(packageUpdateStatusText({ hasUpdate: true, latestVersion: '1.2.0' })).toBe('可更新 v1.2.0');
    expect(packageUpdateStatusText({ hasUpdate: true, latestVersion: '' })).toBe('可更新');
    expect(packageUpdateStatusText({ hasUpdate: false })).toBe('已是最新');
  });

  it('packageErrorMessage 优先取后端 msg，技术英文文案回落兜底', () => {
    expect(packageErrorMessage('版本冲突', '兜底')).toBe('版本冲突');
    expect(packageErrorMessage({ response: { data: { msg: '扫描令牌无效' } } }, '兜底')).toBe('扫描令牌无效');
    expect(packageErrorMessage({ data: { message: '包已安装' } }, '兜底')).toBe('包已安装');
    expect(packageErrorMessage({ msg: '无权限' }, '兜底')).toBe('无权限');
    expect(packageErrorMessage(new Error('Network Error'), '兜底')).toBe('兜底');
    expect(packageErrorMessage(new Error('Request failed with status code 500'), '兜底')).toBe('兜底');
    expect(packageErrorMessage(null, '兜底')).toBe('兜底');
  });

  it('normalizeFindings 兼容字符串项与下划线等级', () => {
    const list = normalizeFindings([
      '含可执行脚本',
      { level: 'error', code: 'BOMB', message: '解压超限', path: 'assets/a.png' },
      { severity: 'WARNING', msg: '覆盖同名内置技能' },
      { level: 'weird', message: '提示项' },
      { level: 'warn' }
    ]);
    expect(list).toHaveLength(4);
    expect(list[0]).toEqual({ level: 'info', code: '', message: '含可执行脚本', path: null });
    expect(list[1]).toEqual({ level: 'hard', code: 'BOMB', message: '解压超限', path: 'assets/a.png' });
    expect(list[2].level).toBe('warn');
    expect(list[2].message).toBe('覆盖同名内置技能');
    expect(list[3].level).toBe('info');
  });

  it('normalizeListResult 解 R 包装与 AxiosResponse 套壳，推荐包字段齐全', () => {
    const body = {
      code: 200,
      msg: 'ok',
      data: {
        builtinSkills: { total: 16, items: [{ skill_id: 's1', name: '周报助手', description: '写周报', version: '1.0.0' }] },
        recommendedPackages: [
          {
            packageId: 'pkg-health',
            name: '健康管理',
            description: '慢病随访',
            version: '1.0.0',
            license: 'Apache-2.0',
            expertCount: 3,
            skillCount: 2,
            installed: false,
            installedVersion: null,
            currentVersion: null,
            hasUpdate: false
          },
          {
            packageId: 'pkg-social',
            name: '社工服务',
            description: '个案服务',
            version: '1.2.0',
            license: 'MIT',
            expertCount: 4,
            skillCount: 2,
            installed: true,
            installedVersion: '1.0.0',
            currentVersion: '1.0.0',
            hasUpdate: true,
            cautious: true
          }
        ],
        installedPackages: [
          {
            package_id: 'pkg-social',
            name: '社工服务',
            current_version: '1.0.0',
            latest_version: '1.2.0',
            source_kind: 'zip',
            source_url: 'https://example.com/pkg-social-1.0.0.zip',
            installed_at: '2026-12-23T09:00:00+08:00',
            installed_by: '管理员',
            has_update: true,
            local_modified: true,
            expert_count: 4,
            skill_count: 2
          },
          { package_id: '', name: '无 id 丢弃' }
        ]
      }
    };
    for (const raw of [body, { data: body }, body.data]) {
      const res = normalizeListResult(raw);
      expect(res.builtinSkills.total).toBe(16);
      expect(res.builtinSkills.items[0]).toMatchObject({ skillId: 's1', name: '周报助手', description: '写周报', version: '1.0.0' });
      expect('enabled' in res.builtinSkills.items[0]).toBe(false);
      expect(res.recommendedPackages).toHaveLength(2);
      expect(res.recommendedPackages[0]).toMatchObject({
        packageId: 'pkg-health',
        name: '健康管理',
        description: '慢病随访',
        version: '1.0.0',
        license: 'Apache-2.0',
        expertCount: 3,
        skillCount: 2,
        installed: false,
        installedVersion: '',
        currentVersion: '',
        hasUpdate: false
      });
      expect(res.recommendedPackages[1]).toMatchObject({ installed: true, hasUpdate: true, cautious: true, installedVersion: '1.0.0' });
      expect(res.installedPackages).toHaveLength(1);
      expect(res.installedPackages[0]).toMatchObject({
        packageId: 'pkg-social',
        currentVersion: '1.0.0',
        latestVersion: '1.2.0',
        sourceKind: 'zip',
        sourceUrl: 'https://example.com/pkg-social-1.0.0.zip',
        installedAt: '2026-12-23T09:00:00+08:00',
        hasUpdate: true,
        localModified: true,
        expertCount: 4,
        skillCount: 2
      });
      expect('enabled' in res.installedPackages[0]).toBe(false);
    }
    expect(normalizeListResult(null)).toEqual({ builtinSkills: { total: 0, items: [] }, recommendedPackages: [], installedPackages: [] });
  });

  it('normalizeDetail 生成版本快照列表并识别当前版本 / 本地修改', () => {
    const detail = normalizeDetail({
      code: 200,
      data: {
        packageId: 'pkg-health',
        name: '健康管理',
        sourceKind: 'builtin',
        currentVersion: '1.1.0',
        contentHash: 'sha256:abc',
        installedAt: '2026-12-23 10:05:00',
        localModified: true,
        local_modified_skills: ['随访提醒'],
        versions: [
          { version: '1.0.0', content_hash: 'sha256:old', created_at: '2026-12-01 09:00:00', created_by: '管理员', findings: [] },
          { version: '1.1.0', contentHash: 'sha256:abc', createdAt: '2026-12-23 10:05:00', createdBy: '管理员', local_modified: true }
        ]
      }
    });
    expect(detail?.packageId).toBe('pkg-health');
    expect(detail?.currentVersion).toBe('1.1.0');
    expect(detail?.sourceKind).toBe('builtin');
    expect(detail?.localModified).toBe(true);
    expect(detail?.localModifiedSkills).toEqual(['随访提醒']);
    expect(detail?.versions).toHaveLength(2);
    expect(detail?.versions[0]).toMatchObject({ version: '1.0.0', contentHash: 'sha256:old', current: false });
    expect(detail?.versions[1]).toMatchObject({ version: '1.1.0', current: true, localModified: true });
    // 没列 versions 时至少补一条当前版本，界面不会空
    const onlyCurrent = normalizeDetail({ packageId: 'p', currentVersion: '2.0.0', contentHash: 'h', installedAt: '2026-12-23' });
    expect(onlyCurrent?.versions).toHaveLength(1);
    expect(onlyCurrent?.versions[0]).toMatchObject({ version: '2.0.0', current: true });
    expect(normalizeDetail({})).toBeNull();
  });

  it('normalizeScanResult 识别硬性拒收与各计数', () => {
    const rejected = normalizeScanResult({
      code: 200,
      data: {
        scanToken: 'tok-1',
        packageId: 'pkg-zip',
        name: '上传包',
        version: '1.0.0',
        fileName: 'pkg.zip',
        sizeBytes: 2048,
        structureOk: true,
        expertCount: 2,
        skillCount: 1,
        scriptCount: 1,
        mcpCount: 1,
        hookCount: 0,
        findings: [{ level: 'hard', code: 'SCRIPT', message: '含可执行脚本', path: 'scripts/run.js' }]
      }
    });
    expect(rejected.scanToken).toBe('tok-1');
    expect(rejected.structureOk).toBe(true);
    expect(rejected.rejected).toBe(true);
    expect(rejected).toMatchObject({
      packageId: 'pkg-zip',
      fileName: 'pkg.zip',
      sizeBytes: 2048,
      expertCount: 2,
      skillCount: 1,
      scriptCount: 1,
      mcpCount: 1,
      hookCount: 0
    });
    const warnOnly = normalizeScanResult({ scan_token: 'tok-2', structure_ok: false, rejected: false, findings: [] });
    expect(warnOnly.scanToken).toBe('tok-2');
    expect(warnOnly.structureOk).toBe(false);
    expect(warnOnly.rejected).toBe(true);
    const nested = normalizeScanResult({ data: { scan_result: { scanToken: 'tok-3', counts: { expertCount: 5, mcpCount: 2 } } } });
    expect(nested.scanToken).toBe('tok-3');
    expect(nested.expertCount).toBe(5);
    expect(nested.mcpCount).toBe(2);
    expect(nested.rejected).toBe(false);
  });

  it('normalizeUpdatePreview 读变更摘要；updateSummaryRows 只列有内容的行', () => {
    const preview = normalizeUpdatePreview({
      code: 200,
      data: {
        package_id: 'pkg-health',
        current_version: '1.0.0',
        new_version: '1.1.0',
        up_to_date: false,
        scan_token: 'scan-up',
        summary: {
          added_experts: [{ name: '营养师' }],
          added_skills: ['饮食记录'],
          modified_experts: [],
          modified_skills: [],
          local_modified_skills: ['随访提醒'],
          published_experts: ['健康管理师']
        }
      }
    });
    expect(preview).toMatchObject({ packageId: 'pkg-health', currentVersion: '1.0.0', newVersion: '1.1.0', upToDate: false, scanToken: 'scan-up' });
    expect(preview.summary.addedExperts).toEqual(['营养师']);
    expect(preview.summary.publishedExperts).toEqual(['健康管理师']);
    const rows = updateSummaryRows(preview, { license: 'Apache-2.0' });
    expect(rows.map((r) => r.key)).toEqual(['added', 'modified', 'localModified', 'licenseScan']);
    expect(rows[0]).toMatchObject({ label: '新增', items: ['营养师', '饮食记录'] });
    expect(rows[2]).toMatchObject({ label: '本地修改', items: ['随访提醒'] });
    expect(rows[3].items).toEqual(['Apache-2.0 · 0 条需要确认']);
    expect(normalizeUpdatePreview({ upToDate: true, currentVersion: '1.0.0', newVersion: '1.0.0' }).upToDate).toBe(true);
  });

  it('normalizeUpdatePreview 读拒收标记 / 原因与压缩统计（拒收不当成可更新）', () => {
    const rejected = normalizeUpdatePreview({
      rejected: true,
      message: '结构检查或安全检查未通过，已拒收',
      upToDate: false,
      scanToken: null,
      expandedBytes: 651,
      entryCount: 3,
      maxCompressionRatio: 1.4,
      findings: [{ severity: 'hard', code: 'PATH_TRAVERSAL', message: '压缩包里有指向包外面的路径' }]
    });
    expect(rejected.rejected).toBe(true);
    expect(rejected.message).toBe('结构检查或安全检查未通过，已拒收');
    expect(rejected.scanToken).toBe('');
    expect(rejected.expandedBytes).toBe(651);
    expect(rejected.entryCount).toBe(3);
    expect(rejected.maxCompressionRatio).toBe(1.4);
    const normal = normalizeUpdatePreview({
      scanToken: 't',
      up_to_date: false,
      summary: {
        added_experts: [],
        added_skills: [],
        modified_experts: [],
        modified_skills: [],
        local_modified_skills: [],
        published_experts: []
      }
    });
    expect(normal.rejected).toBe(false);
    expect(normal.message).toBe('');
    expect(normal.expandedBytes).toBeNull();
    expect(normal.entryCount).toBeNull();
    expect(normal.maxCompressionRatio).toBeNull();
  });

  it('shortFingerprint 只留前 12 位（超长加省略号），空值给 —', () => {
    const h = 'f8afa94413329e70a0147e0ea48872fbaf4c69ea1542d3d1d7f22c0084de18ed';
    expect(shortFingerprint(h)).toBe('f8afa9441332…');
    expect(shortFingerprint(h).length).toBeLessThanOrEqual(14);
    expect(shortFingerprint('short')).toBe('short');
    expect(shortFingerprint('')).toBe('—');
    expect(shortFingerprint(null, 4)).toBe('—');
  });

  it('packageCategoryLabel 取 displayName 去掉「专家包」的前半段，取不到给空', () => {
    expect(packageCategoryLabel('软件工程专家包')).toBe('软件工程');
    expect(packageCategoryLabel('健康与医疗专家包')).toBe('健康与医疗');
    expect(packageCategoryLabel('社工与个案专家包')).toBe('社工与个案');
    expect(packageCategoryLabel('专家包')).toBe('');
    expect(packageCategoryLabel('')).toBe('');
    expect(packageCategoryLabel(null)).toBe('');
    expect(packageCategoryLabel('自定义名称')).toBe('自定义名称');
  });

  it('buildInstallBo：审慎包带 cautiousConfirmed:true，非审慎包不含该键', () => {
    expect(buildInstallBo('pkg-1')).toEqual({ packageId: 'pkg-1' });
    expect('cautiousConfirmed' in buildInstallBo('pkg-1')).toBe(false);
    expect(buildInstallBo('pkg-1', { cautiousConfirmed: false })).toEqual({ packageId: 'pkg-1' });
    expect('cautiousConfirmed' in buildInstallBo('pkg-1', { cautiousConfirmed: false })).toBe(false);
    expect(buildInstallBo('pkg-health', { cautiousConfirmed: true })).toEqual({ packageId: 'pkg-health', cautiousConfirmed: true });
  });

  it('normalizeDetail 读取内容清单（builtin 标记 / 专家中文名）与新字段', () => {
    const detail = normalizeDetail({
      packageId: 'pkg-x',
      displayName: '思路与决策专家包',
      latestBuiltinVersion: '1.2.0',
      hasUpdate: true,
      skills: [
        { skillId: 'first-principles', displayName: '第一性原理', description: '拆解', minRole: 'member', version: '1.0.0', locallyModified: true, disabled: false, hasScripts: true, builtin: true },
        { skill_id: 'custom-skill', display_name: '自定义技能', builtin: false }
      ],
      experts: [{ slug: 'e1', name: '决策审查官', description: '审', publishStatus: 'shared', packageVersion: '1.0.0', published: true }]
    });
    expect(detail).toMatchObject({ packageId: 'pkg-x', displayName: '思路与决策专家包', latestBuiltinVersion: '1.2.0', hasUpdate: true });
    expect(detail?.skills).toHaveLength(2);
    expect(detail?.skills[0]).toMatchObject({ skillId: 'first-principles', displayName: '第一性原理', builtin: true, locallyModified: true, hasScripts: true });
    expect(detail?.skills[1]).toMatchObject({ skillId: 'custom-skill', displayName: '自定义技能', builtin: false });
    expect(detail?.experts[0]).toMatchObject({ slug: 'e1', name: '决策审查官', publishStatus: 'shared', packageVersion: '1.0.0', published: true });
  });

  it('normalizeScanResult 读压缩包统计 / 内容指纹 / 可选专家名（缺字段给 null，不编造）', () => {
    const full = normalizeScanResult({
      scanToken: 't',
      packageId: 'p',
      sizeBytes: 1504,
      expandedBytes: 28600,
      entryCount: 214,
      maxCompressionRatio: 2.3,
      contentHash: 'abc123',
      findings: []
    });
    expect(full).toMatchObject({ expandedBytes: 28600, entryCount: 214, maxCompressionRatio: 2.3, contentHash: 'abc123' });
    expect(full.expertNames).toEqual([]);
    const missing = normalizeScanResult({ scanToken: 't', findings: [] });
    expect(missing.expandedBytes).toBeNull();
    expect(missing.entryCount).toBeNull();
    expect(missing.maxCompressionRatio).toBeNull();
    expect(missing.contentHash).toBe('');
    const named = normalizeScanResult({ scanToken: 't', experts: [{ name: '甲' }, '乙'], findings: [] });
    expect(named.expertNames).toEqual(['甲', '乙']);
  });

  it('normalizeListResult 保留 displayName（分类与包显示名用）', () => {
    const res = normalizeListResult({
      recommendedPackages: [{ packageId: 'software-engineering', name: '软件工程专家包', displayName: '软件工程专家包' }],
      installedPackages: [{ packageId: 'p1', name: 'n', displayName: '显示名' }]
    });
    expect(res.recommendedPackages[0].displayName).toBe('软件工程专家包');
    expect(res.installedPackages[0].displayName).toBe('显示名');
  });

  it('normalizeUpdatePreview 读指纹 / 扫描提示，updateSummaryRows 固定四行且空行给无', () => {
    const preview = normalizeUpdatePreview({
      packageId: 'p',
      currentVersion: '1.0.0',
      newVersion: '1.1.0',
      currentHash: 'oldhash1234567890',
      targetHash: 'newhash1234567890',
      findings: [{ severity: 'warn', code: 'MCP_NOT_MOUNTED', message: 'm' }],
      summary: {
        addedExperts: [],
        addedSkills: [],
        modifiedExperts: [],
        modifiedSkills: [],
        localModifiedSkills: [],
        publishedExperts: []
      }
    });
    expect(preview.currentHash).toBe('oldhash1234567890');
    expect(preview.targetHash).toBe('newhash1234567890');
    expect(preview.findings).toHaveLength(1);
    const rows = updateSummaryRows(preview, { license: 'MIT' });
    expect(rows.map((r) => r.key)).toEqual(['added', 'modified', 'localModified', 'licenseScan']);
    expect(rows.map((r) => r.label)).toEqual(['新增', '修改', '本地修改', '许可证 · 扫描']);
    expect(rows[0].items).toEqual([]);
    expect(rows[3].items).toEqual(['MIT · 1 条需要确认']);
    const withItems = updateSummaryRows(
      {
        summary: {
          addedExperts: ['新专家'],
          addedSkills: ['新技能'],
          modifiedExperts: ['改专家'],
          modifiedSkills: ['改技能'],
          localModifiedSkills: ['本地技能'],
          publishedExperts: ['已发布专家']
        },
        findings: []
      },
      { license: '' }
    );
    expect(withItems[0].items).toEqual(['新专家', '新技能']);
    expect(withItems[1].items).toEqual(['改专家', '改技能', '已发布专家']);
    expect(withItems[2].items).toEqual(['本地技能']);
    expect(withItems[3].items).toEqual(['未标注 · 0 条需要确认']);

    // 同一专家同时在「修改」与「已发布」列表时只列一次（避免确认页同名连写两遍）
    const dedup = updateSummaryRows(
      {
        summary: {
          addedExperts: [], addedSkills: [],
          modifiedExperts: ['审查员2'], modifiedSkills: [],
          localModifiedSkills: [],
          publishedExperts: ['审查员2']
        },
        findings: []
      },
      { license: 'MIT' }
    );
    expect(dedup[1].items).toEqual(['审查员2']);
  });

  it('normalizeRollbackResult 区分回滚成功与 UP_TO_DATE', () => {
    expect(normalizeRollbackResult({ code: 200, data: { status: 'UP_TO_DATE', version: '1.0.0' } })).toMatchObject({
      status: 'UP_TO_DATE',
      upToDate: true,
      version: '1.0.0'
    });
    expect(normalizeRollbackResult({ status: 'ROLLED_BACK', version: '1.0.0', currentVersion: '1.0.0' })).toMatchObject({
      status: 'ROLLED_BACK',
      upToDate: false,
      version: '1.0.0'
    });
  });

  it('buildImportConfirmBo / buildUpdateConfirmBo 只带契约字段', () => {
    expect(buildImportConfirmBo({ scanToken: 't', confirmed: true })).toEqual({ scanToken: 't', confirmed: true });
    expect(buildImportConfirmBo({ scanToken: 't' }).confirmed).toBe(false);
    expect(buildImportConfirmBo({ scanToken: 't', confirmed: false }).confirmed).toBe(false);
    expect('cautiousConfirmed' in buildImportConfirmBo({ scanToken: 't', confirmed: true })).toBe(false);
    expect(buildUpdateConfirmBo({ packageId: 'p', confirmed: true, backup: true })).toEqual({ packageId: 'p', confirmed: true, backup: true });
    expect(buildUpdateConfirmBo({ packageId: 'p', scanToken: 't', confirmed: true, backup: false, acknowledgedRepublish: true })).toEqual({
      packageId: 'p',
      scanToken: 't',
      confirmed: true,
      backup: false,
      acknowledgedRepublish: true
    });
  });
});

describe('专家包 API 契约', () => {
  it('list / detail 走 GET + silent', async () => {
    requestMock.mockResolvedValueOnce({ code: 200, data: { builtinSkills: { total: 0 }, recommendedPackages: [], installedPackages: [] } });
    const list = await listExpertPackages();
    expect(list.builtinSkills.total).toBe(0);
    expect(callArg()).toMatchObject({ url: '/assistant/expert-package/list', method: 'get', custom: { silent: true } });

    requestMock.mockResolvedValueOnce({ code: 200, data: { packageId: 'p1', name: '包', currentVersion: '1.0.0' } });
    const detail = await getExpertPackageDetail('p1');
    expect(detail.packageId).toBe('p1');
    expect(callArg(1)).toMatchObject({ url: '/assistant/expert-package/detail', method: 'get', params: { packageId: 'p1' }, custom: { silent: true } });

    requestMock.mockResolvedValueOnce({ code: 200, data: {} });
    await expect(getExpertPackageDetail('missing')).rejects.toThrow('专家包详情格式异常');
  });

  it('install 走 POST body { packageId }；审慎包带 cautiousConfirmed:true；返回结果归一 importedSkills', async () => {
    requestMock.mockResolvedValueOnce({ code: 200, data: { packageId: 'pkg-health', importedSkills: 3, draftExperts: 1 } });
    const res = await installExpertPackage('pkg-health');
    expect(callArg(0)).toMatchObject({
      url: '/assistant/expert-package/install',
      method: 'post',
      data: { packageId: 'pkg-health' },
      custom: { silent: true }
    });
    expect('cautiousConfirmed' in (callArg(0).data as Record<string, unknown>)).toBe(false);
    expect(res.importedSkills).toBe(3);
    expect(res.draftExperts).toBe(1);

    requestMock.mockResolvedValueOnce({ code: 200, data: { packageId: 'pkg-health', importedSkills: 2, draftExperts: 1 } });
    await installExpertPackage('pkg-health', { cautiousConfirmed: true });
    expect(callArg(1)).toMatchObject({
      url: '/assistant/expert-package/install',
      method: 'post',
      data: { packageId: 'pkg-health', cautiousConfirmed: true },
      custom: { silent: true }
    });
  });

  it('import/scan 走 multipart FormData + repeatSubmit=false', async () => {
    const file = new File([new Uint8Array([1, 2, 3])], 'pkg.zip', { type: 'application/zip' });
    requestMock.mockResolvedValueOnce({
      code: 200,
      data: { scan_token: 'tok-1', structure_ok: true, findings: [{ level: 'warn', message: '含脚本' }] }
    });
    const scan = await scanExpertPackageImport(file);
    expect(scan.scanToken).toBe('tok-1');
    const call = callArg();
    expect(call).toMatchObject({
      url: '/assistant/expert-package/import/scan',
      method: 'post',
      headers: { repeatSubmit: false },
      custom: { silent: true }
    });
    expect(call.data).toBeInstanceOf(FormData);
    expect((call.data as FormData).get('file')).toBe(file);
  });

  it('import/confirm 带 scanToken + confirmed（草稿导入），返回结果归一', async () => {
    requestMock.mockResolvedValueOnce({
      code: 200,
      data: { package_id: 'pkg-zip', version: '1.0.0', imported_skills: 2, draft_experts: 3, pending_approval_skills: 1, status: 'IMPORTED' }
    });
    const res = await confirmExpertPackageImport({ scanToken: 'tok-1', confirmed: true });
    expect(callArg()).toMatchObject({
      url: '/assistant/expert-package/import/confirm',
      method: 'post',
      data: { scanToken: 'tok-1', confirmed: true },
      custom: { silent: true }
    });
    expect(res).toEqual({
      packageId: 'pkg-zip',
      version: '1.0.0',
      importedSkills: 2,
      draftExperts: 3,
      pendingApprovalSkills: 1,
      status: 'IMPORTED'
    });
  });

  it('update/preview：内置包 JSON { packageId }；ZIP 包 multipart', async () => {
    requestMock.mockResolvedValueOnce({ code: 200, data: { packageId: 'pkg-health', upToDate: true } });
    const preview = await previewExpertPackageUpdate({ packageId: 'pkg-health' });
    expect(preview.upToDate).toBe(true);
    expect(callArg()).toMatchObject({
      url: '/assistant/expert-package/update/preview',
      method: 'post',
      data: { packageId: 'pkg-health' },
      custom: { silent: true }
    });

    const file = new File(['zip'], 'pkg-1.2.0.zip', { type: 'application/zip' });
    requestMock.mockResolvedValueOnce({ code: 200, data: { packageId: 'pkg-zip', upToDate: false, scanToken: 'scan-2' } });
    await previewExpertPackageUpdate({ packageId: 'pkg-zip', file });
    const call = callArg(1);
    expect(call).toMatchObject({
      url: '/assistant/expert-package/update/preview',
      method: 'post',
      headers: { repeatSubmit: false },
      custom: { silent: true }
    });
    expect(call.data).toBeInstanceOf(FormData);
    expect((call.data as FormData).get('packageId')).toBe('pkg-zip');
    expect((call.data as FormData).get('file')).toBe(file);
  });

  it('update/confirm 带备份标记；rollback 带确认与目标版本', async () => {
    requestMock.mockResolvedValue({ code: 200, data: null });
    await confirmExpertPackageUpdate({ packageId: 'pkg-health', scanToken: 'scan-2', confirmed: true, backup: true, acknowledgedRepublish: true });
    expect(callArg(0)).toMatchObject({
      url: '/assistant/expert-package/update/confirm',
      method: 'post',
      data: { packageId: 'pkg-health', scanToken: 'scan-2', confirmed: true, backup: true, acknowledgedRepublish: true },
      custom: { silent: true }
    });
    await rollbackExpertPackage({ packageId: 'pkg-health', version: '1.0.0', confirmed: true });
    expect(callArg(1)).toMatchObject({
      url: '/assistant/expert-package/rollback',
      method: 'post',
      data: { packageId: 'pkg-health', version: '1.0.0', confirmed: true },
      custom: { silent: true }
    });
  });

  it('源码契约：走 @/utils/request（不裸用 axios），八个端点齐全，无 toggle 包级启停', () => {
    const src = fs.readFileSync(fileURLToPath(new URL('./expertPackage.ts', import.meta.url)), 'utf8');
    expect(src).toContain("import request from '@/utils/request'");
    expect(src).not.toMatch(/from ['"]axios['"]/);
    expect(src).not.toMatch(/axios\./);
    expect(src).not.toContain('toggleExpertPackage');
    expect(src).not.toContain('TogglePackageBo');
    for (const url of [
      '`${ROOT}/list`',
      '`${ROOT}/detail`',
      '`${ROOT}/install`',
      '`${ROOT}/import/scan`',
      '`${ROOT}/import/confirm`',
      '`${ROOT}/update/preview`',
      '`${ROOT}/update/confirm`',
      '`${ROOT}/rollback`'
    ]) {
      expect(src).toContain(url);
    }
    const endpoints = src.match(/url: `\$\{ROOT\}\/[^`]+`/g) ?? [];
    expect(new Set(endpoints).size).toBe(8);
  });
});

describe('专家包正式化契约（W6 F1）', () => {
  it('推荐列表 / 已装列表归一 certification/quality/disclaimer/prohibited/source*（兼容 camel 与 snake）', () => {
    const res = normalizeListResult({
      recommendedPackages: [
        {
          package_id: 'finance-accounting',
          name: '金融与财务',
          version: '1.0.0',
          certification: 'official',
          source_repo: 'JoelLewis/finance_skills',
          source_commit: 'abc123',
          source_path: 'skills/',
          cautious: true,
          disclaimer: '仅供参考',
          prohibited: ['不推荐个股', '不承诺收益'],
          kb_binding_required: true,
          quality_checked_at: '2026-12-28',
          quality: {
            acceptance_passed: 10,
            acceptance_total: 10,
            acceptance_method: '发布前要点覆盖核对',
            acceptance_checked_at: '2026-12-28',
            self_check_passed: 7,
            self_check_total: 7,
            self_check_checked_at: '2026-12-28',
            self_checks: [{ id: 'structure', label: '包结构符合标准', ok: true, applicable: true, detail: 'ok' }],
            updates: [{ version: '1.0.0', date: '2026-12-28', acceptance: '10/10', self_check: '7/7', changes: ['初始版本'] }]
          }
        }
      ],
      installedPackages: [
        { packageId: 'zip-1', name: '自导入包', sourceKind: 'zip', certification: 'self', cautious: false }
      ]
    });
    const p = res.recommendedPackages[0];
    expect(p.certification).toBe('official');
    expect(p.sourceRepo).toBe('JoelLewis/finance_skills');
    expect(p.sourceCommit).toBe('abc123');
    expect(p.sourcePath).toBe('skills/');
    expect(p.disclaimer).toBe('仅供参考');
    expect(p.prohibited).toEqual(['不推荐个股', '不承诺收益']);
    expect(p.kbBindingRequired).toBe(true);
    expect(p.quality?.acceptancePassed).toBe(10);
    expect(p.quality?.selfCheckPassed).toBe(7);
    expect(p.quality?.selfChecks[0]).toMatchObject({ id: 'structure', label: '包结构符合标准', ok: true, applicable: true });
    expect(p.quality?.updates[0]).toEqual({
      version: '1.0.0',
      date: '2026-12-28',
      acceptance: '10/10',
      selfCheck: '7/7',
      changes: ['初始版本']
    });
    expect(res.installedPackages[0].certification).toBe('self');
  });

  it('certification 缺省 / 未知值：builtin 回 official，zip 回 self', () => {
    const res = normalizeListResult({
      recommendedPackages: [{ packageId: 'a', name: 'A' }],
      installedPackages: [{ packageId: 'z', name: 'Z', sourceKind: 'zip' }]
    });
    expect(res.recommendedPackages[0].certification).toBe('official');
    expect(res.installedPackages[0].certification).toBe('self');
  });

  it('normalizeDetail：installed 显式 false 不被 currentVersion 误判为已装；未装推荐预览不补当前版本快照', () => {
    const d = normalizeDetail({
      packageId: 'finance-accounting',
      name: '金融与财务',
      currentVersion: '1.0.0',
      installed: false,
      certification: 'official',
      sourceRepo: 'JoelLewis/finance_skills',
      sourceCommit: 'deadbeef',
      sourcePath: 'skills/',
      cautious: true,
      disclaimer: '仅作参考',
      prohibited: ['不推荐个股'],
      kbBindingRequired: true,
      quality: null
    });
    expect(d?.installed).toBe(false);
    expect(d?.versions).toEqual([]);
    expect(d?.certification).toBe('official');
    expect(d?.quality).toBeNull();

    const legacyInstalled = normalizeDetail({ packageId: 'old', currentVersion: '1.2.0' });
    expect(legacyInstalled?.installed).toBe(true);
    expect(legacyInstalled?.versions.length).toBe(1);
  });

  it('normalizeUpdatePreview 读 targetQuality / targetQualityCheckedAt（含 snake_case），缺省 null', () => {
    const p = normalizeUpdatePreview({
      package_id: 'health-medical',
      current_version: '1.0.0',
      new_version: '1.1.0',
      target_quality_checked_at: '2026-12-28',
      target_quality: {
        acceptancePassed: 10,
        acceptanceTotal: 10,
        selfCheckPassed: 7,
        selfCheckTotal: 7,
        updates: [{ version: '1.1.0', date: '2026-12-28', acceptance: '10/10', selfCheck: '7/7', changes: ['+1 位专家'] }]
      }
    });
    expect(p.targetQuality?.acceptancePassed).toBe(10);
    expect(p.targetQuality?.updates[0].changes).toEqual(['+1 位专家']);
    expect(p.targetQualityCheckedAt).toBe('2026-12-28');
    expect(normalizeUpdatePreview({ packageId: 'x' }).targetQuality).toBeNull();
    expect(packageCertificationLabel('official')).toBe('官方精选');
    expect(packageCertificationLabel('verified')).toBe('社区验证');
    expect(packageCertificationLabel('self')).toBe('自导入');
    expect(packageCertificationLabel('other')).toBe('自导入');
  });
});
