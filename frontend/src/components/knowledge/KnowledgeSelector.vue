<template>
  <div class="knowledge-selector-compact">
    <div ref="fieldRef" class="kb-field" :class="{ open: isOpen, 'has-selection': selectedIds.length > 0 }">
      <span v-if="firstSelected" class="kb-tag" :class="scopeClassOf(firstSelected.visibilityScope)">
        <span class="kb-scope-dot" aria-hidden="true"></span>
        <span class="kb-tag-text">{{ firstSelected.name }}</span>
        <button
          class="kb-tag-remove"
          type="button"
          :aria-label="`移除知识库 ${firstSelected.name}`"
          @click="removeKnowledgeBase(firstSelected.id)"
        >
          <app-icon icon="xmark" aria-hidden="true" />
        </button>
      </span>
      <span v-if="extraCount > 0" class="kb-tag kb-tag-more mono-num" :title="extraNames">+{{ extraCount }}</span>
      <button
        ref="triggerRef"
        class="kb-trigger"
        type="button"
        aria-haspopup="listbox"
        :aria-expanded="isOpen"
        :aria-controls="isOpen ? listId : undefined"
        :aria-label="triggerLabel"
        @click="toggle"
        @keydown="handleTriggerKeydown"
      >
        <span v-if="selectedIds.length === 0" class="kb-placeholder">选择知识库</span>
        <svg class="kb-caret" viewBox="0 0 12 12" aria-hidden="true">
          <path d="M3 4.5 6 7.5 9 4.5" fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round" />
        </svg>
      </button>
    </div>

    <Teleport to="body">
      <Transition name="kb-pop">
        <div
          v-if="isOpen"
          ref="panelRef"
          class="kb-panel"
          :class="`placement-${placement}`"
          :style="panelStyle"
          @focusout="handleFocusOut"
        >
          <div
            v-if="flatOptions.length > 0"
            :id="listId"
            ref="listRef"
            class="kb-list custom-scroll"
            role="listbox"
            aria-multiselectable="true"
            aria-label="按可见范围分组的知识库"
            tabindex="-1"
            :aria-activedescendant="activeIndex >= 0 ? optionId(activeIndex) : undefined"
            @keydown="handleListKeydown"
          >
            <div v-for="group in groupedKnowledgeBases" :key="group.scope" class="kb-group">
              <div class="kb-group-heading">
                <span class="scope-pill" :class="group.pillClass">{{ group.label }}</span>
                <span class="mono-num group-count">{{ group.items.length }}</span>
              </div>
              <div
                v-for="item in group.items"
                :id="optionId(item._flatIndex)"
                :key="item.id"
                class="kb-option"
                :class="{ active: item._flatIndex === activeIndex, selected: isSelected(item.id) }"
                role="option"
                :aria-selected="isSelected(item.id)"
                @click="toggleOption(item.id)"
                @mousemove="activeIndex = item._flatIndex"
              >
                <span class="kb-check" aria-hidden="true">
                  <svg v-if="isSelected(item.id)" viewBox="0 0 12 12">
                    <path d="M2.5 6.2 5 8.5 9.5 3.5" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" />
                  </svg>
                </span>
                <span class="kb-name">{{ item.name }}</span>
                <span class="kb-info mono-num">{{ item.documentCount || 0 }} 篇</span>
              </div>
            </div>
          </div>
          <div
            v-else
            :id="listId"
            ref="listRef"
            class="knowledge-empty"
            tabindex="-1"
            @keydown="handleListKeydown"
          >
            {{ loading ? '加载中…' : (isGuest ? '登录后可选团队知识库' : '暂无可用知识库') }}
          </div>
        </div>
      </Transition>
    </Teleport>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue';
import { knowledgeApiService } from '@/services/knowledgeApi';
import { getApiErrorMessage } from '@/services/apiErrorService';
import { notify } from '@/services/feedback.mjs';
import { getAuthReadyPromise, getSessionEpoch, reactiveSession } from '@/services/authSessionService.js';

const props = defineProps({
  modelValue: { type: Array, default: () => [] }
});

const emit = defineEmits(['update:modelValue', 'mode-change', 'selection-meta']);

const PANEL_MAX_HEIGHT = 290;
const PANEL_GAP = 6;
const VIEWPORT_MARGIN = 8;

const SCOPE_GROUPS = [
  { scope: 'TEAM_ALL', label: '团队手册', pillClass: 'scope-team' },
  { scope: 'MAINTAINER_ONLY', label: '内部排障笔记', pillClass: 'scope-internal' },
  { scope: 'PRIVATE', label: '个人私有', pillClass: 'scope-private' }
];

