/**
 * 预览保险线「用哪个字节数」（预览页重做回修 W5，2026-12-08）。
 *
 * 清单里的 bytes 永远是「当前版」的；内容接口的 bytes 才是所请求那一版的。
 * 旧口径清一色清单优先——看历史版本时显示的却是当前版的大小。新口径：
 * 带了版本号就优先信内容接口，没有版本号才用清单的（{@link pickDisplayBytes}）。
 */
export interface DisplayBytesInput {
  /** 正在看的历史版本号（null = 当前版） */
  version: number | null;
  /** 清单里这个文件的字节数（= 当前版的；清单还没刷出来时是 undefined） */
  listedBytes: number | null | undefined;
  /** 内容接口回的字节数（= 所请求那一版的；没回或没拉时是 undefined） */
  contentBytes: number | null | undefined;
}

export function pickDisplayBytes({ version, listedBytes, contentBytes }: DisplayBytesInput): number | null {
  if (version != null && contentBytes != null) {
    return contentBytes;
  }
  return listedBytes ?? contentBytes ?? null;
}
