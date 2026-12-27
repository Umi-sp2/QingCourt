package campus.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;

public record BookingView(
        String id,
        @JsonProperty("day") LocalDate bookingDate,
        @JsonProperty("c") Integer courtId,
        @JsonProperty("h") Integer periodHour,
        String status,
        int position) {
}
