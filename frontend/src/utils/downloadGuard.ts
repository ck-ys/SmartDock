/**
 * 下载通道（responseType=blob）JSON 响应判定。
 *
 * 导出我的数据 / 成员离场导出等接口返回 application/json 文件流：成功响应体是
 * 业务 JSON（顶层无 code/msg），只有「带 code 且 code != 200」的对象才是业务错误体。
 */
export interface BusinessErrorBody {
  code: string | number;
  msg?: string;
  data?: unknown;
}

/** 业务错误形状：非数组对象、带 code 字段、且 code 不是 200（200 / '200' 也算成功）。 */
export const isBusinessErrorBody = (rsp: unknown): rsp is BusinessErrorBody => {
  if (!rsp || typeof rsp !== 'object' || Array.isArray(rsp)) {
    return false;
  }
  const code = (rsp as Record<string, unknown>).code;
  if (code === undefined) {
    return false;
  }
  return Number(code) !== 200;
};

/** 解析 JSON 文本；非法 JSON 返回 undefined，由调用方按原兜底处理。 */
export const parseJsonBodyText = (text: string): unknown => {
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
};
