package org.example.ai_agent.knowledge.controller;

import jakarta.validation.Valid;
import org.example.ai_agent.admin.dto.AdminPageDto;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseCreateDto;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseDto;
import org.example.ai_agent.knowledge.dto.KnowledgeBaseStatsDto;
import org.example.ai_agent.knowledge.dto.KnowledgeSearchDto;
import org.example.ai_agent.knowledge.dto.KnowledgeSearchResultDto;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.example.ai_agent.knowledge.service.KnowledgeChunkSearchService;
import org.example.ai_agent.knowledge.service.RagService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** HTTP seam for knowledge-base management and retrieval. */
@RestController
@RequestMapping("/api/knowledge")
public class KnowledgeController {
    private final org.example.ai_agent.knowledge.cleanup.KnowledgeCleanupCommands cleanup;

    private final RagService ragService;
    private final KnowledgeBaseService knowledgeBaseService;
    private final KnowledgeChunkSearchService knowledgeChunkSearchService;
    private final KnowledgeAccessContextResolver accessContextResolver;

    public KnowledgeController(RagService ragService,
                               KnowledgeBaseService knowledgeBaseService,
                               KnowledgeChunkSearchService knowledgeChunkSearchService,
                               KnowledgeAccessContextResolver accessContextResolver, org.example.ai_agent.knowledge.cleanup.KnowledgeCleanupCommands cleanup) {
        this.ragService = ragService;
        this.knowledgeBaseService = knowledgeBaseService;
        this.knowledgeChunkSearchService = knowledgeChunkSearchService;
        this.accessContextResolver = accessContextResolver;
        this.cleanup = cleanup;
    }

    @PostMapping("/search")
    public Mono<KnowledgeSearchResultDto> searchKnowledge(@Valid @RequestBody KnowledgeSearchDto searchRequest,
                                                           Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMap(access -> access.isMaintainer() && !access.isRecoveryAdmin()
                        ? ragService.searchKnowledge(searchRequest, access.userId(), false, true)
                        : ragService.searchKnowledge(searchRequest, access.userId(), access.isRecoveryAdmin()));
    }

    @PostMapping("/bases")
    public Mono<KnowledgeBaseDto> createKnowledgeBase(@Valid @RequestBody KnowledgeBaseCreateDto createRequest,
                                                       Authentication authentication) {
        return accessContextResolver.requireUser(authentication)
                .flatMap(access -> access.isMaintainer()
                        ? knowledgeBaseService.createKnowledgeBase(createRequest, access.userId(), false, true)
                        : knowledgeBaseService.createKnowledgeBase(createRequest, access.userId()));
    }

    @PostMapping("/admin/bases")
    public Mono<KnowledgeBaseDto> createKnowledgeBaseForAdmin(@Valid @RequestBody KnowledgeBaseCreateDto createRequest,
                                                               @RequestParam Long creatorId,
                                                               Authentication authentication) {
        return accessContextResolver.requireAdmin(authentication)
                .then(accessContextResolver.resolve(authentication))
                .flatMap(access -> {
                    boolean requestedMaintainerOnly = "MAINTAINER_ONLY".equalsIgnoreCase(createRequest.getVisibilityScope());
                    if (requestedMaintainerOnly && !access.isRecoveryAdmin() && !access.isMaintainer()) {
                        return Mono.error(new SecurityException("仅维护者可创建仅维护者可见的知识库"));
                    }
                    return accessContextResolver.requireExistingUserId(creatorId, "知识库归属用户不存在")
                            .flatMap(validCreatorId -> requestedMaintainerOnly
                                    ? knowledgeBaseService.createKnowledgeBase(
                                            createRequest, validCreatorId, access.isRecoveryAdmin(), access.isMaintainer())
                                    : knowledgeBaseService.createKnowledgeBase(createRequest, validCreatorId));
                });
    }

    @GetMapping("/bases")
    public Flux<KnowledgeBaseDto> getKnowledgeBases(@RequestParam(required = false) Boolean publicOnly,
                                                     @RequestParam(defaultValue = "0") Integer page,
                                                     @RequestParam(defaultValue = "10") Integer size,
                                                     Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMapMany(access -> access.isMaintainer() && !access.isRecoveryAdmin()
                        ? knowledgeBaseService.getKnowledgeBases(access.userId(), publicOnly, false, true, page, size)
                        : knowledgeBaseService.getKnowledgeBases(
                                access.isRecoveryAdmin() ? null : access.userId(), publicOnly, page, size));
    }

