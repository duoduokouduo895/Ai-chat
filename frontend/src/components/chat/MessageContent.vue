<template>
  <div v-if="plain" class="message-content plain-message-content">{{ text }}</div>
  <div v-else ref="contentRef" class="message-content" :class="{ 'is-streaming': !completed }">
    <template v-if="renderedBlocks">
      <div v-for="(html, index) in renderedBlocks" :key="index" class="md-block" v-html="html"></div>
      <span v-if="!completed && renderedBlocks.length === 0" class="stream-caret" aria-hidden="true"></span>
    </template>
    <!-- 渲染器尚未加载完成时先显示纯文本，加载后自动替换为 Markdown -->
    <div v-else class="md-fallback">{{ text }}<span v-if="!completed" class="stream-caret" aria-hidden="true"></span></div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { loadMarkdownRenderer, markdownRenderer } from '@/utils/loadMarkdownRenderer.js';

const props = defineProps({
  text: {
    type: String,
    required: true
  },
  plain: {
    type: Boolean,
    default: false
  },
  completed: {
    type: Boolean,
    default: true
  },
  maxCitations: {
    type: Number,
    default: 0
  }
});

const emit = defineEmits(['select-citation']);

const contentRef = ref(null);

if (!props.plain && !markdownRenderer.value) {
  loadMarkdownRenderer().catch(() => {});
}

// 在最后一个可见文本节点后插入光标，让光标跟随正文（包括未闭合的代码块）
function appendCaret(html) {
  const template = document.createElement('template');
  template.innerHTML = html;
  const walker = document.createTreeWalker(template.content, NodeFilter.SHOW_TEXT);
  let lastText = null;
  while (walker.nextNode()) {
    const node = walker.currentNode;
    if (node.nodeValue.trim() && !node.parentElement?.closest('.code-header')) {
      lastText = node;
    }
  }
  const caret = document.createElement('span');
  caret.className = 'stream-caret';
  caret.setAttribute('aria-hidden', 'true');
  if (lastText) {
    lastText.nodeValue = lastText.nodeValue.replace(/\s+$/, '');
    lastText.after(caret);
  } else {
    template.content.append(caret);
  }
  return template.innerHTML;
}

// 已完成的块字符串不变，Vue 不会重写它们的 innerHTML，选区和复制按钮状态得以保留
const renderedBlocks = computed(() => {
  const renderer = markdownRenderer.value;
  if (!renderer) {
    return null;
  }
  if (!props.text) {
    return [];
  }

  const blocks = renderer.renderSafeMarkdownBlocks(props.text, {
    completed: props.completed,
    maxCitations: props.maxCitations
  });
  if (!props.completed && blocks.length > 0) {
    blocks[blocks.length - 1] = appendCaret(blocks[blocks.length - 1]);
  }
  return blocks;
});

async function handleContentClick(event) {
  const citationButton = event.target.closest('[data-citation-index]');
  if (citationButton && contentRef.value?.contains(citationButton)) {
    const index = Number(citationButton.dataset.citationIndex);
    if (Number.isInteger(index) && index > 0) {
      emit('select-citation', index);
    }
    return;
  }

  const button = event.target.closest('[data-copy-code="true"]');
  if (!button || !contentRef.value?.contains(button)) {
    return;
  }

  const code = button.closest('.code-container')?.querySelector('pre code');
  if (!code) {
    return;
  }

  await navigator.clipboard.writeText(code.innerText);
  button.innerText = '已复制';
  window.setTimeout(() => {
    button.innerText = '复制';
  }, 2000);
}

onMounted(() => {
  contentRef.value?.addEventListener('click', handleContentClick);
});

onBeforeUnmount(() => {
  contentRef.value?.removeEventListener('click', handleContentClick);
});
</script>

<style scoped>
.message-content {
  word-wrap: break-word;
  line-height: 1.7;
  font-size: var(--font-size-base);
  color: var(--text-primary);
  overflow-wrap: break-word;
  hyphens: auto;
  user-select: text;
}

.md-block {
  display: contents;
}

.md-fallback {
  white-space: pre-wrap;
}

.message-content :deep(.stream-caret) {
  animation: caretBlink 1s steps(1, end) infinite;
  background: var(--text-primary);
  display: inline-block;
  height: 1.1em;
  margin-left: 2px;
  vertical-align: text-bottom;
  width: 0.5em;
}

