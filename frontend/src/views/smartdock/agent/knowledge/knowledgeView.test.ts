import { describe, expect, it } from 'vitest';
import type { KbCallLogSummaryVo, KbCallLogVo, KbConnectionVo, KbDocumentVo, KbProviderVo } from '@/api/smartdock/assistant/knowledge';
import {
  acceptanceMetricView,
  callLogPageMeta,
  callLogRows,
  callLogStatusText,
  callLogStatusTone,
  connectionBadge,
  connectionBannerView,
  connectionDirtyState,
  connectionFingerprint,
  connectionFormError,
  connectionStatusFromConn,
  docOrigin,
  documentOriginCounts,
  documentOriginSubtitle,
  documentStatusText,
  documentStatusTone,
  externalUnavailableNotice,
  failedDocReason,
  formatAcceptanceDate,
  formatCallLogDuration,
  formatCallLogKbName,
  formatCallLogQueryText,
  formatCallLogTime,
  formatCitationHitRate,
  formatTestTime,
  hasAnyDirty,
  isAllowedDirty,
  isConnectionFormDirty,
  isDocumentInProgress,
  isTestAffectingDirty,
  kbNamesFromList,
  KB_CITATION_HIT_RATE_HINT,
  KB_EXTERNAL_DOC_HINT,
  KB_EXTERNAL_UNAVAILABLE_TEXT,
  KB_MAX_FILE_BYTES,
  KB_PROVIDER_FALLBACK,
  memberKbSummary,
  mergeKbProviders,
  mergeUploadedDocument,
  normalizeDocumentListResult,
  providerSwitchHint,
  resolveConnectionUiStatus,
  resolveCurrentKbId,
  saveNeedsConfirm,
  savedConnectionFingerprint,
  shouldPollDocuments,
  testResultStatus,
  toggleKbId,
  uploadTargetKbId,
  validateKbFile
} from './knowledgeView';

function provider(over: Partial<KbProviderVo> & { type: string }): KbProviderVo {
  return {
    displayName: over.type,
    available: false,
    availabilityText: '即将支持',
    capabilities: { available: false, search: false, upload: false, delete: false, autoSync: false, write: false },
    ...over
  };
}

function conn(over: Partial<KbConnectionVo> = {}): KbConnectionVo {
  return {
    configured: true,
    id: 100,
    provider: 'WEKNORA',
    providerDisplayName: 'WeKnora',
    displayName: '公司制度库',
    baseUrl: 'http://8.8.8.8:18080',
    workspaceRef: 'ws-demo-01',
    authType: 'API_KEY',
    credentialMask: 'sk-****1234',
    allowedKbIds: ['kb-1'],
    kbNames: { 'kb-1': '制度手册' },
    timeoutMs: 3000,
    enabled: true,
    allowPrivateNetwork: false,
    lastTestStatus: 'CONNECTED',
    lastTestAt: '2026-12-23 14:20:00',
    lastTestMessage: '连接成功',
    ...over
  };
}

function doc(over: Partial<KbDocumentVo> = {}): KbDocumentVo {
  return {
    id: 1,
    kbId: 'kb-1',
    externalDocId: 'doc-1',
    fileName: 'a.pdf',
    mimeType: 'application/pdf',
    sizeBytes: 10,
    connectionId: 100,
    uploadStatus: 'READY',
    errorMessage: null,
    createTime: null,
    updateTime: null,
    origin: 'LOCAL',
    readOnly: false,
    ...over
  };
}

const DRAFT = {
  provider: 'WEKNORA',
  displayName: '公司制度库',
  baseUrl: 'http://8.8.8.8:18080',
  workspaceRef: 'ws-demo-01',
  apiKey: '',
  allowPrivateNetwork: false
};

describe('知识库类型清单（5 家固定顺序，WeKnora 可用，其余即将支持）', () => {
  it('无远端数据时回落静态 5 家：顺序与名称固定，仅 WeKnora 可用', () => {
    expect(KB_PROVIDER_FALLBACK.map((p) => p.type)).toEqual([
      'WEKNORA',
      'RAGFLOW',
      'MAXKB',
      'LANGCHAIN_CHATCHAT',
      'QANYTHING'
    ]);
    expect(KB_PROVIDER_FALLBACK.map((p) => p.displayName)).toEqual([
      'WeKnora',
      'RAGFlow',
      'MaxKB',
      'Langchain-Chatchat',
      'QAnything'
    ]);
    expect(KB_PROVIDER_FALLBACK.map((p) => p.available)).toEqual([true, false, false, false, false]);
  });

  it('mergeKbProviders 以远端为准并补齐 5 家；远端多出的家不展示', () => {
    const merged = mergeKbProviders([
      provider({ type: 'MAXKB', displayName: 'MaxKB 远端名', available: false }),
      provider({ type: 'WEKNORA', displayName: 'WeKnora', available: true, availabilityText: '已适配' }),
      provider({ type: 'OTHER', displayName: '别家', available: true })
    ]);
    expect(merged.map((p) => p.type)).toEqual([
      'WEKNORA',
      'RAGFLOW',
      'MAXKB',
      'LANGCHAIN_CHATCHAT',
      'QANYTHING'
    ]);
    expect(merged[2].displayName).toBe('MaxKB 远端名');
    expect(merged[0].available).toBe(true);
    expect(merged[1].displayName).toBe('RAGFlow');
    expect(merged.some((p) => p.type === 'OTHER')).toBe(false);
    expect(mergeKbProviders(null)).toEqual(KB_PROVIDER_FALLBACK);
  });

  it('切换提示：WeKnora（已适配）在前，其余四家跟「（即将支持）」', () => {
    expect(providerSwitchHint(KB_PROVIDER_FALLBACK)).toBe(
      '可切换：WeKnora（已适配）· RAGFlow · MaxKB · Langchain-Chatchat · QAnything（即将支持）'
    );
  });
});

