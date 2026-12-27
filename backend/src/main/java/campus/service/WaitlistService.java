package campus.service;

import campus.dto.BookingRequest;
import campus.entity.Booking;
import campus.exception.ConflictException;
import campus.mapper.BookingMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionStatus;

@Service
public class WaitlistService {
    private final BookingMapper bookings;

    public WaitlistService(BookingMapper bookings) {
        this.bookings = bookings;
    }

    // 调用者已锁定场次，并在同一事务里完成原预约的取消。
    public void promote(BookingRequest slot, TransactionStatus transaction) {
        while (true) {
            Booking candidate = bookings.lockFirstWaiting(slot.bookingDate(), slot.courtId(), slot.periodHour());
            if (candidate == null) {
                return;
            }

            // 其他场馆不共用时段行锁，预查也不能保证无冲突。让 user_time 做最终裁决。
            Object savepoint = transaction.createSavepoint();
            try {
                transition(candidate, "BOOK");
                transaction.releaseSavepoint(savepoint);
                return;
            } catch (DuplicateKeyException collision) {
                String detail = collision.getMostSpecificCause().getMessage();
                if (detail == null || !detail.contains("user_time")) {
                    // cap 等其他约束冲突属于系统一致性问题，不能把队首误判为时间冲突。
                    throw collision;
                }
                transaction.rollbackToSavepoint(savepoint);
                transaction.releaseSavepoint(savepoint);
                transition(candidate, "SKIP");
            }
        }
    }

    private void transition(Booking candidate, String status) {
        int updated = bookings.update(null, Wrappers.<Booking>lambdaUpdate()
                .set(Booking::getStatus, status)
                .eq(Booking::getId, candidate.getId())
                .eq(Booking::getStatus, "WAIT"));
        if (updated != 1) {
            throw new ConflictException("候补状态已改变，请重试");
        }
    }
}
