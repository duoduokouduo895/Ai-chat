import assert from 'node:assert/strict';
import {
  canDeleteKnowledgeBase,
  canManageKnowledgeBase,
  getEmbeddingStatus
} from '../src/utils/knowledgeDisplay.js';

// 1. 共享知识库写权限应与 KnowledgeBaseServiceImpl#canWrite 完全一致
const teamAllKb = { id: 1, visibilityScope: 'TEAM_ALL', creatorId: 10 };
const maintainerOnlyKb = { id: 2, visibilityScope: 'MAINTAINER_ONLY', creatorId: 10 };
const privateKb = { id: 3, visibilityScope: 'PRIVATE', creatorId: 10 };

const memberCreator = { userId: 10, roles: ['MEMBER'] };
const memberOther = { userId: 20, roles: ['MEMBER'] };
const memberAdminNonMaintainer = { userId: 20, roles: ['MEMBER', 'ADMIN'] };
const maintainerNonCreator = { userId: 30, roles: ['MEMBER', 'MAINTAINER'] };
const maintainerCreator = { userId: 10, roles: ['MEMBER', 'MAINTAINER'] };

assert.equal(canManageKnowledgeBase(teamAllKb, memberCreator), true, 'TEAM_ALL 创建者可编辑');
assert.equal(canManageKnowledgeBase(teamAllKb, memberOther), false, '普通非创建者只读');
assert.equal(canManageKnowledgeBase(teamAllKb, memberAdminNonMaintainer), false, '仅 MEMBER+ADMIN 无 MAINTAINER 不可管理他人 TEAM_ALL');
assert.equal(canManageKnowledgeBase(teamAllKb, maintainerNonCreator), true, 'MAINTAINER 可管理 TEAM_ALL');

assert.equal(canManageKnowledgeBase(maintainerOnlyKb, memberCreator), false, '非 MAINTAINER 不可管理 MAINTAINER_ONLY');
assert.equal(canManageKnowledgeBase(maintainerOnlyKb, memberAdminNonMaintainer), false, '仅 MEMBER+ADMIN 无 MAINTAINER 不可管理 MAINTAINER_ONLY');
assert.equal(canManageKnowledgeBase(maintainerOnlyKb, maintainerNonCreator), true, 'MAINTAINER 可管理 MAINTAINER_ONLY');

assert.equal(canManageKnowledgeBase(privateKb, memberCreator), true, 'PRIVATE 创建者可管理');
assert.equal(canManageKnowledgeBase(privateKb, maintainerNonCreator), false, 'MAINTAINER 不可管理他人 PRIVATE');
assert.equal(canManageKnowledgeBase(privateKb, memberAdminNonMaintainer), false, 'ADMIN 不可管理他人 PRIVATE');

// 2. 删除权限应与 KnowledgeCleanupCommands#lockOwner 一致（用户前端仅创建者可删除）
assert.equal(canDeleteKnowledgeBase(teamAllKb, memberCreator), true, '创建者可删除自己的 TEAM_ALL');
assert.equal(canDeleteKnowledgeBase(teamAllKb, maintainerNonCreator), false, '非创建者 MAINTAINER 不可删除他人 TEAM_ALL');
assert.equal(canDeleteKnowledgeBase(maintainerOnlyKb, maintainerNonCreator), false, '非创建者 MAINTAINER 不可删除他人 MAINTAINER_ONLY');
assert.equal(canDeleteKnowledgeBase(maintainerOnlyKb, maintainerCreator), true, '创建者 MAINTAINER 可删除自己的 MAINTAINER_ONLY');
assert.equal(canDeleteKnowledgeBase(teamAllKb, memberAdminNonMaintainer), false, '普通 ADMIN 账号非恢复管理员，不可删除他人知识库');
assert.equal(canDeleteKnowledgeBase(privateKb, memberCreator), true, '创建者可删除自己的 PRIVATE');

// 3. 文档索引状态应区分失败、已跳过、零分块历史 COMPLETED、入库中与已可检索
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: 'FAILED', isEmbedded: false, parseStatus: 'COMPLETED' }),
  { label: '索引失败', className: 'status-danger' }
);
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: 'SKIPPED', isEmbedded: false, chunkCount: 0, parseStatus: 'COMPLETED' }),
  { label: '已跳过', className: 'status-info' }
);
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: 'COMPLETED', isEmbedded: false, chunkCount: 0, parseStatus: 'COMPLETED' }),
  { label: '无可索引分块', className: 'status-info' }
);
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: 'COMPLETED', isEmbedded: false, parseStatus: 'COMPLETED' }),
  { label: '无可索引分块', className: 'status-info' }
);
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: 'PENDING', isEmbedded: false, parseStatus: 'FAILED' }),
  { label: '索引失败', className: 'status-danger' }
);
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: 'PENDING', isEmbedded: false, parseStatus: 'COMPLETED' }),
  { label: '入库中', className: 'status-warning' }
);
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: 'COMPLETED', isEmbedded: true, chunkCount: 3, parseStatus: 'COMPLETED' }),
  { label: '已可检索', className: 'status-success' }
);
assert.deepEqual(
  getEmbeddingStatus({ embeddingStatus: null, isEmbedded: true, parseStatus: 'COMPLETED' }),
  { label: '已可检索', className: 'status-success' }
);

console.log('knowledge_display_test=PASS');
