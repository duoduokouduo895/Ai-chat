<template>
  <section class="chat-panel" :class="{ 'is-empty': isEmptyConversation }">
    <header class="chat-toolbar" data-intro="frame">
      <div data-intro="title" :data-intro-text="conversationTitle">
        <span class="toolbar-eyebrow"><DecryptText text="Chat" /></span>
        <strong><DecryptText :text="conversationTitle" /></strong>
      </div>
      <button class="new-chat-action" type="button" @click="$emit('new-conversation')">
        <span aria-hidden="true">+</span>
        新建对话
      </button>
    </header>

    <div v-if="isEmptyConversation" class="empty-chat">
      <div class="empty-chat-content">
        <span class="brand-wordmark" aria-hidden="true">dduo</span>
        <h1 data-intro="title" data-intro-text="Dduo AI-Chat"><DecryptText text="Dduo AI-Chat" /></h1>
        <p data-intro="title" data-intro-text="选择模型，开始一段新的对话。"><DecryptText text="选择模型，开始一段新的对话。" /></p>
      </div>
    </div>

    <div v-show="!isEmptyConversation" class="chat-scroll-area">
      <div ref="messageContainer" class="chat-messages custom-scroll" @scroll.passive="handleScroll"
        @wheel.passive="cancelAutoScroll" @touchstart.passive="cancelAutoScroll">
        <div class="message-column">
          <div v-if="isLoadingConversation" class="conversation-loading" role="status" aria-live="polite">
            <span class="conversation-loading-spinner"></span>
            <span>加载对话中</span>
          </div>
          <StateBlock
            v-else-if="loadError"
            type="error"
            title="对话加载失败"
            :message="loadError"
            action-text="开始新对话"
            @action="$emit('new-conversation')"
          />
          <template v-else>
            <div
              v-for="message in messages"
              :key="message.id"
              class="message-wrapper"
              :class="[message.sender, { 'is-entering': !settledMessageIds.has(message.id) }]"
            >
              <SystemMessage v-if="message.type === 'system'" :message="message.text" />
              <ChatMessage v-else :message="message" />
            </div>
          </template>
        </div>
      </div>

      <Transition name="jump-latest">
        <button v-if="!stickToBottom" class="jump-latest" type="button" @click="jumpToLatest">
          <span aria-hidden="true">↓</span>
          {{ hasUnseenContent ? '有新内容' : '回到底部' }}
        </button>
      </Transition>
    </div>

    <footer class="chat-composer-area" :class="{ 'is-empty': isEmptyConversation }" data-intro="divider">
      <div class="composer-container">
        <ChatInput
          v-model:message="inputMessage"
          v-model:selected-model="selectedModel"
          v-model:selected-knowledge-base-ids="selectedKnowledgeBaseIds"
          v-model:agent-mode="agentMode"
          :available-models="availableModels"
          :is-loading="isLoading || isSending"
          :immersive="isEmptyConversation"
          @send="handleSendMessage"
          @clear="$emit('clear-context')"
          @mode-change="chatMode = $event"
          @stop="$emit('stop-generation')"
        />
        <button v-if="isEmptyConversation" class="intro-replay" type="button" @click="$emit('replay-intro')">
          重播开场 <span aria-hidden="true">↗</span>
        </button>
      </div>
    </footer>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useGuestMessageGate } from '@/composables/useGuestMessageGate.js';
import ChatInput from './ChatInput.vue';
import ChatMessage from './ChatMessage.vue';
import SystemMessage from './SystemMessage.vue';
import StateBlock from '../common/StateBlock.vue';
import DecryptText from '../intro/DecryptText.vue';
import { prewarmMarkdownRenderer } from '@/utils/loadMarkdownRenderer.js';

const props = defineProps({
  messages: { type: Array, required: true },
  availableModels: { type: Array, default: () => [] },
  conversationId: { type: [String, Number], default: null },
  isLoading: { type: Boolean, default: false },
  isLoadingConversation: { type: Boolean, default: false },
  loadError: { type: String, default: '' }
});

const emit = defineEmits(['send-message', 'new-conversation', 'clear-context', 'stop-generation', 'replay-intro']);

const { canSendMessage } = useGuestMessageGate();
const messageContainer = ref(null);
const inputMessage = ref('');
const selectedModel = ref('chat-fast');
const selectedKnowledgeBaseIds = ref([]);
const agentMode = ref(false);
const chatMode = ref('normal');
let scrollFrame = 0;

const isEmptyConversation = computed(() => !props.isLoadingConversation && !props.loadError && props.messages.length === 0);
const conversationTitle = computed(() => agentMode.value ? 'Agent 协作问答' : chatMode.value === 'rag' ? '知识库问答' : '新的对话');

