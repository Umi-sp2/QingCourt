package campus.agent;

import campus.knowledge.RuleHit;
import org.springframework.ai.chat.model.ChatResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class TurnTrace {
    public record Call(String name, Map<String, Object> arguments, String origin, long latencyMs, boolean ok) {}
    public record Citation(String chunkId, String sectionTitle, double score) {}
    public record Report(String mode, String status, List<Call> toolsCalled, List<Citation> hits,
                         boolean modelAttempted, boolean fallbackUsed, String fallbackReason,
                         long latencyMs, Integer promptTokens, Integer completionTokens) {}

    private static final Logger log = LoggerFactory.getLogger(TurnTrace.class);
    private final long start = System.nanoTime();
    private final String mode;
    private final List<Call> calls = new ArrayList<>();
    private boolean attempted;
    private String fallback;
    private Integer promptTokens;
    private Integer completionTokens;

    public TurnTrace(String mode) {
        this.mode = mode;
    }

    public void attempted() {
        attempted = true;
    }

    public void fallback(String reason) {
        fallback = reason;
    }

    public boolean degraded() {
        return fallback != null;
    }

    public void usage(ChatResponse response) {
        if (response == null) return;
        var usage = response.getMetadata().getUsage();
        if (usage == null || usage.getTotalTokens() == null || usage.getTotalTokens() == 0) return;
        promptTokens = add(promptTokens, usage.getPromptTokens());
        completionTokens = add(completionTokens, usage.getCompletionTokens());
    }

    private static Integer add(Integer count, Integer value) {
        if (value == null) return count;
        return count == null ? value : count + value;
    }

    int count() {
        return calls.size();
    }

    void record(String name, Map<String, Object> args, String origin, long started, boolean ok) {
        calls.add(new Call(name, args, origin, elapsed(started), ok));
    }

    private static long elapsed(long since) {
        return (System.nanoTime() - since) / 1_000_000;
    }

    public Report finish(String status, List<RuleHit> hits) {
        var references = hits.stream().map(hit -> new Citation(hit.chunk().chunkId(),
                hit.chunk().sectionTitle(), hit.score())).toList();
        long latency = elapsed(start);
        // 日志只留调用名与指标，不写用户问题、工具参数、账号或确认令牌。
        log.info("agent mode={} status={} toolsCalled={} fallbackUsed={} reason={} latencyMs={} promptTokens={} completionTokens={}",
                mode, status, calls.stream().map(call -> call.origin() + "/" + call.name()).toList(),
                degraded(), fallback, latency, promptTokens, completionTokens);
        return new Report(mode, status, List.copyOf(calls), references, attempted, degraded(),
                fallback, latency, promptTokens, completionTokens);
    }
}
