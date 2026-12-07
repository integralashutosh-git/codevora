package com.ashu.distributed_codevora.workspace_service.dto.project;


import com.ashu.distributed_codevora.common_lib.enums.ProjectRole;

import java.time.Instant;

public record ProjectSummaryResponse(
        Long id,
        String name,
        Instant createdAt,
        Instant updatedAt,
        ProjectRole role
) {
}