describe('连接状态与六态文案', () => {
  it('已保存连接状态推导；测试中优先', () => {
    expect(connectionStatusFromConn(null)).toBe('unconfigured');
    expect(connectionStatusFromConn(conn({ lastTestStatus: 'CONNECTED' }))).toBe('connected');
    expect(connectionStatusFromConn(conn({ lastTestStatus: 'FAILED' }))).toBe('failed');
    expect(connectionStatusFromConn(conn({ lastTestStatus: 'UNAUTHORIZED' }))).toBe('unauthorized');
    expect(connectionStatusFromConn(conn({ lastTestStatus: null }))).toBe('untested');
    expect(connectionStatusFromConn(conn(), true)).toBe('testing');
    expect(testResultStatus('CONNECTED')).toBe('connected');
    expect(testResultStatus('FAILED')).toBe('failed');
    expect(testResultStatus('UNAUTHORIZED')).toBe('unauthorized');
    expect(testResultStatus('UNCONFIGURED')).toBe('unconfigured');
  });

  it('状态徽标文字与语气：文字标识不仅靠颜色', () => {
    expect(connectionBadge('unconfigured')).toEqual({ text: '未配置', tone: 'neutral' });
    expect(connectionBadge('testing')).toEqual({ text: '测试中', tone: 'info' });
    expect(connectionBadge('connected')).toEqual({ text: '连接正常', tone: 'success' });
    expect(connectionBadge('failed')).toEqual({ text: '连接失败', tone: 'danger' });
    expect(connectionBadge('unauthorized')).toEqual({ text: '未授权', tone: 'danger' });
    expect(connectionBadge('untested')).toEqual({ text: '未测试', tone: 'neutral' });
    expect(connectionBadge('dirty')).toEqual({ text: '有未保存修改', tone: 'warning' });
    expect(connectionBadge('save-failed')).toEqual({ text: '保存失败', tone: 'danger' });
  });

  it('测试中：蓝色提示条 + 最多等 3 秒', () => {
    expect(connectionBannerView({ status: 'testing' })).toEqual({
      tone: 'info',
      icon: 'loader-circle',
      text: '正在测试连接…（最多等 3 秒）',
      action: null,
      right: ''
    });
  });

  it('已保存且测试通过：带供应商、延迟、已允许库数与最后检查时间', () => {
    const now = new Date(2026, 11, 23, 15, 0, 0);
    const view = connectionBannerView({
      status: 'connected',
      providerName: 'WeKnora',
      testResult: { status: 'CONNECTED', message: '连接成功', durationMs: 412 },
      lastTestAt: '2026-12-23 14:20:00',
      allowedCount: 3,
      now
    });
    expect(view).toEqual({
      tone: 'success',
      icon: 'check-circle',
      text: 'WeKnora · 连接正常 · 检索延迟 412 ms · 已允许 3 个知识库',
      action: null,
      right: '最后检查 今天 14:20'
    });
  });

  it('已保存未测试：灰色「未测试 · 上次保存后还没测试」', () => {
    expect(connectionBannerView({ status: 'untested' })).toEqual({
      tone: 'muted',
      icon: 'circle',
      text: '未测试 · 上次保存后还没测试',
      action: null,
      right: ''
    });
  });

  it('有未保存修改：连接输入改动说明旧结果失效；仅允许范围改动说明尚未保存', () => {
    expect(
      connectionBannerView({
        status: 'dirty',
        dirty: { formDirty: true, testInvalidated: true, allowedDirty: false }
      })
    ).toEqual({
      tone: 'warning',
      icon: 'warn',
      text: '连接信息已改动，请重新测试。',
      action: null,
      right: ''
    });
    expect(
      connectionBannerView({
        status: 'dirty',
        dirty: { formDirty: false, testInvalidated: false, allowedDirty: true }
      })
    ).toEqual({
      tone: 'warning',
      icon: 'warn',
      text: '有未保存修改 · 允许专家使用的知识库尚未保存',
      action: null,
      right: '保存后生效'
    });
    expect(
      connectionBannerView({
        status: 'dirty',
        creating: true,
        dirty: { formDirty: true, testInvalidated: true, allowedDirty: false }
      })?.text
    ).toBe('未测试 · 保存前请先测试连接');
  });

  it('测试失败 / 未授权 / 保存失败 / 未配置', () => {
    expect(
      connectionBannerView({
        status: 'failed',
        testResult: { status: 'FAILED', message: '无法访问服务地址（超时 3.0 秒）', durationMs: null }
      })
    ).toEqual({
      tone: 'danger',
      icon: 'warn',
      text: '连接失败 · 无法访问服务地址（超时 3.0 秒）',
      action: 'retry',
      right: ''
    });
    expect(
      connectionBannerView({
        status: 'unauthorized',
        testResult: { status: 'UNAUTHORIZED', message: '密钥无效或没有检索权限（401）', durationMs: null }
      })
    ).toEqual({
      tone: 'danger',
      icon: 'warn',
      text: '未授权 · 密钥无效或没有检索权限（401）',
      action: 'change-key',
      right: ''
    });
    expect(connectionBannerView({ status: 'save-failed', saveError: '数据库写入失败' })).toEqual({
      tone: 'danger',
      icon: 'warn',
      text: '保存失败 · 数据库写入失败',
      action: null,
      right: ''
    });
    expect(connectionBannerView({ status: 'unconfigured' })).toBeNull();
    const view = connectionBannerView({
      status: 'unconfigured',
      testResult: { status: 'UNCONFIGURED', message: '请先填写 API Key', durationMs: null }
    });
    expect(view?.text).toBe('未配置 · 请先填写 API Key');
    expect(view?.action).toBeNull();
  });

  it('formatTestTime：今天 / 昨天 / 具体日期', () => {
    const now = new Date(2026, 11, 23, 15, 0, 0);
    expect(formatTestTime('2026-12-23 14:20:00', now)).toBe('今天 14:20');
    expect(formatTestTime('2026-12-22 09:05:00', now)).toBe('昨天 09:05');
    expect(formatTestTime('2026-12-20 08:30:00', now)).toBe('2026-12-20 08:30');
    expect(formatTestTime(null, now)).toBe('');
    expect(formatTestTime('不是时间', now)).toBe('不是时间');
  });
});

