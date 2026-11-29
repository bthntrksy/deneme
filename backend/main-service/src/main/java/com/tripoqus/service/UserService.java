package com.tripoqus.service;

import com.tripoqus.dto.request.UpdateUserRequest;
import com.tripoqus.dto.response.UserResponse;

import java.util.UUID;

public interface UserService {

    UserResponse getMe(UUID actorUserId);

    UserResponse updateMe(
            UUID actorUserId,
            UpdateUserRequest request
    );
}