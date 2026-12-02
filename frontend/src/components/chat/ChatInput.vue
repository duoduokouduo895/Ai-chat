<template>
  <section data-intro="input" class="composer" :class="{ immersive }" aria-label="消息输入">
    <textarea
      ref="textareaRef"
      v-model="localMessage"
      class="composer-input"
      :placeholder="displayPlaceholder"
      aria-label="排查提问内容"
      rows="1"
      @focus="onFocus"
      @blur="onBlur"
      @keydown.enter.ctrl="handleSend"
      @keydown.enter.exact="handleEnterKey"
    ></textarea>

    <div class="composer-footer">
      <div class="composer-tools">
        <ModelPills
          v-model="localSelectedModel"
          :models="availableModels"
        />
        <KnowledgeSelector
          v-model="knowledgeBaseIds"
          @mode-change="$emit('mode-change', $event)"
          @selection-meta="$emit('selection-meta', $event)"
        />
        <button
          class="agent-toggle"
          :class="{ active: localAgentMode }"
          type="button"
          :aria-pressed="localAgentMode"
          title="启用受控 Agent 模式：允许模型多步检索知识库与历史归档"
          @click="toggleAgentMode"
        >
          <span class="agent-dot" aria-hidden="true"></span>
          <span>Agent</span>
        </button>
      </div>

      <div class="composer-actions">
        <button class="quiet-action" type="button" title="清空当前会话上下文" aria-label="清空上下文" @click="$emit('clear')">
          清空
        </button>
        <button
          v-if="!isLoading"
          class="send-action"
          type="button"
          :disabled="!localMessage.trim()"
          aria-label="发送消息"
          @click="handleSend"
        >
          ↑
        </button>
        <button
          v-else
          class="stop-action"
          type="button"
          aria-label="停止生成"
          @click="$emit('stop')"
        >
          ■
        </button>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import ModelPills from './ModelPills.vue';
import KnowledgeSelector from '../knowledge/KnowledgeSelector.vue';
import { createDecryptPlayback } from '../intro/introModel.mjs';
import { useIntroReveal } from '../intro/introReveal.mjs';

const props = defineProps({
  message: { type: String, default: '' },
  selectedModel: { type: String, default: 'chat-fast' },
  availableModels: { type: Array, default: () => [] },
  isLoading: { type: Boolean, default: false },
  selectedKnowledgeBaseIds: { type: Array, default: () => [] },
  agentMode: { type: Boolean, default: false },
  immersive: { type: Boolean, default: false }
});

const emit = defineEmits([
  'update:message',
  'update:selectedModel',
  'update:selectedKnowledgeBaseIds',
  'update:agentMode',
  'send',
  'clear',
  'mode-change',
  'selection-meta',
  'stop'
]);

const FINAL_PLACEHOLDER = '输入问题…';
const textareaRef = ref(null);
const knowledgeBaseIds = ref(props.selectedKnowledgeBaseIds || []);
const intro = useIntroReveal();
const displayPlaceholder = ref(FINAL_PLACEHOLDER);
const focused = ref(false);
let placeholderPlayback = null;

function stopPlaceholder(showFinal = true) {
  placeholderPlayback?.cancel();
  placeholderPlayback = null;
  if (showFinal) displayPlaceholder.value = FINAL_PLACEHOLDER;
}

function startPlaceholder() {
  stopPlaceholder(false);
  if (props.message.trim() || focused.value) {
    displayPlaceholder.value = FINAL_PLACEHOLDER;
    return;
  }
  placeholderPlayback = createDecryptPlayback({
    text: FINAL_PLACEHOLDER,
    getPaused: () => Boolean(intro.paused?.value),
    onUpdate: (value) => { displayPlaceholder.value = value; },
    onComplete: () => {
      displayPlaceholder.value = FINAL_PLACEHOLDER;
      placeholderPlayback = null;
    }
  });
  placeholderPlayback.start();
}

function onFocus() {
  focused.value = true;
  stopPlaceholder(true);
}

function onBlur() {
  focused.value = false;
}

watch(() => intro.decrypting.value, (active) => {
  if (active) startPlaceholder();
  else stopPlaceholder(true);
}, { immediate: true });

watch(() => props.message, (value) => {
  if (String(value || '').trim()) stopPlaceholder(true);
});

const supportsFieldSizing = typeof CSS !== 'undefined' && Boolean(CSS.supports?.('field-sizing', 'content'));

const adjustHeightFallback = () => {
  if (supportsFieldSizing) return;
  nextTick(() => {
    const el = textareaRef.value;
    if (!el) return;
    el.style.height = 'auto';
    el.style.height = `${Math.min(el.scrollHeight, 180)}px`;
  });
};

let resizeObserver = null;
let lastObservedWidth = 0;

