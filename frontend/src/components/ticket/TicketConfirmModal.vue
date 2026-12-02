<template>
  <Teleport to="body">
    <Transition name="ticket-drawer">
      <div
        v-if="visible"
        class="ticket-drawer-backdrop"
        role="dialog"
        aria-modal="true"
        aria-label="确认创建工单"
        @click.self="$emit('close')"
      >
        <aside class="ticket-drawer">
          <header class="ticket-drawer-header">
            <h3>{{ sourceTurnId ? '转交工单' : '新建工单' }}</h3>
            <button class="close-btn" type="button" aria-label="关闭" @click="$emit('close')">
              <app-icon icon="xmark" aria-hidden="true" />
            </button>
          </header>

          <div v-if="loadingDraft" class="drawer-state">加载中…</div>
          <div v-else-if="draftError" class="drawer-error-box">{{ draftError }}</div>
          <form v-else class="ticket-form custom-scroll" @submit.prevent="submitTicket">
            <div v-if="existingTicketId" class="duplicate-banner">
              <span>已关联工单 <strong class="mono-num">{{ existingTicketNo }}</strong></span>
              <button type="button" class="link-btn" @click="$emit('open-existing', existingTicketId)">查看</button>
            </div>

            <label class="field">
              <span>标题 <em>*</em></span>
              <input v-model.trim="form.title" type="text" maxlength="200" required placeholder="简要概括问题" />
            </label>

            <label class="field">
              <span>问题描述 <em>*</em></span>
              <textarea v-model.trim="form.description" rows="4" maxlength="10000" required placeholder="现象、环境或报错信息" />
            </label>

            <label class="field">
              <span>已尝试步骤</span>
              <textarea v-model="form.triedSteps" rows="4" maxlength="10000" placeholder="已排查的步骤（可选）" />
            </label>

            <section v-if="citations.length > 0" class="citations-preview">
              <div class="citations-title">
                <span>关联引用</span>
                <span class="mono-num">{{ citations.length }}</span>
              </div>
              <ul>
                <li v-for="(item, idx) in citations" :key="`${item.documentId}-${item.chunkId}-${idx}`">
                  <span class="citation-badge mono-num" :class="(item.status || '').toLowerCase()">
                    {{ formatCitationStatus(item.status) }}
                  </span>
                  <span class="citation-name">
                    {{ item.documentTitle || '来源不可用' }}
                  </span>
                  <span v-if="item.knowledgeBaseName" class="citation-kb">· {{ item.knowledgeBaseName }}</span>
                </li>
              </ul>
            </section>

            <div v-if="submitError" class="drawer-error-inline">{{ submitError }}</div>

            <footer class="ticket-drawer-footer">
              <button type="button" class="btn-secondary" @click="$emit('close')">取消</button>
              <button type="submit" class="btn-primary" :disabled="submitting || Boolean(existingTicketId)">
                {{ submitting ? '提交中…' : '提交工单' }}
              </button>
            </footer>
          </form>
        </aside>
      </div>
    </Transition>
  </Teleport>
</template>

<script setup>
import { onBeforeUnmount, reactive, ref, watch } from 'vue';
import ticketApiService from '@/services/ticketApi.js';
import { getApiErrorMessage } from '@/services/apiErrorService.js';

const props = defineProps({
  visible: { type: Boolean, default: false },
  conversationId: { type: [Number, String], default: null },
  sourceTurnId: { type: String, default: '' }
});

const emit = defineEmits(['close', 'created', 'open-existing']);

const loadingDraft = ref(false);
const draftError = ref('');
const submitting = ref(false);
const submitError = ref('');
const existingTicketId = ref(null);
const existingTicketNo = ref('');
const citations = ref([]);
let draftRequestSeq = 0;
let submitRequestSeq = 0;

const form = reactive({
  title: '',
  description: '',
  triedSteps: ''
});

const resetState = () => {
  loadingDraft.value = false;
  draftError.value = '';
  submitting.value = false;
  submitError.value = '';
  existingTicketId.value = null;
  existingTicketNo.value = '';
  citations.value = [];
  form.title = '';
  form.description = '';
  form.triedSteps = '';
};

const isCurrentDraftRequest = (seq, expectedTurnId, expectedConversationId) => (
  seq === draftRequestSeq
  && props.visible
  && props.sourceTurnId === expectedTurnId
  && props.conversationId === expectedConversationId
);

