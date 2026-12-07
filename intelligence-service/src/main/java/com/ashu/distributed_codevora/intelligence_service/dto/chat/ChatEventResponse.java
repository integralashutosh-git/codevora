package com.ashu.distributed_codevora.intelligence_service.dto.chat;


import com.ashu.distributed_codevora.common_lib.enums.ChatEventType;

public record ChatEventResponse(
        Long id,
        ChatEventType type,
        Integer sequenceOrder,
        String content,
        String filePath,
        String metadata
) {
}
