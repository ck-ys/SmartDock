/**
 * 项目相关操作的错误提示统一走 organizeErrorMessage（2026-12-20 回归半径席 P2-3，主代理核实后修）。
 *
 * 断网 / 网关出错时，请求封装原样抛出 axios 的英文错误（Network Error / Request failed with status code 502）；
 * 项目这批新代码里有四处各自写了一遍「先取 msg、取不到再取 message」，会把英文直接显示给用户，
 * 而且不读后端放在响应体里的人话（response.data.msg）。统一改走 fileOrganize.ts 的 organizeErrorMessage：
 * 后端人话 → 业务错误自带的话 → 中文兜底。这里钉两件事：那几种真实出错形状下用户看到的是中文；
 * 四处确实都改走了，没有私留一份。
 */
import { describe, expect, it } from 'vitest';
import { readFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { organizeErrorMessage } from './fileOrganize';

const read = (file: string): string => readFileSync(resolve(__dirname, file), 'utf8').replace(/\r\n/g, '\n');
const squash = (code: string): string =>
  code
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|\s)\/\/[^\n]*$/gm, '$1')
    .replace(/\s+/g, ' ')
    .trim();

/** 取某个顶层函数的全文并压平（函数体里的 `}` 都有缩进，行首的 `}` 就是函数结尾） */
function fnFlat(file: string, head: string): string {
  const src = read(file);
  const start = src.indexOf(head);
  expect(start, `${file} 里找不到 ${head}`).toBeGreaterThan(-1);
  const end = src.indexOf('\n}\n', start);
  expect(end, `${file} 的 ${head} 函数体没有正常结束`).toBeGreaterThan(start);
  return squash(src.slice(start, end + 2));
}

const FALLBACK_HELPER = 'function NAME(e: unknown, fallback: string): string { return organizeErrorMessage(e, fallback); }';
const HELPERS: Array<[string, string, string]> = [
  ['folderWorkspaceStore.ts', 'function errText(', FALLBACK_HELPER.replace('NAME', 'errText')],
  [
    'ComposerFolderBar.vue',
    'function errText(',
    "function errText(e: unknown): string { return organizeErrorMessage(e, '恢复项目失败，请稍后重试'); }"
  ],
  ['AssistantWorkspace.vue', 'function folderErrText(', FALLBACK_HELPER.replace('NAME', 'folderErrText')],
  [
    'ProjectIconPicker.vue',
    'function errorReason(',
    "function errorReason(err: unknown): string { return organizeErrorMessage(err, '应用失败，请稍后重试'); }"
  ]
];

/** 这批项目相关的文件：不许再出现「取不到 msg 就拿 message 顶上」的写法 */
const PROJECT_FILES = [
  'folderWorkspaceStore.ts',
  'ComposerFolderBar.vue',
  'AssistantWorkspace.vue',
  'ProjectIconPicker.vue',
  'FolderProjectTree.vue',
  'FolderProjectRow.vue',
  'FolderTaskRow.vue',
  'FolderInfoCard.vue',
  'FolderPickerMenu.vue',
  'FolderUploadDialog.vue'
];

describe('项目操作的错误提示：断网 / 网关出错时用户看到的是中文', () => {
  it('断网（axios 的 Network Error）→ 中文兜底', () => {
    expect(organizeErrorMessage({ code: 'ERR_NETWORK', message: 'Network Error', name: 'AxiosError' }, '项目列表读取失败')).toBe(
      '项目列表读取失败'
    );
    expect(organizeErrorMessage(new Error('Network Error'), '重命名失败，请稍后再试')).toBe('重命名失败，请稍后再试');
  });

  it('网关 502 且响应体不是 JSON（message 是英文 Request failed…）→ 中文兜底', () => {
    expect(
      organizeErrorMessage(
        { response: { status: 502, data: '<html><body>502 Bad Gateway</body></html>' }, message: 'Request failed with status code 502' },
        '归档失败，请稍后再试'
      )
    ).toBe('归档失败，请稍后再试');
  });

  it('后端在响应体里给了人话 → 照用后端的', () => {
    expect(organizeErrorMessage({ response: { status: 400, data: { msg: '项目名称须为 1-60 个字' } }, message: 'Request failed' }, '重命名失败')).toBe(
      '项目名称须为 1-60 个字'
    );
  });
});

describe('项目操作的错误提示：四处各自写的取字函数都改走 organizeErrorMessage（接线守卫）', () => {
  it.each(HELPERS)('%s 的 %s 整段就是一次 organizeErrorMessage 调用', (file, head, expected) => {
    expect(fnFlat(file, head)).toBe(expected);
    // 确实从 fileOrganize 引进来（不是本地又写了一个同名函数）；路径写法两种都认：同目录 ./ 与 @/components/Assistant/
    expect(read(file)).toMatch(/import \{[^}]*\borganizeErrorMessage\b[^}]*\} from '(\.\/|@\/components\/Assistant\/)fileOrganize';/);
    // 同名函数只定义这一次
    expect(read(file).split(head).length - 1, `${file} 里 ${head} 不止一处`).toBe(1);
  });

  it('项目这批文件里不再有「取不到 msg 就拿 message 顶上」的写法', () => {
    for (const file of PROJECT_FILES) {
      expect(read(file), `${file} 里还有 msg ?? …message 的写法`).not.toMatch(/\.msg\s*\?\?[^\n;]*\.message/);
    }
  });
});
