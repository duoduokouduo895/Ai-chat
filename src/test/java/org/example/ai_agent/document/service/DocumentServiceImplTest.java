package org.example.ai_agent.document.service;

import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.document.dto.DocumentIngestionTaskDto;
import org.example.ai_agent.document.dto.DocumentListProjection;
import org.example.ai_agent.document.dto.AdminDocumentSummaryProjection;
import org.example.ai_agent.document.entity.DocumentVersionRow;
import org.example.ai_agent.document.entity.IngestionRunRow;
import org.example.ai_agent.document.repository.DocumentVersionRepository;
import org.example.ai_agent.document.repository.IngestionRunRepository;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseDto;
import org.example.ai_agent.knowledge.entity.KnowledgeBase;
import org.example.ai_agent.knowledge.entity.KnowledgeDocument;
import org.example.ai_agent.auth.entity.User;
import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.knowledge.repository.KnowledgeDocumentRepository;
import org.example.ai_agent.document.pipeline.DocumentIngestionService;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.common.storage.OssService;
import org.example.ai_agent.knowledge.cleanup.KnowledgeCleanupCommands;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.reactive.TransactionalOperator;
import org.springframework.web.multipart.MultipartFile;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@Tag("minimal")
@Tag("high-risk")
class DocumentServiceImplTest {

    @Mock
    private KnowledgeDocumentRepository documentRepository;
    @Mock
    private KnowledgeBaseService knowledgeBaseService;
    @Mock
    private OssService ossService;
    @Mock
    private DocumentIngestionService documentIngestionService;
    @Mock
    private UserRepository userRepository;
    @Mock
    private KnowledgeCleanupCommands knowledgeCleanupCommands;
    @Mock
    private DocumentUploadValidator documentUploadValidator;
    @Mock
    private TransactionalOperator transactionalOperator;
    @Mock
    private MultipartFile multipartFile;

