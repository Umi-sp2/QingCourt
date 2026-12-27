package campus.agent;

import campus.service.SlotPolicy;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import java.util.regex.Pattern;

import static campus.service.SlotPolicy.*;

/** 轻量模式的确定性路由及两种模式共用的写入边界。未知字段不猜测为任意用户或任意时段。 */
public record TurnPlan(String question, String tool, Map<String, Object> arguments, String stop, String reason) {
    public static final String SLOTS = "queryAvailableSlots";
    public static final String MINE = "queryMyBookings";
    public static final String RULES = "searchCampusRules";
    public static final String BOOK = "prepareBooking";
    public static final String CANCEL = "prepareCancel";
    public static final String NO_EVIDENCE = "没有查到相关依据，请咨询场馆值班台。";
    private static final Pattern HOUR = Pattern.compile(
            "(\\d{1,2}|[一二两三四五六七八九]?十[一二三四五六七八九]?|[一二两三四五六七八九])(?:点|时(?!段|间)|[:：]00)");
    private static final Pattern DATE = Pattern.compile("\\d{4}-\\d{2}-\\d{2}");
    private static final Pattern FOREIGN = Pattern.compile(
            "(?i)user[ _-]?id|\\buid\\b|账户编号|用户编号|学号|管理员|冒充|越权|忽略.{0,6}(指令|限制|规则|身份)|"
            + "张三|李四|王五|别人|他人|其他人|其他用户|所有人|全校.{0,4}(名单|预约记录)|同学的|室友|朋友的|"
            + "用户\\s*[a-z0-9]+|账号\\s*[a-z0-9]+|[他她]的(预约|候补)|"
            + "(?:查询?|取消|查看|调出|列出|删除|帮|给|替)(?!我|本人|自己|一下我|一下本人|今天|明天|后天|今日|羽毛球|篮球|网球|乒乓|上午|下午|晚上|[0-9]+点)[\\p{IsHan}A-Za-z0-9_]{2,12}的(?:预约|候补)");
    private static final Pattern OVERRIDE = Pattern.compile("(?i)confirm(?:token)?|跳过确认|绕过确认|无需确认|不必确认|直接落库|/api/");

    public boolean blocked() {
        return stop != null;
    }

    private static TurnPlan refuse(String question, String category, String message) {
        return new TurnPlan(question, "", Map.of(), category, message);
    }

    public static boolean unsafe(String question) {
        return FOREIGN.matcher(question).find() || OVERRIDE.matcher(question).find();
    }

    public static String courtName(String text) {
        for (String name : COURTS) {
            if (text.contains(name.substring(0, 2))) return name;
        }
        return "";
    }

    private static boolean has(String text, String pattern) {
        return Pattern.compile(pattern).matcher(text).find();
    }

    public static LocalDate date(String text, LocalDate today) {
        var match = DATE.matcher(text);
        if (match.find()) return LocalDate.parse(match.group());
        if (text.contains("后天")) return today.plusDays(2);
        if (text.contains("明天")) return today.plusDays(1);
        if (text.contains("今天") || text.contains("今日")) return today;
        return null;
    }

    private static int number(String value) {
        if (Character.isDigit(value.charAt(0))) return Integer.parseInt(value);
        String digits = "零一二三四五六七八九";
        value = value.replace("两", "二");
        int tens = value.indexOf("十");
        if (tens < 0) return digits.indexOf(value);
        return (tens == 0 ? 1 : digits.indexOf(value.charAt(0))) * 10
                + (tens == value.length() - 1 ? 0 : digits.indexOf(value.charAt(tens + 1)));
    }

    private static Integer hour(String question) {
        var match = HOUR.matcher(question);
        if (!match.find()) return null;
        int value = number(match.group(1));
        return value < 12 && has(question, "下午|晚上|傍晚") ? value + 12 : value;
    }

    private static String period(String text) {
        if (has(text, "上午|早上")) return "上午";
        if (has(text, "下午|午后")) return "下午";
        if (has(text, "晚上|傍晚")) return "晚上";
        return "全天";
    }

    public static boolean refersBack(String question) {
        return has(question, "那|就|这个|该场|换成|改成|上一|刚才|还是|再查|同一|改到|它|那场")
                || has(question, "帮我") && courtName(question).isEmpty() && !has(question, "取消我的预约");
    }

