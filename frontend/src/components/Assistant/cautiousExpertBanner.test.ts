/**
 * @vitest-environment jsdom
 *
 * 对话审慎横幅 + 工作台接线守卫（W6 F1；拍板 Q5-1 / 计划 §5.4）。
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import type { App } from 'vue';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import type { ExpertDetailVo } from '@/api/smartdock/assistant/expert';

const getExpertMock = vi.fn();

vi.mock('@/api/smartdock/assistant/expert', async (importOriginal) => {
  const actual = await importOriginal<typeof import('@/api/smartdock/assistant/expert')>();
  return { ...actual, getExpert: (...args: unknown[]) => getExpertMock(...args) };
});

import CautiousExpertBanner from './CautiousExpertBanner.vue';
import { unwrapExpertDetail, unwrapExperts } from '@/api/smartdock/assistant/expert';

const HERE = path.dirname(fileURLToPath(import.meta.url));

function detail(extra: Partial<ExpertDetailVo> = {}): ExpertDetailVo {
  return {
    id: 'exp-1',
    slug: 'fin',
    name: '财务分析顾问',
    color: null,
    category: '金融',
    tags: [],
    quickPrompts: [],
    description: '',
    publishStatus: 'shared',
    sourceKind: 'package',
    builtin: false,
    enabled: true,
    canEdit: false,
    cautious: true,
    kbEnforced: true,
    disclaimer: '金融分析内容仅作辅助参考，不构成投资建议，不替代持牌投资顾问判断。',
    prohibited: ['不推荐具体个股或基金', '不承诺收益'],
    ...extra
  };
}

let app: App | null = null;
let host: HTMLElement | null = null;

async function flush(times = 12): Promise<void> {
  for (let i = 0; i < times; i += 1) {
    await Promise.resolve();
    await nextTick();
  }
}

async function mount(props: Record<string, unknown>): Promise<HTMLElement> {
  host = document.createElement('div');
  document.body.appendChild(host);
  app = createApp({ render: () => h(CautiousExpertBanner, props) });
  app.mount(host);
  await flush();
  return host;
}

afterEach(() => {
  app?.unmount();
  app = null;
  host?.remove();
  host = null;
  document.body.innerHTML = '';
  getExpertMock.mockReset();
});

describe('CautiousExpertBanner', () => {
  it('cautious=true 且元数据齐：显示审慎内容/仅作辅助参考横幅，可展开免责声明与禁止项（不再请求详情）', async () => {
    const root = await mount({
      expert: { id: 'exp-1', name: '财务分析顾问', cautious: true, disclaimer: detail().disclaimer, prohibited: detail().prohibited }
    });
    const banner = root.querySelector('[data-cautious-banner]') as HTMLElement;
    expect(banner).not.toBeNull();
    expect(banner.textContent).toContain('审慎内容');
    expect(banner.textContent).toContain('仅作辅助参考');
    expect(banner.textContent).toContain('财务分析顾问');
    expect(getExpertMock).not.toHaveBeenCalled();

    const toggle = banner.querySelector('button') as HTMLButtonElement;
    expect(toggle.getAttribute('aria-expanded')).toBe('false');
    toggle.click();
    await flush(2);
    expect(banner.querySelector('[data-cautious-boundary]')?.textContent).toContain('金融分析内容仅作辅助参考');
    expect(banner.querySelector('[data-cautious-boundary]')?.textContent).toContain('不推荐具体个股或基金');
    expect(banner.querySelector('[data-cautious-boundary]')?.textContent).toContain('不承诺收益');
    expect(banner.getAttribute('aria-expanded') ?? toggle.getAttribute('aria-expanded')).toBe('true');
  });

  it('列表只带 cautious=true（缺 disclaimer/prohibited）：按专家 id 调详情补取后展示安全边界', async () => {
    getExpertMock.mockResolvedValueOnce(detail({ id: 'exp-2' }));
    const root = await mount({ expert: { id: 'exp-2', name: '投研助理', cautious: true } });
    expect(getExpertMock).toHaveBeenCalledWith('exp-2');
    const boundary = root.querySelector('[data-cautious-boundary]') as HTMLElement;
    expect(boundary).not.toBeNull();
    expect(boundary.textContent).toContain('不替代持牌投资顾问');
    expect(boundary.textContent).toContain('不推荐具体个股或基金');
  });

  it('补取失败 / disclaimer 与 prohibited 都为空：横幅仍在，不渲染空的安全边界块也不报错', async () => {
    getExpertMock.mockRejectedValueOnce(new Error('404'));
    const root = await mount({ expert: { id: 'exp-3', name: '社工顾问', cautious: true } });
    const banner = root.querySelector('[data-cautious-banner]') as HTMLElement;
    expect(banner).not.toBeNull();
    expect(root.querySelector('[data-cautious-boundary]')).toBeNull();

    app?.unmount();
    host?.remove();
    getExpertMock.mockReset();
    const root2 = await mount({
      expert: { id: 'exp-4', name: '社工顾问', cautious: true, disclaimer: '', prohibited: [] }
    });
    expect(root2.querySelector('[data-cautious-banner]')).not.toBeNull();
    expect(root2.querySelector('[data-cautious-boundary]')).toBeNull();
  });

  it('非审慎专家（cautious=false 或缺字段）不渲染横幅，也不请求详情', async () => {
    const root = await mount({ expert: { id: 'exp-5', name: '软件工程专家', cautious: false } });
    expect(root.querySelector('[data-cautious-banner]')).toBeNull();
    expect(getExpertMock).not.toHaveBeenCalled();

    app?.unmount();
    host?.remove();
    const root2 = await mount({ expert: null });
    expect(root2.querySelector('[data-cautious-banner]')).toBeNull();
  });
});

describe('expert.ts 审慎字段与接线守卫（W6 F1）', () => {
  it('unwrapExpertDetail / unwrapExperts 兼容 camel/snake 的 cautious/kbEnforced/disclaimer/prohibited', () => {
    const d = unwrapExpertDetail({
      code: 200,
      data: { id: '1', name: '金融顾问', cautious: true, kb_enforced: '1', disclaimer: '免责', prohibited: ['不推荐个股'] }
    });
    expect(d?.cautious).toBe(true);
    expect(d?.kbEnforced).toBe(true);
    expect(d?.disclaimer).toBe('免责');
    expect(d?.prohibited).toEqual(['不推荐个股']);

    const list = unwrapExperts({ code: 200, data: { items: [{ id: 2, name: 'A', cautious: false, kb_enforced: 0 }, { id: 3, name: 'B', cautious: true }] } });
    expect(list[0].cautious).toBe(false);
    expect(list[0].kbEnforced).toBe(false);
    expect(list[1].cautious).toBe(true);
    expect(list[1].kbEnforced).toBe(false);
  });

  it('源码接线守卫（Q6-1 改版）：工作台不再挂载顶部审慎横幅，改由输入框下方灰字行 + 非模态提醒卡接管；安装弹窗不写死健康/社工', () => {
    const ws = fs.readFileSync(path.resolve(HERE, 'AssistantWorkspace.vue'), 'utf8');
    expect(ws).not.toContain('CautiousExpertBanner');
    expect(ws).toContain("import CautiousExpertReminder from './CautiousExpertReminder.vue';");
    expect(ws).toContain('<CautiousExpertReminder');
    expect(ws).toContain(':cautious-expert="selectedExpert"');
    expect(ws).toContain('@cautious-detail="openCautiousReminder"');
    const bannerSrc = fs.readFileSync(path.resolve(HERE, 'CautiousExpertBanner.vue'), 'utf8');
    expect(bannerSrc).toContain('v-if="isCautious"');
    // 原组件保留但不再挂载；免责声明/禁止项补取逻辑抽到共享模块，由提醒卡复用
    const noticeSrc = fs.readFileSync(path.resolve(HERE, 'cautiousNotice.ts'), 'utf8');
    expect(noticeSrc).toContain('getExpert(');
    expect(noticeSrc).toContain('loadCautiousBoundary');

    const panel = fs.readFileSync(
      path.resolve(HERE, '../../views/smartdock/agent/expertPackage/ExpertPackagePanel.vue'),
      'utf8'
    );
    expect(panel).not.toContain('健康 / 社工');
    expect(panel).not.toContain('不替代医生');
    expect(panel).toContain('prohibited');
    expect(panel).toContain('disclaimer');

    const detailDlg = fs.readFileSync(
      path.resolve(HERE, '../../views/smartdock/agent/expertPackage/PackageDetailDialog.vue'),
      'utf8'
    );
    expect(detailDlg).toContain('预览：尚未安装（可查看详情与验收记录）');
    expect(detailDlg).toContain('内置推荐目录 · 随应用发版');
    expect(detailDlg).toContain('版本更新记录');
  });
});