    @GetMapping("/admin/bases")
    public Flux<KnowledgeBaseDto> getAllKnowledgeBasesForAdmin(@RequestParam(defaultValue = "0") Integer page,
                                                                @RequestParam(defaultValue = "100") Integer size,
                                                                Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMapMany(access -> {
                    if (!access.isAdmin()) {
                        return Flux.error(new SecurityException("当前用户无权访问管理员资源"));
                    }
                    if (access.isRecoveryAdmin()) {
                        return knowledgeBaseService.getAllKnowledgeBases(page, size);
                    }
                    return knowledgeBaseService.getVisibleKnowledgeBasesForAdmin(
                            access.userId(), access.isMaintainer(), page, size);
                });
    }

    @GetMapping("/admin/bases/page")
    public Mono<AdminPageDto<KnowledgeBaseDto>> getAllKnowledgeBasesPageForAdmin(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "10") Integer size,
            @RequestParam(required = false) String keyword,
            Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMap(access -> {
                    if (!access.isAdmin()) {
                        return Mono.error(new SecurityException("当前用户无权访问管理员资源"));
                    }
                    if (access.isRecoveryAdmin()) {
                        return knowledgeBaseService.getAllKnowledgeBasesPage(page, size, keyword);
                    }
                    return knowledgeBaseService.getVisibleKnowledgeBasesPageForAdmin(
                            access.userId(), access.isMaintainer(), page, size, keyword);
                });
    }

    @PostMapping("/admin/chunk-search/rebuild")
    public Mono<Void> rebuildKnowledgeChunkSearchIndex(Authentication authentication) {
        return accessContextResolver.requireAdmin(authentication)
                .then(knowledgeChunkSearchService.rebuildAllChunks());
    }

    @GetMapping("/bases/{id}")
    public Mono<KnowledgeBaseDto> getKnowledgeBase(@PathVariable Long id, Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMap(access -> access.isMaintainer() && !access.isRecoveryAdmin()
                        ? knowledgeBaseService.getKnowledgeBase(id, access.userId(), false, true)
                        : knowledgeBaseService.getKnowledgeBase(id, access.userId(), access.isRecoveryAdmin()));
    }

    @GetMapping("/bases/{id}/stats")
    public Mono<KnowledgeBaseStatsDto> getKnowledgeBaseStats(@PathVariable Long id, Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMap(access -> access.isMaintainer() && !access.isRecoveryAdmin()
                        ? knowledgeBaseService.getKnowledgeBaseStats(id, access.userId(), false, true)
                        : knowledgeBaseService.getKnowledgeBaseStats(id, access.userId(), access.isRecoveryAdmin()));
    }

    @PutMapping("/bases/{id}")
    public Mono<KnowledgeBaseDto> updateKnowledgeBase(@PathVariable Long id,
                                                       @Valid @RequestBody KnowledgeBaseCreateDto updateRequest,
                                                       Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMap(access -> access.isMaintainer() && !access.isRecoveryAdmin()
                        ? knowledgeBaseService.updateKnowledgeBase(id, updateRequest, access.userId(), false, true)
                        : knowledgeBaseService.updateKnowledgeBase(id, updateRequest, access.userId(), access.isRecoveryAdmin()));
    }

    @DeleteMapping("/bases/{id}")
    public Mono<org.springframework.http.ResponseEntity<org.example.ai_agent.document.domain.CleanupOperation>> deleteKnowledgeBase(@PathVariable Long id, Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMap(access -> cleanup.deleteKnowledgeBase(id, access.userId(), access.isRecoveryAdmin()))
                .map(operation -> org.springframework.http.ResponseEntity.accepted().body(operation));
    }

    @GetMapping("/bases/{id}/exists")
    public Mono<Boolean> checkKnowledgeBaseExists(@PathVariable Long id, Authentication authentication) {
        return accessContextResolver.resolve(authentication)
                .flatMap(access -> (access.isMaintainer() && !access.isRecoveryAdmin()
                        ? knowledgeBaseService.getAuthorizedKnowledgeBase(id, access.userId(), false, true, false)
                        : knowledgeBaseService.getAuthorizedKnowledgeBase(id, access.userId(), access.isRecoveryAdmin(), false))
                        .thenReturn(Boolean.TRUE));
    }
}
