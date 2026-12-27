package campus.agent;

import campus.service.SlotPolicy;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.*;

import static campus.agent.TurnPlan.*;

/** 单轮预算在服务端扣减。先校验整组调用，再允许任何一次 prepare。 */
public final class ToolDispatcher {
    public static final int LIMIT = 3;
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final CampusTools tools;
    private final TurnPlan plan;
    private final TurnTrace trace;
    private String result;

    public ToolDispatcher(CampusTools tools, TurnPlan plan, TurnTrace trace) {
        this.tools = tools;
        this.plan = plan;
        this.trace = trace;
    }

    public ToolCallback[] definitions() {
        // ChatClient 只注册 schema，禁止框架在预算检查前自动执行函数。
        return Arrays.stream(ToolCallbacks.from(tools)).map(callback -> new ToolCallback() {
            @Override public ToolDefinition getToolDefinition() {
                return callback.getToolDefinition();
            }

            @Override public String call(String input) {
                throw new IllegalStateException("工具必须通过本轮授权检查");
            }
        }).toArray(ToolCallback[]::new);
    }

    public String result() {
        return result;
    }

    private record Request(String name, Map<String, Object> args) {}

    public List<String> modelCalls(List<ToolCall> calls, boolean full) {
        if (plan.blocked() || calls.isEmpty() || trace.count() + calls.size() > LIMIT
                || !full && calls.size() != 1 || result != null) return List.of();

        List<Request> batch = new ArrayList<>();
        for (ToolCall call : calls) {
            if (call.arguments() == null || call.name() == null) return List.of();
            Map<String, Object> args;
            try {
                args = JSON.readValue(call.arguments(), new TypeReference<>() {});
            } catch (JacksonException invalid) {
                return List.of();
            }
            if (args == null) return List.of();
            if (CANCEL.equals(call.name()) && args.get("hour") == null) args.put("hour", -1);
            if (full && SLOTS.equals(call.name())) {
                args = normalizeSlots(args);
                if (args == null) return List.of();
            }
            Request request = new Request(call.name(), args);
            if (batch.contains(request) || !allowed(request, full)) return List.of();
            batch.add(request);
        }
        // 只读辅助调用不能替代本轮主任务。
        if (batch.stream().noneMatch(request -> request.name().equals(plan.tool()))) return List.of();
        List<String> replies = new ArrayList<>();
        for (Request request : batch) {
            String response = invoke(request, "MODEL");
            // 提供明确的引用标题，不把低分候选拼进生成上下文。
            replies.add(RULES.equals(request.name()) && !tools.hits().isEmpty()
                    ? tools.hits().getFirst().citation() + "：" + response : response);
            if (result == null || request.name().equals(plan.tool())) result = response;
        }
        return replies;
    }

    private Map<String, Object> normalizeSlots(Map<String, Object> args) {
        if (!args.keySet().equals(Set.of("date", "courtName", "timePeriod"))
                || !(args.get("date") instanceof String rawDate)
                || !(args.get("courtName") instanceof String rawCourt)
                || !(args.get("timePeriod") instanceof String rawPeriod)) return null;
        String date = tools.normalizeDate(rawDate.strip());
        String court = switch (rawCourt.strip()) {
            case "羽毛球", "羽毛球场" -> "羽毛球馆";
            case "篮球", "篮球场" -> "篮球馆";
            case "网球", "网球馆" -> "网球场";
            case "乒乓球", "乒乓球馆" -> "乒乓球室";
            default -> rawCourt.strip();
        };
        if (date == null || !SlotPolicy.COURTS.contains(court)) return null;
        String period = switch (rawPeriod.strip()) {
            case "早上", "早晨" -> "上午";
            case "午后" -> "下午";
            case "傍晚", "晚间" -> "晚上";
            case "全日", "不限" -> "全天";
            default -> rawPeriod.strip().replace('：', ':');
        };
        if (period.matches("(?:0?[89]|1[0-9]|2[01])(?::00|点|时)?")) {
            period = "%02d:00".formatted(Integer.parseInt(period.split("[:点时]")[0]));
        }
        if (!period.matches("全天|上午|下午|晚上|(?:0[89]|1[0-9]|2[01]):00")) return null;
        return Map.of("date", date, "courtName", court, "timePeriod", period);
    }

    private boolean allowed(Request request, boolean full) {
        var args = request.args();
        boolean primary = request.name().equals(plan.tool());
        boolean writing = BOOK.equals(plan.tool()) || CANCEL.equals(plan.tool());
        // 轻量模式及所有写操作保持精确匹配，拒绝多余字段、类型变化和目标替换。
        if (!full || writing) {
            if (primary) return args.equals(plan.arguments());
            if (!full) return false;
            if (CANCEL.equals(plan.tool())) return MINE.equals(request.name()) && args.isEmpty();
            var target = plan.arguments();
            return SLOTS.equals(request.name()) && args.equals(Map.of("courtName", target.get("courtName"),
                    "date", target.get("date"), "timePeriod", "%02d:00".formatted(target.get("hour"))));
        }
        // 完整模式按只读工具各自的参数契约校验。个人数据仍须有本人查询意图。
        return switch (request.name()) {
            case MINE -> args.isEmpty() && (primary
                    || plan.question().matches(".*(我|本人|个人).*(预约|候补|排位|订场).*"));
            case RULES -> args.keySet().equals(Set.of("query")) && args.get("query") instanceof String query
                    && !query.isBlank() && query.length() <= 300 && !TurnPlan.unsafe(query)
                    && tools.hasEvidence(query);
            case SLOTS -> {
                String name = (String) args.get("courtName");
                boolean mentioned = plan.question().contains(name.substring(0, 2));
                yield mentioned || primary && name.equals(plan.arguments().get("courtName"));
            }
            default -> false;
        };
    }

    public String fallback() {
        if (result == null) result = invoke(new Request(plan.tool(), plan.arguments()), "RULE");
        return result;
    }

    private String invoke(Request request, String origin) {
        if (plan.blocked() || trace.count() >= LIMIT) throw new IllegalStateException("未授权的工具调用");
        var args = request.args();
        long start = System.nanoTime();
        boolean ok = false;
        try {
            String date = (String) args.get("date");
            String name = (String) args.get("courtName");
            String answer = switch (request.name()) {
                case SLOTS -> tools.queryAvailableSlots(date, name, (String) args.get("timePeriod"));
                case MINE -> tools.queryMyBookings();
                case RULES -> {
                    var hits = tools.searchCampusRules((String) args.get("query"));
                    yield hits.isEmpty() ? NO_EVIDENCE : hits.getFirst().chunk().content();
                }
                case BOOK -> tools.prepareBooking(date, name, (Integer) args.get("hour"));
                case CANCEL -> tools.prepareCancel(date, name, (Integer) args.get("hour"));
                default -> throw new IllegalStateException("未知工具");
            };
            ok = true;
            return answer;
        } finally {
            trace.record(request.name(), args, origin, start, ok);
        }
    }
}
