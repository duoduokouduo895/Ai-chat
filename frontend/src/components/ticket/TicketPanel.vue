<template>
  <section class="ticket-panel" :class="{ 'mobile-detail-open': mobileDetailOpen }">
    <div class="ticket-workspace">
      <!-- 左栏：Chatwoot 风格工单队列 -->
      <aside class="ticket-queue" aria-label="工单队列">
        <header class="queue-header">
          <div class="queue-title-row">
            <h2>工单</h2>
            <span class="queue-total-pill mono-num">{{ totalCount > 0 ? totalCount : items.length }}</span>
          </div>
          <div class="queue-header-actions">
            <button type="button" class="icon-btn" title="刷新" aria-label="刷新工单列表" @click="loadList()">
              <app-icon icon="rotate-right" aria-hidden="true" />
            </button>
            <button type="button" class="btn-base btn-primary btn-sm" @click="openManualCreate">
              <app-icon icon="plus" aria-hidden="true" />
              <span>新建</span>
            </button>
          </div>
        </header>

        <div class="queue-tabs" role="tablist" aria-label="工单视图">
          <button
            v-for="tab in availableTabs"
            :key="tab.value"
            type="button"
            class="underline-tab"
            :class="{ active: scope === tab.value }"
            @click="selectScope(tab.value)"
          >
            <span>{{ tab.label }}</span>
            <span v-if="tab.value === 'queue' && queueTotal > 0" class="tab-pill mono-num">
              {{ queueTotal }}
            </span>
          </button>
        </div>

        <div v-if="scope !== 'queue'" class="queue-filter-bar">
          <select v-model="statusFilter" class="filter-select-sm" aria-label="按状态筛选" @change="handleStatusFilterChange">
            <option value="">全部状态</option>
            <option value="OPEN">待接单</option>
            <option value="IN_PROGRESS">处理中</option>
            <option value="PENDING_CONFIRMATION">待确认</option>
            <option value="CLOSED">已关闭</option>
          </select>
        </div>

        <div class="queue-scroll custom-scroll">
          <div v-if="loadingList && items.length === 0" class="panel-state">加载中…</div>
          <div v-else-if="listError && items.length === 0" class="panel-error">{{ listError }}</div>
          <div v-else-if="items.length === 0" class="panel-state">暂无工单</div>

          <button
            v-for="item in items"
            :key="item.id"
            type="button"
            class="queue-row"
            :class="{ active: selectedTicket?.id === item.id }"
            @click="selectQueueTicket(item.id)"
          >
            <span class="row-avatar mono-num" aria-hidden="true">
              {{ (item.requesterName || 'U').slice(0, 2).toUpperCase() }}
            </span>
            <div class="row-body">
              <div class="row-top">
                <strong class="row-requester">{{ item.requesterName || `#${item.requesterId}` }}</strong>
                <span class="row-time mono-num">{{ formatShortTime(item.createdAt) }}</span>
              </div>
              <div class="row-title">{{ item.title }}</div>
              <div class="row-foot">
                <span class="ticket-no mono-num">{{ item.ticketNo }}</span>
                <span class="status-dot-pill" :class="`status-${item.status.toLowerCase()}`">
                  {{ statusLabel(item.status) }}
                </span>
                <span
                  v-if="item.status === 'IN_PROGRESS' && item.assigneeMaintainerActive === false"
                  class="orphan-pill"
                >
                  待接管
                </span>
              </div>
            </div>
          </button>

          <div v-if="listError && items.length > 0" class="panel-error">{{ listError }}</div>
          <div v-if="!loadingList && hasMore" class="queue-load-more">
            <button
              type="button"
              class="btn-base btn-outline btn-sm load-more-btn"
              :disabled="loadingMore"
              @click="loadMoreList"
            >
              {{ loadingMore ? '加载中…' : `加载更多（${items.length}/${totalCount}）` }}
            </button>
          </div>
        </div>
      </aside>

      <!-- 中栏：Chatwoot 风格对话协作流 -->
      <div class="ticket-main">
        <div v-if="loadingDetail" class="panel-state">加载中…</div>
        <div v-else-if="detailError" class="panel-error-pad">{{ detailError }}</div>
        <div v-else-if="!selectedTicket" class="panel-state">选择工单查看详情</div>

        <template v-else>
          <header class="thread-header">
            <div class="thread-header-left">
              <button type="button" class="mobile-back-btn" @click="mobileDetailOpen = false" aria-label="返回列表">
                <app-icon icon="chevron-left" aria-hidden="true" />
              </button>
              <div class="thread-title-block">
                <div class="thread-title-line">
                  <h3>{{ selectedTicket.title }}</h3>
                  <span class="status-dot-pill" :class="`status-${selectedTicket.status.toLowerCase()}`">
                    {{ statusLabel(selectedTicket.status) }}
                  </span>
                </div>
                <div class="thread-sub mono-num">
                  <span>{{ selectedTicket.ticketNo }}</span>
                  <span>·</span>
                  <span>{{ selectedTicket.requesterName || `#${selectedTicket.requesterId}` }}</span>
                  <span>·</span>
                  <span>v{{ selectedTicket.version }}</span>
                  <span
                    v-if="selectedTicket.status === 'IN_PROGRESS' && selectedTicket.assigneeMaintainerActive === false"
                    class="orphan-pill"
                  >
                    待接管
                  </span>
                </div>
              </div>
            </div>

            <div class="thread-header-actions">
              <button
                v-if="canClaim"
                type="button"
                class="btn-base btn-primary btn-sm"
                :disabled="actionBusy"
                @click="handleClaim"
              >
                接单
              </button>
              <button
                v-else-if="canTakeover"
                type="button"
                class="btn-base btn-primary btn-sm"
                :disabled="actionBusy"
                @click="handleTakeover"
              >
                接管
              </button>
              <button
                v-else-if="canConfirmClose"
                type="button"
                class="btn-base btn-success btn-sm"
                :disabled="actionBusy"
                @click="handleConfirmClose"
              >
                确认解决
              </button>
              <button
                v-else-if="canPublishKnowledge"
                type="button"
                class="btn-base btn-primary btn-sm"
                :disabled="actionBusy"
                @click="publishModalVisible = true"
              >
                转知识库
              </button>
            </div>
          </header>

          <!-- 极细四态进度条 -->
          <ol class="lifecycle-strip" aria-label="工单进度">
            <li
              v-for="(step, idx) in lifecycleSteps"
              :key="step.key"
              class="strip-step"
              :class="stepStateClass(idx)"
            >
              <span class="strip-code mono-num">{{ step.code }}</span>
              <span>{{ step.label }}</span>
            </li>
          </ol>

          <div v-if="actionNotice" class="banner-notice" role="status">{{ actionNotice }}</div>
          <div v-if="actionError" class="banner-error" role="alert">{{ actionError }}</div>

          <!-- 滚动消息流 -->
          <div class="thread-scroll custom-scroll">
            <!-- 初始工单描述块 -->
            <section class="ticket-opening-card">
              <div class="opening-meta">
                <strong>{{ selectedTicket.requesterName || `#${selectedTicket.requesterId}` }}</strong>
                <span class="mono-num">{{ formatTime(selectedTicket.createdAt) }}</span>
              </div>
              <pre class="prose-pre">{{ selectedTicket.description }}</pre>
              <div v-if="selectedTicket.triedSteps" class="tried-block">
                <span class="tried-label">已尝试步骤</span>
                <pre class="prose-pre">{{ selectedTicket.triedSteps }}</pre>
              </div>
            </section>

            <!-- 统一时间线（系统事件居中胶囊 + 公开/内部气泡） -->
            <ol v-if="timelineEntries.length > 0" class="chatwoot-feed">
              <li
                v-for="entry in timelineEntries"
                :key="entry.key"
                class="feed-item"
                :class="feedItemClass(entry)"
              >
                <div v-if="entry.kind === 'event'" class="event-pill">
                  <span>{{ entry.actorName }}</span>
                  <span>{{ eventLabel(entry.eventType) }}</span>
                  <span v-if="entry.note">· {{ entry.note }}</span>
                  <time class="mono-num">{{ formatShortTime(entry.createdAt) }}</time>
                </div>

                <div v-else class="msg-bubble" :class="bubbleClass(entry)">
                  <div class="bubble-head">
                    <strong>{{ entry.authorName }}</strong>
                    <span v-if="entry.visibility === 'INTERNAL'" class="private-tag">
                      <app-icon icon="lock" aria-hidden="true" />
                      <span>内部备注</span>
                    </span>
                    <time class="mono-num">{{ formatTime(entry.createdAt) }}</time>
                  </div>
                  <pre class="prose-pre">{{ entry.content }}</pre>
                </div>
              </li>
            </ol>
          </div>

          <!-- 底部一体化 Reply / Private Note 输入器（Chatwoot 风格） -->
          <form
            v-if="selectedTicket.status !== 'CLOSED'"
            class="thread-composer"
            :class="{ 'is-private': isMaintainer && replyInternal }"
            @submit.prevent="handleAddComment"
          >
            <div class="composer-top-bar">
              <div v-if="isMaintainer" class="mode-switch" role="group" aria-label="回复模式">
                <button
                  type="button"
                  class="mode-btn"
                  :class="{ active: !replyInternal }"
                  @click="replyInternal = false"
                >
                  公开回复
                </button>
                <button
                  type="button"
                  class="mode-btn mode-private"
                  :class="{ active: replyInternal }"
                  @click="replyInternal = true"
                >
                  <app-icon icon="lock" aria-hidden="true" />
                  <span>内部备注</span>
                </button>
              </div>
              <span v-else class="composer-role-label">回复</span>
            </div>

            <textarea
              v-model.trim="replyContent"
              rows="3"
              class="composer-textarea"
              :placeholder="isMaintainer && replyInternal ? '内部备注（仅维护者可见）…' : '输入回复…'"
              required
              @keydown.ctrl.enter.prevent="handleAddComment"
            />

            <div class="composer-bottom-bar">
              <span class="shortcut-hint mono-num">Ctrl+Enter</span>
              <button
                type="submit"
                class="composer-send-btn"
                :class="{ 'is-private': isMaintainer && replyInternal }"
                :disabled="actionBusy || !replyContent"
              >
                {{ isMaintainer && replyInternal ? '发送备注' : '发送 (↵)' }}
              </button>
            </div>
          </form>
        </template>
      </div>

      <!-- 右栏：Chatwoot 分段检查器 + Zammad 关联知识块 -->
      <aside v-if="selectedTicket" class="ticket-inspector" aria-label="工单属性与关联知识">
        <div class="inspector-tabs" role="tablist">
          <button
            type="button"
            class="inspector-tab"
            :class="{ active: inspectorTab === 'details' }"
            @click="inspectorTab = 'details'"
          >
            属性
          </button>
          <button
            type="button"
            class="inspector-tab"
            :class="{ active: inspectorTab === 'knowledge' }"
            @click="inspectorTab = 'knowledge'"
          >
            <span>知识沉淀</span>
            <span v-if="publications.length > 0" class="tab-pill mono-num">{{ publications.length }}</span>
          </button>
        </div>

        <div class="inspector-scroll custom-scroll">
          <template v-if="inspectorTab === 'details'">
            <!-- 基本属性 -->
            <section class="insp-section">
              <dl class="prop-grid">
                <div class="prop-row">
                  <dt>提单人</dt>
                  <dd>{{ selectedTicket.requesterName || `#${selectedTicket.requesterId}` }}</dd>
                </div>
                <div class="prop-row">
                  <dt>负责人</dt>
                  <dd>
                    <span>{{ selectedTicket.assigneeName || '待接单' }}</span>
                    <span
                      v-if="selectedTicket.status === 'IN_PROGRESS' && selectedTicket.assigneeMaintainerActive === false"
                      class="inline-danger"
                    >
                      失权
                    </span>
                  </dd>
                </div>
                <div class="prop-row">
                  <dt>版本</dt>
                  <dd class="mono-num">v{{ selectedTicket.version }}</dd>
                </div>
                <div class="prop-row">
                  <dt>创建</dt>
                  <dd class="mono-num">{{ formatTime(selectedTicket.createdAt) }}</dd>
                </div>
                <div v-if="selectedTicket.closedAt" class="prop-row">
                  <dt>关闭</dt>
                  <dd class="mono-num">{{ formatTime(selectedTicket.closedAt) }}</dd>
                </div>
              </dl>
            </section>

            <!-- Zammad 风格紧凑关联知识引用 -->
            <section class="insp-section">
              <div class="insp-section-head">
                <span class="insp-micro-label">关联引用</span>
                <span class="mono-num muted-count">{{ selectedTicket.citations?.length || 0 }}</span>
              </div>
              <p v-if="!selectedTicket.citations?.length" class="insp-empty">无</p>
              <ul v-else class="zammad-list">
                <li
                  v-for="(src, idx) in selectedTicket.citations"
                  :key="`${src.documentId}-${src.chunkId}-${idx}`"
                  class="zammad-row"
                >
                  <app-icon icon="file-lines" class="zammad-icon" aria-hidden="true" />
                  <button
                    v-if="src.documentId && (src.status === 'AVAILABLE' || src.status === 'VERSION_RETIRED')"
                    type="button"
                    class="zammad-link"
                    :title="src.documentTitle"
                    @click="openCitedDocument(src)"
                  >
                    {{ src.documentTitle || '未命名文档' }}
                  </button>
                  <span v-else class="zammad-unavailable">来源不可用</span>
                  <span class="zammad-status mono-num" :class="(src.status || '').toLowerCase()">
                    {{ citationStatusLabel(src.status) }}
                  </span>
                </li>
              </ul>
              <p v-if="readerError" class="inline-error">{{ readerError }}</p>
            </section>

            <!-- 维护者提交待确认（可折叠手风琴） -->
            <details v-if="canMarkPending" class="insp-accordion" open>
              <summary>
                <span>提交待确认</span>
                <span class="acc-plus">+</span>
              </summary>
              <div class="acc-body">
                <textarea
                  v-model="pendingSummary"
                  rows="3"
                  class="acc-textarea"
                  placeholder="处理说明（可选）…"
                />
                <button
                  type="button"
                  class="btn-base btn-primary btn-sm full-btn"
                  :disabled="actionBusy"
                  @click="handleMarkPending"
                >
                  提交待确认
                </button>
              </div>
            </details>

            <!-- 提单人退回处理（可折叠手风琴） -->
            <details v-if="canReopen" class="insp-accordion" open>
              <summary>
                <span>退回处理</span>
                <span class="acc-plus">+</span>
              </summary>
              <div class="acc-body">
                <textarea
                  v-model.trim="reopenReason"
                  rows="3"
                  class="acc-textarea"
                  placeholder="补充现象…"
                />
                <button
                  type="button"
                  class="btn-base btn-outline btn-sm full-btn"
                  :disabled="actionBusy || !reopenReason"
                  @click="handleReopen"
                >
                  退回处理中
                </button>
              </div>
            </details>
          </template>

          <!-- 知识沉淀 Tab（Zammad 紧凑条目风格） -->
          <template v-else>
            <section class="insp-section">
              <div class="insp-section-head">
                <span class="insp-micro-label">知识条目</span>
                <div class="insp-inline-actions">
                  <button
                    v-if="canPublishKnowledge"
                    type="button"
                    class="inline-action-link"
                    :disabled="actionBusy"
                    @click="publishModalVisible = true"
                  >
                    + 发布
                  </button>
                  <button
                    v-if="canPublishKnowledge"
                    type="button"
                    class="icon-btn-xs"
                    :disabled="loadingPublications"
                    title="刷新"
                    @click="refreshPublications"
                  >
                    <app-icon icon="rotate-right" aria-hidden="true" />
                  </button>
                </div>
              </div>

              <p v-if="!canPublishKnowledge" class="insp-empty">结单后维护者可沉淀为知识条目</p>
              <template v-else>
                <div v-if="publicationsError" class="inline-error">{{ publicationsError }}</div>
                <p v-else-if="loadingPublications && publications.length === 0" class="insp-empty">加载中…</p>
                <p v-else-if="publications.length === 0" class="insp-empty">暂无记录</p>
                <ul v-else class="pub-list">
                  <li v-for="pub in publications" :key="pub.id" class="pub-row">
                    <div class="pub-head">
                      <strong class="pub-title">{{ pub.title }}</strong>
                      <span class="pub-badge mono-num" :class="`pub-${(pub.ingestionStatus || 'INGESTING').toLowerCase()}`">
                        {{ ingestionStatusLabel(pub.ingestionStatus) }}
                      </span>
                    </div>
                    <div class="pub-meta">
                      <span
                        v-if="pub.targetVisibilityScope"
                        class="scope-pill"
                        :class="scopePillClass(pub.targetVisibilityScope)"
                      >
                        {{ scopeLabel(pub.targetVisibilityScope) }}
                      </span>
                      <span class="pub-kb">{{ pub.targetKnowledgeBaseName || `#${pub.targetKnowledgeBaseId}` }}</span>
                    </div>
                    <div v-if="pub.ingestionStatus === 'FAILED'" class="pub-fail">
                      <span>{{ pub.errorMessage || '入库失败' }}</span>
                      <button
                        type="button"
                        class="inline-retry-btn"
                        :disabled="retryingPublicationId === pub.id"
                        @click="handleRetryPublication(pub.id)"
                      >
                        {{ retryingPublicationId === pub.id ? '重试中…' : '重试' }}
                      </button>
                    </div>
                  </li>
                </ul>
              </template>
            </section>
          </template>
        </div>
      </aside>
    </div>

    <TicketConfirmModal
      :visible="manualModalVisible"
      @close="manualModalVisible = false"
      @created="handleManualCreated"
    />

    <TicketKnowledgePublishModal
      :visible="publishModalVisible"
      :ticket-id="selectedTicket?.id || null"
      :ticket-no="selectedTicket?.ticketNo || ''"
      :ticket-title="selectedTicket?.title || ''"
      :current-user-id="currentUserId"
      @close="publishModalVisible = false"
      @published="handleKnowledgePublished"
    />

    <DocumentReaderDrawer
      :visible="Boolean(readerDoc)"
      :document="readerDoc"
      :content="readerContent"
      :loading="readerLoading"
      :knowledge-base-name="readerKbName"
      @close="closeReader"
      @download="downloadCitedDocument"
    />
  </section>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue';
