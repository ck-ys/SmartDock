<template>
  <CardShell v-if="card && card.items.length">
    <div class="sic">
      <div class="sic-head">
        <span class="sic-ic" aria-hidden="true"><IconSpan name="package" :size="15" /></span>
        <b class="card-title sic-title">技能库建议（需你确认）</b>
      </div>
      <p class="sic-warn">安装 ≠ 授权执行：安装后工具权限仍受现有审批与租户开关限制。</p>
      <p class="sic-tenant">租户：{{ tenantText }}</p>

      <ul class="sic-list">
        <li v-for="(item, idx) in card.items" :key="item.skillId + ':' + idx" class="sic-item" :data-mode="item.installMode">
          <div class="sic-item-head">
            <b class="sic-name">{{ item.name || item.skillId }}</b>
            <span class="sic-mode">{{ displayModeLabel(item.installMode) }}</span>
          </div>
          <p class="sic-desc">{{ item.description || '暂无摘要' }}</p>
          <dl class="sic-meta">
            <div><dt>来源</dt><dd>{{ item.source || '—' }}</dd></div>
            <div><dt>版本</dt><dd>{{ item.version || '—' }}</dd></div>
            <div>
              <dt>SHA-256</dt>
              <dd class="sic-sha" :title="item.sha256 || '服务端未提供'">{{ shortSha256(item.sha256) }}</dd>
            </div>
            <div><dt>脚本</dt><dd>{{ item.hasScripts ? '含脚本' : '不含脚本' }}</dd></div>
            <div><dt>连接</dt><dd>{{ item.requiresMcp ? '需要连接（MCP）' : '不需要连接' }}</dd></div>
            <div><dt>审批</dt><dd>{{ item.needsApproval ? '需审批' : '可自助' }}</dd></div>
            <div><dt>租户</dt><dd>{{ tenantOf(item) }}</dd></div>
            <div><dt>安装方式</dt><dd>{{ displayModeLabel(item.installMode) }}</dd></div>
          </dl>
          <div class="sic-foot">
            <button
              v-if="actionOf(item).actionId"
              type="button"
              class="sic-act"
              :class="{ 'is-loading': stateOf(idx).phase === 'submitting' }"
              :data-action="actionOf(item).actionId"
              :disabled="!canClick(item, idx)"
              :aria-busy="stateOf(idx).phase === 'submitting'"
              @click="onAction(item, idx, actionOf(item).actionId)"
            >
              <i v-if="stateOf(idx).phase === 'submitting'" class="sic-spin" aria-hidden="true" />
              {{ installButtonText(item.installMode, stateOf(idx).phase) }}
            </button>
            <span v-else class="sic-blocked-note">{{ actionOf(item).notice }}</span>
          </div>
          <div
            v-if="stateOf(idx).message && stateOf(idx).phase !== 'idle' && stateOf(idx).phase !== 'submitting'"
            class="sic-result"
            :data-phase="stateOf(idx).phase"
            role="status"
          >
            {{ stateOf(idx).message }}
          </div>
        </li>
      </ul>
    </div>
  </CardShell>
</template>

<script setup lang="ts">
/**
 * 聊天安装确认卡（三张板并行 Q9 ★ 案 1 / 契约 §1.5，2026-12-17）。
 *
 * 展示 search_skill_library 返回的结构化建议（只读查询，模型无安装权限）；
 * 用户点确认后前端以当前用户身份调用现有 Q16 安装接口：
 * - self_install：「安装并启用」→ 服务端按自助策略安装；
 * - approval_required：「生成申请」→ 服务端转 pending_approval 等平台管理员审批；
 * - reject_direct：无直装按钮（MCP / 连接器只生成申请，不在聊天框直装）。
 *
 * 安全：每次点击生成请求令牌（stepId + skillId + 序号），只有令牌仍匹配当前等待项且组件未卸载、
 * 未切换会话时才落 UI 状态；未知动作 / 重复点击 / 迟到应答一律忽略且不发写请求。
 * 结果只认服务端 status：installed / pending_approval / 其它按失败可重试，绝不前端伪造已安装。
 */
