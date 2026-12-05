package org.example.config;

import org.example.auth.JwtConfig;
import org.example.auth.RateLimitFilter;
import org.example.auth.RateLimitProperties;
import org.example.auth.RestAccessRejections;
import org.example.auth.SessionService;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.Arrays;
import java.util.List;

/**
 * Ролевая модель доступа (СППР):
 * <ul>
 *   <li><b>Гость</b> (без токена): просмотр стратегий, запуск имитационного
 *       моделирования и многокритериальной оценки — отчёты не сохраняются;</li>
 *   <li><b>ROLE_USER</b>: всё вышеперечисленное + свои отчёты;</li>
 *   <li><b>ROLE_ADMIN</b>: все отчёты, управление справочником стратегий.</li>
 * </ul>
 * Аутентификация — access-токен JWT в заголовке {@code Authorization: Bearer}
 * (проверка — штатный ресурс-сервер Spring Security, см. {@link JwtConfig}); токен действует,
 * пока активна сессия входа (см. {@link SessionService}).
 * Частота запросов к API ограничена по IP-адресу клиента (см. {@link RateLimitFilter}).
 * Отказ в доступе возвращается JSON-ответом 401 (нет действительных учётных данных)
 * или 403 (не хватает роли), превышение лимита — ответом 429.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http, JwtDecoder jwtDecoder,
                                           JwtAuthenticationConverter jwtAuthenticationConverter,
                                           RestAccessRejections accessRejections,
                                           RateLimitProperties rateLimitProperties) throws Exception {
        http
                // Лимит частоты запросов — до аутентификации: отклонённый запрос не оплачивается
                // ни проверкой токена и пароля, ни имитационным моделированием
                .addFilterBefore(new RateLimitFilter(rateLimitProperties, accessRejections),
                        BearerTokenAuthenticationFilter.class)
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // Вход, регистрация, обновление и завершение сессии (refresh-токен — в cookie)
                        .requestMatchers("/api/auth/login", "/api/auth/register",
                                "/api/auth/refresh", "/api/auth/logout").permitAll()
                        // Данные учётной записи — только владельцу действительного токена
                        .requestMatchers("/api/auth/me").authenticated()
                        // Корректные коды ответа при ошибках разбора тела (400 вместо 403 при ошибках разбора тела)
                        .requestMatchers("/error").permitAll()
                        // Документация API (Swagger UI) — удобно показывать на защите
                        .requestMatchers("/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**").permitAll()
                        // Гость: просмотр справочника и запуск оценки
                        .requestMatchers(HttpMethod.GET, "/api/strategies/**").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/evaluation/**").permitAll()
                        // Отчёты и управление стратегиями — только после входа
                        .anyRequest().authenticated()
                )
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint(accessRejections)
                        .accessDeniedHandler(accessRejections))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> jwt
                        .decoder(jwtDecoder)
                        .jwtAuthenticationConverter(jwtAuthenticationConverter)));
        return http.build();
    }

    private CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        // Vite dev-сервер: localhost и 127.0.0.1, порты 5173–5175 (vite смещает порт, если 5173 занят)
        configuration.setAllowedOrigins(Arrays.asList(
                "http://localhost:5173",
                "http://localhost:5174",
                "http://localhost:5175",
                "http://127.0.0.1:5173",
                "http://127.0.0.1:5174",
                "http://127.0.0.1:5175"));
        configuration.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
