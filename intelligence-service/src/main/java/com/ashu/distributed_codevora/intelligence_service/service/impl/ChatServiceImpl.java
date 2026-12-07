package com.ashu.distributed_codevora.intelligence_service.service.impl;

import com.ashu.distributed_codevora.common_lib.security.AuthUtil;
import com.ashu.distributed_codevora.intelligence_service.dto.chat.ChatResponse;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatMessage;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatSession;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatSessionId;
import com.ashu.distributed_codevora.intelligence_service.mapper.ChatMapper;
import com.ashu.distributed_codevora.intelligence_service.repository.ChatMessageRepository;
import com.ashu.distributed_codevora.intelligence_service.repository.ChatSessionRepository;
import com.ashu.distributed_codevora.intelligence_service.service.ChatService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
@Slf4j
public class ChatServiceImpl implements ChatService {

    private final ChatMessageRepository chatMessageRepository;
    private final ChatSessionRepository chatSessionRepository;
    private final AuthUtil authUtil;
    private final ChatMapper chatMapper;

    @Override
    @PreAuthorize("@security.canViewProject(#projectId)")
    public List<ChatResponse> getProjectChatHistory(Long projectId) {
        Long userId = authUtil.getCurrentUserId();

        ChatSession chatSession = chatSessionRepository.getReferenceById(
                new ChatSessionId(projectId, userId)
        );

        List<ChatMessage> chatMessageList = chatMessageRepository.findByChatSession(chatSession);

        return chatMapper.fromListOfChatMessage(chatMessageList);
    }
}
