#!/usr/bin/env node
/*
 * README 真机截图 / GIF 重拍脚本（r7 工作台 + 6 个能力块）
 *
 * 前置
 *   1. 目标环境已启动（默认 http://127.0.0.1:5188；也可用 SHOTS_BASE 指向测试环境）。
 *   2. 演示库已加载内部协作演示数据（demo-io- 前缀四位同事），并有可用模型；
 *      本脚本会以成员账号建一个项目并上传 3 个示例文件、在对话里让助手处理并写入
 *      summary.md、点开预览与「⋯」菜单，再点一次技能卡、从模板打开新建自动化；
 *      以管理员账号让「创建任务草稿」停在等待确认卡（不点确认，不落库）并打开数据分析中心。
 *   3. 生成本机有 Chrome 与 ffmpeg；可用 PW_CHROMIUM_EXE / FFMPEG_BIN 指定路径。
 *
 * 用法
 *   cd frontend && node scripts/readme-screenshots.mjs
 *   产物（覆盖 docs/images/screenshots/）：
 *     01-workspace-files.gif       处理文件：选项目 → 对话里让助手处理 → 结果回写 → 预览 / 下载（GIF）
 *     02-workspace-ask.gif         会话：提问 → 调工具 → 回答（GIF）
 *     03-workspace-skill.gif       技能卡：点一下填好输入框（GIF）
 *     04-workspace-hitl.png        写操作：等待确认卡（静态，主区裁切）
 *     05-workspace-automation.gif  自动化：从模板新建（GIF）
 *     06-profile-analytics.png     数据分析中心（管理员）
 *   SHOTS_ONLY=01,02 只重拍指定编号。
 *
 * 清理
 *   拍完后请在库里清掉本轮生成的测试项目与会话（assistant_folder / assistant_conversation 及关联消息），
 *   或直接在演示账号下手工删除；脚本不自动改库。
 */
