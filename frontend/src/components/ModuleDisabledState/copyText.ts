/**
 * 复制一段文字到剪贴板（工单 F1）：模块目录页与全站内联空态共用。
 * 局域网 http 打开时不是安全上下文，navigator.clipboard 不存在 —— 退回 textarea + execCommand 的旧式做法。
 */
export async function copyText(text: string): Promise<boolean> {
  if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
    try {
      await navigator.clipboard.writeText(text);
      return true;
    } catch {
      /* 落到下面的兜底 */
    }
  }
  let ta: HTMLTextAreaElement | null = null;
  try {
    ta = document.createElement('textarea');
    ta.value = text;
    ta.setAttribute('readonly', 'readonly');
    ta.style.position = 'fixed';
    ta.style.top = '-9999px';
    document.body.appendChild(ta);
    ta.select();
    return document.execCommand('copy');
  } catch {
    return false;
  } finally {
    // select / execCommand 个别浏览器会抛异常：节点放 finally 里摘，失败一次也不在 body 里留隐藏框
    ta?.remove();
  }
}
