<template>
  <article class="et-card" :class="{ 'is-unavailable': !available }" :data-team-id="team.id">
    <header class="et-card-hd">
      <span class="et-team-ic" aria-hidden="true">
        <IconSpan name="user" :size="18" />
      </span>
      <div class="et-card-title">
        <div class="et-title-row">
          <h3 class="et-name" :title="team.name">{{ team.name }}</h3>
          <span class="et-count">{{ memberCount }} 位成员</span>
        </div>
        <p v-if="team.description" class="et-desc" :title="team.description">{{ team.description }}</p>
      </div>
    </header>

    <dl class="et-facts">
      <div class="et-fact">
        <dt>主理人</dt>
        <dd>
          <span class="et-person">
            <ExpertAvatar :name="lead.name" :color="lead.color" :icon="lead.icon" :size="20" />
            <span class="et-person-name" :title="lead.name">{{ lead.name }}</span>
          </span>
        </dd>
      </div>
      <div class="et-fact">
        <dt>成员</dt>
        <dd>
          <span v-for="m in shownMembers" :key="m.expertId" class="et-person">
            <ExpertAvatar :name="m.name" :color="m.color" :icon="m.icon" :size="20" />
            <span class="et-person-name" :title="m.name">{{ m.name }}</span>
          </span>
          <span v-if="moreCount > 0" class="et-more" :title="`另有 ${moreCount} 位成员`">+{{ moreCount }}</span>
          <span v-if="shownMembers.length === 0" class="et-none">—</span>
        </dd>
      </div>
    </dl>

    <ul v-if="!available" class="et-warns" aria-label="暂不可用原因">
      <li v-for="(w, i) in reasonLines" :key="i" class="et-warn-row">
        <IconSpan name="warn" :size="13" />
        <span>{{ w }}</span>
      </li>
    </ul>

    <!-- 普通成员只读：点「查看成员」展开成员名单（无任何编辑 / 删除入口） -->
    <div v-if="!canEdit && expanded" class="et-ro" aria-label="专家团成员">
      <div v-for="p in people" :key="p.key" class="et-ro-row">
        <ExpertAvatar :name="p.name" :color="p.color" :icon="p.icon" :size="22" />
        <span class="et-person-name" :title="p.name">{{ p.name }}</span>
        <span class="et-role">{{ p.role }}</span>
      </div>
    </div>

    <footer class="et-foot">
      <span class="et-status" :class="{ off: !available }">
        <i class="et-dot" aria-hidden="true" />{{ available ? '可用' : '暂不可用' }}
      </span>
      <div class="et-ops">
        <template v-if="canEdit">
          <button
            type="button"
            class="et-op et-op-edit"
            :aria-label="`编辑专家团 ${team.name}`"
            :disabled="deleting"
            @click="emit('edit', team)"
          >
            <IconSpan name="pencil" :size="13" /> 编辑
          </button>
          <button
            type="button"
            class="et-op et-op-delete"
            :aria-label="`删除专家团 ${team.name}`"
            :disabled="deleting"
            @click="emit('delete', team)"
          >
            <IconSpan name="trash" :size="13" /> {{ deleting ? '删除中…' : '删除' }}
          </button>
        </template>
        <button
          v-else
          type="button"
          class="et-op et-op-view"
          :aria-expanded="expanded ? 'true' : 'false'"
          @click="expanded = !expanded"
        >
          {{ expanded ? '收起成员' : '查看成员' }}
        </button>
      </div>
    </footer>
  </article>
</template>

<script setup lang="ts">
/**
 * 专家团卡片（2026-12-24 第三期 Q1-1 / Q4-1 / Q8-1）：
 * 团名 + 成员数 + 主理人（头像/图标 + 名字）+ 成员名单（最多 4 位，溢出 +N）+ 可用 / 暂不可用 + 原因。
 * 管理员：卡片底部「编辑 / 删除」；普通成员：无管理按钮，只可点「查看成员」展开只读成员名单。
 * 不可用原因：管理员逐条显示后端 warnings；普通成员统一「暂不可用，请联系管理员」。
 */
import { computed, ref } from 'vue';
import IconSpan from '@/components/Assistant/IconSpan.vue';
import ExpertAvatar from '@/components/Assistant/ExpertAvatar.vue';
import type { ExpertTeamMemberVo, ExpertTeamVo } from '@/api/smartdock/assistant/expertTeam';
import { teamUnavailableReasons } from './teamHelpers';

const props = defineProps<{
  team: ExpertTeamVo;
  /** 管理员视角（可建/改/删）：false = 普通成员只读（仅「查看成员」） */
  canEdit?: boolean;
  /** 删除请求进行中：防连点 */
  deleting?: boolean;
}>();

const emit = defineEmits<{
  edit: [team: ExpertTeamVo];
  delete: [team: ExpertTeamVo];
}>();

const expanded = ref(false);
const available = computed(() => props.team.available === true);
const lead = computed<ExpertTeamMemberVo>(() => props.team.lead);
const members = computed<ExpertTeamMemberVo[]>(() => (Array.isArray(props.team.members) ? props.team.members : []));
const shownMembers = computed(() => members.value.slice(0, 4));
const moreCount = computed(() => Math.max(0, members.value.length - shownMembers.value.length));
const memberCount = computed(() =>
  typeof props.team.memberCount === 'number' && Number.isFinite(props.team.memberCount)
    ? props.team.memberCount
    : members.value.length
);
const reasonLines = computed(() => teamUnavailableReasons(props.team, props.canEdit === true));

