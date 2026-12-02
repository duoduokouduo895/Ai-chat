<template>
  <Teleport to="body">
    <Transition name="pub-drawer">
      <div
        v-if="visible"
        class="kb-pub-backdrop"
        role="dialog"
        aria-modal="true"
        aria-label="整理为知识条目"
        @click.self="$emit('close')"
      >
        <aside class="kb-pub-drawer">
          <header class="kb-pub-header">
            <div class="header-title-row">
              <h3>发布到知识库</h3>
              <span class="ticket-ref mono-num">{{ ticketNo || `#${ticketId}` }}</span>
            </div>
            <button class="close-btn" type="button" aria-label="关闭" @click="$emit('close')">
              <app-icon icon="xmark" aria-hidden="true" />
            </button>
          </header>

          <div v-if="loadingKbs" class="drawer-state">加载中…</div>
          <div v-else-if="kbError" class="drawer-error-box">{{ kbError }}</div>
          <div v-else-if="writableKbs.length === 0" class="drawer-state">
            暂无可写入的知识库
          </div>

          <form v-else class="kb-pub-form custom-scroll" @submit.prevent="handlePublish">
            <!-- 第一步：目标知识库分组单选卡片 -->
            <section class="step-section">
              <div class="step-heading">
                <span class="step-index mono-num">01</span>
                <strong>目标知识库</strong>
              </div>

              <div class="kb-radio-grid" role="radiogroup" aria-label="目标知识库">
                <label
                  v-for="kb in writableKbs"
                  :key="kb.id"
                  class="kb-radio-card"
                  :class="[
                    scopeCardClass(kb),
                    { selected: Number(selectedKbId) === Number(kb.id) }
                  ]"
                >
                  <input
                    v-model="selectedKbId"
                    type="radio"
                    name="targetKb"
                    :value="kb.id"
                    @change="loadPreview"
                  />
                  <div class="kb-radio-top">
                    <span class="scope-pill" :class="scopePillClass(kb)">{{ scopeLabel(kb) }}</span>
                    <span class="mono-num kb-doc-count">{{ kb.documentCount || 0 }}</span>
                  </div>
                  <strong class="kb-radio-name">{{ kb.name }}</strong>
                </label>
              </div>

              <div
                v-if="previewScope"
                class="scope-banner"
                :class="previewScope === 'MAINTAINER_ONLY' ? 'is-internal' : previewScope === 'TEAM_ALL' ? 'is-team' : 'is-private'"
              >
                <template v-if="previewScope === 'MAINTAINER_ONLY'">
                  内部排障笔记 · 含内部备注，仅维护者可见
                </template>
                <template v-else-if="previewScope === 'TEAM_ALL'">
                  团队手册 · 已排除内部备注，全员可见
                </template>
                <template v-else>
                  个人私有 · 已排除内部备注，仅本人可见
                </template>
              </div>
            </section>

            <!-- 第二步：编辑 / 预览 Markdown -->
            <section class="step-section">
              <div class="step-heading">
                <span class="step-index mono-num">02</span>
                <strong>编辑正文</strong>
                <div v-if="previewReady" class="editor-tabs" role="tablist">
                  <button
                    type="button"
                    class="editor-tab"
                    :class="{ active: editorTab === 'edit' }"
                    @click="editorTab = 'edit'"
                  >
                    编辑
                  </button>
                  <button
                    type="button"
                    class="editor-tab"
                    :class="{ active: editorTab === 'preview' }"
                    @click="switchToPreviewTab"
                  >
                    预览
                  </button>
                </div>
              </div>

              <div v-if="loadingPreview" class="drawer-state compact">生成草稿中…</div>
              <div v-else-if="previewError" class="drawer-error-row">
                <span>{{ previewError }}</span>
                <button type="button" class="btn-outline btn-sm" @click="loadPreview">重试</button>
              </div>

              <template v-else-if="previewReady">
                <label class="field">
                  <span>标题 *</span>
                  <input
                    v-model.trim="form.title"
                    type="text"
                    maxlength="200"
                    required
                    placeholder="文档标题"
                  />
                </label>

                <div v-if="editorTab === 'edit'" class="field">
                  <span>Markdown *</span>
                  <textarea
                    v-model="form.markdownContent"
                    rows="14"
                    maxlength="50000"
                    required
                    class="markdown-editor"
                    placeholder="编辑 Markdown 正文…"
                  />
                </div>

                <div v-else class="markdown-preview custom-scroll">
                  <div v-if="renderedPreviewHtml" class="preview-prose" v-html="renderedPreviewHtml"></div>
                  <pre v-else class="preview-fallback">{{ form.markdownContent }}</pre>
                </div>
              </template>
            </section>

            <div v-if="submitError" class="drawer-error-inline">{{ submitError }}</div>

            <footer class="kb-pub-footer">
              <button type="button" class="btn-outline btn-sm" @click="$emit('close')">取消</button>
              <button
                type="submit"
                class="btn-primary btn-sm"
                :disabled="submitting || loadingPreview || !previewReady || !previewToken || Boolean(previewError) || !selectedKbId || !form.title || !form.markdownContent.trim()"
              >
                {{ submitting ? '发布中…' : '发布条目' }}
              </button>
            </footer>
          </form>
        </aside>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue';
