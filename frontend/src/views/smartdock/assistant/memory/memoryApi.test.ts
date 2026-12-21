import { beforeEach, describe, expect, it, vi } from 'vitest';

const { requestMock } = vi.hoisted(() => ({ requestMock: vi.fn() }));
vi.mock('@/utils/request', () => ({ default: requestMock }));

import {
  applyAssistantMemoryConsolidation,
  discardAssistantMemoryConsolidation,
  editAssistantMemory,
  getAssistantMemoryOverview,
  listAssistantMemoryConsolidation,
  restoreAssistantMemoryConsolidation
} from '@/api/smartdock/assistant';

describe('记忆页 P0 接口封装（走 utils/request）', () => {
  beforeEach(() => {
    requestMock.mockReset();
    requestMock.mockResolvedValue({ code: 200, msg: 'ok', data: null });
  });

  it('editAssistantMemory 兼容旧的只传正文：字符串包成 { content }', async () => {
    await editAssistantMemory('7202', '旧正文');
    expect(requestMock).toHaveBeenCalledWith({
      url: '/assistant/memory/7202/edit',
      method: 'post',
      data: { content: '旧正文' }
    });
  });

  it('editAssistantMemory 传结构化对象：6 个字段原样提交', async () => {
    const body = {
      content: '正文',
      title: '标题',
      summary: '摘要',
      why: '为什么记',
      appliesWhen: '何时用',
      relatedIds: ['7203', '7204']
    };
    await editAssistantMemory('7202', body);
    expect(requestMock).toHaveBeenCalledWith({
      url: '/assistant/memory/7202/edit',
      method: 'post',
      data: body
    });
  });

  it('getAssistantMemoryOverview GET /assistant/memory/overview', async () => {
    await getAssistantMemoryOverview();
    expect(requestMock).toHaveBeenCalledWith({
      url: '/assistant/memory/overview',
      method: 'get'
    });
  });
});

describe('记忆页 P3 自动整理接口封装（走 utils/request）', () => {
  beforeEach(() => {
    requestMock.mockReset();
    requestMock.mockResolvedValue({ code: 200, msg: 'ok', data: null });
  });

  it('listAssistantMemoryConsolidation GET /assistant/memory/consolidation/list（静默通道：后端未上线时不弹错）', async () => {
    await listAssistantMemoryConsolidation();
    expect(requestMock).toHaveBeenCalledWith({
      url: '/assistant/memory/consolidation/list',
      method: 'get',
      custom: { silent: true }
    });
  });

  it('三个动作都是 POST，编号拼在路径里（字符串 / 数字都行）', async () => {
    await applyAssistantMemoryConsolidation('7202612200000000001');
    expect(requestMock).toHaveBeenCalledWith({
      url: '/assistant/memory/consolidation/7202612200000000001/apply',
      method: 'post'
    });
    await discardAssistantMemoryConsolidation('7202');
    expect(requestMock).toHaveBeenCalledWith({
      url: '/assistant/memory/consolidation/7202/discard',
      method: 'post'
    });
    await restoreAssistantMemoryConsolidation(7203);
    expect(requestMock).toHaveBeenCalledWith({
      url: '/assistant/memory/consolidation/7203/restore',
      method: 'post'
    });
  });
});
