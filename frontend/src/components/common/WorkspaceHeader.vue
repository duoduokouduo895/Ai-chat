<template>
  <header class="workspace-header">
    <h1 data-intro="title" :data-intro-text="title"><DecryptText :text="title" /></h1>
    <div class="workspace-actions">
      <slot />
    </div>
  </header>
</template>

<script setup>
import DecryptText from '../intro/DecryptText.vue';

defineProps({
  kicker: { type: String, default: '' },
  title: { type: String, required: true },
  description: { type: String, default: '' }
});
</script>

<style scoped>
.workspace-header {
  align-items: center;
  background: var(--canvas);
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 12px;
  height: var(--header-height);
  justify-content: space-between;
  padding: 0 18px;
}

h1 {
  color: var(--text-strong);
  font-size: 14px;
  font-weight: 600;
  margin: 0;
}

.workspace-actions {
  align-items: center;
  display: flex;
  gap: 8px;
}

@media (max-width: 768px) {
  .workspace-header {
    padding: 0 12px;
  }
}
</style>
