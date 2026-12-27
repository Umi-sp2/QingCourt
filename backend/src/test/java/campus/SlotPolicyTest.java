package campus;

import campus.dto.BookingRequest;
import campus.exception.BusinessException;
import campus.service.SlotPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.*;

import static org.junit.jupiter.api.Assertions.*;

class SlotPolicyTest {
    private final Clock noon = Clock.fixed(Instant.parse("2026-12-29T04:00:00Z"), ZoneId.of("Asia/Shanghai"));
    private final SlotPolicy policy = new SlotPolicy(noon);

    @ParameterizedTest
    @CsvSource({"0,0,13", "1,1,8", "6,3,21"})
    void acceptsOpenSlots(int offset, int court, int hour) {
        assertDoesNotThrow(() -> policy.validate(
                new BookingRequest(policy.today().plusDays(offset), court, hour, null)));
    }

    @ParameterizedTest
    @CsvSource({"-1,0,15", "7,0,15", "0,1,12", "0,1,11", "1,2,7", "1,2,22", "1,-1,10", "1,4,12"})
    void rejectsInvalidBoundaries(int offset, int court, int hour) {
        assertThrows(BusinessException.class, () -> policy.validate(
                new BookingRequest(policy.today().plusDays(offset), court, hour, null)));
    }

    @Test
    void missingCourtCannotDefaultToZero() {
        assertThrows(BusinessException.class, () -> policy.validate(
                new BookingRequest(policy.today(), null, 20, null)));
    }
}
