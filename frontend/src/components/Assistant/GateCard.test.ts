/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it, vi } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp, h, nextTick, ref } from 'vue';
import type { App } from 'vue';
import GateCard from './GateCard.vue';

/** 2026-12-25 设计板 Q7 方案一：真模态门卡（Teleport / 焦点锁 / Esc 取消 / 回车确认 / 焦点归还）。 */

const apps: Array<{ app: App; root: HTMLElement; trigger: HTMLButtonElement }> = [];

function mountGate(onOk = vi.fn(), onCancel = vi.fn(), message = '帮我总结这份合同') {
  const trigger = document.createElement('button');
  trigger.textContent = '打开前焦点';
  document.body.appendChild(trigger);
  trigger.focus();
  const root = document.createElement('div');
  document.body.appendChild(root);
  const app = createApp({
    render: () => h(GateCard, { message, onOk, onCancel })
  });
  app.mount(root);
  apps.push({ app, root, trigger });
  return { onOk, onCancel, trigger };
}

async function flush(): Promise<void> {
  await nextTick();
  await nextTick();
}

function key(el: Element, k: string, shiftKey = false): void {
  el.dispatchEvent(new KeyboardEvent('keydown', { key: k, shiftKey, bubbles: true, cancelable: true }));
}

afterEach(() => {
  while (apps.length) {
    const { app, root, trigger } = apps.pop()!;
    app.unmount();
    root.remove();
    trigger.remove();
  }
  document.body.innerHTML = '';
});

describe('GateCard 真模态门卡（Q7 方案一）', () => {
  it('Teleport 到 body 全屏遮罩，role=alertdialog + aria-modal，展示待发消息', async () => {
    mountGate();
    await flush();
    const gate = document.querySelector('.dcs-gate');
    const dialog = document.querySelector('.gcard');
    expect(gate).toBeTruthy();
    // 真 Teleport 到 body 根级：不只停在组件源码里有 <Teleport> 标签（变异守卫 2026-12-26）
    expect(gate?.parentElement).toBe(document.body);
    expect(dialog?.getAttribute('role')).toBe('alertdialog');
    expect(dialog?.getAttribute('aria-modal')).toBe('true');
    expect(dialog?.textContent).toContain('帮我总结这份合同');
    expect(document.body.querySelector('.g-ok')?.textContent).toBe('继续发送');
  });

  it('源码守卫：门卡必须 Teleport 到 body（整页遮罩，不困在聊天区的局部容器里）', () => {
    const here = path.dirname(fileURLToPath(import.meta.url));
    const src = fs.readFileSync(path.join(here, 'GateCard.vue'), 'utf8');
    expect(src).toContain('<Teleport to="body">');
  });

  it('打开后焦点落在「继续发送」，Tab / Shift+Tab 在卡内两项循环不逃逸', async () => {
    mountGate();
    await flush();
    const dialog = document.querySelector('.gcard') as HTMLElement;
    const cancel = document.querySelector('.g-cancel') as HTMLButtonElement;
    const ok = document.querySelector('.g-ok') as HTMLButtonElement;
    expect(document.activeElement).toBe(ok);

    // ok 是最后一个，Tab 回绕到第一个（取消）
    key(dialog, 'Tab');
    expect(document.activeElement).toBe(cancel);
    // 第一个 Shift+Tab 回绕到最后一个（继续发送）
    key(dialog, 'Tab', true);
    expect(document.activeElement).toBe(ok);
  });

  it('Esc 只发 cancel 不发 ok，且不冒泡到外层（宿主外层 Esc 处理不重复触发）', async () => {
    const onCancel = vi.fn();
    const onOk = vi.fn();
    const outer = vi.fn();
    document.addEventListener('keydown', outer);
    try {
      mountGate(onOk, onCancel);
      await flush();
      const dialog = document.querySelector('.gcard') as HTMLElement;
      key(dialog, 'Escape');
      expect(onCancel).toHaveBeenCalledTimes(1);
      expect(onOk).not.toHaveBeenCalled();
      expect(outer).not.toHaveBeenCalled();
    } finally {
      document.removeEventListener('keydown', outer);
    }
  });

  it('回车在弹窗内发 ok；焦点在按钮上按回车不重复触发（交给原生 click）', async () => {
    const onCancel = vi.fn();
    const onOk = vi.fn();
    mountGate(onOk, onCancel);
    await flush();
    const dialog = document.querySelector('.gcard') as HTMLElement;
    const ok = document.querySelector('.g-ok') as HTMLButtonElement;
    key(ok, 'Enter');
    expect(onOk).not.toHaveBeenCalled();
    key(dialog, 'Enter');
    expect(onOk).toHaveBeenCalledTimes(1);
    expect(onCancel).not.toHaveBeenCalled();
  });

  it('点遮罩取消；点卡片本体不取消；按钮点击各自发事件', async () => {
    const onCancel = vi.fn();
    const onOk = vi.fn();
    mountGate(onOk, onCancel);
    await flush();
    const gate = document.querySelector('.dcs-gate') as HTMLElement;
    const dialog = document.querySelector('.gcard') as HTMLElement;
    const cancel = document.querySelector('.g-cancel') as HTMLButtonElement;
    const ok = document.querySelector('.g-ok') as HTMLButtonElement;
    dialog.click();
    expect(onCancel).not.toHaveBeenCalled();
    gate.click();
    expect(onCancel).toHaveBeenCalledTimes(1);
    cancel.click();
    expect(onCancel).toHaveBeenCalledTimes(2);
    ok.click();
    expect(onOk).toHaveBeenCalledTimes(1);
  });

  it('卸载时把焦点还给打开前的元素（输入框/触发钮）', async () => {
    const { trigger } = mountGate();
    await flush();
    expect(document.activeElement).not.toBe(trigger);
    const root = document.querySelector('.gcard')?.closest('body');
    expect(root).toBeTruthy();
    // 只卸载 GateCard 宿主（afterEach 还会统一收尾，这里先单独卸一个 app）
    const last = apps.pop()!;
    last.app.unmount();
    last.root.remove();
    expect(document.activeElement).toBe(trigger);
    last.trigger.remove();
  });
});
