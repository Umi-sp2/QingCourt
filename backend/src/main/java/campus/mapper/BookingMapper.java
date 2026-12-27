package campus.mapper;

import campus.dto.BookingView;
import campus.entity.Booking;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDate;
import java.util.List;

@Mapper
public interface BookingMapper extends BaseMapper<Booking> {
    @Select("""
            SELECT current_order.id, current_order.day_key AS booking_date,
                   current_order.court AS court_id, current_order.period_id AS period_hour,
                   current_order.status,
                   IF(current_order.status = 'WAIT', (
                       SELECT COUNT(*) FROM booking waiting
                       WHERE waiting.day_key = current_order.day_key
                         AND waiting.court = current_order.court
                         AND waiting.period_id = current_order.period_id
                         AND waiting.status = 'WAIT' AND waiting.seq <= current_order.seq
                   ), 0) AS position
            FROM booking current_order
            WHERE current_order.uid = #{userId} AND current_order.day_key BETWEEN #{start} AND #{end}
            ORDER BY current_order.day_key, current_order.period_id, current_order.seq DESC
            """)
    List<BookingView> personalSchedule(long userId, LocalDate start, LocalDate end);

    @Select("""
            SELECT id, uid AS user_id FROM booking
            WHERE day_key = #{bookingDate} AND court = #{courtId}
              AND period_id = #{periodHour} AND status = 'WAIT'
            ORDER BY seq LIMIT 1 FOR UPDATE
            """)
    Booking lockFirstWaiting(LocalDate bookingDate, int courtId, int periodHour);
}
