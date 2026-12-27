# 晴场 QingCourt · 校园场馆预约与运动助手

基于 **Java 21、Spring Boot 和 Spring AI** 的校园场馆预约系统。学生可以按日期查找空场、预约或加入候补，也可以用自然语言查询规章和准备预约。助手生成确认卡，用户确认后系统才会变更预约。

[快速启动](#快速启动) · [架构与事务时序](docs/ARCHITECTURE.md) · [并发压测与 SQL 执行计划](docs/BENCHMARK.md) · [助手评测数据](backend/evaluation.json)

![晴场预约页，左侧选择日期、场馆和时段，右侧运动助手查询空场并生成待确认预约卡](docs/qingcourt.png)

## 核心设计

- **并发预约**。MySQL 生成列和三个唯一索引分别限制场次容量、跨馆时间冲突和重复候补。确认记录保存执行结果，同一请求重试时返回原结果。
- **候补递补**。取消预约会触发队首递补。若队首刚在另一场馆约了同一时段，事务只回滚到保存点，标记冲突并继续尝试下一位。原用户的取消仍能提交。
- **助手权限**。五个工具按当前登录会话绑定身份，每轮最多调用三次。模型不能调用确认接口，也拿不到确认令牌。工具调用和规则降级分别记录。

## 快速启动

### Windows 本机

脚本使用 JDK 21 和 MySQL Server 8.0 自带的程序。请先核对本机的安装路径。

- [start.ps1](start.ps1) 使用 `$HOME\.jdks\temurin-21`。
- [database.ps1](database.ps1) 使用 `C:\Program Files\MySQL\MySQL Server 8.0\bin\mysqld.exe`。

在仓库根目录的 PowerShell 中运行以下命令。首次启动会创建独立的演示数据库，并通过 Maven Wrapper 打包应用。没有模型文件时可直接使用规则模式。

```powershell
.\start.ps1
```

打开 [本机预约页](http://127.0.0.1:18761/)，点击「第一次使用，注册账号」。使用测试账号即可，场地和规章均为演示数据。

- **体验助手**。先问「明天下午网球场还有空位吗？」，再输入「预约明天网球场 15:00」。确认卡有效期为 5 分钟，未确认不占位。
- **验证递补**。分别在普通窗口和隐私窗口注册两个账号。A 预约，B 在同一场次加入候补。A 取消后，B 刷新「我的预约」即可查看递补结果。

本机模式的专用端口是 18761（Web）、18591（模型）和 23376（MySQL），均只监听回环地址。启动脚本使用用户目录下的 .jdks/temurin-21、已有 MySQL Server 8.0 的程序和 runtime 内的单独数据文件，不修改 Windows MySQL 服务。应用密码在 runtime/db.pass，整个 runtime 目录只留在本机，不要提交或发送。

修改源码后，在仓库根目录执行以下命令重新构建。stop-app.ps1 只会停止此项目的 Java 和模型实例，独立数据库继续运行。

```powershell
.\stop-app.ps1
$env:JAVA_HOME="$HOME\.jdks\temurin-21"
Set-Location backend
.\mvnw.cmd -ntp package
Set-Location ..
.\start.ps1
```

本机轻量模式使用 [Qwen 模型](https://huggingface.co/Qwen/Qwen3-0.6B-GGUF) 和 [llama.cpp Windows CPU 运行包](https://github.com/ggml-org/llama.cpp/releases/tag/b13728)，分别为 runtime/qwen.gguf 和 runtime/llama/llama-server.exe。仓库不包含模型、推理程序和数据库数据。模型校验值为 9465e63a22add5354d9bb4b99e90117043c7124007664907259bd16d043bb031，运行包校验值为 3e924e1cdf2bbcd260e8e3083f9f16cffe32e405c8a1c4cbbb6e6231cf2df139（SHA-256）。

### Docker Compose（可选）

容器方案使用 MySQL 8.4 和 Redis 7。先在本地 `.env` 中设置随机 `DB_PASS`，再执行 `docker compose up -d --build`，访问 [容器预约页](http://127.0.0.1:18763/)。本仓库的实测数据来自 Windows 本机模式，容器方案尚未实测。

Compose 已启用 Redis。本机默认直接查库，如需接入可在启动前设置 REDIS_ENABLED=true 和 REDIS_HOST。BusySchedule 按北京时间起始日期缓存七天已占用场次，TTL 为 45 秒。写入或取消完成后通过 afterCommit 清理缓存，Redis 不可用时回退到应用内限流和 MySQL 查询。规章只在启动时加载。默认容器不连接模型。若另有容器能访问的 OpenAI 兼容服务，设置 MODEL_BASE（含 /v1）、MODEL_NAME 和 MODEL_KEY 后，使用 docker compose -f compose.yaml -f compose-model.yaml up -d --build。使用外部服务前确认数据可发送给相应服务商。

## 源码导读

| 关注点 | 入口 |
| --- | --- |
| 场馆选择、确认卡与 SSE | [单页前端](backend/src/main/resources/static/index.html) |
| 注册、会话与接口路由 | [controller](backend/src/main/java/campus/controller/) |
| 生成列与唯一约束 | [schema.sql](backend/src/main/resources/schema.sql) |
| 预约确认、取消与自动递补 | [BookingService](backend/src/main/java/campus/service/BookingService.java) · [WaitlistService](backend/src/main/java/campus/service/WaitlistService.java) |
| 模型调用和参数校验 | [ModelGateway](backend/src/main/java/campus/service/ModelGateway.java) · [ToolDispatcher](backend/src/main/java/campus/agent/ToolDispatcher.java) |
| 结构化规章检索 | [示例规章](backend/src/main/resources/rules.md) · [WeightedRuleRetriever](backend/src/main/java/campus/knowledge/WeightedRuleRetriever.java) |

### 场馆预约与候补调度

项目使用 Spring Boot 4.1.4、MyBatis-Plus 和 MySQL 8。四类场馆各有一个可独占场地，按北京时间开放含今天在内的七天，每天 08:00–22:00，所有场馆共用整点时段。

确认事务先锁定确认记录，再锁定场次行。取消正式预约时，系统按入队顺序锁定候补队首。只有 `user_time` 唯一键冲突允许回滚到保存点并跳过队首，其他唯一键冲突仍会中止事务。详见[事务时序图与索引设计](docs/ARCHITECTURE.md)。

### 智能运动助手

Java 版使用 Spring AI 2.0.4。登录身份由会话提供，每轮创建一个 CampusTools，只暴露查空场、查本人预约、规章检索、生成预约卡和生成取消卡五个函数。单轮至多执行 3 次，预先校验整组参数，写操作需与用户原意一致。模型只收到文本结果，确认令牌由服务端在 SSE 末帧单独发送。对话存入 MySQL，显示最近 12 轮，指代只参考上一轮问题。

- 轻量模式默认连接本机 CPU 的 Qwen3-0.6B-Q8_0。小模型只能提出一次工具调用，参数不符或超时则由服务端处理。回答使用工具原文，单条 SSE 增量送达。缺少模型文件时使用纯规则模式。
- 完整模式在启动进程前设置 MODEL_BASE（含 /v1）、MODEL_KEY、MODEL_NAME 和 CAMPUS_AGENT_MODE=full。外部地址和密钥同时存在时 auto 也会选择完整模式。外部模型需支持 OpenAI 兼容的函数调用和流式输出，问题、必要的上一轮问题和工具文本会发给服务商。请使用私有环境变量传入密钥。ChatClient 先收集模型选择的工具和参数，经服务端校验后执行。第二次请求不开放工具，按上游增量实时转发自然语言回复。中断时使用已取得的业务结果，不重复生成卡片。
- 启动时从 rules.md 切分 24 条示例规章。WeightedRuleRetriever 对中文二元词项按文档频率、标题、关键词和正文加权，保留至多 3 个候选。第一名低于 campus.rules.threshold（默认 3.4）则拒答。回答引用首条真实标题，末帧 trace.hits 返回候选编号、标题和分数。可通过 RuleRetriever 接入其他实现，未部署向量库。
- 末帧 trace 包含模式、状态、工具名称、实参、来源、耗时、降级原因和上游返回的用量。MODEL 表示模型提出并通过校验，RULE 表示规则调用。后端日志不记录提问、工具实参和令牌。

## 可复现的验证

本机 Java 服务运行时，Node 24 下按需执行以下脚本。这些脚本只使用本机演示实例，创建临时账号并留下已取消的测试历史。请勿对生产库运行。注册限流为每分钟每来源 25 次，短时间重复运行时注意间隔。

```powershell
$env:JAVA_HOME="$HOME\.jdks\temurin-21"
Push-Location backend
.\mvnw.cmd test
Pop-Location
.\promotion-race.ps1
node backend/stream-check.mjs
node backend/check.mjs
node backend/race.mjs
node backend/bench.mjs
node backend/eval.mjs
```

- JUnit 5.14.4 默认执行 39 个用例，分别覆盖时段边界、MVC 异常响应、保存点、Redis 缓存、注册冲突和助手工具边界。完整模式只读工具组合、参数归一化、非法字段和预算都有回归用例。模型协议用本地模拟 OpenAI 服务验证，首段被接收后模拟端才发送下一段。500 映射测试故意触发空指针与数据库异常，日志中应有完整堆栈。
- promotion-race.ps1 独立执行 1 个 MySQL 并发测试，使用本项目的 23376 实例。测试专用时钟固定在 2035 年，避免占用当前开放日期。MyBatis 测试拦截器在 A 取消后、B 递补前暂停事务，让 B 在另一场馆完成预约，然后验证锁等待窗口内的真实唯一键异常和 A、B、C 的最终状态。三个测试账号及其记录会自动清理。
- stream-check 使用逐字节 UTF-8 数据和模拟 DOM，检查流式回复的气泡与文本节点身份、文本内容、引用和卡片。
- check 覆盖 100 次并发重复确认、10 次并发重复取消、身份归属、冲突、候补递补、重约、会话和助手确认。
- race 通过 12 个独立账号争抢同一场次，实测仅一个成功，另外 11 个收到场次变化提示。同一账号同时确认两个场馆只成功一次。候补队首的 EXPLAIN 实测命中 queue_idx。以上是正确性检查，不代表生产吞吐量。
- bench 使用 12 个临时账号，另启 18764 的压测进程，退出时自动清理本轮压测数据。仅压测进程关闭限流。使用 `node backend/bench.mjs --limits` 单独测试默认限流。避免同其他验证脚本同时运行。详细复现条件见 [压测报告](docs/BENCHMARK.md)。
- eval 共 50 条计分样本，分为 15 条规章、10 条查询、10 条写卡、5 条权限、5 条域外和 5 条非法参数。另有 5 轮上下文准备，不计入分母。脚本用本机 MySQL 客户端（路径可通过 MYSQL_BIN 指定）只读比对随机测试账号的预约行、待确认记录和卡片参数。取消用的真实预约在 finally 中清理。数据库读取和上下文准备不计入耗时。
- backend/evaluation.json 的 groups 给出各组指标和单项断言。summary 使用 50 条为总分母，eligible 另列进入工具处理的样本。modelToolTrigger 统计实际调用模型所选工具的轮次，modelSuccess 要求通过且没有降级。权限、无依据和参数拦截单列。P50、P95 按 HTTP 请求至 SSE 末帧的耗时取最近秩。此测试只衡量当前演示集的端到端行为。

### 外部模型评测

先启动本机数据库并打包最新 Java 服务。仅在当前 PowerShell 会话内为 MODEL_BASE、MODEL_KEY、MODEL_NAME 设置环境变量。MODEL_BASE 使用兼容 Chat Completions 的 HTTPS 基址（含 /v1），密钥请用私有环境变量注入。确认测试问题与工具结果允许发送给所选服务商，调用会产生模型费用。

执行 `./eval-full.ps1`。入口只在独立子进程中启用 CAMPUS_AGENT_MODE=full，监听 127.0.0.1:18765。脚本调用 `node backend/eval.mjs --full` 并核对轨迹模式，结束后停止本次进程。结果写到 backend/evaluation-full.json，保留原轻量报告。未配置密钥时直接退出。脚本不会把模型密钥写入参数、日志或报告。

TTFT 从发起请求计到首次解码出非空 SSE delta，包含规划、工具调用与网络等待。轻量模式的一次性工具摘录通常让 TTFT 接近完整耗时。延迟只统计 50 条计分样本。totalPromptTokens 和 totalCompletionTokens 汇总包含 5 轮前置对话在内的所有上游已报告用量，缺失不补零。某一类用量若全部缺失，该字段为 null。usageReportedTurns 是同时返回两项用量的轮数。

### 本机轻量模式实测

2026-12-27，本机 Qwen3-0.6B 运行 [50 条计分样本](backend/evaluation.json)，另有 5 轮上下文准备。完整响应 P50 为 2,267 ms、P95 为 4,192 ms。TTFT P50 为 2,266 ms、P95 为 4,191 ms。55 轮中 40 轮返回用量，共报告 31,097 个输入 Token 和 2,089 个输出 Token。

| 分组 | 端到端通过 | 模型自主调用通过 | 规则降级 | 前置拦截 |
| --- | ---: | ---: | ---: | ---: |
| 规章知识 | 15/15 | 0 | 15 | 0 |
| 单工具查询 | 10/10 | 7 | 3 | 0 |
| 写操作与指代 | 10/10 | 3 | 7 | 0 |
| 权限、域外、非法输入 | 各 5/5 | 0 | 0 | 15 |

规章 Recall@3 和引用命中率均为 15/15。本轮所有规章回答都由规则检索兜底。单工具选择、参数正确各 10/10。10 条写卡的参数与待确认记录一致，预约表保持不变。35 条进入工具流程，模型自主调用成功 10 条（28.57%），25 条因工具提案不符合约束而降级（71.43%）。按全部 50 条计算，模型工具触发率为 20%，降级率为 50%。完整模式仅在本机模拟接口及单元测试中验证，未对外部模型评分。

如果要面向全校开放，需另行接入实名身份、真实场地和规章，处理账号恢复、访问权限、日志与数据留存、备份、监控及压力测试。
