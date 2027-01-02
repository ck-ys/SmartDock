/**
 * 外接知识库 API 客户端（二期之二 WP4A）纯函数 / 请求参数测试。
 *
 * 守三件事：
 * 1) 路径 / 方法 / silent 风格 / FormData 字段与后端契约一致；
 * 2) 返回体在 R 包装、AxiosResponse 套 R、裸对象三种形态下解出同一份结果；
 * 3) 私网确认错误与上传错误（重复 / 超限 / 类型 / 大小）能翻成人话。
 */
import { describe, expect, it, vi } from 'vitest';

vi.mock('@/utils/request', () => ({ default: vi.fn() }));

import request from '@/utils/request';
import {
  buildKbCallLogParams,
  buildKbConnectionPayload,
  buildKbTestPayload,
  deleteKbDocument,
  getKbConnection,
  isKbForbiddenError,
  isPrivateNetworkConfirmRequired,
  kbErrorMessage,
  kbUploadErrorMessage,
  listKbCallLogs,
  listKbDocuments,
  listKbKnowledgeBases,
  listKbProviders,
  retryKbDocument,
  saveKbConnection,
  testKbConnection,
  unwrapKbCallLogPage,
  unwrapKbConnection,
  unwrapKbDocument,
  unwrapKbDocumentList,
  unwrapKbDocuments,
  unwrapKbKnowledgeBases,
  unwrapKbProviders,
  unwrapKbTestResult,
  uploadKbDocument
} from './knowledge';

const requestMock = vi.mocked(request);
const R = (data: unknown) => ({ code: 200, msg: '操作成功', data });

const PROVIDER_WEKNORA = {
  type: 'WEKNORA',
  displayName: 'WeKnora',
  available: true,
  availabilityText: '已适配',
  capabilities: { available: true, search: true, upload: true, delete: true, autoSync: false, write: false }
};

const PROVIDER_RAGFLOW = {
  type: 'RAGFLOW',
  displayName: 'RAGFlow',
  available: false,
  availabilityText: '即将支持',
  capabilities: { available: false, search: false, upload: false, delete: false, autoSync: false, write: false }
};

const CONNECTION_VO = {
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
  lastTestMessage: '连接成功'
};

const DOCUMENT_VO = {
  id: 3,
  connectionId: 100,
  kbId: 'kb-1',
  externalDocId: 'doc-1',
  fileName: '员工手册.pdf',
  mimeType: 'application/pdf',
  sizeBytes: 20,
  uploadStatus: 'PARSING',
  errorMessage: null,
  createTime: '2026-12-23 14:00:00',
  updateTime: '2026-12-23 14:00:00',
  origin: 'LOCAL',
  readOnly: false
};

describe('知识库类型解包（GET /providers）', () => {
  it('R 包装 / AxiosResponse 套 R / 裸数组三种形态解出同一份 5 家清单', () => {
    const list = [PROVIDER_WEKNORA, PROVIDER_RAGFLOW];
    for (const raw of [R(list), { data: R(list) }, list]) {
      const out = unwrapKbProviders(raw);
      expect(out).toHaveLength(2);
      expect(out[0]).toEqual(PROVIDER_WEKNORA);
      expect(out[1]).toEqual(PROVIDER_RAGFLOW);
    }
    expect(unwrapKbProviders(R({ items: list }))).toHaveLength(2);
    expect(unwrapKbProviders(null)).toEqual([]);
  });

  it('能力清单缺省时按类型回落：WeKnora 支持检索 / 上传 / 删除，自动同步与写入恒 false', () => {
    const out = unwrapKbProviders(R([{ type: 'WEKNORA', available: true, displayName: 'WeKnora' }]));
    expect(out[0].capabilities).toEqual({
      available: true,
      search: true,
      upload: true,
      delete: true,
      autoSync: false,
      write: false
    });
    const soon = unwrapKbProviders(R([{ type: 'MAXKB', available: false }]));
    expect(soon[0].displayName).toBe('MaxKB');
    expect(soon[0].availabilityText).toBe('即将支持');
    expect(soon[0].capabilities.search).toBe(false);
  });

  it('listKbProviders 走统一 request、GET /assistant/knowledge/providers、silent', async () => {
    requestMock.mockResolvedValueOnce(R([PROVIDER_WEKNORA]) as never);
    const out = await listKbProviders();
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/providers',
      method: 'get',
      custom: { silent: true }
    });
    expect(out).toHaveLength(1);
    expect(out[0].type).toBe('WEKNORA');
  });
});

