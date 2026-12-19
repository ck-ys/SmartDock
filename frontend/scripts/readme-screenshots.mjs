#!/usr/bin/env node
/*
 * README 12 张真机截图：统一 1440×900 / 亮色 / 同一套演示数据。
 *
 * 前置
 *   1. 后端 8090、前端 5188 已启动（端口铁律，勿改）。
 *   2. 演示库已播内部协作故事（uid 前缀 demo-io-）：
 *        node backend/script/demo/seed-internal-ops-demo.js --days 30
 *      并在「数据分析 → 重建汇总」跑一次全量重建（或直接 POST /analytics/rebuild?source=dcs&days=45）。
 *   3. 助手相关几张依赖可用的模型 Key；模型不可用时仍会出图，但画面停在提问气泡上。
 *
 * 用法
 *   cd frontend && node scripts/readme-screenshots.mjs
 *   产物覆盖 ../docs/images/screenshots/ 的 12 个文件：
 *   11/12（助手）、14/15/17/18/19（管理端）、22/23/24（能力中心）、25/26（自动化）。
 *
 * 注意
 *   Sa-Token 同账号重复登录会顶掉旧 token：拍图期间别用同一账号跑别的脚本，
 *   否则页面接口批量 401、助手会卡在「执行中」。
 */
import { mkdirSync, statSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const HERE = dirname(fileURLToPath(import.meta.url));
const OUT = resolve(HERE, '../../docs/images/screenshots');

const BASE = process.env.SHOTS_BASE || 'http://127.0.0.1:5188';
const USER = process.env.SHOTS_USER || 'admin';
const PASS = process.env.SHOTS_PASS || 'admin123';
const ASK = process.env.SHOTS_ASK || '我发布的任务提交进度怎么样？';
/** 11 号图用：一条「要写库」的请求，用来让助手弹出操作确认卡（只截卡，不点确认）。 */
const HITL_ASK =
  process.env.SHOTS_HITL_ASK ||
  '帮我建一个任务草稿：任务名「演示文稿评审」，填给 stu001，截止日期 2026-11-05，类型填表，说明：演示用';
/** 首次使用「三条承诺」须知门按用户持久化；演示超管 admin 的 userId 固定为 1。 */
const GATE_UIDS = (process.env.SHOTS_GATE_UIDS || '1').split(',').map((s) => s.trim()).filter(Boolean);
/** SHOTS_ONLY=25 只重拍某几张（改版后补拍用），不填=全拍。 */
const ONLY = (process.env.SHOTS_ONLY || '').split(',').map((s) => s.trim()).filter(Boolean);
const want = (code) => ONLY.length === 0 || ONLY.includes(code);

const VIEWPORT = { width: 1440, height: 900 };
const DEV_OVERLAY_CSS =
  '#__vue-devtools-container__, #vue-inspector-container, .vite-plugin-vue-devtools__panel { display: none !important; }';

const log = (...a) => console.log('[shots]', ...a);

async function login(page) {
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' });
  await page.waitForSelector('#login-username', { timeout: 30000 });
  await page.fill('#login-username', USER);
  await page.fill('#login-password', PASS);
  const agree = page.locator('.agreement-checkbox .el-checkbox__inner, .agreement-checkbox__box .el-checkbox__inner');
  if (await agree.count()) {
    const cls = await agree.first().evaluate((el) => el.parentElement?.className || '');
    if (!/is-checked/.test(cls)) await agree.first().click({ force: true }).catch(() => {});
  }
  await page.locator('.login-submit').click();
  await page.waitForFunction(() => !location.pathname.includes('/login'), null, { timeout: 30000 });
  await page.waitForTimeout(1500);
  // 干净的浏览器上下文每次都会重新弹须知门；用同一把存储键预先放行（见 useAssistant 的 gateOk）
  await page.evaluate((uids) => {
    for (const id of uids) {
      try {
        localStorage.setItem(`assistant:gateOk:${id}`, '1');
      } catch {
        /* 存储不可用就算了，askNewSession 还会兜底点按钮 */
      }
    }
  }, GATE_UIDS);
  log('login ok:', USER);
}

/** 每张图拍前统一：隐藏 dev 浮层 + 等图表动画落定。 */
async function settle(page, ms = 1200) {
  await page.addStyleTag({ content: DEV_OVERLAY_CSS });
  await page.waitForTimeout(ms);
}

async function shot(page, file) {
  const path = join(OUT, file);
  await page.screenshot({ path });
  const kb = Math.round(statSync(path).size / 1024);
  log('shot', file, `${kb}KB`);
}

async function goto(page, path, waitText, settleMs = 1200) {
  await page.goto(`${BASE}${path}`, { waitUntil: 'domcontentloaded' });
  if (waitText) await page.getByText(waitText, { exact: false }).first().waitFor({ timeout: 30000 });
  await settle(page, settleMs);
}

/** 同一页多段内容：按可见文字把目标段滚进视口，找不到只警告不中断（页面重构后仍能出图）。 */
async function focusText(page, text) {
  const el = page.getByText(text, { exact: false }).first();
  try {
    await el.waitFor({ state: 'visible', timeout: 8000 });
    await el.scrollIntoViewIfNeeded();
    await page.waitForTimeout(900);
  } catch {
    log('warn: 页面里没找到「' + text + '」，按当前画面出图');
  }
}

async function openAssistant(page) {
  const fab = page.locator('.dcs-fab');
  await fab.waitFor({ state: 'visible', timeout: 15000 });
  // 单击=快捷菜单，再单击才开抽屉（见布局组件注释）
  await fab.click();
  await page.waitForTimeout(600);
  await fab.click();
  await page.locator('aside.dcs-dw.open').waitFor({ state: 'visible', timeout: 15000 });
}

async function askNewSession(page, question) {
  // Alt+N = 新建会话，避免历史消息挤进画面
  await page.keyboard.press('Alt+n');
  await page.waitForTimeout(900);
  const input = page.locator('.dcs-dw textarea').first();
  await input.click();
  await input.fill(question);
  await input.press('Enter');
  const gate = page.locator('.dcs-gate .gok');
  try {
    await gate.first().waitFor({ state: 'visible', timeout: 6000 });
    await gate.first().click();
    log('gate accepted');
  } catch {
    /* 本会话已同意过则无门 */
  }
}

/** 轮询抽屉里出现「已完成」；模型不可用会超时，超时后照样出图。 */
async function waitAnswer(page, timeoutMs = 120000) {
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const text = await page.evaluate(() => document.querySelector('aside.dcs-dw')?.innerText || '');
    if (/已完成/.test(text)) {
      await page.waitForTimeout(1200);
      return true;
    }
    await page.waitForTimeout(1000);
  }
  log('warn: 等回答超时（模型可能不可用），按当前画面出图');
  return false;
}

