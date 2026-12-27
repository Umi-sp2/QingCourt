package campus.entity;

import com.baomidou.mybatisplus.annotation.*;

@TableName("account")
public class Account {
    @TableId(value = "id", type = IdType.AUTO)
    private Long id;

    private String name;

    private String pass;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getPass() {
        return pass;
    }

    public void setPass(String pass) {
        this.pass = pass;
    }
}
