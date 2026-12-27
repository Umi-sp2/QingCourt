package campus.service;

import campus.dto.BookingCard;
import campus.dto.BookingRequest;
import campus.dto.BookingResult;
import campus.dto.BookingView;
import campus.entity.Booking;
import campus.entity.Confirmation;
import campus.exception.ConflictException;
import campus.mapper.BookingMapper;
import campus.mapper.ConfirmationMapper;
import campus.mapper.SlotMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

import java.time.Clock;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static campus.exception.BusinessException.require;

@Service
public class BookingService {
    private final BookingMapper bookings;
    private final ConfirmationMapper confirmations;
    private final SlotMapper slots;
    private final WaitlistService waitlist;
    private final BusySchedule busy;
    private final SlotPolicy policy;
    private final Clock clock;

    public BookingService(BookingMapper bookings, ConfirmationMapper confirmations, SlotMapper slots,
                          WaitlistService waitlist, BusySchedule busy, SlotPolicy policy, Clock clock) {
        this.bookings = bookings;
        this.confirmations = confirmations;
        this.slots = slots;
        this.waitlist = waitlist;
        this.busy = busy;
        this.policy = policy;
        this.clock = clock;
    }

    public List<BookingView> mine(long userId) {
        LocalDate start = policy.today();
        return bookings.personalSchedule(userId, start, start.plusDays(SlotPolicy.DAYS - 1));
    }

    public BookingCard prepare(long userId, BookingRequest request) {
        policy.validate(request);
        String action = decide(userId, request);
        Confirmation confirmation = new Confirmation();
        confirmation.setConfirmToken(UUID.randomUUID().toString());
        confirmation.setUserId(userId);
        confirmation.setBookingDate(request.bookingDate());
        confirmation.setCourtId(request.courtId());
        confirmation.setPeriodHour(request.periodHour());
        confirmation.setTarget(request.id());
        confirmation.setAction(action);
        confirmation.setExpires(clock.instant().plus(5, ChronoUnit.MINUTES));
        confirmations.insert(confirmation);
        return new BookingCard(confirmation.getConfirmToken(), request.bookingDate(),
                request.courtId(), request.periodHour(), action);
    }

    // 缓存只服务于展示。准备和确认阶段都读数据库，避免将过期的空场信息当成授权。
    private String decide(long userId, BookingRequest request) {
        Booking own = bookings.selectOne(Wrappers.<Booking>lambdaQuery()
                .eq(Booking::getUserId, userId)
                .eq(Booking::getBookingDate, request.bookingDate())
                .eq(Booking::getCourtId, request.courtId())
                .eq(Booking::getPeriodHour, request.periodHour())
                .eq(Booking::getLiveFlag, 1));
        if (request.id() != null) {
            require(own != null && request.id().equals(own.getId()), "未找到本人有效预约");
            return "BOOK".equals(own.getStatus()) ? "CANCEL" : "QUIT";
        }
        require(own == null, "此场次已预约或正在候补");
        boolean conflict = bookings.exists(Wrappers.<Booking>lambdaQuery()
                .eq(Booking::getUserId, userId)
                .eq(Booking::getBookingDate, request.bookingDate())
                .eq(Booking::getPeriodHour, request.periodHour())
                .eq(Booking::getActiveFlag, 1));
        require(!conflict, "与其他预约时间冲突");
        boolean occupied = bookings.exists(Wrappers.<Booking>lambdaQuery()
                .eq(Booking::getBookingDate, request.bookingDate())
                .eq(Booking::getCourtId, request.courtId())
                .eq(Booking::getPeriodHour, request.periodHour())
                .eq(Booking::getActiveFlag, 1));
        return occupied ? "WAIT" : "BOOK";
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 10)
    public BookingResult confirm(long userId, String confirmToken) {
        require(confirmToken != null && !confirmToken.isBlank(), "缺少确认令牌");
        Confirmation confirmation = confirmations.lockRequest(userId, confirmToken);
        require(confirmation != null, "无权使用该确认记录");
        // 重试已完成请求时，直接返回同一结果，不重新扣减或递补。
        if (confirmation.getResultId() != null) {
            return new BookingResult(confirmation.getResultId(), confirmation.getAction());
        }
        BookingRequest request = new BookingRequest(confirmation.getBookingDate(), confirmation.getCourtId(),
                confirmation.getPeriodHour(), confirmation.getTarget());
        slots.ensureSlot(request);
        slots.lockSlot(request);
        require(confirmation.getExpires().isAfter(clock.instant()), "确认已过期，请重新选择");
        policy.validate(request);
        String action = confirmation.getAction();
        if (!action.equals(decide(userId, request))) {
            throw new ConflictException("场次状态已改变，请重新选择");
        }

        if (request.id() == null) {
            create(confirmation);
        } else {
            cancel(userId, request, action);
        }
        String resultId = request.id() == null ? confirmToken : request.id();
        confirmations.update(null, Wrappers.<Confirmation>lambdaUpdate()
                .set(Confirmation::getResultId, resultId)
                .eq(Confirmation::getConfirmToken, confirmToken));
        if ("BOOK".equals(action) || "CANCEL".equals(action)) {
            busy.invalidateAfterCommit();
        }
        return new BookingResult(resultId, action);
    }

    private void create(Confirmation confirmation) {
        Booking booking = new Booking();
        booking.setId(confirmation.getConfirmToken());
        booking.setUserId(confirmation.getUserId());
        booking.setBookingDate(confirmation.getBookingDate());
        booking.setCourtId(confirmation.getCourtId());
        booking.setPeriodHour(confirmation.getPeriodHour());
        booking.setStatus(confirmation.getAction());
        bookings.insert(booking);
    }

    private void cancel(long userId, BookingRequest request, String action) {
        int updated = bookings.update(null, Wrappers.<Booking>lambdaUpdate()
                .set(Booking::getStatus, "CANCEL")
                .eq(Booking::getId, request.id())
                .eq(Booking::getUserId, userId)
                .eq(Booking::getLiveFlag, 1));
        if (updated != 1) {
            throw new ConflictException("状态已变更");
        }
        if ("CANCEL".equals(action)) {
            waitlist.promote(request, TransactionAspectSupport.currentTransactionStatus());
        }
    }
}
