package campus.service;

import campus.agent.ToolDispatcher;
import campus.agent.TurnTrace;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.ToolCallingAdvisor;
import org.springframework.ai.chat.messages.*;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatModel;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.UncheckedIOException;
import java.net.URI;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;

@Component
public class ModelGateway {
    private static final Logger log = LoggerFactory.getLogger(ModelGateway.class);
    private final String baseUrl;
    private final String modelName;
    private final String apiKey;
    private final boolean full;
    private final OpenAiChatModel model;
    private final ChatClient client;
    private final Semaphore budget = new Semaphore(2);

    @Autowired
    public ModelGateway(@Value("${MODEL_BASE:}") String baseUrl, @Value("${MODEL_KEY:}") String key,
                        @Value("${MODEL_NAME:qwen3}") String modelName,
                        @Value("${CAMPUS_AGENT_MODE:auto}") String mode) {
        this.baseUrl = baseUrl;
        this.modelName = modelName;
        boolean local = baseUrl.isBlank() || Set.of("127.0.0.1", "localhost", "[::1]").contains(URI.create(baseUrl).getHost());
        full = mode.equalsIgnoreCase("full") || mode.equalsIgnoreCase("auto") && !local && !key.isBlank();
        if (full && (baseUrl.isBlank() || key.isBlank())) {
            throw new IllegalArgumentException("完整模式需要同时设置 MODEL_BASE 和 MODEL_KEY");
        }
        apiKey = local && !full ? "local" : key;
        model = baseUrl.isBlank() || apiKey.isBlank() ? null
                : OpenAiChatModel.builder().options(options().build()).build();
        client = full ? ChatClient.create(model) : null;
    }

    private OpenAiChatOptions.Builder options() {
        return OpenAiChatOptions.builder().baseUrl(baseUrl).apiKey(apiKey).model(modelName)
                .timeout(Duration.ofSeconds(full ? 22 : 7)).maxRetries(0).temperature(0.0)
                .maxTokens(full ? 600 : 72);
    }

    public String mode() {
        return model == null ? "本机 · 规则兜底" : (full ? "完整 Agent · " : "轻量 · ") + modelName;
    }

    public String modeCode() {
        return model == null ? "rules" : full ? "full" : "light";
    }

    public String answer(String question, String previous, LocalDate today, ToolDispatcher dispatcher,
                         TurnTrace trace, Consumer<String> sink) {
        if (model == null) {
            trace.fallback("MODEL_DISABLED");
            return dispatcher.fallback();
        }
        if (!budget.tryAcquire()) {
            trace.fallback("MODEL_BUSY");
            return dispatcher.fallback();
        }
        try {
            trace.attempted();
            var messages = new ArrayList<Message>();
            String task = full
                    ? "根据本轮问题自主选择工具，最多3次。只可查询本人。写操作只能生成确认卡。"
                        + "只根据工具结果作简短回答，不得声称已提交，不输出令牌、JSON或链接。"
                    : "只调用一个适用工具一次，不回答问题。";
            messages.add(new SystemMessage(task + "今天 " + today + "，明天 " + today.plusDays(1) + "，后天 " + today.plusDays(2) + "。"
                    + "日期用yyyy-MM-dd，场馆全名为羽毛球馆、网球场、篮球馆、乒乓球室。"
                    + "规章查询的 query 逐字复制用户问题，保留标点。/no_think"));
            if (!previous.isBlank()) messages.add(new UserMessage("上轮问题（仅供理解指代）：" + previous));
            messages.add(new UserMessage(question));
            ChatResponse response;
            try {
                var definitions = dispatcher.definitions();
                // 禁止隐式工具循环，取出模型原始 function calls 交给有预算的分派器。
                response = full
                        ? client.prompt().messages(messages)
                            .advisors(ToolCallingAdvisor.builder().toolExecutionEligibilityChecker(ignored -> false).build())
                            .options(options().toolCallbacks(definitions).toolChoice("auto")).call().chatResponse()
                        : model.call(new Prompt(messages, options().toolCallbacks(definitions).toolChoice("required").build()));
            } catch (RuntimeException failure) {
                modelFailure(trace, failure);
                return dispatcher.fallback();
            }
            trace.usage(response);
            if (response == null || response.getResult() == null) {
                trace.fallback("EMPTY_RESPONSE");
                return dispatcher.fallback();
            }
            AssistantMessage proposal = response.getResult().getOutput();
            var calls = proposal.getToolCalls();
            var answers = dispatcher.modelCalls(calls, full);
            if (answers.isEmpty()) {
                trace.fallback(calls.size() > ToolDispatcher.LIMIT ? "TOOL_LIMIT" : "INVALID_TOOL_CALL");
                return dispatcher.fallback();
            }
            if (!full) return dispatcher.result();

            List<ToolResponseMessage.ToolResponse> responses = new ArrayList<>();
            for (int index = 0; index < answers.size(); index++) {
                var call = calls.get(index);
                responses.add(new ToolResponseMessage.ToolResponse(call.id(), call.name(), answers.get(index)));
            }
            messages.add(proposal);
            messages.add(ToolResponseMessage.builder().responses(responses).build());
            return stream(messages, trace, sink, dispatcher.result());
        } finally {
            budget.release();
        }
    }

    private static void modelFailure(TurnTrace trace, RuntimeException failure) {
        log.warn("模型服务异常，使用服务端结果，类型={}", failure.getClass().getSimpleName());
        trace.fallback("MODEL_ERROR");
    }

    private String stream(List<Message> messages, TurnTrace trace, Consumer<String> sink, String safeResult) {
        StringBuilder text = new StringBuilder();
        try {
            // 第二阶段不再暴露工具。每个上游增量到达即发送，末帧单独携带服务端卡片。
            client.prompt().messages(messages).options(options().streamUsage(true)).stream().chatResponse()
                    .doOnNext(response -> {
                        trace.usage(response);
                        if (response.getResult() == null) return;
                        String delta = response.getResult().getOutput().getText();
                        if (delta != null && !delta.isEmpty()) {
                            sink.accept(delta);
                            text.append(delta);
                        }
                    }).blockLast(Duration.ofSeconds(25));
            if (!text.isEmpty()) return text.toString();
            trace.fallback("EMPTY_STREAM");
        } catch (UncheckedIOException disconnected) {
            throw disconnected;
        } catch (RuntimeException failure) {
            modelFailure(trace, failure);
        }
        if (text.isEmpty()) return safeResult;
        String recovery = "\n模型输出中断。场馆服务返回：" + safeResult;
        sink.accept(recovery);
        return text.append(recovery).toString();
    }
}
