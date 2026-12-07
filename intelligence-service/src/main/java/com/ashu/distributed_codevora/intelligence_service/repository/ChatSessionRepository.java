package com.ashu.distributed_codevora.intelligence_service.repository;

import com.ashu.distributed_codevora.intelligence_service.entity.ChatSession;
import com.ashu.distributed_codevora.intelligence_service.entity.ChatSessionId;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChatSessionRepository extends JpaRepository<ChatSession, ChatSessionId> {
}
