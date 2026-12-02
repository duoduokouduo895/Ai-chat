package org.example.ai_agent.document.controller;

import org.example.ai_agent.auth.repository.UserRepository;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.auth.service.RepositoryActorIdentityLookup;
import org.example.ai_agent.document.dto.DocumentDto;
import org.example.ai_agent.document.service.DocumentChunkService;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.cleanup.KnowledgeCleanupCommands;
import org.example.ai_agent.knowledge.controller.KnowledgeAccessContextResolver;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeDocumentDownloadTest {

    @Mock private DocumentService documentService;
    @Mock private DocumentChunkService documentChunkService;
    @Mock private KnowledgeDocumentUploadFacade uploadFacade;
    @Mock private KnowledgeCleanupCommands cleanup;
    @Mock private KnowledgeBaseService knowledgeBaseService;
    @Mock private UserRepository userRepository;

    private KnowledgeDocumentController controller;

    @BeforeEach
    void setUp() {
        RepositoryActorIdentityLookup identityLookup = new RepositoryActorIdentityLookup(userRepository);
        RequestActorResolver actorResolver = new RequestActorResolver(identityLookup);
        KnowledgeAccessContextResolver accessResolver =
                new KnowledgeAccessContextResolver(knowledgeBaseService, identityLookup, actorResolver);
        controller = new KnowledgeDocumentController(
                documentService, documentChunkService, accessResolver, uploadFacade, cleanup);
    }

    @Test
    void streamsAuthenticatedLocalFileDirectlyWithoutRedirect() throws Exception {
        UsernamePasswordAuthenticationToken memberAuth = new UsernamePasswordAuthenticationToken(
                "alice", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_MEMBER")));
        memberAuth.setDetails(10L);

        DocumentDto dto = new DocumentDto();
        dto.setId(55L);
        dto.setFileName("排障手册.md");
        dto.setFileType("md");
        dto.setOssPath("knowledge-base/kb_1/2026/12/02/abc.md");
        dto.setOssUrl("local://knowledge-base/kb_1/2026/12/02/abc.md");

        byte[] content = "# 排障步骤\n验证通过".getBytes(StandardCharsets.UTF_8);
        when(documentService.getDocument(55L, 10L, false)).thenReturn(Mono.just(dto));
        when(documentService.openDocumentDownload(55L, 10L, false, false))
                .thenReturn(Mono.just(new DocumentService.DocumentDownloadResource(
                        "排障手册.md", "md", (long) content.length, new ByteArrayInputStream(content))));

        ResponseEntity<Resource> response = controller.downloadDocument(55L, memberAuth).block();
        assertNotNull(response);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION).contains("attachment"));

        Resource body = response.getBody();
        assertNotNull(body);
        String downloaded = new String(body.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertEquals("# 排障步骤\n验证通过", downloaded);
    }

    @Test
    void preservesFoundRedirectForExternalCloudOssUrls() {
        UsernamePasswordAuthenticationToken memberAuth = new UsernamePasswordAuthenticationToken(
                "alice", "n/a", List.of(
                        new SimpleGrantedAuthority("ROLE_USER"),
                        new SimpleGrantedAuthority("ROLE_MEMBER")));
        memberAuth.setDetails(10L);

        DocumentDto dto = new DocumentDto();
        dto.setId(56L);
        dto.setFileName("manual.pdf");
        dto.setOssUrl("https://cdn.example.com/knowledge-base/kb_1/manual.pdf");

        when(documentService.getDocument(56L, 10L, false)).thenReturn(Mono.just(dto));

        StepVerifier.create(controller.downloadDocument(56L, memberAuth))
                .assertNext(response -> {
                    assertEquals(HttpStatus.FOUND, response.getStatusCode());
                    assertEquals("https://cdn.example.com/knowledge-base/kb_1/manual.pdf",
                            response.getHeaders().getFirst(HttpHeaders.LOCATION));
                })
                .verifyComplete();
    }
}
