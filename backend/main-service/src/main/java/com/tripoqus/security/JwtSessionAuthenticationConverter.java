
package com.tripoqus.security;

import com.tripoqus.entity.enums.UserStatus;
import com.tripoqus.repository.RefreshTokenRepository;
import com.tripoqus.service.TokenBlacklistService;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.core.convert.converter.Converter;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.TransactionException;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

@Component
public class JwtSessionAuthenticationConverter
        implements Converter<Jwt, AbstractAuthenticationToken> {

    private static final Logger log =
            LoggerFactory.getLogger(
                    JwtSessionAuthenticationConverter.class
            );

    private final TokenBlacklistService tokenBlacklistService;
    private final RefreshTokenRepository refreshTokenRepository;

    public JwtSessionAuthenticationConverter(
            TokenBlacklistService tokenBlacklistService,
            RefreshTokenRepository refreshTokenRepository) {

        this.tokenBlacklistService = tokenBlacklistService;
        this.refreshTokenRepository = refreshTokenRepository;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {

        UUID userId = UUID.fromString(jwt.getSubject());

        UUID tokenId = UUID.fromString(jwt.getId());

        UUID familyId = UUID.fromString(
                jwt.getClaimAsString("sid")
        );

        try {

            if (tokenBlacklistService.isRevoked(
                    tokenId, familyId)) {

                throw invalidToken();
            }

            boolean activeSession =
                    refreshTokenRepository.existsActiveSession(
                            userId,
                            familyId,
                            OffsetDateTime.now(ZoneOffset.UTC),
                            UserStatus.ACTIVE
                    );

            if (!activeSession) {
                throw invalidToken();
            }

        } catch (DataAccessException | TransactionException ex) {

            log.error(
                    "Authentication dependency unavailable",
                    ex
            );

            throw new OAuth2AuthenticationException(
                    new OAuth2Error(
                            "temporarily_unavailable",
                            "Authentication service unavailable",
                            null
                    )
            );
        }

        return new JwtAuthenticationToken(
                jwt,
                List.of(),
                jwt.getSubject()
        );
    }

    private OAuth2AuthenticationException invalidToken() {

        return new OAuth2AuthenticationException(
                new OAuth2Error(
                        "invalid_token",
                        "Invalid or revoked access token",
                        null
                )
        );
    }
}
