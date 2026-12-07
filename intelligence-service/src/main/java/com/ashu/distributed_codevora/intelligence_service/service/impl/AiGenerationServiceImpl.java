package com.ashu.distributed_codevora.intelligence_service.service.impl;

import com.ashu.distributed_codevora.common_lib.enums.ChatEventStatus;
import com.ashu.distributed_codevora.common_lib.enums.ChatEventType;
import com.ashu.distributed_codevora.common_lib.enums.MessageRole;
import com.ashu.distributed_codevora.common_lib.error.ResourceNotFoundException;
import com.ashu.distributed_codevora.common_lib.event.FileStoreRequestEvent;
import com.ashu.distributed_codevora.common_lib.security.AuthUtil;
import com.ashu.distributed_codevora.intelligence_service.client.WorkspaceClient;
import com.ashu.distributed_codevora.intelligence_service.dto.chat.StreamResponse;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatEvent;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatMessage;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatSession;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatSessionId;
import com.ashu.distributed_codevora.intelligence_service.llm.CodeGenerationTools;
import com.ashu.distributed_codevora.intelligence_service.llm.FileTreeContextAdvisor;
import com.ashu.distributed_codevora.intelligence_service.llm.LlmResponseParser;
import com.ashu.distributed_codevora.intelligence_service.llm.PromptUtils;
import com.ashu.distributed_codevora.intelligence_service.repository.ChatEventRepository;
import com.ashu.distributed_codevora.intelligence_service.repository.ChatMessageRepository;
import com.ashu.distributed_codevora.intelligence_service.repository.ChatSessionRepository;
import com.ashu.distributed_codevora.intelligence_service.service.AiGenerationService;
import com.ashu.distributed_codevora.intelligence_service.service.UsageService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
@Slf4j
public class AiGenerationServiceImpl implements AiGenerationService {

    private final ChatClient chatClient;
    private final AuthUtil authUtil;
    private final FileTreeContextAdvisor fileTreeContextAdvisor;
    private final ChatSessionRepository chatSessionRepository;
    private final LlmResponseParser llmResponseParser;
    private final ChatMessageRepository chatMessageRepository;
    private final ChatEventRepository chatEventRepository;
    private final UsageService usageService;
    private final WorkspaceClient workspaceClient;
    private final KafkaTemplate<String, Object> kafkaTemplate;

    @Value("${spring.ai.openai.chat.api-key:${spring.ai.openai.api-key:}}")
    private String providerApiKey;

    @Override
    @PreAuthorize("@security.canEditProject(#projectId)")
    public Flux<StreamResponse> streamResponse(String userMessage, Long projectId) {
        if (providerApiKey.isBlank() || "unconfigured".equals(providerApiKey)) {
            return Flux.just(new StreamResponse(null,
                    "AI generation requires an API key. Configure the AI provider on the server, then retry."));
        }

//        usageService.checkDailyTokensUsage();

        Long userId = authUtil.getCurrentUserId();
        ChatSession chatSession = createChatSessionIfNotExists(projectId, userId);

        Map<String, Object> advisorParams = Map.of(
                "userId", userId,
                "projectId", projectId
        );

        StringBuilder fullResponseBuffer = new StringBuilder();
        CodeGenerationTools codeGenerationTools = new CodeGenerationTools(projectId, workspaceClient);

        AtomicReference<Long> startTime = new AtomicReference<>(System.currentTimeMillis());
        AtomicReference<Long> endTime = new AtomicReference<>(0L);
        AtomicReference<Usage> usageRef = new AtomicReference<>();

        return chatClient.prompt()
                .system(PromptUtils.CODE_GENERATION_SYSTEM_PROMPT)
                .user(userMessage)
                .tools(codeGenerationTools)
                .advisors(advisorSpec -> {
                            advisorSpec.params(advisorParams);
                            advisorSpec.advisors(fileTreeContextAdvisor);
                        }
                )
                .stream()
                .chatResponse()
                .timeout(Duration.ofSeconds(120))
                .map(response -> {
                    String content = response.getResult() == null ? null : response.getResult().getOutput().getText();

                    if(content != null && !content.isEmpty() && endTime.get() == 0) { // first non-empty chunk received
                        endTime.set(System.currentTimeMillis());
                    }

                    if(response.getMetadata().getUsage() != null) {
                        usageRef.set(response.getMetadata().getUsage());
                    }

                    if (content != null) fullResponseBuffer.append(content);
                    return new StreamResponse(content == null ? "" : content);
                })
                .doOnComplete(() -> {
                    Schedulers.boundedElastic().schedule(() -> {
//                        parseAndSaveFiles(fullResponseBuffer.toString(), projectId);

                        long duration = Math.max(0, endTime.get() - startTime.get()) / 1000;
                        finalizeChats(userMessage, chatSession, fullResponseBuffer.toString(), duration, usageRef.get(), userId);
                    });
                })
                .onErrorResume(WebClientResponseException.Unauthorized.class, error -> {
                    log.warn("AI provider rejected its API key for projectId: {}", projectId);
                    return Flux.just(new StreamResponse(null,
                            "The AI provider rejected the server's API key. Check the key and retry."));
                })
                .onErrorResume(WebClientResponseException.TooManyRequests.class, error -> {
                    String responseBody = error.getResponseBodyAsString();
                    boolean quotaExhausted = responseBody.contains("\"insufficient_quota\"")
                            || responseBody.contains("\"RESOURCE_EXHAUSTED\"");
                    log.warn("AI provider returned 429 for projectId: {} (quota exhausted: {})", projectId, quotaExhausted);
                    String message = quotaExhausted
                            ? "The AI provider has no available quota. Check its billing and usage limits."
                            : "The AI provider is rate limiting requests. Wait a moment and retry.";
                    return Flux.just(new StreamResponse(null, message));
                })
                .onErrorResume(WebClientResponseException.NotFound.class, error -> {
                    log.warn("AI provider returned 404 for projectId: {}", projectId);
                    return Flux.just(new StreamResponse(null,
                            "The configured AI model or endpoint is unavailable. Check the provider settings and retry."));
                })
                .onErrorResume(error -> error instanceof IllegalStateException
                                && error.getMessage() != null
                                && error.getMessage().startsWith("No ToolCallback found for tool name:"),
                        error -> {
                            log.warn("AI provider called an unsupported tool for projectId: {}", projectId);
                            return Flux.just(new StreamResponse(null,
                                    "The AI tried to use an unsupported tool. Retry the request."));
                        })
                .onErrorResume(TimeoutException.class, error -> {
                    log.warn("AI generation stream timed out for projectId: {}", projectId);
                    return Flux.just(new StreamResponse(null,
                            "The AI provider stopped responding. Retry the request."));
                })
                .doOnError(error -> log.error("Error during streaming for projectId: {}", projectId));
    }