import { computed, onBeforeUnmount, reactive, watch } from 'vue';
import CardShell from './CardShell.vue';
import IconSpan from './IconSpan.vue';
import { installAssistantSkillLibrary } from '@/api/smartdock/assistant/skillLibrary';
import {
  acceptsInstallAction,
  canSubmitInstall,
  displayModeLabel,
  installActionFor,
  installButtonText,
  installErrorMessage,
  interpretInstallResponse,
  isCurrentInstallWaiter,
  makeInstallToken,
  shortSha256,
  type InstallOutcome,
  type SkillInstallCardData,
  type SkillInstallItem,
  type SkillInstallItemState
} from './skillInstallCard';

const props = withDefaults(
  defineProps<{
    card?: SkillInstallCardData | null;
    stepId?: string;
    threadId?: string;
  }>(),
  { card: null, stepId: '', threadId: '' }
);

const EMPTY_STATE: SkillInstallItemState = { phase: 'idle', token: null, message: '' };
const states = reactive<Record<string, SkillInstallItemState>>({});
let alive = true;
/** 会话 / 工具步骤切换时递增：旧请求即使回来也认不出当前等待项 */
let epoch = 0;
let seq = 0;

onBeforeUnmount(() => {
  alive = false;
});

watch(
  () => [props.stepId, props.threadId] as const,
  () => {
    epoch += 1;
    seq += 1;
    for (const k of Object.keys(states)) {
      delete states[k];
    }
  }
);

const tenantText = computed(() => {
  const c = props.card;
  if (!c) {
    return '未知';
  }
  const first = c.items[0];
  return c.tenantName || c.tenantId || first?.tenantName || first?.tenantId || '未知';
});

function tenantOf(item: SkillInstallItem): string {
  return item.tenantName || item.tenantId || props.card?.tenantName || props.card?.tenantId || '未知';
}

function stateOf(idx: number): SkillInstallItemState {
  return states[String(idx)] ?? EMPTY_STATE;
}

function setState(idx: number, next: SkillInstallItemState): void {
  states[String(idx)] = next;
}

function actionOf(item: SkillInstallItem) {
  return installActionFor(item.installMode);
}

function canClick(item: SkillInstallItem, idx: number): boolean {
  const action = actionOf(item);
  return canSubmitInstall(stateOf(idx).phase) && acceptsInstallAction(action.actionId, item.installMode);
}

function applyOutcome(idx: number, token: string, outcome: InstallOutcome): void {
  const current = states[String(idx)];
  if (!current || current.phase !== 'submitting' || current.token !== token) {
    return;
  }
  setState(idx, {
    phase: outcome.kind,
    token: null,
    message: outcome.message,
    requestId: outcome.requestId
  });
}

async function onAction(item: SkillInstallItem, idx: number, actionId: string | null): Promise<void> {
  if (!actionId || !acceptsInstallAction(actionId, item.installMode)) {
    return;
  }
  if (!canSubmitInstall(stateOf(idx).phase)) {
    return;
  }
  const boundThread = props.threadId ?? '';
  const myEpoch = epoch;
  seq += 1;
  const token = makeInstallToken(props.stepId ?? '', item.skillId, seq);
  setState(idx, { phase: 'submitting', token, message: '' });

  const stillCurrent = (): boolean =>
    isCurrentInstallWaiter(
      states[String(idx)],
      token,
      alive,
      epoch === myEpoch && (props.threadId ?? '') === boundThread
    );

  try {
    const res = await installAssistantSkillLibrary({ skillId: item.skillId, sourceId: item.source });
    if (!stillCurrent()) {
      return;
    }
    applyOutcome(idx, token, interpretInstallResponse(res));
  } catch (e) {
    if (!stillCurrent()) {
      return;
    }
    applyOutcome(idx, token, { kind: 'error', message: installErrorMessage(e) });
  }
}
</script>