@keyframes caretBlink {
  0%, 100% { opacity: 1; }
  50% { opacity: 0; }
}

@media (prefers-reduced-motion: reduce) {
  .message-content :deep(.stream-caret) {
    animation: none;
  }
}

.plain-message-content {
  white-space: pre-wrap;
}

.message-content :deep(p) {
  margin-bottom: 1rem;
}

.md-block:last-child > :deep(:last-child) {
  margin-bottom: 0;
}

.message-content :deep(h1, h2, h3, h4, h5) {
  margin-top: 1.5em;
  margin-bottom: 0.8em;
  font-weight: 600;
  line-height: 1.3;
}

.message-content :deep(h3) {
  font-size: 1.25em;
}

.message-content :deep(ul),
.message-content :deep(ol) {
  padding-left: 2em;
  margin-bottom: 1rem;
}

.message-content :deep(li) {
  margin-bottom: 0.4em;
}

.message-content :deep(blockquote) {
  margin: 1em 0;
  padding: 0.25em 1em;
  border: 1px solid var(--border-light);
  background-color: var(--bg-secondary);
  color: var(--text-secondary);
}

.message-content :deep(strong) {
  font-weight: 600;
}

.message-content :deep(em) {
  font-style: italic;
}

.message-content :deep(table) {
  width: 100%;
  border-collapse: collapse;
  margin: 1em 0;
  display: block;
  overflow-x: auto;
}

.message-content :deep(th),
.message-content :deep(td) {
  border: 1px solid var(--border-light);
  padding: 0.6em 1em;
}

.message-content :deep(th) {
  background-color: var(--bg-secondary);
  font-weight: 600;
}

.message-content :deep(code) {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  color: var(--text-accent);
  padding: 0.15em 0.4em;
  border-radius: var(--radius-sm);
  font-size: 0.875em;
  font-family: var(--font-mono);
}

.message-content :deep(pre) {
  margin: 1em 0;
  padding: 0;
  background: var(--surface-1);
  border-radius: var(--radius-md);
  color: var(--text-primary);
}

.message-content :deep(.code-container pre) {
  margin: 0;
  border-radius: 0;
}

.message-content :deep(.code-container) {
  margin: 1em 0;
  border-radius: var(--radius-md);
  overflow: hidden;
  background: var(--surface-1);
  border: 1px solid var(--border-subtle);
}

.message-content :deep(.code-header) {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 6px 12px;
  background: var(--surface-2);
  border-bottom: 1px solid var(--border-subtle);
  color: var(--text-muted);
  font-family: var(--font-mono);
  font-size: 11.5px;
}

.message-content :deep(.code-language) {
  font-weight: 600;
  text-transform: uppercase;
}

.message-content :deep(.copy-btn) {
  background: var(--surface-3);
  color: var(--text-primary);
  border: 1px solid var(--border-subtle);
  padding: 3px 8px;
  border-radius: var(--radius-sm);
  cursor: pointer;
  font-size: 11.5px;
  transition: background-color var(--transition-fast), color var(--transition-fast);
}

.message-content :deep(.copy-btn:hover) {
  background: var(--surface-hover);
  color: var(--text-strong);
}

.message-content :deep(pre code),
.message-content :deep(pre code.hljs) {
  padding: 12px 14px !important;
  font-family: var(--font-mono);
  font-size: 13px;
  line-height: 1.55;
  display: block;
  overflow-x: auto;
  max-height: 500px;
  background: transparent !important;
  border: 0 !important;
  color: inherit !important;
}

.message-content :deep(.citation-badge) {
  background: var(--info-bg);
  border: 1px solid var(--info-border);
  border-radius: 3px;
  color: var(--link-color);
  cursor: pointer;
  display: inline-block;
  font-family: var(--font-mono);
  font-size: 0.78em;
  font-weight: 600;
  line-height: 1.25;
  margin: 0 2px;
  padding: 0 4px;
  vertical-align: super;
}

.message-content :deep(.citation-badge:hover) {
  background: var(--link-color);
  color: var(--canvas);
}

.message-content :deep(.citation-badge:focus-visible) {
  outline: 2px solid var(--text-primary);
  outline-offset: 2px;
}

.message-content::selection,
.message-content :deep(::selection) {
  background-color: var(--text-primary);
  color: var(--canvas);
}
</style>
