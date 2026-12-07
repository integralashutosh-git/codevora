package com.ashu.distributed_codevora.account_service.service;


import com.ashu.distributed_codevora.account_service.dto.auth.AuthResponse;
import com.ashu.distributed_codevora.account_service.dto.auth.LoginRequest;
import com.ashu.distributed_codevora.account_service.dto.auth.SignupRequest;


public interface AuthService {
    AuthResponse signup(SignupRequest request);

    AuthResponse login(LoginRequest request);
}
