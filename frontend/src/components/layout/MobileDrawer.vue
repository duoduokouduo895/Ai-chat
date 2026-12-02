<template>
  <Transition name="drawer-layer" :duration="{ enter: 260, leave: 200 }">
    <div v-if="visible" class="mobile-drawer-layer">
      <button class="drawer-backdrop" type="button" aria-label="关闭菜单" @click="$emit('close')"></button>
      <aside class="mobile-drawer" aria-label="移动端菜单">
        <header>
          <div class="mobile-brand">
            <span class="brand-mark" aria-hidden="true">TK</span>
            <strong class="mobile-brand-name">TeamKB</strong>
          </div>
          <button class="icon-button" type="button" aria-label="关闭菜单" @click="$emit('close')">
            <app-icon icon="xmark" aria-hidden="true" />
          </button>
        </header>

        <nav class="mobile-nav" aria-label="工作区">
          <button
            v-for="item in items"
            :key="item.id"
            type="button"
            :class="{ active: currentView === item.id }"
            @click="openView(item.id)"
          >
            <app-icon :icon="item.icon" aria-hidden="true" />
            <span class="nav-label">{{ item.label }}</span>
            <span v-if="item.badge !== null && item.badge > 0" class="mobile-badge mono-num">
              {{ item.badge > 99 ? '99+' : String(item.badge).padStart(2, '0') }}
            </span>
          </button>
        </nav>

        <section class="mobile-history">
          <div class="section-heading">
            <strong>最近对话</strong>
            <button type="button" @click="$emit('new-conversation')">+ 新建</button>
          </div>
          <p v-if="conversations.length === 0" class="empty-copy">暂无对话</p>
          <button
            v-for="conversation in conversations"
            :key="conversation.id"
            class="mobile-conversation"
            type="button"
            @click="$emit('open-conversation', conversation)"
          >
            <strong>{{ conversation.title || '新对话' }}</strong>
            <span>{{ getConversationPreview(conversation) }}</span>
          </button>
        </section>

        <footer>
          <div v-if="isLoggedIn && !isGuest && currentUser?.username" class="mobile-identity">
            <span class="identity-name">{{ currentUser.username }}</span>
            <span class="identity-role">{{ roleLabel }}</span>
          </div>
          <div class="mobile-footer-actions">
            <button type="button" class="footer-btn" @click="$emit('replay-intro')">
              <span class="mono-num accent-arrow" aria-hidden="true">↗</span>
              <span>开场</span>
            </button>
            <button type="button" class="footer-btn" @click="$emit('auth-action')">
              <app-icon :icon="isLoggedIn && !isGuest ? 'right-from-bracket' : 'right-to-bracket'" aria-hidden="true" />
              <span>{{ isLoggedIn && !isGuest ? '退出' : '登录' }}</span>
            </button>
          </div>
        </footer>
      </aside>
    </div>
  </Transition>
</template>

<script setup>
import { computed } from 'vue';
import { getConversationPreview } from '@/utils/conversationDisplay.js';

const props = defineProps({
  visible: { type: Boolean, default: false },
  currentView: { type: String, default: 'chat' },
  conversations: { type: Array, default: () => [] },
  isGuest: { type: Boolean, default: false },
  isLoggedIn: { type: Boolean, default: false },
  currentUser: { type: Object, default: null },
  queueCount: { type: Number, default: 0 }
});

const emit = defineEmits(['close', 'switch-view', 'new-conversation', 'open-conversation', 'replay-intro', 'auth-action']);

const roles = computed(() => props.currentUser?.roles || []);
const isAdmin = computed(() => roles.value.includes('ADMIN'));
const isMaintainer = computed(() => roles.value.includes('MAINTAINER') || isAdmin.value);
const roleLabel = computed(() => (isAdmin.value ? '管理员' : isMaintainer.value ? '维护者' : '成员'));

const items = computed(() => {
  const full = [
    { id: 'chat', icon: 'comments', label: '问答', badge: null },
    { id: 'tickets', icon: 'ticket', label: '工单', badge: isMaintainer.value ? props.queueCount : null },
    { id: 'knowledge', icon: 'book-open', label: '知识库', badge: null },
    { id: 'search', icon: 'magnifying-glass', label: '搜索', badge: null }
  ];
  return props.isLoggedIn && !props.isGuest
    ? full
    : full.filter((item) => item.id === 'chat');
});

const openView = (view) => {
  emit('switch-view', view);
  emit('close');
};
</script>

<style scoped>
.mobile-drawer-layer {
  display: none;
}

