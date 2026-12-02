<template>
  <section class="knowledge-base-detail">
    <header class="dataset-breadcrumb-bar">
      <div class="breadcrumb-left">
        <span class="crumb-root">知识库</span>
        <span class="crumb-sep">/</span>
        <h2>{{ knowledgeBase.name }}</h2>
        <span class="scope-pill" :class="scopePillClass">{{ scopeLabel }}</span>
        <span v-if="!canManage" class="readonly-pill">只读</span>
      </div>
      <div class="breadcrumb-meta mono-num">
        <span>{{ documents.length }} 篇</span>
        <span v-if="knowledgeBase.createdAt">· {{ formatDateTime(knowledgeBase.createdAt) }}</span>
      </div>
    </header>

    <div class="dataset-toolbar">
      <div class="dataset-search-wrap">
        <app-icon icon="magnifying-glass" class="search-icon" aria-hidden="true" />
        <input
          v-model.trim="docSearchQuery"
          type="search"
          class="dataset-search-input"
          placeholder="搜索文档…"
          aria-label="筛选当前知识库文档"
        />
      </div>

      <div class="dataset-toolbar-actions">
        <button
          class="btn-base btn-outline btn-sm"
          type="button"
          :disabled="documentsLoading"
          @click="$emit('refresh-documents', knowledgeBase.id)"
        >
          <app-icon icon="rotate-right" aria-hidden="true" />
          <span>刷新</span>
        </button>
        <button
          v-if="canManage"
          class="btn-base btn-primary btn-sm"
          type="button"
          @click="$emit('upload-document', knowledgeBase.id)"
        >
          <app-icon icon="plus" aria-hidden="true" />
          <span>上传文档</span>
        </button>
      </div>
    </div>

    <StateBlock
      v-if="localDocumentError"
      type="error"
      title="操作失败"
      :message="localDocumentError"
      action-text="关闭"
      @action="localDocumentError = ''"
    />

    <KnowledgeDocumentList
      :documents="filteredDocuments"
      :total-count="documents.length"
      :loading="documentsLoading"
      :error="documentsError"
      :can-manage="canManage"
      :can-delete="canDelete"
      @upload="$emit('upload-document', knowledgeBase.id)"
      @refresh="$emit('refresh-documents', knowledgeBase.id)"
      @view="viewDocument"
      @download="downloadDocument"
      @delete="$emit('delete-document', $event)"
    />

    <DocumentReaderDrawer
      :visible="!!currentViewDocument"
      :document="currentViewDocument"
      :content="documentContent"
      :loading="loadingDocumentContent"
      :knowledge-base-name="knowledgeBase.name"
      :visibility-scope="resolvedScope"
      @close="closeDocumentView"
      @download="downloadDocument"
    />
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue';
import knowledgeApiService from '@/services/knowledgeApi';
import { formatDateTime } from '@/utils/knowledgeDisplay.js';
import StateBlock from '../common/StateBlock.vue';
import DocumentReaderDrawer from './DocumentReaderDrawer.vue';
import KnowledgeDocumentList from './KnowledgeDocumentList.vue';

const props = defineProps({
  knowledgeBase: { type: Object, required: true },
  documents: { type: Array, default: () => [] },
  documentsLoading: { type: Boolean, default: false },
  documentsError: { type: String, default: '' },
  canManage: { type: Boolean, default: false },
  canDelete: { type: Boolean, default: false }
});

defineEmits(['upload-document', 'delete-document', 'refresh-documents']);

const docSearchQuery = ref('');
watch(() => props.knowledgeBase?.id, () => {
  docSearchQuery.value = '';
});

const filteredDocuments = computed(() => {
  const q = docSearchQuery.value.toLowerCase();
  if (!q) return props.documents;
  return props.documents.filter((doc) => (
    String(doc.title || '').toLowerCase().includes(q)
    || String(doc.fileName || '').toLowerCase().includes(q)
  ));
});

const resolvedScope = computed(() => {
  if (props.knowledgeBase?.visibilityScope) {
    return String(props.knowledgeBase.visibilityScope).toUpperCase();
  }
  return props.knowledgeBase?.isPublic ? 'TEAM_ALL' : 'PRIVATE';
});

const scopeLabel = computed(() => ({
  TEAM_ALL: '团队手册',
  MAINTAINER_ONLY: '内部笔记',
  PRIVATE: '个人私有'
}[resolvedScope.value] || '个人私有'));

const scopePillClass = computed(() => ({
  TEAM_ALL: 'scope-team',
  MAINTAINER_ONLY: 'scope-internal',
  PRIVATE: 'scope-private'
}[resolvedScope.value] || 'scope-private'));

const currentViewDocument = ref(null);
const documentContent = ref('');
const loadingDocumentContent = ref(false);
const localDocumentError = ref('');

const viewDocument = async (document) => {
  currentViewDocument.value = document;
  loadingDocumentContent.value = true;
  documentContent.value = '';
  try {
    const response = await knowledgeApiService.getDocument(document.id);
    documentContent.value = response?.data?.content || '';
  } catch {
    documentContent.value = '加载文档失败。';
  } finally {
    loadingDocumentContent.value = false;
  }
};

const downloadDocument = async (document) => {
  localDocumentError.value = '';
  try {
    await knowledgeApiService.triggerDocumentDownload(document);
  } catch {
    localDocumentError.value = '原件下载失败。';
  }
};

const closeDocumentView = () => {
  currentViewDocument.value = null;
  documentContent.value = '';
};
</script>
