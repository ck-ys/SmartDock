<template>
  <div class="dep-ws" :class="{ 'is-embedded': props.embedded }">
    <main class="dep-main">
      <div v-if="!vo && loading" class="dep-empty">正在读取部署形态…</div>
      <div v-else-if="!vo && error" class="dep-empty">
        <b>部署形态没读出来</b>
        <p>{{ normalizeDeploymentCopy(error) }}</p>
        <button class="dep-btn dep-btn--primary" type="button" @click="reload">重试</button>
      </div>

      <template v-else-if="vo">
        <div class="dep-head">
          <div class="dep-head-main">
            <h1>部署形态</h1>
            <p>
              当前：{{ currentCard.title }}（{{ currentCard.shortLabel }}）。形态只决定显示哪些管理入口，不换代码、不换表、不迁移数据。
            </p>
          </div>
          <span class="dep-badge dep-badge--current">当前 · {{ currentCard.shortLabel }}</span>
        </div>

        <div class="dep-banner">
          <IconSpan name="info" :size="14" />
          <span v-if="canChange"
            ><b>切换规则：</b>升级随时可做；降级只在还没有多成员 / 第二租户 / 负责人之外角色时可用。降级只改显示，不删数据；不满足时按钮置灰并写明原因。</span
          >
          <span v-else>形态由负责人或平台管理员调整；你能看到哪些管理入口，以当前形态为准。</span>
        </div>

        <div class="dep-grid">
          <article v-for="card in cards" :key="card.mode" class="dep-card" :class="{ 'is-current': card.mode === vo.mode }">
            <div class="dep-card-head">
              <span class="dep-badge" :class="badgeClass(card.mode)">{{ badgeOf(card.mode) }}</span>
            </div>
            <h2>{{ card.title }}</h2>
            <p class="dep-human">{{ card.human }}</p>
            <p class="dep-note">{{ noteOf(card.mode) }}</p>

            <div v-if="canChange && card.mode !== vo.mode" class="dep-card-foot">
              <button
                v-if="isUpgradeTarget(card.mode)"
                class="dep-btn dep-btn--primary"
                type="button"
                :disabled="busy"
                @click="onUpgrade(card.mode)"
              >
                升级到 {{ card.shortLabel }}
              </button>
              <button
                v-else
                class="dep-btn"
                type="button"
                :disabled="busy || !canDowngradeTo(card.mode)"
                :title="downgradeTitle(card.mode)"
                @click="onDowngrade(card.mode)"
              >
                降级到 {{ card.shortLabel }}
              </button>
            </div>
          </article>
        </div>

        <!-- 演示模式开关（简化板 v2.0 Q1 用户回执微调：放「系统设置」里） -->
        <section v-if="canEditDemoSwitch" class="dep-demo-card" aria-label="演示模式">
          <div class="dep-demo-main">
            <h2>演示模式</h2>
            <p class="dep-human">
              开启后，登录页会出现「进入演示」横条，访客不用注册就能进团队演示环境体验对话、任务与画像分析；演示数据每天 04:00 自动复原，不能改密码。关闭后登录页入口立即消失，不重启后端。
            </p>
          </div>
          <div class="dep-demo-ctrl">
            <span class="dep-badge" :class="demoEnabled ? 'is-ok' : 'is-off'">{{ demoEnabled ? '已开启' : '已关闭' }}</span>
            <el-switch
              v-model="demoEnabled"
              :loading="demoBusy"
              :disabled="demoBusy"
              aria-label="演示模式开关"
              @change="onDemoSwitchChange"
            />
          </div>
        </section>

        <!-- 降级检查只给能改形态的人看：检查项里有「当前有几个租户」这类数字，成员改不了也不必看到
             （2026-12-14 读图审查） -->
        <section v-if="canChange" class="dep-check" aria-label="降级检查">
          <h2>降级检查</h2>
          <p class="dep-check-sub">降级只改显示，不删数据；以下条件全满足才可用。</p>

          <div v-if="checks.length" class="dep-check-grid">
            <div v-for="c in checks" :key="c.key" class="dep-check-cell">
              <span class="dep-check-label">{{ normalizeDeploymentCopy(c.label) }}</span>
              <div class="dep-check-value">
                <b>{{ c.value }}</b>
                <span class="dep-badge" :class="c.ok ? 'is-ok' : 'is-bad'">{{ c.ok ? '满足' : '不满足' }}</span>
              </div>
              <p v-if="!c.ok && c.hint" class="dep-check-hint">{{ normalizeDeploymentCopy(c.hint) }}</p>
            </div>
          </div>

          <p v-if="vo.mode === 'solo'" class="dep-check-reason">当前已是最低一级，没有可降级的目标。</p>
          <template v-else-if="checks.length">
            <button
              v-if="canChange && allChecksOk && vo.downgrade.target"
              class="dep-btn dep-btn--primary dep-check-act"
              type="button"
              :disabled="busy"
              @click="onDowngrade(vo.downgrade.target)"
            >
              降级到 {{ targetShortLabel }}
            </button>
            <p v-else-if="canChange" class="dep-check-reason">还不满足，先处理上面标红的项。</p>
          </template>
        </section>
        <p v-else class="dep-ro-note"><IconSpan name="lock" :size="14" /> 只有负责人或平台管理员能改部署形态。</p>
      </template>
    </main>
  </div>
