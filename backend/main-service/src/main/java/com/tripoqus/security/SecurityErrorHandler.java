
package com.tripoqus.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;

import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;

@Component
@ConditionalOnWebApplication(
        type = ConditionalOnWebApplication.Type.SERVLET
)
public class SecurityErrorHandler
        implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final JsonMapper jsonMapper;

    public SecurityErrorHandler(JsonMapper jsonMapper) {

        this.jsonMapper = jsonMapper;
    }

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception)
            throws IOException {

        if (exception instanceof OAuth2AuthenticationException oauth) {

            String errorCode =
                    oauth.getError().getErrorCode();

            if ("temporarily_unavailable".equals(errorCode)) {

                writeError(
                        request,
                        response,
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Authentication service temporarily unavailable"
                );

                return;
            }

            if ("invalid_request".equals(errorCode)) {

                response.setHeader(
                        HttpHeaders.WWW_AUTHENTICATE,
                        "Bearer error=\"invalid_request\""
                );

                writeError(
                        request,
                        response,
                        HttpStatus.BAD_REQUEST,
                        "Invalid authentication request"
                );

                return;
            }

            response.setHeader(
                    HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer error=\"invalid_token\""
            );

        } else {

            response.setHeader(
                    HttpHeaders.WWW_AUTHENTICATE,
                    "Bearer"
            );
        }

        writeError(
                request,
                response,
                HttpStatus.UNAUTHORIZED,
                "Authentication is required or access token is invalid"
        );
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException exception)
            throws IOException {

        writeError(
                request,
                response,
                HttpStatus.FORBIDDEN,
                "You do not have permission to access this resource"
        );
    }

    private void writeError(
            HttpServletRequest request,
            HttpServletResponse response,
            HttpStatus status,
            String detail) throws IOException {

        response.setStatus(status.value());

        response.setContentType(
                "application/problem+json"
        );

        response.setCharacterEncoding("UTF-8");

        response.setHeader(
                HttpHeaders.CACHE_CONTROL,
                "no-store"
        );

        Map<String, Object> body = Map.of(
                "type", "about:blank",
                "title", status.getReasonPhrase(),
                "status", status.value(),
                "detail", detail,
                "instance", request.getRequestURI(),
                "timestamp", Instant.now().toString()
        );

        jsonMapper.writeValue(
                response.getOutputStream(),
                body
        );
    }
}