describe('未保存判断与状态规则（Q4）', () => {
  it('指纹只含测试相关字段；改地址 / Key / 工作空间会变，改连接名称不变', () => {
    const base = connectionFingerprint(DRAFT);
    expect(connectionFingerprint({ ...DRAFT, displayName: '另一个名字' })).toBe(base);
    expect(connectionFingerprint({ ...DRAFT, baseUrl: 'http://1.1.1.1:18080' })).not.toBe(base);
    expect(connectionFingerprint({ ...DRAFT, apiKey: 'sk-new' })).not.toBe(base);
    expect(connectionFingerprint({ ...DRAFT, workspaceRef: 'ws-other' })).not.toBe(base);
    expect(savedConnectionFingerprint(conn())).toBe(base);
  });

  it('dirty 拆成表单 / 测试失效 / 允许范围三块', () => {
    const c = conn({ allowedKbIds: ['kb-1'] });
    expect(connectionDirtyState(c, DRAFT, ['kb-1'])).toEqual({
      formDirty: false,
      testInvalidated: false,
      allowedDirty: false
    });
    expect(connectionDirtyState(c, { ...DRAFT, baseUrl: 'http://1.1.1.1:18080' }, ['kb-1'])).toEqual({
      formDirty: true,
      testInvalidated: true,
      allowedDirty: false
    });
    expect(connectionDirtyState(c, { ...DRAFT, displayName: '新名称' }, ['kb-1'])).toEqual({
      formDirty: true,
      testInvalidated: false,
      allowedDirty: false
    });
    expect(connectionDirtyState(c, DRAFT, ['kb-1', 'kb-2'])).toEqual({
      formDirty: false,
      testInvalidated: false,
      allowedDirty: true
    });
    expect(isAllowedDirty(c, ['kb-2', 'kb-1'])).toBe(true);
    const c2 = conn({ allowedKbIds: ['kb-1', 'kb-2'] });
    expect(isAllowedDirty(c2, ['kb-2', 'kb-1'])).toBe(false);
    expect(isTestAffectingDirty(c, { ...DRAFT, apiKey: 'sk-new' })).toBe(true);
    expect(isConnectionFormDirty(c, DRAFT)).toBe(false);
    expect(hasAnyDirty({ formDirty: false, testInvalidated: false, allowedDirty: true })).toBe(true);
  });

  it('六态推导：测试中 > 保存失败 > 当前指纹匹配的测试结果 > 未保存 > 已保存状态', () => {
    const base = {
      conn: conn(),
      creating: false,
      testing: false,
      saveError: '',
      testResult: null,
      testedFingerprint: null,
      currentFingerprint: savedConnectionFingerprint(conn()),
      dirty: { formDirty: false, testInvalidated: false, allowedDirty: false }
    };
    expect(resolveConnectionUiStatus(base)).toBe('connected');
    expect(resolveConnectionUiStatus({ ...base, testing: true })).toBe('testing');
    expect(resolveConnectionUiStatus({ ...base, saveError: '保存失败' })).toBe('save-failed');
    expect(
      resolveConnectionUiStatus({
        ...base,
        dirty: { formDirty: true, testInvalidated: true, allowedDirty: false }
      })
    ).toBe('dirty');
    expect(
      resolveConnectionUiStatus({
        ...base,
        testResult: { status: 'FAILED', message: '不通', durationMs: null },
        testedFingerprint: base.currentFingerprint
      })
    ).toBe('failed');
    expect(
      resolveConnectionUiStatus({
        ...base,
        dirty: { formDirty: true, testInvalidated: true, allowedDirty: false },
        testResult: { status: 'CONNECTED', message: '连接成功', durationMs: 30 },
        testedFingerprint: base.currentFingerprint
      })
    ).toBe('connected');
    expect(
      resolveConnectionUiStatus({
        ...base,
        testStale: true,
        testResult: { status: 'CONNECTED', message: '连接成功', durationMs: 30 },
        testedFingerprint: base.currentFingerprint
      })
    ).toBe('dirty');
    expect(
      resolveConnectionUiStatus({
        ...base,
        conn: conn({ lastTestStatus: null })
      })
    ).toBe('untested');
  });

  it('未重测直接保存需要二次确认；测试通过或只改允许范围不需要', () => {
    const c = conn();
    const changed = { ...DRAFT, baseUrl: 'http://1.1.1.1:18080' };
    const fp = connectionFingerprint(changed);
    expect(saveNeedsConfirm(c, changed, null, null, fp)).toBe(true);
    expect(
      saveNeedsConfirm(c, changed, { status: 'CONNECTED', message: '连接成功', durationMs: 30 }, fp, fp)
    ).toBe(false);
    expect(saveNeedsConfirm(c, DRAFT, null, null, connectionFingerprint(DRAFT))).toBe(false);
    expect(
      saveNeedsConfirm(
        c,
        changed,
        { status: 'CONNECTED', message: '连接成功', durationMs: 30 },
        connectionFingerprint(DRAFT),
        fp
      )
    ).toBe(true);
  });
});

