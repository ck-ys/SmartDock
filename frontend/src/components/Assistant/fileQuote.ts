/**
 * 文件引用到输入框（答案区板 Q5-1，2026-12-17）。
 *
 * 纯函数：引用格式复用现有选区引用 `引用：「…」`，只带路径（+ 可选版本号），不塞整篇内容。
 * 引用条显示在输入框上方，发送时把引用行拼到正文前面。
 */
export interface FileQuoteRef {
  path: string;
  version?: number | null;
}

/** 同路径只保留一条：再引用同文件只更新版本号；空路径忽略 */
export function upsertFileQuote(list: FileQuoteRef[], ref: FileQuoteRef): FileQuoteRef[] {
  const path = (ref.path ?? '').trim();
  if (!path) {
    return list;
  }
  const version = typeof ref.version === 'number' && ref.version > 0 ? ref.version : null;
  const idx = list.findIndex((q) => q.path === path);
  if (idx >= 0) {
    if ((list[idx].version ?? null) === version) {
      return list;
    }
    const next = list.slice();
    next[idx] = { path, version };
    return next;
  }
  return [...list, { path, version }];
}

export function removeFileQuoteAt(list: FileQuoteRef[], index: number): FileQuoteRef[] {
  if (index < 0 || index >= list.length) {
    return list;
  }
  return list.filter((_, i) => i !== index);
}

/** 单条引用文案：`引用：「文件 notes/weekly-report.md（第 3 版）」` */
export function formatFileQuote(ref: FileQuoteRef): string {
  const v = typeof ref.version === 'number' && ref.version > 0 ? `（第 ${ref.version} 版）` : '';
  return `引用：「文件 ${ref.path}${v}」`;
}

/** 发送正文：引用行在前、原正文在后；无引用时原样返回 */
export function composeSendTextWithQuotes(text: string, quotes: FileQuoteRef[]): string {
  if (!quotes || quotes.length === 0) {
    return text;
  }
  const head = quotes.map(formatFileQuote).join('\n');
  return text ? `${head}\n${text}` : head;
}
