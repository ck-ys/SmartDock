import { describe, expect, it } from 'vitest';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SRC = path.resolve(HERE, '../..');
const read = (rel: string) => fs.readFileSync(path.join(SRC, rel), 'utf8');

/**
 * 工单 C 接线守卫（node 环境读源码）：防「组件写了没挂载 / 接口写了没接 / fwd 没带专家」的静默失效。
 * 真实观感与交互在组件行为测试（jsdom）与真机验收里验。
 */
describe('工单 C 接线守卫 · 输入框两处挂载', () => {
  const composer = read('components/Assistant/Composer.vue');
  const tpl = composer.slice(composer.indexOf('<template>'), composer.lastIndexOf('</template>'));

  it('Composer 真的挂了 ExpertPicker 与 ExpertChip，且各只有一处', () => {
    expect(composer).toContain("import ExpertPicker from './ExpertPicker.vue';");
    expect(composer).toContain("import ExpertChip from './ExpertChip.vue';");
    expect((tpl.match(/<ExpertPicker\b/g) ?? []).length).toBe(1);
    expect((tpl.match(/<ExpertChip\b/g) ?? []).length).toBe(1);
  });

  it('ExpertPicker 在自主权按钮之后、spacer 之前；ExpertChip 在输入区内容行（textarea 之前）', () => {
    const mode = tpl.indexOf('class="modewrap"');
    const picker = tpl.indexOf('<ExpertPicker');
    const spacer = tpl.indexOf('<span class="spacer" />');
    expect(mode).toBeGreaterThan(-1);
    expect(picker).toBeGreaterThan(mode);
    expect(picker).toBeLessThan(spacer);

    const box = tpl.indexOf('ref="boxEl"');
    const chip = tpl.indexOf('<ExpertChip');
    const ta = tpl.indexOf('<textarea');
    expect(box).toBeGreaterThan(-1);
    expect(chip).toBeGreaterThan(box);
    expect(chip).toBeLessThan(ta);
  });

  it('两处挂载都只给智能体工作台宿主（v-if="agentWorkspace"）：悬浮助手与旧抽屉不出专家入口', () => {
    // 板上只授权了工作台输入框的「专家 ▾」与头像标签；Composer 由 /ai 业务页悬浮助手共用，
    // 去掉这个条件专家按钮就会出现在未授权的位置（构建与行为测试都不会红，只有这条会）。
    expect(tpl).toMatch(/<ExpertPicker v-if="agentWorkspace" \/>/);
    expect(tpl).toMatch(/<ExpertChip v-if="agentWorkspace" \/>/);
  });
});

