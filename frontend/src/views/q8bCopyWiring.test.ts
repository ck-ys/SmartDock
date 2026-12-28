/**
 * Q8B 企业后台术语 / 空态 / 引导接线守卫（2026-12-28 拍板 Q8 方案 1）
 * 旧→新对照表逐条断言：旧词不出现、新词出现；纯源码断言，不依赖浏览器对象。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

describe('Q8B 风控看板术语', () => {
  const page = read('views/smartdock/risk/dashboard.vue');

  it('「fileguard 结构检测」→「文件安全检测」（banner 与防线状态两处）', () => {
    expect(page).not.toContain('fileguard');
    expect(page).not.toContain('结构检测');
    expect(page.match(/文件安全检测/g)?.length ?? 0).toBeGreaterThanOrEqual(2);
  });

  it('「扩展名/魔数/深扫，拒险于传」→「按扩展名、文件头与深度扫描拦截风险文件」', () => {
    expect(page).not.toContain('魔数');
    expect(page).not.toContain('拒险于传');
    expect(page).toContain('按扩展名、文件头与深度扫描拦截风险文件');
  });
});

describe('Q8B AI 用量成本分布口径', () => {
  const page = read('views/smartdock/ai-usage/index.vue');

  it('标题与失败卡两处统一为「本租户全部调用（不随下方筛选）」', () => {
    expect(page).not.toContain('调用方成本分布');
    expect(page).not.toContain('全部调用，不随下方筛选');
    expect(page.match(/本租户全部调用（不随下方筛选）/g) ?? []).toHaveLength(2);
  });

  it('上方租户说明保持原有「跟随所选租户」清单，不新增板面未列出的词', () => {
    expect(page).toContain('总览、按人汇总、明细、分析与导出均跟随所选租户');
    expect(page).not.toContain('成本分布');
  });
});

describe('Q8B 画像运营术语', () => {
  const page = read('views/smartdock/profile/ops/OpsPane.vue');

  it('「append-only」→「只追加、不修改」', () => {
    expect(page).not.toContain('append-only');
    expect(page).toContain('只追加、不修改');
  });

  it('「对账数字」→「前后对比数字」（标题说明与空态提示同步）', () => {
    expect(page).not.toContain('对账数字');
    expect(page).toContain('完成后前后对比数字');
    expect(page).toContain('这里会显示前后对比数字');
  });
});

describe('Q8B 任务调度中心空态', () => {
  const page = read('views/monitor/snailjob/index.vue');

  it('空态给出真实下一步：联系部署管理员配置地址，不写假「去配置」', () => {
    expect(page).not.toContain('配置对应地址后，控制台会在这里打开。');
    expect(page).toContain('当前部署未接入任务调度中心；请联系部署管理员配置地址。');
    expect(page).not.toContain('去配置');
  });

  it('地址仍来自构建期变量 VITE_APP_SNAILJOB_ADMIN，无地址时不渲染 iframe', () => {
    expect(page).toContain('import.meta.env.VITE_APP_SNAILJOB_ADMIN');
    expect(page).toContain('v-if="url"');
    expect(page).toContain('<el-empty v-else');
  });
});

describe('Q8B 首页「开始使用」可收起', () => {
  const index = read('views/index.vue');

  it('管理员 4 步引导带收起 / 展开入口，成员三件事卡不动', () => {
    expect(index).toContain('startGuideCollapsed');
    expect(index).toContain("startGuideCollapsed ? '展开' : '收起'");
    expect(index).toContain('v-if="!startGuideCollapsed"');
    expect(index).toContain('v-if="!homeAdmin && memberCards.length"');
  });
});
