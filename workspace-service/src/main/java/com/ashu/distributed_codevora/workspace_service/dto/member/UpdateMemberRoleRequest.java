package com.ashu.distributed_codevora.workspace_service.dto.member;

import com.ashu.distributed_codevora.common_lib.enums.ProjectRole;
import jakarta.validation.constraints.NotNull;

public record UpdateMemberRoleRequest(
        @NotNull ProjectRole role) {
}
