package org.example.auth;

import com.nimbusds.jose.jwk.JWK;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

import java.util.Collection;
import java.util.List;

/**
 * Криптографическая часть JWT-аутентификации: выпуск и проверка access-токенов
 * с одним симметричным ключом HMAC-SHA256 (внутренний сервис — один издатель и один
 * приёмник, асимметричные ключи не требуются).
 * <p>
 * Проверка токена ({@link JwtDecoder}) выполняется при каждом запросе и включает
 * подпись, срок действия (с допуском часов 60 с), издателя и собственные правила:
 * тип токена и действительность сессии (claim {@code sid}) — выход из системы и
 * обнаружение кражи refresh-токена отзывают access-токены немедленно, не дожидаясь
 * истечения их срока.
 */
@Configuration
public class JwtConfig {

    @Bean
    public JwtEncoder jwtEncoder(JwtProperties properties) {
        JWK jwk = new OctetSequenceKey.Builder(properties.hmacKey()).build();
        JWKSource<SecurityContext> jwkSource = new ImmutableJWKSet<>(new JWKSet(jwk));
        return new NimbusJwtEncoder(jwkSource);
    }

    @Bean
    public JwtDecoder jwtDecoder(JwtProperties properties, SessionService sessions) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(properties.hmacKey()).build();
        OAuth2TokenValidator<Jwt> sessionValidator = jwt -> {
            boolean accessToken = JwtTokenService.TOKEN_TYPE_ACCESS.equals(
                    jwt.getClaimAsString(JwtTokenService.CLAIM_TYPE));
            String sessionId = jwt.getClaimAsString(JwtTokenService.CLAIM_SESSION);
            if (!accessToken || sessionId == null) {
                return rejection("Токен не является access-токеном системы");
            }
            if (!sessions.isActive(sessionId)) {
                return rejection("Сессия отозвана или истекла");
            }
            return OAuth2TokenValidatorResult.success();
        };
        OAuth2TokenValidator<Jwt> validators = new DelegatingOAuth2TokenValidator<>(
                new JwtTimestampValidator(),
                new JwtIssuerValidator(properties.getIssuer()),
                sessionValidator);
        decoder.setJwtValidator(validators);
        return decoder;
    }

    /** Роль берётся из claim {@code role} как полномочие {@code ROLE_*}; principal — subject (имя пользователя). */
    @Bean
    public JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        Converter<Jwt, Collection<GrantedAuthority>> authorities = jwt -> {
            String role = jwt.getClaimAsString(JwtTokenService.CLAIM_ROLE);
            return role == null || role.isBlank() ? List.of() : List.of(new SimpleGrantedAuthority(role));
        };
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    private static OAuth2TokenValidatorResult rejection(String description) {
        return OAuth2TokenValidatorResult.failure(
                new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, description, null));
    }
}
