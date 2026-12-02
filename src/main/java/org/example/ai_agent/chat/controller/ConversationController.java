package org.example.ai_agent.chat.controller;

import jakarta.validation.Valid;
import org.example.ai_agent.admin.dto.AdminPageDto;
import org.example.ai_agent.chat.dto.ConversationWithPreview;
import org.example.ai_agent.chat.dto.MessageDto;
import org.example.ai_agent.auth.security.RequestActorResolver;
import org.example.ai_agent.chat.entity.Conversation;
import org.example.ai_agent.chat.entity.Message;
import org.example.ai_agent.chat.service.ConversationService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
@RequestMapping("/api/conversations")
public class ConversationController {

    private final ConversationService conversationService;
    private final RequestActorResolver requestActorResolver;

    public ConversationController(ConversationService conversationService, RequestActorResolver requestActorResolver) {
        this.conversationService = conversationService;
        this.requestActorResolver = requestActorResolver;
    }

    @PostMapping
    public Mono<Conversation> createConversation(Authentication authentication) {
        return requestActorResolver.requireUserId(authentication)
                .flatMap(userId -> {
                    Conversation conversation = new Conversation();
                    conversation.setUserId(userId);
                    conversation.setTitle("New Conversation");
                    return conversationService.createConversation(conversation);
                });
    }

    @PostMapping("/{conversationId}/messages")
    public Mono<Message> addMessage(@PathVariable Long conversationId, @Valid @RequestBody MessageDto messageDto, Authentication authentication) {
        return requestActorResolver.requireUserId(authentication)
                .flatMap(userId -> conversationService.getConversationById(conversationId, userId)
                        .flatMap(conversation -> {
                            Message message = new Message();
                            message.setConversationId(conversation.getId());
                            message.setSender("user");
                            message.setContent(messageDto.getContent());
                            message.setModel(messageDto.getModel());
                            if (org.springframework.util.StringUtils.hasText(messageDto.getClientMessageId())) {
                                message.setDeduplicationKey("user:" + userId + ":" + messageDto.getClientMessageId().trim());
                            }
                            return conversationService.addMessageToConversation(message);
                        }));
    }

    @GetMapping("/{conversationId}/messages")
    public Flux<Message> getMessages(@PathVariable Long conversationId, Authentication authentication) {
        return requestActorResolver.resolve(authentication)
                .flatMapMany(actor -> {
                    if (actor.isRecoveryAdmin() || actor.userId() == null || actor.userId() <= 0) {
                        return Flux.error(new SecurityException("实例恢复管理员账号不能访问业务用户个人会话，请使用管理端专用接口"));
                    }
                    return actor.isMaintainer()
                            ? conversationService.getMessagesByConversationId(conversationId, actor.userId(), false, true)
                            : conversationService.getMessagesByConversationId(conversationId, actor.userId());
                });
    }

    @GetMapping("/recent")
    public Flux<ConversationWithPreview> getRecentConversations(Authentication authentication) {
        return requestActorResolver.resolve(authentication)
                .flatMapMany(actor -> {
                    if (actor.isRecoveryAdmin() || actor.userId() == null || actor.userId() <= 0) {
                        return Flux.error(new SecurityException("实例恢复管理员账号不能访问业务用户个人会话，请使用管理端专用接口"));
                    }
                    return actor.isMaintainer()
                            ? conversationService.getRecentConversationsWithPreview(actor.userId(), false, true)
                            : conversationService.getRecentConversationsWithPreview(actor.userId());
                });
    }

    @GetMapping("/admin")
    public Flux<ConversationWithPreview> getAllConversationsForAdmin(@RequestParam(defaultValue = "0") Integer page,
                                                                     @RequestParam(defaultValue = "20") Integer size,
                                                                     Authentication authentication) {
        return requestActorResolver.resolve(authentication)
                .flatMapMany(actor -> {
                    if (!actor.admin()) {
                        return Flux.error(new SecurityException("当前用户无权访问管理员资源"));
                    }
                    Flux<ConversationWithPreview> previews = conversationService.getAllRecentConversations(page, size);
                    return actor.isRecoveryAdmin() ? previews : previews.map(ConversationController::metadataOnlyPreview);
                });
    }

    @GetMapping("/admin/page")
    public Mono<AdminPageDto<ConversationWithPreview>> getAllConversationsPageForAdmin(
            @RequestParam(defaultValue = "0") Integer page,
            @RequestParam(defaultValue = "10") Integer size,
            @RequestParam(required = false) String keyword,
            Authentication authentication) {
        return requestActorResolver.resolve(authentication)
                .flatMap(actor -> {
                    if (!actor.admin()) {
                        return Mono.error(new SecurityException("当前用户无权访问管理员资源"));
                    }
                    Mono<AdminPageDto<ConversationWithPreview>> result =
                            conversationService.getAllRecentConversationsPage(page, size, keyword);
                    if (actor.isRecoveryAdmin()) {
                        return result;
                    }
                    return result.map(pageDto -> new AdminPageDto<>(
                            pageDto.getItems().stream().map(ConversationController::metadataOnlyPreview).toList(),
                            pageDto.getTotal(),
                            pageDto.getSummary()));
                });
    }

    private static ConversationWithPreview metadataOnlyPreview(ConversationWithPreview item) {
        if (item == null) {
            return null;
        }
        return new ConversationWithPreview(
                item.getId(),
                item.getTitle(),
                item.getCreatedAt(),
                item.getUpdatedAt(),
                item.getUserId(),
                null,
                null);
    }

    @DeleteMapping("/{conversationId}")
    public Mono<ResponseEntity<Void>> deleteConversation(@PathVariable Long conversationId, Authentication authentication) {
        return requestActorResolver.requireUserId(authentication)
                .flatMap(userId -> conversationService.deleteConversation(conversationId, userId))
                .thenReturn(new ResponseEntity<Void>(HttpStatus.NO_CONTENT));
    }

    @DeleteMapping("/admin/{conversationId}")
    public Mono<ResponseEntity<Void>> deleteConversationForAdmin(@PathVariable Long conversationId) {
        return conversationService.deleteConversationAsAdmin(conversationId)
                .thenReturn(new ResponseEntity<Void>(HttpStatus.NO_CONTENT));
    }

}