describe('连接表单校验（只做必填与协议提示，不替代后端校验）', () => {
  it('服务地址必填、http/https 开头；新连接必须填 API Key，已有密钥可留空', () => {
    expect(connectionFormError({ baseUrl: '', apiKey: '' }, false)).toBe('请填写服务地址');
    expect(connectionFormError({ baseUrl: 'kb.example.com', apiKey: 'sk-1' }, false)).toContain('http://');
    expect(connectionFormError({ baseUrl: 'https://kb.example.com', apiKey: '' }, false)).toBe('请填写 API Key');
    expect(connectionFormError({ baseUrl: 'https://kb.example.com', apiKey: '' }, true)).toBe('');
    expect(connectionFormError({ baseUrl: 'http://kb.example.test:18080', apiKey: 'sk-1' }, false)).toBe('');
  });
});

describe('文档上传前端预检（类型 / 大小，不替代后端三重校验）', () => {
  it('支持 PDF / DOCX / DOC / MD（大小写不敏感）', () => {
    for (const name of ['a.pdf', 'b.DOCX', 'c.doc', 'd.md', 'e.Md']) {
      expect(validateKbFile({ name, size: 1024 })).toBe('');
    }
  });

  it('类型不支持 / 超过 50 MB 给出人话错误', () => {
    expect(validateKbFile({ name: 'a.exe', size: 10 })).toBe('仅支持 PDF / Word / Markdown 文件');
    expect(validateKbFile({ name: 'a.pdf', size: KB_MAX_FILE_BYTES + 1 })).toBe('单个文件不能超过 50 MB');
    expect(validateKbFile({ name: 'a.pdf', size: KB_MAX_FILE_BYTES })).toBe('');
  });
});

describe('文档状态与轮询判定', () => {
  it('状态文案：上传中 / 解析中 / 已就绪 / 解析失败', () => {
    expect(documentStatusText('UPLOADING')).toBe('上传中');
    expect(documentStatusText('PARSING')).toBe('解析中');
    expect(documentStatusText('READY')).toBe('已就绪');
    expect(documentStatusText('FAILED')).toBe('解析失败');
    expect(documentStatusTone('UPLOADING')).toBe('info');
    expect(documentStatusTone('PARSING')).toBe('info');
    expect(documentStatusTone('READY')).toBe('success');
    expect(documentStatusTone('FAILED')).toBe('danger');
  });

  it('只有进行中（上传中 / 解析中）才需要定时刷新；全部就绪或失败时停表', () => {
    expect(isDocumentInProgress('UPLOADING')).toBe(true);
    expect(isDocumentInProgress('PARSING')).toBe(true);
    expect(isDocumentInProgress('READY')).toBe(false);
    expect(isDocumentInProgress('FAILED')).toBe(false);
    expect(shouldPollDocuments([doc({ uploadStatus: 'READY' })])).toBe(false);
    expect(shouldPollDocuments([doc({ uploadStatus: 'READY' }), doc({ id: 2, uploadStatus: 'PARSING' })])).toBe(true);
    expect(shouldPollDocuments([doc({ uploadStatus: 'UPLOADING' })])).toBe(true);
    expect(shouldPollDocuments([])).toBe(false);
  });

  it('失败原因行：有后端原因用原因；有外部编号提示重试解析，没有只能删除后重传', () => {
    const withExternal = failedDocReason({ errorMessage: '文件损坏', externalDocId: 'doc-9' });
    expect(withExternal).toContain('文件损坏');
    expect(withExternal).toContain('重新解析');
    const withoutExternal = failedDocReason({ errorMessage: '文件损坏', externalDocId: '' });
    expect(withoutExternal).toContain('文件损坏');
    expect(withoutExternal).toContain('删除后重新上传');
    expect(withoutExternal).not.toContain('重试');
    expect(failedDocReason({ errorMessage: null, externalDocId: 'doc-1' })).toContain('文件可能已损坏或格式不受支持');
    expect(failedDocReason({ errorMessage: '  ', externalDocId: null })).toContain('文件可能已损坏或格式不受支持');
  });
});

