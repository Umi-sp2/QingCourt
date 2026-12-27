package campus.mapper;

import campus.dto.BookingRequest;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

// slot 是三列复合主键的锁表，不使用按单列 ID 操作的通用 CRUD。
@Mapper
public interface SlotMapper {
    @Insert("""
            INSERT INTO slot(day_key, court, period_id)
            VALUES (#{bookingDate}, #{courtId}, #{periodHour})
            ON DUPLICATE KEY UPDATE court = slot.court
            """)
    void ensureSlot(BookingRequest request);

    @Select("""
            SELECT court FROM slot WHERE day_key = #{bookingDate}
            AND court = #{courtId} AND period_id = #{periodHour} FOR UPDATE
            """)
    int lockSlot(BookingRequest request);
}