describe('连接状态解包（GET /connection）', () => {
  it('未配置返回 null（configured=false / null / 空对象）', () => {
    expect(unwrapKbConnection(R({ configured: false, credentialMask: null }))).toBeNull();
    expect(unwrapKbConnection(R(null))).toBeNull();
    expect(unwrapKbConnection(R({}))).toBeNull();
  });

  it('已配置：逐字段解出，不携带密文 / 明文密钥字段', () => {
    const out = unwrapKbConnection(R(CONNECTION_VO));
    expect(out).toMatchObject({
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
      allowPrivateNetwork: false,
      lastTestStatus: 'CONNECTED',
      lastTestAt: '2026-12-23 14:20:00',
      lastTestMessage: '连接成功'
    });
    expect(Object.keys(out as object).join(' ')).not.toMatch(/cipher|apiKey|credentialCiphertext/i);
  });

  it('兼容裸对象 / AxiosResponse 套 R；allowedKbIds 去重去空；配置缺失但 id 在也按已配置处理', () => {
    expect(unwrapKbConnection(CONNECTION_VO)?.id).toBe(100);
    expect(unwrapKbConnection({ data: R(CONNECTION_VO) })?.credentialMask).toBe('sk-****1234');
    const dirty = unwrapKbConnection({
      id: '1978234567890123456',
      provider: 'WEKNORA',
      baseUrl: 'http://8.8.8.8',
      allowedKbIds: ['kb-1', 'kb-1', '', ' kb-2 ']
    });
    expect(dirty?.allowedKbIds).toEqual(['kb-1', 'kb-2']);
    expect(dirty?.configured).toBe(true);
  });

  it('getKbConnection 走 GET /assistant/knowledge/connection、silent', async () => {
    requestMock.mockResolvedValueOnce(R(CONNECTION_VO) as never);
    const out = await getKbConnection();
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/connection',
      method: 'get',
      custom: { silent: true }
    });
    expect(out?.displayName).toBe('公司制度库');
  });
});

