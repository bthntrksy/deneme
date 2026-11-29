package com.tripoqus.service.impl;

import com.tripoqus.config.JwtProperties;
import com.tripoqus.dto.request.LoginRequest;
import com.tripoqus.dto.request.RefreshTokenRequest;
import com.tripoqus.dto.request.RegisterRequest;
import com.tripoqus.dto.response.AuthResponse;
import com.tripoqus.dto.response.UserResponse;
import com.tripoqus.entity.RefreshToken;
import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.exception.RefreshTokenReuseException;
import com.tripoqus.repository.RefreshTokenRepository;
import com.tripoqus.repository.UserRepository;
import com.tripoqus.security.RefreshTokenGenerator;
import com.tripoqus.service.AuthenticationService;
import com.tripoqus.service.JwtService;
import com.tripoqus.service.TokenBlacklistService;
import com.tripoqus.dto.request.LogoutRequest;
import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

import java.net.InetAddress;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.UUID;

@Service
public class AuthenticationServiceImpl implements AuthenticationService {

    private static final Logger log = LoggerFactory.getLogger(
            AuthenticationServiceImpl.class);

    private final TokenBlacklistService tokenBlacklistService;

    private final UserRepository userRepository;
    private final RefreshTokenRepository refreshTokenRepository;

    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;

    private final RefreshTokenGenerator refreshTokenGenerator;
    private final JwtProperties jwtProperties;

    private final String dummyPasswordHash;

    public AuthenticationServiceImpl(
            UserRepository userRepository,
            RefreshTokenRepository refreshTokenRepository,
            PasswordEncoder passwordEncoder,
            JwtService jwtService,
            RefreshTokenGenerator refreshTokenGenerator,
            JwtProperties jwtProperties,
            TokenBlacklistService tokenBlacklistService) {

        this.userRepository = userRepository;
        this.refreshTokenRepository = refreshTokenRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.refreshTokenGenerator = refreshTokenGenerator;
        this.jwtProperties = jwtProperties;
        this.tokenBlacklistService = tokenBlacklistService;

        this.dummyPasswordHash = passwordEncoder.encode(
                UUID.randomUUID().toString());
    }

    // =============================================
    // REGISTER
    // =============================================

    @Override
    @Transactional
    public UserResponse register(RegisterRequest request) {

        String email = normalizeEmail(request.email());

        if (email.length() > 255) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Email is too long");
        }

        if (userRepository.existsByEmail(email)) {
            throw emailAlreadyExists();
        }

        User user = new User();

        user.setEmail(email);
        user.setFullName(request.fullName().strip());

        user.setPasswordHash(
                passwordEncoder.encode(request.password()));

        user.setStatus(UserStatus.ACTIVE);
        user.setIsDeleted(false);

        try {
            user = userRepository.saveAndFlush(user);
        } catch (DataIntegrityViolationException ex) {
            if (isDuplicateEmailViolation(ex)) {
                throw emailAlreadyExists();
            }
            throw ex;
        }

