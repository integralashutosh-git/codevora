package com.ashu.distributed_codevora.workspace_service.service;

import com.ashu.distributed_codevora.workspace_service.dto.project.DeployResponse;
import org.jspecify.annotations.Nullable;

public interface DeploymentService {
    @Nullable DeployResponse deploy(Long projectId);
}