import knowledgeApiService from '@/services/knowledgeApi.js';
import ticketApiService from '@/services/ticketApi.js';
import { getApiErrorMessage } from '@/services/apiErrorService.js';
import { loadMarkdownRenderer, markdownRenderer } from '@/utils/loadMarkdownRenderer.js';

const props = defineProps({
  visible: { type: Boolean, default: false },
  ticketId: { type: Number, default: null },
  ticketNo: { type: String, default: '' },
  ticketTitle: { type: String, default: '' },
  currentUserId: { type: Number, default: null }
});

const emit = defineEmits(['close', 'published']);

const loadingKbs = ref(false);
const kbError = ref('');
const writableKbs = ref([]);
const selectedKbId = ref(null);

const loadingPreview = ref(false);
const previewError = ref('');
const previewScope = ref('');
const previewToken = ref('');
const previewReady = ref(false);
const includesInternalNotes = ref(false);
const editorTab = ref('edit');

const submitting = ref(false);
const submitError = ref('');
const idempotencyKey = ref('');

let previewSeq = 0;

const form = reactive({
  title: '',
  markdownContent: ''
});

const resolveScope = (kb) => {
  if (kb?.visibilityScope) return String(kb.visibilityScope).toUpperCase();
  return kb?.isPublic ? 'TEAM_ALL' : 'PRIVATE';
};

const scopeLabel = (kb) => ({
  TEAM_ALL: '团队手册',
  MAINTAINER_ONLY: '内部排障笔记',
  PRIVATE: '个人私有'
}[resolveScope(kb)] || '团队手册');

const scopePillClass = (kb) => ({
  TEAM_ALL: 'scope-team',
  MAINTAINER_ONLY: 'scope-internal',
  PRIVATE: 'scope-private'
}[resolveScope(kb)] || 'scope-team');

const scopeCardClass = (kb) => ({
  TEAM_ALL: 'card-team',
  MAINTAINER_ONLY: 'card-internal',
  PRIVATE: 'card-private'
}[resolveScope(kb)] || 'card-team');

const createIdempotencyKey = (ticketId, kbId) => (
  `ticket-${ticketId}-kb-${kbId}-${Date.now()}-${Math.random().toString(36).slice(2, 8)}`
);

const invalidatePreviewDraft = () => {
  previewReady.value = false;
  previewToken.value = '';
  previewScope.value = '';
  includesInternalNotes.value = false;
  editorTab.value = 'edit';
  form.title = '';
  form.markdownContent = '';
};

const resetState = () => {
  loadingKbs.value = false;
  kbError.value = '';
  writableKbs.value = [];
  selectedKbId.value = null;
  loadingPreview.value = false;
  previewError.value = '';
  submitting.value = false;
  submitError.value = '';
  idempotencyKey.value = '';
  invalidatePreviewDraft();
};

const switchToPreviewTab = () => {
  editorTab.value = 'preview';
  if (!markdownRenderer.value) {
    loadMarkdownRenderer().catch(() => {});
  }
};

const renderedPreviewHtml = computed(() => {
  if (editorTab.value !== 'preview' || !form.markdownContent || !markdownRenderer.value) {
    return '';
  }
  try {
    return markdownRenderer.value
      .renderSafeMarkdownBlocks(form.markdownContent, { completed: true, maxCitations: 0 })
      .join('');
  } catch {
    return '';
  }
});

const loadPreview = async () => {
  if (!props.ticketId || !selectedKbId.value) {
    invalidatePreviewDraft();
    return;
  }
  const seq = ++previewSeq;
  // 切换目标库立即作废旧草稿与旧预览凭证，防止新预览失败时误将内部笔记正文发布到团队手册
  invalidatePreviewDraft();
  loadingPreview.value = true;
  previewError.value = '';
  submitError.value = '';
  idempotencyKey.value = createIdempotencyKey(props.ticketId, selectedKbId.value);
  try {
    const preview = await ticketApiService.previewKnowledge(props.ticketId, Number(selectedKbId.value));
    if (seq !== previewSeq) return;
    previewScope.value = preview.targetVisibilityScope || '';
    previewToken.value = preview.previewToken || '';
    includesInternalNotes.value = Boolean(preview.includesInternalNotes);
    form.title = preview.suggestedTitle || props.ticketTitle || '';
    form.markdownContent = preview.markdownContent || '';
    previewReady.value = Boolean(previewToken.value);
  } catch (error) {
    if (seq !== previewSeq) return;
    invalidatePreviewDraft();
    previewError.value = getApiErrorMessage(error, '加载知识回流草稿失败');
  } finally {
    if (seq === previewSeq) {
      loadingPreview.value = false;
    }
  }
};

