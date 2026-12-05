package org.example.auth;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.Refill;
import io.github.bucket4j.local.LocalBucket;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Ограничение частоты запросов к API (HTTP 429 Too Many Requests): алгоритм
 * маркерной корзины на IP-адресе клиента для каждой группы адресов — состав групп
 * и лимиты описаны в {@link RateLimitProperties}.
 * <p>
 * Корзина каждой группы вмещает лимит минутного окна и равномерно наполняется обратно:
 * клиент может выполнить короткую вспышку запросов, но не превысить среднюю частоту.
 * Фильтр стоит до аутентификации — отклонённый запрос не оплачивается ни проверкой
 * пароля (BCrypt), ни имитационным моделированием. При превышении лимита ответ
 * содержит заголовок {@code Retry-After} с числом секунд до следующей попытки.
 */
public final class RateLimitFilter extends OncePerRequestFilter {

    /** Окно, за которое выдаётся лимит запросов. */
    private static final Duration WINDOW = Duration.ofMinutes(1);

    /** Группы адресов в порядке убывания специфичности: последняя собирает весь остаток API. */
    private enum Group {
        AUTH("/api/auth/"),
        EVALUATION("/api/evaluation/"),
        API("/api/");

        private final String pathPrefix;

        Group(String pathPrefix) {
            this.pathPrefix = pathPrefix;
        }

        /** Группа, к которой относится путь, или {@code null} для адресов вне API. */
        static Group of(String path) {
            for (Group group : values()) {
                if (path.startsWith(group.pathPrefix)) {
                    return group;
                }
            }
            return null;
        }
    }

    /**
     * Число отслеживаемых корзин, начиная с которого вытесняются успевшие наполниться:
     * такая корзина неотличима от отсутствующей, поэтому таблица не растёт с числом
     * клиентов, обратившихся к серверу лишь однажды.
     */
    private static final int EVICTION_THRESHOLD = 10_000;

    /** Жёсткий предел числа корзин: при превышении очищаются все (запросы с множества адресов не расходуют память). */
    private static final int MAX_BUCKETS = 100_000;

    private final RateLimitProperties properties;
    private final RestAccessRejections rejections;

    /** Ключ — группа и адрес клиента; корзины потокобезопасны, блокировка на запрос не нужна. */
    private final ConcurrentHashMap<String, LocalBucket> buckets = new ConcurrentHashMap<>();

    public RateLimitFilter(RateLimitProperties properties, RestAccessRejections rejections) {
        this.properties = properties;
        this.rejections = rejections;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !properties.isEnabled() || groupOf(request) == null;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Group group = groupOf(request);
        Bucket bucket = bucketFor(group, request.getRemoteAddr());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (!probe.isConsumed()) {
            rejections.rejectTooManyRequests(response, secondsUntilRefill(probe.getNanosToWaitForRefill()));
            return;
        }
        chain.doFilter(request, response);
    }

    /**
     * Группа лимита для запроса; предзапросы CORS лимит не расходуют.
     * Путь берётся таким, каким его видит сервлет-контейнер (декодированным и без
     * параметров пути): закодированный адрес ({@code /api/auth/%6Cogin}) ведёт к тому же
     * обработчику, что и обычный, и должен попадать под тот же лимит.
     */
    private static Group groupOf(HttpServletRequest request) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return null;
        }
        String pathInfo = request.getPathInfo();
        String path = request.getServletPath() + (pathInfo == null ? "" : pathInfo);
        return Group.of(path);
    }

    private Bucket bucketFor(Group group, String clientAddress) {
        String key = group.name() + ':' + clientAddress;
        Bucket bucket = buckets.get(key);
        if (bucket == null) {
            evictRefilledBuckets();
            bucket = buckets.computeIfAbsent(key, ignored -> newBucket(limitOf(group)));
        }
        return bucket;
    }

    private static LocalBucket newBucket(long requestsPerMinute) {
        return Bucket.builder()
                .addLimit(Bandwidth.classic(requestsPerMinute, Refill.greedy(requestsPerMinute, WINDOW)))
                .build();
    }

    private long limitOf(Group group) {
        return switch (group) {
            case AUTH -> properties.getAuthRequestsPerMinute();
            case EVALUATION -> properties.getEvaluationRequestsPerMinute();
            case API -> properties.getApiRequestsPerMinute();
        };
    }

    /** Вытеснение успевших наполниться корзин — только когда число отслеживаемых клиентов велико. */
    private void evictRefilledBuckets() {
        if (buckets.size() < EVICTION_THRESHOLD) {
            return;
        }
        buckets.entrySet().removeIf(entry -> {
            LocalBucket bucket = entry.getValue();
            return bucket.getAvailableTokens() >= bucket.getConfiguration().getBandwidths()[0].getCapacity();
        });
        if (buckets.size() >= MAX_BUCKETS) {
            buckets.clear();
        }
    }

    /** Округление вверх до целых секунд: не обещаем повторную попытку раньше, чем появится маркер. */
    private static long secondsUntilRefill(long nanosToWaitForRefill) {
        return Math.max(1, (long) Math.ceil(nanosToWaitForRefill / 1_000_000_000.0));
    }
}
