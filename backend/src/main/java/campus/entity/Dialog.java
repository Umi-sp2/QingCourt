package campus.entity;

import com.baomidou.mybatisplus.annotation.*;
import java.time.Instant;

@TableName("dialog")
public class Dialog {
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    @TableField("uid")
    private Long userId;

    private String question;

    private String answer;

    @TableField(value = "created", insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant created;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getQuestion() {
        return question;
    }

    public void setQuestion(String question) {
        this.question = question;
    }

    public String getAnswer() {
        return answer;
    }

    public void setAnswer(String answer) {
        this.answer = answer;
    }

    public Instant getCreated() {
        return created;
    }
}
