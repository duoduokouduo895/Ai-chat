import apiClient from './apiClient.js';

export const ticketApiService = {
  async buildDraftFromTurn(conversationId, turnId) {
    const response = await apiClient.post('/tickets/draft-from-turn', {
      conversationId,
      turnId
    });
    return response.data;
  },

  async createTicket(payload) {
    const response = await apiClient.post('/tickets', payload);
    return response.data;
  },

  async listTickets({ scope = 'mine', status = '', page = 0, size = 20 } = {}) {
    const params = { scope, page, size };
    if (status) {
      params.status = status;
    }
    const response = await apiClient.get('/tickets', { params });
    return response.data;
  },

  async getTicketDetail(id) {
    const response = await apiClient.get(`/tickets/${id}`);
    return response.data;
  },

  async claimTicket(id, version) {
    const response = await apiClient.post(`/tickets/${id}/claim`, version !== undefined ? { version } : {});
    return response.data;
  },

  async takeoverTicket(id, version) {
    const response = await apiClient.post(`/tickets/${id}/takeover`, version !== undefined ? { version } : {});
    return response.data;
  },

  async addComment(id, { content, visibility = 'PUBLIC' }) {
    const response = await apiClient.post(`/tickets/${id}/comments`, { content, visibility });
    return response.data;
  },

  async markPendingConfirmation(id, { resolutionSummary = '', note = '' } = {}) {
    const response = await apiClient.post(`/tickets/${id}/mark-pending`, {
      resolutionSummary: resolutionSummary || undefined,
      note: note || undefined
    });
    return response.data;
  },

  async confirmClose(id, { note = '' } = {}) {
    const response = await apiClient.post(`/tickets/${id}/confirm-close`, {
      note: note || undefined
    });
    return response.data;
  },

  async reopenTicket(id, reason) {
    const response = await apiClient.post(`/tickets/${id}/reopen`, { reason });
    return response.data;
  },

  async previewKnowledge(ticketId, targetKnowledgeBaseId) {
    const response = await apiClient.post(`/tickets/${ticketId}/knowledge-preview`, {
      targetKnowledgeBaseId
    });
    return response.data;
  },

  async publishKnowledge(ticketId, { targetKnowledgeBaseId, title, markdownContent, idempotencyKey, previewToken }) {
    const response = await apiClient.post(`/tickets/${ticketId}/publish-knowledge`, {
      targetKnowledgeBaseId,
      title,
      markdownContent,
      idempotencyKey,
      previewToken
    });
    return response.data;
  },

  async listPublications(ticketId) {
    const response = await apiClient.get(`/tickets/${ticketId}/knowledge-publications`);
    return response.data;
  },

  async retryPublication(ticketId, publicationId) {
    const response = await apiClient.post(`/tickets/${ticketId}/knowledge-publications/${publicationId}/retry`);
    return response.data;
  }
};

export default ticketApiService;
