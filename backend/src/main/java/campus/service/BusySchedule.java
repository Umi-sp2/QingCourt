package campus.service;

import campus.entity.Booking;
import campus.mapper.BookingMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

@Service
public class BusySchedule {
    private static final Logger log = LoggerFactory.getLogger(BusySchedule.class);
    private static final Duration TTL = Duration.ofSeconds(45);
    private static final TypeReference<List<List<Object>>> SLOTS = new TypeReference<>() {};

    private final BookingMapper bookings;
    private final StringRedisTemplate redis;
    private final JsonMapper json;
    private final SlotPolicy policy;
    private final boolean enabled;
    private final Object fillLock = new Object();

    public BusySchedule(BookingMapper bookings, StringRedisTemplate redis, JsonMapper json,
                        SlotPolicy policy, @Value("${campus.redis-enabled}") boolean enabled) {
        this.bookings = bookings;
        this.redis = redis;
        this.json = json;
        this.policy = policy;
        this.enabled = enabled;
    }

    private String key(LocalDate start) {
        return "qing:busy:7d:" + start;
    }

    public List<List<Object>> list() {
        LocalDate start = policy.today();
        if (!enabled) {
            return load(start);
        }
        try {
            String cached = redis.opsForValue().get(key(start));
            if (cached != null) {
                return json.readValue(cached, SLOTS);
            }
        } catch (DataAccessException | JacksonException failure) {
            log.debug("无法读取占用缓存，直接查库", failure);
            return load(start);
        }

        // 单实例内串行化回填和提交后失效，避免旧查询在删除缓存之后回填。
        synchronized (fillLock) {
            List<List<Object>> slots = load(start);
            try {
                redis.opsForValue().set(key(start), json.writeValueAsString(slots), TTL);
            } catch (DataAccessException | JacksonException failure) {
                log.debug("跳过占用缓存回填", failure);
            }
            return slots;
        }
    }

    private List<List<Object>> load(LocalDate start) {
        return bookings.selectList(Wrappers.<Booking>lambdaQuery()
                        .select(Booking::getBookingDate, Booking::getCourtId, Booking::getPeriodHour)
                        .between(Booking::getBookingDate, start, start.plusDays(SlotPolicy.DAYS - 1))
                        .eq(Booking::getActiveFlag, 1))
                .stream()
                .map(booking -> List.<Object>of(booking.getBookingDate().toString(),
                        booking.getCourtId(), booking.getPeriodHour()))
                .toList();
    }

    public void invalidateAfterCommit() {
        if (!enabled) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                synchronized (fillLock) {
                    try {
                        redis.delete(key(policy.today()));
                    } catch (DataAccessException failure) {
                        log.warn("预约已提交，缓存将由 TTL 失效", failure);
                    }
                }
            }
        });
    }
}