const initModal = async () => {
  resetState();
  if (!props.ticketId) return;
  loadingKbs.value = true;
  try {
    const res = await knowledgeApiService.getKnowledgeBases({ noCache: true });
    const list = Array.isArray(res?.data) ? res.data : [];
    const filtered = list.filter((kb) => {
      const scope = resolveScope(kb);
      if (scope === 'TEAM_ALL' || scope === 'MAINTAINER_ONLY') return true;
      return scope === 'PRIVATE' && props.currentUserId && kb.creatorId === props.currentUserId;
    });
    const order = { TEAM_ALL: 0, MAINTAINER_ONLY: 1, PRIVATE: 2 };
    filtered.sort((a, b) => (order[resolveScope(a)] ?? 9) - (order[resolveScope(b)] ?? 9));
    writableKbs.value = filtered;
    if (filtered.length > 0) {
      selectedKbId.value = filtered[0].id;
      await loadPreview();
    }
  } catch (error) {
    kbError.value = getApiErrorMessage(error, '加载知识库列表失败');
  } finally {
    loadingKbs.value = false;
  }
};

watch(() => [props.visible, props.ticketId], ([visible]) => {
  if (visible) {
    initModal();
  } else {
    previewSeq += 1;
  }
});

const handlePublish = async () => {
  if (!props.ticketId || !selectedKbId.value || !previewReady.value || !previewToken.value || submitting.value) return;
  submitting.value = true;
  submitError.value = '';
  try {
    if (!idempotencyKey.value) {
      idempotencyKey.value = createIdempotencyKey(props.ticketId, selectedKbId.value);
    }
    const created = await ticketApiService.publishKnowledge(props.ticketId, {
      targetKnowledgeBaseId: Number(selectedKbId.value),
      title: form.title,
      markdownContent: form.markdownContent,
      idempotencyKey: idempotencyKey.value,
      previewToken: previewToken.value
    });
    knowledgeApiService.invalidateKnowledgeBaseCache();
    emit('published', created);
  } catch (error) {
    submitError.value = getApiErrorMessage(error, '发布知识条目失败，请重试');
  } finally {
    submitting.value = false;
  }
};
</script>

<style scoped>
.kb-pub-backdrop {
  background: rgba(9, 9, 11, 0.65);
  display: flex;
  inset: 0;
  justify-content: flex-end;
  position: fixed;
  z-index: var(--z-modal);
}

.kb-pub-drawer {
  background: var(--surface-1);
  border-left: 1px solid var(--border-default);
  box-shadow: var(--shadow-lg);
  color: var(--text-primary);
  display: flex;
  flex-direction: column;
  height: 100%;
  max-width: 100vw;
  width: 560px;
}

.kb-pub-header {
  align-items: center;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 12px;
  justify-content: space-between;
  padding: 14px 20px;
}

.header-title-row {
  align-items: baseline;
  display: flex;
  gap: 10px;
}

.ticket-ref {
  color: var(--text-muted);
  font-size: 11.5px;
}

.kb-pub-header h3 {
  color: var(--text-strong);
  font-size: 15px;
  margin: 0;
}

.close-btn {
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
}

.close-btn:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.kb-pub-form {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 18px;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px 20px;
}

.step-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.step-heading {
  align-items: center;
  display: flex;
  gap: 8px;
}

.step-index {
  background: var(--accent-soft);
  border: 1px solid var(--accent-border);
  border-radius: 3px;
  color: var(--text-accent);
  font-size: 11px;
  font-weight: 700;
  padding: 1px 6px;
}

.step-heading strong {
  color: var(--text-strong);
  font-size: 13.5px;
}

.editor-tabs {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  display: inline-flex;
  gap: 2px;
  margin-left: auto;
  padding: 2px;
}

.editor-tab {
  background: transparent;
  border: 0;
  border-radius: 3px;
  color: var(--text-secondary);
  cursor: pointer;
  font: inherit;
  font-size: 11.5px;
  padding: 3px 9px;
}

.editor-tab.active {
  background: var(--surface-3);
  color: var(--text-strong);
  font-weight: 600;
}

.kb-radio-grid {
  display: grid;
  gap: 8px;
  grid-template-columns: repeat(auto-fill, minmax(168px, 1fr));
}

