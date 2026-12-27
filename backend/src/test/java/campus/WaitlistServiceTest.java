package campus;

import campus.dto.BookingRequest;
import campus.entity.Booking;
import campus.mapper.BookingMapper;
import campus.service.WaitlistService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.transaction.TransactionStatus;

import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class WaitlistServiceTest extends BookingMapperTestSupport {
    private final BookingMapper mapper = mock(BookingMapper.class);
    private final WaitlistService waitlist = new WaitlistService(mapper);
    private final TransactionStatus transaction = mock(TransactionStatus.class);
    private final BookingRequest slot = new BookingRequest(LocalDate.of(2027, 1, 2), 0, 16, null);

    private static Booking waiting(String id) {
        Booking booking = new Booking();
        booking.setId(id);
        return booking;
    }

    @Test
    void timeCollisionRollsBackOnlyFirstPromotionAndContinues() {
        when(mapper.lockFirstWaiting(slot.bookingDate(), 0, 16)).thenReturn(waiting("first"), waiting("next"));
        when(mapper.update(isNull(), any())).thenThrow(new DuplicateKeyException("booking.user_time")).thenReturn(1, 1);
        Object first = new Object();
        Object next = new Object();
        when(transaction.createSavepoint()).thenReturn(first, next);
        waitlist.promote(slot, transaction);
        var order = inOrder(transaction);
        order.verify(transaction).rollbackToSavepoint(first);
        order.verify(transaction).releaseSavepoint(first);
        order.verify(transaction).releaseSavepoint(next);
        verify(mapper, times(3)).update(isNull(), any());
        verify(transaction, never()).setRollbackOnly();
    }

    @Test
    void capacityConflictIsNotSkipped() {
        when(mapper.lockFirstWaiting(slot.bookingDate(), 0, 16)).thenReturn(waiting("first"));
        when(mapper.update(isNull(), any())).thenThrow(new DuplicateKeyException("booking.cap"));
        assertThrows(DuplicateKeyException.class, () -> waitlist.promote(slot, transaction));
        verify(mapper, times(1)).update(isNull(), any());
    }

    @Test
    void emptyQueueDoesNotWrite() {
        waitlist.promote(slot, transaction);
        verifyNoInteractions(transaction);
        verify(mapper, never()).update(isNull(), any());
    }
}

