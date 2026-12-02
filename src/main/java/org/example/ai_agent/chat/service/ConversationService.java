package org.example.ai_agent.chat.service;

import org.example.ai_agent.admin.dto.AdminPageDto;
import org.example.ai_agent.chat.entity.Conversation;
import org.example.ai_agent.chat.entity.Message;
import org.example.ai_agent.chat.dto.ConversationWithPreview;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;


    public interface ConversationService {
    Mono<Conversation> createConversation(Conversation conversation);
    Mono<Message> addMessageToConversation(Message message);
    Flux<Message> getMessagesByConversationId(Long conversationId);
    Flux<Message> getMessagesByConversationId(Long conversationId, Long userId);
    default Flux<Message> getMessagesByConversationId(Long conversationId, Long userId,
                                                      boolean recoveryAdmin, boolean maintainer) {
        return getMessagesByConversationId(conversationId, userId);
    }
    Flux<ConversationWithPreview> getRecentConversationsWithPreview(Long userId);
    default Flux<ConversationWithPreview> getRecentConversationsWithPreview(Long userId,
                                                                            boolean recoveryAdmin,
                                                                            boolean maintainer) {
        return getRecentConversationsWithPreview(userId);
    }
    Flux<ConversationWithPreview> getAllRecentConversations(Integer page, Integer size);
    Mono<AdminPageDto<ConversationWithPreview>> getAllRecentConversationsPage(Integer page, Integer size,
                                                                              String keyword);
    Flux<ConversationWithPreview> getConversationsForAdminByUserId(Long userId, Integer page, Integer size);
    Mono<Conversation> getConversationById(Long conversationId);
    Mono<Conversation> getConversationById(Long conversationId, Long userId);
    Mono<Void> deleteConversation(Long conversationId, Long userId);
    Mono<Void> deleteConversationAsAdmin(Long conversationId);
}

