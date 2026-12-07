package com.ashu.distributed_codevora.account_service.dto.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record SignupRequest(
        @Email @NotBlank String username,
        @NotBlank @Size(max = 30) String name,
        @NotBlank @Size(min = 4) String password
) {
}
