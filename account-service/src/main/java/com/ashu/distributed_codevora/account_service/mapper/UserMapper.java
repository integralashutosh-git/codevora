package com.ashu.distributed_codevora.account_service.mapper;

import com.ashu.distributed_codevora.account_service.dto.auth.SignupRequest;
import com.ashu.distributed_codevora.account_service.dto.auth.UserProfileResponse;
import com.ashu.distributed_codevora.account_service.entity.User;
import com.ashu.distributed_codevora.common_lib.dto.UserDto;
import com.ashu.distributed_codevora.common_lib.security.JwtUserPrincipal;
import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

@Mapper(componentModel = "spring")
public interface UserMapper {

    User toEntity(SignupRequest signupRequest);

    @Mapping(source = "userId", target = "id")
    UserProfileResponse toUserProfileResponse(JwtUserPrincipal user);

    UserDto toUserDto(User user);

}