import ticketApiService from '@/services/ticketApi.js';
import userApiService from '@/services/userApi.js';
import knowledgeApiService from '@/services/knowledgeApi.js';
import { getApiErrorMessage } from '@/services/apiErrorService.js';
import TicketConfirmModal from './TicketConfirmModal.vue';
import TicketKnowledgePublishModal from './TicketKnowledgePublishModal.vue';
import DocumentReaderDrawer from '../knowledge/DocumentReaderDrawer.vue';

const props = defineProps({
  initialTicketId: { type: Number, default: null },
  currentUser: { type: Object, default: null }
});

const emit = defineEmits(['close', 'queue-updated']);

const lifecycleSteps = [
  { key: 'OPEN', code: '01', label: '待接单' },
  { key: 'IN_PROGRESS', code: '02', label: '处理中' },
  { key: 'PENDING_CONFIRMATION', code: '03', label: '待确认' },
  { key: 'CLOSED', code: '04', label: '已关闭' }
];

const PAGE_SIZE = 50;
const currentUserId = ref(null);
const isMaintainer = ref(false);
const scope = ref('mine');
const statusFilter = ref('');
const items = ref([]);
const currentPage = ref(0);
const totalCount = ref(0);
const hasNextPage = ref(false);
const loadedQueryKey = ref('');
const queueTotal = ref(0);
const loadingList = ref(false);
const loadingMore = ref(false);
const listError = ref('');
const mobileDetailOpen = ref(false);
const inspectorTab = ref('details');
let listRequestSeq = 0;

