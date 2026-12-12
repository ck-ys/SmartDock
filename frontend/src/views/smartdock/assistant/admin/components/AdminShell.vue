<template>
  <div class="sadm-shell">
    <aside class="sadm-shell-rail">
      <div class="sadm-shell-brand">
        <span class="sadm-shell-kicker">AI 助手</span>
        <b>管理台</b>
      </div>
      <slot name="nav" />
    </aside>
    <main class="sadm-shell-main">
      <header class="sadm-shell-head">
        <div class="sadm-shell-title">
          <h1>{{ title }}</h1>
          <slot name="badges" />
        </div>
        <p v-if="desc" class="sadm-shell-desc">{{ desc }}</p>
        <div v-if="$slots.actions" class="sadm-shell-actions"><slot name="actions" /></div>
      </header>
      <slot />
    </main>
  </div>
</template>

<script setup lang="ts">
defineProps<{
  title: string;
  desc?: string;
}>();
</script>

<style scoped>
.sadm-shell {
  display: flex;
  align-items: flex-start;
  gap: var(--dcs-space-xl);
  padding-top: var(--dcs-space-sm);
}
.sadm-shell-rail {
  position: sticky;
  top: var(--dcs-space-sm);
  flex: 0 0 216px;
  width: 216px;
  min-width: 0;
}
.sadm-shell-brand {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 4px 10px 14px;
}
.sadm-shell-kicker {
  font-size: var(--dcs-font-xs);
  color: var(--dcs-text-secondary);
  letter-spacing: 0.08em;
}
.sadm-shell-brand b {
  font-size: var(--dcs-font-2xl);
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.sadm-shell-main {
  flex: 1 1 auto;
  min-width: 0;
  max-width: 1120px;
}
.sadm-shell-head {
  padding: 0 0 var(--dcs-space-lg);
}
.sadm-shell-title {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  flex-wrap: wrap;
}
.sadm-shell-title h1 {
  margin: 0;
  font-size: var(--dcs-font-2xl);
  line-height: 1.3;
  font-weight: 600;
  color: var(--dcs-text-primary);
}
.sadm-shell-desc {
  margin: 6px 0 0;
  font-size: var(--dcs-font-base);
  line-height: 1.6;
  color: var(--dcs-text-secondary);
}
.sadm-shell-actions {
  display: flex;
  align-items: center;
  gap: var(--dcs-space-sm);
  margin-top: var(--dcs-space-md);
  flex-wrap: wrap;
}
@media (max-width: 992px) {
  .sadm-shell {
    flex-direction: column;
    align-items: stretch;
    gap: var(--dcs-space-md);
  }
  .sadm-shell-rail {
    position: static;
    width: 100%;
    flex-basis: auto;
  }
  .sadm-shell-main {
    width: 100%;
    max-width: 100%;
  }
  .sadm-shell-brand {
    display: none;
  }
}
</style>