describe('多库、当前库与上传目标', () => {
  it('toggleKbId 勾选 / 取消且去重', () => {
    expect(toggleKbId([], 'kb-1', true)).toEqual(['kb-1']);
    expect(toggleKbId(['kb-1'], 'kb-1', false)).toEqual([]);
    expect(toggleKbId(['kb-1'], 'kb-1', true)).toEqual(['kb-1']);
    expect(toggleKbId(['kb-1'], 'kb-2', true)).toEqual(['kb-1', 'kb-2']);
  });

  it('当前库：保留已选行；否则第一个允许库；否则第一个库；列表空返回空', () => {
    const kbs = [
      { id: 'kb-1', name: '制度手册', documentCount: 48 },
      { id: 'kb-2', name: '合同模板', documentCount: 23 }
    ];
    expect(resolveCurrentKbId(kbs, 'kb-2', ['kb-1'])).toBe('kb-2');
    expect(resolveCurrentKbId(kbs, '', ['kb-2', 'kb-1'])).toBe('kb-2');
    expect(resolveCurrentKbId(kbs, 'kb-9', [])).toBe('kb-1');
    expect(resolveCurrentKbId([], 'kb-1', ['kb-1'])).toBe('');
  });

  it('上传目标只认当前库，不再自动猜第一个库', () => {
    const kbs = [
      { id: 'kb-1', name: '制度手册', documentCount: 48 },
      { id: 'kb-2', name: '合同模板', documentCount: 23 }
    ];
    expect(uploadTargetKbId('kb-2', kbs)).toBe('kb-2');
    expect(uploadTargetKbId('', kbs)).toBe('');
    expect(uploadTargetKbId('kb-9', kbs)).toBe('');
    expect(uploadTargetKbId('kb-1', [])).toBe('');
  });

  it('kbNamesFromList 只收非空名称；mergeUploadedDocument 按 id 替换 / 新增到顶部', () => {
    expect(kbNamesFromList([{ id: 'kb-1', name: '制度手册', documentCount: 1 }])).toEqual({ 'kb-1': '制度手册' });
    const list = [doc({ id: 1, uploadStatus: 'READY' }), doc({ id: 2, uploadStatus: 'PARSING' })];
    const merged = mergeUploadedDocument(list, doc({ id: 2, uploadStatus: 'READY' }));
    expect(merged).toHaveLength(2);
    expect(merged.find((d) => String(d.id) === '2')?.uploadStatus).toBe('READY');
    const added = mergeUploadedDocument(list, doc({ id: 9, uploadStatus: 'PARSING' }));
    expect(added[0].id).toBe(9);
    expect(added).toHaveLength(3);
  });

  it('成员只读摘要：按允许库列出名称与份数，拿不到总数时给明细', () => {
    const c = conn({ allowedKbIds: ['kb-1', 'kb-2'], kbNames: { 'kb-1': '制度手册', 'kb-2': '合同模板' } });
    expect(memberKbSummary(c, { 'kb-1': 48, 'kb-2': 23 })).toEqual({
      names: '制度手册、合同模板',
      total: 71,
      detail: '制度手册 48 份 · 合同模板 23 份'
    });
    expect(memberKbSummary(c, { 'kb-1': 48 })).toEqual({
      names: '制度手册、合同模板',
      total: null,
      detail: '制度手册 48 份 · 合同模板 —'
    });
    expect(memberKbSummary(null)).toEqual({ names: '', total: null, detail: '' });
  });
});

