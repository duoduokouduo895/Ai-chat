<template>
  <aside
    v-if="visible"
    class="evidence-pane"
    aria-label="引用与原文面板"
  >
    <header class="evidence-header">
      <div class="evidence-title-group">
        <strong>引用与原文</strong>
        <span v-if="sources.length" class="count-pill mono-num">{{ sources.length }}</span>
      </div>
      <button type="button" class="icon-close-btn" aria-label="收起面板" @click="$emit('close')">
        <app-icon icon="xmark" aria-hidden="true" />
      </button>
    </header>

    <div v-if="sources.length === 0" class="evidence-empty">
      <span>暂无引用来源</span>
    </div>

    <div v-else class="evidence-split">
      <!-- 引用列表 -->
      <ul class="evidence-source-list custom-scroll">
        <li
          v-for="(src, idx) in sources"
          :key="`${src.documentId}:${src.chunkId}:${idx}`"
          class="evidence-source-row"
          :class="{
            active: activeIndex === idx + 1,
            disabled: !isSourceReadable(src)
          }"
        >
          <button
            type="button"
            class="evidence-source-btn"
            :class="{ unavailable: !isSourceReadable(src) }"
            @click="selectSource(src, idx + 1)"
          >
            <span class="src-idx mono-num">[{{ String(idx + 1).padStart(2, '0') }}]</span>
            <span class="src-info">
              <strong class="src-name">{{ isSourceReadable(src) ? (src.documentTitle || '未命名文档') : '来源不可用' }}</strong>
              <span v-if="src.knowledgeBaseName" class="src-kb">
                {{ src.knowledgeBaseName }}<template v-if="src.status === 'VERSION_RETIRED'"> · 旧版本</template>
              </span>
            </span>
          </button>
        </li>
      </ul>

      <!-- 原文阅读区 -->
      <section class="evidence-reader">
        <div v-if="activeDoc" class="reader-bar">
          <div class="reader-meta">
            <strong class="reader-filename" :title="activeDoc.fileName">{{ activeDoc.fileName }}</strong>
            <span v-if="activeDoc.fileSize" class="mono-num reader-size">{{ formatFileSize(activeDoc.fileSize) }}</span>
          </div>
          <button
            v-if="activeDoc.id"
            type="button"
            class="btn-outline btn-sm"
            @click="downloadActiveDoc"
          >
            <app-icon icon="download" aria-hidden="true" />
            <span>下载</span>
          </button>
        </div>

        <div class="reader-scroll custom-scroll">
          <p v-if="error" class="reader-error" role="alert">{{ error }}</p>
          <div v-else-if="loading" class="reader-state">加载中…</div>
          <div v-else-if="!activeDoc" class="reader-state">点击上方引用查看原文</div>
          <div v-else-if="renderedMarkdownHtml" class="reader-markdown" v-html="renderedMarkdownHtml"></div>
          <pre v-else class="reader-pre">{{ content || '暂无解析内容' }}</pre>
        </div>
      </section>
    </div>
  </aside>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import { knowledgeApiService } from '@/services/knowledgeApi.js';
import { formatFileSize } from '@/utils/knowledgeDisplay.js';
import { loadMarkdownRenderer, markdownRenderer } from '@/utils/loadMarkdownRenderer.js';

const props = defineProps({
  visible: { type: Boolean, default: false },
  sources: { type: Array, default: () => [] },
  selectedSourceIndex: { type: Number, default: null },
  inspectToken: { type: Number, default: 0 }
});

const emit = defineEmits(['close', 'select-source']);

const activeIndex = ref(null);
const activeDoc = ref(null);
const content = ref('');
const loading = ref(false);
const error = ref('');
let loadSeq = 0;

const isMarkdownDoc = computed(() => {
  const name = String(activeDoc.value?.fileName || '').toLowerCase();
  return name.endsWith('.md') || name.endsWith('.markdown');
});