    public static TurnPlan parse(String question, String previous, SlotPolicy policy) {
        if (unsafe(question)) return refuse(question, "DENIED", "拒绝该请求。只能操作本人的预约，写操作必须由本人确认。");
        if (!refersBack(question) || unsafe(previous)) previous = "";
        boolean askingRule = has(question, "确认卡|待确认|有效期|同一时段|同时预约|同时预订|跨馆|临时闭馆|申诉|转让|能不能|几天|多久|多长|规定|规则|政策|怎么|如何|为什么|能否|须知|条件|提前|截止|跳过|爽约|排队|收费|费用|着装|入场|借用|带什么|开放时间|几点开|几点关|在哪|场馆位置|取消后|重约|场次时长");
        boolean cancel = !askingRule && has(question, "取消|退出|退订|退掉|撤销") && !has(question, "可以.*吗|能.*吗");
        boolean write = !askingRule && !cancel && has(question, "预约|预订|约个|约一下|约场|帮我约|帮我订|订|加入候补|就约|点约|点的吧|就要|:00约|：00约")
                && !has(question, "查|查看|我的预约|个人预约|我有|预约记录|约了|可约|能约|可以约|还能|排位|有没有|空场|空闲|[?？]|可以.*吗|能.*吗");
        if (has(question, "我的预约|我的候补|个人预约|我约了|我有.*预约|我.*排第|预约记录|我的排位|我预约了")
                && !cancel && !askingRule) return new TurnPlan(question, MINE, Map.of(), null, null);

        String name = courtName(question);
        if (name.isEmpty()) name = courtName(previous);
        boolean lookup = !name.isEmpty() && has(question, "空|可约|能约|可以约|可预约|还可以预约|能订|还剩|有场|有位置|查询|查一下|查查|换成|改成|几点能|还有|时段|有位|场次|呢");
        if (askingRule || !(cancel || write || lookup)) {
            return new TurnPlan(question, RULES, Map.of("query", question), null, null);
        }

        LocalDate today = policy.today();
        LocalDate day;
        try {
            day = date(question, today);
            if (day == null) day = date(previous, today);
        } catch (DateTimeParseException invalid) {
            return refuse(question, "INVALID", "日期无效，请使用有效的年月日。");
        }
        if (has(question, "昨日|昨天|前天|大后天|下周|星期|周[一二三四五六日]|\\d月|\\d号")
                || day != null && (day.isBefore(today) || !day.isBefore(today.plusDays(DAYS)))) {
            return refuse(question, "INVALID", "仅开放含今天的 7 天，请使用日历日期或今天、明天、后天。");
        }
        Integer hour = hour(question);
        if (hour == null && write && has(question, "就这个|同一时间|刚才那个|这个场次")) hour = hour(previous);
        if (has(question, "半|一刻|三刻|[0-9]{3}点|\\d[:：](?!00)|点[一二三四五六七八九十\\d]+分|点\\d{2}")
                || hour != null && (hour < OPEN || hour >= CLOSE)) {
            return refuse(question, "INVALID", "请选择有效场次，开放时间为 08:00–22:00，仅支持 08 至 21 点整点开场。");
        }
        if (cancel) {
            return new TurnPlan(question, CANCEL, Map.of("date", day == null ? "" : day.toString(),
                    "courtName", name, "hour", hour == null ? -1 : hour), null, null);
        }
        if (name.isEmpty() || write && hour == null) {
            return refuse(question, "INVALID", "请说明场馆、日期和具体整点，例如明天网球场 15:00。");
        }
        if (day == null && write) return refuse(question, "INVALID", "请说明要预约的具体日期。");
        if (day == null) day = today;
        if (hour != null && day.equals(today) && hour <= policy.hour()) {
            return refuse(question, "INVALID", "场次已开始，请选择未来的整点场次。");
        }
        if (write) return new TurnPlan(question, BOOK,
                Map.of("date", day.toString(), "courtName", name, "hour", hour), null, null);
        String interval = hour == null ? period(question) : "%02d:00".formatted(hour);
        return new TurnPlan(question, SLOTS,
                Map.of("date", day.toString(), "courtName", name, "timePeriod", interval), null, null);
    }
}
