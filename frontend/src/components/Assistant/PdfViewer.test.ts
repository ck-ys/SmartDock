// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp, h, nextTick, type App } from 'vue';
import PdfViewer from './PdfViewer.vue';

vi.mock('pdfjs-dist/build/pdf.worker.min.mjs?worker', () => ({ default: class {} }));
vi.mock('pdfjs-dist', () => ({
  GlobalWorkerOptions: {},
  getDocument: () => ({ promise: Promise.resolve({
    numPages: 2,
    destroy: async () => {},
    getPage: async (page: number) => ({
      getViewport: ({ scale }: { scale: number }) => ({ width: (page === 1 ? 612 : 792) * scale, height: 900 * scale }),
      render: () => ({ promise: Promise.resolve() })
    })
  }) })
}));

let app: App;
let resize: () => void;
let width: number;
const host = document.createElement('div');
const canvasWidth = () => parseInt(host.querySelector('canvas')!.style.width, 10);
async function flush() {
  for (let i = 0; i < 6; i++) await nextTick();
}
async function press(selector: string, index: number) {
  const button = host.querySelectorAll<HTMLButtonElement>(selector)[index];
  expect(button.disabled).toBe(false);
  button.click();
  await flush();
}

describe('PDF 按文件栏宽度缩放', () => {
  beforeEach(() => {
    resize = () => {};
    vi.stubGlobal('ResizeObserver', class {
      constructor(callback: ResizeObserverCallback) { resize = () => callback([], this as unknown as ResizeObserver); }
      observe() {}
      disconnect() {}
    });
    vi.spyOn(HTMLElement.prototype, 'clientWidth', 'get').mockImplementation(() => width);
    vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({ setTransform: vi.fn() } as unknown as CanvasRenderingContext2D);
  });
  afterEach(() => {
    app.unmount();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  });

  it.each([226, 366, 445])('栏宽 %i，缩放、翻页、改栏宽均以当前可用宽度为基准', async (initial) => {
    width = initial;
    app = createApp({ render: () => h(PdfViewer, { data: new Uint8Array([1]) }) });
    app.mount(host);
    await flush();
    const fit = initial - 16;
    const first = host.querySelector<HTMLButtonElement>('.pv-b')!;
    expect(first.textContent).toBe('已在首页');
    expect(first.disabled).toBe(true);
    expect(canvasWidth()).toBeCloseTo(fit, -1);
    await press('.pv-b-zoom', 0);
    expect(canvasWidth()).toBeCloseTo(fit * 0.8, -1);
    expect(host.textContent).toContain('80%');
    await press('.pv-b', 1);
    expect(host.textContent).toContain('已在末页');
    expect(canvasWidth()).toBeCloseTo(fit * 0.8, -1);
    width = 516;
    resize();
    await flush();
    expect(canvasWidth()).toBeCloseTo(400, -1);
    await press('.pv-b-zoom', 1);
    expect(canvasWidth()).toBeCloseTo(500, -1);
    expect(host.textContent).toContain('100%');
    expect(host.querySelectorAll<HTMLButtonElement>('.pv-b')[1].disabled).toBe(true);
    for (let n = 0; n < 3; n++) await press('.pv-b-zoom', 0);
    const minus = host.querySelector<HTMLButtonElement>('.pv-b-zoom')!;
    expect(minus.disabled).toBe(true);
    expect(minus.textContent).toBe('最小');
    expect(host.textContent).toContain('50%');
    // PDF 视口按页宽乘浮点倍率，画布取整与实测一样允许 1 像素误差。
    expect(Math.abs(canvasWidth() - 250)).toBeLessThanOrEqual(1);
  });
});
