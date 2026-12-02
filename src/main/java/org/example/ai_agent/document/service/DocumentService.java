package org.example.ai_agent.document.service;

import org.example.ai_agent.admin.dto.AdminPageDto;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.knowledge.entity.KnowledgeDocument;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.io.InputStream;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 文档服务接口
 * <p>
 * 基于LangChain4j 1.0.1的文档处理服务
 * </p>
 * 
 * @author AI Agent
 * @version 1.0
 * @since 2025
 */
public interface DocumentService {
    
    /**
     * 上传文档
     * 
     * @param file 文件
     * @param knowledgeBaseId 知识库ID
     * @param parseMode 解析模式
     * @param enableVectorization 是否启用向量化
     * @param uploaderId 上传者ID
     * @return 文档信息
     */
    Mono<DocumentDto> uploadDocument(MultipartFile file, Long knowledgeBaseId,
                                     String parseMode, Boolean enableVectorization,
                                     Long requesterUserId, boolean isAdmin);

    default Mono<DocumentDto> uploadDocument(MultipartFile file, Long knowledgeBaseId,
                                             String parseMode, Boolean enableVectorization,
                                             Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return uploadDocument(file, knowledgeBaseId, parseMode, enableVectorization, requesterUserId, recoveryAdmin);
    }
    
    /**
     * 获取知识库的文档列表
     * 
     * @param knowledgeBaseId 知识库ID
     * @param page 页码
     * @param size 页大小
     * @return 文档列表
     */
    Flux<DocumentDto> getDocuments(Long knowledgeBaseId, Integer page, Integer size,
                                   Long requesterUserId, boolean isAdmin);

    default Flux<DocumentDto> getDocuments(Long knowledgeBaseId, Integer page, Integer size,
                                           Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return getDocuments(knowledgeBaseId, page, size, requesterUserId, recoveryAdmin);
    }

    /**
     * 获取全站文档列表（管理员视角）
     *
     * @param page 页码
     * @param size 页大小
     * @return 文档列表
     */
    Flux<DocumentDto> getAllDocuments(Integer page, Integer size);

    default Flux<DocumentDto> getVisibleDocumentsForAdmin(Long requesterUserId, Integer page, Integer size) {
        return getVisibleDocumentsForAdmin(requesterUserId, false, page, size);
    }

    default Flux<DocumentDto> getVisibleDocumentsForAdmin(Long requesterUserId, boolean includeMaintainerOnly,
                                                          Integer page, Integer size) {
        return getAllDocuments(page, size);
    }

    Mono<AdminPageDto<DocumentDto>> getAllDocumentsPage(Integer page, Integer size, String keyword,
                                                        String parseStatus, String embeddingStatus);

    default Mono<AdminPageDto<DocumentDto>> getVisibleDocumentsPageForAdmin(Long requesterUserId,
                                                                            Integer page, Integer size,
                                                                            String keyword, String parseStatus,
                                                                            String embeddingStatus) {
        return getVisibleDocumentsPageForAdmin(requesterUserId, false, page, size, keyword, parseStatus, embeddingStatus);
    }

    default Mono<AdminPageDto<DocumentDto>> getVisibleDocumentsPageForAdmin(Long requesterUserId,
                                                                            boolean includeMaintainerOnly,
                                                                            Integer page, Integer size,
                                                                            String keyword, String parseStatus,
                                                                            String embeddingStatus) {
        return getAllDocumentsPage(page, size, keyword, parseStatus, embeddingStatus);
    }

    /**
     * 获取指定上传用户的文档列表（管理员视角）
     *
     * @param uploaderId 上传用户ID
     * @param page 页码
     * @param size 页大小
     * @return 文档列表
     */
    Flux<DocumentDto> getDocumentsByUploaderId(Long uploaderId, Integer page, Integer size);

    default Flux<DocumentDto> getVisibleDocumentsByUploaderId(Long uploaderId, Long requesterUserId,
                                                              Integer page, Integer size) {
        return getVisibleDocumentsByUploaderId(uploaderId, requesterUserId, false, page, size);
    }

    default Flux<DocumentDto> getVisibleDocumentsByUploaderId(Long uploaderId, Long requesterUserId,
                                                              boolean includeMaintainerOnly,
                                                              Integer page, Integer size) {
        return getDocumentsByUploaderId(uploaderId, page, size);
    }

    /**
     * 获取文档详情
     * 
     * @param id 文档ID
     * @return 文档详情
     */
    Mono<DocumentDto> getDocument(Long id, Long requesterUserId, boolean isAdmin);

    default Mono<DocumentDto> getDocument(Long id, Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return getDocument(id, requesterUserId, recoveryAdmin);
    }
    
