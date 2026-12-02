<template>
  <div ref="workspaceRoot" class="ai-platform"
    :class="{ 'is-intro-held': introHeld, 'is-intro-revealing': introRevealing }"
    :inert="introBlocked || undefined"
    :aria-hidden="introBlocked || undefined" :data-intro-phase="introVisible ? introPhase : undefined"
    tabindex="-1">
    <WorkspaceSidebar
      :collapsed="sidebarCollapsed"
      :current-view="currentView"
      :conversations="displayedConversations"
      :conversation-id="conversationId"
      :is-guest="isGuest"
      :is-logged-in="isLoggedIn"
      :current-user="currentUser"
      :queue-count="pendingQueueCount"
      :admin-url="adminUrl"
      @toggle-collapse="toggleSidebar"
      @switch-view="openView"
      @new-conversation="createConversation"
      @open-conversation="openConversation"
      @delete-conversation="deleteConversation"
      @replay-intro="replayIntro"
      @auth-action="handleAuthAction"
    />

    <main class="main-content">
      <header class="mobile-workspace-header" data-intro="nav" data-intro-text="TeamKB">
        <button type="button" aria-label="打开菜单" @click="isMobileDrawerOpen = true">
          <app-icon icon="bars" aria-hidden="true" />
        </button>
        <strong class="mobile-brand-mark"><DecryptText text="TeamKB" /></strong>
        <span class="mobile-view-chip"><DecryptText :text="viewLabel" /></span>
      </header>

      <Transition name="view-switch" mode="out-in">
      <ChatPanel
        v-if="currentView === 'chat'"
        :messages="messages"
        :available-models="availableModels"
        :conversation-id="conversationId"
        :conversation-title="activeConversationTitle"
        :is-loading="isLoading"
        :is-loading-conversation="isLoadingConversation"
        :load-error="loadError"
        :allow-ticket-creation="isLoggedIn && !isGuest"
        @replay-intro="replayIntro"
        @send-message="handleSendMessage"
        @new-conversation="createConversation"
        @clear-context="clearContext"
        @stop-generation="stopGeneration"
        @create-ticket-from-message="openTicketDraftFromMessage"
      />

      <KnowledgePanel
        v-else-if="currentView === 'knowledge'"
        :current-user="currentUser"
        @close="openView('chat')"
      />

      <SearchPanel
        v-else-if="currentView === 'search'"
        @close="openView('chat')"
        @open-conversation="openConversation"
      />

      <TicketPanel
        v-else-if="currentView === 'tickets'"
        :initial-ticket-id="focusedTicketId"
        :current-user="currentUser"
        @close="openView('chat')"
        @queue-updated="refreshQueueCount"
      />
      </Transition>
    </main>

    <TicketConfirmModal
      :visible="ticketDraftModalVisible"
      :conversation-id="conversationId"
      :source-turn-id="ticketDraftTurnId"
      @close="ticketDraftModalVisible = false"
      @created="handleTicketCreatedFromChat"
      @open-existing="openExistingTicket"
    />

    <MobileDrawer
      :visible="isMobileDrawerOpen"
      :current-view="currentView"
      :conversations="displayedConversations"
      :is-guest="isGuest"
      :is-logged-in="isLoggedIn"
      :current-user="currentUser"
      :queue-count="pendingQueueCount"
      @close="isMobileDrawerOpen = false"
      @switch-view="openView"
      @new-conversation="createConversation"
      @open-conversation="openConversation"
      @replay-intro="replayIntroFromMobile"
      @auth-action="handleAuthAction"
    />
  </div>
  <AsciiIntro v-if="introVisible" :key="introRun"
    :get-layout="collectIntroLayout"
    @phase="introPhase = $event" @reveal-start="startReveal"
    @complete="finishIntro" />
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import DecryptText from '../intro/DecryptText.vue';
import { introSession } from '../intro/introModel.mjs';
import { provideIntroReveal } from '../intro/introReveal.mjs';
import { useChatWorkspace } from '@/composables/useChatWorkspace.js';
import { userApiService } from '@/services/userApi.js';
import { ticketApiService } from '@/services/ticketApi.js';
import WorkspaceSidebar from './WorkspaceSidebar.vue';
import MobileDrawer from './MobileDrawer.vue';
import ChatPanel from '../chat/ChatPanel.vue';

const KnowledgePanel = defineAsyncComponent(() => import('../knowledge/KnowledgePanel.vue'));
const SearchPanel = defineAsyncComponent(() => import('../search/SearchPanel.vue'));
const TicketPanel = defineAsyncComponent(() => import('../ticket/TicketPanel.vue'));
const TicketConfirmModal = defineAsyncComponent(() => import('../ticket/TicketConfirmModal.vue'));