describe('Q3 同源文档列表：origin 判定 / 计数 / 副标题 / 降级提示 / 旧响应兼容', () => {
  it('docOrigin：EXTERNAL 大小写/空白归一，其余（含缺失、LOCAL、乱值）一律 LOCAL', () => {
    expect(docOrigin('EXTERNAL')).toBe('EXTERNAL');
    expect(docOrigin(' external ')).toBe('EXTERNAL');
    expect(docOrigin('LOCAL')).toBe('LOCAL');
    expect(docOrigin('externalx')).toBe('LOCAL');
    expect(docOrigin('')).toBe('LOCAL');
    expect(docOrigin(null)).toBe('LOCAL');
    expect(docOrigin(undefined)).toBe('LOCAL');
    expect(docOrigin(123)).toBe('LOCAL');
  });

  it('documentOriginCounts / documentOriginSubtitle：按 origin 计数，0 份也显示', () => {
    const mixed = [
      doc({ id: 1, origin: 'LOCAL' }),
      doc({ id: 2, origin: 'LOCAL' }),
      doc({ id: null, origin: 'EXTERNAL', readOnly: true, externalDocId: 'ext-1' }),
      doc({ id: null, origin: 'EXTERNAL', readOnly: true, externalDocId: 'ext-2' }),
      doc({ id: null, origin: 'EXTERNAL', readOnly: true, externalDocId: 'ext-3' })
    ];
    expect(documentOriginCounts(mixed)).toEqual({ local: 2, external: 3 });
    expect(documentOriginSubtitle(mixed)).toBe('其中 2 份经本系统上传，3 份为外部上传（只读）');
    expect(documentOriginCounts([])).toEqual({ local: 0, external: 0 });
    expect(documentOriginSubtitle([])).toBe('其中 0 份经本系统上传，0 份为外部上传（只读）');
    expect(documentOriginSubtitle([doc({ id: null, origin: 'EXTERNAL', readOnly: true, externalDocId: 'ext-9' })])).toBe(
      '其中 0 份经本系统上传，1 份为外部上传（只读）'
    );
    expect(documentOriginSubtitle([doc({ origin: 'LOCAL' })])).toBe('其中 1 份经本系统上传，0 份为外部上传（只读）');
    expect(documentOriginCounts(null)).toEqual({ local: 0, external: 0 });
    expect(documentOriginSubtitle(null)).toBe('其中 0 份经本系统上传，0 份为外部上传（只读）');
  });

  it('externalUnavailableNotice：不可用才出文案；优先 externalMessage，空则缺省文案', () => {
    expect(externalUnavailableNotice(false, 'x')).toBe('');
    expect(externalUnavailableNotice(undefined, 'x')).toBe('');
    expect(externalUnavailableNotice(null, 'x')).toBe('');
    expect(externalUnavailableNotice(true, '外部服务超时')).toBe('外部服务超时');
    expect(externalUnavailableNotice(true, '  外部服务超时  ')).toBe('外部服务超时');
    expect(externalUnavailableNotice(true, null)).toBe('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(externalUnavailableNotice(true, '')).toBe('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(externalUnavailableNotice(true, '   ')).toBe('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(externalUnavailableNotice(true, undefined)).toBe('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(KB_EXTERNAL_UNAVAILABLE_TEXT).toBe('知识库服务暂不可用，下面只显示本系统上传的文档');
    expect(KB_EXTERNAL_DOC_HINT).toBe('非本系统上传，请到知识库服务里管理');
  });

  it('normalizeDocumentListResult：新响应原样；旧数组按全 LOCAL 且 externalUnavailable=false；null 安全缺省', () => {
    const local = doc({ id: 1, origin: 'LOCAL', readOnly: false });
    const external = doc({ id: null, origin: 'EXTERNAL', readOnly: true, externalDocId: 'ext-1' });
    const list = { items: [local, external], externalUnavailable: true, externalMessage: ' 服务不可用 ' };
    expect(normalizeDocumentListResult(list)).toEqual({
      items: [local, external],
      externalUnavailable: true,
      externalMessage: '服务不可用'
    });
    expect(normalizeDocumentListResult([local, external])).toEqual({
      items: [local, external],
      externalUnavailable: false,
      externalMessage: null
    });
    expect(normalizeDocumentListResult({ items: [local], externalUnavailable: false, externalMessage: null })).toEqual({
      items: [local],
      externalUnavailable: false,
      externalMessage: null
    });
    expect(normalizeDocumentListResult(null)).toEqual({ items: [], externalUnavailable: false, externalMessage: null });
    expect(normalizeDocumentListResult(undefined)).toEqual({
      items: [],
      externalUnavailable: false,
      externalMessage: null
    });
  });

  it('failedDocReason：外部只读失败文档只写解析失败（只读管理提示仅放操作列 title）', () => {
    const ext = failedDocReason({ errorMessage: '格式不支持', externalDocId: 'ext-9', origin: 'EXTERNAL' });
    expect(ext).toBe('解析失败：格式不支持。');
    expect(ext).not.toContain('非本系统上传');
    expect(ext).not.toContain('点「重试」');
    expect(ext).not.toContain('删除后重新上传');
    const localExt = failedDocReason({ errorMessage: '文件损坏', externalDocId: 'doc-9', origin: 'LOCAL' });
    expect(localExt).toContain('点「重试」重新解析');
  });

  it('mergeUploadedDocument：外部行 id 为 null 不被本地重试/上传结果误替换', () => {
    const external = doc({ id: null, origin: 'EXTERNAL', readOnly: true, externalDocId: 'ext-1', fileName: '外部.pdf' });
    const local = doc({ id: 1, origin: 'LOCAL', readOnly: false });
    const list = [external, local];
    const retried = mergeUploadedDocument(list, doc({ id: 1, uploadStatus: 'PARSING', errorMessage: null }));
    expect(retried).toHaveLength(2);
    expect(retried[0]).toEqual(external);
    expect(retried.find((d) => d.id === 1)?.uploadStatus).toBe('PARSING');
    const uploaded = mergeUploadedDocument(list, doc({ id: 10, uploadStatus: 'PARSING' }));
    expect(uploaded).toHaveLength(3);
    expect(uploaded[0].id).toBe(10);
    expect(uploaded.filter((d) => d.origin === 'EXTERNAL')).toHaveLength(1);

    const noIdUpload = mergeUploadedDocument(list, doc({ id: null, fileName: '新上传无编号.pdf', uploadStatus: 'PARSING' }));
    expect(noIdUpload).toHaveLength(3);
    expect(noIdUpload.filter((d) => d.origin === 'EXTERNAL')).toHaveLength(1);
    expect(noIdUpload[0].fileName).toBe('新上传无编号.pdf');
  });
});

function summary(over: Partial<KbCallLogSummaryVo> = {}): KbCallLogSummaryVo {
  return {
    totalCalls: 12,
    citationHitCount: 8,
    citationHitRate: 66.7,
    acceptancePassed: 10,
    acceptanceTotal: 10,
    acceptanceCheckedAt: '2026-12-28',
    acceptanceMethod: '本地模拟连接自动验收（固定 10 题要点命中）；真实 WeKnora 内容待部署环境复测',
    ...over
  };
}

function callLog(over: Partial<KbCallLogVo> = {}): KbCallLogVo {
  return {
    id: 'log-1',
    connectionId: 100,
    connectionName: '公司制度库',
    expertId: 'expert-1',
    queryText: '请假流程是什么',
    queryHash: 'hash-abc',
    hitCount: 2,
    durationMs: 120,
    status: 'OK',
    errorType: null,
    triggerType: 'TOOL',
    createTime: '2026-12-23 14:20:00',
    ...over
  };
}

describe('检索与引用：状态人话与格式化（Q4-1 / W6-F2）', () => {
  it('状态人话映射：OK=成功 / EMPTY=无命中 / DEGRADED=降级 / BLOCKED=被拦截 / ERROR=失败（文字 + 语气）', () => {
    expect(callLogStatusText('OK')).toBe('成功');
    expect(callLogStatusText('EMPTY')).toBe('无命中');
    expect(callLogStatusText('DEGRADED')).toBe('降级');
    expect(callLogStatusText('BLOCKED')).toBe('被拦截');
    expect(callLogStatusText('ERROR')).toBe('失败');
    expect(callLogStatusTone('OK')).toBe('success');
    expect(callLogStatusTone('EMPTY')).toBe('info');
    expect(callLogStatusTone('DEGRADED')).toBe('warning');
    expect(callLogStatusTone('BLOCKED')).toBe('warning');
    expect(callLogStatusTone('ERROR')).toBe('danger');
    expect(callLogStatusText('weird')).toBe('失败');
    expect(callLogStatusTone('weird')).toBe('danger');
  });

  it('引用命中率展示为百分比：保留一位小数、去掉多余 .0；空值给 —', () => {
    expect(formatCitationHitRate(66.7)).toBe('66.7%');
    expect(formatCitationHitRate(66.66)).toBe('66.7%');
    expect(formatCitationHitRate(94)).toBe('94%');
    expect(formatCitationHitRate(94.0)).toBe('94%');
    expect(formatCitationHitRate(0)).toBe('0%');
    expect(formatCitationHitRate(100)).toBe('100%');
    expect(formatCitationHitRate(null)).toBe('—');
    expect(formatCitationHitRate(undefined)).toBe('—');
    expect(formatCitationHitRate(Number.NaN)).toBe('—');
    expect(KB_CITATION_HIT_RATE_HINT).toBe('回答带出处的比例（近 30 天命中数 ÷ 全部检索）');
  });

  it('旧行 queryText 为空显示「（仅哈希）」；命中知识库优先名称再回退 id；延迟带单位', () => {
    expect(formatCallLogQueryText('请假流程是什么')).toBe('请假流程是什么');
    expect(formatCallLogQueryText('  请假流程  ')).toBe('请假流程');
    expect(formatCallLogQueryText(null)).toBe('（仅哈希）');
    expect(formatCallLogQueryText('')).toBe('（仅哈希）');
    expect(formatCallLogQueryText('   ')).toBe('（仅哈希）');

    expect(formatCallLogKbName({ connectionName: '公司制度库', connectionId: 100 })).toBe('公司制度库');
    expect(formatCallLogKbName({ connectionName: '  ', connectionId: 100 })).toBe('100');
    expect(formatCallLogKbName({ connectionName: null, connectionId: 'conn-9' })).toBe('conn-9');
    expect(formatCallLogKbName({ connectionName: null, connectionId: null })).toBe('—');

    expect(formatCallLogDuration(120)).toBe('120 ms');
    expect(formatCallLogDuration(0)).toBe('0 ms');
    expect(formatCallLogDuration(12.6)).toBe('13 ms');
    expect(formatCallLogDuration(null)).toBe('—');
    expect(formatCallLogDuration(undefined)).toBe('—');
  });

  it('时间格式化：YYYY-MM-DD HH:mm；空值给 —；解析不了原样返回', () => {
    expect(formatCallLogTime('2026-12-23 14:20:00')).toBe('2026-12-23 14:20');
    expect(formatCallLogTime('2026-12-23T14:20:00')).toBe('2026-12-23 14:20');
    expect(formatCallLogTime(null)).toBe('—');
    expect(formatCallLogTime('  ')).toBe('—');
    expect(formatCallLogTime('刚刚')).toBe('刚刚');
  });

  it('验收指标：10/10 + 日期 + 方法；空 / 0 显示「暂无记录」；日期与 passed 缺失回退', () => {
    expect(formatAcceptanceDate('2026-12-28')).toBe('2026-12-28');
    expect(formatAcceptanceDate('2026-12-28 10:00:00')).toBe('2026-12-28');
    expect(formatAcceptanceDate(null)).toBe('');

    const ok = acceptanceMetricView(summary());
    expect(ok).toEqual({
      text: '检索验收题 10/10 · 2026-12-28',
      method: '本地模拟连接自动验收（固定 10 题要点命中）；真实 WeKnora 内容待部署环境复测',
      hasRecord: true
    });
    const noDate = acceptanceMetricView(summary({ acceptanceCheckedAt: null }));
    expect(noDate.text).toBe('检索验收题 10/10');
    expect(noDate.hasRecord).toBe(true);
    const zeroTotal = acceptanceMetricView(summary({ acceptanceTotal: 0, acceptancePassed: 0 }));
    expect(zeroTotal).toEqual({ text: '检索验收题 · 暂无记录', method: '', hasRecord: false });
    const empty = acceptanceMetricView(summary({ acceptancePassed: null, acceptanceTotal: null, acceptanceMethod: 'x' }));
    expect(empty).toEqual({ text: '检索验收题 · 暂无记录', method: '', hasRecord: false });
    expect(acceptanceMetricView(null)).toEqual({ text: '检索验收题 · 暂无记录', method: '', hasRecord: false });
    expect(acceptanceMetricView(summary({ acceptanceCheckedAt: '2026-12-28 08:00:00' })).text).toBe(
      '检索验收题 10/10 · 2026-12-28'
    );
  });

  it('分页逻辑：按 total 算总页数、上一页 / 下一页可用边界', () => {
    expect(callLogPageMeta(45, 1, 20)).toEqual({
      total: 45,
      pageNum: 1,
      pageSize: 20,
      totalPages: 3,
      hasPrev: false,
      hasNext: true
    });
    expect(callLogPageMeta(45, 2, 20)).toMatchObject({ totalPages: 3, hasPrev: true, hasNext: true });
    expect(callLogPageMeta(45, 3, 20)).toMatchObject({ totalPages: 3, hasPrev: true, hasNext: false });
    expect(callLogPageMeta(40, 2, 20)).toMatchObject({ totalPages: 2, hasPrev: true, hasNext: false });
    expect(callLogPageMeta(0, 1, 20)).toMatchObject({ total: 0, totalPages: 1, hasPrev: false, hasNext: false });
    expect(callLogPageMeta(1, 1, 20)).toMatchObject({ totalPages: 1, hasPrev: false, hasNext: false });
    expect(callLogPageMeta(50, 0, 20)).toMatchObject({ pageNum: 1, pageSize: 20, totalPages: 3 });
    expect(callLogPageMeta(50, 1, 0)).toMatchObject({ pageSize: 20, totalPages: 3 });
  });

  it('日志行视图：字段合并成表格行；旧行显示「（仅哈希）」；状态带文字与语气', () => {
    const rows = callLogRows([
      callLog(),
      callLog({
        id: 'log-2',
        queryText: null,
        connectionName: null,
        connectionId: 'conn-9',
        hitCount: 0,
        durationMs: null,
        status: 'BLOCKED',
        createTime: '2026-12-22 09:05:00'
      })
    ]);
    expect(rows).toHaveLength(2);
    expect(rows[0]).toMatchObject({
      timeText: '2026-12-23 14:20',
      queryText: '请假流程是什么',
      kbName: '公司制度库',
      hitCountText: '2',
      durationText: '120 ms',
      statusText: '成功',
      statusTone: 'success'
    });
    expect(rows[1]).toMatchObject({
      timeText: '2026-12-22 09:05',
      queryText: '（仅哈希）',
      queryTitle: '（仅哈希）',
      kbName: 'conn-9',
      hitCountText: '0',
      durationText: '—',
      statusText: '被拦截',
      statusTone: 'warning'
    });
    expect(callLogRows(null)).toEqual([]);
  });
});
