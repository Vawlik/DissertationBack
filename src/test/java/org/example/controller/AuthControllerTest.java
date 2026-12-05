package org.example.controller;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import jakarta.servlet.http.Cookie;
import org.example.auth.JwtProperties;
import org.example.auth.JwtTokenService;
import org.example.model.RefreshToken;
import org.example.model.User;
import org.example.repository.RefreshTokenRepository;
import org.example.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.security.rate-limit.enabled=false")
@AutoConfigureMockMvc
@Transactional
class AuthControllerTest {

    /** Тип JSON-ответа: объект с полями-значениями. */
    private static final TypeReference<Map<String, Object>> JSON_OBJECT = new TypeReference<>() {
    };

    private static final String REFRESH_COOKIE = JwtProperties.REFRESH_COOKIE;

    /** Ключ постороннего издателя: подписанные им токены приёмник обязан отклонять. */
    private static final SecretKey FOREIGN_KEY = new SecretKeySpec(
            "foreign-secret-key-at-least-32-bytes-long".getBytes(StandardCharsets.UTF_8), "HmacSHA256");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtTokenService jwtTokenService;

    @Autowired
    private JwtEncoder jwtEncoder;

    @Autowired
    private JwtProperties jwtProperties;

    @BeforeEach
    void setUp() {
        // Создаем тестового пользователя
        User testUser = User.builder()
                .username("testuser")
                .password(passwordEncoder.encode("testpass"))
                .role("ROLE_USER")
                .build();
        userRepository.save(testUser);
    }

    @Test
    void testLogin_Success() throws Exception {
        Map<String, String> credentials = new HashMap<>();
        credentials.put("username", "testuser");
        credentials.put("password", "testpass");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(credentials)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.username").value("testuser"))
                .andExpect(jsonPath("$.role").value("ROLE_USER"));
    }