// 开场动画引擎只在首次访问或重播时需要，按需加载；布局采样函数随组件一起加载。
// 加载失败或超时则直接跳过开场，避免工作区一直处于隐藏状态。
let readIntroLayout = null;
const loadIntro = () => Promise.all([
  import('../intro/AsciiIntro.vue'),
  import('../intro/workspaceRaster.mjs')
]).then(([component, raster]) => {
  readIntroLayout = raster.readIntroLayout;
  return component.default;
});
const AsciiIntro = defineAsyncComponent({
  loader: loadIntro,
  timeout: 4000,
  onError(error, retry, fail) {
    console.error('Intro failed to load, skipping it:', error);
    fail();
    finishIntro();
  }
});

const SIDEBAR_STORAGE_KEY = 'teamkb_sidebar_collapsed';
const readInitialCollapsed = () => {
  try {
    return window.localStorage.getItem(SIDEBAR_STORAGE_KEY) === '1';
  } catch {
    return false;
  }
};

const workspaceRoot = ref(null);
const introVisible = ref(introSession.shouldPlay(window.matchMedia('(prefers-reduced-motion: reduce)').matches));
const introBlocked = ref(introVisible.value);
const workspaceRevealed = ref(!introVisible.value);
const decrypting = ref(false);
const introPhase = ref('idle');
const introRun = ref(0);
const introPaused = ref(false);
let replayFocus = null;

provideIntroReveal({
  decrypting: computed(() => decrypting.value),
  paused: computed(() => introPaused.value)
});

const collectIntroLayout = (rect) => readIntroLayout?.(workspaceRoot.value, rect) ?? [];

const introHeld = computed(() => introVisible.value && !workspaceRevealed.value);
const introRevealing = computed(() => introVisible.value && workspaceRevealed.value);

const startReveal = () => {
  workspaceRevealed.value = true;
  decrypting.value = true;
};

const restoreFocus = async () => {
  await nextTick();
  const mobile = window.matchMedia('(max-width: 768px)').matches;
  if (replayFocus?.isConnected) {
    replayFocus.focus({ preventScroll: true });
    replayFocus = null;
    return;
  }
  if (!mobile && currentView.value === 'chat') {
    const input = workspaceRoot.value?.querySelector('textarea.composer-input');
    if (input) {
      input.focus({ preventScroll: true });
      return;
    }
  }
  workspaceRoot.value?.focus({ preventScroll: true });
};

const finishIntro = async () => {
  decrypting.value = false;
  introPaused.value = false;
  workspaceRevealed.value = true;
  introBlocked.value = false;
  introSession.finish();
  introVisible.value = false;
  introPhase.value = 'done';
  await restoreFocus();
};