describe('保存 / 测试连接入参（PUT /connection、POST /connection/test）', () => {
  it('保存：留空 apiKey 不发送该键（不修改已有密钥）；新填密钥原样发送；带 allowedKbIds / kbNames', () => {
    const blank = buildKbConnectionPayload({
      provider: 'WEKNORA',
      displayName: ' 公司制度库 ',
      baseUrl: ' https://kb.example.com ',
      apiKey: '   ',
      workspaceRef: ' ws-demo-01 ',
      allowedKbIds: ['kb-1'],
      kbNames: { 'kb-1': '制度手册' },
      allowPrivateNetwork: true
    });
    expect(blank).toEqual({
      provider: 'WEKNORA',
      displayName: '公司制度库',
      baseUrl: 'https://kb.example.com',
      workspaceRef: 'ws-demo-01',
      allowPrivateNetwork: true,
      allowedKbIds: ['kb-1'],
      kbNames: { 'kb-1': '制度手册' }
    });
    expect('apiKey' in blank).toBe(false);

    const withKey = buildKbConnectionPayload({
      provider: 'WEKNORA',
      baseUrl: 'https://kb.example.com',
      apiKey: 'sk-new-key'
    });
    expect(withKey.apiKey).toBe('sk-new-key');
    expect('allowedKbIds' in withKey).toBe(false);
    expect('workspaceRef' in withKey).toBe(false);
  });

  it('保存 / 测试：显式传空 workspaceRef 会发送空串用于清空；未传则不带该键', () => {
    const saved = buildKbConnectionPayload({
      provider: 'WEKNORA',
      baseUrl: 'https://kb.example.com',
      apiKey: '',
      workspaceRef: ''
    });
    expect(saved.workspaceRef).toBe('');
    const tested = buildKbTestPayload({
      provider: 'WEKNORA',
      baseUrl: 'https://kb.example.com',
      apiKey: '',
      workspaceRef: ''
    });
    expect(tested.workspaceRef).toBe('');
    const omitted = buildKbTestPayload({ provider: 'WEKNORA', baseUrl: 'https://kb.example.com', apiKey: '' });
    expect('workspaceRef' in omitted).toBe(false);
  });

  it('测试连接入参不带 allowedKbIds / kbNames；带 allowPrivateNetwork 与可选 apiKey', () => {
    const inputWithExtras = {
      provider: 'WEKNORA',
      baseUrl: 'http://kb.example.test:18080',
      apiKey: '',
      workspaceRef: 'ws-a',
      allowedKbIds: ['kb-1'],
      kbNames: { 'kb-1': '制度手册' },
      allowPrivateNetwork: true
    };
    const payload = buildKbTestPayload(inputWithExtras);
    expect(payload).toEqual({
      provider: 'WEKNORA',
      baseUrl: 'http://kb.example.test:18080',
      workspaceRef: 'ws-a',
      allowPrivateNetwork: true
    });
    expect('apiKey' in payload).toBe(false);
    expect('allowedKbIds' in payload).toBe(false);
    expect(buildKbTestPayload({ provider: 'WEKNORA', baseUrl: 'http://x', apiKey: 'sk-1' }).apiKey).toBe('sk-1');
  });

  it('saveKbConnection 走 PUT /assistant/knowledge/connection、silent，解包返回连接', async () => {
    requestMock.mockResolvedValueOnce(R(CONNECTION_VO) as never);
    const out = await saveKbConnection({
      provider: 'WEKNORA',
      displayName: '公司制度库',
      baseUrl: 'http://8.8.8.8:18080',
      apiKey: '',
      allowedKbIds: ['kb-1'],
      kbNames: { 'kb-1': '制度手册' }
    });
    const cfg = requestMock.mock.calls.at(-1)![0] as unknown as Record<string, unknown>;
    expect(cfg.url).toBe('/assistant/knowledge/connection');
    expect(cfg.method).toBe('put');
    expect(cfg.custom).toEqual({ silent: true });
    expect((cfg.data as Record<string, unknown>).apiKey).toBeUndefined();
    expect((cfg.data as Record<string, unknown>).allowedKbIds).toEqual(['kb-1']);
    expect(out?.allowedKbIds).toEqual(['kb-1']);
  });

  it('testKbConnection 走 POST /assistant/knowledge/connection/test、silent，解出四态结果', async () => {
    requestMock.mockResolvedValueOnce(R({ status: 'CONNECTED', message: '连接成功', durationMs: 12 }) as never);
    const res = await testKbConnection({ provider: 'WEKNORA', baseUrl: 'http://8.8.8.8:18080', apiKey: 'sk-1' });
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/connection/test',
      method: 'post',
      data: { provider: 'WEKNORA', baseUrl: 'http://8.8.8.8:18080', allowPrivateNetwork: false, apiKey: 'sk-1' },
      custom: { silent: true }
    });
    expect(res).toEqual({ status: 'CONNECTED', message: '连接成功', durationMs: 12, testTicket: null });
  });

  it('测试票据透传：回参解出 testTicket，保存入参非空时带上', async () => {
    requestMock.mockResolvedValueOnce(
      R({ status: 'CONNECTED', message: '连接成功', durationMs: 12, testTicket: 'ticket-1' }) as never
    );
    const res = await testKbConnection({ provider: 'WEKNORA', baseUrl: 'http://8.8.8.8:18080', apiKey: 'sk-1' });
    expect(res.testTicket).toBe('ticket-1');

    requestMock.mockResolvedValueOnce(R(CONNECTION_VO) as never);
    await saveKbConnection({
      provider: 'WEKNORA',
      baseUrl: 'http://8.8.8.8:18080',
      apiKey: 'sk-1',
      testTicket: 'ticket-1'
    });
    const cfg = requestMock.mock.calls.at(-1)![0] as unknown as Record<string, unknown>;
    expect((cfg.data as Record<string, unknown>).testTicket).toBe('ticket-1');

    requestMock.mockResolvedValueOnce(R(CONNECTION_VO) as never);
    await saveKbConnection({ provider: 'WEKNORA', baseUrl: 'http://8.8.8.8:18080', apiKey: 'sk-1' });
    const cfg2 = requestMock.mock.calls.at(-1)![0] as unknown as Record<string, unknown>;
    expect('testTicket' in (cfg2.data as Record<string, unknown>)).toBe(false);
  });

  it('测试结果四态解包：未知状态回落 FAILED，durationMs 缺省为 null', () => {
    expect(unwrapKbTestResult(R({ status: 'UNAUTHORIZED', message: '401', durationMs: 5 }))).toEqual({
      status: 'UNAUTHORIZED',
      message: '401',
      durationMs: 5,
      testTicket: null
    });
    expect(unwrapKbTestResult(R({ status: 'FAILED', message: '超时' })).durationMs).toBeNull();
    expect(unwrapKbTestResult(R({ status: 'WEIRD', message: 'x' })).status).toBe('FAILED');
    expect(unwrapKbTestResult(null).status).toBe('FAILED');
  });
});