const listId = `kb-list-${useId()}`;
const optionId = (index) => `${listId}-opt-${index}`;

const fieldRef = ref(null);
const triggerRef = ref(null);
const panelRef = ref(null);
const listRef = ref(null);

const selectedIds = ref([]);
const knowledgeBases = ref([]);
const loading = ref(false);
const isGuest = computed(() => reactiveSession.isGuest);
const isOpen = ref(false);
const activeIndex = ref(-1);
const placement = ref('bottom');
const panelStyle = ref({});

const normalizeScope = (kb) => {
  if (kb?.visibilityScope) return kb.visibilityScope;
  return kb?.isPublic ? 'TEAM_ALL' : 'PRIVATE';
};

const scopeClassOf = (scope) => {
  if (scope === 'TEAM_ALL') return 'is-team';
  if (scope === 'MAINTAINER_ONLY') return 'is-internal';
  return 'is-private';
};

const groupedKnowledgeBases = computed(() => {
  const buckets = {
    TEAM_ALL: [],
    MAINTAINER_ONLY: [],
    PRIVATE: []
  };
  for (const kb of knowledgeBases.value) {
    const scope = normalizeScope(kb);
    if (buckets[scope]) {
      buckets[scope].push(kb);
    } else {
      buckets.PRIVATE.push(kb);
    }
  }
  let flatIdx = 0;
  return SCOPE_GROUPS
    .map((meta) => ({
      ...meta,
      items: buckets[meta.scope].map((kb) => ({ ...kb, _flatIndex: flatIdx++ }))
    }))
    .filter((group) => group.items.length > 0);
});

const flatOptions = computed(() => groupedKnowledgeBases.value.flatMap((group) => group.items));

watch(() => props.modelValue, (value) => {
  selectedIds.value = [...(value || [])];
}, { immediate: true });

const findKnowledgeBase = (id) => knowledgeBases.value.find((kb) => kb.id === id);
const nameOf = (id) => findKnowledgeBase(id)?.name || `知识库 ${id}`;

const selectedObjects = computed(() => selectedIds.value.map((id) => {
  const kb = findKnowledgeBase(id);
  return {
    id,
    name: kb?.name || `知识库 ${id}`,
    visibilityScope: normalizeScope(kb)
  };
}));

watch(selectedObjects, (items) => {
  emit('selection-meta', items);
}, { immediate: true });

const firstSelected = computed(() => selectedObjects.value[0] || null);
const extraCount = computed(() => Math.max(0, selectedIds.value.length - 1));
const extraNames = computed(() => selectedIds.value.slice(1).map(nameOf).join('、'));
const triggerLabel = computed(() => (
  selectedIds.value.length === 0
    ? '选择知识库'
    : `选择知识库，已选 ${selectedIds.value.length} 个`
));

const isSelected = (id) => selectedIds.value.includes(id);

const emitChange = () => {
  emit('update:modelValue', [...selectedIds.value]);
  emit('mode-change', selectedIds.value.length > 0 ? 'rag' : 'normal');
};

const toggleOption = (id) => {
  selectedIds.value = isSelected(id)
    ? selectedIds.value.filter((item) => item !== id)
    : [...selectedIds.value, id];
  emitChange();
};

const removeKnowledgeBase = (id) => {
  selectedIds.value = selectedIds.value.filter((item) => item !== id);
  emitChange();
};

const updatePosition = () => {
  const field = fieldRef.value;
  if (!field) return;
  const rect = field.getBoundingClientRect();
  const viewportWidth = window.innerWidth;
  const viewportHeight = window.innerHeight;
  const width = Math.min(Math.max(rect.width, 280), viewportWidth - VIEWPORT_MARGIN * 2);
  const left = Math.min(Math.max(rect.left, VIEWPORT_MARGIN), viewportWidth - width - VIEWPORT_MARGIN);
  const spaceBelow = viewportHeight - rect.bottom - PANEL_GAP - VIEWPORT_MARGIN;
  const spaceAbove = rect.top - PANEL_GAP - VIEWPORT_MARGIN;
  const openUp = spaceBelow < Math.min(PANEL_MAX_HEIGHT, 200) && spaceAbove > spaceBelow;

  placement.value = openUp ? 'top' : 'bottom';
  panelStyle.value = {
    left: `${left}px`,
    width: `${width}px`,
    maxHeight: `${Math.min(PANEL_MAX_HEIGHT, openUp ? spaceAbove : spaceBelow)}px`,
    ...(openUp
      ? { bottom: `${viewportHeight - rect.top + PANEL_GAP}px` }
      : { top: `${rect.bottom + PANEL_GAP}px` })
  };
};