</template>

<script setup lang="ts">
/**
 * 部署形态页（工单 F2 §3.2）：独立工作台子路由 /agent/deployment；企业后台头像菜单「部署形态」由 SettingsGateway 转到本页。
 * embedded 模式保留给既有嵌入调用；设置壳不再提供部署形态直达地址。
 * 三张卡 = Solo / Shared / Org；当前黑边，升级按钮常在，降级只在一级内且检查全绿时可用。
 * 形态只改显示，不换代码、不换表、不迁数据。
 */
import { computed, onMounted, ref } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import { useDeploymentStore } from '@/store/modules/deployment';
import { changeDeploymentMode, type DeploymentVo, type DeployMode } from '@/api/smartdock/deployment';
import { MODE_CARDS, MODE_ORDER, normalizeDeploymentCopy } from './modeCards';
import { getDemoSwitch, updateDemoSwitch } from '@/api/smartdock/demo';
import { checkPermi } from '@/utils/permission';

/** embedded=true 时嵌入设置壳（Q4-1），去掉整页高度/最大宽度，保留原有三张卡与权限分支 */
const props = withDefaults(defineProps<{ embedded?: boolean }>(), { embedded: false });

const store = useDeploymentStore();
const busy = ref(false);

const vo = computed(() => store.vo);
const loading = computed(() => store.loading);
const error = computed(() => store.error);
const canChange = computed(() => vo.value?.canChange === true);
const checks = computed(() => vo.value?.downgrade?.checks ?? []);
const allChecksOk = computed(() => checks.value.length > 0 && checks.value.every((c) => c.ok));
const cards = MODE_ORDER.map((mode) => MODE_CARDS[mode]);
const currentCard = computed(() => (vo.value ? MODE_CARDS[vo.value.mode] : MODE_CARDS.solo));
const targetShortLabel = computed(() => {
  const target = vo.value?.downgrade?.target;
  return target ? MODE_CARDS[target].shortLabel : '';
});

function modeIndex(mode: DeployMode): number {
  return MODE_ORDER.indexOf(mode);
}

function isUpgradeTarget(mode: DeployMode): boolean {
  if (!vo.value) return false;
  return modeIndex(mode) > modeIndex(vo.value.mode);
}

function badgeOf(mode: DeployMode): string {
  if (!vo.value) return '';
  if (mode === vo.value.mode) return '当前状态';
  if (isUpgradeTarget(mode)) return '可升级';
  return vo.value.downgrade.allowed && vo.value.downgrade.target === mode ? '可降级' : '不可降级';
}

