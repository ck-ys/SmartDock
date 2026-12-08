import { describe, expect, it } from 'vitest';
import { createImageLoadSeq } from './imageSeq';

/**
 * 图片加载序号守卫的判定口径（预览页重做回修 W5，2026-12-08）。
 *
 * 连点几个版本对比时，后回的旧版本会盖掉新版本、旧的 objectURL 没人释放——文本加载在
 * FilePanel / DocZoomOverlay 里各用 `let textSeq` 挡过这个问题，图片那条此前没有守卫。
 * 组件里的 `loadImg()` / `loadImage()` 只调这里的取号 / 判定；判定本身钉在这份测试里。
 */
describe('imageSeq：图片加载的序号守卫', () => {
  it('每次 begin 取新号，号只增不减', () => {
    const seq = createImageLoadSeq();
    const a = seq.begin();
    const b = seq.begin();
    expect(b).toBe(a + 1);
    expect(seq.begin()).toBe(a + 2);
  });

  it('后发的加载会让先发的失配：旧回包 isCurrent=false，整批丢弃', () => {
    const seq = createImageLoadSeq();
    const old = seq.begin();
    seq.begin(); // 更新的加载已经发出去了
    expect(seq.isCurrent(old)).toBe(false);
  });

  it('最新一次加载 isCurrent=true；连发三次后只有第三次算数', () => {
    const seq = createImageLoadSeq();
    seq.begin();
    seq.begin();
    const latest = seq.begin();
    expect(seq.isCurrent(latest)).toBe(true);
    seq.begin();
    expect(seq.isCurrent(latest)).toBe(false);
  });
});
