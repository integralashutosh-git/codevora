package com.ashu.distributed_codevora.workspace_service.dto.member;


import com.ashu.distributed_codevora.common_lib.enums.ProjectRole;

import java.time.Instant;

public record MemberResponse(
        Long userId,
        String username,
        String name,
        ProjectRole projectRole,
        Instant invitedAt
) {
}
