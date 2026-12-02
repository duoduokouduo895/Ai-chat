<template>
  <article class="knowledge-row" :class="{ selected }">
    <button class="knowledge-main" type="button" @click="$emit('select', knowledgeBase)">
      <div class="kb-card-top">
        <strong>{{ knowledgeBase.name }}</strong>
        <span class="mono-num kb-card-count">{{ knowledgeBase.documentCount || 0 }}</span>
      </div>
      <span v-if="knowledgeBase.description" class="kb-card-desc">{{ knowledgeBase.description }}</span>
      <div class="kb-card-foot">
        <span class="scope-pill" :class="scopePillClass">{{ scopeLabel }}</span>
        <span v-if="!canManage" class="readonly-hint">只读</span>
      </div>
    </button>
    <div v-if="canManage || canDelete" class="knowledge-row-actions">
      <button v-if="canManage" type="button" :aria-label="`上传文档到 ${knowledgeBase.name}`" @click="$emit('upload-document', knowledgeBase.id)">上传</button>
      <button v-if="canManage" type="button" :aria-label="`编辑知识库 ${knowledgeBase.name}`" @click="$emit('edit', knowledgeBase)">编辑</button>
      <button v-if="canDelete" type="button" class="danger" :aria-label="`删除知识库 ${knowledgeBase.name}`" @click="$emit('delete', knowledgeBase)">删除</button>
    </div>
  </article>
</template>

<script setup>
import { computed } from 'vue';

const props = defineProps({
  knowledgeBase: { type: Object, required: true },
  selected: { type: Boolean, default: false },
  canManage: { type: Boolean, default: false },
  canDelete: { type: Boolean, default: false }
});

defineEmits(['select', 'edit', 'delete', 'upload-document']);

const resolvedScope = computed(() => {
  if (props.knowledgeBase?.visibilityScope) {
    return String(props.knowledgeBase.visibilityScope).toUpperCase();
  }
  return props.knowledgeBase?.isPublic ? 'TEAM_ALL' : 'PRIVATE';
});

const scopeLabel = computed(() => ({
  TEAM_ALL: '团队手册',
  MAINTAINER_ONLY: '内部排障笔记',
  PRIVATE: '个人私有'
}[resolvedScope.value] || '个人私有'));

const scopePillClass = computed(() => ({
  TEAM_ALL: 'scope-team',
  MAINTAINER_ONLY: 'scope-internal',
  PRIVATE: 'scope-private'
}[resolvedScope.value] || 'scope-private'));
</script>