    @Test
    void testLogin_WrongPassword() throws Exception {
        Map<String, String> credentials = new HashMap<>();
        credentials.put("username", "testuser");
        credentials.put("password", "wrongpass");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(credentials)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false));
    }

    @Test
    void testLogin_NonExistentUser() throws Exception {
        Map<String, String> credentials = new HashMap<>();
        credentials.put("username", "nonexistent");
        credentials.put("password", "anypassword");

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(credentials)))
                .andExpect(status().isUnauthorized());
    }

    // ---- Регистрация ----

    @Test
    void registrationCreatesUserAndIssuesToken() throws Exception {
        Map<String, String> request = new HashMap<>();
        request.put("username", "freshuser");
        request.put("password", "pass123");

        MvcResult result = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.username").value("freshuser"))
                .andExpect(jsonPath("$.role").value("ROLE_USER"))
                .andExpect(jsonPath("$.token").isNotEmpty())
                .andReturn();

        Map<String, Object> body = objectMapper.readValue(result.getResponse().getContentAsString(), JSON_OBJECT);
        String token = (String) body.get("token");

        // Новый пользователь сразу может работать: токен проходит проверку /me
        mockMvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("freshuser"));

        // И может войти повторно обычным логином
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk());
    }

    @Test
    void registrationWithTakenUsernameIsRejected() throws Exception {
        Map<String, String> request = new HashMap<>();
        request.put("username", "admin");
        request.put("password", "pass123");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("Это имя пользователя уже занято"));
    }

    @Test
    void registrationWithShortPasswordIsRejected() throws Exception {
        Map<String, String> request = new HashMap<>();
        request.put("username", "validname");
        request.put("password", "12");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void registrationWithInvalidUsernameIsRejected() throws Exception {
        Map<String, String> request = new HashMap<>();
        request.put("username", "ab"); // меньше 3 символов
        request.put("password", "pass123");

        mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest());
    }

    // ---- JWT: устройство access-токена ----

    @Test
    void accessTokenIsSignedJwtWithSessionClaims() throws Exception {
        String token = accessToken(login("testuser", "testpass"));

        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]),
                StandardCharsets.UTF_8);
        Map<String, Object> claims = objectMapper.readValue(payload, JSON_OBJECT);
        assertEquals("testuser", claims.get("sub"));
        assertEquals("ROLE_USER", claims.get("role"));
        assertEquals(JwtTokenService.TOKEN_TYPE_ACCESS, claims.get("type"));
        assertEquals(jwtProperties.getIssuer(), claims.get("iss"));
        assertNotNull(claims.get("sid"), "идентификатор сессии обязателен для контроля отзыва");
        assertNotNull(claims.get("jti"));
        long lifetime = ((Number) claims.get("exp")).longValue() - ((Number) claims.get("iat")).longValue();
        assertEquals(Duration.ofMinutes(jwtProperties.getAccessTokenMinutes()).toSeconds(), lifetime);
        assertFalse(claims.containsKey("password"), "учётные данные не переносятся в токен");
    }

    @Test
    void loginSetsRefreshTokenOnlyInHttpOnlyCookie() throws Exception {
        MvcResult result = login("testuser", "testpass");

        Cookie cookie = refreshCookie(result);
        assertTrue(cookie.isHttpOnly(), "скрипты страницы не должны читать refresh-токен");
        assertEquals("/api/auth", cookie.getPath(), "cookie уходит только на адреса сессии");
        assertTrue(result.getResponse().getHeader(HttpHeaders.SET_COOKIE).contains("SameSite=Strict"));
        assertFalse(result.getResponse().getContentAsString().contains(cookie.getValue()),
                "значение refresh-токена не должно попадать в тело ответа");
    }

    // ---- Обновление сессии ----

    @Test
    void refreshRotatesTokenAndIssuesWorkingAccessToken() throws Exception {
        Cookie first = refreshCookie(login("testuser", "testpass"));

        MvcResult refreshed = refresh(first)
                .andExpect(jsonPath("$.tokenType").value("Bearer"))
                .andExpect(jsonPath("$.expiresIn").value(900))
                .andReturn();

        mockMvc.perform(get("/api/auth/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken(refreshed)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("testuser"));

        Cookie rotated = refreshCookie(refreshed);
        assertNotEquals(first.getValue(), rotated.getValue(), "каждое обновление выдаёт новый refresh-токен");
        assertEquals("/api/auth", rotated.getPath());
    }

    @Test
    void parallelRefreshWithinGraceKeepsSessionAlive() throws Exception {
        // Тот же cookie предъявляется дважды подряд — как две вкладки, обновившиеся одновременно
        Cookie first = refreshCookie(login("testuser", "testpass"));

        String firstToken = accessToken(refresh(first).andReturn());
        String secondToken = accessToken(refresh(first).andReturn());

        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + firstToken))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + secondToken))
                .andExpect(status().isOk());
    }

    @Test
    void reusedRefreshTokenOutsideGraceIsTreatedAsTheft() throws Exception {
        Cookie first = refreshCookie(login("testuser", "testpass"));
        MvcResult refreshed = refresh(first).andReturn();
        String issuedToken = accessToken(refreshed);
        Cookie successor = refreshCookie(refreshed);

        // Льготное окно истекло: ротация выполнена задолго до повторного предъявления
        refreshTokenRepository.findByTokenHash(RefreshToken.hashOf(first.getValue())).ifPresent(row -> {
            row.setRevokedAt(Instant.now().minusSeconds(jwtProperties.getRefreshGraceSeconds() + 60));
            refreshTokenRepository.saveAndFlush(row);
        });

        mockMvc.perform(post("/api/auth/refresh").cookie(first)).andExpect(status().isUnauthorized());

        // Сессия отозвана целиком: и ранее выданный access-токен, и токен-преемник недействительны
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + issuedToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/refresh").cookie(successor)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRevokesSessionImmediately() throws Exception {
        MvcResult result = login("testuser", "testpass");
        String token = accessToken(result);
        Cookie cookie = refreshCookie(result);

        mockMvc.perform(post("/api/auth/logout")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.SET_COOKIE, containsString("Max-Age=0")));

        // Access-токен ещё не истёк, но сессия отозвана — токен недействителен сразу
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/refresh").cookie(cookie)).andExpect(status().isUnauthorized());
    }

    @Test
    void expiredSessionCannotBeRefreshed() throws Exception {
        String expiredToken = "expired-refresh-token";
        User user = userRepository.findByUsername("testuser").orElseThrow();
        refreshTokenRepository.save(RefreshToken.issue(user, RefreshToken.hashOf(expiredToken),
                "expired-session", Instant.now().minusSeconds(60)));

        mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(REFRESH_COOKIE, expiredToken)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.message").value("Сессия истекла"));

        String accessToken = jwtTokenService.issue(user.getUsername(), user.getRole(), "expired-session").value();
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void unknownOrMissingRefreshTokenIsRejected() throws Exception {
        mockMvc.perform(post("/api/auth/refresh")).andExpect(status().isUnauthorized());
        mockMvc.perform(post("/api/auth/refresh").cookie(new Cookie(REFRESH_COOKIE, "unknown-token")))
                .andExpect(status().isUnauthorized());
    }

    // ---- Проверка access-токена приёмником ----

    @Test
    void tamperedAccessTokenIsRejected() throws Exception {
        String[] parts = accessToken(login("testuser", "testpass")).split("\\.");
        // Подмена claims при прежней подписи: изменён первый символ полезной нагрузки
        char first = parts[1].charAt(0);
        String tampered = parts[0] + "." + (first == 'A' ? 'B' : 'A') + parts[1].substring(1) + "." + parts[2];

        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + tampered))
                .andExpect(status().isUnauthorized())
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, containsString("invalid_token")));
    }

    @Test
    void foreignTokensAreRejected() throws Exception {
        // Контроль: собственно подписанный токен отклоняется, пока сессии нет, и принимается,
        // когда сессия действует, — значит, остальные отказы вызваны проверками токена
        String sessionId = UUID.randomUUID().toString();
        String ownToken = mint(jwtEncoder, JwtTokenService.TOKEN_TYPE_ACCESS, sessionId);
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + ownToken))
                .andExpect(status().isUnauthorized());
        userRepository.findByUsername("testuser").ifPresent(user -> refreshTokenRepository.save(
                RefreshToken.issue(user, RefreshToken.hashOf("any-refresh-token"), sessionId,
                        Instant.now().plusSeconds(600))));
        mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + ownToken))
                .andExpect(status().isOk());

        String[] foreign = {
                mint(jwtEncoder, "refresh", sessionId),                 // иной тип токена при действующей сессии
                mint(foreignEncoder(), JwtTokenService.TOKEN_TYPE_ACCESS, sessionId)  // подписан посторонним ключом
        };
        for (String token : foreign) {
            mockMvc.perform(get("/api/auth/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isUnauthorized());
        }
    }

    @Test
    void accountEndpointRequiresToken() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(header().string(HttpHeaders.WWW_AUTHENTICATE, "Bearer"));
    }

    // ---- Вспомогательные методы ----

    private MvcResult login(String username, String password) throws Exception {
        return mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
    }

    private ResultActions refresh(Cookie cookie) throws Exception {
        return mockMvc.perform(post("/api/auth/refresh").cookie(cookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.username").value("testuser"))
                .andExpect(jsonPath("$.role").value("ROLE_USER"));
    }

    private String accessToken(MvcResult result) throws Exception {
        return (String) objectMapper.readValue(result.getResponse().getContentAsString(), JSON_OBJECT).get("token");
    }

    private static Cookie refreshCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(REFRESH_COOKIE);
        assertNotNull(cookie, "ответ должен содержать cookie с refresh-токеном");
        return cookie;
    }

    /** Токен, подписанный ключом заданного издателя, с указанными типом и идентификатором сессии. */
    private String mint(JwtEncoder encoder, String type, String sessionId) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .subject("testuser")
                .issuer(jwtProperties.getIssuer())
                .issuedAt(now)
                .expiresAt(now.plusSeconds(600))
                .id(UUID.randomUUID().toString())
                .claim(JwtTokenService.CLAIM_ROLE, "ROLE_USER")
                .claim(JwtTokenService.CLAIM_TYPE, type)
                .claim(JwtTokenService.CLAIM_SESSION, sessionId)
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private static JwtEncoder foreignEncoder() {
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(new OctetSequenceKey.Builder(FOREIGN_KEY).build())));
    }
}
