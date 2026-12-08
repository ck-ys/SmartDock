/**
 * 图片（blob）加载的序号守卫（预览页重做回修 W5，2026-12-08）。
 *
 * 连点几个版本对比时，后回的旧版本会盖掉新版本、旧的 objectURL 没人释放——文本加载在
 * FilePanel / DocZoomOverlay 里各用 `let textSeq` 挡过这个问题；图片这条照同一口径，
 * 把「取号 / 判最新」抽成纯函数钉住：每次加载先 {@link ImageLoadSeq.begin} 取号，回来时
 * {@link ImageLoadSeq.isCurrent} 不成立就整批丢弃（不建 URL，也就没有要释放的）。
 */
export interface ImageLoadSeq {
  /** 取号：每次发起新加载时调一次 */
  begin(): number;
  /** 回包时判：这个号还是不是最新一次加载（false = 已经有更新的加载，整批丢弃） */
  isCurrent(mine: number): boolean;
}

export function createImageLoadSeq(): ImageLoadSeq {
  let seq = 0;
  return {
    begin: () => ++seq,
    isCurrent: (mine: number) => mine === seq
  };
}
