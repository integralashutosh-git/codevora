package com.ashu.distributed_codevora.workspace_service.repository;

import com.ashu.distributed_codevora.workspace_service.entity.ProcessedEvent;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ProcessedEventRepository extends JpaRepository<ProcessedEvent, String> {
}
