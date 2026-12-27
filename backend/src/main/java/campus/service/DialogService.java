package campus.service;

import campus.dto.ChatMessage;
import campus.entity.Dialog;
import campus.mapper.DialogMapper;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class DialogService {
    private final DialogMapper dialogs;

    public DialogService(DialogMapper dialogs) {
        this.dialogs = dialogs;
    }

    public List<ChatMessage> history(long userId) {
        return dialogs.selectList(Wrappers.<Dialog>lambdaQuery()
                        .eq(Dialog::getUserId, userId)
                        .orderByDesc(Dialog::getId)
                        .last("LIMIT 12"))
                .reversed().stream()
                .map(dialog -> new ChatMessage(dialog.getQuestion(), dialog.getAnswer()))
                .toList();
    }

    public void save(long userId, String question, String answer) {
        Dialog dialog = new Dialog();
        dialog.setUserId(userId);
        dialog.setQuestion(question);
        dialog.setAnswer(answer);
        dialogs.insert(dialog);
    }
}
