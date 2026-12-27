package campus.config;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.ConcurrentHashMap;

@Configuration
@ConditionalOnProperty(name = "campus.rate-limit-enabled", havingValue = "true", matchIfMissing = true)
public class RateLimitConfig implements WebMvcConfigurer, HandlerInterceptor {
    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final Clock clock;
    private final ConcurrentHashMap<String, Long> localCounts = new ConcurrentHashMap<>();

    public RateLimitConfig(StringRedisTemplate redis, @Value("${campus.redis-enabled}") boolean enabled, Clock clock) {
        this.redis = redis;
        this.enabled = enabled;
        this.clock = clock;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns("/api/**");
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        response.setHeader("Cache-Control", "no-store");
        if (request.getDispatcherType() != jakarta.servlet.DispatcherType.REQUEST) {
            return true;
        }
        int limit = switch (request.getRequestURI()) {
            case "/api/login", "/api/register" -> 25;
            case "/api/chat" -> 80;
            default -> 4000;
        };
        long minute = clock.millis() / 60000;
        String key = "qing:limit:" + request.getRemoteAddr() + ":" + limit + ":" + minute;
        if (increment(key, minute) > limit) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "请求过于频繁，请稍后再试");
        }
        return true;
    }

    private long increment(String key, long minute) {
        if (enabled) {
            try {
                long count = redis.opsForValue().increment(key);
                if (count == 1) {
                    redis.expire(key, Duration.ofMinutes(2));
                }
                return count;
            } catch (DataAccessException unavailable) {
                // Redis 短暂不可用时继续执行本进程内的每分钟限流。
            }
        }
        if (localCounts.size() > 2000) {
            localCounts.keySet().removeIf(entry -> !entry.endsWith(":" + minute));
        }
        return localCounts.merge(key, 1L, Long::sum);
    }
}