const scrollActiveIntoView = () => {
  nextTick(() => {
    if (activeIndex.value < 0) return;
    document.getElementById(optionId(activeIndex.value))?.scrollIntoView({ block: 'nearest' });
  });
};

const handleOutsidePointer = (event) => {
  const target = event.target;
  if (fieldRef.value?.contains(target) || panelRef.value?.contains(target)) return;
  close({ restoreFocus: false });
};

const handleFocusOut = (event) => {
  const next = event.relatedTarget;
  if (!next || fieldRef.value?.contains(next) || panelRef.value?.contains(next)) return;
  close({ restoreFocus: false });
};

const addListeners = () => {
  document.addEventListener('pointerdown', handleOutsidePointer, true);
  window.addEventListener('resize', updatePosition);
  window.addEventListener('scroll', updatePosition, true);
};

const removeListeners = () => {
  document.removeEventListener('pointerdown', handleOutsidePointer, true);
  window.removeEventListener('resize', updatePosition);
  window.removeEventListener('scroll', updatePosition, true);
};

const open = async () => {
  if (isOpen.value) return;
  updatePosition();
  const firstSelectedIndex = flatOptions.value.findIndex((kb) => isSelected(kb.id));
  activeIndex.value = flatOptions.value.length > 0 ? Math.max(0, firstSelectedIndex) : -1;
  isOpen.value = true;
  addListeners();
  await nextTick();
  listRef.value?.focus({ preventScroll: true });
  scrollActiveIntoView();
};

function close({ restoreFocus = true } = {}) {
  if (!isOpen.value) return;
  isOpen.value = false;
  removeListeners();
  if (restoreFocus) triggerRef.value?.focus({ preventScroll: true });
}

const toggle = () => {
  if (isOpen.value) close();
  else open();
};

const handleTriggerKeydown = (event) => {
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault();
    open();
  }
};

const moveActive = (delta) => {
  const count = flatOptions.value.length;
  if (count === 0) return;
  activeIndex.value = (activeIndex.value + delta + count) % count;
  scrollActiveIntoView();
};

const handleListKeydown = (event) => {
  const count = flatOptions.value.length;
  switch (event.key) {
    case 'ArrowDown':
      event.preventDefault();
      moveActive(1);
      break;
    case 'ArrowUp':
      event.preventDefault();
      moveActive(-1);
      break;
    case 'Home':
      event.preventDefault();
      if (count) { activeIndex.value = 0; scrollActiveIntoView(); }
      break;
    case 'End':
      event.preventDefault();
      if (count) { activeIndex.value = count - 1; scrollActiveIntoView(); }
      break;
    case 'Enter':
    case ' ':
      event.preventDefault();
      if (activeIndex.value >= 0) toggleOption(flatOptions.value[activeIndex.value].id);
      break;
    case 'Escape':
    case 'Tab':
      event.preventDefault();
      close();
      break;
    default:
      break;
  }
};

let knowledgeLoadSeq = 0;
let disposed = false;

const loadKnowledgeBases = async () => {
  const sequence = ++knowledgeLoadSeq;
  const epoch = getSessionEpoch();
  loading.value = true;
  try {
    const ready = await getAuthReadyPromise();
    if (disposed || sequence !== knowledgeLoadSeq || epoch !== getSessionEpoch()) return;
    if (!ready || !reactiveSession.isLoggedIn || isGuest.value) {
      knowledgeBases.value = [];
      return;
    }
    const response = await knowledgeApiService.getKnowledgeBases();
    if (disposed || sequence !== knowledgeLoadSeq || epoch !== getSessionEpoch()) return;
    knowledgeBases.value = Array.isArray(response.data) ? response.data : [];
  } catch (error) {
    if (disposed || sequence !== knowledgeLoadSeq || epoch !== getSessionEpoch()) return;
    notify.error(getApiErrorMessage(error, '加载知识库列表失败'));
  } finally {
    if (!disposed && sequence === knowledgeLoadSeq) loading.value = false;
  }
};

onMounted(loadKnowledgeBases);

watch(() => reactiveSession.epoch, () => {
  knowledgeLoadSeq++;
  knowledgeBases.value = [];
  loading.value = false;
  if (reactiveSession.isLoggedIn && !isGuest.value) {
    loadKnowledgeBases();
  }
});

onBeforeUnmount(() => {
  disposed = true;
  knowledgeLoadSeq++;
  removeListeners();
});
</script>

