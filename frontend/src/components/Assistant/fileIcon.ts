/**
 * ZCode 文件类型图标（Q6-B，1:1 复制 ZCode 原版 SVG）。
 *
 * 图标文件来自 ZCode `packages/web/public/material-icons/*.svg`（46 个原样拷贝到
 * `src/assets/icons/zcode/`）；文件名/扩展名别名表与 `lib/fileDisplayHelpers.ts` 的
 * `FILE_NAME_ICON_ALIASES` / `EXTENSION_ICON_ALIASES` 同口径，不自行发明映射。
 * 找不到对应图标时退回 `document`（与 ZCode 的 DEFAULT_FILE_ICON_NAME 一致）。
 */
export const DEFAULT_FILE_ICON_NAME = 'document';

const FILE_NAME_ICON_ALIASES: Record<string, string> = {
  '.editorconfig': 'editorconfig',
  '.env': 'settings',
  '.gitattributes': 'git',
  '.gitignore': 'git',
  '.npmrc': 'npm',
  '.nvmrc': 'nodejs_alt',
  '.prettierrc': 'prettier',
  '.yarnrc': 'yarn',
  'babel.config': 'babel',
  bun: 'lock',
  'bun.lock': 'lock',
  cargo: 'rust',
  'cargo.lock': 'lock',
  dockerfile: 'docker',
  eslint: 'eslint',
  'eslint.config': 'eslint',
  gemfile: 'gemfile',
  jest: 'jest',
  'jest.config': 'jest',
  makefile: 'makefile',
  'package-lock': 'lock',
  'pnpm-lock': 'lock',
  readme: 'readme',
  tsconfig: 'tsconfig',
  vitest: 'vitest',
  'vitest.config': 'vitest',
  yarn: 'yarn'
};

const EXTENSION_ICON_ALIASES: Record<string, string> = {
  backup: 'document',
  bash: 'console',
  cjs: 'javascript',
  cts: 'typescript',
  css: 'css',
  doc: 'word',
  docx: 'word',
  go: 'go',
  html: 'html',
  java: 'java',
  jpeg: 'image',
  jpg: 'image',
  js: 'javascript',
  jsx: 'react',
  json: 'json',
  jsonl: 'json',
  mjs: 'javascript',
  md: 'markdown',
  m4a: 'audio',
  m4v: 'video',
  flac: 'audio',
  mov: 'video',
  mp3: 'audio',
  mp4: 'video',
  ogg: 'audio',
  opus: 'audio',
  mts: 'typescript',
  pdf: 'pdf',
  php: 'php',
  png: 'image',
  pptx: 'powerpoint',
  py: 'python',
  responses: 'json',
  rs: 'rust',
  sb: 'storybook',
  sql: 'database',
  sh: 'console',
  snap: 'snapcraft',
  svg: 'svg',
  toml: 'toml',
  ts: 'typescript',
  tsx: 'react_ts',
  txt: 'document',
  wav: 'audio',
  weba: 'audio',
  webm: 'video',
  xlsx: 'table',
  yaml: 'yaml',
  yml: 'yaml',
  zsh: 'console'
};

const ICON_URLS = import.meta.glob('../../assets/icons/zcode/*.svg', {
  eager: true,
  query: '?url',
  import: 'default'
}) as Record<string, string>;

function urlOf(name: string): string {
  const key = `../../assets/icons/zcode/${name}.svg`;
  return ICON_URLS[key] ?? ICON_URLS[`../../assets/icons/zcode/${DEFAULT_FILE_ICON_NAME}.svg`] ?? '';
}

/** 按 ZCode 的解析顺序：完整文件名 / 去掉扩展名 / 逐段回退 stem → 文件名别名 → 扩展名别名 */
export function resolveFileIconName(filePath: string): string {
  const normalizedPath = (filePath || '').replace(/\\/g, '/');
  const lastSlash = normalizedPath.lastIndexOf('/');
  const leaf = lastSlash === -1 ? normalizedPath : normalizedPath.slice(lastSlash + 1);
  const normalizedLeaf = leaf.toLowerCase();
  const lastDot = leaf.lastIndexOf('.');
  const fileNameWithoutExtension = lastDot === -1 ? normalizedLeaf : normalizedLeaf.slice(0, lastDot);

  const candidates = new Set<string>([normalizedLeaf, fileNameWithoutExtension]);
  let stem = fileNameWithoutExtension;
  while (stem.includes('.')) {
    stem = stem.slice(0, stem.lastIndexOf('.'));
    if (stem) {
      candidates.add(stem);
    }
  }
  for (const candidate of candidates) {
    const aliased = FILE_NAME_ICON_ALIASES[candidate];
    if (aliased) {
      return aliased;
    }
  }
  if (lastDot === -1) {
    return DEFAULT_FILE_ICON_NAME;
  }
  const extension = leaf.slice(lastDot + 1).toLowerCase();
  return EXTENSION_ICON_ALIASES[extension] ?? extension ?? DEFAULT_FILE_ICON_NAME;
}

/** 文件路径 → 可渲染的 SVG URL（Vite 打包后的静态资源地址） */
export function fileIconUrl(filePath: string): string {
  return urlOf(resolveFileIconName(filePath));
}

/** 文件夹图标 URL（图标接线板 Q3 / Q5 / Q1补-1：ZCode 橙色文件夹；无扩展名路径一律回退文稿，故单独给入口） */
export function folderIconUrl(): string {
  return urlOf('folder');
}

/** 文件名（取路径末段，供行内展示） */
export function fileLeafName(filePath: string): string {
  const normalized = (filePath || '').replace(/\\/g, '/');
  const idx = normalized.lastIndexOf('/');
  return idx === -1 ? normalized : normalized.slice(idx + 1);
}
