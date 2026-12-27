package campus.controller;

import campus.dto.ChatAnswer;
import campus.dto.ChatMessage;
import campus.dto.ChatRequest;
import campus.exception.BusinessException;
import campus.service.AssistantService;
import campus.service.DialogService;
import jakarta.servlet.http.HttpSession;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api")
public class AssistantController {
    private final DialogService dialogs;
    private final AssistantService assistant;

    public AssistantController(DialogService dialogs, AssistantService assistant) {
        this.dialogs = dialogs;
        this.assistant = assistant;
    }

    @GetMapping("/history")
    public List<ChatMessage> history(HttpSession session) {
        return dialogs.history(SessionUser.id(session));
    }

    @PostMapping(value = "/chat", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chat(HttpSession session, @RequestBody ChatRequest request) {
        long userId = SessionUser.id(session);
        String question = request.question();
        BusinessException.require(question != null && !question.isBlank() && question.length() <= 300,
                "请输入不超过 300 字的问题");
        SseEmitter stream = new SseEmitter(65000L);
        Thread.startVirtualThread(() -> {
            boolean[] streamed = {false};
            try {
                ChatAnswer answer = assistant.ask(userId, question, delta -> {
                    sendDelta(stream, delta);
                    streamed[0] = true;
                });
                dialogs.save(userId, question, answer.text());
                // 本机摘录直接发送整条结果，不伪造模型 token，也不重放已流出的文本。
                if (!streamed[0]) sendDelta(stream, answer.text());
                stream.send(SseEmitter.event().data(answer));
                stream.complete();
            } catch (Exception failure) {
                stream.completeWithError(failure);
            }
        });
        return stream;
    }

    private static void sendDelta(SseEmitter stream, String delta) {
        try {
            stream.send(SseEmitter.event().data(Map.of("delta", delta)));
        } catch (IOException disconnected) {
            throw new UncheckedIOException(disconnected);
        }
    }
}
