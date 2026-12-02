<template>
  <section class="chat-workspace">
    <div class="chat-panel" :class="{ 'is-empty': isEmptyConversation }">
      <header class="chat-toolbar" data-intro="frame">
        <div class="toolbar-left" data-intro="title" :data-intro-text="headerTitle">
          <strong class="toolbar-title"><DecryptText :text="headerTitle" /></strong>
          <div v-if="scopeSummary.length" class="toolbar-scopes">
            <span
              v-for="item in scopeSummary"
              :key="item.scope"
              class="scope-pill"
              :class="item.pillClass"
            >
              {{ item.label }} ×{{ item.count }}
            </span>
          </div>
        </div>
        <div class="toolbar-right">
          <button
            v-if="activeSources.length > 0"
            type="button"
            class="btn-base btn-outline btn-sm"
            :class="{ 'is-active-toggle': evidenceOpen }"
            @click="evidenceOpen = !evidenceOpen"
          >
            <app-icon icon="file-lines" aria-hidden="true" />
            <span>引用</span>
            <span class="mono-num">{{ activeSources.length }}</span>
          </button>
          <button class="btn-base btn-outline btn-sm" type="button" @click="$emit('new-conversation')">
            <app-icon icon="plus" aria-hidden="true" />
            <span>新建</span>
          </button>
        </div>
      </header>

      <div v-if="isEmptyConversation" class="empty-chat">
        <div class="empty-chat-content">
          <h1 class="empty-brand mono-num" data-intro="title" data-intro-text="TeamKB">
            <DecryptText text="TeamKB" />
          </h1>
          <p data-intro="title" data-intro-text="知识库问答与工单协作">
            <DecryptText text="知识库问答与工单协作" />
          </p>
        </div>
      </div>

      <div v-show="!isEmptyConversation" class="chat-scroll-area">
        <div ref="messageContainer" class="chat-messages custom-scroll" @scroll.passive="handleScroll"
          @wheel.passive="cancelAutoScroll" @touchstart.passive="cancelAutoScroll">
          <div class="message-column">
            <div v-if="isLoadingConversation" class="conversation-loading" role="status" aria-live="polite">
              <span class="conversation-loading-spinner"></span>
              <span>加载中…</span>
            </div>
            <StateBlock
              v-else-if="loadError"
              type="error"
              title="加载失败"
              :message="loadError"
              action-text="新建对话"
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
                <ChatMessage
                  v-else
                  :message="message"
                  :allow-ticket-creation="allowTicketCreation"
                  @create-ticket="$emit('create-ticket-from-message', $event)"
                  @inspect-source="handleInspectSource"
                />
              </div>
            </template>
          </div>
        </div>

        <Transition name="jump-latest">
          <button v-if="!stickToBottom" class="jump-latest" type="button" @click="jumpToLatest">
            <span aria-hidden="true">↓</span>
            {{ hasUnseenContent ? '新回复' : '回到底部' }}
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
            @selection-meta="selectedKbMeta = $event"
            @stop="$emit('stop-generation')"
          />
          <button v-if="isEmptyConversation" class="intro-replay" type="button" @click="$emit('replay-intro')">
            重播开场 <span class="mono-num" aria-hidden="true">↗</span>
          </button>
        </div>
      </footer>
    </div>

    <ChatEvidencePane
      :visible="evidenceOpen"
      :sources="activeSources"
      :selected-source-index="selectedSourceIndex"
      :inspect-token="inspectToken"
      @select-source="selectedSourceIndex = $event"
      @close="evidenceOpen = false"
    />
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { useGuestMessageGate } from '@/composables/useGuestMessageGate.js';
import ChatInput from './ChatInput.vue';
import ChatMessage from './ChatMessage.vue';
import ChatEvidencePane from './ChatEvidencePane.vue';
import SystemMessage from './SystemMessage.vue';
import StateBlock from '../common/StateBlock.vue';
import DecryptText from '../intro/DecryptText.vue';
import { prewarmMarkdownRenderer } from '@/utils/loadMarkdownRenderer.js';

const props = defineProps({
  messages: { type: Array, required: true },
  availableModels: { type: Array, default: () => [] },
  conversationId: { type: [String, Number], default: null },
  conversationTitle: { type: String, default: '' },
  isLoading: { type: Boolean, default: false },
  isLoadingConversation: { type: Boolean, default: false },
  loadError: { type: String, default: '' },
  allowTicketCreation: { type: Boolean, default: false }
});

const emit = defineEmits(['send-message', 'new-conversation', 'clear-context', 'stop-generation', 'replay-intro', 'create-ticket-from-message']);

const { canSendMessage } = useGuestMessageGate();
const messageContainer = ref(null);
const inputMessage = ref('');
const selectedModel = ref('chat-fast');
const selectedKnowledgeBaseIds = ref([]);
const selectedKbMeta = ref([]);
const agentMode = ref(false);
const chatMode = ref('normal');
let scrollFrame = 0;

// 右侧常驻引用与原文面板状态
const evidenceOpen = ref(false);
const inspectedSources = ref([]);
const selectedSourceIndex = ref(null);
const inspectToken = ref(0);

const latestTurnSources = computed(() => {
  for (let i = props.messages.length - 1; i >= 0; i -= 1) {
    const srcs = props.messages[i]?.retrieval?.sources;
    if (Array.isArray(srcs) && srcs.length > 0) return srcs;
  }
  return [];
});

