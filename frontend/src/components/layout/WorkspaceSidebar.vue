<template>
  <aside
    class="workspace-sidebar"
    :class="{ collapsed }"
    data-intro="frame"
    aria-label="主导航栏"
  >
    <div class="sidebar-top">
      <div class="brand-block" :title="collapsed ? 'TeamKB' : undefined">
        <span class="brand-mark" aria-hidden="true">TK</span>
        <strong v-if="!collapsed" class="brand-title"><DecryptText text="TeamKB" /></strong>
      </div>
      <button
        type="button"
        class="collapse-btn"
        :aria-label="collapsed ? '展开侧栏' : '收起侧栏'"
        :title="collapsed ? '展开侧栏' : '收起侧栏'"
        @click="$emit('toggle-collapse')"
      >
        <app-icon :icon="collapsed ? 'chevron-right' : 'chevron-left'" aria-hidden="true" />
      </button>
    </div>

    <div class="sidebar-primary-action">
      <button
        type="button"
        class="new-chat-btn"
        :title="collapsed ? '新建对话' : undefined"
        @click="$emit('new-conversation')"
      >
        <app-icon icon="plus" aria-hidden="true" />
        <span v-if="!collapsed">新建对话</span>
      </button>
    </div>

    <nav class="sidebar-nav" aria-label="工作区">
      <div v-if="!collapsed" class="nav-group-label">工作区</div>
      <button
        v-for="item in navItems"
        :key="item.id"
        type="button"
        class="nav-item"
        :class="{ active: currentView === item.id }"
        data-intro="nav"
        :data-intro-text="item.label"
        :aria-label="item.badge !== null && item.badge > 0 ? `${item.label}，${item.badge} 条待处理` : item.label"
        :title="collapsed ? item.label : undefined"
        :aria-current="currentView === item.id ? 'page' : undefined"
        @click="$emit('switch-view', item.id)"
      >
        <app-icon :icon="item.icon" class="nav-icon" aria-hidden="true" />
        <span v-if="!collapsed" class="nav-label">{{ item.label }}</span>
        <span
          v-if="item.badge !== null && item.badge > 0"
          class="nav-badge mono-num"
          :class="{ compact: collapsed }"
        >
          {{ item.badge > 99 ? '99+' : item.badge }}
        </span>
      </button>
    </nav>

    <section v-if="!collapsed" class="sidebar-history" aria-label="最近对话">
      <div class="section-label">
        <span>最近对话</span>
        <span v-if="conversations.length" class="mono-num count-muted">{{ conversations.length }}</span>
      </div>

      <div v-if="conversations.length === 0" class="history-empty">暂无对话</div>

      <div v-else class="history-list custom-scroll">
        <div
          v-for="conv in conversations"
          :key="conv.id"
          class="history-row"
          :class="{ active: currentView === 'chat' && conv.id === conversationId }"
        >
          <button
            type="button"
            class="history-open"
            :title="conv.title || '新对话'"
            @click="$emit('open-conversation', conv)"
          >
            <span class="history-title">{{ conv.title || '新对话' }}</span>
          </button>
          <button
            type="button"
            class="history-delete"
            aria-label="删除会话"
            title="删除会话"
            @click.stop="$emit('delete-conversation', conv)"
          >
            <app-icon icon="trash-can" aria-hidden="true" />
          </button>
        </div>
      </div>
    </section>

    <div v-else class="sidebar-spacer"></div>

    <footer class="sidebar-footer">
      <div v-if="isLoggedIn && !isGuest && currentUser?.username" class="identity-row" :class="{ compact: collapsed }">
        <span class="avatar-glyph mono-num" :title="currentUser.username">
          {{ currentUser.username.slice(0, 2).toUpperCase() }}
        </span>
        <div v-if="!collapsed" class="identity-meta">
          <strong class="identity-name">{{ currentUser.username }}</strong>
          <span class="role-label" :class="roleClass">{{ roleText }}</span>
        </div>
      </div>

      <div class="footer-actions" :class="{ compact: collapsed }">
        <a
          v-if="isAdmin && adminUrl && !collapsed"
          class="footer-btn"
          :href="adminUrl"
          target="_blank"
          rel="noopener noreferrer"
          title="管理端"
        >
          <app-icon icon="arrow-up-right-from-square" aria-hidden="true" />
          <span>管理端</span>
        </a>

        <button
          type="button"
          class="footer-btn"
          title="重播开场"
          @click="$emit('replay-intro')"
        >
          <span class="mono-num" aria-hidden="true">↗</span>
          <span v-if="!collapsed">开场</span>
        </button>

        <button
          type="button"
          class="footer-btn"
          :title="isLoggedIn && !isGuest ? '退出' : '登录'"
          @click="$emit('auth-action')"
        >
          <app-icon :icon="isLoggedIn && !isGuest ? 'right-from-bracket' : 'right-to-bracket'" aria-hidden="true" />
          <span v-if="!collapsed">{{ isLoggedIn && !isGuest ? '退出' : '登录' }}</span>
        </button>
      </div>
    </footer>
  </aside>
