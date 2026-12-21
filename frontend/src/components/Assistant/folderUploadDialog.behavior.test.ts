/**
 * @vitest-environment jsdom
 */
import { afterEach, describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { createApp, h, isRef, nextTick, ref, type App, type Ref } from 'vue';
import FolderUploadDialog, { isDuplicateFolderName } from './FolderUploadDialog.vue';

/**
 * 重名提醒跟着输入框里的名字走（2026-12-20 F8 真机查出）：原先只在打开弹框那一刻按「本地文件夹名」算一次开关，
 * 于是默认文件夹名重名时、用户改成没人用的名字仍被说「已有同名项目「<新名字>」」；默认文件夹名不重名时、
 * 用户把名字改成已有项目的名字却一句提醒都没有——两个方向都错。
 */
const PLAN = {
  files: ['a.md', 'b.md'],
  accepted: [
    { relPath: 'fw/a.md', size: 10, file: new File(['x'], 'a.md') },
    { relPath: 'fw/b.md', size: 10, file: new File(['x'], 'b.md') }
  ],
  rejected: [],
  totalBytes: 20
};
const HINT_ZHOU = '已有同名项目「周会材料」：建议改个名（如「周会材料-2」），否则左栏会出现两个同名项目，无法区分。';

describe('isDuplicateFolderName（纯函数）', () => {
  it('去掉首尾空白后逐字比；空白名字、空名单、没给名单都不算重名', () => {
    expect(isDuplicateFolderName('周会材料', ['周会材料'])).toBe(true);
    expect(isDuplicateFolderName(' 周会材料 ', [' 周会材料'])).toBe(true);
    expect(isDuplicateFolderName('周会材料-2', ['周会材料'])).toBe(false);
    expect(isDuplicateFolderName('周会材料 ', ['周会材料-2'])).toBe(false);
    expect(isDuplicateFolderName('', [''])).toBe(false);
    expect(isDuplicateFolderName('   ', [''])).toBe(false);
    expect(isDuplicateFolderName('周会材料', [])).toBe(false);
    expect(isDuplicateFolderName('周会材料', undefined)).toBe(false);
  });
});

describe('FolderUploadDialog 重名提醒（真挂载）', () => {
  let app: App | null = null;
  let host: HTMLDivElement | null = null;
  afterEach(() => {
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
  });

  /** props 里可以放 ref（同一个组件实例上改 mode / visible / targetName，模拟工作台里复用的那一个弹框） */
  async function mountDialog(overrides: Record<string, unknown>, existing: Ref<string[]> = ref<string[]>([])) {
    type DialogProps = InstanceType<typeof FolderUploadDialog>['$props'];
    const withRefs = () =>
      ({
        ...Object.fromEntries(Object.entries(overrides).map(([k, v]) => [k, isRef(v) ? v.value : v]))
      }) as Partial<DialogProps>;
    const base = (): DialogProps => ({
      visible: true,
      mode: 'create',
      phase: 'confirm',
      plan: PLAN,
      defaultName: 'fw-retry',
      nameTruncated: false,
      targetName: '',
      usedBytes: 0,
      minimized: false,
      existingNames: existing.value
    });
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({
      render: () => h(FolderUploadDialog, { ...base(), ...withRefs() })
    });
    app.mount(host);
    await nextTick();
    await nextTick();
    const input = () => document.querySelector('.fud .fud-input') as HTMLInputElement | null;
    const hint = () => (document.querySelector('.fud .fud-dup')?.textContent || '').trim();
    const type = async (value: string) => {
      const el = input();
      if (!el) {
        throw new Error('弹框里没有名称输入框');
      }
      el.value = value;
      el.dispatchEvent(new Event('input'));
      await nextTick();
    };
    return { input: input(), hint, type };
  }

  it('默认名和现有项目重名 → 打开就有提醒；改成没人用的名字 → 提醒消失', async () => {
    const d = await mountDialog({ defaultName: '周会材料', existingNames: ['周会材料', '销售数据'] });
    expect(d.input?.value).toBe('周会材料');
    expect(d.hint()).toBe(HINT_ZHOU);
    await d.type('周会材料-2');
    expect(d.hint()).toBe('');
    await d.type('销售数据');
    expect(d.hint()).toContain('已有同名项目「销售数据」');
  });

  it('默认名不重名 → 没提醒；把名字改成已有项目的名字 → 立刻提醒，提醒里写的是输入框里的名字', async () => {
    const d = await mountDialog({}, ref(['周会材料', ' 销售数据 ']));
    expect(d.hint()).toBe('');
    await d.type('销售数据');
    expect(d.hint()).toContain('已有同名项目「销售数据」');
    await d.type('销售数据-2');
    expect(d.hint()).toBe('');
    await d.type(' 周会材料 ');
    expect(d.hint()).toBe(HINT_ZHOU);
  });

  it('名字清空时不提醒（轮到「请输入项目名称」报错）；名字只有首尾空白差异不算两个名字', async () => {
    const d = await mountDialog({}, ref(['周会材料']));
    await d.type('');
    expect(d.hint()).toBe('');
    await d.type('   ');
    expect(d.hint()).toBe('');
  });

  it('追加到已有项目：目标固定、没有名称框，现有名单里有同名也不提醒', async () => {
    const d = await mountDialog({ mode: 'append', targetName: '周会材料' }, ref(['周会材料']));
    expect(d.input).toBeNull();
    expect(d.hint()).toBe('');
  });

  it('工作台里弹框是同一个实例：上一次「新建」留下的名字还在，接着打开「追加」弹框也不能冒出重名提醒', async () => {
    const mode = ref<'create' | 'append'>('create');
    const visible = ref(true);
    const targetName = ref('');
    const d = await mountDialog({ mode, visible, targetName, defaultName: '周会材料' }, ref(['周会材料']));
    expect(d.input?.value).toBe('周会材料');
    expect(d.hint()).toBe(HINT_ZHOU);
    // 关掉 → 从项目行菜单再打开「上传文件夹到「周会材料」」：名字输入框还留着上一次的「周会材料」
    visible.value = false;
    await nextTick();
    mode.value = 'append';
    targetName.value = '周会材料';
    visible.value = true;
    await nextTick();
    await nextTick();
    expect((document.querySelector('.fud .fud-title')?.textContent || '').trim()).toBe('上传文件夹到「周会材料」');
    expect(document.querySelector('.fud .fud-input')).toBeNull();
    expect(d.hint()).toBe('');
  });

  it('现有项目名单晚一步才到（列表刚加载完）→ 提醒自己补上，不用重开弹框', async () => {
    const existing = ref<string[]>([]);
    const d = await mountDialog({}, existing);
    expect(d.hint()).toBe('');
    await d.type('周会材料');
    expect(d.hint()).toBe('');
    existing.value = ['周会材料'];
    await nextTick();
    expect(d.hint()).toBe(HINT_ZHOU);
  });

  it('创建失败退回确认态：用户改过的名字保留，不被默认名重置', async () => {
    const phase = ref<'confirm' | 'creating'>('confirm');
    const d = await mountDialog({ phase });
    expect(d.input?.value).toBe('fw-retry');
    await d.type('销售数据');
    phase.value = 'creating';
    await nextTick();
    await nextTick();
    phase.value = 'confirm';
    await nextTick();
    await nextTick();
    const input = () => document.querySelector('.fud .fud-input') as HTMLInputElement | null;
    expect(input()?.value).toBe('销售数据');
  });

  it('关掉后换一个新文件夹再打开（新的 plan 对象和新的默认名）：输入框换成新默认名', async () => {
    const visible = ref(true);
    const plan = ref({ ...PLAN });
    const defaultName = ref('fw-retry');
    const d = await mountDialog({ visible, plan, defaultName });
    expect(d.input?.value).toBe('fw-retry');
    await d.type('销售数据');
    visible.value = false;
    await nextTick();
    await nextTick();
    plan.value = { ...PLAN };
    defaultName.value = '新文件夹';
    visible.value = true;
    await nextTick();
    await nextTick();
    const input = () => document.querySelector('.fud .fud-input') as HTMLInputElement | null;
    expect(input()?.value).toBe('新文件夹');
  });
});

describe('FolderUploadDialog 主按钮确认（真挂载）', () => {
  let app: App | null = null;
  let host: HTMLDivElement | null = null;
  afterEach(() => {
    app?.unmount();
    app = null;
    host?.remove();
    host = null;
  });

  async function mountWithConfirm(overrides: Partial<InstanceType<typeof FolderUploadDialog>['$props']>) {
    const confirmed: string[] = [];
    const props: InstanceType<typeof FolderUploadDialog>['$props'] = {
      visible: true,
      mode: 'create',
      phase: 'confirm',
      plan: PLAN,
      defaultName: 'fw-retry',
      nameTruncated: false,
      targetName: '',
      usedBytes: 0,
      minimized: false,
      existingNames: [],
      ...overrides
    };
    host = document.createElement('div');
    document.body.appendChild(host);
    app = createApp({
      render: () =>
        h(FolderUploadDialog, {
          ...props,
          onConfirm: (name: string) => {
            confirmed.push(name);
          }
        })
    });
    app.mount(host);
    await nextTick();
    await nextTick();
    const primary = () => document.querySelector('.fud .fud-btn.primary') as HTMLButtonElement | null;
    return { confirmed, primary };
  }

  it('追加模式：点「开始上传」要发出 confirm（参数为空串）', async () => {
    const d = await mountWithConfirm({ mode: 'append', targetName: '周会材料' });
    const btn = d.primary();
    expect(btn?.textContent?.trim()).toBe('开始上传');
    expect(btn?.disabled).toBe(false);
    btn?.click();
    await nextTick();
    expect(d.confirmed).toEqual(['']);
  });

  it('新建模式且名字为空：点主按钮不发出 confirm（拦截仍在）', async () => {
    const d = await mountWithConfirm({ mode: 'create', defaultName: '' });
    const btn = d.primary();
    expect(btn?.disabled).toBe(true);
    btn?.click();
    await nextTick();
    expect(d.confirmed).toEqual([]);
  });
});

describe('重名提醒的接线', () => {
  it('弹框读「现有项目名」按输入框里的名字现算；工作台把未归档项目的名字（去首尾空白）传进来，旧的「打开时算一次」开关整个删掉', () => {
    const src = readFileSync(resolve(__dirname, 'FolderUploadDialog.vue'), 'utf8');
    expect(src).toContain('existingNames?: string[]');
    expect(src).toMatch(
      /const duplicateHint = computed\(\(\) => \{[\s\S]{0,200}const name = nameDraft\.value\.trim\(\) \|\| props\.defaultName \|\| '';[\s\S]{0,120}return isDuplicateFolderName\(name, props\.existingNames\) \? folderDuplicateHint\(name\) : '';/
    );
    expect(src).not.toContain('duplicateName');
    const ws = readFileSync(resolve(__dirname, 'AssistantWorkspace.vue'), 'utf8');
    expect(ws).toContain(
      "const uploadExistingNames = computed(() => folderWorkspace.folders.filter((f) => f.archived !== true).map((f) => String(f.name ?? '').trim()));"
    );
    expect(ws).toContain(':existing-names="uploadExistingNames"');
    expect(ws).not.toContain('duplicateName');
  });
});