const currentQueryKey = computed(() => `${scope.value}::${scope.value === 'queue' ? '' : statusFilter.value}`);
const hasMore = computed(() => hasNextPage.value && loadedQueryKey.value === currentQueryKey.value);

const selectedTicket = ref(null);
const loadingDetail = ref(false);
const detailError = ref('');
const actionBusy = ref(false);
const actionNotice = ref('');
const actionError = ref('');

const replyContent = ref('');
const replyInternal = ref(false);
const pendingSummary = ref('');
const reopenReason = ref('');
const manualModalVisible = ref(false);
const publishModalVisible = ref(false);
const publications = ref([]);
const loadingPublications = ref(false);
const publicationsError = ref('');
const retryingPublicationId = ref(null);

const readerDoc = ref(null);
const readerKbName = ref('');
const readerContent = ref('');
const readerLoading = ref(false);
const readerError = ref('');
let readerSeq = 0;

const draftsByTicketId = new Map();
let openRequestSeq = 0;

const saveDraftForTicket = (ticketId) => {
  if (!ticketId) return;
  const hasAnyDraft = Boolean(
    replyContent.value || replyInternal.value || pendingSummary.value || reopenReason.value
  );
  if (hasAnyDraft) {
    draftsByTicketId.set(ticketId, {
      replyContent: replyContent.value,
      replyInternal: replyInternal.value,
      pendingSummary: pendingSummary.value,
      reopenReason: reopenReason.value
    });
  } else {
    draftsByTicketId.delete(ticketId);
  }
};

const restoreDraftForTicket = (ticketId) => {
  const saved = ticketId ? draftsByTicketId.get(ticketId) : null;
  replyContent.value = saved?.replyContent || '';
  replyInternal.value = Boolean(saved?.replyInternal);
  pendingSummary.value = saved?.pendingSummary || '';
  reopenReason.value = saved?.reopenReason || '';
};

const clearDraftFieldForTicket = (ticketId, field) => {
  if (!ticketId) return;
  if (selectedTicket.value?.id === ticketId) {
    if (field === 'reply') {
      replyContent.value = '';
      replyInternal.value = false;
    } else if (field === 'pending') {
      pendingSummary.value = '';
    } else if (field === 'reopen') {
      reopenReason.value = '';
    }
    saveDraftForTicket(ticketId);
    return;
  }
  const saved = draftsByTicketId.get(ticketId);
  if (!saved) return;
  const next = { ...saved };
  if (field === 'reply') {
    next.replyContent = '';
    next.replyInternal = false;
  } else if (field === 'pending') {
    next.pendingSummary = '';
  } else if (field === 'reopen') {
    next.reopenReason = '';
  }
  if (next.replyContent || next.replyInternal || next.pendingSummary || next.reopenReason) {
    draftsByTicketId.set(ticketId, next);
  } else {
    draftsByTicketId.delete(ticketId);
  }
};

