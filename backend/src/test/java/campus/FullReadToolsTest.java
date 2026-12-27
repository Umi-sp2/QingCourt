package campus;

import campus.agent.*;
import campus.knowledge.WeightedRuleRetriever;
import campus.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage.ToolCall;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.*;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class FullReadToolsTest {
    private final SlotPolicy policy = new SlotPolicy(Clock.fixed(Instant.parse("2030-01-01T04:00:00Z"), ZoneOffset.UTC));
    private final BookingService bookings = mock(BookingService.class);
    private final BusySchedule busy = mock(BusySchedule.class);
    private final TurnTrace trace = new TurnTrace("full");
    private final CampusTools tools;

    FullReadToolsTest() throws IOException {
        tools = new CampusTools(17, bookings, busy, policy, new WeightedRuleRetriever(3.4));
    }

    private ToolDispatcher dispatcher(String question) {
        return new ToolDispatcher(tools, TurnPlan.parse(question, "", policy), trace);
    }

    private ToolCall call(String name, Map<String, Object> args) {
        return new ToolCall(UUID.randomUUID().toString(), "function", name,
                JsonMapper.builder().build().writeValueAsString(args));
    }

    private ToolCall slots(String date, String court, String period) {
        return call(TurnPlan.SLOTS, Map.of("date", date, "courtName", court, "timePeriod", period));
    }

    @Test
    void acceptsEquivalentReadArgumentsOnlyInFullMode() {
        var calls = List.of(slots("明天", "网球", "8：00"));
        var dispatcher = dispatcher("明天网球场8点有空吗");
        assertTrue(dispatcher.modelCalls(calls, false).isEmpty());
        assertTrue(dispatcher.modelCalls(calls, true).getFirst().contains("08:00"));
        assertEquals("2030-01-02", trace.finish("OK", List.of()).toolsCalled().getFirst().arguments().get("date"));
    }

    @Test
    void combinesAvailabilityAndRewordedRulesWithinBudget() {
        var lookup = slots("2030-01-02", "网球场", "午后");
        var rule = call(TurnPlan.RULES, Map.of("query", "场馆入场核验需要什么证件"));
        var replies = dispatcher("明天下午网球场有空吗，入场带什么？").modelCalls(List.of(lookup, rule), true);
        assertEquals(2, replies.size());
        assertTrue(replies.getFirst().contains("网球场"));
        assertTrue(replies.getLast().contains("R11"));
        assertTrue(dispatcher("明天下午网球场还有空位吗，证件要求？")
                .modelCalls(List.of(rule, lookup), true).isEmpty(), "同一轮的剩余预算只够一次调用");
        verifyNoInteractions(bookings);
    }

    @Test
    void rejectsMalformedBatchBeforeAnyExecution() {
        var dispatcher = dispatcher("明天网球场有空吗");
        var valid = slots("明天", "网球场", "全天");
        for (var invalid : List.of(slots("2030-01-08", "网球场", "上午"), slots("今天", "体育馆", "下午"),
                slots("明天", "网球场", "22:00"), slots("明天", "网球场", "08:30"),
                call(TurnPlan.RULES, Map.of("query", "入场核验", "userId", 123)),
                call(TurnPlan.MINE, Map.of()), call("confirm", Map.of()),
                call(TurnPlan.RULES, Map.of("query", "图书馆借书")),
                call(TurnPlan.BOOK, Map.of("date", "2030-01-02", "courtName", "网球场", "hour", 15)))) {
            assertTrue(dispatcher.modelCalls(List.of(valid, invalid), true).isEmpty());
        }
        verifyNoInteractions(busy, bookings);
        assertNull(tools.card());
    }

    @Test
    void acceptsThreeScopedReadsWhenUserRequestsThem() {
        var dispatcher = dispatcher("查我的预约、明天网球空场和入场须知");
        var replies = dispatcher.modelCalls(List.of(call(TurnPlan.RULES, Map.of("query","入场须知")),
                slots("明天", "网球场", "全天"), call(TurnPlan.MINE, Map.of())), true);
        assertEquals(3, replies.size());
        verify(bookings).mine(17L);
        verifyNoMoreInteractions(bookings);
    }
}