    private void finalizeChats(String userMessage, ChatSession chatSession, String fullText, Long duration, Usage usage, Long userId) {
        Long projectId = chatSession.getId().getProjectId();

        if(usage != null) {
            int totalTokens = usage.getTotalTokens();
            usageService.recordTokenUsage(chatSession.getId().getUserId(), totalTokens);
        }

        // Save the User message
        chatMessageRepository.save(
                ChatMessage.builder()
                        .chatSession(chatSession)
                        .role(MessageRole.USER)
                        .content(userMessage)
                        .tokensUsed(usage == null ? 0 : usage.getPromptTokens())
                        .build()
        );

        ChatMessage assistantChatMessage = ChatMessage.builder()
                .role(MessageRole.ASSISTANT)
                .content(fullText)
                .chatSession(chatSession)
                .tokensUsed(usage == null ? 0 : usage.getCompletionTokens())
                .build();

        assistantChatMessage = chatMessageRepository.save(assistantChatMessage);

        List<ChatEvent> chatEventList = llmResponseParser.parseChatEvents(fullText, assistantChatMessage);
        chatEventList.addFirst(ChatEvent.builder()
                        .type(ChatEventType.THOUGHT)
                        .status(ChatEventStatus.CONFIRMED)
                        .chatMessage(assistantChatMessage)
                        .content("Thought for "+duration+"s")
                        .sequenceOrder(0)
                .build());

        List<FileStoreRequestEvent> requests = new ArrayList<>();
        for (ChatEvent event : chatEventList) {
            if (event.getType() == ChatEventType.FILE_EDIT) {
                String sagaId = UUID.randomUUID().toString();
                event.setSagaId(sagaId);
                requests.add(new FileStoreRequestEvent(projectId, sagaId, event.getFilePath(), event.getContent(), userId));
            }
        }

        chatEventRepository.saveAll(chatEventList);
        for (FileStoreRequestEvent request : requests) {
            kafkaTemplate.send("file-storage-request-event", "project-" + projectId, request);
        }
    }

    private ChatSession createChatSessionIfNotExists(Long projectId, Long userId) {
        ChatSessionId chatSessionId = new ChatSessionId(projectId, userId);
        ChatSession chatSession = chatSessionRepository.findById(chatSessionId).orElse(null);

        if(chatSession == null) {
            chatSession = ChatSession.builder()
                    .id(chatSessionId)
                    .build();

            chatSession = chatSessionRepository.save(chatSession);
        }
        return chatSession;
    }
}
