<template>
  <Teleport to="body">
    <Transition name="reader-drawer">
      <div v-if="visible" class="reader-layer" @click.self="$emit('close')">
        <aside
          ref="dialogRef"
          class="reader-drawer"
          role="dialog"
          aria-modal="true"
          aria-labelledby="doc-reader-title"
          tabindex="-1"
        >
          <header class="reader-header">
            <div class="reader-title-group">
              <div v-if="scopeLabel || knowledgeBaseName" class="reader-kicker-row">
                <span v-if="scopeLabel" class="scope-pill" :class="scopeClass">{{ scopeLabel }}</span>
                <span v-if="knowledgeBaseName" class="kb-tag">{{ knowledgeBaseName }}</span>
              </div>
              <h2 id="doc-reader-title" class="reader-title">{{ document?.fileName || '未命名文档' }}</h2>
            </div>
            <button
              ref="closeButtonRef"
              type="button"
              class="reader-close"
              aria-label="关闭阅读抽屉"
              @click="$emit('close')"
            >
              <app-icon icon="xmark" aria-hidden="true" />
            </button>
          </header>

          <div class="reader-meta-bar">
            <div class="meta-items">
              <span v-if="document?.fileSize" class="mono-num">{{ formatFileSize(document.fileSize) }}</span>
              <span v-if="document?.parseStatus" class="status-chip" :class="parseStatusInfo.className">
                {{ parseStatusInfo.label }}
              </span>
            </div>
            <button
              v-if="document?.id"
              type="button"
              class="download-btn"
              @click="$emit('download', document)"
            >
              <app-icon icon="download" aria-hidden="true" />
              <span>下载</span>
            </button>
          </div>

          <div class="reader-body custom-scroll">
            <StateBlock
              v-if="loading"
              type="loading"
              title="加载中…"
            />
            <div v-else-if="renderedMarkdownHtml" class="reader-markdown" v-html="renderedMarkdownHtml"></div>
            <pre v-else class="reader-pre">{{ content || '文档内容为空或尚未解析完成。' }}</pre>
          </div>
        </aside>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup>
import { computed, ref, toRef, watch } from 'vue';
import { useModalDialog } from '@/composables/useModalDialog.js';
import { formatFileSize, getParseStatus } from '@/utils/knowledgeDisplay.js';
import { loadMarkdownRenderer, markdownRenderer } from '@/utils/loadMarkdownRenderer.js';
import StateBlock from '../common/StateBlock.vue';

const props = defineProps({
  visible: { type: Boolean, default: false },
  document: { type: Object, default: null },
  content: { type: String, default: '' },
  loading: { type: Boolean, default: false },
  knowledgeBaseName: { type: String, default: '' },
  visibilityScope: { type: String, default: '' }
});

const emit = defineEmits(['close', 'download']);
const dialogRef = ref(null);
const closeButtonRef = ref(null);

useModalDialog({
  isOpen: toRef(props, 'visible'),
  dialogRef,
  initialFocusRef: closeButtonRef,
  onClose: () => emit('close')
});

const parseStatusInfo = computed(() => getParseStatus(props.document?.parseStatus));

const scopeLabel = computed(() => {
  if (props.visibilityScope === 'TEAM_ALL') return '团队手册';
  if (props.visibilityScope === 'MAINTAINER_ONLY') return '内部排障笔记';
  if (props.visibilityScope === 'PRIVATE') return '个人私有';
  return '';
});

const scopeClass = computed(() => {
  if (props.visibilityScope === 'TEAM_ALL') return 'scope-team';
  if (props.visibilityScope === 'MAINTAINER_ONLY') return 'scope-internal';
  if (props.visibilityScope === 'PRIVATE') return 'scope-private';
  return '';
});

const isMarkdownDoc = computed(() => {
  const name = String(props.document?.fileName || '').toLowerCase();
  return name.endsWith('.md') || name.endsWith('.markdown');
});

watch(
  () => [props.visible, isMarkdownDoc.value],
  ([visible, isMd]) => {
    if (visible && isMd && !markdownRenderer.value) {
      loadMarkdownRenderer().catch(() => {});
    }
  },
  { immediate: true }
);

const renderedMarkdownHtml = computed(() => {
  if (!isMarkdownDoc.value || !props.content || !markdownRenderer.value) {
    return '';
  }
  try {
    const blocks = markdownRenderer.value.renderSafeMarkdownBlocks(props.content, {
      completed: true,
      maxCitations: 0
    });
    return blocks.join('');
  } catch {
    return '';
  }
});
</script>

<style scoped>
.reader-layer {
  background: rgba(9, 9, 11, 0.65);
  display: flex;
  inset: 0;
  justify-content: flex-end;
  position: fixed;
  z-index: var(--z-drawer);
}