function badgeClass(mode: DeployMode): string {
  if (!vo.value) return '';
  if (mode === vo.value.mode) return 'is-current';
  if (isUpgradeTarget(mode)) return 'is-up';
  return vo.value.downgrade.allowed && vo.value.downgrade.target === mode ? 'is-down' : 'is-blocked';
}

function noteOf(mode: DeployMode): string {
  if (!vo.value) return '';
  const card = MODE_CARDS[mode];
  if (mode === vo.value.mode) return card.init;
  return isUpgradeTarget(mode) ? card.upgradeNote : card.downgradeNote;
}

function canDowngradeTo(mode: DeployMode): boolean {
  return vo.value?.downgrade?.allowed === true && vo.value?.downgrade?.target === mode;
}

function downgradeTitle(mode: DeployMode): string {
  if (!vo.value) return '';
  const target = vo.value.downgrade.target;
  if (target && target !== mode) {
    return `一次只能降一级，先降到 ${MODE_CARDS[target].shortLabel}`;
  }
  if (!vo.value.downgrade.allowed) {
    return '还不满足降级条件，先在下面处理标红的项';
  }
  return '降级只改显示、不删数据';
}

function reload() {
  void store.fetch(true);
}

async function applyMode(target: DeployMode) {
  if (busy.value || !vo.value) return;
  busy.value = true;
  try {
    const res = await changeDeploymentMode({ mode: target, expectedVersion: vo.value.version });
    const next = (res as unknown as { data?: DeploymentVo })?.data;
    if (next) store.apply(next);
    ElMessage.success(`已切换到 ${MODE_CARDS[target].shortLabel}`);
  } catch (e: any) {
    ElMessage.error(normalizeDeploymentCopy(e?.message || '切换失败，请稍后再试'));
  } finally {
    busy.value = false;
  }
}

