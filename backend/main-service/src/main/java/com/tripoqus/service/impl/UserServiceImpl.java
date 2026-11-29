
package com.tripoqus.service.impl;

import com.tripoqus.dto.request.UpdateUserRequest;
import com.tripoqus.dto.response.UserResponse;

import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;

import com.tripoqus.repository.UserRepository;
import com.tripoqus.service.UserService;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.UUID;

@Service
public class UserServiceImpl implements UserService {

    private final UserRepository userRepository;

    public UserServiceImpl(
            UserRepository userRepository) {

        this.userRepository = userRepository;
    }

    // =============================================
    // GET CURRENT USER
    // =============================================

    @Override
    @Transactional(readOnly = true)
    public UserResponse getMe(UUID actorUserId) {

        User user = userRepository
                .findActiveById(
                        actorUserId,
                        UserStatus.ACTIVE
                )
                .orElseThrow(this::invalidAccount);

        return toResponse(user);
    }

    // =============================================
    // UPDATE CURRENT USER
    // =============================================

    @Override
    @Transactional
    public UserResponse updateMe(
            UUID actorUserId,
            UpdateUserRequest request) {

        User user = userRepository
                .findByIdForUpdate(actorUserId)
                .orElseThrow(this::invalidAccount);

        if (Boolean.TRUE.equals(user.getIsDeleted())
                || user.getStatus() != UserStatus.ACTIVE) {

            throw invalidAccount();
        }

        String avatarUrl =
                normalizeOptionalValue(request.avatarUrl());

        validateAvatarUrl(avatarUrl);

        user.setFullName(
                request.fullName().strip()
        );

        user.setPhoneNumber(
                normalizeOptionalValue(
                        request.phoneNumber()
                )
        );

        user.setAvatarUrl(avatarUrl);

        userRepository.saveAndFlush(user);

        return toResponse(user);
    }

    // =============================================
    // HELPERS
    // =============================================

    private String normalizeOptionalValue(String value) {

        if (value == null || value.isBlank()) {
            return null;
        }

        return value.strip();
    }

    private void validateAvatarUrl(String avatarUrl) {

        if (avatarUrl == null) {
            return;
        }

        try {

            URI uri = URI.create(avatarUrl);

            if ("https".equalsIgnoreCase(uri.getScheme())
                    && uri.getHost() != null
                    && uri.getUserInfo() == null) {

                return;
            }

        } catch (IllegalArgumentException ignored) {
            // Invalid URI
        }

        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Avatar URL must be a valid HTTPS URL"
        );
    }

    private UserResponse toResponse(User user) {

        return new UserResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getPhoneNumber(),
                user.getAvatarUrl()
        );
    }

    private ResponseStatusException invalidAccount() {

        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "User account is not active or available"
        );
    }
}