const availableTabs = computed(() => {
  if (isMaintainer.value) {
    return [
      { value: 'queue', label: '待接单' },
      { value: 'assigned', label: '我负责' },
      { value: 'mine', label: '我提交' },
      { value: 'all', label: '全部' }
    ];
  }
  return [{ value: 'mine', label: '我提交' }];
});

const stepIndexMap = { OPEN: 0, IN_PROGRESS: 1, PENDING_CONFIRMATION: 2, CLOSED: 3 };
const stepStateClass = (idx) => {
  const currentIdx = stepIndexMap[selectedTicket.value?.status] ?? 0;
  if (selectedTicket.value?.status === 'CLOSED') return 'is-done';
  if (idx < currentIdx) return 'is-done';
  if (idx === currentIdx) return 'is-current';
  return '';
};

const timelineEntries = computed(() => {
  const detail = selectedTicket.value;
  if (!detail) return [];
  const list = [];
  for (const c of detail.comments || []) {
    list.push({
      key: `c-${c.id}`,
      kind: 'comment',
      createdAt: c.createdAt,
      sortTs: c.createdAt ? new Date(c.createdAt).getTime() : 0,
      authorId: c.authorId,
      authorName: c.authorName || `#${c.authorId}`,
      visibility: c.visibility,
      content: c.content
    });
  }
  for (const ev of detail.events || []) {
    const operatorId = ev.operatorId ?? ev.actorId ?? null;
    const operatorName = ev.operatorName || ev.actorName || (operatorId != null ? `#${operatorId}` : '系统');
    list.push({
      key: `e-${ev.id}`,
      kind: 'event',
      createdAt: ev.createdAt,
      sortTs: ev.createdAt ? new Date(ev.createdAt).getTime() : 0,
      eventType: ev.eventType,
      actorName: operatorName,
      note: ev.note || ''
    });
  }
  list.sort((a, b) => a.sortTs - b.sortTs);
  return list;
});

const isMaintainerReply = (entry) => {
  if (entry.kind !== 'comment' || entry.visibility === 'INTERNAL') return false;
  if (entry.authorId != null && selectedTicket.value?.requesterId != null) {
    return Number(entry.authorId) !== Number(selectedTicket.value.requesterId);
  }
  if (entry.authorName && selectedTicket.value?.requesterName) {
    return entry.authorName !== selectedTicket.value.requesterName;
  }
  return false;
};

const feedItemClass = (entry) => {
  if (entry.kind === 'event') return 'align-center';
  if (entry.visibility === 'INTERNAL') return 'align-right';
  return isMaintainerReply(entry) ? 'align-right' : 'align-left';
};

const bubbleClass = (entry) => {
  if (entry.visibility === 'INTERNAL') return 'is-internal';
  return isMaintainerReply(entry) ? 'is-outgoing' : 'is-incoming';
};

const canClaim = computed(() => (
  isMaintainer.value
  && selectedTicket.value?.status === 'OPEN'
  && !selectedTicket.value?.assigneeId
));

const canTakeover = computed(() => (
  isMaintainer.value
  && selectedTicket.value?.status === 'IN_PROGRESS'
  && selectedTicket.value?.assigneeMaintainerActive === false
  && selectedTicket.value?.assigneeId !== currentUserId.value
));

const canMarkPending = computed(() => (
  isMaintainer.value
  && selectedTicket.value?.status === 'IN_PROGRESS'
  && selectedTicket.value?.assigneeId === currentUserId.value
));

const canConfirmClose = computed(() => (
  selectedTicket.value?.status === 'PENDING_CONFIRMATION'
  && selectedTicket.value?.requesterId === currentUserId.value
));

const canReopen = computed(() => canConfirmClose.value);

const canPublishKnowledge = computed(() => (
  isMaintainer.value && selectedTicket.value?.status === 'CLOSED'
));

const ingestionStatusLabel = (status) => ({
  INGESTING: '入库中',
  ACTIVE: '已可检索',
  FAILED: '失败',
  DELETED: '已删除'
}[status] || status || '入库中');

const scopeLabel = (scopeName) => ({
  TEAM_ALL: '团队手册',
  MAINTAINER_ONLY: '内部笔记',
  PRIVATE: '个人私有'
}[scopeName] || scopeName);

const scopePillClass = (scopeName) => ({
  TEAM_ALL: 'scope-team',
  MAINTAINER_ONLY: 'scope-internal',
  PRIVATE: 'scope-private'
}[scopeName] || 'scope-private');

const statusLabel = (status) => ({
  OPEN: '待接单',
  IN_PROGRESS: '处理中',
  PENDING_CONFIRMATION: '待确认',
  CLOSED: '已关闭'
}[status] || status);

const eventLabel = (type) => ({
  CREATED: '创建了工单',
  CLAIMED: '接手处理',
  TAKEN_OVER: '接管了工单',
  COMMENTED: '添加了回复',
  MARKED_PENDING_CONFIRMATION: '提交待确认',
  CONFIRMED_CLOSED: '确认关闭',
  REOPENED_BY_REQUESTER: '退回处理中',
  KNOWLEDGE_PUBLISHED: '发布了知识条目',
  MARKED_PENDING: '提交待确认',
  PENDING_CONFIRMATION: '提交待确认',
  REOPENED: '退回处理中',
  CLOSED: '确认关闭'
}[type] || type);

const citationStatusLabel = (status) => ({
  AVAILABLE: '有效',
  VERSION_RETIRED: '旧版',
  UNAVAILABLE: '不可用'
}[status] || status);

const formatTime = (raw) => {
  if (!raw) return '';
  const d = new Date(raw);
  if (Number.isNaN(d.getTime())) return String(raw);
  return d.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' });
};

const formatShortTime = (raw) => {
  if (!raw) return '';
  const d = new Date(raw);
  if (Number.isNaN(d.getTime())) return '';
  const diffMin = Math.floor((Date.now() - d.getTime()) / 60000);
  if (diffMin < 1) return '刚刚';
  if (diffMin < 60) return `${diffMin}m`;
  const diffHr = Math.floor(diffMin / 60);
  if (diffHr < 24) return `${diffHr}h`;
  return `${Math.floor(diffHr / 24)}d`;
};

const closeReader = () => {
  readerSeq += 1;
  readerDoc.value = null;
  readerKbName.value = '';
  readerLoading.value = false;
};

const openCitedDocument = async (src) => {
  const seq = ++readerSeq;
  readerError.value = '';
  readerKbName.value = src.knowledgeBaseName || '';
  readerDoc.value = { id: src.documentId, fileName: src.documentTitle || '参考文档', fileSize: 0 };
  readerContent.value = '';
  readerLoading.value = true;
  try {
    const response = await knowledgeApiService.getDocument(src.documentId);
    if (seq !== readerSeq) return;
    readerDoc.value = response.data;
    readerContent.value = response.data?.content || '';
  } catch {
    if (seq !== readerSeq) return;
    readerDoc.value = null;
    readerError.value = '来源不可用。';
  } finally {
    if (seq === readerSeq) readerLoading.value = false;
  }
};

const downloadCitedDocument = async (doc) => {
  readerError.value = '';
  try {
    await knowledgeApiService.triggerDocumentDownload(doc);
  } catch {
    readerError.value = '下载失败。';
  }
};

const applyProfile = (profile) => {
  if (!profile) return;
  currentUserId.value = profile.userId ?? profile.id ?? null;
  const roles = Array.isArray(profile.roles) ? profile.roles : [];
  isMaintainer.value = roles.includes('MAINTAINER');
  if (isMaintainer.value && !props.initialTicketId) {
    scope.value = 'queue';
  }
};

