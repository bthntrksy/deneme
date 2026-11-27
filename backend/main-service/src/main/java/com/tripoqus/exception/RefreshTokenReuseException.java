package com.tripoqus.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class RefreshTokenReuseException
        extends ResponseStatusException {

    public RefreshTokenReuseException() {

        super(
                HttpStatus.UNAUTHORIZED,
                "Invalid or expired refresh token"
        );
    }
}