/** 会话页发一条「要写库」的请求，等到操作确认卡出现（不点确认——要的就是卡本身）。 */
async function startHitl(page, timeoutMs = 150000) {
  const box = page.locator('textarea').first();
  await box.waitFor({ state: 'visible', timeout: 15000 });
  await box.click();
  await box.fill(HITL_ASK);
  await box.press('Enter');
  const deadline = Date.now() + timeoutMs;
  while (Date.now() < deadline) {
    const text = await page.evaluate(() => document.body.innerText || '');
    if (/确认要执行这个操作吗/.test(text)) {
      await page.waitForTimeout(1500);
      return true;
    }
    await page.waitForTimeout(1200);
  }
  log('warn: 等操作确认卡超时（模型或工具不可用），按当前画面出图');
  return false;
}

const main = async () => {
  mkdirSync(OUT, { recursive: true });
  // PW_CHROMIUM_EXE：本机没装 playwright 注册版浏览器时，用环境变量指到已有 chrome.exe
  const browser = await chromium.launch(
    process.env.PW_CHROMIUM_EXE ? { executablePath: process.env.PW_CHROMIUM_EXE } : {}
  );
  const ctx = await browser.newContext({
    viewport: VIEWPORT,
    deviceScaleFactor: 1,
    colorScheme: 'light',
    locale: 'zh-CN',
    timezoneId: 'Asia/Shanghai',
  });
  const page = await ctx.newPage();
  page.setDefaultTimeout(30000);

  try {
    await login(page);

    if (want('14')) {
      // 工具开关矩阵：管理端「能力」段（技能库已搬到智能体能力中心）
      await goto(page, '/ai/assistant-admin?tab=caps', 'AI 助手', 2400);
      await focusText(page, '能力');
      await shot(page, '14-assistant-toolgate.png');
    }

    if (want('15')) {
      // 技能库：智能体能力中心 · 技能（编辑区）
      await goto(page, '/ai/assistant-caps?s=skills', '能力中心', 2200);
      await focusText(page, '技能');
      await shot(page, '15-assistant-skill.png');
    }

    if (want('17')) {
      // 能力全景：管理端「能力」段底部的行为总纲
      await goto(page, '/ai/assistant-admin?tab=caps', 'AI 助手', 2400);
      await focusText(page, '行为总纲');
      await shot(page, '17-assistant-panorama.png');
    }

    if (want('18')) {
      // 外部工具 MCP：智能体能力中心 · MCP（服务挂载 + 调用日志）
      await goto(page, '/ai/assistant-caps?s=mcp', '能力中心', 2200);
      await focusText(page, 'MCP');
      await shot(page, '18-assistant-mcp.png');
    }

    if (want('19')) {
      // 每人每天额度：管理端「规则」段
      await goto(page, '/ai/assistant-admin?tab=rules', 'AI 助手', 2400);
      await focusText(page, '每人每天额度');
      await shot(page, '19-assistant-quota.png');
    }

    if (want('22')) {
      await goto(page, '/agent/settings?s=skills', null, 2200);
      await shot(page, '22-workspace-skills.png');
    }

    if (want('23')) {
      await goto(page, '/agent/settings?s=tools', null, 2200);
      await shot(page, '23-workspace-tools.png');
    }

    if (want('24')) {
      await goto(page, '/agent/settings?s=mcp', null, 2200);
      await shot(page, '24-workspace-mcp.png');
    }

    if (want('25')) {
      await goto(page, '/agent/automation', '自动化', 2000);
      await shot(page, '25-workspace-automation.png');
    }

    if (want('26')) {
      // 新建自动化：同一路由的 new 形态（左栏/顶栏原地不动）
      await goto(page, '/agent/automation/new', '新建自动化', 2000);
      await shot(page, '26-workspace-automation-new.png');
    }

    if (want('11')) {
      await goto(page, '/ai/assistant', '我的助手会话', 1600);
      await startHitl(page);
      await shot(page, '11-assistant-hitl.png');
    }

    if (want('12')) {
      // 运行健康是进程内累计：先跑两轮正常问答，让「收尾方式」只出现正常完成
      await goto(page, '/index', '总览', 1200);
      await openAssistant(page);
      for (const q of [ASK, '查询待办事项']) {
        await askNewSession(page, q);
        await waitAnswer(page);
      }
      await goto(page, '/ai/assistant-admin', 'AI 助手', 2400);
      await shot(page, '12-assistant-admin.png');
    }

    // 历史存档：01–10 已不被 README 引用，默认不拍（旧文件留在 docs/images/screenshots 作历史）。
    // 需要补旧版数据分析图时显式 SHOTS_LEGACY=02；源口径已改成新演示种子使用的 dcs。
    if (process.env.SHOTS_LEGACY === '02') {
      await goto(page, '/insight/profile-analytics?source=dcs', '数据分析中心', 2000);
      await shot(page, '02-analytics.png');
    }

    log('done ->', OUT);
  } finally {
    await browser.close();
  }
};

main().catch((e) => {
  console.error('[shots] failed:', e);
  process.exit(1);
});