const loadProfile = async () => {
  if (props.currentUser) {
    applyProfile(props.currentUser);
    return;
  }
  const me = await userApiService.getMe();
  if (me?.success && me.data) {
    applyProfile(me.data);
  }
};

const resetListState = () => {
  items.value = [];
  currentPage.value = 0;
  totalCount.value = 0;
  hasNextPage.value = false;
  loadedQueryKey.value = '';
  listError.value = '';
};

const loadList = async ({ append = false } = {}) => {
  const reqScope = scope.value;
  const reqStatus = reqScope === 'queue' ? '' : statusFilter.value;
  const reqQueryKey = `${reqScope}::${reqStatus}`;
  if (append && loadedQueryKey.value !== reqQueryKey) {
    return;
  }
  if (!append && loadedQueryKey.value !== reqQueryKey) {
    resetListState();
  }

  const reqSeq = ++listRequestSeq;
  const targetPage = append ? currentPage.value + 1 : 0;

  if (append) {
    loadingMore.value = true;
  } else {
    loadingList.value = true;
    loadingMore.value = false;
  }
  listError.value = '';
  try {
    const page = await ticketApiService.listTickets({
      scope: reqScope,
      status: reqStatus,
      page: targetPage,
      size: PAGE_SIZE
    });
    if (reqSeq !== listRequestSeq) return;
    const fetched = Array.isArray(page.items) ? page.items : [];
    const resolvedPage = Number(page.page ?? targetPage);
    const resolvedSize = Number(page.size || PAGE_SIZE);
    const resolvedTotal = Number(page.total ?? (append ? items.value.length + fetched.length : fetched.length));
    if (append) {
      const seenIds = new Set(items.value.map((item) => item.id));
      const merged = [...items.value];
      for (const item of fetched) {
        if (!seenIds.has(item.id)) {
          seenIds.add(item.id);
          merged.push(item);
        }
      }
      items.value = merged;
    } else {
      items.value = fetched;
    }
    currentPage.value = resolvedPage;
    totalCount.value = resolvedTotal;
    loadedQueryKey.value = reqQueryKey;
    hasNextPage.value = fetched.length > 0 && (resolvedPage + 1) * resolvedSize < resolvedTotal;
    if (reqScope === 'queue') {
      queueTotal.value = resolvedTotal;
    }
  } catch (error) {
    if (reqSeq !== listRequestSeq) return;
    listError.value = getApiErrorMessage(error, '加载工单列表失败');
  } finally {
    if (reqSeq === listRequestSeq) {
      loadingList.value = false;
      loadingMore.value = false;
    }
  }
};

const loadMoreList = () => {
  if (loadingList.value || loadingMore.value || !hasMore.value) return;
  loadList({ append: true });
};

const loadPublications = async (ticketId, requestSeq = openRequestSeq) => {
  if (!ticketId || !isMaintainer.value) {
    publications.value = [];
    publicationsError.value = '';
    return;
  }
  loadingPublications.value = true;
  publicationsError.value = '';
  try {
    const list = await ticketApiService.listPublications(ticketId);
    if (requestSeq !== openRequestSeq || selectedTicket.value?.id !== ticketId) return;
    publications.value = Array.isArray(list) ? list : [];
  } catch (error) {
    if (requestSeq !== openRequestSeq || selectedTicket.value?.id !== ticketId) return;
    publicationsError.value = getApiErrorMessage(error, '加载沉淀记录失败');
  } finally {
    if (requestSeq === openRequestSeq) {
      loadingPublications.value = false;
    }
  }
};

const refreshPublications = () => {
  if (selectedTicket.value?.id && canPublishKnowledge.value) {
    loadPublications(selectedTicket.value.id, openRequestSeq);
  }
};

const handleKnowledgePublished = async (createdPub) => {
  publishModalVisible.value = false;
  inspectorTab.value = 'knowledge';
  actionNotice.value = `已发布《${createdPub?.title || ''}》`;
  if (selectedTicket.value?.id) {
    await loadPublications(selectedTicket.value.id, openRequestSeq);
  }
};

const handleRetryPublication = async (publicationId) => {
  if (!selectedTicket.value?.id || !publicationId) return;
  retryingPublicationId.value = publicationId;
  actionError.value = '';
  actionNotice.value = '';
  try {
    await ticketApiService.retryPublication(selectedTicket.value.id, publicationId);
    actionNotice.value = '已重新触发入库';
    await loadPublications(selectedTicket.value.id, openRequestSeq);
  } catch (error) {
    actionError.value = getApiErrorMessage(error, '重试失败');
  } finally {
    retryingPublicationId.value = null;
  }
};

const openTicket = async (id) => {
  if (!id) return;
  const previousId = selectedTicket.value?.id;
  if (previousId && previousId !== id) {
    saveDraftForTicket(previousId);
  }
  const requestSeq = ++openRequestSeq;
  loadingDetail.value = true;
  detailError.value = '';
  actionError.value = '';
  actionNotice.value = '';
  readerError.value = '';
  publications.value = [];
  publicationsError.value = '';
  try {
    const detail = await ticketApiService.getTicketDetail(id);
    if (requestSeq !== openRequestSeq) return;
    selectedTicket.value = detail;
    restoreDraftForTicket(detail.id);
    if (isMaintainer.value && detail.status === 'CLOSED') {
      loadPublications(detail.id, requestSeq);
    } else if (inspectorTab.value === 'knowledge' && detail.status !== 'CLOSED') {
      inspectorTab.value = 'details';
    }
  } catch (error) {
    if (requestSeq !== openRequestSeq) return;
    detailError.value = getApiErrorMessage(error, '加载详情失败');
  } finally {
    if (requestSeq === openRequestSeq) {
      loadingDetail.value = false;
    }
  }
};

const selectQueueTicket = (id) => {
  mobileDetailOpen.value = true;
  openTicket(id);
};

const selectScope = (nextScope) => {
  scope.value = nextScope;
  resetListState();
  loadList();
};

const handleStatusFilterChange = () => {
  resetListState();
  loadList();
};

const runAction = async (fn, successMsg) => {
  const originTicketId = selectedTicket.value?.id ?? null;
  const originSeq = openRequestSeq;
  actionBusy.value = true;
  actionError.value = '';
  actionNotice.value = '';
  try {
    const updated = await fn();
    const stillOnOrigin = originSeq === openRequestSeq
      && (!originTicketId || selectedTicket.value?.id === originTicketId);
    if (stillOnOrigin) {
      if (updated?.id) {
        selectedTicket.value = updated;
        if (isMaintainer.value && updated.status === 'CLOSED') {
          loadPublications(updated.id, originSeq);
        } else {
          publications.value = [];
        }
      }
      actionNotice.value = successMsg;
    }
    await loadList();
    emit('queue-updated');
  } catch (error) {
    const stillOnOrigin = originSeq === openRequestSeq
      && (!originTicketId || selectedTicket.value?.id === originTicketId);
    if (stillOnOrigin) {
      actionError.value = getApiErrorMessage(error, '操作失败，请刷新重试');
      if (error?.response?.status === 409 && originTicketId) {
        await openTicket(originTicketId);
        await loadList();
      }
    }
  } finally {
    actionBusy.value = false;
  }
};

const handleClaim = () => runAction(
  () => ticketApiService.claimTicket(selectedTicket.value.id, selectedTicket.value.version),
  '已接单'
);

const handleTakeover = () => runAction(
  () => ticketApiService.takeoverTicket(selectedTicket.value.id, selectedTicket.value.version),
  '已接管'
);

