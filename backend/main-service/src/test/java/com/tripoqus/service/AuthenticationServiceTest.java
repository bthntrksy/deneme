
package com.tripoqus.service;

import com.tripoqus.config.JwtProperties;

import com.tripoqus.dto.request.LoginRequest;
import com.tripoqus.dto.request.RegisterRequest;

import com.tripoqus.entity.User;
import com.tripoqus.entity.enums.UserStatus;

import com.tripoqus.repository.RefreshTokenRepository;
import com.tripoqus.repository.UserRepository;

import com.tripoqus.security.RefreshTokenGenerator;
import com.tripoqus.service.impl.AuthenticationServiceImpl;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthenticationServiceTest {

        private static final String EMAIL = "test@example.com";

        private static final String PASSWORD = "correct-horse-battery-staple";

        @Mock
        private UserRepository userRepository;

        @Mock
        private RefreshTokenRepository refreshTokenRepository;

        @Mock
        private JwtService jwtService;

        @Mock
        private TokenBlacklistService tokenBlacklistService;

        private PasswordEncoder passwordEncoder;

        private AuthenticationService authenticationService;

        @BeforeEach
        void setUp() {

                passwordEncoder = new BCryptPasswordEncoder(4);

                JwtProperties properties = new JwtProperties(
                                Base64.getEncoder()
                                                .encodeToString(new byte[32]),
                                "tripoqus",
                                "tripoqus-api",
                                Duration.ofMinutes(15),
                                Duration.ofDays(7));

                authenticationService = new AuthenticationServiceImpl(
                                userRepository,
                                refreshTokenRepository,
                                passwordEncoder,
                                jwtService,
                                new RefreshTokenGenerator(),
                                properties,
                                tokenBlacklistService);
        }

        @Test
        void shouldRegisterUserWithHashedPassword() {

                RegisterRequest request = new RegisterRequest(
                                " Test User ",
                                "TEST@EXAMPLE.COM",
                                PASSWORD);

                when(userRepository.existsByEmail(EMAIL))
                                .thenReturn(false);

                when(userRepository.saveAndFlush(any(User.class)))
                                .thenAnswer(invocation -> {

                                        User user = invocation.getArgument(0);

                                        user.setId(UUID.randomUUID());

                                        assertEquals(EMAIL, user.getEmail());
                                        assertEquals("Test User", user.getFullName());

                                        assertNotEquals(
                                                        PASSWORD,
                                                        user.getPasswordHash());

                                        assertTrue(passwordEncoder.matches(
                                                        PASSWORD,
                                                        user.getPasswordHash()));

                                        assertEquals(
                                                        UserStatus.ACTIVE,
                                                        user.getStatus());

                                        return user;
                                });

                var response = authenticationService.register(request);

                assertNotNull(response.id());
                assertEquals(EMAIL, response.email());
                assertEquals("Test User", response.fullName());

                verify(userRepository).saveAndFlush(any(User.class));

                verifyNoInteractions(
                                refreshTokenRepository,
                                jwtService);
        }

        @Test
        void shouldRejectDuplicateEmail() {

                when(userRepository.existsByEmail(EMAIL))
                                .thenReturn(true);

                RegisterRequest request = new RegisterRequest(
                                "Test User",
                                EMAIL,
                                PASSWORD);

                ResponseStatusException exception = assertThrows(
                                ResponseStatusException.class,
                                () -> authenticationService.register(request));

                assertEquals(
                                HttpStatus.CONFLICT,
                                exception.getStatusCode());

                verify(userRepository, never())
                                .saveAndFlush(any(User.class));
        }

        @Test
        void shouldRejectUnknownEmail() {

                when(userRepository.findByEmailForUpdate(EMAIL))
                                .thenReturn(Optional.empty());

                assertInvalidLogin(PASSWORD);

                verifyNoInteractions(
                                refreshTokenRepository,
                                jwtService);
        }

        @Test
        void shouldRejectIncorrectPassword() {

                User user = createUser(UserStatus.ACTIVE);

                when(userRepository.findByEmailForUpdate(EMAIL))
                                .thenReturn(Optional.of(user));

                assertInvalidLogin("incorrect-password");

                verifyNoInteractions(
                                refreshTokenRepository,
                                jwtService);
        }

        @Test
        void shouldRejectSuspendedUser() {

                User user = createUser(UserStatus.SUSPENDED);

                when(userRepository.findByEmailForUpdate(EMAIL))
                                .thenReturn(Optional.of(user));

                assertInvalidLogin(PASSWORD);

                verifyNoInteractions(
                                refreshTokenRepository,
                                jwtService);
        }

        @Test
        void shouldRejectDeletedUser() {

                User user = createUser(UserStatus.ACTIVE);
                user.setIsDeleted(true);

                when(userRepository.findByEmailForUpdate(EMAIL))
                                .thenReturn(Optional.of(user));

                assertInvalidLogin(PASSWORD);

                verifyNoInteractions(
                                refreshTokenRepository,
                                jwtService);
        }

        private void assertInvalidLogin(String password) {

                ResponseStatusException exception = assertThrows(
                                ResponseStatusException.class,
                                () -> authenticationService.login(
                                                new LoginRequest(EMAIL, password),
                                                null,
                                                null));

                assertEquals(
                                HttpStatus.UNAUTHORIZED,
                                exception.getStatusCode());

                assertEquals(
                                "Invalid email or password",
                                exception.getReason());
        }

        private User createUser(UserStatus status) {

                User user = new User();

                user.setId(UUID.randomUUID());
                user.setEmail(EMAIL);
                user.setFullName("Test User");
                user.setStatus(status);
                user.setIsDeleted(false);

                user.setPasswordHash(
                                passwordEncoder.encode(PASSWORD));

                return user;
        }
}
