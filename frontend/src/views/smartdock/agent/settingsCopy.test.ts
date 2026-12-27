import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

/**
 * Q7 / Q8 工作台设置 / 首页 / 市场文案与页头守卫（2026-12-27 UI 缺陷清零 · 工单 1）。
 * 这些是用户可见文字与接线，不依赖浏览器对象，直接读源码断言。
 */
const HERE = path.dirname(fileURLToPath(import.meta.url));
const read = (rel: string) => fs.readFileSync(path.resolve(HERE, rel), 'utf8');

describe('Q7 / Q8 文案与页头（工作台设置 / 首页 / 市场）', () => {
  const settings = read('settings.vue');
  const index = read('../../index.vue');
  const market = read('market/index.vue');

  it('WS-06 回答偏好说明与页头同口径：改完即生效，不再出现「保存后写进」', () => {
    expect(settings).toContain('改完立即生效，不用保存');
    expect(settings).toContain(
      '写清你喜欢的语气、格式与长度（最多 200 字）；改完即生效，写进主助手提示词，跟着账号走。留空按默认风格。'
    );
    expect(settings).not.toContain('保存后写进主助手提示词');
  });

  it('WS-07 沙箱环境页头改人话并只留一个页头刷新', () => {
    expect(settings).toContain('查看沙箱状态、试跑一次与最近结果；总开关与资源参数请到企业后台配置。');
    expect(settings).not.toContain('这里管用');
    expect(settings).not.toContain('管配');
    expect(settings).toContain('ref="sandboxPanelRef"');
    expect(settings).toContain('function refreshRuntime');
    expect(settings).toContain('@click="refreshRuntime"');
  });

  it('WS-12 左栏渲染导航提示「将在企业后台打开」', () => {
    expect(settings).toContain('it.hint');
  });

  it('Q8 归属页面没有「查询」按钮；市场页版本号来自接口，不写死 1.12.0', () => {
    for (const src of [settings, index, market]) {
      expect(src).not.toMatch(/>\s*查询\s*</);
    }
    expect(market).toContain('当前版本 {{ appVersion');
    expect(market).not.toContain('1.12.0');
    expect(market).not.toContain('1.16.1');
  });

  it('Q8 词表：市场筛选重置不叫「清空」；设置「清空本机缓存」是删数据危险按钮（红字红边）', () => {
    expect(market).toContain('重置筛选');
    expect(market).not.toContain('清空筛选');
    expect(settings).toMatch(
      /<el-button[^>]*type="danger"[^>]*data-action="clear-scope-cache"|<el-button[^>]*data-action="clear-scope-cache"[^>]*type="danger"/
    );
  });

  it('WS-10 前端主题选项没有「历史兼容」括注（该文案来源在后端扩展目录）', () => {
    const presets = read('appearancePresets.ts');
    expect(presets).not.toContain('历史兼容');
    expect(presets).not.toContain('（历史兼容）');
  });
});