describe('知识库列表 / 文档列表 / 上传 / 重试 / 删除', () => {
  it('listKbKnowledgeBases 走 GET /assistant/knowledge/knowledge-bases，documentCount 可为 null', async () => {
    requestMock.mockResolvedValueOnce(
      R([
        { id: 'kb-1', name: '制度手册', documentCount: 48 },
        { id: 'kb-2', name: '合同模板', documentCount: null }
      ]) as never
    );
    const out = await listKbKnowledgeBases();
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/knowledge-bases',
      method: 'get',
      custom: { silent: true }
    });
    expect(out).toEqual([
      { id: 'kb-1', name: '制度手册', documentCount: 48 },
      { id: 'kb-2', name: '合同模板', documentCount: null }
    ]);
  });

  it('listKbKnowledgeBases 兼容 data / items 包装与缺省名称', () => {
    expect(unwrapKbKnowledgeBases(R({ data: [{ id: 'kb-1', name: '制度手册', documentCount: 3 }] }))).toEqual([
      { id: 'kb-1', name: '制度手册', documentCount: 3 }
    ]);
    expect(unwrapKbKnowledgeBases(R({ items: [{ id: 'kb-9' }] }))).toEqual([{ id: 'kb-9', name: 'kb-9', documentCount: null }]);
    expect(unwrapKbKnowledgeBases(R(null))).toEqual([]);
  });

  it('listKbDocuments 带 / 不带 kbId 的请求参数；新响应解出 items；文档字段解包兼容蛇形别名', async () => {
    requestMock.mockResolvedValueOnce(
      R({ items: [DOCUMENT_VO], externalUnavailable: false, externalMessage: null }) as never
    );
    const list = await listKbDocuments('kb-1');
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/documents',
      method: 'get',
      params: { kbId: 'kb-1' },
      custom: { silent: true }
    });
    expect(list).toEqual({ items: [DOCUMENT_VO], externalUnavailable: false, externalMessage: null });

    requestMock.mockResolvedValueOnce(R([DOCUMENT_VO]) as never);
    const legacy = await listKbDocuments();
    const cfg = requestMock.mock.calls.at(-1)![0] as unknown as Record<string, unknown>;
    expect(cfg.params).toBeUndefined();
    expect(legacy).toEqual({ items: [DOCUMENT_VO], externalUnavailable: false, externalMessage: null });

    const alias = unwrapKbDocuments(
      R([
        {
          id: '9',
          kb_id: 'kb-2',
          external_doc_id: 'doc-9',
          file_name: '考勤制度.docx',
          upload_status: 'failed',
          error_message: '坏文件'
        }
      ])
    );
    expect(alias[0]).toMatchObject({
      id: '9',
      kbId: 'kb-2',
      externalDocId: 'doc-9',
      fileName: '考勤制度.docx',
      uploadStatus: 'FAILED',
      errorMessage: '坏文件',
      origin: 'LOCAL',
      readOnly: false
    });
    expect(unwrapKbDocuments(R(null))).toEqual([]);
  });

  it('uploadKbDocument：POST /assistant/knowledge/documents、multipart 带 kbId + file、repeatSubmit:false、带进度', async () => {
    requestMock.mockResolvedValueOnce(R({ ...DOCUMENT_VO, uploadStatus: 'PARSING' }) as never);
    const file = new File(['%PDF-1.7 hello'], '员工手册.pdf', { type: 'application/pdf' });
    const onProgress = vi.fn();
    const out = await uploadKbDocument('kb-1', file, onProgress);

    const cfg = requestMock.mock.calls.at(-1)![0] as unknown as Record<string, any>;
    expect(cfg.url).toBe('/assistant/knowledge/documents');
    expect(cfg.method).toBe('post');
    expect(cfg.headers).toEqual({ repeatSubmit: false });
    expect(cfg.custom).toEqual({ silent: true });
    expect(cfg.data instanceof FormData).toBe(true);
    expect((cfg.data as FormData).get('kbId')).toBe('kb-1');
    const sent = (cfg.data as FormData).get('file') as File;
    expect(sent.name).toBe('员工手册.pdf');
    expect(typeof cfg.onUploadProgress).toBe('function');
    cfg.onUploadProgress({ loaded: 45, total: 100 });
    expect(onProgress).toHaveBeenCalledWith(45);
    expect(out?.uploadStatus).toBe('PARSING');
  });

  it('uploadKbDocument 解包单个文档：缺 id 时用 externalDocId / 文件名兜底，未知状态回落 FAILED', () => {
    const doc = unwrapKbDocument(R({ external_doc_id: 'doc-2', file_name: 'b.md', parse_status: 'completed' }));
    expect(doc).toMatchObject({ id: 'doc-2', fileName: 'b.md', uploadStatus: 'READY' });
    expect(unwrapKbDocument(R({ file_name: 'c.pdf', upload_status: 'weird' }))?.uploadStatus).toBe('FAILED');
    expect(unwrapKbDocument(R(null))).toBeNull();
  });
  it('retryKbDocument：POST /assistant/knowledge/documents/{id}/retry；deleteKbDocument：DELETE /documents/{id}', async () => {
    requestMock.mockResolvedValueOnce(R({ ...DOCUMENT_VO, uploadStatus: 'PARSING', errorMessage: null }) as never);
    const retried = await retryKbDocument(3);
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/documents/3/retry',
      method: 'post',
      custom: { silent: true }
    });
    expect(retried?.uploadStatus).toBe('PARSING');

    requestMock.mockResolvedValueOnce(R(null) as never);
    await deleteKbDocument(3);
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/documents/3',
      method: 'delete',
      custom: { silent: true }
    });
  });
});

