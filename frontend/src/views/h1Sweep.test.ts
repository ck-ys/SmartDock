/**
 * 20261226 管理菜单板 Q5/Q6 与 SH-09 接线守卫：
 * 19 个旧页补统一页头（OperationsPageHeader）与统一内容容器（dcs-ops-page），
 * 清理旧页根的 p-2 边距；记忆 / 文档转换只保留一个页面级 H1，旧标题不残留。
 */
import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8').replace(/\r\n/g, '\n');

function templateOf(src: string): string {
  const start = src.indexOf('<template>');
  const script = src.indexOf('<script', start);
  expect(start, '找不到 <template>').toBeGreaterThanOrEqual(0);
  expect(script, '找不到 <script>').toBeGreaterThan(start);
  return src.slice(start + '<template>'.length, script);
}

/** 模板根元素开标签（跳过其前面的注释） */
function rootOpeningTag(tpl: string): string {
  const m = tpl.match(/^\s*(?:<!--[\s\S]*?-->\s*)*<[A-Za-z][\w-]*[^>]*>/);
  expect(m, '模板内找不到根元素').not.toBeNull();
  return m![0];
}

/** 第一个 <OperationsPageHeader ...> 开标签 */
function headerOpeningTag(tpl: string): string {
  const start = tpl.indexOf('<OperationsPageHeader');
  expect(start, '模板未使用 OperationsPageHeader').toBeGreaterThanOrEqual(0);
  const end = tpl.indexOf('>', start);
  expect(end, 'OperationsPageHeader 开标签不完整').toBeGreaterThan(start);
  return tpl.slice(start, end + 1);
}

const PAGES = [
  { file: 'views/system/role/index.vue', title: '角色管理', subtitle: '角色权限与成员授权' },
  { file: 'views/system/menu/index.vue', title: '菜单管理', subtitle: '后台菜单、按钮权限与入口配置' },
  { file: 'views/system/dept/index.vue', title: '组织架构', subtitle: '部门层级与负责人' },
  { file: 'views/system/post/index.vue', title: '岗位管理', subtitle: '岗位与用户归属' },
  { file: 'views/system/dict/index.vue', title: '字典管理', subtitle: '系统字典与字典项维护' },
  { file: 'views/system/config/index.vue', title: '参数设置', subtitle: '系统运行参数维护' },
  { file: 'views/system/oss/index.vue', title: '文件管理', subtitle: '文件上传记录与存储配置' },
  { file: 'views/system/oss/config.vue', title: '文件配置管理', subtitle: '存储桶与访问配置' },
  { file: 'views/system/client/index.vue', title: '客户端管理', subtitle: '第三方客户端接入与授权' },
  { file: 'views/system/tenant/index.vue', title: '租户管理', subtitle: '租户、套餐与账号状态' },
  { file: 'views/system/tenantPackage/index.vue', title: '租户套餐管理', subtitle: '套餐功能与配额模板' },
  { file: 'views/monitor/online/index.vue', title: '在线用户', subtitle: '当前登录会话与强制下线' },
  { file: 'views/monitor/cache/index.vue', title: '缓存监控', subtitle: '缓存状态与清理' },
  { file: 'views/monitor/logininfor/index.vue', title: '登录日志', subtitle: '账号登录与退出记录' },
  { file: 'views/smartdock/assistant/memory/index.vue', title: '记忆', subtitle: '长期记忆开关、查看与导出' },
  { file: 'views/smartdock/assistant/conversion/index.vue', title: '文档转换', subtitle: '转换任务与队列状态' },
  { file: 'views/system/role/authUser.vue', title: '分配用户', subtitle: '为角色添加或移除用户' },
  { file: 'views/system/user/authRole.vue', title: '分配角色', subtitle: '为账号分配角色' },
  { file: 'views/system/notice/index.vue', title: '通知公告', subtitle: '系统公告与通知发布' }
];

