package campus;

import campus.mapper.BookingMapper;
import campus.service.BusySchedule;
import campus.service.SlotPolicy;
import org.junit.jupiter.api.*;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BusyScheduleTest extends BookingMapperTestSupport {
    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final BookingMapper bookings = mock(BookingMapper.class);
    private final SlotPolicy policy = new SlotPolicy(Clock.systemUTC());
    private final BusySchedule cache = new BusySchedule(bookings, redis, new JsonMapper(), policy, true);
    private final String key = "qing:busy:7d:" + policy.today();

    @Test
    void redisDownReadsMySql() {
        when(redis.opsForValue()).thenThrow(new RedisConnectionFailureException("offline"));
        assertTrue(cache.list().isEmpty());
        verify(bookings).selectList(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void hitReturnsNumericCourtAndHour() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(key)).thenReturn("[[\"2027-01-01\",1,14]]");
        assertEquals(List.of(List.of("2027-01-01", 1, 14)), cache.list());
        verifyNoInteractions(bookings);
    }

    @Test
    @SuppressWarnings("unchecked")
    void emptyDayIsCachedFor45Seconds() {
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        cache.list();
        verify(values).set(key, "[]", Duration.ofSeconds(45));
    }

    @Test
    void invalidateOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        try {
            cache.invalidateAfterCommit();
            verifyNoInteractions(redis);
            TransactionSynchronizationManager.getSynchronizations().getFirst().afterCommit();
            verify(redis).delete(key);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }
}

