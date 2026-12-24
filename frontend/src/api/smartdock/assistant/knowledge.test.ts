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
  buildKbConnectionPayload,
  buildKbTestPayload,
  deleteKbDocument,
  getKbConnection,
  isPrivateNetworkConfirmRequired,
  kbErrorMessage,
  kbUploadErrorMessage,
  listKbDocuments,
  listKbKnowledgeBases,
  listKbProviders,
  retryKbDocument,
  saveKbConnection,
  testKbConnection,
  unwrapKbConnection,
  unwrapKbDocument,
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
  updateTime: '2026-12-23 14:00:00'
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
      baseUrl: 'http://192.168.3.12:18080',
      apiKey: '',
      workspaceRef: 'ws-a',
      allowedKbIds: ['kb-1'],
      kbNames: { 'kb-1': '制度手册' },
      allowPrivateNetwork: true
    };
    const payload = buildKbTestPayload(inputWithExtras);
    expect(payload).toEqual({
      provider: 'WEKNORA',
      baseUrl: 'http://192.168.3.12:18080',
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

  it('listKbDocuments 带 / 不带 kbId 的请求参数；文档字段解包兼容蛇形别名', async () => {
    requestMock.mockResolvedValueOnce(R([DOCUMENT_VO]) as never);
    const list = await listKbDocuments('kb-1');
    expect(requestMock).toHaveBeenLastCalledWith({
      url: '/assistant/knowledge/documents',
      method: 'get',
      params: { kbId: 'kb-1' },
      custom: { silent: true }
    });
    expect(list[0]).toEqual(DOCUMENT_VO);

    requestMock.mockResolvedValueOnce(R([DOCUMENT_VO]) as never);
    await listKbDocuments();
    const cfg = requestMock.mock.calls.at(-1)![0] as unknown as Record<string, unknown>;
    expect(cfg.params).toBeUndefined();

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
      errorMessage: '坏文件'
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
