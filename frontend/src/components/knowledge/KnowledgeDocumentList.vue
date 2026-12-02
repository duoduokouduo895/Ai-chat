<template>
  <section class="dataset-table-section">
    <StateBlock
      v-if="error"
      type="error"
      title="加载失败"
      :message="error"
      action-text="重试"
      @action="$emit('refresh')"
    />
    <StateBlock
      v-else-if="loading"
      type="loading"
      title="加载中…"
    />
    <StateBlock
      v-else-if="documents.length === 0"
      type="empty"
      :title="totalCount > 0 ? '无匹配文档' : '暂无文档'"
      :action-text="canManage && totalCount === 0 ? '上传文档' : ''"
      @action="$emit('upload')"
    />

    <div v-else class="dataset-table-frame custom-scroll">
      <table class="dataset-table">
        <thead>
          <tr>
            <th class="col-name">文件名</th>
            <th class="col-size">大小</th>
            <th class="col-date">上传时间</th>
            <th class="col-parse">解析状态</th>
            <th class="col-index">索引状态</th>
            <th class="col-actions">操作</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="doc in documents" :key="doc.id" class="dataset-row">
            <td class="col-name">
              <div class="doc-name-cell">
                <span class="file-ext mono-num">{{ getFileIcon(doc.fileType) }}</span>
                <button
                  type="button"
                  class="doc-name-link"
                  :title="doc.fileName || doc.title"
                  @click="$emit('view', doc)"
                >
                  {{ doc.title || doc.fileName }}
                </button>
              </div>
            </td>
            <td class="col-size mono-num">{{ formatFileSize(doc.fileSize) }}</td>
            <td class="col-date mono-num">{{ formatDateTime(doc.createdAt) }}</td>
            <td class="col-parse">
              <span class="status-badge" :class="getParseStatus(doc.parseStatus).className">
                {{ getParseStatus(doc.parseStatus).label }}
              </span>
            </td>
            <td class="col-index">
              <span class="status-badge" :class="getEmbeddingStatus(doc).className">
                {{ getEmbeddingStatus(doc).label }}
              </span>
            </td>
            <td class="col-actions">
              <div class="table-icon-actions">
                <button type="button" class="tbl-icon-btn" title="阅读" aria-label="阅读文档" @click="$emit('view', doc)">
                  <app-icon icon="file-lines" aria-hidden="true" />
                </button>
                <button type="button" class="tbl-icon-btn" title="下载" aria-label="下载文档原件" @click="$emit('download', doc)">
                  <app-icon icon="download" aria-hidden="true" />
                </button>
                <button
                  v-if="canDelete"
                  type="button"
                  class="tbl-icon-btn danger"
                  title="删除"
                  aria-label="删除文档"
                  @click="$emit('delete', doc)"
                >
                  <app-icon icon="trash-can" aria-hidden="true" />
                </button>
              </div>
            </td>
          </tr>
        </tbody>
      </table>
      <footer class="dataset-table-footer mono-num">
        <span>共 {{ documents.length }} 条<template v-if="totalCount > documents.length"> / {{ totalCount }}</template></span>
      </footer>
    </div>
  </section>
</template>

<script setup>
import StateBlock from '../common/StateBlock.vue';
import { formatDateTime, formatFileSize, getEmbeddingStatus, getFileIcon, getParseStatus } from '@/utils/knowledgeDisplay.js';

defineProps({
  documents: { type: Array, default: () => [] },
  totalCount: { type: Number, default: 0 },
  loading: { type: Boolean, default: false },
  error: { type: String, default: '' },
  canManage: { type: Boolean, default: false },
  canDelete: { type: Boolean, default: false }
});

defineEmits(['upload', 'refresh', 'view', 'download', 'delete']);
</script>
