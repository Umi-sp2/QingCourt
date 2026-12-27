package campus.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.LocalDate;
import java.time.Instant;

@TableName("confirmation")
public class Confirmation {
    @TableId(value = "token", type = IdType.INPUT)
    private String confirmToken;

    @TableField("uid")
    private Long userId;

    @TableField("day_key")
    private LocalDate bookingDate;

    @TableField("court")
    private Integer courtId;

    @TableField("period_id")
    private Integer periodHour;

    private String action;

    private String target;

    private Instant expires;

    @TableField("result_id")
    private String resultId;

    public String getConfirmToken() {
        return confirmToken;
    }

    public void setConfirmToken(String confirmToken) {
        this.confirmToken = confirmToken;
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

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getTarget() {
        return target;
    }

    public void setTarget(String target) {
        this.target = target;
    }

    public Instant getExpires() {
        return expires;
    }

    public void setExpires(Instant expires) {
        this.expires = expires;
    }

    public String getResultId() {
        return resultId;
    }

    public void setResultId(String resultId) {
        this.resultId = resultId;
    }
}
