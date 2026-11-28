package org.example.controller;

import lombok.RequiredArgsConstructor;
import org.example.auth.TokenService;
import org.example.auth.TokenService.AuthUser;
import org.example.model.User;
import org.example.repository.UserRepository;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Вход, регистрация и управление сессией.
 * Выдаёт bearer-токен, по которому фильтр {@link org.example.auth.AuthFilter}
 * восстанавливает аутентификацию с ролью.
 *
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

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final TokenService tokenService;

    @PostMapping("/login")
    public ResponseEntity<?> login(@RequestBody Map<String, String> credentials) {
        String username = credentials.get("username");
        String password = credentials.get("password");

        Optional<User> userOpt = userRepository.findByUsername(username);

        if (userOpt.isPresent() && passwordEncoder.matches(password, userOpt.get().getPassword())) {
            User user = userOpt.get();
            String token = tokenService.issue(user.getUsername(), user.getRole());
            Map<String, Object> response = new HashMap<>();
            response.put("success", true);
            response.put("token", token);
            response.put("username", user.getUsername());
            response.put("role", user.getRole());
            return ResponseEntity.ok(response);
        }

        return ResponseEntity.status(401).body(Map.of("success", false, "message", "Invalid credentials"));
    }

    /**
     * Регистрация нового пользователя с ролью ROLE_USER и немедленным
     * входом в систему (токен выдаётся в ответе, как при логине).
     */
    @PostMapping("/register")
    public ResponseEntity<?> register(@RequestBody Map<String, String> request) {
        String username = request.get("username");
        String password = request.get("password");

        if (username == null || !username.matches(USERNAME_PATTERN)) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", "Имя пользователя: 3–30 символов — буквы, цифры и подчёркивание"));
        }
        if (password == null || password.length() < MIN_PASSWORD_LENGTH) {
            return ResponseEntity.badRequest().body(Map.of(
                    "success", false,
                    "message", "Пароль: минимум " + MIN_PASSWORD_LENGTH + " символа"));
        }
        if (userRepository.existsByUsername(username)) {
            return ResponseEntity.status(409).body(Map.of(
                    "success", false,
                    "message", "Это имя пользователя уже занято"));
        }

        User user = User.builder()
                .username(username)
                .password(passwordEncoder.encode(password))
                .role("ROLE_USER")
                .build();
        userRepository.save(user);

        String token = tokenService.issue(user.getUsername(), user.getRole());
        Map<String, Object> response = new HashMap<>();
        response.put("success", true);
        response.put("token", token);
        response.put("username", user.getUsername());
        response.put("role", user.getRole());
        return ResponseEntity.ok(response);
    }

    /** Проверка действующего токена — используется фронтендом при восстановлении сессии. */
    @GetMapping("/me")
    public ResponseEntity<?> me(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        return tokenService.validate(extractToken(authHeader))
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(Map.of(
                        "success", true,
                        "username", user.username(),
                        "role", user.role())))
                .orElseGet(() -> ResponseEntity.status(401).body(Map.of("success", false)));
    }

    @PostMapping("/logout")
    public ResponseEntity<?> logout(@RequestHeader(value = "Authorization", required = false) String authHeader) {
        tokenService.revoke(extractToken(authHeader));
        return ResponseEntity.ok(Map.of("success", true));
    }

    private String extractToken(String authHeader) {
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            return authHeader.substring("Bearer ".length()).trim();
        }
        return null;
    }
}