.kb-radio-card {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 9px 10px;
  transition: border-color var(--transition-fast), background-color var(--transition-fast);
}

.kb-radio-card input {
  position: absolute;
  opacity: 0;
  pointer-events: none;
}

.kb-radio-card:hover {
  border-color: var(--border-default);
}

.kb-radio-card.selected.card-team {
  background: var(--scope-team-bg);
  border-color: var(--scope-team-border);
}

.kb-radio-card.selected.card-internal {
  background: var(--scope-internal-bg);
  border-color: var(--scope-internal-border);
}

.kb-radio-card.selected.card-private {
  background: var(--surface-3);
  border-color: var(--border-strong);
}

.kb-radio-top {
  align-items: center;
  display: flex;
  justify-content: space-between;
  gap: 6px;
}

.kb-doc-count {
  color: var(--text-muted);
  font-size: 10.5px;
}

.kb-radio-name {
  color: var(--text-strong);
  font-size: 12.5px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.scope-banner {
  border-radius: var(--radius-sm);
  font-size: var(--font-size-xs);
  line-height: 1.55;
  padding: 9px 12px;
}

.scope-banner.is-team {
  background: var(--scope-team-bg);
  border: 1px solid var(--scope-team-border);
  color: var(--scope-team-fg);
}

.scope-banner.is-internal {
  background: var(--scope-internal-bg);
  border: 1px dashed var(--scope-internal-border);
  color: var(--scope-internal-fg);
}

.scope-banner.is-private {
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  color: var(--text-secondary);
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.field span {
  color: var(--text-secondary);
  font-size: var(--font-size-xs);
  font-weight: 600;
}

.field input,
.field textarea {
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  color: var(--text-strong);
  font: inherit;
  font-size: var(--font-size-sm);
  padding: 8px 10px;
}

.field input:focus,
.field textarea:focus {
  border-color: var(--accent);
  outline: none;
}

.markdown-editor {
  font-family: var(--font-mono);
  font-size: 12.5px;
  line-height: 1.6;
  resize: vertical;
}

.markdown-preview {
  background: var(--canvas);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  max-height: 360px;
  min-height: 240px;
  overflow-y: auto;
  padding: 14px 16px;
}

.preview-prose {
  color: var(--text-primary);
  font-size: 13.5px;
  line-height: 1.7;
}

.preview-prose :deep(h1),
.preview-prose :deep(h2),
.preview-prose :deep(h3) {
  color: var(--text-strong);
  margin: 0.9em 0 0.5em;
}

.preview-prose :deep(h1) { margin-top: 0; font-size: 1.2em; }
.preview-prose :deep(h2) { font-size: 1.08em; border-bottom: 1px solid var(--border-subtle); padding-bottom: 4px; }
.preview-prose :deep(code) {
  background: var(--surface-2);
  border-radius: 3px;
  color: var(--text-accent);
  font-family: var(--font-mono);
  padding: 1px 4px;
}

.preview-fallback {
  color: var(--text-primary);
  font-family: var(--font-mono);
  font-size: 12.5px;
  margin: 0;
  white-space: pre-wrap;
}

.drawer-state {
  color: var(--text-muted);
  font-size: var(--font-size-sm);
  padding: 32px 20px;
  text-align: center;
}

.drawer-state.compact {
  padding: 18px 12px;
}

.drawer-error-box,
.drawer-error-inline,
.drawer-error-row {
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-sm);
  color: var(--danger-text);
  font-size: var(--font-size-xs);
  padding: 9px 11px;
}

.drawer-error-box {
  margin: 18px;
}

.drawer-error-row {
  align-items: center;
  display: flex;
  gap: 10px;
  justify-content: space-between;
}

.kb-pub-footer {
  border-top: 1px solid var(--border-subtle);
  display: flex;
  gap: 8px;
  justify-content: flex-end;
  margin-top: auto;
  padding-top: 14px;
}

.pub-drawer-enter-active {
  transition: opacity 180ms linear;
}

.pub-drawer-enter-active .kb-pub-drawer {
  transition: transform 220ms cubic-bezier(0.22, 1, 0.36, 1);
}

.pub-drawer-leave-active {
  transition: opacity 140ms linear;
}

.pub-drawer-leave-active .kb-pub-drawer {
  transition: transform 180ms cubic-bezier(0.4, 0, 1, 1);
}

.pub-drawer-enter-from,
.pub-drawer-leave-to {
  opacity: 0;
}

.pub-drawer-enter-from .kb-pub-drawer,
.pub-drawer-leave-to .kb-pub-drawer {
  transform: translateX(100%);
}

@media (max-width: 768px) {
  .kb-pub-drawer {
    width: 100vw;
  }
}
</style>