@media (max-width: 768px) {
  .mobile-drawer-layer {
    display: block;
    inset: 0;
    position: fixed;
    z-index: var(--z-modal);
  }

  .drawer-backdrop {
    background: rgba(17, 16, 14, 0.72);
    border: 0;
    inset: 0;
    position: absolute;
  }

  .mobile-drawer {
    background: var(--surface-1);
    border-right: 1px solid var(--border-default);
    display: flex;
    flex-direction: column;
    height: 100%;
    max-width: min(86vw, 310px);
    padding: 14px;
    position: relative;
    width: 100%;
  }

  header,
  .mobile-brand,
  .section-heading {
    align-items: center;
    display: flex;
    justify-content: space-between;
  }

  .mobile-brand {
    gap: 10px;
  }

  .brand-mark {
    align-items: center;
    background: var(--accent);
    border-radius: var(--radius-xs);
    color: var(--text-on-accent);
    display: inline-flex;
    font-family: var(--font-mono);
    font-size: 10px;
    font-weight: 700;
    height: 24px;
    justify-content: center;
    width: 24px;
  }

  .brand-text {
    display: flex;
    flex-direction: column;
  }

  .brand-text strong {
    color: var(--text-strong);
    font-family: var(--font-mono);
    font-size: 13px;
  }

  .brand-text span {
    color: var(--text-muted);
    font-size: 11px;
  }

  .icon-button {
    align-items: center;
    background: transparent;
    border: 1px solid transparent;
    border-radius: var(--radius-sm);
    color: var(--text-secondary);
    display: inline-flex;
    height: 38px;
    justify-content: center;
    width: 38px;
  }

  .mobile-nav {
    border-bottom: 1px solid var(--border-subtle);
    display: grid;
    gap: 4px;
    margin-top: 16px;
    padding-bottom: 14px;
  }

  .mobile-nav button {
    align-items: center;
    background: transparent;
    border: 1px solid transparent;
    border-radius: var(--radius-sm);
    color: var(--text-secondary);
    display: flex;
    font: inherit;
    font-size: 14px;
    gap: 11px;
    min-height: 42px;
    padding: 0 12px;
  }

  .mobile-nav button.active {
    background: var(--surface-3);
    color: var(--text-strong);
    font-weight: 600;
  }

  .nav-label {
    flex: 1;
    text-align: left;
  }

  .mobile-badge {
    background: var(--surface-4);
    border: 1px solid var(--border-default);
    border-radius: var(--border-radius-full);
    color: var(--text-strong);
    font-size: 11px;
    font-weight: 600;
    padding: 2px 7px;
  }

  .mobile-history {
    flex: 1;
    overflow-y: auto;
    padding: 16px 0;
  }

  .section-heading {
    color: var(--text-secondary);
    font-size: var(--font-size-xs);
    padding: 0 6px 8px;
  }

  .section-heading button {
    background: transparent;
    border: 0;
    color: var(--text-accent);
    font-size: var(--font-size-xs);
    font-weight: 600;
  }

  .empty-copy {
    color: var(--text-muted);
    font-size: var(--font-size-xs);
    line-height: 1.6;
    padding: 0 6px;
  }

  .mobile-conversation {
    background: transparent;
    border: 0;
    border-radius: var(--radius-sm);
    color: var(--text-secondary);
    display: grid;
    gap: 3px;
    padding: 9px 8px;
    text-align: left;
    width: 100%;
  }

  .mobile-conversation strong,
  .mobile-conversation span {
    overflow: hidden;
    text-overflow: ellipsis;
    white-space: nowrap;
  }

  .mobile-conversation strong {
    color: var(--text-primary);
    font-size: 13px;
    font-weight: 500;
  }

  .mobile-conversation span {
    color: var(--text-muted);
    font-size: var(--font-size-xs);
  }

  footer {
    border-top: 1px solid var(--border-subtle);
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding-top: 10px;
  }

  .mobile-identity {
    align-items: center;
    display: flex;
    justify-content: space-between;
    padding: 0 4px;
  }

  .identity-name {
    color: var(--text-strong);
    font-size: 13px;
    font-weight: 600;
  }

  .identity-role {
    color: var(--scope-internal-fg);
    font-size: 11px;
  }

  .mobile-footer-actions {
    display: grid;
    gap: 6px;
    grid-template-columns: 1fr 1fr;
  }

  .footer-btn {
    align-items: center;
    background: var(--surface-2);
    border: 1px solid var(--border-subtle);
    border-radius: var(--radius-sm);
    color: var(--text-secondary);
    display: inline-flex;
    font: inherit;
    font-size: 13px;
    gap: 6px;
    justify-content: center;
    min-height: 38px;
  }

  .accent-arrow {
    color: var(--accent);
  }

  .drawer-layer-enter-active .drawer-backdrop {
    transition: opacity 200ms linear;
  }

  .drawer-layer-enter-active .mobile-drawer {
    transition: transform 260ms cubic-bezier(0.22, 1, 0.36, 1);
  }

  .drawer-layer-leave-active .drawer-backdrop {
    transition: opacity 180ms linear;
  }

  .drawer-layer-leave-active .mobile-drawer {
    transition: transform 200ms cubic-bezier(0.4, 0, 1, 1);
  }

  .drawer-layer-enter-from .drawer-backdrop,
  .drawer-layer-leave-to .drawer-backdrop {
    opacity: 0;
  }

  .drawer-layer-enter-from .mobile-drawer,
  .drawer-layer-leave-to .mobile-drawer {
    transform: translateX(-100%);
  }
}
</style>
