package campus;

import campus.dto.BookingCard;
import campus.dto.BookingRequest;
import campus.entity.Account;
import campus.mapper.AccountMapper;
import campus.mapper.BookingMapper;
import campus.service.BookingService;
import org.apache.ibatis.executor.Executor;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

// 显式运行：从 campus 执行 .\promotion-race.ps1。只在专用实例使用远期测试日期。
class PromotionRaceIT {
    private static final LocalDate DAY = LocalDate.of(2035, 1, 6);

    @TestConfiguration
    static class TestTime {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2035-01-05T00:00:00Z"), ZoneId.of("Asia/Shanghai"));
        }
    }

    @Intercepts(@Signature(type = Executor.class, method = "update",
            args = {MappedStatement.class, Object.class}))
    static class RaceGate implements Interceptor {
        final CountDownLatch firstPromotion = new CountDownLatch(1);
        final CountDownLatch otherCourtCommitted = new CountDownLatch(1);
        volatile Thread cancellingThread;
        volatile boolean userTimeViolation;
        int changes;

        @Override
        public Object intercept(Invocation invocation) throws Throwable {
            MappedStatement statement = (MappedStatement) invocation.getArgs()[0];
            if (Thread.currentThread() != cancellingThread ||
                    !statement.getId().equals(BookingMapper.class.getName() + ".update") || ++changes != 2) {
                return invocation.proceed();
            }
            // 第一次 UPDATE 是取消 A。第二次是 B 已锁定、即将从 WAIT 转 BOOK。
            firstPromotion.countDown();
            assertTrue(otherCourtCommitted.await(5, TimeUnit.SECONDS), "另一个场馆没有及时提交");
            try {
                return invocation.proceed();
            } catch (Throwable failure) {
                Throwable root = failure;
                while (root.getCause() != null) {
                    root = root.getCause();
                }
                userTimeViolation = root.getMessage().contains("user_time");
                throw failure;
            }
        }
    }

    @Test
    void cancellationSurvivesConcurrentBookingByQueueHead() throws Exception {
        try (var context = new SpringApplicationBuilder(Campus.class, TestTime.class)
                .web(WebApplicationType.NONE)
                .run("--campus.redis-enabled=false",
                        "--spring.datasource.url=jdbc:mysql://127.0.0.1:23376/campus?connectionTimeZone=Asia/Shanghai&allowPublicKeyRetrieval=true")) {
            var service = context.getBean(BookingService.class);
            var accounts = context.getBean(AccountMapper.class);
            var bookings = context.getBean(BookingMapper.class);
            var database = context.getBean(JdbcTemplate.class);
            var gate = new RaceGate();
            context.getBean(SqlSessionFactory.class).getConfiguration().addInterceptor(gate);
            List<Long> temporary = new ArrayList<>();
            try {
                for (int index = 0; index < 3; index++) {
                    Account account = new Account();
                    account.setName("it_" + UUID.randomUUID().toString().substring(0, 16));
                    account.setPass("disabled-test-account");
                    accounts.insert(account);
                    temporary.add(account.getId());
                }
                long owner = temporary.get(0);
                long first = temporary.get(1);
                long second = temporary.get(2);
                BookingRequest original = new BookingRequest(DAY, 0, 16, null);
                String originalId = join(service, owner, original, "BOOK");
                String firstId = join(service, first, original, "WAIT");
                String secondId = join(service, second, original, "WAIT");
                BookingCard cancellation = service.prepare(owner, new BookingRequest(DAY, 0, 16, originalId));
                BookingCard competing = service.prepare(first, new BookingRequest(DAY, 1, 16, null));

                try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
                    var cancellationResult = executor.submit(() -> {
                        gate.cancellingThread = Thread.currentThread();
                        return service.confirm(owner, cancellation.token());
                    });
                    try {
                        assertTrue(gate.firstPromotion.await(5, TimeUnit.SECONDS), "未到达递补窗口");
                        assertEquals("BOOK", service.confirm(first, competing.token()).action());
                    } finally {
                        gate.otherCourtCommitted.countDown();
                    }
                    assertEquals("CANCEL", cancellationResult.get(8, TimeUnit.SECONDS).action());
                }
                assertTrue(gate.userTimeViolation, "必须实际触发 MySQL user_time 唯一键错误");
                assertEquals("CANCEL", bookings.selectById(originalId).getStatus());
                assertEquals("SKIP", bookings.selectById(firstId).getStatus());
                assertEquals("BOOK", bookings.selectById(competing.token()).getStatus());
                assertEquals("BOOK", bookings.selectById(secondId).getStatus());
                assertEquals(originalId, service.confirm(owner, cancellation.token()).id());
                System.out.println("PASS user_time collision: A=CANCEL, B=SKIP + BOOK(other court), C=BOOK");
            } finally {
                for (long userId : temporary) {
                    database.update("DELETE FROM confirmation WHERE uid=?", userId);
                    database.update("DELETE FROM booking WHERE uid=?", userId);
                    accounts.deleteById(userId);
                }
            }
        }
    }

    private String join(BookingService service, long userId, BookingRequest request, String expected) {
        var result = service.confirm(userId, service.prepare(userId, request).token());
        assertEquals(expected, result.action());
        return result.id();
    }
}
