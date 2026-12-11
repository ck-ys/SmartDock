/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it } from 'vitest';
import { createApp, h } from 'vue';
import ListState from './index.vue';

/** ListState 的 error 支持 boolean | string；字符串应当直接作为错误文案展示 */
function mount(props: Record<string, unknown>) {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({ render: () => h(ListState, props) });
  app.mount(host);
  return { host, app };
}

const mounted: Array<{ host: HTMLDivElement; app: ReturnType<typeof createApp> }> = [];
afterEach(() => {
  while (mounted.length) {
    const { host, app } = mounted.pop()!;
    app.unmount();
    host.remove();
  }
});

function mountTracked(props: Record<string, unknown>) {
  const m = mount(props);
  mounted.push(m);
  return m;
}

describe('ListState 错误态', () => {
  it('error 传字符串时，字符串就是错误文案', () => {
    const { host } = mountTracked({ error: '接口返回 500：数据库连接超时' });
    expect(host.querySelector('.ui-liststate__hint')?.textContent?.trim()).toBe('接口返回 500：数据库连接超时');
  });

  it('error 传 true 时仍用 errorText（默认或自定义）', () => {
    const { host } = mountTracked({ error: true, errorText: '自定义错误说明' });
    expect(host.querySelector('.ui-liststate__hint')?.textContent?.trim()).toBe('自定义错误说明');
  });
});