const handleMarkPending = () => runAction(async () => {
  const ticketId = selectedTicket.value.id;
  const updated = await ticketApiService.markPendingConfirmation(ticketId, {
    resolutionSummary: pendingSummary.value
  });
  clearDraftFieldForTicket(ticketId, 'pending');
  return updated;
}, '已提交待确认');

const handleConfirmClose = () => runAction(
  () => ticketApiService.confirmClose(selectedTicket.value.id),
  '已关闭'
);

const handleReopen = () => runAction(async () => {
  const ticketId = selectedTicket.value.id;
  const updated = await ticketApiService.reopenTicket(ticketId, reopenReason.value);
  clearDraftFieldForTicket(ticketId, 'reopen');
  return updated;
}, '已退回处理中');

const handleAddComment = () => {
  if (!replyContent.value || actionBusy.value) return;
  return runAction(async () => {
    const ticketId = selectedTicket.value.id;
    await ticketApiService.addComment(ticketId, {
      content: replyContent.value,
      visibility: isMaintainer.value && replyInternal.value ? 'INTERNAL' : 'PUBLIC'
    });
    clearDraftFieldForTicket(ticketId, 'reply');
    return ticketApiService.getTicketDetail(ticketId);
  }, '已发送');
};

const openManualCreate = () => {
  manualModalVisible.value = true;
};

const handleManualCreated = async (created) => {
  manualModalVisible.value = false;
  scope.value = 'mine';
  await loadList();
  emit('queue-updated');
  if (created?.id) {
    openRequestSeq += 1;
    if (selectedTicket.value?.id && selectedTicket.value.id !== created.id) {
      saveDraftForTicket(selectedTicket.value.id);
    }
    selectedTicket.value = created;
    mobileDetailOpen.value = true;
    publications.value = [];
    publicationsError.value = '';
    restoreDraftForTicket(created.id);
  }
};

watch(() => props.initialTicketId, (id) => {
  if (id) {
    mobileDetailOpen.value = true;
    openTicket(id);
  }
});

onMounted(async () => {
  await loadProfile();
  await loadList();
  if (props.initialTicketId) {
    mobileDetailOpen.value = true;
    await openTicket(props.initialTicketId);
  } else if (items.value.length > 0) {
    await openTicket(items.value[0].id);
  }
});
</script>

<style scoped>
.ticket-panel {
  background: var(--canvas);
  color: var(--text-primary);
  display: flex;
  flex: 1;
  min-height: 0;
  min-width: 0;
}

.ticket-workspace {
  display: grid;
  flex: 1;
  grid-template-columns: 300px minmax(0, 1fr) 288px;
  min-height: 0;
  min-width: 0;
}