const renderedMarkdownHtml = computed(() => {
  if (!isMarkdownDoc.value || !content.value || !markdownRenderer.value) return '';
  try {
    return markdownRenderer.value
      .renderSafeMarkdownBlocks(content.value, { completed: true, maxCitations: 0 })
      .join('');
  } catch {
    return '';
  }
});

const UNAVAILABLE_SOURCE_MESSAGE = '来源暂不可用，文档可能已移除或权限已变更。';

const isSourceReadable = (src) => Boolean(src && (src.available || src.status === 'VERSION_RETIRED'));

const clearReader = ({ index = null, message = '' } = {}) => {
  loadSeq += 1;
  loading.value = false;
  activeIndex.value = index;
  activeDoc.value = null;
  content.value = '';
  error.value = message;
};

const selectSource = async (src, index, { notifyParent = true } = {}) => {
  if (notifyParent && index != null && index !== props.selectedSourceIndex) {
    emit('select-source', index);
  }
  if (!isSourceReadable(src)) {
    clearReader({ index, message: UNAVAILABLE_SOURCE_MESSAGE });
    return;
  }
  const seq = ++loadSeq;
  activeIndex.value = index;
  error.value = '';
  activeDoc.value = { id: src.documentId, fileName: src.documentTitle || '未命名文档', fileSize: 0 };
  content.value = '';
  loading.value = true;
  if (String(src.documentTitle || '').toLowerCase().endsWith('.md') && !markdownRenderer.value) {
    loadMarkdownRenderer().catch(() => {});
  }
  try {
    const res = await knowledgeApiService.getDocument(src.documentId);
    if (seq !== loadSeq) return;
    activeDoc.value = res.data;
    content.value = res.data?.content || '';
    if (isMarkdownDoc.value && !markdownRenderer.value) {
      loadMarkdownRenderer().catch(() => {});
    }
  } catch {
    if (seq !== loadSeq) return;
    activeDoc.value = null;
    content.value = '';
    error.value = UNAVAILABLE_SOURCE_MESSAGE;
  } finally {
    if (seq === loadSeq) loading.value = false;
  }
};

const downloadActiveDoc = async () => {
  if (!activeDoc.value?.id) return;
  error.value = '';
  try {
    await knowledgeApiService.triggerDocumentDownload(activeDoc.value);
  } catch {
    error.value = '原文件下载失败。';
  }
};

watch(
  () => [props.visible, props.selectedSourceIndex, props.sources, props.inspectToken],
  ([visible, idx, sources], prev) => {
    const sourcesChanged = sources !== prev?.[2];
    if (!sources?.length) {
      clearReader();
      return;
    }
    if (!visible) {
      if (sourcesChanged) {
        clearReader();
      }
      return;
    }
    const targetIdx = idx && idx >= 1 && idx <= sources.length ? idx : 1;
    const src = sources[targetIdx - 1];
    if (!isSourceReadable(src)) {
      clearReader({ index: targetIdx, message: UNAVAILABLE_SOURCE_MESSAGE });
      return;
    }
    if (sourcesChanged || activeIndex.value !== targetIdx || activeDoc.value?.id !== src.documentId || error.value) {
      selectSource(src, targetIdx, { notifyParent: false });
    }
  },
  { immediate: true }
);
</script>

<style scoped>
.evidence-pane {
  background: var(--surface-1);
  border-left: 1px solid var(--border-subtle);
  display: flex;
  flex: 0 0 380px;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  width: 380px;
}

.evidence-header {
  align-items: center;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  flex: 0 0 var(--header-height);
  height: var(--header-height);
  justify-content: space-between;
  padding: 0 12px 0 14px;
}

.evidence-title-group {
  align-items: center;
  display: flex;
  gap: 8px;
}

.evidence-title-group strong {
  color: var(--text-strong);
  font-size: 13px;
  font-weight: 600;
}

