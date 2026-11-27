package com.tripoqus.service;

import com.tripoqus.dto.request.RegisterRequest;
import com.tripoqus.dto.request.LoginRequest;
import com.tripoqus.dto.request.RefreshTokenRequest;
import com.tripoqus.dto.request.LogoutRequest;

import com.tripoqus.dto.response.UserResponse;
import com.tripoqus.dto.response.AuthResponse;

import java.net.InetAddress;
import java.util.UUID;

public interface AuthenticationService {

    UserResponse register(RegisterRequest request);

    AuthResponse login(
            LoginRequest request,
            String deviceInfo,
            InetAddress ipAddress
    );

    AuthResponse refresh(
            RefreshTokenRequest request,
            String deviceInfo,
            InetAddress ipAddress
    );

    void logout(
            LogoutRequest request,
            UUID actorUserId,
            UUID familyId
    );
}