<template>
  <article class="message" :class="message.sender">
    <div class="avatar" aria-hidden="true">
      <span>{{ message.sender === 'user' ? '[YOU]' : '[AI]' }}</span>
    </div>
    <div class="message-body">
      <details v-if="message.toolSteps?.length" class="tool-trace" :open="message.completed === false">
        <summary>Agent 工具调用 · {{ message.toolSteps.length }} 步</summary>
        <ul>
          <li v-for="step in message.toolSteps" :key="step.stepId" :class="`step-${(step.status || '').toLowerCase()}`">
            <span class="tool-name">{{ step.toolName }}</span>
            <span class="tool-summary">{{ step.summary }}</span>
            <span v-if="step.durationMs > 0" class="tool-duration">{{ step.durationMs }}ms</span>
          </li>
        </ul>
      </details>
      <Transition name="reply-reveal">
        <div v-if="!message.text && message.completed === false" class="message-status" role="status" aria-live="polite">
          <span class="status-dot"></span>
          <Transition name="status-text" mode="out-in">
            <span :key="message.status">{{ message.status || '正在准备回答' }}</span>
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
      />
      <time>{{ message.timestamp }}</time>
    </div>
  </article>
</template>

<script setup>
import { ref } from 'vue';
import MessageContent from './MessageContent.vue';
import ChatSources from './ChatSources.vue';

defineProps({
  message: { type: Object, required: true }
});

const highlightedCitation = ref(null);

function handleSelectCitation(index) {
  highlightedCitation.value = null;
  requestAnimationFrame(() => {
    highlightedCitation.value = index;
  });
}
</script>

<style scoped>
.message {
  display: flex;
  gap: 10px;
  max-width: min(100%, 72ch);
  position: relative;
}

.message:not(.user) {
  width: min(100%, 72ch);
}

.message.user {
  align-self: end;
}

.avatar {
  align-items: center;
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: 4px;
  color: var(--text-secondary);
  display: flex;
  flex: 0 0 34px;
  font-family: var(--font-mono);
  font-size: 9px;
  font-weight: 700;
  height: 34px;
  justify-content: center;
  letter-spacing: 0.02em;
  position: absolute;
  right: calc(100% + 10px);
  top: 0;
  width: 34px;
}

.user .avatar {
  left: calc(100% + 10px);
  right: auto;
}

.message-body {
  background: var(--surface-1);
  border: 1px solid var(--border-subtle);
  border-radius: 4px;
  color: var(--text-primary);
  line-height: 1.65;
  min-width: 0;
  padding: 12px 14px 8px;
}

.message:not(.user) .message-body {
  min-height: 58px;
  width: 100%;
}

.user .message-body {
  background: var(--accent-soft);
  border-color: var(--border-strong);
}

time {
  color: var(--text-muted);
  display: block;
  font-size: var(--font-size-xs);
  margin-top: 6px;
  text-align: right;
}

.tool-trace {
  border-bottom: 1px solid var(--border-subtle);
  color: var(--text-secondary);
  font-size: var(--font-size-xs);
  margin-bottom: 10px;
  padding-bottom: 8px;
}

.tool-trace summary {
  color: var(--text-primary);
  cursor: pointer;
  padding: 2px 0;
}

.tool-trace ul {
  display: grid;
  gap: 6px;
  list-style: none;
  margin: 6px 0 0;
  padding: 0;
}

.tool-trace li {
  align-items: baseline;
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.tool-name {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: 3px;
  color: var(--text-primary);
  font-family: var(--font-mono);
  padding: 1px 6px;
}

.tool-duration {
  color: var(--text-muted);
  font-family: var(--font-mono);
  margin-left: auto;
}

.step-blocked .tool-summary,
.step-failed .tool-summary {
  color: var(--danger-color);
}

.message-status {
  align-items: center;
  color: var(--text-secondary);
  display: inline-flex;
  font-size: var(--font-size-sm);
  gap: 8px;
  min-height: 28px;
}

.status-dot {
  animation: statusPulse 1s ease-in-out infinite;
  background: var(--text-primary);
  border-radius: 999px;
  height: 7px;
  width: 7px;
}

@keyframes statusPulse {
  0%, 100% {
    opacity: 0.45;
    transform: scale(0.9);
  }

  50% {
    opacity: 1;
    transform: scale(1);
  }
}

/* 首个 token 到达时正文淡入；状态提示不设退场过渡，立即让位，避免两者同时占位 */
.reply-reveal-enter-active {
  transition: opacity 220ms cubic-bezier(0.22, 1, 0.36, 1);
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

@media (max-width: 980px) {
  .avatar {
    display: none;
  }
}
</style>