.reader-drawer {
  background: var(--surface-1);
  border-left: 1px solid var(--border-default);
  box-shadow: var(--shadow-lg);
  color: var(--text-primary);
  display: flex;
  flex-direction: column;
  height: 100%;
  max-width: 100vw;
  outline: none;
  width: 480px;
}

.reader-header {
  align-items: flex-start;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 12px;
  justify-content: space-between;
  padding: 14px 16px;
}

.reader-title-group {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
}

.reader-kicker-row {
  align-items: center;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.reader-kicker {
  color: var(--text-muted);
  font-size: 11px;
  letter-spacing: 0.04em;
}

.kb-tag {
  color: var(--text-secondary);
  font-size: 11px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.reader-title {
  color: var(--text-strong);
  font-size: 15px;
  font-weight: 600;
  line-height: 1.35;
  margin: 0;
  overflow-wrap: anywhere;
}

.reader-close {
  align-items: center;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  flex: 0 0 32px;
  height: 32px;
  justify-content: center;
  transition: background-color var(--transition-fast), color var(--transition-fast);
}

.reader-close:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.reader-close:focus-visible {
  outline: 2px solid var(--accent);
  outline-offset: 2px;
}

.reader-meta-bar {
  align-items: center;
  background: var(--surface-2);
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 10px;
  justify-content: space-between;
  padding: 8px 16px;
}

.meta-items {
  align-items: center;
  color: var(--text-muted);
  display: flex;
  font-size: 12px;
  gap: 8px;
}

.status-chip {
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  font-size: 11px;
  padding: 1px 6px;
}

.status-chip.completed,
.status-chip.status-completed {
  background: var(--success-bg);
  border-color: var(--success-border);
  color: var(--success-text);
}

.status-chip.failed,
.status-chip.status-failed {
  background: var(--danger-bg);
  border-color: var(--danger-border);
  color: var(--danger-text);
}

.download-btn {
  align-items: center;
  background: transparent;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  color: var(--text-primary);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: 12px;
  gap: 6px;
  min-height: 28px;
  padding: 0 10px;
  transition: background-color var(--transition-fast), border-color var(--transition-fast), color var(--transition-fast);
}

.download-btn:hover {
  background: var(--accent-soft);
  border-color: var(--accent-border);
  color: var(--text-accent);
}

.reader-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 18px 20px 28px;
}

.reader-pre {
  color: var(--text-primary);
  font-family: var(--font-mono);
  font-size: 13px;
  line-height: 1.7;
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}

.reader-markdown {
  color: var(--text-primary);
  font-size: 14px;
  line-height: 1.72;
  max-width: 70ch;
  word-break: break-word;
}

.reader-markdown :deep(h1),
.reader-markdown :deep(h2),
.reader-markdown :deep(h3) {
  color: var(--text-strong);
  font-weight: 600;
  line-height: 1.35;
  margin: 1.2em 0 0.6em;
}

.reader-markdown :deep(h1) { font-size: 1.25em; margin-top: 0; }
.reader-markdown :deep(h2) { font-size: 1.12em; border-bottom: 1px solid var(--border-subtle); padding-bottom: 4px; }
.reader-markdown :deep(h3) { font-size: 1em; }

.reader-markdown :deep(p) {
  margin: 0 0 0.9em;
}

.reader-markdown :deep(ul),
.reader-markdown :deep(ol) {
  margin: 0 0 0.9em;
  padding-left: 1.6em;
}

.reader-markdown :deep(code) {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: 3px;
  color: var(--text-accent);
  font-family: var(--font-mono);
  font-size: 0.88em;
  padding: 1px 5px;
}

.reader-markdown :deep(pre) {
  background: var(--canvas);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  margin: 0.9em 0;
  overflow-x: auto;
  padding: 12px;
}

.reader-markdown :deep(pre code) {
  background: transparent;
  border: 0;
  color: var(--text-primary);
  padding: 0;
}

.reader-drawer-enter-active {
  transition: opacity 180ms linear;
}

.reader-drawer-enter-active .reader-drawer {
  transition: transform 220ms cubic-bezier(0.22, 1, 0.36, 1);
}

.reader-drawer-leave-active {
  transition: opacity 150ms linear;
}

.reader-drawer-leave-active .reader-drawer {
  transition: transform 180ms cubic-bezier(0.4, 0, 1, 1);
}

.reader-drawer-enter-from,
.reader-drawer-leave-to {
  opacity: 0;
}

.reader-drawer-enter-from .reader-drawer,
.reader-drawer-leave-to .reader-drawer {
  transform: translateX(100%);
}

@media (max-width: 768px) {
  .reader-drawer {
    width: 100vw;
  }
}
</style>