/** 普通成员只读名单：主理人 + 成员，带角色文字 */
const people = computed<
  Array<{ key: string; name: string; color?: string | null; icon?: string | null; role: string }>
>(() => [
  {
    key: `lead-${String(lead.value?.expertId ?? '')}`,
    name: lead.value?.name ?? '',
    color: lead.value?.color ?? null,
    icon: lead.value?.icon ?? null,
    role: '主理人'
  },
  ...members.value.map((m) => ({
    key: `member-${String(m.expertId)}`,
    name: m.name,
    color: m.color ?? null,
    icon: m.icon ?? null,
    role: '成员'
  }))
]);
</script>

<style lang="scss" scoped>
/* 配色只用工作台令牌（--app-* / --el-color-* / --dcs-*），不写字面色值；字号走六档令牌。 */
.et-card {
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  padding: 14px;
  border: 1px solid var(--app-border);
  border-radius: var(--dcs-radius-lg);
  background: var(--app-surface);
  color: var(--app-text);

  &.is-unavailable {
    border-color: var(--el-color-warning-light-5);
  }
}

.et-card-hd {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
}
.et-team-ic {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 36px;
  height: 36px;
  border-radius: var(--dcs-radius-md);
  background: var(--app-text);
  color: var(--app-surface);
}
.et-card-title {
  flex: 1;
  min-width: 0;
  display: flex;
  flex-direction: column;
  gap: 4px;
}
.et-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  min-width: 0;
}
.et-name {
  margin: 0;
  min-width: 0;
  color: var(--app-text);
  font-size: var(--dcs-font-lg);
  font-weight: 600;
  line-height: 20px;
  overflow-wrap: anywhere;
}
.et-count {
  flex: none;
  display: inline-flex;
  align-items: center;
  height: 22px;
  margin-left: auto;
  padding: 0 8px;
  border-radius: 999px;
  background: var(--app-raised);
  color: var(--app-muted);
  font-size: var(--dcs-font-xs);
  line-height: 22px;
  white-space: nowrap;
}
.et-desc {
  margin: 0;
  color: var(--app-muted);
  font-size: var(--dcs-font-base);
  line-height: 18px;
  overflow-wrap: anywhere;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.et-facts {
  margin: 0;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}
.et-fact {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  min-width: 0;
}
.et-fact dt {
  flex: none;
  width: 42px;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
  line-height: 22px;
}
.et-fact dd {
  flex: 1;
  min-width: 0;
  margin: 0;
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 10px;
}
.et-person {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
  max-width: 100%;
}
.et-person-name {
  min-width: 0;
  max-width: 12em;
  color: var(--app-text);
  font-size: var(--dcs-font-base);
  line-height: 20px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.et-more,
.et-none {
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
}

.et-warns {
  list-style: none;
  margin: 0;
  padding: 8px 10px;
  display: flex;
  flex-direction: column;
  gap: 4px;
  border: 1px solid var(--el-color-warning-light-5);
  border-radius: var(--dcs-radius-md);
  background: var(--el-color-warning-light-9);
  color: var(--el-color-warning);
  font-size: var(--dcs-font-xs);
  line-height: 17px;
}
.et-warn-row {
  display: flex;
  align-items: flex-start;
  gap: 6px;
  min-width: 0;
  overflow-wrap: anywhere;

  :deep(.iswap) {
    margin-top: 2px;
  }
}

.et-ro {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 8px 10px;
  border: 1px solid var(--app-rule);
  border-radius: var(--dcs-radius-md);
  background: var(--app-ground);
}
.et-ro-row {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}
.et-role {
  flex: none;
  margin-left: auto;
  color: var(--app-faint);
  font-size: var(--dcs-font-xs);
}

.et-foot {
  margin-top: auto;
  padding-top: 8px;
  border-top: 1px solid var(--app-rule);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px 8px;
  flex-wrap: wrap;
  min-width: 0;
}
.et-status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: var(--el-color-success);
  font-size: var(--dcs-font-xs);
  line-height: 16px;
  white-space: nowrap;

  &.off {
    color: var(--el-color-warning);
  }
}
.et-dot {
  flex: none;
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: currentColor;
}
.et-ops {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-left: auto;
}
.et-op {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 32px;
  padding: 0 8px;
  border: 0;
  border-radius: var(--dcs-radius-sm);
  background: transparent;
  color: var(--app-muted);
  font-family: inherit;
  font-size: var(--dcs-font-base);
  white-space: nowrap;
  cursor: pointer;

  &:hover {
    background: var(--app-raised);
    color: var(--app-text);
  }
  &:focus-visible {
    outline: 2px solid var(--el-color-primary);
    outline-offset: 2px;
  }
  &:disabled {
    opacity: 0.55;
    cursor: not-allowed;
  }
}
.et-op-delete:hover {
  color: var(--el-color-danger);
}

@media (max-width: 640px) {
  .et-op {
    min-height: 44px;
    padding: 0 10px;
  }
  .et-person-name {
    max-width: 8em;
  }
}
</style>
