package org.example.controller;

import lombok.RequiredArgsConstructor;
import org.example.auth.InvalidRefreshTokenException;
import org.example.auth.JwtProperties;
import org.example.auth.JwtTokenService;
import org.example.auth.SessionService;
import org.example.auth.SessionService.IssuedTokens;
import org.example.model.User;
import org.example.repository.UserRepository;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Вход, регистрация и жизненный цикл сессии (RFC 6750 bearer-токены).
 * Вход и регистрация выдают пару токенов: короткоживущий access-токен (JWT) в теле
 * ответа и долгоживущий refresh-токен в httpOnly-cookie, недоступном скриптам страницы.
 * Пока сессия действительна, клиент возобновляет её вызовом {@code POST /refresh}
 * (ротация refresh-токена) и добавляет access-токен в заголовок {@code Authorization:
 * Bearer} — по нему фильтр ресурс-сервера восстанавливает аутентификацию с ролью.
 * Выход отзывает сессию целиком: refresh-токены семейства и все его access-токены.
 * Регистрация создаёт учётные записи только с ролью ROLE_USER; аккаунты
 * администраторов создаются вручную (сеялкой {@link org.example.config.DataInitializer}).
 */
@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    /** Имя пользователя: 3–30 символов — буквы, цифры, подчёркивание. */
    private static final String USERNAME_PATTERN = "^[A-Za-zА-Яа-яЁё0-9_]{3,30}$";

    /** Минимальная длина пароля. */
    private static final int MIN_PASSWORD_LENGTH = 4;

    /** Область действия cookie refresh-токена: обновление и завершение сессии. */
    private static final String REFRESH_COOKIE_PATH = "/api/auth";

    /**
     * Хеш, по которому сверяется пароль при несуществующем имени пользователя:
     * сверка выполняется всегда, и время ответа не выдаёт наличие учётной записи.
     */
    private static final String UNMATCHABLE_PASSWORD_HASH =
            new BCryptPasswordEncoder().encode(UUID.randomUUID().toString());

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final SessionService sessionService;
    private final JwtProperties jwtProperties;

    /** Тело запроса входа и регистрации. */
    public record Credentials(String username, String password) {
    }

    /** Данные авторизованной учётной записи. */
    public record Account(boolean success, String username, String role) {
    }

    /** Сообщение о результате операции ({@code success = false} у ошибок). */
    public record MessageResponse(boolean success, String message) {
    }

    /** Выданный access-токен; refresh-токен передаётся только в cookie. */
    public record AuthResponse(boolean success, String token, String tokenType, long expiresIn,
                               String username, String role) {
        static AuthResponse from(IssuedTokens issued) {
            return new AuthResponse(true, issued.accessToken(), "Bearer", issued.expiresInSeconds(),
                    issued.username(), issued.role());
        }
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Credentials credentials) {
        if (isBlank(credentials.username()) || isBlank(credentials.password())) {
            return badRequest("Имя пользователя и пароль обязательны");
        }
        Optional<User> user = userRepository.findByUsername(credentials.username());
        boolean passwordMatches = passwordEncoder.matches(credentials.password(),
                user.map(User::getPassword).orElse(UNMATCHABLE_PASSWORD_HASH));
        if (user.isEmpty() || !passwordMatches) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new MessageResponse(false, "Invalid credentials"));
        }
        return withRefreshCookie(sessionService.open(user.get()));
    }

    /**
     * Регистрация нового пользователя с ролью ROLE_USER и немедленным
     * входом в систему (пара токенов выдаётся в ответе, как при логине).
     */
    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Credentials request) {
        String username = request.username();
        String password = request.password();

        if (username == null || !username.matches(USERNAME_PATTERN)) {
            return ResponseEntity.badRequest().body(new MessageResponse(false,
                    "Имя пользователя: 3–30 символов — буквы, цифры и подчёркивание"));
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            return ResponseEntity.badRequest().body(new MessageResponse(false,
                    "Пароль: минимум " + MIN_PASSWORD_LENGTH + " символа"));
        }
        if (userRepository.existsByUsername(username)) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new MessageResponse(false,
                    "Это имя пользователя уже занято"));
        }

        User user = User.builder()
                .username(username)
                .password(passwordEncoder.encode(password))
                .role("ROLE_USER")
                .build();
        userRepository.save(user);

        return withRefreshCookie(sessionService.open(user));
    }

    /** Обновление сессии: новый access-токен и ротация refresh-токена (cookie). */
    @PostMapping("/refresh")
    public ResponseEntity<?> refresh(
            @CookieValue(value = JwtProperties.REFRESH_COOKIE, required = false) String refreshToken) {
        if (isBlank(refreshToken)) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new MessageResponse(false, "Отсутствует refresh-токен"));
        }
        try {
            return withRefreshCookie(sessionService.refresh(refreshToken));
        } catch (InvalidRefreshTokenException e) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(new MessageResponse(false, e.getMessage()));
        }
    }

    /** Данные учётной записи владельца действующего токена — восстановление сессии на клиенте. */
    @GetMapping("/me")
    public Account me(@AuthenticationPrincipal Jwt jwt) {
        return new Account(true, jwt.getSubject(), jwt.getClaimAsString(JwtTokenService.CLAIM_ROLE));
    }

    /** Выход из системы: отзыв сессии (все refresh-токены семейства и его access-токены) и очистка cookie. */
    @PostMapping("/logout")
    public ResponseEntity<MessageResponse> logout(
            @AuthenticationPrincipal Jwt jwt,
            @CookieValue(value = JwtProperties.REFRESH_COOKIE, required = false) String refreshToken) {
        sessionService.revoke(jwt != null ? jwt.getClaimAsString(JwtTokenService.CLAIM_SESSION) : null,
                refreshToken);
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie("", Duration.ZERO).toString())
                .body(new MessageResponse(true, "Выполнен выход из системы"));
    }

    private ResponseEntity<AuthResponse> withRefreshCookie(IssuedTokens issued) {
        Duration maxAge = Duration.between(Instant.now(), issued.refreshExpiresAt());
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, refreshCookie(issued.refreshToken(), maxAge).toString())
                .body(AuthResponse.from(issued));
    }

    /**
     * Refresh-токен передаётся только в httpOnly-cookie со строго ограниченной областью:
     * значение недоступно скриптам страницы и уходит лишь на адреса обновления и завершения сессии.
     */
    private ResponseCookie refreshCookie(String token, Duration maxAge) {
        return ResponseCookie.from(JwtProperties.REFRESH_COOKIE, token)
                .path(REFRESH_COOKIE_PATH)
                .httpOnly(true)
                .secure(jwtProperties.isCookieSecure())
                .sameSite("Strict")
                .maxAge(maxAge)
                .build();
    }

    private static ResponseEntity<MessageResponse> badRequest(String message) {
        return ResponseEntity.badRequest().body(new MessageResponse(false, message));
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
