<template>
  <el-drawer
    :model-value="modelValue"
    :size="drawerSize"
    :with-header="false"
    append-to-body
    @update:model-value="(v: boolean) => emit('update:modelValue', v)"
  >
    <div v-if="module && meta" class="mod-drawer">
      <div class="mod-drawer-head">
        <span class="mod-drawer-ico"><IconSpan :name="meta.icon" :size="15" /></span>
        <b class="mod-drawer-title">{{ meta.label }}</b>
        <span class="mod-badge" :class="badgeClass">{{ badge }}</span>
        <button class="mod-drawer-x" type="button" aria-label="关闭详情" @click="close">
          <IconSpan name="x" :size="14" />
        </button>
      </div>

      <p class="mod-drawer-desc">{{ module.description || meta.summary }}</p>

      <section class="mod-drawer-sec">
        <h3>打开后新增</h3>
        <p>{{ meta.shortLabel }}菜单 {{ meta.pages }} 页 · 助手工具 {{ meta.tools }} · 定时任务 {{ meta.scheduledJobs }}</p>
      </section>

      <section class="mod-drawer-sec">
        <h3>硬依赖</h3>
        <p>{{ dependsText }}</p>
      </section>

      <section class="mod-drawer-sec">
        <h3>被谁依赖</h3>
        <p>{{ dependentsText }}</p>
      </section>

      <section class="mod-drawer-sec">
        <h3>可选集成</h3>
        <p v-if="meta.optionalIntegrations.length === 0">无</p>
        <ul v-else class="mod-drawer-list">
          <li v-for="opt in meta.optionalIntegrations" :key="opt.moduleKey" class="mod-drawer-opt">
            <span>{{ labelOf(opt.moduleKey) }}（{{ opt.effect }}）</span>
            <span class="mod-badge" :class="isOn(opt.moduleKey) ? 'on' : 'warn'" :title="integrationTitle(opt.moduleKey)">
              {{ isOn(opt.moduleKey) ? '可联动' : '降级' }}
            </span>
          </li>
        </ul>
      </section>

      <!-- 部署级熔断：运维开关，跟模块开关分两本账。有关着的项时模块虽显示开启，这几项功能不生效 -->
      <section v-if="module.breakers?.length" class="mod-drawer-sec">
        <h3>部署级熔断</h3>
        <ul class="mod-drawer-list">
          <li v-for="item in module.breakers" :key="item.itemKey" class="mod-drawer-opt">
            <span>{{ item.label }}</span>
            <span class="mod-badge" :class="item.on ? 'on' : 'warn'">{{ item.on ? '运行中' : '已熔断' }}</span>
          </li>
        </ul>
        <p v-if="hasBreakerOff" class="mod-drawer-hint">标「已熔断」的功能现在不生效。这是运维侧的开关，不随模块开关变化。</p>
      </section>

      <section class="mod-drawer-sec">
        <h3>数据</h3>
        <p>{{ meta.retention }}</p>
      </section>

      <p v-if="!canEdit" class="mod-drawer-note">{{ editHint || '成员只读；由 owner 或平台管理员开启。' }} 每次开关写审计，可追溯。</p>

      <div class="mod-drawer-foot">
        <button class="mod-drawer-btn" type="button" @click="close">关闭</button>
        <button v-if="canEdit && !module.enabled" class="mod-drawer-btn primary" type="button" @click="emit('open')">打开模块</button>
        <button v-if="canEdit && module.enabled" class="mod-drawer-btn primary" type="button" @click="emit('close')">关闭模块</button>
        <button v-if="!canEdit" class="mod-drawer-btn" type="button" @click="emit('copy-request')">复制申请话术</button>
      </div>
    </div>
  </el-drawer>
</template>

<script setup lang="ts">
/**
 * 模块详情抽屉（工单 F1 §3.2）：打开后新增 / 硬依赖 / 被谁依赖 / 可选集成（带此刻联不联动）/ 部署级熔断 / 数据。
 * 底部动作只发事件，开关流程（原因框、连带确认）由目录页统一管。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import type { ModuleKey, ModuleVo } from '@/api/smartdock/module';
import { moduleMetaOf } from '@/api/smartdock/module/moduleMeta';
import { breakerOff, statusBadge } from './moduleActions';

const props = defineProps<{
  modelValue: boolean;
  module: ModuleVo | null;
  canEdit: boolean;
  editHint: string;
  /** 当前目录里的五个模块（看可选集成的对方此刻开没开） */
  modules: ModuleVo[];
}>();

const emit = defineEmits<{
  (e: 'update:modelValue', v: boolean): void;
  (e: 'open'): void;
  (e: 'close'): void;
  (e: 'copy-request'): void;
}>();

