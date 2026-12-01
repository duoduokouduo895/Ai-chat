import http from '@/service/http'

export function getAdminKnowledgeBasePage(params) {
  return http.get('/knowledge/admin/bases/page', { params })
}

export function updateKnowledgeBaseVisibility(knowledgeBaseId, payload) {
  return http.put(`/knowledge/bases/${knowledgeBaseId}`, payload)
}

export function getKnowledgeDocumentList(knowledgeBaseId, params) {
  return http.get(`/knowledge/bases/${knowledgeBaseId}/documents`, { params })
}

export function deleteDocument(documentId) {
  return http.delete(`/knowledge/documents/${documentId}`)
}

export function getAdminDocumentPage(params) {
  return http.get('/knowledge/admin/documents/page', { params })
}

export function getFailedCleanupOperations() {
  return http.get('/knowledge/cleanup-operations')
}

export function retryCleanupOperation(id) {
  return http.post(`/knowledge/cleanup-operations/${id}/retry`)
}