describe('工单 C 接线守卫 · 首条消息 fwd 带 expertId 与会话恢复', () => {
  const ws = read('components/Assistant/AssistantWorkspace.vue');

  it('onSend 在新会话首条消息把已选专家的 id 放进 fwd.expertId', () => {
    const start = ws.indexOf('function onSend(');
    expect(start).toBeGreaterThan(-1);
    const fn = ws.slice(start, ws.indexOf('\n}', start));
    expect(fn).toContain('selectedExpert.value');
    expect(fn).toContain('state.draftMode');
    expect(fn).toContain('expertId: selectedExpert.value.id');
    expect(fn).toMatch(/send\(q, stamp, fwd, attachments\)/);
    expect(fn).toContain('setExpertInConversation(true)');
  });

  it('须知门放行不丢专家：onGateOk 按当前草稿态把 expertId 透传给 gateOk，并在放行后标成会话已绑专家', () => {
    const ua = read('components/Assistant/useAssistant.ts');
    const gateStart = ua.indexOf('function gateOk(');
    expect(gateStart).toBeGreaterThan(-1);
    const gateFn = ua.slice(gateStart, ua.indexOf('\n  }', gateStart));
    expect(gateFn).toContain('send(q,');
    expect(gateFn).toContain('fwd');
    const start = ws.indexOf('function onGateOk(');
    expect(start).toBeGreaterThan(-1);
    const fn = ws.slice(start, ws.indexOf('\n}', start));
    expect(fn).toContain('selectedExpert.value.id');
    expect(fn).toMatch(/expertId:\s*selectedExpert\.value\.id/);
    expect(fn).toMatch(/gateOk\(/);
    expect(fn).toContain('setExpertInConversation(true)');
  });

  it('新任务清空专家选择、打开会话按 by-thread 的 expertId 恢复、专家页召唤回新任务并选中', () => {
    expect(ws).toContain("from '@/views/smartdock/agent/bridge'");
    expect(ws).toContain('takePendingExpert');
    expect(ws).toContain('setExpertInConversation');
    expect(ws).toContain('registerNewTaskRunner');
    expect(ws).toContain('selectExpert');
    const newStart = ws.indexOf('async function onNewSession(');
    const newFn = ws.slice(newStart, ws.indexOf('\n}', newStart));
    expect(newFn).toContain('selectExpert(null)');
    expect(newFn).toContain('setExpertInConversation(false)');
    // 打开已有会话：读完历史后按 threadId 查 by-thread 的 expertId
    const openStart = ws.indexOf('async function openConversation(');
    const openFn = ws.slice(openStart, ws.indexOf('\n}\n', openStart));
    expect(openFn).toContain('syncConversationExpert(c.threadId)');
    expect(ws).toContain('getConversationByThread(threadId)');
    expect(ws).toContain('data?.expertId');
    expect(ws).toContain('listExperts');
    expect(ws).toContain('consumePendingExpert');
    expect(ws).toContain('isAgentSubview(p)');
  });

  it('对话页左栏「新任务」高亮：非子页时加 on 类', () => {
    expect(ws).toContain(':class="{ on: !subView }"');
  });

  it('路由新增 /agent/experts 子路由，render 在 AssistantWorkspace 的主区 router-view 内', () => {
    const router = read('router/index.ts');
    expect(router).toContain("path: 'experts'");
    expect(router).toContain("@/views/smartdock/agent/experts/index.vue");
    expect(router).toContain("title: '专家'");
  });

  it('左栏：agentNav 新增专家行、helpers 与子页名/高亮', () => {
    const nav = read('views/smartdock/agent/agentNav.ts');
    expect(nav).toContain("export const EXPERTS_PATH = '/agent/experts'");
    expect(nav).toContain('export function canSeeExperts');
    expect(nav).toContain("'smartdock:assistant:use'");
    expect(nav).toContain("if (path.startsWith(EXPERTS_PATH)) return '专家';");
    expect(nav).toContain("if (path.startsWith(EXPERTS_PATH)) return 'experts';");
    // 专家行在 buildAgentNav 里先于自动化入列
    const build = nav.slice(nav.indexOf('export function buildAgentNav'));
    expect(build).toMatch(/canSeeExperts[\s\S]*automation/);
  });
});

describe('工单 C 接线守卫 · 专家 API 与预填通道', () => {
  it('expert.ts 走统一 request 封装，端点/权限与契约一致', () => {
    const api = read('api/smartdock/assistant/expert.ts');
    expect(api).toContain("import request from '@/utils/request';");
    expect(api).toContain("'/assistant/subagent/experts'");
    expect(api).toContain('export interface ExpertVo');
    expect(api).toContain('export function listExperts');
    expect(api).toContain("method: 'get'");
    expect(api).not.toMatch(/from 'axios'|axios\./);
    expect(api).toContain('publishStatus');
    expect(api).toContain('sourceKind');
    expect(api).toContain('quickPrompts');
    expect(api).toContain('canEdit');
    // 状态与召唤文案的唯一口径（卡片只调函数，不在模板里另写一份）
    expect(api).toContain('已启用 · 同租户可用');
    expect(api).toContain('已停用');
    expect(api).toContain("'召唤'");
    expect(api).toContain("'使用'");
    expect(api).toContain("publishStatus === 'shared' && e.enabled === true");
  });

  it('bridge.ts 带专家预填通道与跨组件选中态（不写 localStorage）', () => {
    const bridge = read('views/smartdock/agent/bridge.ts');
    expect(bridge).toContain('export interface ExpertPick');
    expect(bridge).toContain('export const selectedExpert');
    expect(bridge).toContain('export const expertInConversation');
    expect(bridge).toContain('export function selectExpert');
    expect(bridge).toContain('export function setPendingExpert');
    expect(bridge).toContain('export function takePendingExpert');
    expect(bridge).toContain('export function registerNewTaskRunner');
    expect(bridge).toContain('export function runNewTask');
  });
});

describe('工单 C 接线守卫 · 专家页 / 卡片 / 选择器 / 标签', () => {
  const page = read('views/smartdock/agent/experts/index.vue');
  const card = read('views/smartdock/agent/experts/ExpertCard.vue');
  const picker = read('components/Assistant/ExpertPicker.vue');
  const chip = read('components/Assistant/ExpertChip.vue');

  it('专家页：权限 / 搜索防抖 / 骨架数量 / 空态失败文案 / 封面与召唤 / 第三页签「专家团」挂 TeamTab', () => {
    expect(page).toContain('smartdock:assistant:use');
    expect(page).toContain('专家中心');
    expect(page).toContain('专家团');
    expect(page).toContain("import TeamTab from './TeamTab.vue';");
    expect(page).toMatch(/<TeamTab[\s\S]{0,160}:can-edit="canManage"/);
    expect(page).not.toContain('连接器');
    expect(page).toContain('placeholder="搜索专家"');
    expect(page).toContain('300');
    expect(page).toContain('v-for="i in 6"');
    expect(page).toContain('v-for="i in 15"');
    expect(page).toContain('还没有可用的专家');
    expect(page).toContain('没有找到');
    expect(page).toContain('清除筛选');
    expect(page).toContain('专家列表加载失败');
    expect(page).toContain('重试');
    expect(page).toContain('setPendingExpert');
    expect(page).toContain("router.push('/agent')");
    expect(page).toContain('<ExpertCard');
    expect(page).toMatch(/grid-template-columns:\s*repeat\(5,/);
    expect(page).toMatch(/grid-template-columns:\s*repeat\(3,/);
    expect(page).toMatch(/grid-template-columns:\s*repeat\(2,/);
  });

  it('卡片：只渲染约定字段，悬停「召唤/使用」，停用不出按钮', () => {
    expect(card).toContain('emit(\'summon\'');
    expect(card).toContain('class="ex-call"');
    expect(card).toContain('expertStatusText(');
    expect(card).toContain('expertCallLabel(');
    expect(card).toContain('expertSourceLabel(');
    expect(card).toContain('isExpertCallable(');
    const cardTpl = card.slice(card.indexOf('<template>'), card.indexOf('</template>'));
    expect(cardTpl).not.toContain('使用量');
    expect(cardTpl).not.toContain('排名');
    expect(cardTpl).not.toContain('版本号');
    expect(cardTpl).not.toContain('专家 ID');
    expect(cardTpl).not.toContain('付费');
    // 手机/无悬停档常驻
    expect(card).toMatch(/@media\s*\(hover:\s*none\)/);
  });

  it('选择器：dialog/aria、分组与搜索、键盘、停用项管理员可见、管理入口权限、不渲染专家团', () => {
    expect(picker).toContain('aria-label="选择专家"');
    expect(picker).toContain('role="dialog"');
    expect(picker).toContain('width: 340px');
    expect(picker).toContain('max-height: 360px');
    expect(picker).not.toContain('专家团');
    expect(picker).toContain('ArrowDown');
    expect(picker).toContain('ArrowUp');
    expect(picker).toContain('Escape');
    expect(picker).toContain('Enter');
    expect(picker).toContain('启用并选择');
    expect(picker).toContain("emit('enable-and-select'");
    expect(picker).toContain('管理专家名册');
    expect(picker).toContain('smartdock:assistant:subagent:edit');
    expect(picker).toContain("publishStatus === 'shared'");
    expect(picker).toContain("publishStatus === 'disabled'");
    expect(picker).toContain('换专家会新开一个会话');
    expect(picker).toContain('mousedown');
  });

  it('头像标签：无底色主色文字、悬停换 ×、删除与确认、Backspace 清除', () => {
    expect(chip).toContain('expert-chip');
    expect(chip).toContain('移除专家');
    expect(chip).toContain('换专家会新开一个会话');
    expect(chip).toContain('Backspace');
    expect(chip).toContain('el-color-primary-light-9');
    expect(chip).toContain('expertInConversation');
  });
});

describe('弹层朝向接线守卫 · 按实际高度与裁切边界定上下（2026-12-22，390 真机顶部被裁后加）', () => {
  const pickerSrc = read('components/Assistant/ExpertPicker.vue');

  it('选边用 fitPopupVertical（按弹层自然高度），不再用只看 160 门槛的 choosePopupSide', () => {
    // 旧规则在 390 上会选「朝上」，弹层 310~360px 顶到滚动容器上沿被裁掉（搜索框上半截看不见）；
    // 构建与 jsdom 行为测试都不会红（jsdom 没有布局），只有这条和真机命中测试会。
    expect(pickerSrc).toContain("import { fitPopupVertical } from './popupGeometry';");
    expect(pickerSrc).not.toContain('choosePopupSide(');
    expect(pickerSrc).toMatch(/below\.value\s*=\s*fit\.below/);
  });

  it('上下空间按「会裁掉溢出内容的最近祖先」量，而不是只按视口', () => {
    expect(pickerSrc).toContain('function clipBounds(');
    expect(pickerSrc).toMatch(/rect\.top - bounds\.top/);
    expect(pickerSrc).toMatch(/bounds\.bottom - rect\.bottom/);
  });

  it('弹层挂上、列表条数变化、窗口尺寸变化后都会重新量；放不下时限高写进弹层内联样式', () => {
    expect(pickerSrc).toMatch(/open\.value = true;[\s\S]{0,400}nextTick\(syncPosition\)/);
    expect(pickerSrc).toMatch(/flatRows\.value\.length,[\s\S]{0,200}nextTick\(syncPosition\)/);
    expect(pickerSrc).toContain("'resize', syncPosition");
    expect(pickerSrc).toMatch(/s\.maxHeight = popMaxH\.value \+ 'px'/);
    expect(pickerSrc).toMatch(/:style="popStyle"/);
  });

  it('20 行这种超长列表：选择器先把自然高度限到弹层上限 360 再交给 fitPopupVertical 定朝向', () => {
    expect(pickerSrc).toContain('const POP_MAX_HEIGHT = 360;');
    expect(pickerSrc).toContain('Math.min(POP_MAX_HEIGHT, naturalHeight(popRef.value))');
  });
});

describe('工单 C 接线守卫 · 预填通道只在专家页召唤时写入（2026-12-22 加固）', () => {
  it('只有专家页 / 详情弹窗写 setPendingExpert；Composer / 选择器 / 标签 / 宿主都不直接写', () => {
    const page = read('views/smartdock/agent/experts/index.vue');
    const dialog = read('views/smartdock/agent/experts/ExpertDetailDialog.vue');
    expect(page).toContain('setPendingExpert(toExpertPick(');
    expect(dialog).toContain('setPendingExpert(toExpertPick(');
    for (const rel of [
      'components/Assistant/Composer.vue',
      'components/Assistant/ExpertPicker.vue',
      'components/Assistant/ExpertChip.vue',
      'components/Assistant/AssistantWorkspace.vue'
    ]) {
      expect(read(rel), rel).not.toMatch(/\bsetPendingExpert\s*\(/);
    }
  });

  it('宿主只在离开工作台子页（回到 /agent 主区）时消费预填专家', () => {
    const ws = read('components/Assistant/AssistantWorkspace.vue');
    const at = ws.indexOf('  () => route.path,');
    expect(at).toBeGreaterThan(-1);
    const block = ws.slice(at, at + 260);
    expect(block).toContain('if (!isAgentSubview(p))');
    expect(block).toContain('void consumePendingExpert();');
  });

  it('路由 /agent 的 children 里 experts 条目指向专家页、hidden 且标题「专家」', () => {
    const router = read('router/index.ts');
    const at = router.indexOf("path: 'experts'");
    expect(at).toBeGreaterThan(-1);
    const entry = router.slice(at, at + 240);
    expect(entry).toContain("@/views/smartdock/agent/experts/index.vue");
    expect(entry).toContain("title: '专家'");
    expect(entry).toContain('hidden: true');
    const agentAt = router.indexOf("path: '/agent',");
    expect(agentAt).toBeGreaterThan(-1);
    expect(at).toBeGreaterThan(agentAt);
  });
});