/* ── 左栏队列（Chatwoot 风格） ── */
.ticket-queue {
  background: var(--surface-1);
  border-right: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.queue-header {
  align-items: center;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  flex: 0 0 var(--header-height);
  height: var(--header-height);
  justify-content: space-between;
  padding: 0 12px 0 14px;
}

.queue-title-row {
  align-items: center;
  display: flex;
  gap: 7px;
}

.queue-title-row h2 {
  color: var(--text-strong);
  font-size: 14px;
  font-weight: 600;
  margin: 0;
}

.queue-total-pill {
  background: var(--surface-3);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  color: var(--text-secondary);
  font-size: 11px;
  padding: 1px 5px;
}

.queue-header-actions {
  align-items: center;
  display: flex;
  gap: 6px;
}

.icon-btn {
  align-items: center;
  background: transparent;
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  cursor: pointer;
  display: inline-flex;
  font-size: 12px;
  height: 28px;
  justify-content: center;
  width: 28px;
}

.icon-btn:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.queue-tabs {
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 2px;
  padding: 0 10px;
}

.underline-tab {
  align-items: center;
  background: transparent;
  border: 0;
  border-bottom: 2px solid transparent;
  color: var(--text-secondary);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
  gap: 5px;
  height: 38px;
  padding: 0 8px;
  transition: color var(--transition-fast), border-color var(--transition-fast);
}

.underline-tab:hover {
  color: var(--text-strong);
}

.underline-tab.active {
  border-bottom-color: var(--focus-ring);
  color: var(--text-strong);
}

.tab-pill {
  background: var(--surface-3);
  border-radius: var(--border-radius-full);
  color: var(--text-secondary);
  font-size: 10.5px;
  padding: 1px 6px;
}

.underline-tab.active .tab-pill {
  background: var(--info-bg);
  color: var(--link-color);
}

.queue-filter-bar {
  border-bottom: 1px solid var(--border-subtle);
  padding: 8px 10px;
}

.filter-select-sm {
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  color: var(--text-primary);
  font: inherit;
  font-size: 12px;
  height: 28px;
  padding: 0 8px;
  width: 100%;
}

.queue-scroll {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow-y: auto;
}

.queue-row {
  align-items: flex-start;
  background: transparent;
  border: 0;
  border-bottom: 1px solid var(--border-subtle);
  color: var(--text-primary);
  cursor: pointer;
  display: flex;
  gap: 10px;
  padding: 11px 12px;
  text-align: left;
  transition: background-color var(--transition-fast);
  width: 100%;
}

.queue-row:hover {
  background: var(--surface-2);
}

.queue-row.active {
  background: var(--surface-3);
}

.queue-load-more {
  border-top: 1px solid var(--border-subtle);
  display: flex;
  justify-content: center;
  padding: 10px 12px 14px;
}

.load-more-btn {
  justify-content: center;
  width: 100%;
}

.row-avatar {
  align-items: center;
  background: var(--surface-3);
  border: 1px solid var(--border-default);
  border-radius: var(--border-radius-full);
  color: var(--text-secondary);
  display: inline-flex;
  flex: 0 0 28px;
  font-size: 10px;
  font-weight: 600;
  height: 28px;
  justify-content: center;
  margin-top: 2px;
}

.row-body {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}

.row-top {
  align-items: baseline;
  display: flex;
  justify-content: space-between;
  gap: 8px;
}

.row-requester {
  color: var(--text-strong);
  font-size: 12.5px;
  font-weight: 600;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.row-time {
  color: var(--text-muted);
  flex-shrink: 0;
  font-size: 11px;
}

.row-title {
  color: var(--text-secondary);
  font-size: 12.5px;
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.queue-row.active .row-title {
  color: var(--text-primary);
}

.row-foot {
  align-items: center;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 2px;
}

.ticket-no {
  color: var(--text-muted);
  font-size: 10.5px;
}

.status-dot-pill {
  align-items: center;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-xs);
  color: var(--text-secondary);
  display: inline-flex;
  font-size: 10.5px;
  font-weight: 500;
  gap: 5px;
  height: 20px;
  padding: 0 6px;
  white-space: nowrap;
}

.status-dot-pill::before {
  border-radius: 50%;
  content: '';
  height: 5px;
  width: 5px;
}

.status-open::before { background: var(--p-amber-ink); }
.status-in_progress::before { background: var(--focus-ring); }
.status-pending_confirmation::before { background: var(--p-cobalt-400); }
.status-closed {
  background: var(--success-bg);
  border-color: var(--success-border);
  color: var(--success-text);
}
.status-closed::before { background: var(--success-color); }

.orphan-pill {
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-xs);
  color: var(--danger-text);
  font-size: 10px;
  font-weight: 600;
  padding: 1px 5px;
}

/* ── 中栏对话流（Chatwoot 风格） ── */
.ticket-main {
  background: var(--canvas);
  display: flex;
  flex-direction: column;
  min-height: 0;
  min-width: 0;
}

.thread-header {
  align-items: center;
  background: var(--canvas);
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  flex: 0 0 56px;
  gap: 12px;
  justify-content: space-between;
  padding: 0 16px;
}

.thread-header-left {
  align-items: center;
  display: flex;
  gap: 10px;
  min-width: 0;
}

.mobile-back-btn {
  display: none;
}

.thread-title-block {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.thread-title-line {
  align-items: center;
  display: flex;
  gap: 8px;
  min-width: 0;
}

.thread-title-line h3 {
  color: var(--text-strong);
  font-size: 14.5px;
  font-weight: 600;
  margin: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.thread-sub {
  align-items: center;
  color: var(--text-muted);
  display: flex;
  gap: 6px;
  font-size: 11px;
}

.thread-header-actions {
  display: flex;
  flex-shrink: 0;
  gap: 8px;
}

.lifecycle-strip {
  align-items: center;
  background: var(--surface-1);
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 16px;
  list-style: none;
  margin: 0;
  padding: 6px 16px;
}

.strip-step {
  align-items: center;
  color: var(--text-muted);
  display: inline-flex;
  font-size: 11.5px;
  gap: 5px;
}

.strip-code {
  font-size: 10.5px;
}

.strip-step.is-current {
  color: var(--text-strong);
  font-weight: 600;
}

.strip-step.is-current .strip-code {
  color: var(--link-color);
}

.strip-step.is-done {
  color: var(--success-text);
}

.banner-notice {
  background: var(--success-bg);
  border-bottom: 1px solid var(--success-border);
  color: var(--success-text);
  font-size: 12px;
  padding: 7px 16px;
}

.banner-error {
  background: var(--danger-bg);
  border-bottom: 1px solid var(--danger-border);
  color: var(--danger-text);
  font-size: 12px;
  padding: 7px 16px;
}

.thread-scroll {
  display: flex;
  flex: 1;
  flex-direction: column;
  gap: 14px;
  min-height: 0;
  overflow-y: auto;
  padding: 16px 20px 20px;
}

.ticket-opening-card {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-md);
  padding: 13px 15px;
}

.opening-meta {
  align-items: center;
  display: flex;
  justify-content: space-between;
  margin-bottom: 8px;
}

.opening-meta strong {
  color: var(--text-strong);
  font-size: 13px;
}

.opening-meta span {
  color: var(--text-muted);
  font-size: 11px;
}

.tried-block {
  border-top: 1px solid var(--border-subtle);
  margin-top: 10px;
  padding-top: 10px;
}

.tried-label {
  color: var(--text-muted);
  display: block;
  font-size: 11px;
  font-weight: 600;
  margin-bottom: 4px;
}

.prose-pre {
  color: var(--text-primary);
  font-family: var(--font-family);
  font-size: 13.5px;
  line-height: 1.6;
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
}

.chatwoot-feed {
  display: flex;
  flex-direction: column;
  gap: 10px;
  list-style: none;
  margin: 0;
  padding: 0;
}

.feed-item {
  display: flex;
}

.feed-item.align-center { justify-content: center; }
.feed-item.align-left { justify-content: flex-start; }
.feed-item.align-right { justify-content: flex-end; }

/* 居中胶囊系统事件（Chatwoot 风格） */
.event-pill {
  align-items: center;
  background: var(--surface-3);
  border: 1px solid var(--border-subtle);
  border-radius: var(--border-radius-full);
  color: var(--text-secondary);
  display: inline-flex;
  flex-wrap: wrap;
  font-size: 11.5px;
  gap: 5px;
  padding: 4px 12px;
}

.event-pill time {
  color: var(--text-muted);
  font-size: 10.5px;
  margin-left: 4px;
}

/* 消息气泡 */
.msg-bubble {
  border: 1px solid transparent;
  border-radius: var(--radius-md);
  max-width: min(82%, 560px);
  padding: 10px 13px;
}

.msg-bubble.is-incoming {
  background: var(--surface-3);
  border-color: var(--border-default);
}

.msg-bubble.is-outgoing {
  background: var(--reply-bg);
  border-color: var(--reply-border);
}

/* 暖褐琥珀内部备注（Chatwoot Private Note 风格） */
.msg-bubble.is-internal {
  background: var(--scope-internal-bg);
  border-color: var(--scope-internal-border);
}

.bubble-head {
  align-items: center;
  display: flex;
  gap: 8px;
  margin-bottom: 5px;
}

.bubble-head strong {
  color: var(--text-strong);
  font-size: 12px;
}

.private-tag {
  align-items: center;
  color: var(--scope-internal-fg);
  display: inline-flex;
  font-size: 11px;
  font-weight: 600;
  gap: 4px;
}

.bubble-head time {
  color: var(--text-muted);
  font-size: 10.5px;
  margin-left: auto;
}

/* 底部一体化输入器（Chatwoot 风格） */
.thread-composer {
  background: var(--surface-2);
  border-top: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  margin: 0 16px 14px;
  border: 1px solid var(--border-default);
  border-radius: var(--radius-md);
  transition: background-color var(--transition-fast), border-color var(--transition-fast);
}

.thread-composer.is-private {
  background: var(--scope-internal-bg);
  border-color: var(--scope-internal-border);
}

.composer-top-bar {
  align-items: center;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  padding: 7px 10px;
}

.thread-composer.is-private .composer-top-bar {
  border-bottom-color: var(--scope-internal-border);
}

.mode-switch {
  background: var(--surface-3);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  display: inline-flex;
  gap: 2px;
  padding: 2px;
}

.mode-btn {
  align-items: center;
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  color: var(--text-secondary);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  gap: 5px;
  height: 24px;
  padding: 0 9px;
}

.mode-btn.active {
  background: var(--canvas);
  color: var(--text-strong);
}

.mode-btn.mode-private.active {
  background: var(--scope-internal-bg);
  color: var(--scope-internal-fg);
}

.composer-role-label {
  color: var(--text-muted);
  font-size: 12px;
}

.composer-textarea {
  background: transparent;
  border: 0;
  color: var(--text-strong);
  font: inherit;
  font-size: 13.5px;
  line-height: 1.55;
  outline: none;
  padding: 10px 12px;
  resize: none;
}

.composer-textarea::placeholder {
  color: var(--text-muted);
}

.composer-bottom-bar {
  align-items: center;
  display: flex;
  justify-content: space-between;
  padding: 6px 10px 8px;
}

.shortcut-hint {
  color: var(--text-muted);
  font-size: 11px;
}

.composer-send-btn {
  background: var(--accent);
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--text-on-accent);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  height: 28px;
  padding: 0 12px;
  transition: background-color var(--transition-fast);
}

.composer-send-btn:hover:not(:disabled) {
  background: var(--accent-hover);
}

.composer-send-btn.is-private {
  background: var(--scope-internal-fg);
  color: var(--canvas);
}

.composer-send-btn:disabled {
  background: var(--surface-3);
  color: var(--text-muted);
  cursor: not-allowed;
}

/* ── 右栏检查器（Chatwoot + Zammad 风格） ── */
.ticket-inspector {
  background: var(--surface-1);
  border-left: 1px solid var(--border-subtle);
  display: flex;
  flex-direction: column;
  min-height: 0;
}

.inspector-tabs {
  border-bottom: 1px solid var(--border-subtle);
  display: grid;
  flex: 0 0 var(--header-height);
  gap: 4px;
  grid-template-columns: 1fr 1fr;
  height: var(--header-height);
  padding: 8px 10px;
}

.inspector-tab {
  align-items: center;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--radius-sm);
  color: var(--text-secondary);
  cursor: pointer;
  display: inline-flex;
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
  gap: 5px;
  justify-content: center;
}

.inspector-tab.active {
  background: var(--surface-3);
  border-color: var(--border-default);
  color: var(--text-strong);
  font-weight: 600;
}

