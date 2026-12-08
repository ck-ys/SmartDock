/**
 * 从一次失败的文件接口请求里取后端写的那句人话（写文件拍板板多审 3 席 P2-1，2026-12-04）。
 *
 * 文件接口出错时返回真实 HTTP 状态码（404 / 400），axios 直接走错误通道：全局拦截器
 * （utils/request.ts）把后端人话只写进自己的局部变量，没挂到抛出的错误上；这条通道又设了
 * silent（文件栏自己显示错误，不弹全局红条），所以调用方直接读 e.message 只会拿到
 * 「Request failed with status code 404」。
 *
 * 不依赖 axios / Element Plus——filePanel（纯状态机）也要用它。
 * 业务错误（request.ts 抛的 {@link BusinessError}：HTTP 是 200、body 里 code 不是 200）没有响应体可读，
 * 后端人话已经在 message 上——直接用它。JSON 响应直接读 msg；下载是 Blob，要先读成文字再解析；
 * 都取不到用调用方给的兜底文案。
 */
import { BusinessError } from '@/utils/businessError';

export async function fileErrorMessage(e: unknown, fallback: string): Promise<string> {
  if (e instanceof BusinessError && e.message.trim()) {
    return e.message.trim();
  }
  const data = (e as { response?: { data?: unknown } } | null | undefined)?.response?.data;
  let body: unknown = data;
  if (typeof Blob !== 'undefined' && data instanceof Blob) {
    try {
      body = JSON.parse(await data.text());
    } catch {
      body = null;
    }
  }
  const msg = (body as { msg?: unknown } | null | undefined)?.msg;
  return typeof msg === 'string' && msg.trim() ? msg.trim() : fallback;
}
