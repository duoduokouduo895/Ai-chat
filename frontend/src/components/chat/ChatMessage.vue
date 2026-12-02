<template>
  <article class="message" :class="message.sender">
    <header class="message-meta">
      <span class="role-badge mono-num" :class="message.sender">
        {{ message.sender === 'user' ? 'YOU' : 'TeamKB' }}
      </span>
      <time class="mono-num">{{ message.timestamp }}</time>
    </header>

    <div class="message-body">
      <details v-if="message.toolSteps?.length" class="tool-trace" :open="message.completed === false">
        <summary>
          <span class="trace-kicker mono-num">AGENT</span>
          <span>工具调用 · {{ message.toolSteps.length }}</span>
        </summary>
        <ul>
          <li v-for="step in message.toolSteps" :key="step.stepId" :class="`step-${(step.status || '').toLowerCase()}`">
            <span class="tool-name mono-num">{{ step.toolName }}</span>
            <span class="tool-summary">{{ step.summary }}</span>
            <span v-if="step.durationMs > 0" class="tool-duration mono-num">{{ step.durationMs }}ms</span>
          </li>
        </ul>
      </details>

      <Transition name="reply-reveal">
        <div v-if="!message.text && message.completed === false" class="message-status" role="status" aria-live="polite">
          <span class="status-dot"></span>
          <Transition name="status-text" mode="out-in">
            <span :key="message.status">{{ message.status || '思考中…' }}</span>
          </Transition>
        </div>
        <MessageContent
          v-else
          :text="message.text"
          :plain="message.sender === 'user'"
          :completed="message.completed !== false"
          :max-citations="message.retrieval?.sources?.length || 0"
          @select-citation="handleSelectCitation"
        />
      </Transition>

      <ChatSources
        v-if="message.retrieval"
        :retrieval="message.retrieval"
        :highlighted-index="highlightedCitation"
        @inspect-source="$emit('inspect-source', $event)"
      />

      <div v-if="canConvertToTicket && isEmptyRetrieval" class="handoff-banner">
        <span class="handoff-label">未命中知识库</span>
        <button
          type="button"
          class="btn-base btn-primary btn-sm"
          @click="$emit('create-ticket', message)"
        >
          转工单
        </button>
      </div>

      <div v-else-if="canConvertToTicket" class="message-actions">
        <button
          type="button"
          class="quiet-ticket-btn"
          @click="$emit('create-ticket', message)"
        >
          <app-icon icon="ticket" aria-hidden="true" />
          <span>转工单</span>
        </button>
      </div>
    </div>
  </article>
</template>

<script setup>
import { computed, ref } from 'vue';
import MessageContent from './MessageContent.vue';
import ChatSources from './ChatSources.vue';

const props = defineProps({
  message: { type: Object, required: true },
  allowTicketCreation: { type: Boolean, default: false }
});

const emit = defineEmits(['create-ticket', 'inspect-source']);

const highlightedCitation = ref(null);

const canConvertToTicket = computed(() => (
  props.allowTicketCreation
  && props.message.sender === 'ai'
  && props.message.completed !== false
  && !props.message.isError
  && Boolean(props.message.chatTurnId)
));

const isEmptyRetrieval = computed(() => props.message.retrieval?.status === 'EMPTY');

function handleSelectCitation(index) {
  highlightedCitation.value = index;
  if (props.message.retrieval?.sources?.length) {
    emit('inspect-source', {
      sources: props.message.retrieval.sources,
      index
    });
  }
}
</script>

<style scoped>
.message {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-width: min(100%, 70ch);
  width: 100%;
}

.message.user {
  align-items: flex-end;
  margin-left: auto;
}

.message-meta {
  align-items: center;
  display: flex;
  gap: 8px;
}

.message.user .message-meta {
  flex-direction: row-reverse;
}

.role-badge {
  color: var(--text-secondary);
  font-size: 11px;
  font-weight: 600;
}

.role-badge.ai {
  color: var(--text-strong);
}

time {
  color: var(--text-muted);
  font-size: 11px;
}

.message-body {
  color: var(--text-primary);
  line-height: 1.65;
  min-width: 0;
  width: 100%;
}

.message.ai .message-body {
  border-bottom: 1px solid var(--border-subtle);
  padding-bottom: 14px;
}

.message.user .message-body {
  background: var(--surface-3);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  max-width: min(100%, 58ch);
  padding: 9px 13px;
  width: auto;
}

.tool-trace {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  font-size: var(--font-size-xs);
  margin-bottom: 10px;
  padding: 6px 10px;
}

.tool-trace summary {
  align-items: center;
  color: var(--text-primary);
  cursor: pointer;
  display: inline-flex;
  gap: 8px;
  list-style: none;
}

.trace-kicker {
  background: var(--surface-3);
  border-radius: 3px;
  color: var(--link-color);
  font-size: 10px;
  font-weight: 600;
  padding: 1px 5px;
}

.tool-trace ul {
  border-top: 1px solid var(--border-subtle);
  display: grid;
  gap: 5px;
  list-style: none;
  margin: 7px 0 0;
  padding: 7px 0 0;
}

.tool-trace li {
  align-items: baseline;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.tool-name {
  background: var(--canvas);
  border: 1px solid var(--border-subtle);
  border-radius: 3px;
  color: var(--text-strong);
  font-size: 11px;
  padding: 1px 5px;
}

.tool-duration {
  color: var(--text-muted);
  font-size: 11px;
  margin-left: auto;
}

.step-blocked .tool-summary,
.step-failed .tool-summary {
  color: var(--danger-text);
}

.message-status {
  align-items: center;
  color: var(--text-secondary);
  display: inline-flex;
  font-size: var(--font-size-sm);
  gap: 8px;
  min-height: 26px;
}

.status-dot {
  animation: statusPulse 1s ease-in-out infinite;
  background: var(--text-primary);
  border-radius: 999px;
  height: 6px;
  width: 6px;
}

@keyframes statusPulse {
  0%, 100% { opacity: 0.35; }
  50% { opacity: 1; }
}

.handoff-banner {
  align-items: center;
  background: var(--scope-internal-bg);
  border: 1px solid var(--scope-internal-border);
  border-radius: var(--radius-sm);
  display: flex;
  gap: 12px;
  justify-content: space-between;
  margin-top: 12px;
  padding: 7px 10px;
}

.handoff-label {
  color: var(--scope-internal-fg);
  font-size: 12.5px;
  font-weight: 500;
}

.message-actions {
  display: flex;
  margin-top: 8px;
}

.quiet-ticket-btn {
  align-items: center;
  background: transparent;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: 12px;
  gap: 5px;
  height: 26px;
  padding: 0 8px;
  transition: background-color var(--transition-fast), color var(--transition-fast), border-color var(--transition-fast);
}

.quiet-ticket-btn:hover {
  background: var(--surface-3);
  border-color: var(--border-default);
  color: var(--text-strong);
}

.reply-reveal-enter-active {
  transition: opacity 180ms cubic-bezier(0.25, 1, 0.5, 1);
}

.reply-reveal-enter-from {
  opacity: 0;
}

.status-text-enter-active,
.status-text-leave-active {
  transition: opacity 120ms linear;
}

.status-text-enter-from,
.status-text-leave-to {
  opacity: 0;
}
</style>
