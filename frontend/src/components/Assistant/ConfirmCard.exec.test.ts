import { beforeEach, describe, expect, it } from 'vitest';
import { createApp, h, nextTick } from 'vue';
import ConfirmCard from './ConfirmCard.vue';
import type { HitlAsk } from './useAssistant';

/**
 * 写文件总板 v1.2（2026-12-06）Q14-1 / STEP 6：跑脚本确认卡的卡面。
 *
 * 板上要求：确认卡带脚本原文；写清工作目录、读 / 写哪些文件；隔离说明跟着写；
 * 确认不能推翻前两层，也没有免确认通道。
 *
 * @vitest-environment jsdom
 */
function ask(toolInput: Record<string, unknown>): HitlAsk {
  return {
    interruptId: 't1:call-exec',
    pendingIds: ['t1:call-exec'],
    toolName: 'execute',
    toolInput,
    cardState: 'pending'
  };
}

async function flush(): Promise<void> {
  await nextTick();
  await Promise.resolve();
  await nextTick();
}

async function mount(a: HitlAsk): Promise<HTMLElement> {
  const host = document.createElement('div');
  document.body.appendChild(host);
  const app = createApp({ render: () => h(ConfirmCard, { ask: a, threadId: 't-exec' }) });
  app.mount(host);
  await flush();
  return host;
}

describe('确认卡：运行脚本', () => {
  beforeEach(() => {
    document.body.innerHTML = '';
  });

  it('卡面：脚本原文逐字、工作目录、读写范围、隔离说明、按钮人话', async () => {
    const command = 'python3 -c "print(1)" && ls -la';
    const root = await mount(ask({ command, timeout: 15 }));

    const text = root.textContent ?? '';
    expect(text).toContain('确认要在隔离容器里跑这段脚本吗');
    expect(text).toContain('运行脚本');
    expect(text).toContain(command);
    expect(text).toContain('/work');
    expect(text).toContain('会读 / 写：本会话文件夹');
    expect(text).toContain('断网 / 只读根看部署');
    expect(text).not.toContain('不联网');
    expect(text).toContain('非 root');
    expect(text).toContain('最多 15 秒');
    expect(text).toContain('内存 512 MB');
    expect(text).toContain('原件不会被写回');

    const go = root.querySelector('.cf-go') as HTMLButtonElement;
    expect(go.textContent).toContain('确认运行');
    // 免确认通道关掉（Q14：确认不能推翻前两层）
    const cbx = root.querySelector('label.cbx input[type=checkbox]') as HTMLInputElement | null;
    expect(cbx).not.toBeNull();
    expect(cbx!.disabled).toBe(true);
  });

  it('没给 timeout：按默认 120 秒说', async () => {
    const root = await mount(ask({ command: 'ls' }));
    expect(root.textContent ?? '').toContain('最多 120 秒');
  });

  it('给了 timeout：5–14400 秒内照写，越界回默认 120 秒', async () => {
    // 后端上限已放到 4 小时（14400 秒）：确认卡不能还按旧的 600 秒截断
    const long = await mount(ask({ command: 'sleep 3600', timeout: 3600 }));
    expect(long.textContent ?? '').toContain('最多 3600 秒');

    const cap = await mount(ask({ command: 'sleep 14400', timeout: 14400 }));
    expect(cap.textContent ?? '').toContain('最多 14400 秒');

    const over = await mount(ask({ command: 'sleep 14401', timeout: 14401 }));
    expect(over.textContent ?? '').toContain('最多 120 秒');
  });
});