describe('管理页统一页头 + 统一内容容器（19 页）', () => {
  for (const { file, title, subtitle } of PAGES) {
    it(`${file}：import 并使用 OperationsPageHeader，根为 dcs-ops-page 且无 p-2`, () => {
      const src = read(file);
      expect(src).toContain("import OperationsPageHeader from '@/components/OperationsPageHeader/index.vue';");
      const tpl = templateOf(src);
      expect(tpl.match(/<OperationsPageHeader\b/g) ?? []).toHaveLength(1);
      const tag = headerOpeningTag(tpl);
      expect(tag).toContain(`title="${title}"`);
      expect(tag).toContain(`subtitle="${subtitle}"`);

      const root = rootOpeningTag(tpl);
      expect(root).toContain('dcs-ops-page');
      expect(root).not.toMatch(/\bp-2\b/);
    });
  }

  it('页头组件固定渲染 h1，页面自身不再另写 h1（记忆 / 文档转换只留一个 H1）', () => {
    const headerComponent = read('components/OperationsPageHeader/index.vue');
    expect(headerComponent.match(/<h1\b/g) ?? []).toHaveLength(1);

    for (const file of ['views/smartdock/assistant/memory/index.vue', 'views/smartdock/assistant/conversion/index.vue']) {
      const tpl = templateOf(read(file));
      expect(tpl.match(/<h1\b/g) ?? [], `${file} 不应另写 h1`).toHaveLength(0);
      expect(tpl.match(/<OperationsPageHeader\b/g) ?? []).toHaveLength(1);
    }
  });

  it('文档转换：旧页头 h2 / cv-head / cv-title 已清掉，状态标签与操作按钮仍在页头 actions 里', () => {
    const src = read('views/smartdock/assistant/conversion/index.vue');
    const tpl = templateOf(src);
    expect(tpl).not.toContain('<h2');
    expect(tpl).not.toContain('文档转换</h2>');
    expect(tpl).not.toContain('class="cv-head"');
    expect(tpl).not.toContain('class="cv-title"');
    expect(src).not.toContain('.cv-head');
    expect(src).not.toContain('.cv-title');
    expect(src).not.toContain('.cv-actions');
    expect(tpl).toContain('<template #actions>');
    expect(tpl).toContain("v-hasPermi=\"['smartdock:conversion:manage']\"");
    expect(tpl).toContain("ov?.statusText ?? '加载中'");
    expect(src).not.toMatch(/padding:\s*16px 20px 40px/);
  });

  it('记忆页：无权限 / 未开启 / 加载 / 失败 / 空态保留，无旧页面级 h2 标题，嵌入设置页时不重复页头', () => {
    const src = read('views/smartdock/assistant/memory/index.vue');
    const tpl = templateOf(src);
    for (const text of ['没有记忆管理权限', '记忆未开启', '正在加载', '记忆加载失败', '还没有长期记忆']) {
      expect(tpl).toContain(text);
    }
    expect(tpl).not.toMatch(/<h1\b/);
    expect(tpl).not.toMatch(/<h2[^>]*>\s*(AI 助手 · 我的记忆|我的记忆|记忆)\s*<\/h2>/);
    expect(tpl).toContain('v-if="!embedded"');
    expect(src).toContain("inject<boolean>('smartdock-memory-embedded', false)");
    expect(read('views/smartdock/agent/settings.vue')).toContain("provide('smartdock-memory-embedded', true)");
  });

  it('文件管理内嵌文件配置页签上不叠第二个页头，独立访问仍带页头', () => {
    const ossIndex = templateOf(read('views/system/oss/index.vue'));
    expect(ossIndex).toContain('<oss-config-panel embedded />');

    const ossConfig = read('views/system/oss/config.vue');
    const tpl = templateOf(ossConfig);
    expect(tpl).toContain('<OperationsPageHeader v-if="!props.embedded"');
    expect(srcUsesEmbeddedDefault(ossConfig)).toBe(true);
  });
});

function srcUsesEmbeddedDefault(src: string): boolean {
  return /withDefaults\(defineProps<\{\s*embedded\?:\s*boolean\s*\}>\(\),\s*\{\s*embedded:\s*false\s*\}\)/.test(src);
}
