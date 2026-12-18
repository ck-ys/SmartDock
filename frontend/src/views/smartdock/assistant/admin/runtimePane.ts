/**
 * 运行环境页两种布局共用的纯函数（20261208-runenv 施工计划 4.4；20261209 换沙箱服务后改写）。
 *
 * 布局由后端下发的 route 决定（契约 3.1 / 裁定 11）：sandbox = 两栏新布局（照模拟界面 m1a / m9a），
 * local / 旧后端没这个字段 = 现有布局，前端不在本地猜。两栏与缺件卡的文字全部由后端下发，前端只管摆；
 * 这里只有三句页面固定文案（页头说明 / 开关说明 / 加固清单副标题）：沙箱路线照施工计划 3.3 改写，
 * 本地路线沿用今天页面上的原句（原句仍硬编码在 index.vue 的本地路线分支里，测试两头钉住防漂移）。
 *
 * 抽成纯函数便于单测（runtimePane.test.ts 逐字钉住）；页面只管摆。
 */

export type RuntimePaneMode = 'sandbox' | 'legacy';

/** 两种布局由后端下发的 route 决定（裁定 11）：只有 `route === 'sandbox'` 走新布局，其余一律现有布局 */
export function paneMode(rt: { route?: string | null } | null | undefined): RuntimePaneMode {
  return rt?.route === 'sandbox' ? 'sandbox' : 'legacy';
}

/** 行首字形（契约 3.3 的 RowVo.state）：pass ✓ / fail ✗ / skip – / plain 空；不认识的值按 plain 处理 */
export function rowGlyph(state: string | null | undefined): string {
  if (state === 'pass') return '✓';
  if (state === 'fail') return '✗';
  if (state === 'skip') return '–';
  return '';
}

/** 加固清单一行的三态字形（裁定 1）：量过且过 ✓ / 量过没过 ✗ / 没量 –；旧后端没 measured 字段时按 ok 画（跟今天一致） */
export function hardeningGlyph(h: { ok: boolean; measured?: boolean }): string {
  if (h.measured === false) return '–';
  return h.ok ? '✓' : '✗';
}

/**
 * 页面上这份结果是「上一次的」吗（波 A 第 36 件）：本进程没测过（runId 为空）且确实有过一次检测。
 * 从没检测过的（lastCheckAt 也空）不算——没有「上次」，标签照显状态「还没检测」，不挂「这不是刚测的」横幅
 *（主审视觉验收 2026-12-08 自抓：以前这种部署页头写着「上次检测于 时间未知」）。
 */
export function isStaleResult(rt: { runId: string | null; lastCheckAt: number | null } | null | undefined): boolean {
  return !!rt && !rt.runId && rt.lastCheckAt != null;
}

/**
 * 页头说明：沙箱路线缺 ≥1 样时换成缺件那句（照 m9a，<n> 填后端下发的 missing.count）；
 * 本地路线沿用今天页面上的原句（本地路线不缺件，不认这个参数）。
 */
export function paneHeadNote(mode: RuntimePaneMode, missingCount?: number): string {
  if (mode === 'sandbox') {
    if (missingCount !== undefined && missingCount >= 1) {
      return `跑脚本没问题；但有 ${missingCount} 样东西缺，遇到要用它们的任务会失败。`;
    }
    return '助手跑脚本时，每一趟起一个用完就删的小房间（默认 OpenSandbox 路线）：非 root、权限清零、内存与进程数有上限；当前不具备断网与只读根。各路线差异见 docs/sandbox.md。';
  }
  return '跑脚本关在本地 Docker 小房间：断网、根目录只读、非 root、只挂本会话的文件、限时、限内存与进程数。默认关，只有超级管理员能开（各路线差异见 docs/sandbox.md）。';
}

/** 开关卡说明：沙箱路线照施工计划 3.3 改写；本地路线沿用今天页面上的原句 */
export function paneSwitchNote(mode: RuntimePaneMode): string {
  if (mode === 'sandbox') {
    return '打开后每次使用前都会探一次沙箱服务（3 秒）；探不通就把这一趟判为没跑，不会偷偷降级到本机执行。';
  }
  return '打开时先做三步检测，三步全过才真的打开；之后每天凌晨复检，每次使用前再探一次（3 秒）。';
}

/** 加固清单副标题（两条路线同一句，照施工计划 3.3 节逐字）。
 *  本地路线原来沿用「五条保险，一眼看完」——那是清单只有 5 行时的旧句；清单改成 10 行、三态之后这句就对不上了
 *  （主审 2026-12-08 在真机页面上抓到：副标题说五条、下面列了十条）。过板的话只有这一句，不另造新句子。 */
export function paneHardeningSub(_mode: RuntimePaneMode): string {
  return '每一条都是量出来的；没量的写「没测」，不冒充通过';
}
