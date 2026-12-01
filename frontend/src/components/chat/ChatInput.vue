<template>
  <section data-intro="input" class="composer" :class="{ immersive }" aria-label="消息输入">
    <textarea
      ref="textareaRef"
      v-model="localMessage"
      class="composer-input"
      :placeholder="displayPlaceholder"
      aria-label="聊天消息"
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
        />
        <button
          class="agent-toggle"
          :class="{ active: localAgentMode }"
          type="button"
          :aria-pressed="localAgentMode"
          title="启用受控 Agent 模式：允许模型自主多步检索知识库与历史归档"
          @click="toggleAgentMode"
        >
          Agent
        </button>
      </div>

      <div class="composer-actions">
        <button class="quiet-action" type="button" title="清空上下文" aria-label="清空上下文" @click="$emit('clear')">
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
  'stop'
]);

const FINAL_PLACEHOLDER = '开始新的聊天';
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
  border: 1px solid var(--border-subtle);
  border-radius: 4px;
  margin: 0 auto;
  max-width: var(--chat-column-width);
  padding: 13px;
  width: 100%;
}

.composer:focus-within {
  border-color: var(--text-secondary);
}

.composer:focus-within:has(:focus-visible) {
  outline: 2px solid var(--text-primary);
  outline-offset: 2px;
}

.composer-input {
  background: transparent;
  border: 0;
  color: var(--text-primary);
  display: block;
  field-sizing: content;
  font: inherit;
  font-size: var(--font-size-base);
  line-height: 1.6;
  max-height: 180px;
  min-height: 52px;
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
  gap: 10px;
  justify-content: space-between;
}

.composer-tools {
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}

.composer-actions {
  gap: 6px;
}

.agent-toggle {
  align-items: center;
  background: transparent;
  border: 1px solid var(--border-subtle);
  border-radius: var(--border-radius-md);
  color: var(--text-secondary);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-family: var(--font-mono);
  font-size: var(--font-size-xs);
  min-height: 36px;
  padding: 0 10px;
}

.agent-toggle:hover {
  background: var(--surface-3);
  color: var(--text-primary);
}

.agent-toggle.active {
  background: var(--accent-soft);
  border-color: var(--border-strong);
  color: var(--text-primary);
}

.quiet-action,
.send-action,
.stop-action {
  align-items: center;
  border-radius: var(--border-radius-md);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: var(--font-size-xs);
  justify-content: center;
  min-height: 36px;
}

.quiet-action {
  background: transparent;
  border: 1px solid transparent;
  color: var(--text-muted);
  padding: 0 8px;
}

.quiet-action:hover {
  background: var(--surface-3);
  color: var(--text-secondary);
}

.send-action,
.stop-action {
  border: 0;
  font-size: 18px;
  height: 36px;
  width: 36px;
}

.send-action {
  background: var(--accent-color);
  color: var(--text-on-accent);
}

.send-action:disabled {
  background: var(--surface-3);
  color: var(--text-muted);
  cursor: not-allowed;
}

.stop-action {
  background: var(--danger-color);
  color: var(--text-primary);
  font-size: var(--font-size-xs);
}

@media (max-width: 768px) {
  .composer {
    border-radius: 4px;
    padding: 10px;
  }

  .composer-input {
    font-size: 16px;
    min-height: 44px;
  }

  .composer-footer {
    align-items: flex-end;
  }

  .composer-tools {
    gap: 6px;
  }

  .send-action,
  .stop-action {
    height: 44px;
    width: 44px;
  }
}
</style>