describe('Q3 文档列表新响应（KbDocumentListVo）与旧响应兼容', () => {
  const EXTERNAL_VO = {
    id: null,
    connectionId: null,
    kbId: 'kb-1',
    externalDocId: 'ext-9',
    fileName: '外部上传制度.pdf',
    mimeType: null,
    sizeBytes: null,
    uploadStatus: 'READY',
    errorMessage: null,
    createTime: null,
    updateTime: null,
    origin: 'EXTERNAL',
    readOnly: true
  };

  it('新响应：解出 items / externalUnavailable / externalMessage；外部行保留 id=null、origin、readOnly', () => {
    const out = unwrapKbDocumentList(
      R({ items: [DOCUMENT_VO, EXTERNAL_VO], externalUnavailable: false, externalMessage: null })
    );
    expect(out).toEqual({
      items: [DOCUMENT_VO, EXTERNAL_VO],
      externalUnavailable: false,
      externalMessage: null
    });
    expect(out.items[1].id).toBeNull();
    expect(out.items[1].externalDocId).toBe('ext-9');
    expect(out.items[1].fileName).toBe('外部上传制度.pdf');
    expect(out.items[1].origin).toBe('EXTERNAL');
    expect(out.items[1].readOnly).toBe(true);
  });

  it('降级响应：externalUnavailable=true + externalMessage；兼容蛇形字段', () => {
    const out = unwrapKbDocumentList(
      R({ items: [DOCUMENT_VO], externalUnavailable: true, externalMessage: ' 知识库服务暂不可用 ' })
    );
    expect(out.externalUnavailable).toBe(true);
    expect(out.externalMessage).toBe('知识库服务暂不可用');
    expect(out.items).toEqual([DOCUMENT_VO]);

    const snake = unwrapKbDocumentList(R({ items: [], external_unavailable: true, external_message: '连接超时' }));
    expect(snake).toEqual({ items: [], externalUnavailable: true, externalMessage: '连接超时' });
  });

  it('旧响应兼容：后端仍返回数组时按全 LOCAL、externalUnavailable=false 处理，不崩', () => {
    const legacy = { ...DOCUMENT_VO } as Record<string, unknown>;
    delete legacy.origin;
    delete legacy.readOnly;
    for (const raw of [R([legacy]), { data: R([legacy]) }, [legacy]]) {
      const out = unwrapKbDocumentList(raw);
      expect(out.externalUnavailable).toBe(false);
      expect(out.externalMessage).toBeNull();
      expect(out.items).toHaveLength(1);
      expect(out.items[0].id).toBe(3);
      expect(out.items[0].origin).toBe('LOCAL');
      expect(out.items[0].readOnly).toBe(false);
    }
    expect(unwrapKbDocumentList(R(null))).toEqual({ items: [], externalUnavailable: false, externalMessage: null });
    expect(unwrapKbDocumentList({ items: null })).toEqual({ items: [], externalUnavailable: false, externalMessage: null });
  });

  it('对象形态里缺 origin / readOnly 的旧行：默认 LOCAL / false，不崩', () => {
    const legacy = { ...DOCUMENT_VO } as Record<string, unknown>;
    delete legacy.origin;
    delete legacy.readOnly;
    const out = unwrapKbDocumentList(R({ items: [legacy], externalUnavailable: false }));
    expect(out.items[0].origin).toBe('LOCAL');
    expect(out.items[0].readOnly).toBe(false);
    expect(out.externalMessage).toBeNull();
  });

  it('listKbDocuments 端到端：统一 request + silent；返回新结构；旧数组响应也不崩', async () => {
    requestMock.mockResolvedValueOnce(
      R({ items: [EXTERNAL_VO], externalUnavailable: true, externalMessage: '外部服务不可用' }) as never
    );
    const out = await listKbDocuments('kb-1');
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/documents',
      method: 'get',
      params: { kbId: 'kb-1' },
      custom: { silent: true }
    });
    expect(out.externalUnavailable).toBe(true);
    expect(out.externalMessage).toBe('外部服务不可用');
    expect(out.items[0].origin).toBe('EXTERNAL');
    expect(out.items[0].id).toBeNull();

    requestMock.mockResolvedValueOnce(R([DOCUMENT_VO]) as never);
    const legacyOut = await listKbDocuments('kb-1');
    expect(legacyOut).toEqual({ items: [DOCUMENT_VO], externalUnavailable: false, externalMessage: null });
  });
});

