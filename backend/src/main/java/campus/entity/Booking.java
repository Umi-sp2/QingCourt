package campus.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.LocalDate;

@TableName("booking")
public class Booking {
    @TableId(value = "id", type = IdType.INPUT)
    private String id;

    @TableField("uid")
    private Long userId;

    @TableField("day_key")
    private LocalDate bookingDate;

    @TableField("court")
    private Integer courtId;

    @TableField("period_id")
    private Integer periodHour;

    private String status;

    @TableField(value = "seq", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Long sequence;

    @TableField(value = "active_flag", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Integer activeFlag;

    @TableField(value = "live_flag", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Integer liveFlag;

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public LocalDate getBookingDate() {
        return bookingDate;
    }

    public void setBookingDate(LocalDate bookingDate) {
        this.bookingDate = bookingDate;
    }

    public Integer getCourtId() {
        return courtId;
    }

    public void setCourtId(Integer courtId) {
        this.courtId = courtId;
    }

    public Integer getPeriodHour() {
        return periodHour;
    }

    public void setPeriodHour(Integer periodHour) {
        this.periodHour = periodHour;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Long getSequence() {
        return sequence;
    }

    public Integer getActiveFlag() {
        return activeFlag;
    }

    public Integer getLiveFlag() {
        return liveFlag;
    }
}
