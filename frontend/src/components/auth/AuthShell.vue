<template>
  <main class="auth-shell">
    <section class="auth-panel" :aria-labelledby="titleId">
      <header class="auth-brand">
        <span class="brand-mark" aria-hidden="true">TK</span>
        <div>
          <p class="brand-kicker mono-num">TeamKB</p>
          <h1 :id="titleId">{{ title }}</h1>
        </div>
      </header>

      <p v-if="description" class="auth-description">{{ description }}</p>
      <slot />
    </section>
  </main>
</template>

<script setup>
defineProps({
  titleId: { type: String, required: true },
  title: { type: String, required: true },
  description: { type: String, default: '' }
});
</script>

<style scoped>
.auth-shell {
  background: var(--canvas);
  color: var(--text-primary);
  display: grid;
  font-family: var(--font-family);
  min-height: 100dvh;
  padding: 24px 16px;
  place-items: center;
}

.auth-panel {
  align-self: center;
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  padding: 28px 24px;
  width: min(100%, 380px);
}

.auth-brand {
  align-items: center;
  display: flex;
  gap: 11px;
  margin-bottom: 22px;
}

.brand-mark {
  align-items: center;
  background: var(--accent);
  border-radius: var(--radius-sm);
  color: var(--text-on-accent);
  display: inline-flex;
  flex: 0 0 34px;
  font-family: var(--font-mono);
  font-size: 12px;
  font-weight: 700;
  height: 34px;
  justify-content: center;
  letter-spacing: 0.04em;
}

.auth-brand p,
.auth-brand h1 {
  margin: 0;
}

.brand-kicker {
  color: var(--text-muted);
  font-size: 11px;
  font-weight: 600;
}

.auth-brand h1 {
  color: var(--text-strong);
  font-size: 19px;
  font-weight: 600;
  letter-spacing: -0.02em;
  margin-top: 2px;
}

.auth-description {
  color: var(--text-secondary);
  font-size: var(--font-size-sm);
  line-height: 1.6;
  margin: 0 0 18px;
}
</style>
