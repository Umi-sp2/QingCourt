package campus.service;

import campus.dto.BookingRequest;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static campus.exception.BusinessException.require;

@Component
public class SlotPolicy {
    public static final List<String> COURTS = List.of("羽毛球馆", "网球场", "篮球馆", "乒乓球室");
    public static final int OPEN = 8;
    public static final int CLOSE = 22;
    public static final int DAYS = 7;

    private final Clock clock;

    public SlotPolicy(Clock clock) {
        this.clock = clock;
    }

    public LocalDate today() {
        return LocalDate.now(clock);
    }

    public int hour() {
        return LocalDateTime.now(clock).getHour();
    }

    public void validate(BookingRequest request) {
        require(request != null && request.bookingDate() != null
                && request.courtId() != null && request.periodHour() != null, "场次参数不完整");
        require(request.courtId() >= 0 && request.courtId() < COURTS.size()
                && request.periodHour() >= OPEN && request.periodHour() < CLOSE, "请选择有效场次");
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDate date = request.bookingDate();
        require(!date.isBefore(now.toLocalDate()) && date.isBefore(now.toLocalDate().plusDays(DAYS)), "仅开放未来七天");
        require(date.atTime(request.periodHour(), 0).isAfter(now), "场次已开始");
    }
}
