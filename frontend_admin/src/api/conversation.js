import http from '@/service/http'

export function getAdminConversations(params) {
  return http.get('/conversations/admin', { params })
}

export function getAdminConversationPage(params) {
  return http.get('/conversations/admin/page', { params })
}

export function deleteConversationAsAdmin(conversationId) {
  return http.delete(`/conversations/admin/${conversationId}`)
}
