package campus.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;

public record BookingRequest(
        @JsonProperty("day") LocalDate bookingDate,
        @JsonProperty("c") Integer courtId,
        @JsonProperty("h") Integer periodHour,
        String id) {
}
