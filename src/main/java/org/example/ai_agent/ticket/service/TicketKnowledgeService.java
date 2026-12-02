package org.example.ai_agent.ticket.service;

import org.example.ai_agent.ticket.dto.PublishTicketKnowledgeRequest;
import org.example.ai_agent.ticket.dto.TicketKnowledgePreviewDto;
import org.example.ai_agent.ticket.dto.TicketKnowledgePublicationDto;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * M3 知识回流服务：
 * 已关闭工单按目标知识库权限裁剪草稿 -> 幂等新建 Markdown 文档并复用异步入库管线 -> 联合跟踪版本激活状态与失败重试。
 */
public interface TicketKnowledgeService {

    Mono<TicketKnowledgePreviewDto> buildPreview(Long ticketId,
                                                 Long actorUserId,
                                                 boolean isMaintainer,
                                                 Long targetKnowledgeBaseId);

    Mono<TicketKnowledgePublicationDto> publishKnowledge(Long ticketId,
                                                         Long actorUserId,
                                                         boolean isMaintainer,
                                                         PublishTicketKnowledgeRequest request);

    Flux<TicketKnowledgePublicationDto> listPublications(Long ticketId,
                                                         Long actorUserId,
                                                         boolean isMaintainer);

    Mono<TicketKnowledgePublicationDto> retryPublication(Long ticketId,
                                                         Long publicationId,
                                                         Long actorUserId,
                                                         boolean isMaintainer);
}
