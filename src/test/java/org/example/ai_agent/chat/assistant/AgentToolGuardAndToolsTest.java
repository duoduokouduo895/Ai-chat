package org.example.ai_agent.chat.assistant;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.example.ai_agent.chat.domain.AgentToolEvent;
import org.example.ai_agent.document.service.DocumentService;
import org.example.ai_agent.knowledge.domain.RetrievalOutcome;
import org.example.ai_agent.knowledge.service.HybridRetrievalService;
import org.example.ai_agent.knowledge.service.HybridRetrievalService.RetrievalCandidate;
import org.example.ai_agent.knowledge.service.KnowledgeBaseService;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentToolGuardAndToolsTest {

    @Test
    void searchKnowledgeBaseEnforcesSelectedKbScopeAndMaxToolCalls() {
        HybridRetrievalService retrievalService = mock(HybridRetrievalService.class);
        KnowledgeBaseService kbService = mock(KnowledgeBaseService.class);
        DocumentService docService = mock(DocumentService.class);
        SimpleMeterRegistry meters = new SimpleMeterRegistry();
        List<AgentToolEvent> events = new ArrayList<>();

        RetrievalCandidate hit = new RetrievalCandidate(
                "emb-1", 7L, 20L, 1L, 100L, "限流阈值为 60 次/分钟", "限流手册", "运维库", 0, 0.91);
        when(retrievalService.retrieveDetailed(eq("限流阈值"), eq(List.of(7L)), eq(5), eq(0.3D), eq(42L), eq(false)))
                .thenReturn(Mono.just(RetrievalOutcome.of(List.of(hit), List.of(), 12L)));

        AgentToolGuard guard = new AgentToolGuard(1, events::add, meters);
        KnowledgeAssistantToolGateway gateway = new KnowledgeAssistantToolGateway(
                42L, false, List.of(7L), kbService, docService, retrievalService, 5, 0.3D);
        KnowledgeAssistantTools tools = new KnowledgeAssistantTools(gateway, guard);

        String first = tools.searchKnowledgeBase("限流阈值", null);
        assertTrue(first.contains("[1] 文档：限流手册"));
        assertTrue(first.contains("限流阈值为 60 次/分钟"));

        // 2nd call exceeds maxToolCalls=1 -> blocked cleanly
        String second = tools.searchKnowledgeBase("其他问题", null);
        assertTrue(second.contains("上限"));

        assertEquals(3, events.size());
        assertEquals(AgentToolEvent.STATUS_STARTED, events.get(0).status());
        assertEquals(AgentToolEvent.STATUS_COMPLETED, events.get(1).status());
        assertEquals(AgentToolEvent.STATUS_BLOCKED, events.get(2).status());
        assertEquals(1.0d, meters.counter("assistant.agent.tool.calls", "tool", "searchKnowledgeBase", "outcome", "completed").count());
        assertEquals(1.0d, meters.counter("assistant.agent.tool.calls", "tool", "searchKnowledgeBase", "outcome", "blocked").count());

        // Attempting to query an unselected KB ID is blocked by scope enforcement
        KnowledgeAssistantToolGateway scopedGateway = new KnowledgeAssistantToolGateway(
                42L, false, List.of(7L), kbService, docService, retrievalService, 5, 0.3D);
        assertTrue(scopedGateway.searchKnowledge("越权查询", 999L).isEmpty());
        verify(retrievalService, never()).retrieveDetailed(eq("越权查询"), any(), any(), any(), any(), eq(false));
    }
}
