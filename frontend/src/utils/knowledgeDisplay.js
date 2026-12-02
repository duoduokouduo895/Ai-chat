export const formatDateTime = (value) => {
  if (!value) return '未知';
  return new Date(value).toLocaleDateString('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit'
  });
};

export const formatFileSize = (bytes) => {
  if (!bytes) return '0 B';
  const units = ['B', 'KB', 'MB', 'GB'];
  const index = Math.min(Math.floor(Math.log(bytes) / Math.log(1024)), units.length - 1);
  return `${Math.round((bytes / (1024 ** index)) * 100) / 100} ${units[index]}`;
};

export const getFileIcon = (fileType = '') => ({
  pdf: 'PDF',
  doc: 'DOC',
  docx: 'DOC',
  txt: 'TXT',
  md: 'MD',
  ppt: 'PPT',
  pptx: 'PPT',
  xls: 'XLS',
  xlsx: 'XLS'
}[fileType.toLowerCase()] || 'FILE');

export const getKnowledgeStatus = (status) => ({
  ACTIVE: { label: '活跃', className: 'status-success' },
  INACTIVE: { label: '未激活', className: 'status-warning' },
  DELETED: { label: '已删除', className: 'status-danger' }
}[status] || { label: status || '未知', className: 'status-info' });

export const getParseStatus = (status) => ({
  PENDING: { label: '待解析', className: 'status-warning' },
  PROCESSING: { label: '处理中', className: 'status-info' },
  COMPLETED: { label: '已完成', className: 'status-success' },
  PARSING: { label: '解析中', className: 'status-info' },
  PARSED: { label: '已解析', className: 'status-success' },
  FAILED: { label: '解析失败', className: 'status-danger' }
}[status] || { label: status || '未知', className: 'status-info' });

export const getEmbeddingStatus = (doc) => {
  const embeddingStatus = String(doc?.embeddingStatus || '').toUpperCase();
  const parseStatus = String(doc?.parseStatus || '').toUpperCase();
  const hasChunks = doc?.chunkCount == null ? null : Number(doc.chunkCount) > 0;

  if (embeddingStatus === 'FAILED') {
    return { label: '索引失败', className: 'status-danger' };
  }
  if (embeddingStatus === 'SKIPPED') {
    return { label: '已跳过', className: 'status-info' };
  }
  if (doc?.isEmbedded === true) {
    return { label: '已可检索', className: 'status-success' };
  }
  if (embeddingStatus === 'COMPLETED') {
    if (doc?.isEmbedded === false || hasChunks === false) {
      return { label: '无可索引分块', className: 'status-info' };
    }
    return { label: '已可检索', className: 'status-success' };
  }
  if (parseStatus === 'FAILED') {
    return { label: '索引失败', className: 'status-danger' };
  }
  return { label: '入库中', className: 'status-warning' };
};

export const normalizeKnowledgeScope = (kb) => {
  if (kb?.visibilityScope) return String(kb.visibilityScope).toUpperCase();
  return kb?.isPublic ? 'TEAM_ALL' : 'PRIVATE';
};

export const canManageKnowledgeBase = (kb, user) => {
  if (!kb || !user) return false;
  const roles = Array.isArray(user.roles) ? user.roles : [];
  const isMaintainer = roles.includes('MAINTAINER');
  const currentUserId = user.userId ?? user.id ?? null;
  const isOwner = currentUserId != null
    && kb.creatorId != null
    && Number(kb.creatorId) === Number(currentUserId);
  const scope = normalizeKnowledgeScope(kb);
  if (scope === 'TEAM_ALL') {
    return isMaintainer || isOwner;
  }
  if (scope === 'MAINTAINER_ONLY') {
    return isMaintainer;
  }
  return isOwner;
};

export const canDeleteKnowledgeBase = (kb, user) => {
  if (!kb || !user) return false;
  const currentUserId = user.userId ?? user.id ?? null;
  return currentUserId != null
    && kb.creatorId != null
    && Number(kb.creatorId) === Number(currentUserId);
};