describe('错误识别与人话文案', () => {
  it('PRIVATE_NETWORK_CONFIRM_REQUIRED：msg / message / response.data.msg / data.errorCode 都能识别', () => {
    expect(isPrivateNetworkConfirmRequired({ message: 'PRIVATE_NETWORK_CONFIRM_REQUIRED' })).toBe(true);
    expect(isPrivateNetworkConfirmRequired({ response: { data: { msg: '保存失败：PRIVATE_NETWORK_CONFIRM_REQUIRED' } } })).toBe(true);
    expect(isPrivateNetworkConfirmRequired({ data: { errorCode: 'PRIVATE_NETWORK_CONFIRM_REQUIRED' } })).toBe(true);
    expect(isPrivateNetworkConfirmRequired('PRIVATE_NETWORK_CONFIRM_REQUIRED')).toBe(true);
    expect(isPrivateNetworkConfirmRequired({ message: 'SSRF_BLOCKED' })).toBe(false);
    expect(isPrivateNetworkConfirmRequired(null)).toBe(false);
  });

  it('kbErrorMessage：后端原话优先（BusinessError.message / response.data.msg / msg），没有就用兜底', () => {
    expect(kbErrorMessage({ message: '密钥无效' }, '默认')).toBe('密钥无效');
    expect(kbErrorMessage({ response: { data: { msg: '服务地址不可达' } } }, '默认')).toBe('服务地址不可达');
    expect(kbErrorMessage({ msg: '网络错误' }, '默认')).toBe('网络错误');
    expect(kbErrorMessage('字符串错误', '默认')).toBe('字符串错误');
    expect(kbErrorMessage({}, '默认')).toBe('默认');
    expect(kbErrorMessage(null, '默认')).toBe('默认');
  });

  it('kbUploadErrorMessage：保留后端可读中文原话，空时给兜底', () => {
    expect(kbUploadErrorMessage({ message: '该知识库已存在相同内容的文档' })).toBe('该知识库已存在相同内容的文档');
    expect(kbUploadErrorMessage({ message: '知识库服务暂时不可用' })).toBe('知识库服务暂时不可用');
    expect(kbUploadErrorMessage({ response: { data: { msg: '单个文件不能超过 50 MB' } } })).toBe('单个文件不能超过 50 MB');
    expect(kbUploadErrorMessage(null)).toBe('上传失败，请稍后重试');
  });
});