const meta = computed(() => moduleMetaOf(props.module?.moduleKey));
const badge = computed(() => (props.module ? statusBadge(props.module) : '已关闭'));
const badgeClass = computed(() => {
  if (!props.module) return 'off';
  if (props.module.enabled) return 'on';
  return props.module.moduleKey === 'file_security' ? 'warn' : 'off';
});

const labelOf = (key: ModuleKey): string => moduleMetaOf(key)?.label ?? String(key);

const dependsText = computed(() => {
  const keys = props.module?.dependsOn || [];
  return keys.length ? keys.map(labelOf).join('、') : '无';
});
const dependentsText = computed(() => {
  const keys = props.module?.dependents || [];
  return keys.length ? keys.map((key) => `${labelOf(key)}（硬依赖）`).join('、') : '无';
});

const isOn = (key: ModuleKey): boolean => (props.modules || []).some((m) => m.moduleKey === key && m.enabled);
const integrationTitle = (key: ModuleKey): string =>
  isOn(key) ? `「${labelOf(key)}」开着，这一项联动可用` : `「${labelOf(key)}」关着，这一项联动暂时不可用；打开后自动恢复`;
const hasBreakerOff = computed(() => breakerOff(props.module).length > 0);

const narrow = ref(false);
const drawerSize = computed(() => (narrow.value ? '100%' : '420px'));
const syncNarrow = () => {
  narrow.value = typeof window !== 'undefined' && window.innerWidth <= 768;
};

onMounted(() => {
  syncNarrow();
  window.addEventListener('resize', syncNarrow);
});
onBeforeUnmount(() => {
  window.removeEventListener('resize', syncNarrow);
});

function close() {
  emit('update:modelValue', false);
}
</script>

<style lang="scss" scoped>
.mod-drawer {
  display: flex;
  flex-direction: column;
  min-height: 100%;
  color: var(--el-text-color-primary);
  font-size: 13px;
  line-height: 1.5;
}

.mod-drawer-head {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.mod-drawer-ico {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 28px;
  height: 28px;
  border-radius: 8px;
  background: var(--el-fill-color-light);
  color: var(--el-text-color-regular);
}

.mod-drawer-title {
  min-width: 0;
  font-size: 15px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mod-badge {
  display: inline-flex;
  align-items: center;
  flex: none;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--el-fill-color);
  color: var(--el-text-color-secondary);
  font-size: 12px;
}
.mod-badge.on {
  background: var(--el-color-success-light-9);
  color: var(--el-color-success);
}
.mod-badge.warn {
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
}

.mod-drawer-x {
  margin-left: auto;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 26px;
  height: 26px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--el-text-color-secondary);
  cursor: pointer;
}
.mod-drawer-x:hover {
  background: var(--el-fill-color-light);
}

.mod-drawer-desc {
  margin: 12px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mod-drawer-sec {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--el-border-color-lighter);
}
.mod-drawer-sec h3 {
  margin: 0 0 4px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  font-weight: 500;
}
.mod-drawer-sec p {
  margin: 0;
  font-size: 13px;
}

.mod-drawer-list {
  margin: 0;
  padding-left: 16px;
  font-size: 13px;
}
.mod-drawer-list li {
  margin: 2px 0;
}
.mod-drawer-list li.mod-drawer-opt {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}

.mod-drawer-hint {
  margin: 6px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mod-drawer-note {
  margin: 14px 0 0;
  padding: 10px 12px;
  border: 1px solid var(--el-border-color-lighter);
  border-radius: 8px;
  background: var(--el-fill-color-lighter);
  color: var(--el-text-color-secondary);
  font-size: 12px;
}

.mod-drawer-foot {
  position: sticky;
  bottom: -20px;
  display: flex;
  justify-content: flex-end;
  gap: 8px;
  margin: auto -20px -20px;
  padding: 12px 20px;
  border-top: 1px solid var(--el-border-color-lighter);
  background: var(--el-bg-color);
}

.mod-drawer-btn {
  height: 32px;
  padding: 0 14px;
  border: 1px solid var(--el-border-color);
  border-radius: 8px;
  background: transparent;
  color: var(--el-text-color-primary);
  font-size: 13px;
  cursor: pointer;
}
.mod-drawer-btn:hover {
  background: var(--el-fill-color-light);
}
.mod-drawer-btn.primary {
  border-color: var(--el-text-color-primary);
  background: var(--el-text-color-primary);
  color: var(--el-bg-color);
}
.mod-drawer-btn.primary:hover {
  opacity: 0.9;
}
</style>
