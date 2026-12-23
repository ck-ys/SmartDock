/**
 * 扫描提示（findings）→ 七类大白话映射（工单 C §4 / F4a）。
 *
 * - 七类检查清单行：压缩包限制 / 路径与链接 / 许可证 / 包内脚本 / MCP 声明 / hooks 声明 / 其他；
 * - 主句只写用户看得懂的话（不出现 frontmatter / UTF-8 / plugin.json# / sha256 等术语）；
 * - 后端原句放 `detail`，界面放在每行下方「技术细节」小字里；
 * - 不认识的代码归「其他」并原样显示后端句子（空则给中性兜底，不崩）。
 */

export type FindingRowKey = 'archive' | 'path' | 'license' | 'script' | 'mcp' | 'hook' | 'other';

/** 七行（六类扫描行 + 其他），顺序即界面展示顺序 */
export const FINDING_ROWS: FindingRowKey[] = ['archive', 'path', 'license', 'script', 'mcp', 'hook', 'other'];

export type FindingTopic = 'archive' | 'path' | 'license' | 'script' | 'mcp' | 'hook' | 'manifest' | 'secret' | 'skill' | 'expert' | 'asset' | 'other';

interface PlainRule {
  row: FindingRowKey;
  topic: FindingTopic;
  plain: string;
}

const RULES: Record<string, PlainRule> = {
  /* ===== 压缩包限制 ===== */
  ARCHIVE_TOO_LARGE: { row: 'archive', topic: 'archive', plain: '压缩包超过 32 MB 上限' },
  ENTRY_COUNT_LIMIT: { row: 'archive', topic: 'archive', plain: '包内文件超过 2000 项上限' },
  UNCOMPRESSED_TOO_LARGE: { row: 'archive', topic: 'archive', plain: '解压后总体积超过 64 MB 上限' },
  COMPRESSION_RATIO_LIMIT: { row: 'archive', topic: 'archive', plain: '压缩比超过 100 倍上限' },
  ZIP_INVALID: { row: 'archive', topic: 'archive', plain: '压缩包已损坏或不是有效的 ZIP' },
  ZIP_SIZE_MISMATCH: { row: 'archive', topic: 'archive', plain: '条目实际大小与记录不符' },
  ZIP_CRC_MISMATCH: { row: 'archive', topic: 'archive', plain: '条目校验和不匹配，文件可能损坏' },
  ENCRYPTED_ENTRY: { row: 'archive', topic: 'archive', plain: '压缩包里有加密条目' },
  UNSUPPORTED_COMPRESSION: { row: 'archive', topic: 'archive', plain: '压缩包用了不支持的压缩方式' },

  /* ===== 路径与链接 ===== */
  PATH_TRAVERSAL: { row: 'path', topic: 'path', plain: '压缩包里有指向包外面的路径' },
  ABSOLUTE_PATH: { row: 'path', topic: 'path', plain: '压缩包里有绝对路径' },
  PATH_BACKSLASH: { row: 'path', topic: 'path', plain: '压缩包里有反斜杠路径' },
  INVALID_PATH: { row: 'path', topic: 'path', plain: '压缩包里有不合法的路径' },
  LINK_OR_DEVICE_FILE: { row: 'path', topic: 'path', plain: '压缩包里有符号链接或设备文件' },
  NESTED_ARCHIVE: { row: 'path', topic: 'path', plain: '压缩包里有嵌套的压缩包' },
  DUPLICATE_ENTRY: { row: 'path', topic: 'path', plain: '压缩包里有重复条目' },
  INVALID_EXTENSION: { row: 'path', topic: 'path', plain: '包清单里的扩展声明格式不对' },
  EXTENSION_PATH_OUTSIDE: { row: 'path', topic: 'path', plain: '扩展声明的目录指向包外面' },

  /* ===== 许可证 ===== */
  MISSING_LICENSE: { row: 'license', topic: 'license', plain: '包里没有声明许可证' },

  /* ===== 包内脚本 ===== */
  SCRIPTS_NOT_EXECUTED: { row: 'script', topic: 'script', plain: '包内有脚本，只展示、不执行，启用前需要单独审批' },

  /* ===== MCP 声明 ===== */
  MCP_NOT_MOUNTED: { row: 'mcp', topic: 'mcp', plain: '包内有 MCP 声明，只读展示，不会挂载，也不自动连接' },

  /* ===== hooks 声明 ===== */
  HOOKS_NOT_EXECUTED: { row: 'hook', topic: 'hook', plain: '包内有 hooks 声明，只展示、不执行' },

  /* ===== 其他（清单 / 技能 / 专家 / 资产 / 密钥 / 未知） ===== */
  MISSING_PLUGIN_JSON: { row: 'other', topic: 'manifest', plain: '根目录没有包清单文件' },
  PRIVATE_FORMAT: { row: 'other', topic: 'manifest', plain: '这是私有格式的包，不符合标准专家包结构' },
  PLUGIN_JSON_INVALID: { row: 'other', topic: 'manifest', plain: '包清单内容无法识别或缺少必要信息' },
  INVALID_PACKAGE_ID: { row: 'other', topic: 'manifest', plain: '包标识格式不合法' },
  INVALID_VERSION: { row: 'other', topic: 'manifest', plain: '版本号格式不合法' },
  MISSING_MANIFEST_FIELD: { row: 'other', topic: 'manifest', plain: '包清单缺少必填字段' },
  INVALID_MANIFEST_FIELD: { row: 'other', topic: 'manifest', plain: '包清单里有字段格式不对，已忽略' },
  UNKNOWN_MANIFEST_FIELD: { row: 'other', topic: 'manifest', plain: '包清单里有系统不认识的字段，已忽略' },
  DECLARATIVE_TOO_LARGE: { row: 'other', topic: 'manifest', plain: '声明式清单体积超过上限' },
  UNKNOWN_EXTENSION: { row: 'other', topic: 'asset', plain: '包清单里有系统不认识的扩展声明，已忽略' },
  BINARY_IGNORED: { row: 'other', topic: 'asset', plain: '包里带多余的二进制文件，已忽略，不会导入' },
  ICON_TOO_LARGE: { row: 'other', topic: 'asset', plain: '包图标超过 256 KB，已忽略' },
  ICON_INVALID: { row: 'other', topic: 'asset', plain: '包图标不是有效的 PNG，已忽略' },
  SKILL_NAME_MISMATCH: { row: 'other', topic: 'skill', plain: '技能文件夹名与清单里的名字不一致，已按文件夹名登记' },
  SKILL_MIN_ROLE_INVALID: { row: 'other', topic: 'skill', plain: '技能里写的「谁能用」不是有效档位，已按成员可用处理' },
  BUILTIN_SKILL_KEPT: { row: 'other', topic: 'skill', plain: '包内技能与应用内置技能同名，沿用内置版本，这份不写入' },
  SKILL_BODY_TOO_LARGE: { row: 'other', topic: 'skill', plain: '技能正文超过大小上限' },
  INVALID_SKILL: { row: 'other', topic: 'skill', plain: '技能文件内容不符合要求' },
  INVALID_SKILL_ID: { row: 'other', topic: 'skill', plain: '技能标识格式不合法' },
  INVALID_EXPERT: { row: 'other', topic: 'expert', plain: '专家定义内容不符合要求' },
  DUPLICATE_EXPERT_NAME: { row: 'other', topic: 'expert', plain: '包内有重名的专家' },
  SUSPECTED_SECRET: { row: 'other', topic: 'secret', plain: '文件里疑似写入了密钥或令牌' },
  HIDDEN_UNICODE: { row: 'other', topic: 'secret', plain: '文件名或内容里有不可见字符' }
};

