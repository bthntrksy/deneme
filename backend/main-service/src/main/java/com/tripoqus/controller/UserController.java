
package com.tripoqus.controller;

import com.tripoqus.dto.request.UpdateUserRequest;
import com.tripoqus.dto.response.UserResponse;
import com.tripoqus.service.UserService;

import jakarta.validation.Valid;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users")
public class UserController {

    private final UserService userService;

    public UserController(UserService userService) {

        this.userService = userService;
    }

    // =============================================
    // GET CURRENT USER
    // =============================================

    @GetMapping("/me")
    public ResponseEntity<UserResponse> getMe(
            @AuthenticationPrincipal Jwt jwt) {

        UUID actorUserId = UUID.fromString(
                jwt.getSubject()
        );

        return ResponseEntity.ok(
                userService.getMe(actorUserId)
        );
    }

    // =============================================
    // UPDATE CURRENT USER
    // =============================================

    @PutMapping("/me")
    public ResponseEntity<UserResponse> updateMe(
            @AuthenticationPrincipal Jwt jwt,
            @Valid @RequestBody UpdateUserRequest request) {

        UUID actorUserId = UUID.fromString(
                jwt.getSubject()
        );

        return ResponseEntity.ok(
                userService.updateMe(
                        actorUserId,
                        request
                )
        );
    }
}