</template>

<script setup>
import { computed } from 'vue';
import DecryptText from '../intro/DecryptText.vue';

const props = defineProps({
  collapsed: { type: Boolean, default: false },
  currentView: { type: String, default: 'chat' },
  conversations: { type: Array, default: () => [] },
  conversationId: { type: [String, Number, null], default: null },
  isGuest: { type: Boolean, default: false },
  isLoggedIn: { type: Boolean, default: false },
  currentUser: { type: Object, default: null },
  queueCount: { type: Number, default: 0 },
  adminUrl: { type: String, default: '' }
});

defineEmits([
  'toggle-collapse',
  'switch-view',
  'new-conversation',
  'open-conversation',
  'delete-conversation',
  'replay-intro',
  'auth-action'
]);

const roles = computed(() => props.currentUser?.roles || []);
const isAdmin = computed(() => roles.value.includes('ADMIN'));
const isMaintainer = computed(() => roles.value.includes('MAINTAINER') || isAdmin.value);
const roleText = computed(() => (isAdmin.value ? '管理员' : isMaintainer.value ? '维护者' : '成员'));
const roleClass = computed(() => (isAdmin.value ? 'role-admin' : isMaintainer.value ? 'role-maintainer' : 'role-member'));

const navItems = computed(() => {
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
</script>

<style scoped>
.workspace-sidebar {
  background: var(--surface-1);
  border-right: 1px solid var(--border-subtle);
  display: flex;
  flex: 0 0 var(--sidebar-width);
  flex-direction: column;
  height: 100%;
  min-width: 0;
  transition: flex-basis var(--transition-base), width var(--transition-base);
  width: var(--sidebar-width);
  z-index: 4;
}

.workspace-sidebar.collapsed {
  flex-basis: var(--sidebar-collapsed-width);
  width: var(--sidebar-collapsed-width);
}

.sidebar-top {
  align-items: center;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 8px;
  height: var(--header-height);
  justify-content: space-between;
  padding: 0 10px 0 12px;
}

.workspace-sidebar.collapsed .sidebar-top {
  justify-content: center;
  padding: 0 6px;
}

.brand-block {
  align-items: center;
  display: flex;
  gap: 8px;
  min-width: 0;
}

.workspace-sidebar.collapsed .brand-block {
  display: none;
}

.brand-mark {
  align-items: center;
  background: var(--accent);
  border-radius: var(--radius-xs);
  color: var(--text-on-accent);
  display: inline-flex;
  flex: 0 0 22px;
  font-family: var(--font-mono);
  font-size: 10px;
  font-weight: 700;
  height: 22px;
  justify-content: center;
}

.brand-title {
  color: var(--text-strong);
  font-size: 13.5px;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.collapse-btn {
  align-items: center;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  flex: 0 0 26px;
  font-size: 11px;
  height: 26px;
  justify-content: center;
  transition: background-color var(--transition-fast), color var(--transition-fast);
}

.collapse-btn:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.sidebar-primary-action {
  padding: 10px 10px 4px;
}

.workspace-sidebar.collapsed .sidebar-primary-action {
  padding: 10px 8px 4px;
}

.new-chat-btn {
  align-items: center;
  background: var(--accent);
  border: 0;
  border-radius: var(--radius-sm);
  color: var(--text-on-accent);
  cursor: pointer;
  display: flex;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  gap: 6px;
  height: 32px;
  justify-content: center;
  padding: 0 10px;
  transition: background-color var(--transition-fast);
  width: 100%;
}

.new-chat-btn:hover {
  background: var(--accent-hover);
}

.new-chat-btn:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.sidebar-nav {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 8px 10px;
}

.nav-group-label {
  color: var(--text-muted);
  font-size: 11px;
  font-weight: 500;
  padding: 2px 8px 4px;
}

.nav-item {
  align-items: center;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  cursor: pointer;
  display: flex;
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  gap: 9px;
  height: 32px;
  padding: 0 9px;
  position: relative;
  text-align: left;
  transition: background-color var(--transition-fast), color var(--transition-fast);
  width: 100%;
}

.workspace-sidebar.collapsed .nav-item {
  justify-content: center;
  padding: 0;
}

.nav-item:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.nav-item.active {
  background: var(--surface-3);
  color: var(--text-strong);
  font-weight: 600;
}

.nav-item:focus-visible {
  outline: 2px solid var(--focus-ring);
  outline-offset: 2px;
}

.nav-icon {
  color: var(--text-muted);
  flex: 0 0 14px;
  font-size: 13px;
}

.nav-item.active .nav-icon,
.nav-item:hover .nav-icon {
  color: var(--text-strong);
}

.nav-label {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.nav-badge {
  background: var(--surface-4);
  border: 1px solid var(--border-default);
  border-radius: var(--border-radius-full);
  color: var(--text-strong);
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1;
  padding: 2px 6px;
}

.nav-badge.compact {
  font-size: 9px;
  padding: 1px 4px;
  position: absolute;
  right: 4px;
  top: 3px;
}

.sidebar-history {
  border-top: 1px solid var(--border-subtle);
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  padding: 10px 8px 6px;
}

.section-label {
  align-items: center;
  color: var(--text-muted);
  display: flex;
  font-size: 11px;
  font-weight: 500;
  justify-content: space-between;
  padding: 0 8px 6px;
}

.count-muted {
  font-size: 11px;
}

.history-empty {
  color: var(--text-muted);
  font-size: 12px;
  padding: 4px 8px;
}

.history-list {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 1px;
  min-height: 0;
  overflow-y: auto;
}

.history-row {
  align-items: center;
  border-radius: var(--radius-sm);
  display: flex;
  gap: 2px;
  transition: background-color var(--transition-fast);
}

.history-row:hover {
  background: var(--surface-3);
}

.history-row.active {
  background: var(--surface-4);
}

.history-open {
  background: transparent;
  border: 0;
  color: var(--text-secondary);
  cursor: pointer;
  display: flex;
  flex: 1;
  min-width: 0;
  padding: 6px 8px;
  text-align: left;
}

.history-row.active .history-open,
.history-row:hover .history-open {
  color: var(--text-strong);
}

.history-title {
  font-size: 12.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.history-delete {
  align-items: center;
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  flex: 0 0 24px;
  font-size: 11px;
  height: 24px;
  justify-content: center;
  margin-right: 4px;
  opacity: 0;
  transition: opacity var(--transition-fast), color var(--transition-fast), background-color var(--transition-fast);
}

.history-row:hover .history-delete,
.history-row:focus-within .history-delete {
  opacity: 1;
}

.history-delete:hover {
  background: var(--danger-bg);
  color: var(--danger-text);
}

.sidebar-spacer {
  flex: 1;
}

.sidebar-footer {
  border-top: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 8px;
}

.identity-row {
  align-items: center;
  display: flex;
  gap: 8px;
  padding: 2px 4px;
}

.identity-row.compact {
  justify-content: center;
  padding: 0;
}

.avatar-glyph {
  align-items: center;
  background: var(--surface-3);
  border: 1px solid var(--border-default);
  border-radius: var(--border-radius-full);
  color: var(--text-strong);
  display: inline-flex;
  flex: 0 0 26px;
  font-size: 10px;
  font-weight: 600;
  height: 26px;
  justify-content: center;
}

.identity-meta {
  align-items: baseline;
  display: flex;
  flex: 1;
  gap: 6px;
  justify-content: space-between;
  min-width: 0;
}

.identity-name {
  color: var(--text-strong);
  font-size: 12.5px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.role-label {
  border-radius: var(--radius-xs);
  flex-shrink: 0;
  font-size: 10.5px;
  font-weight: 500;
  padding: 1px 5px;
}

.role-admin {
  background: var(--surface-3);
  color: var(--text-strong);
}

.role-maintainer {
  background: var(--scope-internal-bg);
  color: var(--scope-internal-fg);
}

.role-member {
  background: var(--surface-3);
  color: var(--text-secondary);
}

.footer-actions {
  display: flex;
  gap: 4px;
}

.footer-actions.compact {
  align-items: center;
  flex-direction: column;
}

.footer-btn {
  align-items: center;
  background: transparent;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-xs);
  color: var(--text-secondary);
  cursor: pointer;
  display: inline-flex;
  flex: 1;
  font: inherit;
  font-size: 11.5px;
  gap: 5px;
  height: 26px;
  justify-content: center;
  padding: 0 6px;
  text-decoration: none;
  transition: background-color var(--transition-fast), color var(--transition-fast), border-color var(--transition-fast);
  white-space: nowrap;
}

.footer-actions.compact .footer-btn {
  flex: 0 0 28px;
  height: 28px;
  padding: 0;
  width: 34px;
}

.footer-btn:hover {
  background: var(--surface-3);
  border-color: var(--border-default);
  color: var(--text-strong);
}

@media (max-width: 768px) {
  .workspace-sidebar {
    display: none;
  }
}
</style>