.count-pill {
  background: var(--surface-3);
  border: 1px solid var(--border-default);
  border-radius: var(--border-radius-full);
  color: var(--text-secondary);
  font-size: 11px;
  padding: 1px 6px;
}

.icon-close-btn {
  align-items: center;
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  height: 28px;
  justify-content: center;
  width: 28px;
}

.icon-close-btn:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.evidence-empty {
  align-items: center;
  color: var(--text-muted);
  display: flex;
  flex: 1;
  font-size: 13px;
  justify-content: center;
  padding: 24px;
}

.evidence-split {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.evidence-source-list {
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  gap: 2px;
  list-style: none;
  margin: 0;
  max-height: 196px;
  overflow-y: auto;
  padding: 8px;
}

.evidence-source-row {
  border-radius: var(--radius-sm);
}

.evidence-source-btn {
  align-items: flex-start;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  cursor: pointer;
  display: flex;
  gap: 8px;
  padding: 7px 8px;
  text-align: left;
  transition: background-color var(--transition-fast), border-color var(--transition-fast);
  width: 100%;
}

.evidence-source-btn:hover:not(:disabled) {
  background: var(--surface-3);
  color: var(--text-strong);
}

.evidence-source-row.active .evidence-source-btn {
  background: var(--surface-4);
  border-color: var(--border-default);
  color: var(--text-strong);
}

.evidence-source-btn.unavailable {
  color: var(--text-muted);
  opacity: 0.72;
}

.src-idx {
  color: var(--link-color);
  flex-shrink: 0;
  font-size: 11px;
  margin-top: 1px;
}

.src-info {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.src-name {
  color: var(--text-strong);
  font-size: 12.5px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.src-kb {
  color: var(--text-muted);
  font-size: 11px;
}

.evidence-reader {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
}

.reader-bar {
  align-items: center;
  background: var(--surface-2);
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 8px;
  justify-content: space-between;
  padding: 8px 12px;
}

.reader-meta {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-width: 0;
}

.reader-filename {
  color: var(--text-strong);
  font-size: 12.5px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.reader-size {
  color: var(--text-muted);
  font-size: 11px;
}

.reader-scroll {
  background: var(--canvas);
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: 14px 16px 24px;
}

.reader-state {
  color: var(--text-muted);
  font-size: 12.5px;
  padding: 28px 0;
  text-align: center;
}

.reader-error {
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-sm);
  color: var(--danger-text);
  font-size: 12px;
  margin: 0;
  padding: 9px 11px;
}

.reader-pre {
  color: var(--text-primary);
  font-family: var(--font-mono);
  font-size: 12.5px;
  line-height: 1.65;
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}

.reader-markdown {
  color: var(--text-primary);
  font-size: 13.5px;
  line-height: 1.68;
  word-break: break-word;
}

.reader-markdown :deep(h1),
.reader-markdown :deep(h2),
.reader-markdown :deep(h3) {
  color: var(--text-strong);
  font-weight: 600;
  margin: 1em 0 0.5em;
}

.reader-markdown :deep(h1) { font-size: 1.2em; margin-top: 0; }
.reader-markdown :deep(h2) { border-bottom: 1px solid var(--border-subtle); font-size: 1.08em; padding-bottom: 4px; }
.reader-markdown :deep(code) {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: 3px;
  color: var(--link-color);
  font-family: var(--font-mono);
  font-size: 0.88em;
  padding: 1px 4px;
}

.reader-markdown :deep(pre) {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  overflow-x: auto;
  padding: 10px 12px;
}

.reader-markdown :deep(pre code) {
  background: transparent;
  border: 0;
  color: var(--text-primary);
  padding: 0;
}

@media (max-width: 1279px) {
  .evidence-pane {
    box-shadow: var(--shadow-lg);
    position: absolute;
    right: 0;
    top: 0;
    width: min(380px, 100vw);
    z-index: 20;
  }
}
</style>