<style scoped>
.knowledge-selector-compact {
  align-items: center;
  display: flex;
}

.kb-field {
  align-items: center;
  background: var(--surface-1);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  display: flex;
  gap: 4px;
  min-height: 30px;
  padding: 2px 6px;
  transition: background-color var(--transition-fast), border-color var(--transition-fast);
  width: 190px;
}

.kb-field:hover,
.kb-field.open,
.kb-field:focus-within {
  background: var(--surface-3);
  border-color: var(--border-default);
}

.kb-field.has-selection {
  border-color: var(--border-default);
}

.kb-tag {
  align-items: center;
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: 3px;
  color: var(--text-primary);
  display: inline-flex;
  flex: 0 1 auto;
  font-size: 11.5px;
  gap: 4px;
  height: 22px;
  min-width: 0;
  padding: 0 2px 0 6px;
}

.kb-tag.is-team {
  background: var(--scope-team-bg);
  border-color: var(--scope-team-border);
  color: var(--scope-team-fg);
}

.kb-tag.is-internal {
  background: var(--scope-internal-bg);
  border-color: var(--scope-internal-border);
  color: var(--scope-internal-fg);
}

.kb-scope-dot {
  background: currentColor;
  border-radius: 50%;
  flex: 0 0 5px;
  height: 5px;
  width: 5px;
}

.kb-tag-more {
  flex: 0 0 auto;
  padding: 0 5px;
}

.kb-tag-text {
  max-width: 82px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-tag-remove {
  align-items: center;
  background: transparent;
  border: 0;
  border-radius: 2px;
  color: inherit;
  cursor: pointer;
  display: inline-flex;
  font-size: 9px;
  height: 16px;
  justify-content: center;
  opacity: 0.72;
  width: 16px;
}

.kb-tag-remove:hover {
  opacity: 1;
}

.kb-trigger {
  align-items: center;
  align-self: stretch;
  background: transparent;
  border: 0;
  color: var(--text-secondary);
  cursor: pointer;
  display: flex;
  flex: 1 1 auto;
  font: inherit;
  font-size: var(--font-size-xs);
  gap: 6px;
  justify-content: space-between;
  min-width: 18px;
  padding: 0 2px;
}

.kb-trigger:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.kb-placeholder {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-caret {
  color: var(--text-muted);
  flex: 0 0 12px;
  height: 12px;
  margin-left: auto;
  transition: transform var(--transition-fast);
  width: 12px;
}

.kb-field.open .kb-caret {
  transform: rotate(180deg);
}

.kb-panel {
  background: var(--surface-1);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  overflow: hidden;
  position: fixed;
  z-index: var(--z-dropdown);
}

.kb-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  outline: none;
  overflow-y: auto;
  padding: 8px;
}

.kb-group {
  display: flex;
  flex-direction: column;
  gap: 2px;
}

.kb-group-heading {
  align-items: center;
  display: flex;
  justify-content: space-between;
  padding: 2px 4px 4px;
}

.group-count {
  color: var(--text-muted);
  font-size: 11px;
}

.kb-option {
  align-items: center;
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  cursor: pointer;
  display: flex;
  font-size: var(--font-size-sm);
  gap: 8px;
  min-height: 32px;
  padding: 0 8px 0 6px;
}

.kb-option.active {
  background: var(--surface-3);
  color: var(--text-strong);
}

.kb-option.selected {
  color: var(--text-strong);
  font-weight: 600;
}

.kb-check {
  color: var(--accent);
  flex: 0 0 14px;
  height: 14px;
  width: 14px;
}

.kb-check svg {
  display: block;
  height: 14px;
  width: 14px;
}

.kb-name {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kb-info {
  color: var(--text-muted);
  flex: 0 0 auto;
  font-size: 11px;
  font-weight: 400;
}

.knowledge-empty {
  color: var(--text-muted);
  font-size: var(--font-size-xs);
  outline: none;
  padding: 18px;
  text-align: center;
}

.kb-pop-enter-active {
  transition: opacity 140ms linear, transform 180ms cubic-bezier(0.22, 1, 0.36, 1);
}

.kb-pop-leave-active {
  transition: opacity 100ms linear;
}

.kb-pop-enter-from,
.kb-pop-leave-to {
  opacity: 0;
}

.kb-pop-enter-from.placement-bottom {
  transform: translateY(-4px);
}

.kb-pop-enter-from.placement-top {
  transform: translateY(4px);
}

@media (max-width: 768px) {
  .knowledge-selector-compact,
  .kb-field {
    width: 100%;
  }
}
</style>