        return toUserResponse(user);
    }

    // =============================================
    // LOGIN
    // =============================================

    @Override
    @Transactional
    public AuthResponse login(
            LoginRequest request,
            String deviceInfo,
            InetAddress ipAddress) {

        String email = normalizeEmail(request.email());

        User user = userRepository
                .findByEmailForUpdate(email)
                .orElse(null);

        boolean hasPassword = user != null
                && user.getPasswordHash() != null;

        String storedHash = hasPassword
                ? user.getPasswordHash()
                : dummyPasswordHash;

        boolean passwordMatches = passwordEncoder.matches(
                request.password(),
                storedHash);

        if (user == null
                || !hasPassword
                || !passwordMatches
                || Boolean.TRUE.equals(user.getIsDeleted())
                || user.getStatus() != UserStatus.ACTIVE) {

            throw invalidCredentials();
        }

        UUID familyId = UUID.randomUUID();

        return issueTokenPair(
                user,
                familyId,
                deviceInfo,
                ipAddress,
                null);
    }

    // =============================================
    // REFRESH TOKEN ROTATION
    // =============================================

    @Override
    @Transactional(noRollbackFor = RefreshTokenReuseException.class)
    public AuthResponse refresh(
            RefreshTokenRequest request,
            String deviceInfo,
            InetAddress ipAddress) {

        String tokenHash = refreshTokenGenerator.hash(
                request.refreshToken());

        // Find the token owner without loading the token entity
        UUID userId = refreshTokenRepository
                .findUserIdByTokenHash(tokenHash)
                .orElseThrow(this::invalidRefreshToken);

        // Serialize authentication operations for this user
        User user = userRepository
                .findByIdForUpdate(userId)
                .orElseThrow(this::invalidRefreshToken);

        // Read the latest token state after acquiring the lock
        RefreshToken currentToken = refreshTokenRepository
                .findByTokenHash(tokenHash)
                .orElseThrow(this::invalidRefreshToken);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        // Detect reuse of a previously rotated refresh token
        if (Boolean.TRUE.equals(currentToken.getIsRevoked())) {

            if (currentToken.getReplacedByToken() != null) {

                revokeTokenFamily(
                        userId,
                        currentToken.getFamilyId(),
                        now);

                log.warn("Refresh token reuse detected");

                throw new RefreshTokenReuseException();
            }

            throw invalidRefreshToken();
        }

        // Validate expiration
        if (!currentToken.getExpiresAt().isAfter(now)) {
            throw invalidRefreshToken();
        }

        // Validate user status
        if (Boolean.TRUE.equals(user.getIsDeleted())
                || user.getStatus() != UserStatus.ACTIVE) {

            throw invalidRefreshToken();
        }

        // Rotate the token within the same session family
        return issueTokenPair(
                user,
                currentToken.getFamilyId(),
                deviceInfo,
                ipAddress,
                currentToken);
    }

    // =============================================
    // LOGOUT
    // =============================================

    @Override
    @Transactional
    public void logout(
            LogoutRequest request,
            UUID actorUserId,
            UUID familyId) {

        // Lock the user to serialize authentication operations
        User user = userRepository
                .findByIdForUpdate(actorUserId)
                .orElseThrow(this::invalidRefreshToken);

        // Validate account status
        if (Boolean.TRUE.equals(user.getIsDeleted())
                || user.getStatus() != UserStatus.ACTIVE) {

            throw invalidRefreshToken();
        }

        // Hash the provided refresh token
        String tokenHash = refreshTokenGenerator.hash(
                request.refreshToken());

        // Find the refresh token
        RefreshToken refreshToken = refreshTokenRepository
                .findByTokenHash(tokenHash)
                .orElseThrow(this::invalidRefreshToken);

        // Verify token ownership and session identity
        if (!actorUserId.equals(
                refreshToken.getUser().getId())
                || !familyId.equals(
                        refreshToken.getFamilyId())) {

            throw invalidRefreshToken();
        }

        // Revoke the entire session
        revokeTokenFamily(
                actorUserId,
                familyId,
                OffsetDateTime.now(ZoneOffset.UTC));
    }

    // =============================================
    // TOKEN GENERATION
    // =============================================

    private AuthResponse issueTokenPair(
            User user,
            UUID familyId,
            String deviceInfo,
            InetAddress ipAddress,
            RefreshToken previousToken) {

        String rawRefreshToken = refreshTokenGenerator.generate();

        String tokenHash = refreshTokenGenerator.hash(rawRefreshToken);

        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

        OffsetDateTime refreshExpiresAt = now.plus(jwtProperties.refreshTtl());

        RefreshToken refreshToken = new RefreshToken();

        refreshToken.setUser(user);
        refreshToken.setFamilyId(familyId);
        refreshToken.setTokenHash(tokenHash);

        refreshToken.setDeviceInfo(
                normalizeDeviceInfo(deviceInfo));

        refreshToken.setIpAddress(ipAddress);
        refreshToken.setExpiresAt(refreshExpiresAt);
        refreshToken.setIsRevoked(false);

        refreshToken = refreshTokenRepository.saveAndFlush(refreshToken);

        // Revoke the previous token during rotation
        if (previousToken != null) {

            previousToken.setIsRevoked(true);
            previousToken.setRevokedAt(now);

            previousToken.setReplacedByToken(refreshToken);

            refreshTokenRepository.saveAndFlush(previousToken);
        }

        Jwt accessToken = jwtService.createAccessToken(
                user.getId(),
                familyId);

        long accessExpiresIn = Duration.between(
                accessToken.getIssuedAt(),
                accessToken.getExpiresAt()).toSeconds();

        return new AuthResponse(
                accessToken.getTokenValue(),
                rawRefreshToken,
                "Bearer",
                accessExpiresIn,
                jwtProperties.refreshTtl().toSeconds());
    }

    // =============================================
    // HELPERS
    // =============================================

    private void revokeTokenFamily(
            UUID userId,
            UUID familyId,
            OffsetDateTime revokedAt) {

        var tokens = refreshTokenRepository
                .findUnrevokedByUserIdAndFamilyId(
                        userId,
                        familyId);

        for (RefreshToken token : tokens) {
            token.setIsRevoked(true);
            token.setRevokedAt(revokedAt);
        }

        refreshTokenRepository.saveAllAndFlush(tokens);

        blacklistSessionAfterCommit(familyId);
    }

    private void blacklistSessionAfterCommit(UUID familyId) {

        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {

                    @Override
                    public void afterCommit() {
                        try {
                            tokenBlacklistService.revokeSession(familyId);
                        } catch (RuntimeException ex) {
                            log.error(
                                    "Unable to blacklist revoked session in Redis",
                                    ex);
                        }
                    }
                });
    }

    private ResponseStatusException invalidRefreshToken() {

        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid or expired refresh token");
    }

    private String normalizeEmail(String email) {

        return email.strip()
                .toLowerCase(Locale.ROOT);
    }

    private String normalizeDeviceInfo(String deviceInfo) {

        if (deviceInfo == null || deviceInfo.isBlank()) {
            return null;
        }

        String value = deviceInfo.strip();

        int codePointCount = value.codePointCount(0, value.length());

        if (codePointCount > 255) {
            return value.substring(
                    0,
                    value.offsetByCodePoints(0, 255));
        }

        return value;
    }

    private UserResponse toUserResponse(User user) {

        return new UserResponse(
                user.getId(),
                user.getEmail(),
                user.getFullName(),
                user.getPhoneNumber(),
                user.getAvatarUrl());
    }

    private boolean isDuplicateEmailViolation(Throwable exception) {

        Throwable cause = exception;

        while (cause != null) {

            if (cause instanceof ConstraintViolationException violation
                    && "23505".equals(violation.getSQLState())
                    && "users_email_key".equals(violation.getConstraintName())) {

                return true;
            }

            cause = cause.getCause();
        }

        return false;
    }

    private ResponseStatusException emailAlreadyExists() {

        return new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Email already exists");
    }

    private ResponseStatusException invalidCredentials() {

        return new ResponseStatusException(
                HttpStatus.UNAUTHORIZED,
                "Invalid email or password");
    }
}