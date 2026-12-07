package com.ashu.distributed_codevora.intelligence_service.dto.chat;

public record StreamResponse(String text, String error) {
    public StreamResponse(String text) {
        this(text, null);
    }
}
