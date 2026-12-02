package org.example.ai_agent.document.service;

import lombok.extern.slf4j.Slf4j;
import org.example.ai_agent.document.domain.DocumentProcessingStatus;
import org.example.ai_agent.admin.dto.AdminPageDto;
import org.example.ai_agent.document.dto.AdminDocumentSummaryProjection;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.document.dto.DocumentListProjection;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseDto;
import org.example.ai_agent.knowledge.entity.KnowledgeDocument;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.knowledge.repository.KnowledgeDocumentRepository;
import org.example.ai_agent.document.entity.DocumentVersionRow;
import org.example.ai_agent.document.entity.IngestionRunRow;
import org.example.ai_agent.document.pipeline.DocumentIngestionService;
import org.example.ai_agent.document.repository.DocumentVersionRepository;
import org.example.ai_agent.document.repository.IngestionRunRepository;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.common.storage.OssService;
import org.example.ai_agent.knowledge.cleanup.KnowledgeCleanupCommands;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 文档服务实现类
 * <p>
 * 基于LangChain4j 1.0.1的文档处理服务实现
 * </p>
 * 
 * @author AI Agent
 * @version 1.0
 * @since 2025
 */
@Slf4j
@Service
public class DocumentServiceImpl implements DocumentService {
    
    private final KnowledgeDocumentRepository documentRepository;
    private final KnowledgeBaseService knowledgeBaseService;
    private final OssService ossService;
    private final DocumentIngestionService documentIngestionService;
    private final UserRepository userRepository;
    private final KnowledgeCleanupCommands knowledgeCleanupCommands;
    private final DocumentUploadValidator documentUploadValidator;
    private final TransactionalOperator transactionalOperator;
    private final DocumentVersionRepository documentVersionRepository;
    private final IngestionRunRepository ingestionRunRepository;
    
    @Value("${knowledge-base.document.supported-types:pdf,docx,doc,txt,md,pptx,xlsx}")
    private String[] supportedTypes;

    public DocumentServiceImpl(KnowledgeDocumentRepository documentRepository,
                               KnowledgeBaseService knowledgeBaseService,
                               OssService ossService,
                               DocumentIngestionService documentIngestionService,
                               UserRepository userRepository,
                               KnowledgeCleanupCommands knowledgeCleanupCommands,
                               DocumentUploadValidator documentUploadValidator,
                               TransactionalOperator transactionalOperator) {
        this(documentRepository, knowledgeBaseService, ossService, documentIngestionService,
                userRepository, knowledgeCleanupCommands, documentUploadValidator, transactionalOperator,
                (DocumentVersionRepository) null, (IngestionRunRepository) null);
    }

    public DocumentServiceImpl(KnowledgeDocumentRepository documentRepository,
                               KnowledgeBaseService knowledgeBaseService,
                               OssService ossService,
                               DocumentIngestionService documentIngestionService,
                               UserRepository userRepository,
                               KnowledgeCleanupCommands knowledgeCleanupCommands,
                               DocumentUploadValidator documentUploadValidator,
                               TransactionalOperator transactionalOperator,
                               DocumentVersionRepository documentVersionRepository,
                               IngestionRunRepository ingestionRunRepository) {
        this.documentRepository = documentRepository;
        this.knowledgeBaseService = knowledgeBaseService;
        this.ossService = ossService;
        this.documentIngestionService = documentIngestionService;
        this.userRepository = userRepository;
        this.knowledgeCleanupCommands = knowledgeCleanupCommands;
        this.documentUploadValidator = documentUploadValidator;
        this.transactionalOperator = transactionalOperator;
        this.documentVersionRepository = documentVersionRepository;
        this.ingestionRunRepository = ingestionRunRepository;
    }

    @Autowired
    public DocumentServiceImpl(KnowledgeDocumentRepository documentRepository,
                               KnowledgeBaseService knowledgeBaseService,
                               OssService ossService,
                               DocumentIngestionService documentIngestionService,
                               UserRepository userRepository,
                               KnowledgeCleanupCommands knowledgeCleanupCommands,
                               DocumentUploadValidator documentUploadValidator,
                               TransactionalOperator transactionalOperator,
                               ObjectProvider<DocumentVersionRepository> documentVersionRepositoryProvider,
                               ObjectProvider<IngestionRunRepository> ingestionRunRepositoryProvider) {
        this(documentRepository, knowledgeBaseService, ossService, documentIngestionService,
                userRepository, knowledgeCleanupCommands, documentUploadValidator, transactionalOperator,
                documentVersionRepositoryProvider != null ? documentVersionRepositoryProvider.getIfAvailable() : null,
                ingestionRunRepositoryProvider != null ? ingestionRunRepositoryProvider.getIfAvailable() : null);
    }
    
    @Override
    public Mono<DocumentDto> uploadDocument(MultipartFile file, Long knowledgeBaseId, String parseMode,
                                            Boolean enableVectorization, Long requesterUserId, boolean isAdmin) {
        return uploadDocument(file, knowledgeBaseId, parseMode, enableVectorization, requesterUserId, isAdmin, isAdmin);
    }