watch(() => props.availableModels, (models) => {
  if (!models.length) return;
  if (!models.some((model) => model.value === selectedModel.value)) {
    selectedModel.value = models[0].value;
  }
}, { immediate: true });

const isSending = ref(false);

const handleSendMessage = async (message, model, knowledgeBaseIds, isAgentMode = false) => {
  if (isSending.value) return;
  isSending.value = true;
  try {
    const allowed = await canSendMessage(knowledgeBaseIds);
    if (!allowed) {
      return;
    }

    emit('send-message', {
      message,
      model,
      conversationId: props.conversationId,
      agentMode: Boolean(isAgentMode),
      ...(knowledgeBaseIds?.length > 0 ? {
        knowledgeBaseIds,
        maxRetrievedDocs: 5,
        minSimilarity: 0.3
      } : {})
    });
    inputMessage.value = '';
  } finally {
    isSending.value = false;
  }
};

// 距底部小于该值视为“贴底”，此时新内容会自动跟随滚动
const STICK_THRESHOLD = 64;
const stickToBottom = ref(true);
const hasUnseenContent = ref(false);
let smoothScrolling = false;

const distanceFromBottom = (el) => el.scrollHeight - el.scrollTop - el.clientHeight;

const scrollToBottom = ({ force = false } = {}) => {
  if (force) {
    stickToBottom.value = true;
    hasUnseenContent.value = false;
  }
  if (!stickToBottom.value) {
    hasUnseenContent.value = true;
    return;
  }
  nextTick(() => {
    if (scrollFrame) cancelAnimationFrame(scrollFrame);
    scrollFrame = requestAnimationFrame(() => {
      if (messageContainer.value && !smoothScrolling) {
        messageContainer.value.scrollTop = messageContainer.value.scrollHeight;
      }
      scrollFrame = 0;
    });
  });
};

const handleScroll = () => {
  const el = messageContainer.value;
  if (!el) return;
  const nearBottom = distanceFromBottom(el) <= STICK_THRESHOLD;
  if (smoothScrolling) {
    // 平滑滚动途中的中间位置不代表用户意图，到底后再恢复正常判定
    if (nearBottom) smoothScrolling = false;
    return;
  }
  stickToBottom.value = nearBottom;
  if (nearBottom) hasUnseenContent.value = false;
};

const cancelAutoScroll = () => {
  smoothScrolling = false;
};

const jumpToLatest = () => {
  const el = messageContainer.value;
  if (!el) return;
  stickToBottom.value = true;
  hasUnseenContent.value = false;
  const reduceMotion = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
  smoothScrolling = !reduceMotion;
  el.scrollTo({ top: el.scrollHeight, behavior: reduceMotion ? 'auto' : 'smooth' });
};

let previousLength = props.messages.length;
// 批量载入（打开历史、切换对话）的消息直接显示，只有之后追加的新消息播放入场动画。
// 默认 pre 刷新的 watch 在渲染前更新该集合，因此无需响应式。
const settledMessageIds = new Set(props.messages.map((message) => message.id));

watch(
  () => {
    const msgs = props.messages;
    const last = msgs[msgs.length - 1];
    return [
      msgs,
      msgs.length,
      last?.id,
      last?.text,
      last?.status,
      last?.completed,
      last?.retrieval
    ];
  },
  ([messages], [previous]) => {
    // 用户自己发出新消息，或整组消息被替换（切换/新建对话）时，总是回到底部
    const replaced = messages !== previous;
    if (replaced) {
      settledMessageIds.clear();
      messages.forEach((message) => settledMessageIds.add(message.id));
    }
    const userJustSent = messages.slice(previousLength).some((message) => message.sender === 'user');
    previousLength = messages.length;
    scrollToBottom({ force: replaced || userJustSent });
  }
);

watch(() => [props.conversationId, props.isLoadingConversation], () => scrollToBottom({ force: true }));

onMounted(prewarmMarkdownRenderer);

onBeforeUnmount(() => {
  if (scrollFrame) cancelAnimationFrame(scrollFrame);
});
</script>

<style scoped>
.intro-replay {
  display: block;
  margin: 14px auto 0;
  padding: 8px 12px;
  min-height: 44px;
  color: var(--text-muted);
  background: transparent;
  border: 1px solid transparent;
  border-radius: 4px;
  font: 12px var(--font-family);
  cursor: pointer;
}
.intro-replay span { margin-left: 6px; }
.intro-replay:hover { color: var(--text-primary); }
.intro-replay:focus-visible { outline: 2px solid var(--text-primary); outline-offset: 2px; }
@media (prefers-reduced-motion: reduce) { .intro-replay { display: none; } }