const isCurrentSubmitRequest = (seq, expectedTurnId, expectedConversationId) => (
  seq === submitRequestSeq
  && props.visible
  && props.sourceTurnId === expectedTurnId
  && props.conversationId === expectedConversationId
);

const loadDraft = async () => {
  const seq = ++draftRequestSeq;
  const expectedTurnId = props.sourceTurnId;
  const expectedConversationId = props.conversationId;
  resetState();
  if (!expectedTurnId) return;
  loadingDraft.value = true;
  try {
    const draft = await ticketApiService.buildDraftFromTurn(
      expectedConversationId ? Number(expectedConversationId) : null,
      expectedTurnId
    );
    if (!isCurrentDraftRequest(seq, expectedTurnId, expectedConversationId)) return;
    form.title = draft.title || '';
    form.description = draft.description || '';
    form.triedSteps = draft.triedSteps || '';
    citations.value = Array.isArray(draft.citations) ? draft.citations : [];
    existingTicketId.value = draft.existingTicketId || null;
    existingTicketNo.value = draft.existingTicketNo || '';
  } catch (error) {
    if (!isCurrentDraftRequest(seq, expectedTurnId, expectedConversationId)) return;
    draftError.value = getApiErrorMessage(error, '无法加载该轮草稿，请稍后重试。');
  } finally {
    if (seq === draftRequestSeq) {
      loadingDraft.value = false;
    }
  }
};

watch(() => [props.visible, props.sourceTurnId, props.conversationId], ([visible]) => {
  submitRequestSeq += 1;
  if (visible) {
    loadDraft();
  } else {
    draftRequestSeq += 1;
    resetState();
  }
}, { immediate: true });

onBeforeUnmount(() => {
  draftRequestSeq += 1;
  submitRequestSeq += 1;
});

const formatCitationStatus = (status) => {
  if (status === 'AVAILABLE') return '有效引用';
  if (status === 'VERSION_RETIRED') return '旧版本';
  return '不可用';
};

const submitTicket = async () => {
  if (loadingDraft.value || draftError.value || !form.title || !form.description || submitting.value) return;
  const seq = ++submitRequestSeq;
  const expectedTurnId = props.sourceTurnId;
  const expectedConversationId = props.conversationId;
  submitting.value = true;
  submitError.value = '';
  try {
    const payload = {
      title: form.title,
      description: form.description,
      triedSteps: form.triedSteps
    };
    if (expectedTurnId) {
      payload.sourceTurnId = expectedTurnId;
      if (expectedConversationId) {
        payload.sourceConversationId = Number(expectedConversationId);
      }
    }
    const created = await ticketApiService.createTicket(payload);
    if (!isCurrentSubmitRequest(seq, expectedTurnId, expectedConversationId)) return;
    emit('created', created);
  } catch (error) {
    if (!isCurrentSubmitRequest(seq, expectedTurnId, expectedConversationId)) return;
    submitError.value = getApiErrorMessage(error, '工单提交失败，请重试。');
  } finally {
    if (seq === submitRequestSeq) {
      submitting.value = false;
    }
  }
};
</script>

<style scoped>
.ticket-drawer-backdrop {
  background: rgba(9, 9, 11, 0.65);
  display: flex;
  inset: 0;
  justify-content: flex-end;
  position: fixed;
  z-index: var(--z-modal);
}

.ticket-drawer {
  background: var(--surface-1);
  border-left: 1px solid var(--border-default);
  box-shadow: var(--shadow-lg);
  color: var(--text-primary);
  display: flex;
  flex-direction: column;
  height: 100%;
  max-width: 100vw;
  width: 460px;
}

.ticket-drawer-header {
  align-items: flex-start;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 12px;
  justify-content: space-between;
  padding: 16px 18px;
}

.drawer-kicker {
  color: var(--text-accent);
  display: block;
  font-size: 10.5px;
  font-weight: 700;
  letter-spacing: 0.08em;
  margin-bottom: 4px;
}

.ticket-drawer-header h3 {
  color: var(--text-strong);
  font-size: 16px;
  margin: 0 0 4px;
}

.subtitle {
  color: var(--text-muted);
  font-size: var(--font-size-xs);
  line-height: 1.5;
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

.drawer-state {
  color: var(--text-secondary);
  font-size: var(--font-size-sm);
  padding: 36px 20px;
  text-align: center;
}

.drawer-error-box {
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-sm);
  color: var(--danger-text);
  font-size: var(--font-size-sm);
  margin: 18px;
  padding: 12px;
}

.ticket-form {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 14px;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 18px 20px;
}

