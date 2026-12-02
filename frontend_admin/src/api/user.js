import http from '@/service/http'

export function getAdminUsers(params) {
  return http.get('/admin/users', { params })
}

export function createTeamUser(data) {
  return http.post('/admin/users', data)
}

export function updateUserRoles(userId, roles) {
  return http.put(`/admin/users/${userId}/roles`, { roles })
}

export function deleteAdminUser(userId) {
  return http.delete(`/admin/users/${userId}`)
}

export function getAdminUserConversations(userId, params) {
  return http.get(`/admin/users/${userId}/conversations`, { params })
}

export function getAdminUserKnowledgeBases(userId, params) {
  return http.get(`/admin/users/${userId}/knowledge-bases`, { params })
}
