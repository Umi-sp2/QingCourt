package campus.agent;

import campus.dto.BookingCard;
import campus.dto.BookingRequest;
import campus.dto.BookingView;
import campus.knowledge.RuleHit;
import campus.knowledge.RuleRetriever;
import campus.service.BookingService;
import campus.service.BusySchedule;
import campus.service.SlotPolicy;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;

import java.time.LocalDate;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static campus.exception.BusinessException.require;
import static campus.service.SlotPolicy.*;

/** 每轮新建。模型只看到五个函数的输入定义和文本结果，不能设置身份或读取令牌。 */
public final class CampusTools {
    private final long userId;
    private final BookingService bookings;
    private final BusySchedule busy;
    private final SlotPolicy policy;
    private final RuleRetriever rules;
    private BookingCard card;
    private List<RuleHit> hits = List.of();
    private String cachedQuery;
    private List<RuleHit> candidates;

    public CampusTools(long userId, BookingService bookings, BusySchedule busy, SlotPolicy policy, RuleRetriever rules) {
        this.userId = userId;
        this.bookings = bookings;
        this.busy = busy;
        this.policy = policy;
        this.rules = rules;
    }

    public BookingCard card() {
        return card;
    }

    public List<RuleHit> hits() {
        return hits;
    }

    String normalizeDate(String value) {
        LocalDate today = policy.today();
        String date = switch (value) {
            case "今日", "今天" -> today.toString();
            case "明天" -> today.plusDays(1).toString();
            case "后天" -> today.plusDays(2).toString();
            default -> value;
        };
        return today.datesUntil(today.plusDays(DAYS)).anyMatch(day -> day.toString().equals(date)) ? date : null;
    }

    @Tool(description = "查询指定日期和场馆空场，timePeriod 填全天、上午、下午、晚上或 HH:00。")
    public String queryAvailableSlots(String date, String courtName, String timePeriod) {
        LocalDate day = LocalDate.parse(date);
        int courtId = COURTS.indexOf(courtName);
        LocalDate today = policy.today();
        require(courtId >= 0 && !day.isBefore(today) && day.isBefore(today.plusDays(DAYS)), "请检查日期和场馆");
        var occupied = busy.list();
        int currentHour = policy.hour();
        String free = IntStream.range(OPEN, CLOSE)
                .filter(hour -> switch (timePeriod) {
                    case "全天" -> true;
                    case "上午" -> hour < 12;
                    case "下午" -> hour >= 12 && hour < 18;
                    case "晚上" -> hour >= 18;
                    default -> "%02d:00".formatted(hour).equals(timePeriod);
                })
                .filter(hour -> !day.equals(today) || hour > currentHour)
                .filter(hour -> !occupied.contains(List.of(date, courtId, hour)))
                .mapToObj(hour -> "%02d:00".formatted(hour)).collect(Collectors.joining("、"));
        return date + " " + courtName + " " + timePeriod
                + (free.isEmpty() ? " 暂无匹配空场。" : " 可约 " + free + "。");
    }

    private List<BookingView> active() {
        LocalDate today = policy.today();
        int currentHour = policy.hour();
        return bookings.mine(userId).stream()
                .filter(row -> "BOOK".equals(row.status()) || "WAIT".equals(row.status()))
                .filter(row -> row.bookingDate().isAfter(today)
                        || row.bookingDate().equals(today) && row.periodHour() > currentHour).toList();
    }

    @Tool(description = "查询我未来七天的有效预约及候补排位。")
    public String queryMyBookings() {
        return active().stream()
                .map(row -> row.bookingDate() + " " + COURTS.get(row.courtId()) + " " + row.periodHour() + ":00 "
                        + ("BOOK".equals(row.status()) ? "已预约" : "候补第 " + row.position() + " 位"))
                .reduce((left, right) -> left + "；" + right).orElse("近期还没有预约或候补。");
    }

    // 阈值检查与工具调用共享本轮检索快照，今后接入远程向量库也只需一次请求。
    public boolean hasEvidence(String query) {
        if (!query.equals(cachedQuery)) {
            candidates = rules.topThree(query);
            cachedQuery = query;
        }
        return !candidates.isEmpty();
    }

    @Tool(description = "按用户原问题 query 检索校园场馆规章，返回前三条及相关度。")
    public List<RuleHit> searchCampusRules(String query) {
        hits = hasEvidence(query) ? candidates : List.of();
        return hits;
    }

    @Tool(description = "为指定日期、场馆和整点生成预约或候补确认卡，不提交。hour 为 24 小时制。")
    public String prepareBooking(String date, String courtName, int hour) {
        return prepare(new BookingRequest(LocalDate.parse(date), COURTS.indexOf(courtName), hour, null));
    }

    @Tool(description = "生成取消预约或退出候补确认卡，不提交。未指定的日期或场馆填空字符串，未知 hour 留空。")
    public String prepareCancel(String date, String courtName, @ToolParam(required = false) Integer hour) {
        var matches = active().stream()
                .filter(row -> date.isEmpty() || date.equals(row.bookingDate().toString()))
                .filter(row -> courtName.isEmpty() || courtName.equals(COURTS.get(row.courtId())))
                .filter(row -> hour == null || hour == -1 || hour.equals(row.periodHour())).toList();
        if (matches.isEmpty()) return "未找到匹配的本人预约或候补。";
        if (matches.size() > 1) return "匹配到多个场次，请说明要取消的日期、场馆和整点。";
        var target = matches.getFirst();
        return prepare(new BookingRequest(target.bookingDate(), target.courtId(), target.periodHour(), target.id()));
    }

    private String prepare(BookingRequest request) {
        require(card == null, "每次仅允许生成一张确认卡");
        card = bookings.prepare(userId, request);
        String action = switch (card.action()) {
            case "WAIT" -> "加入候补";
            case "QUIT" -> "退出候补";
            case "CANCEL" -> "取消预约";
            default -> "预约";
        };
        return "请核对" + action + "信息，点击确认后才会提交。";
    }
}
