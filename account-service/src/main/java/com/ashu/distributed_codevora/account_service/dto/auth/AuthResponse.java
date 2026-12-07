package com.ashu.distributed_codevora.account_service.dto.auth;

public record AuthResponse(
        String token,
        UserProfileResponse user
) {

}