export interface FindingLike {
  code?: string | null;
  message?: string | null;
  path?: string | null;
}

export interface FindingPlainView {
  /** 检查清单归属行（七类之一） */
  row: FindingRowKey;
  /** 拒收总述 / 建议用的细分类 */
  topic: FindingTopic;
  /** 面向用户的大白话主句 */
  plain: string;
  /** 后端原句 + 路径（放「技术细节」小字） */
  detail: string;
}

function clean(value: unknown): string {
  return typeof value === 'string' ? value.trim() : '';
}

function codeOf(f: FindingLike | null | undefined): string {
  return clean(f?.code).toUpperCase();
}

function ruleOf(code: string): PlainRule {
  return RULES[code] ?? { row: 'other', topic: 'other', plain: '' };
}

/** 代码 → 归属检查清单行（未知归 other） */
export function findingRowKey(code: string | null | undefined): FindingRowKey {
  return ruleOf(clean(code).toUpperCase()).row;
}

/** 纯函数：finding → 七类之一 + 大白话主句 + 技术细节原句 */
export function findingPlain(f: FindingLike | null | undefined): FindingPlainView {
  const code = codeOf(f);
  const raw = clean(f?.message);
  const pathText = clean(f?.path);
  const rule = ruleOf(code);
  const plain = rule.plain || raw || '扫描发现一条需要留意的提示';
  const detail = [raw, pathText].filter(Boolean).join(' · ');
  return { row: rule.row, topic: rule.topic, plain, detail };
}

/** 拒收总述：按第一条硬性问题的细分类给一句大白话 */
export function rejectSummaryText(findings: ReadonlyArray<FindingLike> | null | undefined): string {
  const first = Array.isArray(findings) ? findings[0] : undefined;
  const topic = first ? findingPlain(first).topic : 'other';
  if (topic === 'manifest') return '这个 ZIP 不是标准专家包：根目录没有清单文件。';
  if (topic === 'path') return '这个 ZIP 里有放到包外面的文件，不能导入。';
  return '扫描发现不能放行的问题，整包不会导入。';
}

/** 拒收建议：按第一条硬性问题的细分类给一句下一步 */
export function rejectAdviceText(findings: ReadonlyArray<FindingLike> | null | undefined): string {
  const first = Array.isArray(findings) ? findings[0] : undefined;
  const topic = first ? findingPlain(first).topic : 'other';
  if (topic === 'manifest') {
    return '请向包作者要 Agent Plugins 1.1.0 标准包，或只上传含 skills/<name>/SKILL.md 的纯技能 ZIP';
  }
  if (topic === 'path') return '请包作者去掉带 ../、绝对路径或符号链接的条目后重新打包';
  if (topic === 'secret') return '请包作者去掉密钥和不可见字符后重新打包';
  return '请按上面的检查结果修正后重新上传';
}