const CALL_LOG_PAGE_CAMEL = {
  total: 45,
  pageNum: 1,
  pageSize: 20,
  retentionDays: 90,
  items: [
    {
      id: '1888000000000000001',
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
      createTime: '2026-12-23 14:20:00'
    }
  ],
  summary: {
    totalCalls: 12,
    citationHitCount: 8,
    citationHitRate: 66.7,
    acceptancePassed: 10,
    acceptanceTotal: 10,
    acceptanceCheckedAt: '2026-12-28',
    acceptanceMethod: '本地模拟连接自动验收（固定 10 题要点命中）；真实 WeKnora 内容待部署环境复测'
  }
};

describe('检索日志解包（GET /call-logs）', () => {
  it('完整 camelCase：R 包装 / AxiosResponse 套 R / 裸对象解出同一份分页与汇总', () => {
    for (const raw of [R(CALL_LOG_PAGE_CAMEL), { data: R(CALL_LOG_PAGE_CAMEL) }, CALL_LOG_PAGE_CAMEL]) {
      const page = unwrapKbCallLogPage(raw);
      expect(page.total).toBe(45);
      expect(page.pageNum).toBe(1);
      expect(page.pageSize).toBe(20);
      expect(page.retentionDays).toBe(90);
      expect(page.items).toHaveLength(1);
      expect(page.items[0]).toEqual(CALL_LOG_PAGE_CAMEL.items[0]);
      expect(page.summary).toEqual(CALL_LOG_PAGE_CAMEL.summary);
    }
  });

  it('snake_case 兼容：旧行 queryText 为 null；字段逐个对位', () => {
    const page = unwrapKbCallLogPage(
      R({
        total: '3',
        page_num: '2',
        page_size: '50',
        retention_days: 90,
        items: [
          {
            id: 9001,
            connection_id: 'conn-9',
            connection_name: null,
            expert_id: 5,
            query_text: null,
            query_hash: 'only-hash',
            hit_count: '0',
            duration_ms: null,
            status: 'blocked',
            error_type: 'KB_BLOCKED',
            trigger_type: 'SYSTEM',
            create_time: '2026-12-22 09:05:00'
          }
        ],
        summary: {
          total_calls: 20,
          citation_hit_count: 5,
          citation_hit_rate: 25,
          acceptance_passed: null,
          acceptance_total: 10,
          acceptance_checked_at: null,
          acceptance_method: null
        }
      })
    );
    expect(page.total).toBe(3);
    expect(page.pageNum).toBe(2);
    expect(page.pageSize).toBe(50);
    expect(page.items[0]).toMatchObject({
      id: 9001,
      connectionId: 'conn-9',
      connectionName: null,
      expertId: 5,
      queryText: null,
      queryHash: 'only-hash',
      hitCount: 0,
      durationMs: null,
      status: 'BLOCKED',
      errorType: 'KB_BLOCKED',
      triggerType: 'SYSTEM',
      createTime: '2026-12-22 09:05:00'
    });
    expect(page.summary).toEqual({
      totalCalls: 20,
      citationHitCount: 5,
      citationHitRate: 25,
      acceptancePassed: null,
      acceptanceTotal: 10,
      acceptanceCheckedAt: null,
      acceptanceMethod: null
    });
  });

  it('缺省与异常输入回落安全默认值：空页、未知状态按失败、命中数缺省 0、分页封顶 100', () => {
    const empty = unwrapKbCallLogPage(null);
    expect(empty).toEqual({
      total: 0,
      pageNum: 1,
      pageSize: 20,
      retentionDays: 90,
      items: [],
      summary: {
        totalCalls: 0,
        citationHitCount: 0,
        citationHitRate: null,
        acceptancePassed: null,
        acceptanceTotal: null,
        acceptanceCheckedAt: null,
        acceptanceMethod: null
      }
    });
    const weird = unwrapKbCallLogPage(
      R({
        pageNum: 0,
        pageSize: 500,
        items: [{ id: 'x', status: 'weird', query_text: '  问题  ' }]
      })
    );
    expect(weird.total).toBe(1);
    expect(weird.pageNum).toBe(1);
    expect(weird.pageSize).toBe(100);
    expect(weird.items[0].status).toBe('ERROR');
    expect(weird.items[0].hitCount).toBe(0);
    expect(weird.items[0].queryText).toBe('问题');
    expect(weird.retentionDays).toBe(90);
  });

  it('buildKbCallLogParams：默认值与封顶；可选筛选空值不发送，状态非法不发送', () => {
    expect(buildKbCallLogParams()).toEqual({ pageNum: 1, pageSize: 20 });
    expect(buildKbCallLogParams({ pageNum: 0, pageSize: 500 })).toEqual({ pageNum: 1, pageSize: 100 });
    expect(buildKbCallLogParams({ pageNum: 3, pageSize: 10 })).toEqual({ pageNum: 3, pageSize: 10 });
    expect(
      buildKbCallLogParams({
        pageNum: 2,
        status: 'blocked',
        connectionId: 100,
        keyword: ' 请假 ',
        from: '2026-12-01',
        to: '2026-12-28'
      })
    ).toEqual({
      pageNum: 2,
      pageSize: 20,
      status: 'BLOCKED',
      connectionId: 100,
      keyword: '请假',
      from: '2026-12-01',
      to: '2026-12-28'
    });
    expect(
      buildKbCallLogParams({
        status: 'NOPE',
        connectionId: '',
        keyword: '   ',
        from: '',
        to: ''
      })
    ).toEqual({ pageNum: 1, pageSize: 20 });
    expect(buildKbCallLogParams({ connectionId: 'conn-9' })).toEqual({
      pageNum: 1,
      pageSize: 20,
      connectionId: 'conn-9'
    });
  });

  it('listKbCallLogs 走统一 request、GET /assistant/knowledge/call-logs、silent，并解包分页', async () => {
    requestMock.mockResolvedValueOnce(R(CALL_LOG_PAGE_CAMEL) as never);
    const page = await listKbCallLogs();
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/call-logs',
      method: 'get',
      params: { pageNum: 1, pageSize: 20 },
      custom: { silent: true }
    });
    expect(page.total).toBe(45);
    expect(page.items[0].queryText).toBe('请假流程是什么');
  });

  it('isKbForbiddenError：业务码 403 / HTTP 403 / response.data.code=403 识别；其余不误判', () => {
    expect(isKbForbiddenError({ code: 403 })).toBe(true);
    expect(isKbForbiddenError({ response: { status: 403 } })).toBe(true);
    expect(isKbForbiddenError({ response: { data: { code: 403 } } })).toBe(true);
    expect(isKbForbiddenError({ status: 403 })).toBe(true);
    expect(isKbForbiddenError({ code: 500 })).toBe(false);
    expect(isKbForbiddenError({ response: { status: 500 } })).toBe(false);
    expect(isKbForbiddenError(new Error('检索日志接口挂了'))).toBe(false);
    expect(isKbForbiddenError(null)).toBe(false);
  });
});