.field {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: var(--font-size-xs);
  font-weight: 600;
  color: var(--text-secondary);
}

.field em {
  color: var(--accent);
  font-style: normal;
}

.field small {
  color: var(--text-muted);
  font-weight: 400;
}

.field input,
.field textarea {
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  color: var(--text-strong);
  font: inherit;
  font-size: var(--font-size-base);
  font-weight: 400;
  line-height: 1.55;
  padding: 8px 10px;
  resize: vertical;
  transition: border-color var(--transition-fast);
}

.field input:focus,
.field textarea:focus {
  border-color: var(--accent);
  outline: none;
}

.duplicate-banner {
  align-items: center;
  background: var(--scope-internal-bg);
  border: 1px solid var(--scope-internal-border);
  border-radius: var(--radius-sm);
  color: var(--scope-internal-fg);
  display: flex;
  font-size: var(--font-size-xs);
  gap: 10px;
  justify-content: space-between;
  padding: 9px 11px;
}

.link-btn {
  background: transparent;
  border: 1px solid var(--scope-internal-border);
  border-radius: var(--radius-sm);
  color: var(--scope-internal-fg);
  cursor: pointer;
  flex-shrink: 0;
  font-size: 12px;
  font-weight: 600;
  padding: 4px 9px;
}

.link-btn:hover {
  background: var(--surface-3);
}

.citations-preview {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  font-size: var(--font-size-xs);
  padding: 10px 12px;
}

.citations-title {
  align-items: center;
  color: var(--text-strong);
  display: flex;
  font-weight: 600;
  justify-content: space-between;
  margin-bottom: 3px;
}

.citations-sub {
  color: var(--text-muted);
  font-size: 11px;
  margin: 0 0 8px;
}

.citations-preview ul {
  display: grid;
  gap: 6px;
  list-style: none;
  margin: 0;
  padding: 0;
}

.citations-preview li {
  align-items: center;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

.citation-badge {
  border: 1px solid var(--border-default);
  border-radius: 3px;
  font-size: 10.5px;
  padding: 1px 5px;
}

.citation-badge.available {
  background: var(--scope-team-bg);
  border-color: var(--scope-team-border);
  color: var(--scope-team-fg);
}

.citation-badge.version_retired {
  background: var(--scope-internal-bg);
  border-color: var(--scope-internal-border);
  color: var(--scope-internal-fg);
}

.citation-name {
  color: var(--text-primary);
}

.citation-kb {
  color: var(--text-muted);
}

.drawer-error-inline {
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-sm);
  color: var(--danger-text);
  font-size: var(--font-size-xs);
  padding: 8px 10px;
}

.ticket-drawer-footer {
  border-top: 1px solid var(--border-subtle);
  display: flex;
  gap: 8px;
  justify-content: flex-end;
  margin-top: auto;
  padding-top: 14px;
}

.btn-secondary,
.btn-primary {
  border-radius: var(--radius-sm);
  cursor: pointer;
  font: inherit;
  font-size: var(--font-size-sm);
  font-weight: 600;
  min-height: 36px;
  padding: 0 14px;
  transition: background-color var(--transition-fast), border-color var(--transition-fast);
}

.btn-secondary {
  background: transparent;
  border: 1px solid var(--border-default);
  color: var(--text-secondary);
}

.btn-secondary:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.btn-primary {
  background: var(--accent);
  border: 1px solid transparent;
  color: var(--text-on-accent);
}

.btn-primary:hover:not(:disabled) {
  background: var(--accent-hover);
}

.btn-primary:disabled {
  background: var(--surface-3);
  color: var(--text-muted);
  cursor: not-allowed;
}

.ticket-drawer-enter-active {
  transition: opacity 180ms linear;
}

.ticket-drawer-enter-active .ticket-drawer {
  transition: transform 220ms cubic-bezier(0.22, 1, 0.36, 1);
}

.ticket-drawer-leave-active {
  transition: opacity 140ms linear;
}

.ticket-drawer-leave-active .ticket-drawer {
  transition: transform 180ms cubic-bezier(0.4, 0, 1, 1);
}

.ticket-drawer-enter-from,
.ticket-drawer-leave-to {
  opacity: 0;
}

.ticket-drawer-enter-from .ticket-drawer,
.ticket-drawer-leave-to .ticket-drawer {
  transform: translateX(100%);
}

@media (max-width: 768px) {
  .ticket-drawer {
    width: 100vw;
  }
}
</style>
