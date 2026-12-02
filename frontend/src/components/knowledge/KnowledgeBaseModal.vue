<template>
  <div v-if="visible" class="modal-overlay" @click.self="closeDialog">
    <div
      ref="dialogRef"
      class="modal"
      :class="{ active: visible }"
      role="dialog"
      aria-modal="true"
      aria-labelledby="knowledge-base-modal-title"
      tabindex="-1"
    >
      <header class="modal-header">
        <h2 id="knowledge-base-modal-title" class="modal-title">
          {{ isEdit ? '编辑知识库' : '创建知识库' }}
        </h2>
        <button
          ref="closeButtonRef"
          type="button"
          class="modal-close"
          aria-label="关闭知识库表单"
          @click="closeDialog"
        >
          ✕
        </button>
      </header>
      
      <form @submit.prevent="handleSubmit" class="modal-body">
        <!-- 知识库名称 -->
        <div class="form-group">
          <label for="kb-name" class="form-label">
            名称 <span class="required">*</span>
          </label>
          <input
            id="kb-name"
            v-model="formData.name"
            type="text"
            class="form-input"
            placeholder="输入知识库名称"
            required
            maxlength="100"
          >
        </div>

        <!-- 知识库描述 -->
        <div class="form-group">
          <label for="kb-description" class="form-label">描述</label>
          <textarea
            id="kb-description"
            v-model="formData.description"
            class="form-textarea"
            placeholder="简述用途（可选）"
            rows="3"
            maxlength="500"
          ></textarea>
        </div>

        <!-- 可见性设置 -->
        <div class="form-group">
          <label class="form-label">可见范围</label>
          <div class="radio-group">
            <label class="radio-item">
              <input
                v-model="formData.visibilityScope"
                type="radio"
                value="PRIVATE"
                class="radio-input"
              >
              <span class="radio-label">
                <span class="scope-pill scope-private">个人私有</span>
                <span class="radio-text">
                  <small>仅本人可见</small>
                </span>
              </span>
            </label>
            <label class="radio-item">
              <input
                v-model="formData.visibilityScope"
                type="radio"
                value="TEAM_ALL"
                class="radio-input"
              >
              <span class="radio-label">
                <span class="scope-pill scope-team">团队手册</span>
                <span class="radio-text">
                  <small>全员可见</small>
                </span>
              </span>
            </label>
            <label v-if="isMaintainer || formData.visibilityScope === 'MAINTAINER_ONLY'" class="radio-item">
              <input
                v-model="formData.visibilityScope"
                type="radio"
                value="MAINTAINER_ONLY"
                class="radio-input"
              >
              <span class="radio-label">
                <span class="scope-pill scope-internal">内部排障笔记</span>
                <span class="radio-text">
                  <small>仅维护者可见</small>
                </span>
              </span>
            </label>
          </div>
        </div>

        <!-- 标签 -->
        <div class="form-group">
          <label class="form-label">标签</label>
          <div class="tags-input-container">
            <div class="tags-list">
              <span
                v-for="(tag, index) in formData.tags"
                :key="index"
                class="tag-item"
              >
                {{ tag }}
                <button
                  type="button"
                  class="tag-remove"
                  :aria-label="`删除标签 ${tag}`"
                  @click="removeTag(index)"
                >
                  ✕
                </button>
              </span>
            </div>
            <input
              v-model="newTag"
              type="text"
              class="tag-input"
              aria-label="添加标签"
              placeholder="输入后回车添加"
              @keydown.enter.prevent="addTag"
              @keydown.space.prevent="addTag"
              maxlength="20"
            >
          </div>
        </div>

        <!-- 高级设置 -->
        <div class="form-group">
          <details class="advanced-settings">
            <summary class="advanced-toggle">
              <span>高级设置</span>
              <span class="toggle-icon">▼</span>
            </summary>
            <div class="advanced-content">
              <!-- 状态设置 -->
              <div class="setting-item">
                <label for="kb-status" class="form-label">状态</label>
                <select id="kb-status" v-model="formData.status" class="form-select">
                  <option value="ACTIVE">活跃</option>
                  <option value="INACTIVE">未激活</option>
                </select>
              </div>

              <!-- 配置选项 -->
              <div class="setting-item">
                <label class="checkbox-item">
                  <input
                    v-model="formData.autoUpdate"
                    type="checkbox"
                    class="checkbox-input"
                  >
                  <span class="checkbox-label">启用自动更新</span>
                </label>
                <small class="form-help">文档更新时自动重新生成向量</small>
              </div>

              <div class="setting-item">
                <label class="checkbox-item">
                  <input
                    v-model="formData.enableRAG"
                    type="checkbox"
                    class="checkbox-input"
                  >
                  <span class="checkbox-label">启用RAG对话</span>
                </label>
                <small class="form-help">允许基于此知识库进行智能对话</small>
              </div>
            </div>
          </details>
        </div>

        <!-- 操作按钮 -->
        <div class="modal-actions">
          <button
            type="button"
            class="btn-base btn-outline"
            @click="closeDialog"
          >
            取消
          </button>
          <button
            type="submit"
            class="btn-base btn-primary"
            :disabled="!isFormValid || isSubmitting"
          >
            <span v-if="isSubmitting">{{ isEdit ? '保存中...' : '创建中...' }}</span>
            <span v-else>{{ isEdit ? '保存' : '创建' }}</span>
          </button>
        </div>
      </form>
    </div>
  </div>
</template>

<script setup>
import { ref, toRef } from 'vue'
import { useKnowledgeBaseForm } from '@/composables/useKnowledgeBaseForm.js'
import { useModalDialog } from '@/composables/useModalDialog.js'

// Props
const props = defineProps({
  visible: {
    type: Boolean,
    default: false
  },
  knowledgeBase: {
    type: Object,
    default: null
  },
  isEdit: {
    type: Boolean,
    default: false
  },
  isMaintainer: {
    type: Boolean,
    default: false
  }
})

// Emits
const emit = defineEmits(['close', 'save'])

const dialogRef = ref(null)
const closeButtonRef = ref(null)
const {
  addTag,
  formData,
  handleSubmit,
  isFormValid,
  isSubmitting,
  newTag,
  removeTag
} = useKnowledgeBaseForm(props, emit)

const closeDialog = () => {
  emit('close')
}

useModalDialog({
  isOpen: toRef(props, 'visible'),
  dialogRef,
  initialFocusRef: closeButtonRef,
  onClose: closeDialog
})
</script>
