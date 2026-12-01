import http from '@/service/http'

export function getAdminSearchOverview() {
  return http.get('/admin/search/overview')
}

export function getAdminSearchHistory(params) {
  return http.get('/admin/search/history', { params })
}

export function rebuildSearchIndexes() {
  return http.post('/admin/search/rebuild-indexes')
}

export function indexAllConversations() {
  return http.post('/admin/search/index-all-conversations')
}
