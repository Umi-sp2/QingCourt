package campus.controller;

import campus.dto.*;
import campus.service.*;
import jakarta.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class BookingController {
    private final BookingService bookings;
    private final BusySchedule busy;
    private final SlotPolicy policy;
    private final ModelGateway model;

    public BookingController(BookingService bookings, BusySchedule busy, SlotPolicy policy, ModelGateway model) {
        this.bookings = bookings;
        this.busy = busy;
        this.policy = policy;
        this.model = model;
    }

    @GetMapping("/state")
    public Map<String, Object> state(HttpSession session) {
        long userId = SessionUser.id(session);
        LocalDate today = policy.today();
        return Map.of("name", session.getAttribute("name"), "local", true, "mode", model.mode(),
                "days", today.datesUntil(today.plusDays(SlotPolicy.DAYS)).map(LocalDate::toString).toList(),
                "hour", policy.hour(), "busy", busy.list(), "mine", bookings.mine(userId));
    }

    @PostMapping("/prepare")
    public BookingCard prepare(HttpSession session, @RequestBody BookingRequest request) {
        return bookings.prepare(SessionUser.id(session), request);
    }

    @PostMapping("/confirm")
    public BookingResult confirm(HttpSession session, @RequestBody ConfirmationRequest request) {
        return bookings.confirm(SessionUser.id(session), request.token());
    }
}