    /**
     * 删除文档
     * 
     * @param id 文档ID
     * @return 删除结果
     */
    Mono<Void> deleteDocument(Long id, Long requesterUserId, boolean isAdmin);
    
    /**
     * 重新解析文档
     * 
     * @param id 文档ID
     * @return 文档信息
     */
    Mono<DocumentDto> reparseDocument(Long id, Long requesterUserId, boolean isAdmin);

    default Mono<DocumentDto> reparseDocument(Long id, Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return reparseDocument(id, requesterUserId, recoveryAdmin);
    }
    
    /**
     * 重新向量化文档
     * 
     * @param id 文档ID
     * @return 文档信息
     */
    Mono<DocumentDto> reEmbedDocument(Long id, Long requesterUserId, boolean isAdmin);

    default Mono<DocumentDto> reEmbedDocument(Long id, Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return reEmbedDocument(id, requesterUserId, recoveryAdmin);
    }
    
    /**
     * 检查文件类型是否支持
     * 
     * @param fileName 文件名
     * @return 是否支持
     */
    boolean isSupportedFileType(String fileName);
    
    /**
     * 转换实体为DTO
     * 
     * @param entity 文档实体
     * @return 文档DTO
     */
    DocumentDto toDto(KnowledgeDocument entity);

    /** 知识回流复用文档原子创建与异步入库管线，返回文档/版本/入库任务标识。 */
    default Mono<CreatedMarkdownDocument> createMarkdownDocument(Long knowledgeBaseId,
                                                                 String title,
                                                                 String markdownContent,
                                                                 Long uploaderId,
                                                                 boolean recoveryAdmin,
                                                                 boolean maintainer) {
        return createMarkdownDocumentTransactional(
                knowledgeBaseId, title, markdownContent, uploaderId, recoveryAdmin, maintainer, Mono::just);
    }

    /**
     * 在同一数据库事务内完成文档落库、计数更新、异步入库启动以及调用方关联记录持久化；
     * 若回调失败，整个数据库事务回滚并自动清理已上传的 OSS/本地文件，杜绝“已入库但无发布记录”的孤儿文档。
     */
    default <T> Mono<T> createMarkdownDocumentTransactional(Long knowledgeBaseId,
                                                            String title,
                                                            String markdownContent,
                                                            Long uploaderId,
                                                            boolean recoveryAdmin,
                                                            boolean maintainer,
                                                            Function<CreatedMarkdownDocument, Mono<T>> insideTransaction) {
        return createMarkdownDocumentTransactional(
                knowledgeBaseId, title, markdownContent, uploaderId, recoveryAdmin, maintainer,
                null, insideTransaction);
    }

    /**
     * 在同一数据库事务内先执行调用方前置校验/加锁（beforeInsertInTransaction），再完成文档落库、计数更新、
     * 异步入库启动以及调用方关联记录持久化；若前置校验或回调失败，整笔事务回滚并自动清理已上传存储文件。
     */
    default <T> Mono<T> createMarkdownDocumentTransactional(Long knowledgeBaseId,
                                                            String title,
                                                            String markdownContent,
                                                            Long uploaderId,
                                                            boolean recoveryAdmin,
                                                            boolean maintainer,
                                                            Supplier<Mono<Void>> beforeInsertInTransaction,
                                                            Function<CreatedMarkdownDocument, Mono<T>> insideTransaction) {
        return Mono.error(new UnsupportedOperationException("Markdown 文档事务创建未实现"));
    }

    /** 联合 document_versions 激活状态与 ingestion_runs 状态判断知识条目是否已可检索。 */
    default Mono<DocumentIngestionLifecycle> getDocumentIngestionLifecycle(Long documentId,
                                                                           Long versionId,
                                                                           String runId) {
        return Mono.just(new DocumentIngestionLifecycle("INGESTING", null, versionId, runId));
    }

    record CreatedMarkdownDocument(Long documentId, Long knowledgeBaseId, Long versionId,
                                   String runId, String title, String fileName) {
    }

    record DocumentIngestionLifecycle(String status, String errorMessage, Long activeVersionId, String latestRunId) {
    }

    /** 按当前查看者权限打开文档原件输入流（自托管本地卷下载直传使用）。 */
    default Mono<DocumentDownloadResource> openDocumentDownload(Long id,
                                                                Long requesterUserId,
                                                                boolean recoveryAdmin,
                                                                boolean maintainer) {
        return Mono.error(new UnsupportedOperationException("文档原件流式下载未实现"));
    }

    record DocumentDownloadResource(String fileName, String fileType, Long fileSize, InputStream inputStream) {
    }
}
