package com.tripoqus.service;

import org.springframework.security.oauth2.jwt.Jwt;

import java.util.UUID;

public interface JwtService {

    Jwt createAccessToken(UUID userId, UUID familyId);

    Jwt decodeAccessToken(String accessToken);
}