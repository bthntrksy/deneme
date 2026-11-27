
package com.tripoqus.controller;

import com.tripoqus.dto.request.RegisterRequest;
import com.tripoqus.dto.request.LoginRequest;
import com.tripoqus.dto.request.RefreshTokenRequest;
import com.tripoqus.dto.request.LogoutRequest;

import com.tripoqus.dto.response.AuthResponse;
import com.tripoqus.dto.response.UserResponse;

import com.tripoqus.service.AuthenticationService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

import org.springframework.web.bind.annotation.*;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthenticationController {

    private final AuthenticationService authenticationService;

    public AuthenticationController(
            AuthenticationService authenticationService) {

        this.authenticationService = authenticationService;
    }

    // =============================================
    // REGISTER
    // =============================================

    @PostMapping("/register")
    public ResponseEntity<UserResponse> register(
            @Valid @RequestBody RegisterRequest request) {

        UserResponse response =
                authenticationService.register(request);

        return ResponseEntity
                .status(HttpStatus.CREATED)
                .body(response);
    }

    // =============================================
    // LOGIN
    // =============================================

    @PostMapping("/login")
    public ResponseEntity<AuthResponse> login(
            @Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest) {

        AuthResponse response =
                authenticationService.login(
                        request,
                        getDeviceInfo(httpRequest),
                        getIpAddress(httpRequest)
                );

        return tokenResponse(response);
    }

    // =============================================
    // REFRESH
    // =============================================

    @PostMapping("/refresh")
    public ResponseEntity<AuthResponse> refresh(
            @Valid @RequestBody RefreshTokenRequest request,
            HttpServletRequest httpRequest) {

        AuthResponse response =
                authenticationService.refresh(
                        request,
                        getDeviceInfo(httpRequest),
                        getIpAddress(httpRequest)
                );

        return tokenResponse(response);
    }

    // =============================================
    // LOGOUT
    // =============================================

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @Valid @RequestBody LogoutRequest request,
            @AuthenticationPrincipal Jwt jwt) {

        UUID actorUserId = UUID.fromString(
                jwt.getSubject()
        );

        UUID familyId = UUID.fromString(
                jwt.getClaimAsString("sid")
        );

        authenticationService.logout(
                request,
                actorUserId,
                familyId
        );

        return ResponseEntity.noContent().build();
    }

    // =============================================
    // HELPERS
    // =============================================

    private ResponseEntity<AuthResponse> tokenResponse(
            AuthResponse response) {

        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.PRAGMA, "no-cache")
                .body(response);
    }

    private String getDeviceInfo(
            HttpServletRequest request) {

        return request.getHeader(
                HttpHeaders.USER_AGENT
        );
    }

    private InetAddress getIpAddress(
            HttpServletRequest request) {

        String remoteAddress = request.getRemoteAddr();

        if (remoteAddress == null
                || remoteAddress.isBlank()) {
            return null;
        }

        try {
            return InetAddress.getByName(remoteAddress);

        } catch (UnknownHostException ex) {
            return null;
        }
    }
}