async function onUpgrade(target: DeployMode) {
  const card = MODE_CARDS[target];
  try {
    await ElMessageBox.confirm(`升级到 ${card.shortLabel}？只改显示、不删数据，升级后相关管理入口会出现。`, '切换部署形态', {
      confirmButtonText: '升级',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  await applyMode(target);
}

async function onDowngrade(target: DeployMode | null) {
  if (!target || !vo.value || !canDowngradeTo(target)) return;
  const card = MODE_CARDS[target];
  try {
    await ElMessageBox.confirm(`降级到 ${card.shortLabel}？只改显示、不删数据；相关管理入口会隐藏，数据仍保留。`, '切换部署形态', {
      confirmButtonText: '降级',
      cancelButtonText: '取消',
      type: 'warning'
    });
  } catch {
    return;
  }
  await applyMode(target);
}

// ===== 演示模式开关（只改 sys_config.demo.enabled，后端缓存即时刷新，不重启） =====
const canEditDemoSwitch = computed(() => checkPermi(['system:config:edit']));
const demoEnabled = ref(false);
const demoBusy = ref(false);

async function loadDemoSwitch() {
  if (!canEditDemoSwitch.value) return;
  try {
    const res = await getDemoSwitch();
    demoEnabled.value = (res as unknown as { data?: { enabled?: boolean } })?.data?.enabled === true;
  } catch {
    // 读取失败保持默认关，不弹错影响部署形态主功能
  }
}

async function onDemoSwitchChange(val: boolean | string | number) {
  const on = val === true;
  demoBusy.value = true;
  try {
    await updateDemoSwitch(on);
    ElMessage.success(on ? '演示模式已开启，登录页已出现「进入演示」横条' : '演示模式已关闭，登录页入口已隐藏');
  } catch (e: any) {
    demoEnabled.value = !on;
    ElMessage.error(e?.message || '开关保存失败，请稍后再试');
  } finally {
    demoBusy.value = false;
  }
}

onMounted(() => {
  void store.fetch();
  void loadDemoSwitch();
});
</script>

<style lang="scss" scoped>
.dep-ws {
  /* 本地色槽只做语义别名：值全部指向全局令牌，暖纸 / 冷灰 × 明暗自动跟。
     文字三档：--text-2 次级 / --mut 说明 / --faint 最淡（占位级，纸底与面板底都 ≥ 4.5:1）。
     动作色 --acc 是墨色不是色板主色：工作台动作色 = 文字色（Q13），蓝 / 陶土留给选中态与链接。 */
  --bd: var(--app-border);
  --bd-soft: var(--app-rule);
  --bg: var(--app-ground);
  --panel: var(--app-surface);
  --text: var(--app-text);
  --text-2: var(--app-muted);
  --mut: var(--app-faint);
  --faint: var(--el-text-color-placeholder);
  --acc: var(--app-text);
  --acc-txt: var(--app-surface);
  --ok: var(--el-color-success);
  --ok-bg: var(--el-color-success-light-9);
  --bad: var(--el-color-danger);
  --bad-bg: var(--el-color-danger-light-9);
  --warn-bg: var(--el-color-warning-light-9);
  --warn-text: var(--el-color-warning);
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  background: var(--bg);
  color: var(--text);
  font-size: 13px;
  line-height: 1.5;
}
.dep-main {
  flex: 1;
  width: 100%;
  max-width: 1120px;
  margin: 0 auto;
  padding: 20px 32px 48px;
  box-sizing: border-box;
  overflow-y: auto;
}
.dep-ws.is-embedded {
  height: auto;
  flex: 1;
  background: transparent;
}
.dep-demo-card {
  margin-top: 20px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 20px;
  padding: 18px 20px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
}
.dep-demo-main {
  min-width: 0;
}
.dep-demo-main h2 {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  color: var(--text);
}
.dep-demo-main .dep-human {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--mut);
  line-height: 1.6;
}
.dep-demo-ctrl {
  flex: none;
  display: flex;
  align-items: center;
  gap: 12px;
}
.dep-badge.is-off {
  color: var(--mut);
  background: var(--bg);
}
@media (max-width: 640px) {
  .dep-demo-card {
    flex-direction: column;
    align-items: flex-start;
    gap: 12px;
  }
}
.dep-ws.is-embedded .dep-main {
  max-width: none;
  padding: 16px 20px 24px;
}
.dep-empty {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 10px;
  padding: 48px 8px;
  color: var(--mut);
  font-size: 13px;
}
.dep-empty b {
  color: var(--text);
  font-size: 15px;
  font-weight: 600;
}
.dep-empty p {
  margin: 0;
}
.dep-head {
  display: flex;
  align-items: flex-start;
  gap: 16px;
}
.dep-head-main {
  min-width: 0;
}
.dep-head h1 {
  margin: 0;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  letter-spacing: -0.2px;
}
.dep-head p {
  margin: 6px 0 0;
  color: var(--mut);
  font-size: 13px;
}
.dep-badge {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border: 1px solid var(--bd);
  border-radius: 999px;
  color: var(--text-2);
  background: var(--panel);
  font-size: 12px;
  white-space: nowrap;
}
.dep-head > .dep-badge {
  margin-left: auto;
  flex: none;
}
.dep-badge--current {
  /* 「当前 · Solo」页头徽章与卡内 is-current 同一副面孔：中性选中底，绿色留给真正的成功语义 */
  border-color: transparent;
  background: var(--app-active);
  color: var(--text);
}
.dep-badge.is-current {
  border-color: transparent;
  background: var(--app-active);
  color: var(--text);
}
.dep-badge.is-up {
  border-color: var(--bd);
  color: var(--text-2);
}
.dep-badge.is-down {
  border-color: transparent;
  background: var(--warn-bg);
  color: var(--warn-text);
}
.dep-badge.is-blocked {
  border-color: var(--bd-soft);
  color: var(--faint);
}
.dep-badge.is-ok {
  border-color: transparent;
  background: var(--ok-bg);
  color: var(--ok);
}
.dep-badge.is-bad {
  border-color: transparent;
  background: var(--bad-bg);
  color: var(--bad);
}
.dep-banner {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  margin: 16px 0 18px;
  padding: 10px 12px;
  /* 静态规则说明走中性凸起底（ZCode 红线：语义色不做非语义装饰），警告色只留给真正的警告与徽标 */
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--app-raised);
  color: var(--text-2);
  font-size: 12px;
  line-height: 1.6;
}
.dep-banner b {
  font-weight: 600;
}
.dep-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}
.dep-card {
  display: flex;
  flex-direction: column;
  min-height: 220px;
  padding: 16px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
  box-sizing: border-box;
}
.dep-card.is-current {
  /* 当前卡用墨色描边强调（ZCode 选中 = 黑边，不拿色板主色画框）；工作台动作色 = 文字色（Q13） */
  border: 2px solid var(--acc);
  padding: 15px;
}
.dep-card-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-height: 22px;
}
.dep-card h2 {
  margin: 10px 0 0;
  font-size: 15px;
  line-height: 1.4;
  font-weight: 600;
}
.dep-human {
  margin: 8px 0 0;
  color: var(--text-2);
  font-size: 13px;
  line-height: 1.6;
}
.dep-note {
  margin: 8px 0 0;
  color: var(--faint);
  font-size: 12px;
  line-height: 1.6;
}
.dep-card-foot {
  display: flex;
  justify-content: flex-end;
  margin-top: auto;
  padding-top: 14px;
}
.dep-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 32px;
  padding: 0 14px;
  border: 1px solid var(--bd);
  border-radius: 8px;
  background: var(--panel);
  color: var(--text-2);
  font: inherit;
  font-size: 13px;
  cursor: pointer;
}
.dep-btn:hover:not(:disabled) {
  border-color: var(--text-2);
  color: var(--text);
}
.dep-btn--primary {
  border-color: var(--acc);
  background: var(--acc);
  color: var(--acc-txt);
}
.dep-btn--primary:hover:not(:disabled) {
  border-color: var(--acc);
  color: var(--acc-txt);
  /* 悬停与 modules / market 的墨色主按钮同一手法（opacity 0.9），不再用 filter 提亮 */
  opacity: 0.9;
}
.dep-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}
.dep-btn:focus-visible {
  outline: 2px solid var(--acc);
  outline-offset: 2px;
}
.dep-check {
  margin-top: 18px;
  padding: 16px;
  border: 1px solid var(--bd);
  border-radius: 12px;
  background: var(--panel);
}
.dep-check h2 {
  margin: 0;
  font-size: 15px;
  line-height: 1.4;
  font-weight: 600;
}
.dep-check-sub {
  margin: 6px 0 0;
  color: var(--faint);
  font-size: 12px;
}
.dep-check-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
  margin-top: 12px;
}
.dep-check-cell {
  padding: 10px 12px;
  border: 1px solid var(--bd-soft);
  border-radius: 8px;
}
.dep-check-label {
  color: var(--mut);
  font-size: 12px;
}
.dep-check-value {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 4px;
}
.dep-check-value b {
  font-size: 20px;
  line-height: 1.2;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}
.dep-check-hint {
  margin: 8px 0 0;
  color: var(--bad);
  font-size: 12px;
  line-height: 1.5;
}
.dep-check-reason {
  margin: 12px 0 0;
  color: var(--mut);
  font-size: 13px;
}
/* 成员（改不了形态）的一句话说明：没有检查面板时它单独占一行 */
.dep-ro-note {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 4px 0 0;
  color: var(--mut);
  font-size: 13px;
}
.dep-check-act {
  margin-top: 12px;
}
@media (max-width: 900px) {
  .dep-main {
    padding: 16px 16px 40px;
  }
  .dep-head {
    flex-direction: column;
    gap: 10px;
  }
  .dep-head > .dep-badge {
    margin-left: 0;
  }
  .dep-grid,
  .dep-check-grid {
    grid-template-columns: minmax(0, 1fr);
  }
  .dep-card {
    min-height: 0;
  }
}
</style>