    @Override
    public Mono<DocumentDto> uploadDocument(MultipartFile file, Long knowledgeBaseId, String parseMode,
                                            Boolean enableVectorization, Long requesterUserId,
                                            boolean recoveryAdmin, boolean maintainer) {
        return Mono.fromCallable(() -> {
            int fileNameLength = file.getOriginalFilename() == null ? 0 : file.getOriginalFilename().length();
            log.info("开始上传文档: fileNameLength={}, knowledgeBaseId={}, parseMode={}, enableVectorization={}",
                    fileNameLength, knowledgeBaseId, parseMode, enableVectorization);
            
            // 参数验证
            if (knowledgeBaseId == null) {
                throw new IllegalArgumentException("知识库ID不能为空");
            }
            documentUploadValidator.validate(file, supportedTypes);

            if (!recoveryAdmin && (requesterUserId == null || requesterUserId <= 0)) {
                throw new SecurityException("当前用户无权上传文档");
            }
            
            return file;
        })
        .flatMap(validatedFile -> {
            Mono<org.example.ai_agent.knowledge.entity.KnowledgeBase> authCheck = maintainer && !recoveryAdmin
                    ? knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, requesterUserId, false, true, true)
                    : knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, requesterUserId, recoveryAdmin, true);
            return authCheck.then(uploadToOss(validatedFile, knowledgeBaseId));
        })
        .flatMap(ossFileInfo -> saveDocumentRecordAndQueueIngestion(
                file, knowledgeBaseId, parseMode, enableVectorization,
                ossFileInfo.ossPath(), ossFileInfo.url(), requesterUserId)
                .onErrorResume(error -> cleanupFailedUpload(ossFileInfo.ossPath())
                        .then(Mono.error(error))))
        .map(this::toDto)
        .doOnSuccess(dto -> log.info("文档上传成功: id={}", dto.getId()))
        .doOnError(error -> log.error("文档上传失败: errorType={}", error.getClass().getSimpleName()))
        .subscribeOn(Schedulers.boundedElastic());
    }
    
    @Override
    public Flux<DocumentDto> getDocuments(Long knowledgeBaseId, Integer page, Integer size,
                                          Long requesterUserId, boolean isAdmin) {
        return getDocuments(knowledgeBaseId, page, size, requesterUserId, isAdmin, isAdmin);
    }

    @Override
    public Flux<DocumentDto> getDocuments(Long knowledgeBaseId, Integer page, Integer size,
                                          Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        Mono<org.example.ai_agent.knowledge.entity.KnowledgeBase> authCheck = maintainer && !recoveryAdmin
                ? knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, requesterUserId, false, true, false)
                : knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, requesterUserId, recoveryAdmin, false);
        return authCheck
        .then(Mono.fromSupplier(() -> pageWindow(page, size, 10, 100)))
        .flatMapMany(window -> documentRepository.findSummariesByKnowledgeBaseId(
                knowledgeBaseId, window.limit(), window.offset()))
        .map(this::toListDto)
        .doOnComplete(() -> log.info("文档列表查询完成: knowledgeBaseId={}", knowledgeBaseId))
        .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Flux<DocumentDto> getAllDocuments(Integer page, Integer size) {
        return Mono.fromSupplier(() -> pageWindow(page, size, 20, 200))
        .flatMapMany(window -> documentRepository.findAllSummaries(window.limit(), window.offset()))
        .map(this::toListDto)
        .doOnComplete(() -> log.info("全站文档列表查询完成: page={}, size={}", page, size))
        .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Flux<DocumentDto> getVisibleDocumentsForAdmin(Long requesterUserId, Integer page, Integer size) {
        return getVisibleDocumentsForAdmin(requesterUserId, false, page, size);
    }

    @Override
    public Flux<DocumentDto> getVisibleDocumentsForAdmin(Long requesterUserId, boolean includeMaintainerOnly,
                                                         Integer page, Integer size) {
        long effectiveUserId = requesterUserId != null && requesterUserId > 0 ? requesterUserId : -1L;
        return Mono.fromSupplier(() -> pageWindow(page, size, 20, 200))
        .flatMapMany(window -> documentRepository.findVisibleAdminSummaries(
                effectiveUserId, includeMaintainerOnly, window.limit(), window.offset()))
        .map(this::toListDto)
        .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<AdminPageDto<DocumentDto>> getAllDocumentsPage(Integer page, Integer size, String keyword,
                                                               String parseStatus, String embeddingStatus) {
        PageWindow window = pageWindow(page, size, 10, 100);
        String finalKeyword = normalizeFilter(keyword);
        String finalParseStatus = normalizeFilter(parseStatus);
        String finalEmbeddingStatus = normalizeFilter(embeddingStatus);

        return Mono.zip(
                documentRepository.findAdminPage(finalKeyword, finalParseStatus, finalEmbeddingStatus,
                                window.limit(), window.offset())
                        .map(this::toListDto)
                        .collectList(),
                documentRepository.countAdminPage(finalKeyword, finalParseStatus, finalEmbeddingStatus),
                documentRepository.summarizeForAdmin()
                        .defaultIfEmpty(new AdminDocumentSummaryProjection())
        ).map(tuple -> new AdminPageDto<>(
                tuple.getT1(),
                tuple.getT2(),
                toAdminSummary(tuple.getT3())
        )).doOnSuccess(result -> log.info("管理员文档分页查询完成: page={}, size={}, total={}",
                page, size, result.getTotal()));
    }

    @Override
    public Mono<AdminPageDto<DocumentDto>> getVisibleDocumentsPageForAdmin(Long requesterUserId,
                                                                           Integer page, Integer size,
                                                                           String keyword, String parseStatus,
                                                                           String embeddingStatus) {
        return getVisibleDocumentsPageForAdmin(requesterUserId, false, page, size, keyword, parseStatus, embeddingStatus);
    }

    @Override
    public Mono<AdminPageDto<DocumentDto>> getVisibleDocumentsPageForAdmin(Long requesterUserId,
                                                                           boolean includeMaintainerOnly,
                                                                           Integer page, Integer size,
                                                                           String keyword, String parseStatus,
                                                                           String embeddingStatus) {
        long effectiveUserId = requesterUserId != null && requesterUserId > 0 ? requesterUserId : -1L;
        PageWindow window = pageWindow(page, size, 10, 100);
        String finalKeyword = normalizeFilter(keyword);
        String finalParseStatus = normalizeFilter(parseStatus);
        String finalEmbeddingStatus = normalizeFilter(embeddingStatus);

        return Mono.zip(
                documentRepository.findVisibleAdminPage(effectiveUserId, includeMaintainerOnly, finalKeyword,
                                finalParseStatus, finalEmbeddingStatus, window.limit(), window.offset())
                        .map(this::toListDto)
                        .collectList(),
                documentRepository.countVisibleAdminPage(effectiveUserId, includeMaintainerOnly, finalKeyword,
                        finalParseStatus, finalEmbeddingStatus),
                documentRepository.summarizeVisibleForAdmin(effectiveUserId, includeMaintainerOnly)
                        .defaultIfEmpty(new AdminDocumentSummaryProjection())
        ).map(tuple -> new AdminPageDto<>(
                tuple.getT1(),
                tuple.getT2(),
                toAdminSummary(tuple.getT3())
        ));
    }

    @Override
    public Flux<DocumentDto> getDocumentsByUploaderId(Long uploaderId, Integer page, Integer size) {
        return Mono.fromSupplier(() -> pageWindow(page, size, 10, 100))
        .flatMapMany(window -> documentRepository.findSummariesByUploaderId(
                uploaderId, window.limit(), window.offset()))
        .map(this::toListDto)
        .doOnComplete(() -> log.info("按上传用户查询文档完成: page={}, size={}", page, size))
        .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Flux<DocumentDto> getVisibleDocumentsByUploaderId(Long uploaderId, Long requesterUserId,
                                                             Integer page, Integer size) {
        return getVisibleDocumentsByUploaderId(uploaderId, requesterUserId, false, page, size);
    }

    @Override
    public Flux<DocumentDto> getVisibleDocumentsByUploaderId(Long uploaderId, Long requesterUserId,
                                                             boolean includeMaintainerOnly,
                                                             Integer page, Integer size) {
        long effectiveUserId = requesterUserId != null && requesterUserId > 0 ? requesterUserId : -1L;
        return Mono.fromSupplier(() -> pageWindow(page, size, 10, 100))
        .flatMapMany(window -> documentRepository.findVisibleSummariesByUploaderId(
                uploaderId, effectiveUserId, includeMaintainerOnly, window.limit(), window.offset()))
        .map(this::toListDto)
        .subscribeOn(Schedulers.boundedElastic());
    }
    
    @Override
    public Mono<DocumentDto> getDocument(Long id, Long requesterUserId, boolean isAdmin) {
        return getDocument(id, requesterUserId, isAdmin, isAdmin);
    }

    @Override
    public Mono<DocumentDto> getDocument(Long id, Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return getAuthorizedDocument(id, requesterUserId, recoveryAdmin, maintainer, false)
            .flatMap(this::toEnrichedDto)
            .subscribeOn(Schedulers.boundedElastic());
    }
    
    @Override
    public Mono<Void> deleteDocument(Long id, Long requesterUserId, boolean isAdmin) {
        return knowledgeCleanupCommands.deleteDocument(id, requesterUserId, isAdmin)
            .then()
            .doOnSuccess(v -> log.info("文档删除已受理: id={}", id));
    }
    
    @Override
    public Mono<DocumentDto> reparseDocument(Long id, Long requesterUserId, boolean isAdmin) {
        return reparseDocument(id, requesterUserId, isAdmin, isAdmin);
    }

    @Override
    public Mono<DocumentDto> reparseDocument(Long id, Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return getAuthorizedDocument(id, requesterUserId, recoveryAdmin, maintainer, true)
            .flatMap(document -> {
                log.info("重新解析文档: id={}", id);
                
                // 使用默认解析模式
                String parseMode = "auto";
                
                return documentIngestionService.reparseDocument(id, document.getKnowledgeBaseId(), parseMode)
                    .map(task -> {
                        log.info("重新解析已受理: documentId={}, firstStage={}, action={}",
                                task.documentId(), task.firstStage(), task.action());
                        return document;
                    });
            })
            .map(this::toDto)
            .doOnSuccess(dto -> log.info("重新解析文档完成: id={}", id))
            .doOnError(error -> log.error("重新解析文档失败: id={}, errorType={}", id, error.getClass().getSimpleName()))
            .subscribeOn(Schedulers.boundedElastic());
    }
    
    @Override
    public Mono<DocumentDto> reEmbedDocument(Long id, Long requesterUserId, boolean isAdmin) {
        return reEmbedDocument(id, requesterUserId, isAdmin, isAdmin);
    }

    @Override
    public Mono<DocumentDto> reEmbedDocument(Long id, Long requesterUserId, boolean recoveryAdmin, boolean maintainer) {
        return getAuthorizedDocument(id, requesterUserId, recoveryAdmin, maintainer, true)
            .flatMap(document -> {
                log.info("重新向量化文档: id={}", id);
                
                return documentIngestionService.reEmbedDocument(id, document.getKnowledgeBaseId())
                    .map(task -> {
                        log.info("重新向量化已受理: documentId={}, firstStage={}, action={}",
                                task.documentId(), task.firstStage(), task.action());
                        return document;
                    });
            })
            .map(this::toDto)
            .doOnSuccess(dto -> log.info("重新向量化文档完成: id={}", id))
            .doOnError(error -> log.error("重新向量化文档失败: id={}, errorType={}", id, error.getClass().getSimpleName()))
            .subscribeOn(Schedulers.boundedElastic());
    }
    
    @Override
    public boolean isSupportedFileType(String fileName) {
        if (fileName == null) {
            log.warn("文件名为空，不支持的文件类型");
            return false;
        }
        String extension = getFileExtension(fileName);
        List<String> supportedList = Arrays.asList(supportedTypes);
        boolean isSupported = supportedList.contains(extension.toLowerCase());
        
        log.info("文件类型检查: extension={}, isSupported={}", extension, isSupported);
        
        return isSupported;
    }
    
    @Override
    public DocumentDto toDto(KnowledgeDocument entity) {
        if (entity == null) {
            throw new IllegalArgumentException("文档实体不能为空");
        }
        
        DocumentDto dto = new DocumentDto();
        dto.setId(entity.getId());
        dto.setKnowledgeBaseId(entity.getKnowledgeBaseId());
        dto.setTitle(entity.getTitle());
        dto.setFileName(entity.getFileName());
        dto.setFileType(entity.getFileType());
        dto.setFileSize(entity.getFileSize());
        dto.setOssPath(entity.getOssPath());
        dto.setOssUrl(entity.getOssUrl());
        dto.setParseStatus(entity.getParseStatus());
        dto.setContent(entity.getContent());
        dto.setCharacterCount(entity.getCharacterCount());
        dto.setChunkCount(entity.getChunkCount());
        
        // 根据实际情况动态计算是否已向量化，解决硬编码问题
        dto.setIsEmbedded(calculateIsEmbedded(entity));
        dto.setEmbeddingStatus(entity.getEmbeddingStatus());
        dto.setMetadata(entity.getMetadata());
        dto.setUploaderId(entity.getUploaderId());
        dto.setCreatedAt(entity.getCreatedAt());
        dto.setUpdatedAt(entity.getUpdatedAt());
        
        return dto;
    }

    private Mono<DocumentDto> toEnrichedDto(KnowledgeDocument entity) {
        DocumentDto dto = toDto(entity);

        Mono<String> knowledgeBaseNameMono = Mono.justOrEmpty(entity.getKnowledgeBaseId())
                .flatMap(knowledgeBaseService::getKnowledgeBase)
                .map(KnowledgeBaseDto::getName)
                .onErrorResume(error -> {
                    log.warn("补全文档知识库名称失败: documentId={}, knowledgeBaseId={}, errorType={}",
                            entity.getId(), entity.getKnowledgeBaseId(), error.getClass().getSimpleName());
                    return Mono.empty();
                })
                .defaultIfEmpty("未知知识库");

        Mono<String> uploaderNameMono = Mono.justOrEmpty(entity.getUploaderId())
                .flatMap(userRepository::findById)
                .map(User::getUsername)
                .onErrorResume(error -> {
                    log.warn("补全文档上传者名称失败: documentId={}, errorType={}",
                            entity.getId(), error.getClass().getSimpleName());
                    return Mono.empty();
                })
                .defaultIfEmpty("未知用户");

        return Mono.zip(knowledgeBaseNameMono, uploaderNameMono)
                .map(tuple -> {
                    dto.setKnowledgeBaseName(tuple.getT1());
                    dto.setUploaderName(tuple.getT2());
                    return dto;
                });
    }

    private DocumentDto toListDto(DocumentListProjection projection) {
        DocumentDto dto = new DocumentDto();
        dto.setId(projection.getId());
        dto.setKnowledgeBaseId(projection.getKnowledgeBaseId());
        dto.setKnowledgeBaseName(defaultName(projection.getKnowledgeBaseName(), "未知知识库"));
        dto.setTitle(projection.getTitle());
        dto.setFileName(projection.getFileName());
        dto.setFileType(projection.getFileType());
        dto.setFileSize(projection.getFileSize());
        dto.setOssPath(projection.getOssPath());
        dto.setOssUrl(projection.getOssUrl());
        dto.setParseStatus(projection.getParseStatus());
        dto.setCharacterCount(projection.getCharacterCount());
        dto.setChunkCount(projection.getChunkCount());
        dto.setIsEmbedded(calculateIsEmbedded(
                projection.getChunkCount(), projection.getEmbeddingStatus(), projection.getIsEmbedded()));
        dto.setEmbeddingStatus(projection.getEmbeddingStatus());
        dto.setMetadata(projection.getMetadata());
        dto.setUploaderId(projection.getUploaderId());
        dto.setUploaderName(defaultName(projection.getUploaderName(), "未知用户"));
        dto.setCreatedAt(projection.getCreatedAt());
        dto.setUpdatedAt(projection.getUpdatedAt());
        return dto;
    }

    private String defaultName(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private Map<String, Object> toAdminSummary(AdminDocumentSummaryProjection projection) {
        Map<String, Object> summary = new HashMap<>();
        summary.put("documentCount", defaultCount(projection.getDocumentCount()));
        summary.put("uploaderCount", defaultCount(projection.getUploaderCount()));
        summary.put("totalFileSize", defaultCount(projection.getTotalFileSize()));
        return summary;
    }

    private long defaultCount(Long value) {
        return value != null ? value : 0L;
    }

    private String normalizeFilter(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
    
    /**
     * 动态计算文档是否已向量化
     * 基于实际的文档块向量化状态进行判断
     */
    private Boolean calculateIsEmbedded(KnowledgeDocument document) {
        return calculateIsEmbedded(
                document.getChunkCount(), document.getEmbeddingStatus(), document.getIsEmbedded());
    }

    private Boolean calculateIsEmbedded(Integer chunkCount, String embeddingStatus, Boolean fallback) {
        // 如果文档还没有解析或没有分块，则肯定未向量化
        if (chunkCount == null || chunkCount <= 0) {
            return false;
        }
        
        // 如果向量化状态为COMPLETED，则认为已向量化
        if (DocumentProcessingStatus.COMPLETED.value().equals(embeddingStatus)) {
            return true;
        }
        
        // 如果向量化状态为FAILED，则认为未向量化
        if (DocumentProcessingStatus.FAILED.value().equals(embeddingStatus)) {
            return false;
        }
        
        // 其他情况（PENDING, PROCESSING）使用数据库中的值作为默认值
        return fallback != null ? fallback : false;
    }
    
    /**
     * 上传文件到OSS
     */
    private Mono<OssService.OssFileInfo> uploadToOss(MultipartFile file, Long knowledgeBaseId) {
        return Mono.usingWhen(
            Mono.fromCallable(file::getInputStream),
            inputStream -> ossService.uploadKnowledgeDocument(
                knowledgeBaseId,
                file.getOriginalFilename(),
                inputStream,
                file.getSize(),
                file.getContentType()
            ),
            inputStream -> closeInputStream(inputStream),
            (inputStream, error) -> closeInputStream(inputStream),
            inputStream -> closeInputStream(inputStream)
        )
        .subscribeOn(Schedulers.boundedElastic());
    }

    private Mono<Void> closeInputStream(InputStream inputStream) {
        return Mono.fromRunnable(() -> {
            try {
                inputStream.close();
            } catch (Exception error) {
                log.warn("关闭上传文件输入流失败: errorType={}", error.getClass().getSimpleName());
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    private Mono<Void> cleanupFailedUpload(String ossPath) {
        return ossService.deleteFile(ossPath)
                .doOnNext(deleted -> {
                    if (Boolean.TRUE.equals(deleted)) {
                        log.info("文档入库失败，已删除 OSS 孤儿对象");
                    } else {
                        log.warn("文档入库失败且 OSS 孤儿对象删除未成功");
                    }
                })
                .onErrorResume(cleanupError -> {
                    log.warn("文档入库失败后清理 OSS 孤儿对象异常: errorType={}",
                            cleanupError.getClass().getSimpleName());
                    return Mono.empty();
                })
                .then();
    }
    
    /**
     * 保存文档记录到数据库
     */
    private Mono<KnowledgeDocument> saveDocumentRecord(MultipartFile file, Long knowledgeBaseId, 
                                                      String parseMode, Boolean enableVectorization, 
                                                      String ossPath, String ossUrl, Long uploaderId) {
        return Mono.fromCallable(() -> {
            KnowledgeDocument document = new KnowledgeDocument();
            document.setKnowledgeBaseId(knowledgeBaseId);
            document.setTitle(file.getOriginalFilename());
            document.setFileName(file.getOriginalFilename());
            document.setFileType(getFileExtension(file.getOriginalFilename()));
            document.setFileSize(file.getSize());
            document.setOssPath(ossPath);
            document.setOssUrl(ossUrl);
            document.setParseStatus(DocumentProcessingStatus.PENDING.value());
            document.setCharacterCount(0);
            document.setChunkCount(0);
            document.setIsEmbedded(false);
            document.setEmbeddingStatus(DocumentProcessingStatus.PENDING.value());
            document.setUploaderId(uploaderId);
            
            LocalDateTime now = LocalDateTime.now();
            document.setCreatedAt(now);
            document.setUpdatedAt(now);
            
            return document;
        })
        .flatMap(documentRepository::save)
        .flatMap(savedDoc -> knowledgeBaseService.adjustDocumentCount(knowledgeBaseId, 1).thenReturn(savedDoc))
        .subscribeOn(Schedulers.boundedElastic());
    }

    /**
     * 文档记录、知识库计数和首个 outbox 事件必须一起提交。
     * 这样不会出现“文档显示待解析，但启动消息因进程崩溃永久丢失”的状态。
     */
    private Mono<KnowledgeDocument> saveDocumentRecordAndQueueIngestion(MultipartFile file,
                                                                          Long knowledgeBaseId,
                                                                          String parseMode,
                                                                          Boolean enableVectorization,
                                                                          String ossPath,
                                                                          String ossUrl,
                                                                          Long uploaderId) {
        return knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, uploaderId, true, true)
                .then(Mono.defer(() -> saveDocumentRecord(file, knowledgeBaseId, parseMode, enableVectorization, ossPath, ossUrl, uploaderId)))
                .flatMap(document -> documentIngestionService.startIngestion(
                                document.getId(), knowledgeBaseId, parseMode, enableVectorization)
                        .map(task -> {
                            log.info("文档 ingestion 流水线已耐久化: documentId={}, firstStage={}, action={}",
                                    task.documentId(), task.firstStage(), task.action());
                            return document;
                        }))
                .as(transactionalOperator::transactional);
    }
    
    /**
     * 获取文件扩展名
     */
    private String getFileExtension(String fileName) {
        if (fileName == null || !fileName.contains(".")) {
            return "";
        }
        return fileName.substring(fileName.lastIndexOf(".") + 1);
    }

    private Mono<KnowledgeDocument> getAuthorizedDocument(Long id, Long requesterUserId,
                                                          boolean recoveryAdmin, boolean maintainer,
                                                          boolean requireWriteAccess) {
        return documentRepository.findById(id)
            .switchIfEmpty(Mono.error(new IllegalArgumentException("文档不存在: id=" + id)))
            .flatMap(document -> {
                Mono<org.example.ai_agent.knowledge.entity.KnowledgeBase> auth = maintainer && !recoveryAdmin
                        ? knowledgeBaseService.getAuthorizedKnowledgeBase(
                                document.getKnowledgeBaseId(), requesterUserId, false, true, requireWriteAccess)
                        : knowledgeBaseService.getAuthorizedKnowledgeBase(
                                document.getKnowledgeBaseId(), requesterUserId, recoveryAdmin, requireWriteAccess);
                return auth.thenReturn(document);
            });
    }

    @Override
    public Mono<CreatedMarkdownDocument> createMarkdownDocument(Long knowledgeBaseId,
                                                                String title,
                                                                String markdownContent,
                                                                Long uploaderId,
                                                                boolean recoveryAdmin,
                                                                boolean maintainer) {
        return createMarkdownDocumentTransactional(
                knowledgeBaseId, title, markdownContent, uploaderId, recoveryAdmin, maintainer, Mono::just);
    }

    @Override
    public <T> Mono<T> createMarkdownDocumentTransactional(Long knowledgeBaseId,
                                                           String title,
                                                           String markdownContent,
                                                           Long uploaderId,
                                                           boolean recoveryAdmin,
                                                           boolean maintainer,
                                                           Supplier<Mono<Void>> beforeInsertInTransaction,
                                                           Function<CreatedMarkdownDocument, Mono<T>> insideTransaction) {
        return Mono.fromCallable(() -> {
            if (knowledgeBaseId == null || knowledgeBaseId <= 0) {
                throw new IllegalArgumentException("知识库ID无效");
            }
            if (!StringUtils.hasText(title)) {
                throw new IllegalArgumentException("知识条目标题不能为空");
            }
            if (!StringUtils.hasText(markdownContent)) {
                throw new IllegalArgumentException("知识条目正文不能为空");
            }
            if (!recoveryAdmin && (uploaderId == null || uploaderId <= 0)) {
                throw new SecurityException("当前用户无权发布知识条目");
            }
            if (insideTransaction == null) {
                throw new IllegalArgumentException("事务回调不能为空");
            }
            String trimmedTitle = title.trim();
            if (trimmedTitle.length() > 200) {
                trimmedTitle = trimmedTitle.substring(0, 200);
            }
            String safeFileName = sanitizeMarkdownFileName(trimmedTitle);
            byte[] bytes = markdownContent.getBytes(StandardCharsets.UTF_8);
            return new MarkdownUploadPayload(trimmedTitle, safeFileName, bytes);
        })
        .flatMap(payload -> {
            Mono<org.example.ai_agent.knowledge.entity.KnowledgeBase> authCheck = maintainer && !recoveryAdmin
                    ? knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, uploaderId, false, true, true)
                    : knowledgeBaseService.getAuthorizedKnowledgeBase(knowledgeBaseId, uploaderId, recoveryAdmin, true);
            return authCheck.then(Mono.defer(() -> ossService.uploadKnowledgeDocument(
                            knowledgeBaseId,
                            payload.fileName(),
                            new ByteArrayInputStream(payload.bytes()),
                            (long) payload.bytes().length,
                            "text/markdown; charset=utf-8")
                    .flatMap(ossFileInfo -> saveMarkdownDocumentAndQueueIngestion(
                            payload, knowledgeBaseId, ossFileInfo.ossPath(), ossFileInfo.url(), uploaderId,
                            beforeInsertInTransaction, insideTransaction)
                            .onErrorResume(error -> cleanupFailedUpload(ossFileInfo.ossPath())
                                    .then(Mono.error(error))))));
        })
        .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<DocumentDownloadResource> openDocumentDownload(Long id,
                                                               Long requesterUserId,
                                                               boolean recoveryAdmin,
                                                               boolean maintainer) {
        return getAuthorizedDocument(id, requesterUserId, recoveryAdmin, maintainer, false)
                .flatMap(document -> {
                    if (!StringUtils.hasText(document.getOssPath())) {
                        return Mono.error(new IllegalArgumentException("文档原件路径不存在: id=" + id));
                    }
                    return ossService.getFileInputStream(document.getOssPath())
                            .map(stream -> new DocumentDownloadResource(
                                    defaultName(document.getFileName(), "document-" + id),
                                    document.getFileType(),
                                    document.getFileSize(),
                                    stream));
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    @Override
    public Mono<DocumentIngestionLifecycle> getDocumentIngestionLifecycle(Long documentId,
                                                                          Long versionId,
                                                                          String runId) {
        if (documentId == null || documentId <= 0) {
            return Mono.just(new DocumentIngestionLifecycle("FAILED", "关联文档标识无效", versionId, runId));
        }

        Mono<Optional<DocumentVersionRow>> activeVersionMono = documentVersionRepository == null
                ? Mono.just(Optional.empty())
                : documentVersionRepository
                        .findFirstByDocumentIdAndActivationStatusOrderByGenerationDesc(documentId, "ACTIVE")
                        .switchIfEmpty(Mono.defer(() -> versionId == null
                                ? Mono.empty()
                                : documentVersionRepository.findById(versionId)
                                        .filter(row -> "ACTIVE".equalsIgnoreCase(row.getActivationStatus()))))
                        .map(Optional::of)
                        .defaultIfEmpty(Optional.empty());

        Mono<Optional<IngestionRunRow>> latestRunMono = ingestionRunRepository == null
                ? Mono.just(Optional.empty())
                : ingestionRunRepository
                        .findFirstByDocumentIdAndStatusInOrderByGenerationDesc(
                                documentId, List.of("PENDING", "PROCESSING", "RETRY", "FAILED", "COMPLETED", "CANCELLED"))
                        .switchIfEmpty(Mono.defer(() -> StringUtils.hasText(runId)
                                ? ingestionRunRepository.findById(runId)
                                : Mono.empty()))
                        .map(Optional::of)
                        .defaultIfEmpty(Optional.empty());

        return Mono.zip(activeVersionMono, latestRunMono)
                .flatMap(tuple -> {
                    DocumentVersionRow activeVersion = tuple.getT1().orElse(null);
                    IngestionRunRow latestRun = tuple.getT2().orElse(null);

                    if (activeVersion != null) {
                        boolean newerRunExists = latestRun != null
                                && latestRun.getGeneration() != null
                                && activeVersion.getGeneration() != null
                                && latestRun.getGeneration() > activeVersion.getGeneration();
                        if (!newerRunExists) {
                            String resolvedRunId = latestRun != null ? latestRun.getId() : runId;
                            return Mono.just(new DocumentIngestionLifecycle(
                                    "ACTIVE", null, activeVersion.getId(), resolvedRunId));
                        }
                        if ("FAILED".equalsIgnoreCase(latestRun.getStatus())
                                || "CANCELLED".equalsIgnoreCase(latestRun.getStatus())) {
                            String err = StringUtils.hasText(latestRun.getErrorMessage())
                                    ? latestRun.getErrorMessage()
                                    : "文档异步入库失败，请重试";
                            return Mono.just(new DocumentIngestionLifecycle(
                                    "FAILED", err, activeVersion.getId(), latestRun.getId()));
                        }
                        if (!"COMPLETED".equalsIgnoreCase(latestRun.getStatus())) {
                            return Mono.just(new DocumentIngestionLifecycle(
                                    "INGESTING", null, activeVersion.getId(), latestRun.getId()));
                        }
                        return Mono.just(new DocumentIngestionLifecycle(
                                "ACTIVE", null, activeVersion.getId(), latestRun.getId()));
                    }

                    if (latestRun != null) {
                        Long resolvedVersionId = latestRun.getVersionId() != null ? latestRun.getVersionId() : versionId;
                        if ("FAILED".equalsIgnoreCase(latestRun.getStatus())
                                || "CANCELLED".equalsIgnoreCase(latestRun.getStatus())) {
                            String err = StringUtils.hasText(latestRun.getErrorMessage())
                                    ? latestRun.getErrorMessage()
                                    : "文档异步入库失败，请重试";
                            return Mono.just(new DocumentIngestionLifecycle(
                                    "FAILED", err, resolvedVersionId, latestRun.getId()));
                        }
                        // 未见 ACTIVE 版本前一律视为 INGESTING，不把 run=COMPLETED 误报为“已可检索”
                        return Mono.just(new DocumentIngestionLifecycle(
                                "INGESTING", null, resolvedVersionId, latestRun.getId()));
                    }

                    return documentRepository.findById(documentId)
                            .map(doc -> {
                                boolean parseFailed = DocumentProcessingStatus.FAILED.value().equalsIgnoreCase(doc.getParseStatus());
                                boolean embedFailed = DocumentProcessingStatus.FAILED.value().equalsIgnoreCase(doc.getEmbeddingStatus());
                                if (parseFailed || embedFailed) {
                                    return new DocumentIngestionLifecycle("FAILED", "文档解析或向量化失败，请重试", versionId, runId);
                                }
                                return new DocumentIngestionLifecycle("INGESTING", null, versionId, runId);
                            })
                            .switchIfEmpty(Mono.just(new DocumentIngestionLifecycle(
                                    "FAILED", "关联文档不存在或已被删除", versionId, runId)));
                })
                .subscribeOn(Schedulers.boundedElastic());
    }

    private <T> Mono<T> saveMarkdownDocumentAndQueueIngestion(MarkdownUploadPayload payload,
                                                              Long knowledgeBaseId,
                                                              String ossPath,
                                                              String ossUrl,
                                                              Long uploaderId,
                                                              Supplier<Mono<Void>> beforeInsertInTransaction,
                                                              Function<CreatedMarkdownDocument, Mono<T>> insideTransaction) {
        Mono<Void> preCheck = beforeInsertInTransaction != null
                ? Mono.defer(beforeInsertInTransaction)
                : Mono.empty();
        return preCheck
                .then(Mono.fromCallable(() -> {
                    KnowledgeDocument document = new KnowledgeDocument();
                    document.setKnowledgeBaseId(knowledgeBaseId);
                    document.setTitle(payload.title());
                    document.setFileName(payload.fileName());
                    document.setFileType("md");
                    document.setFileSize((long) payload.bytes().length);
                    document.setOssPath(ossPath);
                    document.setOssUrl(ossUrl);
                    document.setParseStatus(DocumentProcessingStatus.PENDING.value());
                    document.setCharacterCount(0);
                    document.setChunkCount(0);
                    document.setIsEmbedded(false);
                    document.setEmbeddingStatus(DocumentProcessingStatus.PENDING.value());
                    document.setUploaderId(uploaderId);
                    LocalDateTime now = LocalDateTime.now();
                    document.setCreatedAt(now);
                    document.setUpdatedAt(now);
                    return document;
                }))
                .flatMap(documentRepository::save)
                .flatMap(savedDoc -> knowledgeBaseService.adjustDocumentCount(knowledgeBaseId, 1).thenReturn(savedDoc))
                .flatMap(savedDoc -> documentIngestionService.startIngestion(savedDoc.getId(), knowledgeBaseId, "auto", true)
                        .then(resolveInitialRunTracking(savedDoc.getId()))
                        .map(tracking -> new CreatedMarkdownDocument(
                                savedDoc.getId(),
                                knowledgeBaseId,
                                tracking.versionId(),
                                tracking.runId(),
                                savedDoc.getTitle(),
                                savedDoc.getFileName()))
                        .doOnNext(created -> log.info("Markdown 知识条目已在事务中创建并入队: documentId={}, kbId={}, runId={}",
                                created.documentId(), created.knowledgeBaseId(), created.runId()))
                        .flatMap(insideTransaction))
                .as(transactionalOperator::transactional);
    }

    private Mono<RunTracking> resolveInitialRunTracking(Long documentId) {
        if (ingestionRunRepository == null || documentId == null) {
            return Mono.just(new RunTracking(null, null));
        }
        return ingestionRunRepository.findByDocumentIdAndGeneration(documentId, 1L)
                .switchIfEmpty(Mono.defer(() -> ingestionRunRepository.findFirstByDocumentIdAndStatusInOrderByGenerationDesc(
                        documentId, List.of("PENDING", "PROCESSING", "RETRY", "FAILED", "COMPLETED"))))
                .map(run -> new RunTracking(run.getVersionId(), run.getId()))
                .defaultIfEmpty(new RunTracking(null, null));
    }

    private String sanitizeMarkdownFileName(String title) {
        String cleaned = title.replaceAll("[\\\\/:*?\"<>|\\r\\n]+", "_").trim();
        if (cleaned.isBlank()) {
            cleaned = "knowledge-entry";
        }
        if (cleaned.toLowerCase().endsWith(".md")) {
            cleaned = cleaned.substring(0, cleaned.length() - 3);
        }
        if (cleaned.length() > 110) {
            cleaned = cleaned.substring(0, 110);
        }
        return cleaned + ".md";
    }

    private PageWindow pageWindow(Integer page, Integer size, int defaultSize, int maxSize) {
        int safePage = page != null && page >= 0 ? page : 0;
        int safeSize = size != null && size > 0 && size <= maxSize ? size : defaultSize;
        return new PageWindow(safeSize, (long) safePage * safeSize);
    }

    private record PageWindow(int limit, long offset) {
    }

    private record MarkdownUploadPayload(String title, String fileName, byte[] bytes) {
    }

    private record RunTracking(Long versionId, String runId) {
    }

}