.chat-panel {
  background: var(--canvas);
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.chat-toolbar {
  align-items: center;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  justify-content: space-between;
  min-height: 58px;
  padding: 8px 18px;
}

.toolbar-eyebrow {
  color: var(--text-muted);
  display: block;
  font-size: var(--font-size-xs);
  letter-spacing: 0.12em;
  margin-bottom: 2px;
  text-transform: uppercase;
}

.chat-toolbar strong {
  font-size: var(--font-size-sm);
}

.new-chat-action {
  background: transparent;
  border: 1px solid var(--border-subtle);
  border-radius: var(--border-radius-md);
  color: var(--text-secondary);
  cursor: pointer;
  font: inherit;
  font-size: var(--font-size-sm);
  min-height: 38px;
  padding: 0 12px;
}

.new-chat-action:hover {
  background: var(--surface-2);
  color: var(--text-primary);
}

.empty-chat {
  align-items: flex-start;
  display: flex;
  flex: 0 0 auto;
  justify-content: center;
  margin-top: auto;
  padding: 24px 20px 0;
}

.empty-chat-content {
  margin: 0 auto;
  max-width: 780px;
  text-align: center;
  width: 100%;
}

.brand-wordmark {
  color: var(--text-primary);
  display: block;
  font-family: var(--font-mono);
  font-size: 28px;
  font-weight: 700;
  letter-spacing: 0.12em;
  margin-bottom: 12px;
}

.empty-chat h1 {
  font-size: 30px;
  letter-spacing: -0.03em;
  margin: 0;
}

.empty-chat p {
  color: var(--text-muted);
  font-size: var(--font-size-sm);
  margin: 8px 0 22px;
}

.chat-scroll-area {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  position: relative;
}

.jump-latest {
  align-items: center;
  background: var(--surface-1);
  border: 1px solid var(--border-strong);
  border-radius: 999px;
  bottom: 14px;
  box-shadow: 0 6px 18px color-mix(in srgb, #000 18%, transparent);
  color: var(--text-primary);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: var(--font-size-xs);
  gap: 6px;
  left: 50%;
  min-height: 34px;
  padding: 0 14px;
  position: absolute;
  transform: translateX(-50%);
}

.jump-latest:hover {
  background: var(--surface-2);
}

.jump-latest:focus-visible {
  outline: 2px solid var(--text-primary);
  outline-offset: 2px;
}

.jump-latest-enter-active,
.jump-latest-leave-active {
  transition: opacity 160ms ease, transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
}

.jump-latest-enter-from,
.jump-latest-leave-to {
  opacity: 0;
  transform: translate(-50%, 8px);
}

.chat-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 24px 18px;
}

.message-column {
  display: grid;
  gap: 16px;
  margin: 0 auto;
  max-width: var(--chat-column-width);
}

.message-wrapper {
  display: flex;
}

.message-wrapper.user {
  justify-content: flex-end;
}

.message-wrapper.is-entering {
  animation: message-in 260ms cubic-bezier(0.22, 1, 0.36, 1) both;
}

/* 用户消息先出现，AI 占位稍后跟上 */
.message-wrapper.ai.is-entering {
  animation-delay: 80ms;
}

@keyframes message-in {
  from {
    opacity: 0;
    transform: translateY(8px);
  }
}

.conversation-loading {
  align-items: center;
  color: var(--text-secondary);
  display: inline-flex;
  font-size: var(--font-size-sm);
  gap: 8px;
  margin: 18px auto;
}

.conversation-loading-spinner {
  animation: spin 0.8s linear infinite;
  border: 2px solid var(--border-subtle);
  border-radius: 50%;
  border-top-color: var(--text-primary);
  height: 16px;
  width: 16px;
}

.chat-composer-area {
  border-top: 1px solid var(--border-subtle);
  padding: 14px 18px 18px;
}

.chat-composer-area.is-empty {
  border-top: none;
  margin-bottom: auto;
  padding: 0 20px 8vh;
}

.composer-container {
  margin: 0 auto;
  max-width: 780px;
  width: 100%;
}

@keyframes spin {
  to { transform: rotate(360deg); }
}

@media (max-width: 768px) {
  .chat-toolbar {
    display: none;
  }

  .empty-chat {
    padding: 24px 12px 8vh;
  }

  .empty-chat h1 {
    font-size: 26px;
  }

  .chat-messages {
    padding: 16px 12px;
  }

  .chat-composer-area {
    padding: 10px;
  }
}

@media (max-height: 560px) {
  .empty-chat {
    padding: 12px 20px 16px;
  }
  .brand-wordmark {
    font-size: 22px;
    margin-bottom: 6px;
  }
  .empty-chat p {
    margin: 6px 0 12px;
  }
  .intro-replay {
    margin-top: 8px;
  }
}

@media (max-width: 768px) and (max-height: 560px) {
  .empty-chat {
    padding: 8px 12px 12px;
  }
}
</style>