<style lang="scss" scoped>
.sic {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
  max-width: 100%;
  padding: 10px 12px;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-regular);
  overflow-wrap: anywhere;
  word-break: break-word;
}
.sic-head {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.sic-ic {
  display: inline-flex;
  flex: none;
  color: var(--dcs-color-primary);
}
.sic-title {
  min-width: 0;
  overflow-wrap: anywhere;
}
.sic-warn {
  margin: 0;
  padding: 6px 8px;
  border: 1px solid var(--el-color-warning-light-7);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
  color: var(--dcs-color-warning);
  font-size: var(--dcs-font-sm);
}
.sic-tenant {
  margin: 0;
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
}
.sic-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}
.sic-item {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid var(--dcs-border-color-lighter);
  border-radius: var(--dcs-radius-md);
  background: var(--dcs-bg-fill-lighter);
}
.sic-item-head {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}
.sic-name {
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  color: var(--dcs-text-primary);
  overflow-wrap: anywhere;
}
.sic-mode {
  padding: 1px 6px;
  border: 1px solid var(--dcs-border-color-light);
  border-radius: 999px;
  background: var(--el-bg-color);
  color: var(--dcs-text-secondary);
  font-size: var(--dcs-font-xs);
  white-space: normal;
}
.sic-desc {
  margin: 0;
  font-size: var(--dcs-font-base);
  color: var(--dcs-text-regular);
}
.sic-meta {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(140px, 1fr));
  gap: 2px 10px;
  margin: 0;
  font-size: var(--dcs-font-xs);

  > div {
    display: flex;
    gap: 4px;
    min-width: 0;
  }
  dt {
    flex: none;
    color: var(--dcs-text-secondary);
  }
  dd {
    min-width: 0;
    margin: 0;
    color: var(--dcs-text-regular);
    overflow-wrap: anywhere;
    word-break: break-word;
  }
}
.sic-sha {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  word-break: break-all;
}
.sic-foot {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
  margin-top: 2px;
}
.sic-act {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 4px 10px;
  border: 1px solid var(--el-color-primary-light-5);
  border-radius: var(--dcs-radius-sm);
  background: var(--el-color-primary-light-9);
  color: var(--dcs-color-primary);
  font-size: var(--dcs-font-base);
  line-height: 1.5;
  cursor: pointer;

  &:hover:not(:disabled) {
    border-color: var(--dcs-color-primary);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary-light-5);
    outline-offset: 1px;
  }
  &:disabled {
    cursor: default;
    opacity: 0.65;
  }
}
.sic-spin {
  display: inline-block;
  flex: none;
  width: 10px;
  height: 10px;
  border: 2px solid currentColor;
  border-top-color: transparent;
  border-radius: 999px;
  animation: sic-spin 0.8s linear infinite;
}
@keyframes sic-spin {
  to {
    transform: rotate(360deg);
  }
}
.sic-blocked-note {
  font-size: var(--dcs-font-sm);
  color: var(--dcs-color-warning);
}
.sic-result {
  padding: 4px 8px;
  border-radius: var(--dcs-radius-sm);
  background: var(--el-bg-color);
  border: 1px solid var(--dcs-border-color-lighter);
  font-size: var(--dcs-font-sm);
  color: var(--dcs-text-regular);

  &[data-phase='installed'] {
    border-color: var(--el-color-success-light-5);
    background: var(--dcs-color-success-light-9);
    color: var(--dcs-color-success);
  }
  &[data-phase='pending_approval'] {
    border-color: var(--el-color-warning-light-5);
    background: var(--el-color-warning-light-9);
    color: var(--dcs-color-warning);
  }
  &[data-phase='error'] {
    border-color: var(--el-color-danger-light-5);
    background: var(--dcs-color-danger-light-9);
    color: var(--dcs-color-danger);
  }
}
</style>