import { execFileSync } from 'node:child_process';
import { mkdirSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const HERE = dirname(fileURLToPath(import.meta.url));
const ROOT = resolve(HERE, '../..');
const OUT = resolve(ROOT, 'docs/images/screenshots');
const TMP = resolve(ROOT, '.workshop/tmp');

const BASE = (process.env.SHOTS_BASE || 'http://127.0.0.1:5188').replace(/\/$/, '');
const MEMBER_USER = process.env.SHOTS_MEMBER_USER || 'user003';
const ADMIN_USER = process.env.SHOTS_ADMIN_USER || 'admin';
const PASS = process.env.SHOTS_PASS || 'admin123';
const FFMPEG = process.env.FFMPEG_BIN || 'ffmpeg';
const ONLY = (process.env.SHOTS_ONLY || '').split(',').map((s) => s.trim()).filter(Boolean);
const want = (code) => ONLY.length === 0 || ONLY.includes(code);

const VIEWPORT = { width: 1440, height: 900 };
const HITL_PROMPT =
  '请直接调用 create_task 工具创建任务草稿，不要追问：title「周会纪要整理」，description「整理本周会议纪要并发给团队」，deadline「2026-12-25」，assigneeUserIds「9100000001」。';
const FILES_PROMPT =
  '请直接用 read_file 读取这个项目里的 action-plan.md、meeting-notes.md、follow-up.csv，把要点汇总成一份不超过 10 行的简报写入 summary.md，写完只回复一句「已写入 summary.md」。';

const log = (...a) => console.log('[shots]', ...a);

function ensureDir(dir) {
  mkdirSync(dir, { recursive: true });
  return dir;
}

function freshFrames(name) {
  const dir = ensureDir(resolve(TMP, `readme-shots-${process.pid}`, name));
  return dir;
}

async function grab(page, dir, n, clip) {
  const file = join(dir, `${String(n).padStart(4, '0')}.png`);
  await page.screenshot({ path: file, ...(clip ? { clip } : {}) });
  return file;
}

function makeGif(framesDir, outFile, { targetSeconds = 6, width = 760, fps = 11 } = {}) {
  const files = readdirSync(framesDir).filter((f) => /^\d+\.png$/.test(f)).sort();
  if (files.length < 2) throw new Error(`frames too few for ${outFile}: ${files.length}`);
  const inFps = Math.max(1, files.length / targetSeconds);
  const vf = `fps=${fps},scale=${width}:-2:flags=lanczos,split[s0][s1];[s0]palettegen=max_colors=160:stats_mode=diff[p];[s1][p]paletteuse=dither=bayer:bayer_scale=3`;
  execFileSync(
    FFMPEG,
    [
      '-y', '-loglevel', 'error',
      '-framerate', inFps.toFixed(3), '-i', join(framesDir, '%04d.png'),
      '-vf', vf, '-loop', '0', outFile,
    ],
    { stdio: ['ignore', 'ignore', 'inherit'] },
  );
  const kb = Math.round(statSync(outFile).size / 1024);
  log('gif', outFile, `${kb}KB`, `${files.length}f -> ~${targetSeconds}s (${inFps.toFixed(2)}fps in)`);
}

async function login(page, user) {
  await page.goto(`${BASE}/login`, { waitUntil: 'domcontentloaded' });
  await page.waitForSelector('#login-username', { timeout: 30000 });
  await page.fill('#login-username', user);
  await page.fill('#login-password', PASS);
  const agree = page.locator('.agreement-checkbox__box .el-checkbox__inner');
  if (await agree.count()) await agree.first().click();
  await page.locator('.login-submit').click();
  await page.waitForFunction(() => !location.pathname.includes('/login'), null, { timeout: 30000 });
  await page.waitForTimeout(1600);
  // 默认密码软提示：用真实 UI 点 × →「以后不再提醒」，不注入样式隐藏
  const x = page.locator('.dpn .dpn-x');
  if (await x.count()) {
    await x.first().click();
    await page.waitForTimeout(250);
    const never = page.getByRole('button', { name: '以后不再提醒' });
    if (await never.count()) await never.first().click();
    await page.waitForTimeout(300);
  }
  log('login ok:', user);
}

/** 拍完退出登录，释放在线会话名额（同一账号在线会话上限 12） */
async function logout(page) {
  try {
    const token = await page.evaluate(() => window.localStorage.getItem('Admin-Token'));
    if (!token) return;
    const status = await page.evaluate(
      async ({ base, token }) => {
        const r = await fetch(`${base}/dev-api/auth/logout`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${token}`, clientid: 'e5cd7e4891bf95d1d19206ce24a7b32e' },
        });
        return r.status;
      },
      { base: BASE, token: String(token).replace(/^"|"$/g, '') },
    );
    log('logout:', status);
  } catch (e) {
    log('logout skipped:', String(e).slice(0, 80));
  }
}

async function clickGateIfAny(page) {
  const gate = page.getByRole('button', { name: /继续发送|同意并继续/ });
  if (await gate.count()) {
    await gate.first().click();
    log('gate accepted');
    await page.waitForTimeout(500);
    return true;
  }
  return false;
}

async function startNewTask(page) {
  const btn = page.locator('.ag-new');
  if (await btn.count()) await btn.first().click();
  await page.waitForTimeout(700);
}

async function waitHome(page) {
  await page.waitForSelector('textarea', { timeout: 30000 });
  await page.waitForTimeout(900);
}

async function captureAsk(page, outFile, heroSrc) {
  await clickGateIfAny(page);
  await page.goto(`${BASE}/agent`, { waitUntil: 'domcontentloaded' });
  await waitHome(page);
  await clickGateIfAny(page);
  if (heroSrc) {
    await page.screenshot({ path: heroSrc });
    log('hero source', heroSrc);
  }
  const dir = freshFrames('02-ask');
  let n = 0;
  await grab(page, dir, ++n);
  const ta = page.locator('textarea').first();
  await ta.click();
  await ta.fill('我有哪些待办？');
  await page.waitForTimeout(300);
  await grab(page, dir, ++n);
  await ta.press('Enter');
  const started = Date.now();
  let doneAt = 0;
  while (Date.now() - started < 90000) {
    await clickGateIfAny(page);
    await grab(page, dir, ++n);
    const st = await page.evaluate(() => {
      const text = document.body.innerText || '';
      const stop = !!document.querySelector('button.round-btn.stop, .round-btn.stop, button[class*="stop"]');
      return { text, stop };
    });
    const answerReady = st.text.includes('已工作') && (st.text.includes('当前没有待办') || st.text.includes('已查阅'));
    if (answerReady && !st.stop) {
      if (!doneAt) doneAt = Date.now();
      if (Date.now() - doneAt > 900) break;
    } else {
      doneAt = 0;
    }
    await page.waitForTimeout(320);
  }
  // 展开工具步骤，收尾停留
  const more = page.getByText(/已查阅\s*\d+\s*项/).first();
  if (await more.count()) {
    await more.click().catch(() => {});
    await page.waitForTimeout(650);
    await grab(page, dir, ++n);
    await page.waitForTimeout(900);
    await grab(page, dir, ++n);
  }
  makeGif(dir, outFile, { targetSeconds: 6.5, width: 760, fps: 11 });
  return { frames: n, framesDir: dir };
}

async function captureSkill(page, outFile) {
  await page.goto(`${BASE}/agent`, { waitUntil: 'domcontentloaded' });
  await waitHome(page);
  await startNewTask(page);
  const dir = freshFrames('03-skill');
  let n = 0;
  await grab(page, dir, ++n);
  await page.waitForTimeout(400);
  await grab(page, dir, ++n);
  const card = page.getByRole('button', { name: /写周报/ }).first();
  await card.click();
  await page.waitForTimeout(450);
  for (let i = 0; i < 7; i++) {
    await grab(page, dir, ++n);
    await page.waitForTimeout(330);
  }
  const val = await page.locator('textarea').first().inputValue();
  log('skill filled:', val.slice(0, 40));
  makeGif(dir, outFile, { targetSeconds: 3.2, width: 760, fps: 10 });
  return { frames: n, val };
}

async function captureHitl(page, outFile) {
  await page.goto(`${BASE}/agent`, { waitUntil: 'domcontentloaded' });
  await waitHome(page);
  await startNewTask(page);
  const ta = page.locator('textarea').first();
  await ta.click();
  await ta.fill(HITL_PROMPT);
  const dir = freshFrames('04-hitl');
  let n = 0;
  const clip = { x: 265, y: 0, width: 1175, height: 900 };
  await grab(page, dir, ++n, clip);
  await ta.press('Enter');
  const started = Date.now();
  let found = false;
  while (Date.now() - started < 90000) {
    if (await clickGateIfAny(page)) continue;
    await grab(page, dir, ++n, clip);
    const body = await page.evaluate(() => document.body.innerText || '');
    if (body.includes('确认要执行这个操作吗') || body.includes('确认要创建该任务吗')) {
      found = true;
      break;
    }
    await page.waitForTimeout(340);
  }
  if (!found) {
    await page.screenshot({ path: outFile.replace(/\.png$/, '-failed.png'), clip });
    throw new Error('HITL confirmation card not found within 90s');
  }
  await page.waitForTimeout(900);
  await page.screenshot({ path: outFile, clip });
  log('png', outFile, `${Math.round(statSync(outFile).size / 1024)}KB`, 'HITL in', Math.round((Date.now() - started) / 1000), 's');
  return { frames: n };
}

async function captureAutomation(page, outFile) {
  await page.goto(`${BASE}/agent/automation`, { waitUntil: 'domcontentloaded' });
  await page.getByText('定时任务', { exact: true }).first().waitFor({ timeout: 30000 }).catch(() => {});
  await page.waitForTimeout(1800);
  const dir = freshFrames('05-automation');
  let n = 0;
  await grab(page, dir, ++n);
  await page.waitForTimeout(350);
  await grab(page, dir, ++n);
  const tpl = page.locator('.tpl-card').filter({ hasText: '写周报' }).first();
  await tpl.click();
  await page.waitForTimeout(1200);
  for (let i = 0; i < 6; i++) {
    await grab(page, dir, ++n);
    await page.waitForTimeout(320);
  }
  makeGif(dir, outFile, { targetSeconds: 4.2, width: 760, fps: 10 });
  return { frames: n };
}

function makeSampleFolder(dir) {
  const root = join(dir, '周会材料');
  ensureDir(root);
  writeFileSync(join(root, 'meeting-notes.md'), '# 周会纪要\n\n- 时间：2026-12-22 10:00\n- 议题：版本节奏与演示交付\n- 待办：周五前完成介绍页更新\n');
  writeFileSync(join(root, 'action-plan.md'), '# 行动计划\n\n- 负责人：产品研发部\n- 截止：2026-12-25\n- 产出：介绍页、真机截图与操作录屏\n');
  writeFileSync(join(root, 'follow-up.csv'), '事项,负责人,状态,截止日期\n介绍页重写,产品研发部,进行中,2026-12-25\n截图与录屏更新,产品研发部,进行中,2026-12-25\n');
  return root;
}

async function captureFiles(page, outFile) {
  await page.goto(`${BASE}/agent`, { waitUntil: 'domcontentloaded' });
  await waitHome(page);
  await clickGateIfAny(page);
  await startNewTask(page);
  const dir = freshFrames('01-files');
  let n = 0;
  await grab(page, dir, ++n);
  await page.waitForTimeout(350);
  await grab(page, dir, ++n);
  const uploadDir = makeSampleFolder(resolve(TMP, `readme-shots-${process.pid}`, 'upload'));
  // 选一个本地文件夹建项目：输入框工具条「＋」→ 上传文件夹 → 选目录 → 确认弹框（默认名就是文件夹名）
  await page.locator('.dcs-comp:visible .cfb-trigger').first().click();
  await page.waitForSelector('.fpm', { timeout: 5000 });
  await page.waitForTimeout(300);
  await grab(page, dir, ++n);
  const chooserPromise = page.waitForEvent('filechooser', { timeout: 15000 });
  await page.locator('.fpm-upload').click();
  const chooser = await chooserPromise;
  await chooser.setFiles(uploadDir);
  await page.waitForSelector('.fud', { timeout: 8000 });
  await page.waitForTimeout(350);
  await grab(page, dir, ++n);
  await page.waitForTimeout(350);
  await grab(page, dir, ++n);
  const confirm = page.locator('.fud-foot .fud-btn', { hasText: '创建并开始上传' });
  await confirm.waitFor({ state: 'visible', timeout: 10000 });
  await confirm.click();
  const started = Date.now();
  let uploaded = false;
  while (Date.now() - started < 30000) {
    await page.waitForTimeout(320);
    await grab(page, dir, ++n);
    const body = await page.evaluate(() => document.body.innerText || '');
    if (body.includes('上传完成')) {
      uploaded = true;
      break;
    }
  }
  if (!uploaded) throw new Error('folder upload did not report completion');
  await page.waitForTimeout(250);
  await grab(page, dir, ++n);
  await page.waitForTimeout(350);
  await grab(page, dir, ++n);
  const finish = page.locator('.fud-foot .fud-btn', { hasText: /^(完成|关闭)$/ });
  if (await finish.count()) {
    await finish.first().click();
    await page.waitForTimeout(400);
  }
  await grab(page, dir, ++n);
  await page.waitForTimeout(500);
  await grab(page, dir, ++n);
  // 对话里让助手处理：读文件 → 写 summary.md（写文件会弹确认卡）→ 结果回写会话文件夹
  const ta = page.locator('textarea').first();
  await ta.click();
  await ta.fill(FILES_PROMPT);
  await page.waitForTimeout(350);
  await grab(page, dir, ++n);
  await ta.press('Enter');
  await page.waitForTimeout(450);
  if (await clickGateIfAny(page)) await grab(page, dir, ++n);
  const t1 = Date.now();
  let confirmed = 0;
  let last = 0;
  while (Date.now() - t1 < 120000) {
    await page.waitForTimeout(400);
    const st = await page.evaluate(() => ({
      cfGo: !!document.querySelector('.cf-go'),
      stop: document.querySelectorAll('.dcs-comp .round-btn.stop.show').length,
      items: [...document.querySelectorAll('.fp-item-name')].map((e) => (e.textContent || '').trim()),
      text: document.body.innerText || ''
    }));
    if (st.cfGo) {
      await grab(page, dir, ++n);
      await page.locator('.cf-go').first().click();
      confirmed += 1;
      await page.waitForTimeout(500);
      await grab(page, dir, ++n);
      continue;
    }
    if (Date.now() - last > 450) {
      last = Date.now();
      await grab(page, dir, ++n);
    }
    if (st.items.includes('summary.md') && st.stop === 0 && (st.text.includes('已写入 summary.md') || st.text.includes('已处理'))) {
      break;
    }
  }
  const done = await page.evaluate(() => [...document.querySelectorAll('.fp-item-name')].map((e) => (e.textContent || '').trim()));
  if (!done.includes('summary.md')) throw new Error('summary.md did not appear in the file panel');
  await page.waitForTimeout(500);
  await grab(page, dir, ++n);
  await page.waitForTimeout(500);
  await grab(page, dir, ++n);
  // 点开 summary.md 预览，再打开「⋯」菜单展示下载入口
  await page.locator('.fp-item', { hasText: 'summary.md' }).first().click();
  await page.waitForTimeout(900);
  await grab(page, dir, ++n);
  await page.waitForTimeout(900);
  await grab(page, dir, ++n);
  const more = page.locator('.fp-more').first();
  if (await more.count()) {
    await more.click().catch(() => {});
    await page.waitForTimeout(500);
    await grab(page, dir, ++n);
    await page.waitForTimeout(500);
    await grab(page, dir, ++n);
  }
  makeGif(dir, outFile, { targetSeconds: 7.5, width: 760, fps: 10 });
  return { frames: n, confirmed };
}

async function captureAnalytics(page, outFile) {
  await page.goto(`${BASE}/insight/profile-analytics?source=dcs`, { waitUntil: 'domcontentloaded' });
  await page.getByText('数据分析中心', { exact: false }).first().waitFor({ timeout: 30000 }).catch(() => {});
  await page.waitForTimeout(4200);
  await page.screenshot({ path: outFile });
  log('png', outFile, `${Math.round(statSync(outFile).size / 1024)}KB`);
}

async function newContext(browser) {
  const ctx = await browser.newContext({
    viewport: VIEWPORT,
    deviceScaleFactor: 1,
    colorScheme: 'light',
    locale: 'zh-CN',
    timezoneId: 'Asia/Shanghai',
  });
  const page = await ctx.newPage();
  page.setDefaultTimeout(30000);
  const errors = [];
  page.on('pageerror', (e) => errors.push(String(e.message || e).slice(0, 180)));
  page.on('console', (m) => { if (m.type() === 'error') errors.push(m.text().slice(0, 180)); });
  return { ctx, page, errors };
}

async function main() {
  ensureDir(OUT);
  ensureDir(resolve(TMP, `readme-shots-${process.pid}`));
  const browser = await chromium.launch(process.env.PW_CHROMIUM_EXE ? { executablePath: process.env.PW_CHROMIUM_EXE } : {});
  const allErrors = [];
  try {
    if (want('01') || want('02') || want('03') || want('05')) {
      const { ctx, page, errors } = await newContext(browser);
      try {
        await login(page, MEMBER_USER);
        if (want('01')) await captureFiles(page, join(OUT, '01-workspace-files.gif'));
        if (want('02')) {
          await captureAsk(page, join(OUT, '02-workspace-ask.gif'), process.env.SHOTS_HERO_SRC || '');
        }
        if (want('03')) await captureSkill(page, join(OUT, '03-workspace-skill.gif'));
        if (want('05')) await captureAutomation(page, join(OUT, '05-workspace-automation.gif'));
      } finally {
        allErrors.push(...errors.map((e) => `member: ${e}`));
        await logout(page);
        await ctx.close();
      }
    }
    if (want('04') || want('06')) {
      const { ctx, page, errors } = await newContext(browser);
      try {
        await login(page, ADMIN_USER);
        if (want('04')) await captureHitl(page, join(OUT, '04-workspace-hitl.png'));
        if (want('06')) await captureAnalytics(page, join(OUT, '06-profile-analytics.png'));
      } finally {
        allErrors.push(...errors.map((e) => `admin: ${e}`));
        await logout(page);
        await ctx.close();
      }
    }
    log('done ->', OUT);
    if (allErrors.length) log('page errors:', allErrors.slice(0, 12));
  } finally {
    await browser.close();
    const tmpRoot = resolve(TMP, `readme-shots-${process.pid}`);
    if (!process.env.SHOTS_KEEP_FRAMES) {
      rmSync(tmpRoot, { recursive: true, force: true });
    } else {
      log('kept frames', tmpRoot);
    }
  }
}

main().catch((e) => {
  console.error('[shots] failed:', e);
  process.exit(1);
});
