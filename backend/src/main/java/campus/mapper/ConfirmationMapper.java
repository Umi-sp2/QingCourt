package campus.mapper;

import campus.entity.Confirmation;
import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ConfirmationMapper extends BaseMapper<Confirmation> {
    @Select("""
            SELECT token AS confirm_token, uid AS user_id, day_key AS booking_date,
                   court AS court_id, period_id AS period_hour, action, target, expires, result_id
            FROM confirmation WHERE token = #{confirmToken} AND uid = #{userId}
            FOR UPDATE
            """)
    Confirmation lockRequest(long userId, String confirmToken);
}
