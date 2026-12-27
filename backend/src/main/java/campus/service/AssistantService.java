package campus.service;

import campus.agent.*;
import campus.dto.ChatAnswer;
import campus.exception.BusinessException;
import campus.knowledge.RuleRetriever;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.function.Consumer;

@Service
public class AssistantService {
    private final DialogService dialogs;
    private final ModelGateway model;
    private final BookingService bookings;
    private final BusySchedule busy;
    private final SlotPolicy policy;
    private final RuleRetriever rules;

    public AssistantService(DialogService dialogs, ModelGateway model, BookingService bookings,
                            BusySchedule busy, SlotPolicy policy, RuleRetriever rules) {
        this.dialogs = dialogs;
        this.model = model;
        this.bookings = bookings;
        this.busy = busy;
        this.policy = policy;
        this.rules = rules;
    }

    public ChatAnswer ask(long userId, String question, Consumer<String> sink) {
        var trace = new TurnTrace(model.modeCode());
        var history = dialogs.history(userId);
        String previous = history.isEmpty() ? "" : history.getLast().question();
        var plan = TurnPlan.parse(question, previous, policy);
        if (plan.blocked()) {
            return new ChatAnswer(plan.reason(), "服务端校验", null, trace.finish(plan.stop(), List.of()));
        }
        var tools = new CampusTools(userId, bookings, busy, policy, rules);
        if (TurnPlan.RULES.equals(plan.tool()) && !tools.hasEvidence(question)) {
            return new ChatAnswer(TurnPlan.NO_EVIDENCE, "示例规章 · 无匹配依据", null,
                    trace.finish("NO_EVIDENCE", List.of()));
        }

        var dispatcher = new ToolDispatcher(tools, plan, trace);
        try {
            String answer = model.answer(question, TurnPlan.refersBack(question) && !TurnPlan.unsafe(previous) ? previous : "",
                    policy.today(), dispatcher, trace, sink);
            String source = trace.degraded() ? "规则降级" : "模型自主工具调用";
            source += tools.hits().isEmpty() ? " · 场馆服务" : " · 晴场示例规章 · " + tools.hits().getFirst().citation();
            return new ChatAnswer(answer, source, tools.card(), trace.finish("OK", tools.hits()));
        } catch (BusinessException invalid) {
            return new ChatAnswer(invalid.getMessage(), "场馆服务 · 参数校验", null,
                    trace.finish("INVALID", tools.hits()));
        }
    }
}
