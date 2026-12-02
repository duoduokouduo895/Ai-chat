<template>
  <section class="chat-sources" aria-label="本轮参考来源">
    <p v-if="retrieval.status === 'DEGRADED'" class="retrieval-note is-degraded" role="status">
      部分检索通道暂不可用
    </p>

    <div v-if="retrieval.sources?.length" class="source-chip-row">
      <button
        v-for="(source, index) in retrieval.sources"
        :key="`${source.documentId}:${source.chunkId}:${index}`"
        type="button"
        class="source-chip"
        :class="{
          highlighted: highlightedIndex === index + 1,
          retired: source.status === 'VERSION_RETIRED',
          unavailable: !source.available && source.status !== 'VERSION_RETIRED'
        }"
        :disabled="!source.available && source.status !== 'VERSION_RETIRED'"
        @click="$emit('inspect-source', { sources: retrieval.sources, index: index + 1 })"
      >
        <span class="chip-idx mono-num">[{{ String(index + 1).padStart(2, '0') }}]</span>
        <span class="chip-name">
          {{ source.available || source.status === 'VERSION_RETIRED' ? (source.documentTitle || '未命名文档') : '来源不可用' }}
        </span>
      </button>
    </div>
  </section>
</template>

<script setup>
defineProps({
  retrieval: { type: Object, required: true },
  highlightedIndex: { type: Number, default: null }
});

defineEmits(['inspect-source']);
</script>

<style scoped>
.chat-sources {
  margin-top: 10px;
}

.retrieval-note {
  background: var(--scope-internal-bg);
  border: 1px solid var(--scope-internal-border);
  border-radius: var(--radius-xs);
  color: var(--scope-internal-fg);
  font-size: 12px;
  margin: 0 0 8px;
  padding: 5px 9px;
}

.source-chip-row {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.source-chip {
  align-items: center;
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  color: var(--text-primary);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: 12px;
  gap: 5px;
  height: 26px;
  max-width: 240px;
  padding: 0 8px;
  transition: background-color var(--transition-fast), border-color var(--transition-fast);
}

.source-chip:hover:not(:disabled),
.source-chip.highlighted {
  background: var(--surface-3);
  border-color: var(--focus-ring);
}

.source-chip.retired {
  border-color: var(--scope-internal-border);
  color: var(--scope-internal-fg);
}

.source-chip.unavailable {
  color: var(--text-muted);
  cursor: not-allowed;
  opacity: 0.6;
}

.chip-idx {
  color: var(--link-color);
  flex-shrink: 0;
  font-size: 11px;
}

.chip-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