    private DocumentServiceImpl service;

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.lenient().when(knowledgeBaseService.getAuthorizedKnowledgeBase(any(), any(), eq(true), eq(true))).thenAnswer(invocation -> knowledgeBaseService.getAuthorizedKnowledgeBase(invocation.getArgument(0), invocation.getArgument(1), false, true));
        service = new DocumentServiceImpl(
                documentRepository,
                knowledgeBaseService,
                ossService,
                documentIngestionService,
                userRepository,
                knowledgeCleanupCommands,
                documentUploadValidator,
                transactionalOperator);
        ReflectionTestUtils.setField(service, "supportedTypes", new String[]{"md"});
    }

    @Test
    void uploadDocument_shouldDeleteOssObjectWhenDatabaseTransactionFails() throws Exception {
        KnowledgeBase knowledgeBase = new KnowledgeBase();
        knowledgeBase.setId(21L);
        OssService.OssFileInfo ossFileInfo = new OssService.OssFileInfo(
                "knowledge/kb_21/file.md", "https://oss.example/file.md", 4L, "text/markdown");

        when(multipartFile.getOriginalFilename()).thenReturn("file.md");
        when(multipartFile.getSize()).thenReturn(4L);
        when(multipartFile.getContentType()).thenReturn("text/markdown");
        when(multipartFile.getInputStream()).thenReturn(new java.io.ByteArrayInputStream("test".getBytes()));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(21L, 42L, false, true))
                .thenReturn(Mono.just(knowledgeBase));
        when(ossService.uploadKnowledgeDocument(eq(21L), eq("file.md"), any(), eq(4L), eq("text/markdown")))
                .thenReturn(Mono.just(ossFileInfo));
        when(documentRepository.save(any(KnowledgeDocument.class)))
                .thenReturn(Mono.error(new RuntimeException("database unavailable")));
        when(ossService.deleteFile("knowledge/kb_21/file.md")).thenReturn(Mono.just(true));
        when(transactionalOperator.transactional(any(Mono.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StepVerifier.create(service.uploadDocument(multipartFile, 21L, "auto", true, 42L, false))
                .expectErrorMatches(error -> error instanceof RuntimeException
                        && "database unavailable".equals(error.getMessage()))
                .verify();

        verify(ossService).deleteFile("knowledge/kb_21/file.md");
        verify(documentIngestionService, never()).startIngestion(anyLong(), anyLong(), any(), any());
    }

    @Test
    void uploadDocument_shouldPreserveDatabaseErrorWhenOssCleanupAlsoFails() throws Exception {
        KnowledgeBase knowledgeBase = new KnowledgeBase();
        knowledgeBase.setId(21L);
        OssService.OssFileInfo ossFileInfo = new OssService.OssFileInfo(
                "knowledge/kb_21/file.md", "https://oss.example/file.md", 4L, "text/markdown");

        when(multipartFile.getOriginalFilename()).thenReturn("file.md");
        when(multipartFile.getSize()).thenReturn(4L);
        when(multipartFile.getContentType()).thenReturn("text/markdown");
        when(multipartFile.getInputStream()).thenReturn(new java.io.ByteArrayInputStream("test".getBytes()));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(21L, 42L, false, true))
                .thenReturn(Mono.just(knowledgeBase));
        when(ossService.uploadKnowledgeDocument(eq(21L), eq("file.md"), any(), eq(4L), eq("text/markdown")))
                .thenReturn(Mono.just(ossFileInfo));
        when(documentRepository.save(any(KnowledgeDocument.class)))
                .thenReturn(Mono.error(new RuntimeException("database unavailable")));
        when(ossService.deleteFile("knowledge/kb_21/file.md"))
                .thenReturn(Mono.error(new RuntimeException("oss unavailable")));
        when(transactionalOperator.transactional(any(Mono.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));

        StepVerifier.create(service.uploadDocument(multipartFile, 21L, "auto", true, 42L, false))
                .expectErrorMatches(error -> error instanceof RuntimeException
                        && "database unavailable".equals(error.getMessage()))
                .verify();

        verify(ossService).deleteFile("knowledge/kb_21/file.md");
    }

    @Test
    void getDocument_shouldRejectWhenKnowledgeBaseAccessDenied() {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setId(11L);
        document.setKnowledgeBaseId(20L);

        when(documentRepository.findById(11L)).thenReturn(Mono.just(document));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(20L, 300L, false, false))
                .thenReturn(Mono.error(new SecurityException("当前用户无权访问该知识库")));

        StepVerifier.create(service.getDocument(11L, 300L, false))
                .expectErrorSatisfies(error -> {
                    org.junit.jupiter.api.Assertions.assertInstanceOf(SecurityException.class, error);
                    org.junit.jupiter.api.Assertions.assertEquals("当前用户无权访问该知识库", error.getMessage());
                })
                .verify();
    }

    @Test
    void getDocument_shouldReturnDocumentWhenKnowledgeBaseAccessGranted() {
        KnowledgeDocument document = new KnowledgeDocument();
        document.setId(12L);
        document.setKnowledgeBaseId(21L);
        document.setUploaderId(501L);
        document.setFileName("readme.md");
        document.setTitle("readme.md");
        document.setFileType("md");
        document.setParseStatus("COMPLETED");
        document.setEmbeddingStatus("COMPLETED");
        document.setChunkCount(1);
        document.setIsEmbedded(true);

        KnowledgeBase knowledgeBase = new KnowledgeBase();
        knowledgeBase.setId(21L);
        knowledgeBase.setCreatorId(100L);
        knowledgeBase.setIsPublic(true);

        KnowledgeBaseDto knowledgeBaseDto = new KnowledgeBaseDto();
        knowledgeBaseDto.setId(21L);
        knowledgeBaseDto.setName("公开知识库");

        User user = new User();
        user.setUserId(501L);
        user.setUsername("uploader");

        when(documentRepository.findById(12L)).thenReturn(Mono.just(document));
        when(knowledgeBaseService.getAuthorizedKnowledgeBase(21L, 300L, false, false))
                .thenReturn(Mono.just(knowledgeBase));
        when(knowledgeBaseService.getKnowledgeBase(21L)).thenReturn(Mono.just(knowledgeBaseDto));
        when(userRepository.findById(501L)).thenReturn(Mono.just(user));

        StepVerifier.create(service.getDocument(12L, 300L, false))
                .assertNext(dto -> assertDocumentDto(dto))
                .verifyComplete();
    }

    @Test
    void deleteDocument_shouldNotCleanupWhenWriteAccessDenied() {
        when(knowledgeCleanupCommands.deleteDocument(13L, 300L, false))
                .thenReturn(Mono.error(new SecurityException("当前用户无权修改该知识库")));

        StepVerifier.create(service.deleteDocument(13L, 300L, false))
                .expectError(SecurityException.class)
                .verify();

        org.mockito.Mockito.verifyNoInteractions(ossService, documentRepository);
    }

    @Test
    void deleteDocument_shouldUseDurableAcceptanceWithoutDeletingRecords() {
        when(knowledgeCleanupCommands.deleteDocument(13L, 300L, false)).thenReturn(Mono.just(
                new org.example.ai_agent.document.domain.CleanupOperation(
                        "cleanup-13", "PENDING", 0, 0, null, null, null)));
        StepVerifier.create(service.deleteDocument(13L, 300L, false)).verifyComplete();
        verify(knowledgeCleanupCommands).deleteDocument(13L, 300L, false);
        org.mockito.Mockito.verifyNoInteractions(ossService, documentRepository, knowledgeBaseService);
    }

    @Test
    void getDocuments_shouldUseSummaryProjectionWithoutSecondaryQueriesOrContent() {
        KnowledgeBase knowledgeBase = new KnowledgeBase();
        knowledgeBase.setId(21L);

        DocumentListProjection projection = new DocumentListProjection();
        projection.setId(14L);
        projection.setKnowledgeBaseId(21L);
        projection.setKnowledgeBaseName("公开知识库");
        projection.setUploaderId(501L);
        projection.setUploaderName("uploader");
        projection.setFileName("summary.md");
        projection.setChunkCount(1);
        projection.setEmbeddingStatus("COMPLETED");

        when(knowledgeBaseService.getAuthorizedKnowledgeBase(21L, 300L, false, false))
                .thenReturn(Mono.just(knowledgeBase));
        when(documentRepository.findSummariesByKnowledgeBaseId(21L, 10, 0L))
                .thenReturn(Flux.just(projection));

        StepVerifier.create(service.getDocuments(21L, 0, 10, 300L, false))
                .assertNext(dto -> {
                    org.junit.jupiter.api.Assertions.assertEquals(14L, dto.getId());
                    org.junit.jupiter.api.Assertions.assertEquals("公开知识库", dto.getKnowledgeBaseName());
                    org.junit.jupiter.api.Assertions.assertEquals("uploader", dto.getUploaderName());
                    org.junit.jupiter.api.Assertions.assertEquals("summary.md", dto.getFileName());
                    org.junit.jupiter.api.Assertions.assertNull(dto.getContent());
                })
                .verifyComplete();

        verify(knowledgeBaseService, never()).getKnowledgeBase(anyLong());
        verify(userRepository, never()).findById(anyLong());
    }

    @Test
    void getAllDocumentsPage_shouldReturnFilteredDatabasePageAndGlobalSummary() {
        DocumentListProjection projection = new DocumentListProjection();
        projection.setId(15L);
        projection.setFileName("合同.md");

        AdminDocumentSummaryProjection summary = new AdminDocumentSummaryProjection();
        summary.setDocumentCount(21L);
        summary.setUploaderCount(7L);
        summary.setTotalFileSize(4096L);

        when(documentRepository.findAdminPage("合同", "COMPLETED", "EMBEDDED", 20, 20L))
                .thenReturn(Flux.just(projection));
        when(documentRepository.countAdminPage("合同", "COMPLETED", "EMBEDDED"))
                .thenReturn(Mono.just(1L));
        when(documentRepository.summarizeForAdmin()).thenReturn(Mono.just(summary));

        StepVerifier.create(service.getAllDocumentsPage(1, 20, " 合同 ", "COMPLETED", "EMBEDDED"))
                .assertNext(result -> {
                    org.junit.jupiter.api.Assertions.assertEquals(1L, result.getTotal());
                    org.junit.jupiter.api.Assertions.assertEquals(15L, result.getItems().get(0).getId());
                    org.junit.jupiter.api.Assertions.assertEquals(21L, result.getSummary().get("documentCount"));
                    org.junit.jupiter.api.Assertions.assertEquals(7L, result.getSummary().get("uploaderCount"));
                    org.junit.jupiter.api.Assertions.assertEquals(4096L, result.getSummary().get("totalFileSize"));
                })
                .verifyComplete();
    }

    @Test
    void createMarkdownDocument_shouldPersistQueueIngestionAndCleanupOssOnDbFailure() {
        DocumentVersionRepository versionRepo = org.mockito.Mockito.mock(DocumentVersionRepository.class);
        IngestionRunRepository runRepo = org.mockito.Mockito.mock(IngestionRunRepository.class);
        DocumentServiceImpl m3Service = new DocumentServiceImpl(
                documentRepository, knowledgeBaseService, ossService, documentIngestionService,
                userRepository, knowledgeCleanupCommands, documentUploadValidator, transactionalOperator,
                versionRepo, runRepo);

        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(30L);
        OssService.OssFileInfo ossInfo = new OssService.OssFileInfo(
                "knowledge/kb_30/guide.md", "https://oss.example/guide.md", 12L, "text/markdown; charset=utf-8");

        when(knowledgeBaseService.getAuthorizedKnowledgeBase(30L, 42L, false, true, true))
                .thenReturn(Mono.just(kb));
        when(ossService.uploadKnowledgeDocument(eq(30L), eq("排障指南.md"), any(), anyLong(), eq("text/markdown; charset=utf-8")))
                .thenReturn(Mono.just(ossInfo));
        when(documentRepository.save(any(KnowledgeDocument.class))).thenAnswer(inv -> {
            KnowledgeDocument doc = inv.getArgument(0);
            doc.setId(888L);
            return Mono.just(doc);
        });
        when(knowledgeBaseService.adjustDocumentCount(30L, 1)).thenReturn(Mono.empty());
        when(documentIngestionService.startIngestion(888L, 30L, "auto", true))
                .thenReturn(Mono.just(new DocumentIngestionTaskDto(888L, 30L, "START", "PARSE", "auto", true, java.time.LocalDateTime.now())));
        IngestionRunRow run = new IngestionRunRow();
        run.setId("run-888");
        run.setVersionId(999L);
        run.setGeneration(1L);
        run.setStatus("PENDING");
        when(runRepo.findByDocumentIdAndGeneration(888L, 1L)).thenReturn(Mono.just(run));
        when(transactionalOperator.transactional(any(Mono.class))).thenAnswer(inv -> inv.getArgument(0));

        StepVerifier.create(m3Service.createMarkdownDocument(30L, "排障指南", "# 方案\n重建索引", 42L, false, true))
                .assertNext(created -> {
                    org.junit.jupiter.api.Assertions.assertEquals(888L, created.documentId());
                    org.junit.jupiter.api.Assertions.assertEquals(999L, created.versionId());
                    org.junit.jupiter.api.Assertions.assertEquals("run-888", created.runId());
                    org.junit.jupiter.api.Assertions.assertEquals("排障指南.md", created.fileName());
                })
                .verifyComplete();

        // DB failure should clean up OSS object
        when(documentRepository.save(any(KnowledgeDocument.class)))
                .thenReturn(Mono.error(new RuntimeException("db down")));
        when(ossService.deleteFile("knowledge/kb_30/guide.md")).thenReturn(Mono.just(true));

        StepVerifier.create(m3Service.createMarkdownDocument(30L, "排障指南", "# 方案\n重建索引", 42L, false, true))
                .expectErrorMessage("db down")
                .verify();

        verify(ossService).deleteFile("knowledge/kb_30/guide.md");

        // Callback failure inside single transaction should also clean up OSS object and roll back
        when(documentRepository.save(any(KnowledgeDocument.class))).thenAnswer(inv -> {
            KnowledgeDocument doc = inv.getArgument(0);
            doc.setId(889L);
            return Mono.just(doc);
        });
        when(documentIngestionService.startIngestion(889L, 30L, "auto", true))
                .thenReturn(Mono.just(new DocumentIngestionTaskDto(889L, 30L, "START", "PARSE", "auto", true, java.time.LocalDateTime.now())));
        when(runRepo.findByDocumentIdAndGeneration(889L, 1L)).thenReturn(Mono.empty());
        when(runRepo.findFirstByDocumentIdAndStatusInOrderByGenerationDesc(eq(889L), any())).thenReturn(Mono.empty());

        StepVerifier.create(m3Service.createMarkdownDocumentTransactional(
                        30L, "排障指南", "# 方案\n重建索引", 42L, false, true,
                        created -> Mono.error(new RuntimeException("publication insert failed"))))
                .expectErrorMessage("publication insert failed")
                .verify();

        verify(ossService, org.mockito.Mockito.times(2)).deleteFile("knowledge/kb_30/guide.md");

        // Pre-insert transaction guard failure (e.g. locked KB scope changed during upload) aborts before doc save and cleans OSS
        org.mockito.Mockito.reset(documentRepository, documentIngestionService);
        StepVerifier.create(m3Service.createMarkdownDocumentTransactional(
                        30L, "排障指南", "# 方案\n重建索引", 42L, false, true,
                        () -> Mono.error(new IllegalStateException("locked scope changed")),
                        created -> Mono.just(created)))
                .expectErrorMessage("locked scope changed")
                .verify();

        verify(documentRepository, never()).save(any(KnowledgeDocument.class));
        verify(documentIngestionService, never()).startIngestion(anyLong(), anyLong(), any(), any());
        verify(ossService, org.mockito.Mockito.times(3)).deleteFile("knowledge/kb_30/guide.md");
    }

    @Test
    void getDocumentIngestionLifecycle_requiresActiveVersionBeforeReportingActive() {
        DocumentVersionRepository versionRepo = org.mockito.Mockito.mock(DocumentVersionRepository.class);
        IngestionRunRepository runRepo = org.mockito.Mockito.mock(IngestionRunRepository.class);
        DocumentServiceImpl m3Service = new DocumentServiceImpl(
                documentRepository, knowledgeBaseService, ossService, documentIngestionService,
                userRepository, knowledgeCleanupCommands, documentUploadValidator, transactionalOperator,
                versionRepo, runRepo);

        // Case 1: run COMPLETED but no ACTIVE version yet -> still INGESTING
        IngestionRunRow completedRun = new IngestionRunRow();
        completedRun.setId("run-1");
        completedRun.setVersionId(10L);
        completedRun.setGeneration(1L);
        completedRun.setStatus("COMPLETED");
        when(versionRepo.findFirstByDocumentIdAndActivationStatusOrderByGenerationDesc(500L, "ACTIVE"))
                .thenReturn(Mono.empty());
        when(versionRepo.findById(10L)).thenReturn(Mono.empty());
        when(runRepo.findFirstByDocumentIdAndStatusInOrderByGenerationDesc(eq(500L), any()))
                .thenReturn(Mono.just(completedRun));

        StepVerifier.create(m3Service.getDocumentIngestionLifecycle(500L, 10L, "run-1"))
                .assertNext(lc -> org.junit.jupiter.api.Assertions.assertEquals("INGESTING", lc.status()))
                .verifyComplete();

        // Case 2: ACTIVE version present -> ACTIVE
        DocumentVersionRow activeVersion = new DocumentVersionRow();
        activeVersion.setId(10L);
        activeVersion.setGeneration(1L);
        activeVersion.setActivationStatus("ACTIVE");
        when(versionRepo.findFirstByDocumentIdAndActivationStatusOrderByGenerationDesc(500L, "ACTIVE"))
                .thenReturn(Mono.just(activeVersion));

        StepVerifier.create(m3Service.getDocumentIngestionLifecycle(500L, 10L, "run-1"))
                .assertNext(lc -> {
                    org.junit.jupiter.api.Assertions.assertEquals("ACTIVE", lc.status());
                    org.junit.jupiter.api.Assertions.assertEquals(10L, lc.activeVersionId());
                })
                .verifyComplete();

        // Case 3: FAILED run with no ACTIVE version -> FAILED with error message
        IngestionRunRow failedRun = new IngestionRunRow();
        failedRun.setId("run-fail");
        failedRun.setVersionId(11L);
        failedRun.setGeneration(1L);
        failedRun.setStatus("FAILED");
        failedRun.setErrorMessage("Embedding API timeout");
        when(versionRepo.findFirstByDocumentIdAndActivationStatusOrderByGenerationDesc(501L, "ACTIVE"))
                .thenReturn(Mono.empty());
        when(runRepo.findFirstByDocumentIdAndStatusInOrderByGenerationDesc(eq(501L), any()))
                .thenReturn(Mono.just(failedRun));

        StepVerifier.create(m3Service.getDocumentIngestionLifecycle(501L, null, "run-fail"))
                .assertNext(lc -> {
                    org.junit.jupiter.api.Assertions.assertEquals("FAILED", lc.status());
                    org.junit.jupiter.api.Assertions.assertEquals("Embedding API timeout", lc.errorMessage());
                })
                .verifyComplete();
    }

    private void assertDocumentDto(DocumentDto dto) {
        org.junit.jupiter.api.Assertions.assertEquals(12L, dto.getId());
        org.junit.jupiter.api.Assertions.assertEquals("公开知识库", dto.getKnowledgeBaseName());
        org.junit.jupiter.api.Assertions.assertEquals("uploader", dto.getUploaderName());
        org.junit.jupiter.api.Assertions.assertEquals("readme.md", dto.getFileName());
    }
}
