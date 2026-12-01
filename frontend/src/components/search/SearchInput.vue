<template>
  <div class="search-input-section">
    <div class="search-box">
      <input
        v-model="query"
        @keyup.enter="handleSearch"
        @input="handleInput"
        type="text"
        placeholder="搜索对话内容、标题..."
        aria-label="搜索对话内容或标题"
        class="search-input"
        ref="searchInput"
      />
      <button
        type="button"
        @click="handleSearch"
        :disabled="!query.trim()"
        class="search-btn"
        aria-label="搜索"
      >
        <app-icon icon="magnifying-glass" aria-hidden="true" />
      </button>
    </div>
    
    <!-- 搜索建议 -->
    <div v-if="showSuggestions" class="suggestions">
      <div v-if="suggestionLoading" class="suggestion-item suggestion-loading">
        <div class="loading-spinner"></div>
        正在获取建议...
      </div>
      <button
        v-else-if="suggestions.length > 0"
        v-for="suggestion in suggestions"
        :key="suggestion"
        type="button"
        @click="selectSuggestion(suggestion)"
        class="suggestion-item"
      >
        {{ typeof suggestion === 'string' ? suggestion : suggestion.query || suggestion }}
      </button>
      <div v-else class="suggestion-item no-suggestions">
        暂无搜索建议
      </div>
    </div>
  </div>
</template>

<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { SearchApiService } from '../../services/searchApi.js';

// Props
const props = defineProps({
  modelValue: {
    type: String,
    default: ''
  }
});

// Emits
const emit = defineEmits(['update:modelValue', 'search', 'suggestion-selected']);

// 响应式数据
const query = ref(props.modelValue);
const suggestions = ref([]);
const showSuggestions = ref(false);
const suggestionLoading = ref(false);
const searchInput = ref(null);

let requestSeq = 0;
let debounceTimer = null;
let delayLoadingTimer = null;
let suppressedQueryValue = null;

const cancelPendingRequests = () => {
  requestSeq++;
  if (debounceTimer) {
    clearTimeout(debounceTimer);
    debounceTimer = null;
  }
  if (delayLoadingTimer) {
    clearTimeout(delayLoadingTimer);
    delayLoadingTimer = null;
  }
  suggestionLoading.value = false;
};

// 组件挂载时聚焦搜索框
onMounted(() => {
  nextTick(() => {
    if (searchInput.value) {
      searchInput.value.focus();
    }
  });
});

onBeforeUnmount(() => {
  cancelPendingRequests();
});

// 监听输入变化
watch(query, (newQuery) => {
  emit('update:modelValue', newQuery);

  if (suppressedQueryValue !== null) {
    if (newQuery === suppressedQueryValue) {
      suppressedQueryValue = null;
      return;
    }
    suppressedQueryValue = null;
  }

  cancelPendingRequests();

  const trimmed = (newQuery || '').trim();
  if (trimmed.length < 2) {
    suggestions.value = [];
    showSuggestions.value = false;
    return;
  }

  const currentSeq = requestSeq;
  debounceTimer = setTimeout(async () => {
    if (suggestions.value.length === 0) {
      delayLoadingTimer = setTimeout(() => {
        if (requestSeq === currentSeq) {
          suggestionLoading.value = true;
          showSuggestions.value = true;
        }
      }, 120);
    }

    try {
      const response = await SearchApiService.getSearchSuggestions(trimmed, 5);
      if (requestSeq !== currentSeq) return;
      suggestions.value = Array.isArray(response) ? response : [];
      showSuggestions.value = suggestions.value.length > 0;
    } catch {
      if (requestSeq === currentSeq) {
        suggestions.value = [];
        showSuggestions.value = false;
      }
    } finally {
      if (requestSeq === currentSeq) {
        if (delayLoadingTimer) {
          clearTimeout(delayLoadingTimer);
          delayLoadingTimer = null;
        }
        suggestionLoading.value = false;
      }
    }
  }, 200);
});

// 监听外部值变化
watch(() => props.modelValue, (newValue) => {
  if (query.value !== newValue) {
    cancelPendingRequests();
    suggestions.value = [];
    showSuggestions.value = false;
    suppressedQueryValue = newValue;
    query.value = newValue;
  }
});

// 处理输入
const handleInput = () => {};

// 处理搜索
const handleSearch = () => {
  cancelPendingRequests();
  const searchTerm = query.value.trim();
  if (!searchTerm) return;

  showSuggestions.value = false;
  emit('search', searchTerm);
};

// 选择建议
const selectSuggestion = (suggestion) => {
  cancelPendingRequests();
  const selectedQuery = typeof suggestion === 'string' ? suggestion : suggestion.query || suggestion;
  if (query.value !== selectedQuery) {
    suppressedQueryValue = selectedQuery;
    query.value = selectedQuery;
  }
  showSuggestions.value = false;
  emit('suggestion-selected', selectedQuery);
};
</script>