.inspector-scroll {
  display: flex;
  flex: 1;
  flex-direction: column;
  min-height: 0;
  overflow-y: auto;
}

.insp-section {
  border-bottom: 1px solid var(--border-subtle);
  padding: 12px 14px;
}

.insp-section-head {
  align-items: center;
  display: flex;
  justify-content: space-between;
  margin-bottom: 8px;
}

.insp-micro-label {
  color: var(--text-muted);
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.03em;
}

.muted-count {
  color: var(--text-muted);
  font-size: 11px;
}

.insp-inline-actions {
  align-items: center;
  display: flex;
  gap: 6px;
}

.inline-action-link {
  background: transparent;
  border: 0;
  color: var(--link-color);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  padding: 0;
}

.inline-action-link:hover {
  text-decoration: underline;
}

.icon-btn-xs {
  align-items: center;
  background: transparent;
  border: 0;
  border-radius: var(--radius-xs);
  color: var(--text-muted);
  cursor: pointer;
  display: inline-flex;
  font-size: 11px;
  height: 22px;
  justify-content: center;
  width: 22px;
}

.icon-btn-xs:hover {
  background: var(--surface-3);
  color: var(--text-strong);
}

.prop-grid {
  display: grid;
  gap: 8px;
  margin: 0;
}

.prop-row {
  align-items: baseline;
  display: flex;
  font-size: 12.5px;
  justify-content: space-between;
  gap: 8px;
}

.prop-row dt {
  color: var(--text-muted);
}

.prop-row dd {
  color: var(--text-primary);
  margin: 0;
  text-align: right;
}

.inline-danger {
  color: var(--danger-text);
  font-size: 11px;
  margin-left: 4px;
}

.insp-empty {
  color: var(--text-muted);
  font-size: 12px;
  margin: 0;
}

/* Zammad 紧凑关联知识列表 */
.zammad-list {
  display: flex;
  flex-direction: column;
  list-style: none;
  margin: 0;
  padding: 0;
}

.zammad-row {
  align-items: center;
  border-bottom: 1px solid var(--border-subtle);
  display: flex;
  gap: 7px;
  min-height: 32px;
  padding: 4px 0;
}

.zammad-row:last-child {
  border-bottom: 0;
}

.zammad-icon {
  color: var(--text-muted);
  flex-shrink: 0;
  font-size: 12px;
}

.zammad-link {
  background: transparent;
  border: 0;
  color: var(--link-color);
  cursor: pointer;
  flex: 1;
  font: inherit;
  font-size: 12.5px;
  overflow: hidden;
  padding: 0;
  text-align: left;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.zammad-link:hover {
  text-decoration: underline;
}

.zammad-unavailable {
  color: var(--text-muted);
  flex: 1;
  font-size: 12px;
}

.zammad-status {
  color: var(--text-muted);
  flex-shrink: 0;
  font-size: 10.5px;
}

.zammad-status.available { color: var(--success-text); }
.zammad-status.version_retired { color: var(--scope-internal-fg); }

/* Chatwoot 可折叠手风琴 */
.insp-accordion {
  border-bottom: 1px solid var(--border-subtle);
}

.insp-accordion summary {
  align-items: center;
  color: var(--text-primary);
  cursor: pointer;
  display: flex;
  font-size: 12.5px;
  font-weight: 500;
  justify-content: space-between;
  list-style: none;
  padding: 11px 14px;
}

.insp-accordion summary:hover {
  background: var(--surface-2);
}

.acc-plus {
  color: var(--text-muted);
  font-family: var(--font-mono);
}

.acc-body {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 0 14px 12px;
}

.acc-textarea {
  background: var(--surface-2);
  border: 1px solid var(--border-default);
  border-radius: var(--radius-sm);
  color: var(--text-strong);
  font: inherit;
  font-size: 12.5px;
  padding: 7px 9px;
  resize: vertical;
}

.acc-textarea:focus {
  border-color: var(--border-strong);
  outline: none;
}

.full-btn {
  width: 100%;
}

/* 知识沉淀列表 */
.pub-list {
  display: flex;
  flex-direction: column;
  gap: 8px;
  list-style: none;
  margin: 0;
  padding: 0;
}

.pub-row {
  background: var(--surface-2);
  border: 1px solid var(--border-subtle);
  border-radius: var(--radius-sm);
  display: flex;
  flex-direction: column;
  gap: 6px;
  padding: 9px 10px;
}

.pub-head {
  align-items: flex-start;
  display: flex;
  gap: 6px;
  justify-content: space-between;
}

.pub-title {
  color: var(--text-strong);
  font-size: 12.5px;
  font-weight: 500;
  line-height: 1.35;
  overflow-wrap: anywhere;
}

.pub-badge {
  border-radius: var(--radius-xs);
  flex-shrink: 0;
  font-size: 10px;
  font-weight: 600;
  padding: 2px 5px;
}

.pub-ingesting { background: var(--info-bg); color: var(--link-color); }
.pub-active { background: var(--success-bg); color: var(--success-text); }
.pub-failed { background: var(--danger-bg); color: var(--danger-text); }
.pub-deleted { background: var(--surface-3); color: var(--text-muted); }

.pub-meta {
  align-items: center;
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 11px;
}

.pub-kb {
  color: var(--text-secondary);
}

.pub-fail {
  align-items: center;
  background: var(--danger-bg);
  border-radius: var(--radius-xs);
  color: var(--danger-text);
  display: flex;
  font-size: 11px;
  justify-content: space-between;
  gap: 8px;
  padding: 5px 7px;
}

.inline-retry-btn {
  background: transparent;
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-xs);
  color: var(--danger-text);
  cursor: pointer;
  font: inherit;
  font-size: 11px;
  padding: 1px 6px;
}

.inline-error {
  color: var(--danger-text);
  font-size: 11.5px;
  margin: 6px 0 0;
}

.panel-state {
  color: var(--text-muted);
  font-size: 13px;
  padding: 28px 14px;
  text-align: center;
}

.panel-error,
.panel-error-pad {
  background: var(--danger-bg);
  border: 1px solid var(--danger-border);
  border-radius: var(--radius-sm);
  color: var(--danger-text);
  font-size: 12px;
  margin: 12px;
  padding: 9px 11px;
}

@media (max-width: 1279px) {
  .ticket-workspace {
    grid-template-columns: 276px minmax(0, 1fr);
    grid-template-rows: minmax(0, 1fr) auto;
  }

  .ticket-queue {
    grid-row: 1 / 3;
  }

  .ticket-inspector {
    border-left: 0;
    border-top: 1px solid var(--border-subtle);
    grid-column: 2;
    max-height: 260px;
  }
}

@media (max-width: 1023px) {
  .ticket-workspace {
    grid-template-columns: 1fr;
    grid-template-rows: minmax(0, 1fr);
  }

  .ticket-main,
  .ticket-inspector {
    display: none;
  }

  .ticket-panel.mobile-detail-open .ticket-queue {
    display: none;
  }

  .ticket-panel.mobile-detail-open .ticket-main {
    display: flex;
  }

  .ticket-panel.mobile-detail-open .ticket-inspector {
    border-left: 0;
    border-top: 1px solid var(--border-subtle);
    display: flex;
    grid-column: 1;
    max-height: none;
  }

  .ticket-panel.mobile-detail-open .ticket-workspace {
    grid-template-rows: auto auto;
    overflow-y: auto;
  }

  .mobile-back-btn {
    align-items: center;
    background: var(--surface-2);
    border: 1px solid var(--border-default);
    border-radius: var(--radius-sm);
    color: var(--text-primary);
    display: inline-flex;
    height: 30px;
    justify-content: center;
    width: 30px;
  }
}
</style>
