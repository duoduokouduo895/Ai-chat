<template>
  <section class="knowledge-panel">
    <WorkspaceHeader title="知识库">
      <button class="btn-base btn-primary btn-sm" type="button" @click="showCreateModal = true">
        <app-icon icon="plus" aria-hidden="true" />
        <span>新建</span>
      </button>
    </WorkspaceHeader>

    <CleanupNotice v-if="cleanupOperation" :operation="cleanupOperation" />

    <div class="knowledge-content" :class="{ 'show-detail': selectedKB }">
      <aside class="knowledge-list custom-scroll">
        <StateBlock
          v-if="loading"
          type="loading"
          title="加载中…"
        />
        <StateBlock
          v-else-if="listError"
          type="error"
          title="加载失败"
          :message="listError"
          action-text="重试"
          @action="loadKnowledgeBases"
        />
        <StateBlock
          v-else-if="knowledgeBases.length === 0"
          type="empty"
          title="暂无知识库"
          action-text="新建知识库"
          @action="showCreateModal = true"
        />
        <template v-else>
          <div
            v-for="group in groupedKnowledgeBases"
            :key="group.scope"
            class="kb-scope-section"
          >
            <div class="kb-scope-header">
              <span class="scope-pill" :class="group.pillClass">{{ group.label }}</span>
              <span class="mono-num kb-scope-count">{{ String(group.items.length).padStart(2, '0') }}</span>
            </div>
            <div class="knowledge-rows">
              <KnowledgeBaseCard
                v-for="knowledgeBase in group.items"
                :key="knowledgeBase.id"
                :knowledge-base="knowledgeBase"
                :selected="selectedKB?.id === knowledgeBase.id"
                :can-manage="canManageKb(knowledgeBase)"
                @select="selectKnowledgeBase"
                @edit="editKnowledgeBase"
                @delete="deleteKnowledgeBase"
                @upload-document="openUploadModal"
              />
            </div>
          </div>
        </template>
      </aside>

      <div class="knowledge-detail custom-scroll">
        <button v-if="selectedKB" class="mobile-back" type="button" @click="selectedKB = null">
          <app-icon icon="chevron-left" aria-hidden="true" />
          <span>返回知识库列表</span>
        </button>
        <StateBlock v-if="operationError" type="error" title="操作失败" :message="operationError" />
        <KnowledgeBaseDetail
          v-if="selectedKB"
          :knowledge-base="selectedKB"
          :documents="documents"
          :documents-loading="documentsLoading"
          :documents-error="documentsError"
          :can-manage="canManageKb(selectedKB)"
          @upload-document="openUploadModal"
          @delete-document="deleteDocument"
          @refresh-documents="loadDocuments"
        />
        <div v-else class="knowledge-detail-empty">
          <p>选择知识库查看文档</p>
        </div>
      </div>
    </div>

    <KnowledgeBaseModal
      v-if="showCreateModal || showEditModal"
      :visible="showCreateModal || showEditModal"
      :knowledge-base="editingKB"
      :is-edit="!!editingKB"
      :is-maintainer="isMaintainer"
      @close="closeModals"
      @save="handleSaveKnowledgeBase"
    />

    <DocumentUploadModal
      v-if="showUploadModal"
      :visible="showUploadModal"
      :knowledge-base-id="uploadTargetKBId"
      @close="showUploadModal = false"
      @uploaded="handleDocumentUploaded"
    />
  </section>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue';
import CleanupNotice from './CleanupNotice.vue';
import { useKnowledgeWorkspace } from '@/composables/useKnowledgeWorkspace.js';
import userApiService from '@/services/userApi.js';
import WorkspaceHeader from '../common/WorkspaceHeader.vue';
import StateBlock from '../common/StateBlock.vue';
import DocumentUploadModal from '../modal/DocumentUploadModal.vue';
import KnowledgeBaseCard from './KnowledgeBaseCard.vue';
import KnowledgeBaseDetail from './KnowledgeBaseDetail.vue';
import KnowledgeBaseModal from './KnowledgeBaseModal.vue';

const props = defineProps({
  currentUser: { type: Object, default: null }
});

defineEmits(['close']);

const fallbackProfile = ref(null);

const effectiveUser = computed(() => props.currentUser || fallbackProfile.value);
const currentUserId = computed(() => effectiveUser.value?.userId ?? effectiveUser.value?.id ?? null);
const isMaintainer = computed(() => {
  const roles = effectiveUser.value?.roles || [];
  return roles.includes('MAINTAINER') || roles.includes('ADMIN');
});

const {
  cleanupOperation,
  closeModals,
  deleteDocument,
  deleteKnowledgeBase,
  documents,
  documentsError,
  documentsLoading,
  editKnowledgeBase,
  editingKB,
  handleDocumentUploaded,
  handleSaveKnowledgeBase,
  knowledgeBases,
  listError,
  loadDocuments,
  loadKnowledgeBases,
  loading,
  openUploadModal,
  operationError,
  selectedKB,
  selectKnowledgeBase,
  showCreateModal,
  showEditModal,
  showUploadModal,
  uploadTargetKBId
} = useKnowledgeWorkspace();

const normalizeScope = (kb) => {
  if (kb?.visibilityScope) return String(kb.visibilityScope).toUpperCase();
  return kb?.isPublic ? 'TEAM_ALL' : 'PRIVATE';
};

const canManageKb = (kb) => {
  if (!kb) return false;
  const scope = normalizeScope(kb);
  if (scope === 'TEAM_ALL' || scope === 'MAINTAINER_ONLY') {
    return isMaintainer.value;
  }
  return Boolean(currentUserId.value && Number(kb.creatorId) === Number(currentUserId.value));
};

const SCOPE_META = [
  { scope: 'TEAM_ALL', label: '团队手册', pillClass: 'scope-team' },
  { scope: 'MAINTAINER_ONLY', label: '内部排障笔记', pillClass: 'scope-internal' },
  { scope: 'PRIVATE', label: '个人私有', pillClass: 'scope-private' }
];

const groupedKnowledgeBases = computed(() => {
  const buckets = { TEAM_ALL: [], MAINTAINER_ONLY: [], PRIVATE: [] };
  for (const kb of knowledgeBases.value) {
    const scope = normalizeScope(kb);
    if (buckets[scope]) buckets[scope].push(kb);
    else buckets.PRIVATE.push(kb);
  }
  return SCOPE_META
    .map((meta) => ({ ...meta, items: buckets[meta.scope] }))
    .filter((group) => group.items.length > 0);
});

onMounted(async () => {
  if (!props.currentUser) {
    const res = await userApiService.getMe();
    if (res?.success && res.data) {
      fallbackProfile.value = res.data;
    }
  }
  await loadKnowledgeBases();
});
</script>

<style src="../../assets/styles/knowledge.css"></style>
