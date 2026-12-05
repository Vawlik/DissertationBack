package org.example.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.example.model.CacheStrategyType;
import org.example.model.Strategy;
import org.example.model.User;
import org.example.repository.StrategyRepository;
import org.example.repository.UserRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Первичное наполнение справочников СППР.
 * <p>
 * Тестовые учётки (создаются при отсутствии):
 * <ul>
 *   <li><b>admin / admin</b> — ROLE_ADMIN: управление стратегиями, все отчёты;</li>
 *   <li><b>user / user</b> — ROLE_USER: свои отчёты.</li>
 * </ul>
 * Справочник архитектур: для каждого архетипа {@link CacheStrategyType} при отсутствии
 * создаётся эталонный представитель — справочник не пустеет на новой базе, а новые
 * архетипы появляются в нём при обновлении. Если администратор удалил последнюю
 * стратегию архетипа, при следующем запуске эталонный представитель будет создан заново.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {

    private final UserRepository userRepository;
    private final StrategyRepository strategyRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(String... args) {
        createUserIfAbsent("admin", "admin", "ROLE_ADMIN");
        createUserIfAbsent("user", "user", "ROLE_USER");
        for (CacheStrategyType type : CacheStrategyType.values()) {
            createReferenceStrategyIfAbsent(type);
        }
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

    private void createReferenceStrategyIfAbsent(CacheStrategyType type) {
        if (strategyRepository.existsByType(type)) {
            return;
        }
        String name = referenceName(type);
        if (strategyRepository.existsByName(name)) {
            log.warn("Архетип {} не добавлен в справочник: имя «{}» уже занято", type, name);
            return;
        }
        strategyRepository.save(Strategy.builder()
                .name(name)
                .type(type)
                .description(type.getDescription())
                .build());
        log.info("Добавлен эталонный представитель архетипа: {} ({})", name, type);
    }

    /** Эталонное имя представителя архетипа в справочнике. */
    private static String referenceName(CacheStrategyType type) {
        return switch (type) {
            case IN_MEMORY -> "In-Memory Cache";
            case REDIS_STANDALONE -> "Redis Standalone";
            case REDIS_CLUSTER -> "Redis Cluster";
            case MEMCACHED -> "Memcached";
            case CDN_EDGE -> "CDN Edge";
            case TIERED_LOCAL_REDIS -> "Local Cache + Redis";
        };
    }
}
