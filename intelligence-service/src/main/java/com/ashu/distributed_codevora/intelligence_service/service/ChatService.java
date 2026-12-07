package com.ashu.distributed_codevora.intelligence_service.service;


import com.ashu.distributed_codevora.intelligence_service.dto.chat.ChatResponse;

import java.util.List;

public interface ChatService {

    List<ChatResponse> getProjectChatHistory(Long projectId);
}
