# 晴场 Java 版架构与源码导读

本页对应本机 Java 服务。浏览器通过同源会话访问 18761，演示校区按北京时间开放未来七天。

## 1. 请求经过哪些组件

```mermaid
flowchart LR
    UI["前端单页"] -->|"HTTP / SSE"| Web["Controller<br/>会话身份与参数校验"]
    Web --> Auth["AccountService"]
    Web --> Book["BookingService<br/>WaitlistService"]
    Web --> Agent["AssistantService"]
    Auth & Book --> Mapper["MyBatis-Plus Mapper"]
    Agent -->|"对话记录"| Mapper
    Mapper --> DB[("MySQL 8")]
    Web -->|"请求限流"| Cache[("Redis 可选")]
    Book -->|"七天占用缓存"| Cache
    Agent --> Model["Spring AI 模型网关"]
    Model --> Full["完整模式 ChatClient"]
    Model --> Light["轻量模型 / 规则兜底"]
    Full & Light --> Tools["ToolDispatcher<br/>CampusTools"]
    Tools -->|"查场次、生成卡片"| Book
    Tools --> Rules["RuleRetriever<br/>规章分块索引"]
```

- [RateLimitConfig](../backend/src/main/java/campus/config/RateLimitConfig.java) 默认启用。按来源和分钟计数，登录与注册共享 25 次，聊天 80 次，普通接口 4000 次。Redis 不可用时在进程内计数。
- [BusySchedule](../backend/src/main/java/campus/service/BusySchedule.java) 按七日窗口起始日期缓存已占用场次 45 秒。Redis 关闭或异常时查 MySQL。确认决策始终读数据库，缓存只供展示。
- [BookingMapper](../backend/src/main/java/campus/mapper/BookingMapper.java) 中的个人排位和候补锁定读保留显式 SQL。查询和锁的真实计划见 [性能报告](BENCHMARK.md)。

## 2. 预约确认和取消递补

```mermaid
sequenceDiagram
    actor U as 用户 A
    participant S as BookingService
    participant W as WaitlistService
    participant DB as MySQL
    participant R as BusySchedule / Redis
    U->>S: prepare 选择场次或本人预约
    S->>DB: 校验并插入 confirmation，五分钟有效
    S-->>U: 待确认卡，不占位
    U->>S: confirm 本人令牌
    S->>DB: BEGIN，按 uid + token 锁 confirmation
    alt 已经处理
        S-->>U: 返回已保存的结果，结束事务
    else 首次确认
        S->>DB: 确保 slot 存在，再 FOR UPDATE 锁场次行
        S->>DB: 重验有效期、时段、本人状态及占用
        alt 新预约或加入候补
            S->>DB: INSERT booking，状态 BOOK 或 WAIT
        else 取消正式预约
            S->>DB: 将 A 更新为 CANCEL
            S->>W: promote 复用当前事务
            W->>DB: 按 seq 锁候补队首 B，建立 SAVEPOINT
            W->>DB: 尝试将 B 更新为 BOOK
            alt 命中 user_time 唯一键冲突
                W->>DB: ROLLBACK TO SAVEPOINT，释放保存点
                W->>DB: B 改为 SKIP，保留 A 的取消
                W->>DB: 锁下一位 C，新 SAVEPOINT，更新为 BOOK 并释放保存点
            else B 递补成功
                W->>DB: 释放保存点
            end
        end
        S->>DB: 保存 confirmation.result_id，COMMIT
        opt BOOK 或 CANCEL 且启用缓存
            S->>R: afterCommit 清理当前七日缓存
        end
        S-->>U: 返回执行结果
    end
```

[BookingService](../backend/src/main/java/campus/service/BookingService.java) 的确认事务使用 READ COMMITTED。若卡片动作发生变化，拒绝旧意图。退出候补只取消自己的候补行。[WaitlistService](../backend/src/main/java/campus/service/WaitlistService.java) 在无候补时直接结束，连续冲突时逐人建立保存点。只有 user_time 冲突可跳过，其他数据库异常向上抛出。真实复现见 [PromotionRaceIT](../backend/src/test/java/campus/PromotionRaceIT.java)。

## 3. 助手如何限制工具权限

```mermaid
flowchart TD
    Q["本轮问题 + 登录态 userId"] --> Guard{"越权、参数非法或规章无依据？"}
    Guard -->|是| Stop["拒答或提示修正，不执行工具"]
    Guard -->|否| Scope["按本轮登录身份构造 CampusTools"]
    Scope --> Gateway{"模型网关"}
    Gateway -->|完整| Client["ChatClient 生成工具提案"]
    Gateway -->|轻量| Local["本机模型受限提案"]
    Gateway -->|无模型或超时| Plan["TurnPlan 规则兜底"]
    Client & Local --> Check{"ToolDispatcher 先校验整组<br/>最多 3 次、字段白名单、参数与写入意图"}
    Check -->|提案无效| Plan
    Check -->|通过| Run["执行授权工具，记录来源与耗时"]
    Plan -->|"共享预算，仅执行服务端计划"| Run
    Run -->|只读| Read["空场 / 本人预约 / 规章依据"]
    Run -->|预约或取消| Card["prepare 只写待确认记录<br/>不修改 booking"]
    Read --> SSE["SSE 答复和结构化轨迹"]
    Card -->|"独立附卡，令牌不交给模型"| SSE
    SSE --> Click{"本人点击确认？"}
    Click -->|是| Confirm["独立 confirm 接口重验并提交事务"]
    Click -->|否| Expire["不占位，到期作废"]
```

[ToolDispatcher](../backend/src/main/java/campus/agent/ToolDispatcher.java) 中的模型工具没有 userId 或 confirm 参数。完整模式允许合法的只读组合和日期、场馆、整点别名。写入仍须与服务端解析出的目标一致。模型组织回答时不再持有工具。前端只使用后端返回的卡片对象。[评测脚本](../backend/eval.mjs) 逐条对照 MySQL 预约及待确认记录。

## 4. 数据表与索引速查

| 表 | 关键字段 | 职责 |
| --- | --- | --- |
| account | id、唯一 name、pass | 账号与密码摘要。并发重名由唯一键拒绝 |
| slot | 主键 day_key、court、period_id | 同日同馆同整点共用一行锁 |
| booking | id、uid、status、seq、生成列 | 保存预约、候补、取消与跳过的历史 |
| confirmation | 主键 token、uid、target、expires、result_id | 绑定用户、写入目标、到期时间与幂等结果 |
| dialog | id、uid、question、answer | 按用户读最近 12 轮，指代参考上轮问题 |

| booking 索引 | 字段顺序 | 作用 |
| --- | --- | --- |
| cap 唯一 | day_key, court, period_id, active_flag | 每一场最多一人正式占用 |
| user_time 唯一 | uid, day_key, period_id, active_flag | 同一用户不能跨馆占用同一时段，递补也受约束 |
| slot_join 唯一 | uid, day_key, court, period_id, live_flag | 防止重复预约、重复候补和同场双重身份 |
| queue_idx | day_key, court, period_id, status, seq | 按场次和 WAIT 定位队列，用 seq 排序取队首及计算排位 |

[原始 DDL](../backend/src/main/resources/schema.sql) 中 active_flag 仅在 BOOK 时为 1，live_flag 在 BOOK 或 WAIT 时为 1，其余为 NULL。MySQL 唯一键可包含多行 NULL，取消或跳过后可再次申请。
