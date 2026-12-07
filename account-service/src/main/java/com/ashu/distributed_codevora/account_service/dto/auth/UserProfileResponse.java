package com.ashu.distributed_codevora.account_service.dto.auth;

public record UserProfileResponse(
        Long id,
        String username,
        String name
) {
}
