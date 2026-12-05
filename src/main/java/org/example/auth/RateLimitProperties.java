package org.example.auth;

import jakarta.annotation.PostConstruct;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Параметры ограничения частоты запросов к API (префикс {@code app.security.rate-limit}).
 * Каждый лимит задаётся на минуту для одного IP-адреса клиента; за обратным прокси
 * адресом клиента считается адрес из {@code X-Forwarded-For}.
 * <ul>
 *   <li>{@code authRequestsPerMinute} — вход, регистрация и продление сессии:
 *       защита от перебора паролей;</li>
 *   <li>{@code evaluationRequestsPerMinute} — имитационное моделирование: каждый запрос
 *       занимает секунды процессорного времени;</li>
 *   <li>{@code apiRequestsPerMinute} — остальные адреса API.</li>
 * </ul>
 * Некорректная конфигурация обнаруживается при старте, а не первым отклонённым запросом.
 */
@Getter
@Setter
@Component
@ConfigurationProperties(prefix = "app.security.rate-limit")
public class RateLimitProperties {

    /** Лимит включён по умолчанию: защита не должна зависеть от того, вспомнили ли о ней при запуске. */
    private boolean enabled = true;

    /** Запросов в минуту к адресам входа, регистрации и продления сессии. */
    private long authRequestsPerMinute = 30;

    /** Запросов в минуту к имитационному моделированию и многокритериальной оценке. */
    private long evaluationRequestsPerMinute = 10;

    /** Запросов в минуту к остальным адресам API. */
    private long apiRequestsPerMinute = 120;

    @PostConstruct
    void validate() {
        if (authRequestsPerMinute <= 0 || evaluationRequestsPerMinute <= 0 || apiRequestsPerMinute <= 0) {
            throw new IllegalStateException(
                    "Лимиты частоты запросов (app.security.rate-limit.*) должны быть положительными");
        }
    }
}
