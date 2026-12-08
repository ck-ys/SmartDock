import { describe, expect, it } from 'vitest';
import { pickDisplayBytes } from './filePanelBytes';

/**
 * 预览保险线「用哪个字节数」的口径（预览页重做回修 W5，2026-12-08）。
 *
 * 清单里的 bytes 永远是「当前版」的；内容接口的 bytes 才是所请求那一版的。
 * 旧口径清一色清单优先——看历史版本时显示的却是当前版的大小。新口径：
 * 带了版本号就优先信内容接口，没有版本号才用清单的（老行为不倒退）。
 */
describe('pickDisplayBytes：预览头 / 保险线的字节数取哪个', () => {
  it('看历史版本（带了版本号）：优先用内容接口给的字节数（缺陷修复点：旧口径会显示当前版的大小）', () => {
    expect(pickDisplayBytes({ version: 2, listedBytes: 3000, contentBytes: 1200 })).toBe(1200);
  });

  it('看历史版本但内容接口没给字节数：回退清单的（有总比没有强）', () => {
    expect(pickDisplayBytes({ version: 2, listedBytes: 3000, contentBytes: null })).toBe(3000);
    expect(pickDisplayBytes({ version: 3, listedBytes: undefined, contentBytes: undefined })).toBeNull();
  });

  it('当前版（没带版本号）：维持旧口径——清单优先', () => {
    expect(pickDisplayBytes({ version: null, listedBytes: 3000, contentBytes: 1200 })).toBe(3000);
  });

  it('当前版且清单里还没有这个文件（刚写入、清单未刷新）：内容接口兜底', () => {
    expect(pickDisplayBytes({ version: null, listedBytes: undefined, contentBytes: 1200 })).toBe(1200);
  });

  it('两边都没有：null（上层照旧显示空）', () => {
    expect(pickDisplayBytes({ version: null, listedBytes: undefined, contentBytes: null })).toBeNull();
  });
});
