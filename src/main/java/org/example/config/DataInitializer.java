package org.example.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.model.User;
import org.example.repository.UserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Первичное наполнение справочника учётных записей.
 *
 * Тестовые учётки (создаются при отсутствии):
 * <ul>
 *   <li><b>admin / admin</b> — ROLE_ADMIN: управление стратегиями, все отчёты;</li>
 *   <li><b>user / user</b> — ROLE_USER: свои отчёты.</li>
 * </ul>
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(String... args) {
        createUserIfAbsent("admin", "admin", "ROLE_ADMIN");
        createUserIfAbsent("user", "user", "ROLE_USER");
    }

    private void createUserIfAbsent(String username, String password, String role) {
        if (userRepository.findByUsername(username).isPresent()) {
            return;
        }
        userRepository.save(User.builder()
                .username(username)
                .password(passwordEncoder.encode(password))
                .role(role)
                .build());
        log.info("Создана тестовая учётная запись: {} ({})", username, role);
    }
}