const activeSources = computed(() => (
  inspectedSources.value.length > 0 ? inspectedSources.value : latestTurnSources.value
));

const handleInspectSource = ({ sources, index }) => {
  inspectedSources.value = Array.isArray(sources) ? sources : [];
  selectedSourceIndex.value = index || 1;
  inspectToken.value += 1;
  evidenceOpen.value = true;
};

watch(() => props.conversationId, () => {
  inspectedSources.value = [];
  selectedSourceIndex.value = null;
  inspectToken.value += 1;
  evidenceOpen.value = false;
});

const isEmptyConversation = computed(() => !props.isLoadingConversation && !props.loadError && props.messages.length === 0);

const headerTitle = computed(() => {
  if (props.conversationTitle) return props.conversationTitle;
  if (agentMode.value) return 'Agent 问答';
  if (chatMode.value === 'rag') return '知识库问答';
  return '问答';
});

const scopeSummary = computed(() => {
  const counts = { TEAM_ALL: 0, MAINTAINER_ONLY: 0, PRIVATE: 0 };
  for (const kb of selectedKbMeta.value) {
    if (counts[kb.visibilityScope] !== undefined) counts[kb.visibilityScope] += 1;
  }
  const list = [];
  if (counts.TEAM_ALL) list.push({ scope: 'TEAM_ALL', label: '团队手册', pillClass: 'scope-team', count: counts.TEAM_ALL });
  if (counts.MAINTAINER_ONLY) list.push({ scope: 'MAINTAINER_ONLY', label: '内部笔记', pillClass: 'scope-internal', count: counts.MAINTAINER_ONLY });
  if (counts.PRIVATE) list.push({ scope: 'PRIVATE', label: '个人私有', pillClass: 'scope-private', count: counts.PRIVATE });
  return list;
});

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
    if (!allowed) return;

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
.chat-workspace {
  display: flex;
  flex: 1;
  min-height: 0;
  min-width: 0;
  position: relative;
}

.chat-panel {
  background: var(--canvas);
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
}

.chat-toolbar {
  align-items: center;
  background: var(--canvas);
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  flex: 0 0 var(--header-height);
  gap: 12px;
  height: var(--header-height);
  justify-content: space-between;
  padding: 0 16px;
}

.toolbar-left,
.toolbar-right {
  align-items: center;
  display: flex;
  gap: 8px;
  min-width: 0;
}

.toolbar-title {
  color: var(--text-strong);
  font-size: 14px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.toolbar-scopes {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.is-active-toggle {
  background: var(--surface-4);
  border-color: var(--border-strong);
}

.empty-chat {
  align-items: flex-start;
  display: flex;
  flex: 0 0 auto;
  justify-content: center;
  margin-top: auto;
  padding: 28px 20px 0;
}

.empty-chat-content {
  margin: 0 auto;
  max-width: var(--chat-column-width);
  text-align: center;
  width: 100%;
}

.empty-brand {
  color: var(--text-strong);
  font-size: 26px;
  font-weight: 700;
  letter-spacing: 0.06em;
  margin: 0;
}

.empty-chat p {
  color: var(--text-muted);
  font-size: var(--font-size-sm);
  margin: 8px 0 22px;
}

.intro-replay {
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  cursor: pointer;
  display: block;
  font: 12px var(--font-family);
  margin: 12px auto 0;
  min-height: 32px;
  padding: 4px 10px;
  transition: color var(--transition-fast);
}

.intro-replay:hover {
  color: var(--text-strong);
}

@media (prefers-reduced-motion: reduce) {
  .intro-replay { display: none; }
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
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--border-radius-full);
  bottom: 14px;
  box-shadow: var(--shadow-md);
  color: var(--text-strong);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: var(--font-size-xs);
  gap: 5px;
  height: 30px;
  left: 50%;
  padding: 0 12px;
  position: absolute;
  transform: translateX(-50%);
}

.jump-latest:hover {
  background: var(--surface-3);
}

.jump-latest-enter-active,
.jump-latest-leave-active {
  transition: opacity 150ms ease, transform 180ms cubic-bezier(0.25, 1, 0.5, 1);
}

.jump-latest-enter-from,
.jump-latest-leave-to {
  opacity: 0;
  transform: translate(-50%, 6px);
}

.chat-messages {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 22px 20px;
}

.message-column {
  display: grid;
  gap: 18px;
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
  animation: message-in 200ms cubic-bezier(0.25, 1, 0.5, 1) both;
}

@keyframes message-in {
  from {
    opacity: 0;
    transform: translateY(5px);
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
  border: 2px solid var(--border-default);
  border-radius: 50%;
  border-top-color: var(--text-primary);
  height: 15px;
  width: 15px;
}

.chat-composer-area {
  border-top: 1px solid var(--border-subtle);
  padding: 12px 20px 16px;
}

.chat-composer-area.is-empty {
  border-top: 0;
  margin-bottom: auto;
  padding: 0 20px 8vh;
}

.composer-container {
  margin: 0 auto;
  max-width: var(--chat-column-width);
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
    padding: 20px 12px 0;
  }

  .chat-messages {
    padding: 14px 12px;
  }

  .chat-composer-area {
    padding: 10px;
  }

  .chat-composer-area.is-empty {
    padding: 0 12px 4vh;
  }
}
</style>