onMounted(() => {
  if (supportsFieldSizing) return;
  const el = textareaRef.value;
  if (!el || typeof ResizeObserver === 'undefined') return;
  lastObservedWidth = Math.round(el.getBoundingClientRect().width);
  resizeObserver = new ResizeObserver((entries) => {
    const entry = entries[0];
    if (!entry) return;
    const newWidth = Math.round(entry.contentRect.width);
    if (lastObservedWidth && newWidth !== lastObservedWidth) {
      adjustHeightFallback();
    }
    lastObservedWidth = newWidth;
  });
  resizeObserver.observe(el);
});

onBeforeUnmount(() => {
  stopPlaceholder(false);
  resizeObserver?.disconnect();
  resizeObserver = null;
});

const localMessage = computed({
  get: () => props.message,
  set: (value) => emit('update:message', value)
});

const localSelectedModel = computed({
  get: () => props.selectedModel,
  set: (value) => emit('update:selectedModel', value)
});

const localAgentMode = computed({
  get: () => props.agentMode,
  set: (value) => emit('update:agentMode', value)
});

const toggleAgentMode = () => {
  localAgentMode.value = !localAgentMode.value;
};

const handleSend = () => {
  if (!localMessage.value.trim() || props.isLoading) return;
  emit('send', localMessage.value.trim(), localSelectedModel.value, knowledgeBaseIds.value, localAgentMode.value);
};

const handleEnterKey = (event) => {
  if (event.shiftKey) return;
  event.preventDefault();
  handleSend();
};

watch(localMessage, adjustHeightFallback, { flush: 'post' });
watch(knowledgeBaseIds, (value) => emit('update:selectedKnowledgeBaseIds', value), { deep: true });
</script>

<style scoped>
.composer {
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  margin: 0 auto;
  max-width: var(--chat-column-width);
  padding: 12px 13px 10px;
  transition: border-color var(--transition-fast);
  width: 100%;
}

.composer:focus-within {
  border-color: var(--border-strong);
}

.composer-input {
  background: transparent;
  border: 0;
  color: var(--text-strong);
  display: block;
  field-sizing: content;
  font: inherit;
  font-size: var(--font-size-base);
  line-height: 1.6;
  max-height: 180px;
  min-height: 50px;
  outline: none;
  padding: 2px 4px 10px;
  resize: none;
  width: 100%;
}

.composer-input::placeholder {
  color: var(--text-muted);
}

.composer-footer,
.composer-tools,
.composer-actions {
  align-items: center;
  display: flex;
}

.composer-footer {
  border-top: 1px solid var(--border-subtle);
  gap: 10px;
  justify-content: space-between;
  padding-top: 8px;
}

.composer-tools {
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}

.composer-actions {
  gap: 6px;
}

.agent-toggle {
  align-items: center;
  background: var(--surface-1);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  cursor: pointer;
  display: inline-flex;
  font-family: var(--font-mono);
  font-size: 11.5px;
  gap: 6px;
  min-height: 30px;
  padding: 0 9px;
  transition: background-color var(--transition-fast), border-color var(--transition-fast), color var(--transition-fast);
}

.agent-toggle:hover {
  background: var(--surface-3);
  border-color: var(--border-default);
  color: var(--text-strong);
}

.agent-toggle.active {
  background: var(--scope-internal-bg);
  border-color: var(--scope-internal-border);
  color: var(--scope-internal-fg);
  font-weight: 600;
}

.agent-dot {
  background: currentColor;
  border-radius: 50%;
  height: 5px;
  opacity: 0.7;
  width: 5px;
}

.quiet-action,
.send-action,
.stop-action {
  align-items: center;
  border-radius: var(--radius-sm);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: var(--font-size-xs);
  justify-content: center;
  min-height: 30px;
  transition: background-color var(--transition-fast), color var(--transition-fast);
}

.quiet-action {
  background: transparent;
  border: 1px solid transparent;
  color: var(--text-muted);
  flex-shrink: 0;
  padding: 0 8px;
  white-space: nowrap;
}

.quiet-action:hover {
  background: var(--surface-3);
  color: var(--text-primary);
}

.send-action,
.stop-action {
  border: 0;
  font-size: 15px;
  font-weight: 700;
  height: 32px;
  width: 32px;
}

.send-action {
  background: var(--accent);
  color: var(--text-on-accent);
}

.send-action:hover:not(:disabled) {
  background: var(--accent-hover);
}

.send-action:disabled {
  background: var(--surface-3);
  color: var(--text-muted);
  cursor: not-allowed;
}

.stop-action {
  background: var(--danger-color);
  color: var(--text-strong);
  font-size: 11px;
}

@media (max-width: 768px) {
  .composer {
    padding: 10px;
  }

  .composer-input {
    font-size: 16px;
    min-height: 44px;
  }

  .composer-footer {
    align-items: flex-end;
  }

  .send-action,
  .stop-action {
    height: 38px;
    width: 38px;
  }
}
</style>