const replayIntro = () => {
  if (introVisible.value || window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;
  replayFocus = document.activeElement;
  introRun.value++;
  introBlocked.value = true;
  workspaceRevealed.value = false;
  decrypting.value = false;
  introPhase.value = 'idle';
  introVisible.value = true;
};

const replayIntroFromMobile = () => {
  isMobileDrawerOpen.value = false;
  replayIntro();
};

const sidebarCollapsed = ref(readInitialCollapsed());
const toggleSidebar = () => {
  sidebarCollapsed.value = !sidebarCollapsed.value;
  try {
    window.localStorage.setItem(SIDEBAR_STORAGE_KEY, sidebarCollapsed.value ? '1' : '0');
  } catch {
    // 忽略受限存储环境
  }
};

const isMobileDrawerOpen = ref(false);
const currentUser = ref(null);
const pendingQueueCount = ref(0);

const adminUrl = computed(() => {
  const configured = import.meta.env.VITE_ADMIN_URL;
  if (configured) return configured;
  if (typeof window === 'undefined') return '';
  return `${window.location.protocol}//${window.location.hostname}:8089`;
});

const {
  availableModels,
  clearContext,
  conversationId,
  currentView,
  deleteConversation,
  displayedConversations,
  handleAuthAction,
  handleSendMessage,
  initWorkspace,
  isLoading,
  isLoadingConversation,
  isGuest,
  isLoggedIn,
  loadError,
  messages,
  openSearchedConversation,
  startNewConversation,
  stopGeneration,
  switchView
} = useChatWorkspace();

const viewLabel = computed(() => ({
  chat: '问答',
  search: '搜索',
  knowledge: '知识库',
  tickets: '工单'
}[currentView.value] || 'TeamKB'));

const activeConversationTitle = computed(() => {
  if (!conversationId.value) return '';
  const match = displayedConversations.value.find((item) => item.id === conversationId.value);
  return match?.title || '';
});

const refreshQueueCount = async () => {
  const roles = currentUser.value?.roles || [];
  if (!isLoggedIn.value || isGuest.value || (!roles.includes('MAINTAINER') && !roles.includes('ADMIN'))) {
    pendingQueueCount.value = 0;
    return;
  }
  try {
    const res = await ticketApiService.listTickets({ scope: 'queue', page: 0, size: 1 });
    pendingQueueCount.value = Number(res?.total || 0);
  } catch {
    // 待办角标拉取失败不打断工作区
  }
};

const loadCurrentUserProfile = async () => {
  if (!isLoggedIn.value || isGuest.value) {
    currentUser.value = null;
    pendingQueueCount.value = 0;
    return;
  }
  const res = await userApiService.getMe();
  if (res?.success && res.data) {
    currentUser.value = res.data;
    await refreshQueueCount();
  }
};

const ticketDraftModalVisible = ref(false);
const ticketDraftTurnId = ref('');
const focusedTicketId = ref(null);

const openTicketDraftFromMessage = (message) => {
  if (!message?.chatTurnId) return;
  ticketDraftTurnId.value = message.chatTurnId;
  ticketDraftModalVisible.value = true;
};

const handleTicketCreatedFromChat = (ticket) => {
  ticketDraftModalVisible.value = false;
  focusedTicketId.value = ticket?.id || null;
  openView('tickets');
  refreshQueueCount();
};

const openExistingTicket = (ticketId) => {
  ticketDraftModalVisible.value = false;
  focusedTicketId.value = ticketId || null;
  openView('tickets');
};

const openView = (view) => {
  switchView(view);
  isMobileDrawerOpen.value = false;
  if (view === 'tickets') {
    refreshQueueCount();
  }
};

const createConversation = async () => {
  await startNewConversation();
  isMobileDrawerOpen.value = false;
};

const openConversation = async (conversation) => {
  await openSearchedConversation(conversation);
  isMobileDrawerOpen.value = false;
};

const syncIntroPause = () => {
  introPaused.value = Boolean(introVisible.value && document.hidden);
};

onMounted(async () => {
  await initWorkspace();
  await loadCurrentUserProfile();
  document.addEventListener('visibilitychange', syncIntroPause);
});

onBeforeUnmount(() => {
  document.removeEventListener('visibilitychange', syncIntroPause);
});
</script>

<style scoped>
.ai-platform {
  background: var(--canvas);
  color: var(--text-primary);
  display: flex;
  font-family: var(--font-family);
  height: 100dvh;
  overflow: hidden;
  position: relative;
}

.ai-platform:focus { outline: none; }

.ai-platform.is-intro-held {
  opacity: 0;
  transition: none;
}

.ai-platform.is-intro-revealing {
  opacity: 1;
  transition: opacity 700ms cubic-bezier(1, 0.02, 0.37, 0.97);
}

.main-content {
  background: var(--canvas);
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
  overflow: hidden;
  position: relative;
}

.mobile-workspace-header {
  display: none;
}

/* 视图切换：旧视图快速淡出，新视图轻微上浮进入 */
.view-switch-enter-active {
  transition: opacity 180ms cubic-bezier(0.22, 1, 0.36, 1), transform 200ms cubic-bezier(0.22, 1, 0.36, 1);
}

.view-switch-leave-active {
  transition: opacity 110ms cubic-bezier(0.4, 0, 1, 1);
}

.view-switch-enter-from {
  opacity: 0;
  transform: translateY(4px);
}

.view-switch-leave-to {
  opacity: 0;
}

@media (max-width: 768px) {
  .mobile-workspace-header {
    align-items: center;
    background: var(--surface-1);
    border-bottom: 1px solid var(--border-subtle);
    display: flex;
    flex: 0 0 50px;
    gap: 12px;
    justify-content: space-between;
    padding: 4px 10px;
  }

  .mobile-workspace-header button {
    align-items: center;
    background: transparent;
    border: 1px solid transparent;
    border-radius: var(--radius-sm);
    color: var(--text-secondary);
    display: inline-flex;
    height: 40px;
    justify-content: center;
    width: 40px;
  }

  .mobile-brand-mark {
    color: var(--text-strong);
    font-family: var(--font-mono);
    font-size: 14px;
    letter-spacing: 0.04em;
  }

  .mobile-view-chip {
    color: var(--text-secondary);
    font-size: var(--font-size-xs);
    min-width: 56px;
    text-align: right;
  }
}
</style>
