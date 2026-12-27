// Node 24，无 npm 依赖。仅用于本机 23376 的 campus 演示库。
import assert from "node:assert/strict";
import { execFileSync, spawn } from "node:child_process";
import { randomUUID } from "node:crypto";
import { readFileSync, writeFileSync, existsSync } from "node:fs";
import { Agent, request } from "node:http";
import { createConnection } from "node:net";
import { once } from "node:events";
import { homedir, cpus, totalmem, release, platform } from "node:os";
import { resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout as sleep } from "node:timers/promises";

const root = fileURLToPath(new URL("../", import.meta.url));
const host = "127.0.0.1",
  port = 18764;
const limited = process.argv.includes("--limits");
const run = randomUUID().replaceAll("-", "").slice(0, 14);
const accounts = Array.from({ length: 12 }, (_, index) => ({
  name: "bm_" + run + "_" + index,
  password: randomUUID(),
}));
const names = accounts.map((user) => "'" + user.name + "'").join(",");
const owners = "(SELECT id FROM account WHERE name IN (" + names + "))";
const password = readFileSync(resolve(root, "runtime/db.pass"), "utf8").trim();
const java = resolve(
  process.env.JAVA_HOME || resolve(homedir(), ".jdks/temurin-21"),
  "bin/java.exe",
);
const mysql =
  process.env.MYSQL_BIN ||
  "C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe";
const jar = resolve(root, "backend/target/campus-1.0.0.jar");
const agent = new Agent({
  keepAlive: true,
  maxSockets: 200,
  maxFreeSockets: 200,
});
const report = {
  startedAt: new Date().toISOString(),
  environment: {
    cpu: cpus()[0].model.trim(),
    logicalCpus: cpus().length,
    memoryGiB: +(totalmem() / 2 ** 30).toFixed(2),
    os: platform() + " " + release(),
    node: process.version,
    port,
    mysqlPort: 23376,
    rateLimitEnabled: limited,
    clients: accounts.length,
    heapLimitMiB: 512,
  },
  read: [],
  writes: {},
  plans: {},
  verification: {},
};
let child,
  interrupted = false;
const sessions = new Map();
const createdSlots = [];
const round = (value) => Math.round(value * 1000) / 1000;
process.once("SIGINT", () => {
  interrupted = true;
});
process.once("SIGTERM", () => {
  interrupted = true;
});

function sql(query) {
  return execFileSync(
    mysql,
    [
      "--no-defaults",
      "--batch",
      "--skip-column-names",
      "--raw",
      "-h" + host,
      "-P23376",
      "-ucampus",
      "campus",
    ],
    {
      encoding: "utf8",
      windowsHide: true,
      timeout: 20000,
      input: "SET SESSION innodb_lock_wait_timeout=5;\n" + query,
      env: { ...process.env, MYSQL_PWD: password },
    },
  )
    .trim()
    .replaceAll("\r", "");
}

// 单独统计响应状态。HTTP 时延含请求序列化、返回正文接收及 JSON 解析。
function api(user, path, payload) {
  const start = performance.now();
  const data = payload ? JSON.stringify(payload) : null;
  return new Promise((resolveRequest) => {
    const finish = (status, body) =>
      resolveRequest({ status, body, ms: round(performance.now() - start) });
    const req = request(
      {
        host,
        port,
        agent,
        path: "/api/" + path,
        method: data ? "POST" : "GET",
        headers: {
          Cookie: sessions.get(user) || "",
          "Content-Type": "application/json",
        },
      },
      (response) => {
        const cookie = response.headers["set-cookie"]?.[0];
        if (cookie) sessions.set(user, cookie.split(";")[0]);
        let raw = "";
        response.setEncoding("utf8");
        response.on("data", (chunk) => {
          raw += chunk;
        });
        response.on("error", () => finish(0));
        response.on("end", () => {
          try {
            const body = JSON.parse(raw);
            if (
              path === "state" &&
              response.statusCode === 200 &&
              (body.name !== user.name ||
                !Array.isArray(body.busy) ||
                !Array.isArray(body.mine))
            )
              return finish(0);
            finish(response.statusCode, body);
          } catch {
            finish(response.statusCode === 200 ? 0 : response.statusCode);
          }
        });
      },
    );
    req.on("error", () => finish(0));
    req.setTimeout(15000, () => req.destroy());
    req.end(data);
  });
}

function ok(result) {
  if (result.status !== 200)
    throw Error("Expected HTTP 200, got " + result.status);
  return result.body;
}

function redisCommand(commands) {
  return new Promise((resolveResult) => {
    const socket = createConnection(6379, host);
    let data = "";
    const finish = (value) => {
      socket.destroy();
      resolveResult(value);
    };
    socket.on("error", () => finish(null));
    socket.setTimeout(1000, () => finish(null));
    socket.on("connect", () => socket.write(commands.join("\r\n") + "\r\n"));
    socket.on("data", (chunk) => {
      data += chunk;
      if (data.split("\r\n").length > commands.length) finish(data.trim());
    });
  });
}

async function stop() {
  agent.destroy();
  if (
    child &&
    child.exitCode === null &&
    child.signalCode === null &&
    child.pid
  ) {
    const closed = once(child, "close");
    child.kill();
    await closed;
  }
  child = undefined;
  sessions.clear();
}

async function launch(redis, reuse = false) {
  // 独立端口和连接池。日常服务不重启，限流开关只传给本轮子进程。
  const env = {
    ...process.env,
    DB_PASS: password,
    DB_HOST: host,
    DB_PORT: "23376",
    MODEL_BASE: "",
    MODEL_KEY: "",
    CAMPUS_AGENT_MODE: "auto",
    REDIS_HOST: host,
  };
  child = spawn(
    java,
    [
      "-Djdk.net.unixdomain.tmpdir=" + resolve(root, "runtime"),
      "-Xmx512m",
      "-jar",
      jar,
      "--server.address=" + host,
      "--server.port=" + port,
      "--spring.sql.init.mode=never",
      "--campus.rate-limit-enabled=" + limited,
      "--campus.redis-enabled=" + redis,
      "--spring.data.redis.database=15",
      "--spring.data.redis.port=6379",
    ],
    { cwd: root, env, windowsHide: true, stdio: ["ignore", "pipe", "ignore"] },
  );
  let started = false,
    failure;
  child.on("error", (error) => {
    failure = error;
  });
  child.stdout.setEncoding("utf8");
  child.stdout.on("data", (text) => {
    if (text.includes("Started Campus")) started = true;
  });
  for (let attempt = 0; !started && attempt < 240; attempt++) {
    if (failure || child.exitCode !== null || interrupted)
      throw Error("独立压测实例启动失败，请检查 18764 端口及数据库");
    await sleep(250);
  }
  assert.ok(started, "压测服务启动超时");
  for (const user of accounts)
    ok(await api(user, redis || reuse ? "login" : "register", user));
}

function stats(samples) {
  // 原始样本每项为 [HTTP 状态码, 毫秒]，0 表示连接、解析或响应校验失败。
  const count = (status) =>
    samples.filter((sample) => sample[0] === status).length;
  const success = count(200),
    conflicts = count(409),
    throttled = count(429);
  const errors = samples.length - success - conflicts - throttled;
  const times = samples
    .filter(([code]) => code === 200 || code === 409)
    .map(([, ms]) => ms)
    .sort((a, b) => a - b);
  const p = (fraction) => times[Math.ceil(times.length * fraction) - 1] ?? null;
  return {
    count: samples.length,
    success,
    conflicts,
    throttled,
    errors,
    errorRate: errors / samples.length,
    p50Ms: p(0.5),
    p95Ms: p(0.95),
    p99Ms: p(0.99),
  };
}

async function readPhase(concurrency, durationMs, max = Infinity) {
  const samples = [];
  let issued = 0;
  const start = performance.now();
  await Promise.all(
    Array.from({ length: concurrency }, async (_, index) => {
      const user = accounts[index % accounts.length];
      while (
        !interrupted &&
        performance.now() - start < durationMs &&
        issued++ < max
      ) {
        const { status, ms } = await api(user, "state");
        samples.push([status, ms]);
      }
    }),
  );
  const elapsedMs = round(performance.now() - start);
  const summary = stats(samples);
  return {
    concurrency,
    elapsedMs,
    successQps: round((summary.success * 1000) / elapsedMs),
    ...summary,
    samples,
  };
}

async function gradient(redis) {
  for (const concurrency of [50, 100, 200]) {
    const warmup = await readPhase(concurrency, 1500);
    assert.equal(warmup.success, warmup.count);
    const phase = await readPhase(concurrency, 6000);
    report.read.push({ redis, warmupRequests: warmup.count, ...phase });
    const { samples, ...summary } = phase;
    console.log("READ", redis ? "Redis" : "MySQL", JSON.stringify(summary));
    assert.ok(
      !interrupted &&
        phase.success === phase.count &&
        phase.count >= concurrency,
    );
    if (redis)
      assert.equal(
        await redisCommand([
          "SELECT 15",
          "EXISTS qing:busy:7d:" + report.days[0],
        ]),
        "+OK\r\n:1",
      );
  }
}

// 优先复用已存在且无有效预约的场次锁行。仅回收本轮明确创建且无其他记录引用的行。
function chooseSlots(days) {
  const rows = sql(`SELECT s.day_key,s.period_id,s.court FROM slot s
    WHERE s.day_key BETWEEN '${days[1]}' AND '${days[6]}'
    AND NOT EXISTS(SELECT 1 FROM booking b WHERE b.day_key=s.day_key AND b.period_id=s.period_id
      AND b.court=s.court AND b.live_flag=1) ORDER BY s.day_key DESC,s.period_id,s.court`);
  const slots = rows
    .split("\n")
    .filter(Boolean)
    .map((row) => {
      const [day, h, c] = row.split("\t");
      return { day, h: Number(h), c: Number(c) };
    });
  for (const slot of slots) {
    const other = slots.find(
      (next) => next.day === slot.day && next.h === slot.h && next.c !== slot.c,
    );
    if (other) return [slot, other];
  }
  for (const day of days.slice(1).reverse()) {
    for (const h of [20, 19, 18, 17]) {
      const where =
        "day_key='" + day + "' AND period_id=" + h + " AND court IN (0,1)";
      if (sql("SELECT COUNT(*) FROM slot WHERE " + where) !== "0") continue;
      sql(
        `INSERT INTO slot(day_key,court,period_id) VALUES ('${day}',0,${h}),('${day}',1,${h})`,
      );
      createdSlots.push(where);
      return [0, 1].map((c) => ({ day, h, c }));
    }
  }
  throw Error("没有可用的测试场次");
}

function explain(slot) {
  const [from, to] = [report.days[0], report.days[6]];
  const filter = `day_key='${slot.day}' AND court=${slot.c} AND period_id=${slot.h}`;
  const waiting = Number(
    sql(`SELECT uid FROM booking WHERE ${filter} AND status='WAIT' AND uid IN ${owners}
    ORDER BY seq DESC LIMIT 1`),
  );
  assert.ok(waiting);
  const owner = Number(
    sql(
      `SELECT uid FROM booking WHERE ${filter} AND status='BOOK' AND uid IN ${owners}`,
    ),
  );
  assert.ok(owner);
  const queries = {
    busy: `SELECT day_key,court,period_id FROM booking WHERE day_key BETWEEN '${from}' AND '${to}' AND active_flag=1`,
    personalSchedule: `SELECT current_order.id, current_order.day_key AS booking_date,
      current_order.court AS court_id, current_order.period_id AS period_hour, current_order.status,
      IF(current_order.status='WAIT', (SELECT COUNT(*) FROM booking waiting
        WHERE waiting.day_key=current_order.day_key AND waiting.court=current_order.court
          AND waiting.period_id=current_order.period_id AND waiting.status='WAIT'
          AND waiting.seq <= current_order.seq), 0) AS position
      FROM booking current_order WHERE current_order.uid=${waiting}
        AND current_order.day_key BETWEEN '${from}' AND '${to}'
      ORDER BY current_order.day_key,current_order.period_id,current_order.seq DESC`,
    lockFirstWaiting: `SELECT id,uid AS user_id FROM booking WHERE ${filter} AND status='WAIT' ORDER BY seq LIMIT 1 FOR UPDATE`,
    decideOwn: `SELECT id,uid,day_key,court,period_id,status,seq,active_flag,live_flag FROM booking
      WHERE uid=${owner} AND ${filter} AND live_flag=1`,
    decideConflict: `SELECT COUNT(*) FROM booking WHERE uid=${owner} AND day_key='${slot.day}' AND period_id=${slot.h} AND active_flag=1`,
    decideOccupied: `SELECT COUNT(*) FROM booking WHERE ${filter} AND active_flag=1`,
  };
  report.planRows = Number(sql("SELECT COUNT(*) FROM booking"));
  for (const [name, query] of Object.entries(queries)) {
    // ANALYZE 确实执行 SELECT FOR UPDATE，读取完立即释放锁。
    const tree = sql(
      "START TRANSACTION; EXPLAIN ANALYZE " + query + "; ROLLBACK;",
    );
    const tabular = sql("EXPLAIN " + query)
      .split("\n")
      .map((line) => {
        const fields = line.split("\t");
        return {
          table: fields[2],
          type: fields[4],
          key: fields[6],
          estimatedRows: fields[9],
          extra: fields[11],
        };
      });
    report.plans[name] = { query, tree, tabular };
    console.log(
      name,
      tabular.map((row) => row.key).join(", "),
      tree.split("\n")[0],
    );
  }
}

const groups = new Map();
async function sample(group, user, endpoint, data) {
  const response = await api(user, endpoint, data);
  if (!groups.has(group)) groups.set(group, []);
  groups.get(group).push([response.status, response.ms]);
  return response;
}

function audit(slot, expectedWait) {
  const filter = `day_key='${slot.day}' AND court=${slot.c} AND period_id=${slot.h}`;
  const rows = sql(`SELECT
    (SELECT COUNT(*) FROM (SELECT day_key,court,period_id FROM booking WHERE active_flag=1
      GROUP BY day_key,court,period_id HAVING COUNT(*)>1) oversold),
    (SELECT COUNT(*) FROM (SELECT uid,day_key,period_id FROM booking WHERE active_flag=1
      GROUP BY uid,day_key,period_id HAVING COUNT(*)>1) overlapping),
    (SELECT COUNT(*) FROM booking WHERE ${filter} AND status='BOOK' AND uid IN ${owners}),
    (SELECT COUNT(*) FROM booking WHERE ${filter} AND status='WAIT' AND uid IN ${owners}),
    (SELECT COUNT(*) FROM booking WHERE ${filter} AND live_flag=1 AND uid NOT IN ${owners})`);
  const [oversold, conflicts, booked, waiting, outsiders] = rows
    .split("\t")
    .map(Number);
  const checks = report.verification;
  checks.snapshots++;
  checks.oversold = Math.max(checks.oversold, oversold);
  checks.crossCourt = Math.max(checks.crossCourt, conflicts);
  assert.deepEqual(
    [oversold, conflicts, booked, waiting, outsiders],
    [0, 0, 1, expectedWait, 0],
  );
}

async function contest(slot, first) {
  // 先让所有人拿到同一状态的卡片，再并发提交，专门触发过期意图 409。
  const cards = await Promise.all(
    accounts.map((user) => sample("prepare", user, "prepare", slot)),
  );
  for (const card of cards) assert.equal(ok(card).action, "BOOK");
  const results = await Promise.all(
    accounts.map((user, index) =>
      sample("confirm", user, "confirm", cards[index].body),
    ),
  );
  assert.equal(
    results.filter((result) => result.status === 409).length,
    accounts.length - 1,
  );
  const winner = results.findIndex((result) => result.status === 200);
  assert.ok(winner >= 0);
  assert.equal(ok(results[winner]).action, "BOOK");
  audit(slot, 0);

  // 顺序加入队列以便逐个核对 FIFO，多个取消使用独立的确认记录。
  const queue = [{ user: accounts[winner], id: results[winner].body.id }];
  for (const user of accounts) {
    if (user === accounts[winner]) continue;
    const card = ok(await sample("waitPrepare", user, "prepare", slot));
    assert.equal(card.action, "WAIT");
    queue.push({
      user,
      id: ok(await sample("waitConfirm", user, "confirm", card)).id,
    });
  }
  audit(slot, queue.length - 1);
  if (first) {
    explain(slot);
    report.readFixture = {
      busy: ok(await api(accounts[0], "state")).busy.length,
      booked: 1,
      waiting: 11,
    };
    await gradient(false);
    const redis = await redisCommand(["PING"]);
    report.redisProbe = redis || "unavailable";
    if (redis === "+PONG") {
      assert.equal(
        await redisCommand(["SELECT 15", "DBSIZE"]),
        "+OK\r\n:0",
        "Redis DB 15 有数据，不覆盖现有缓存",
      );
      await stop();
      await launch(true);
      await gradient(true);
      // 队列和写测仍使用无缓存基线。
      await redisCommand(["SELECT 15", "DEL qing:busy:7d:" + report.days[0]]);
      await stop();
      await launch(false, true);
    }
  }
  for (const [index, current] of queue.entries()) {
    const next = queue[index + 1];
    const card = ok(
      await sample("cancelPrepare", current.user, "prepare", {
        ...slot,
        id: current.id,
      }),
    );
    assert.equal(card.action, "CANCEL");
    const response = await sample(
      next ? "cancelPromote" : "cancelLast",
      current.user,
      "confirm",
      card,
    );
    assert.equal(ok(response).action, "CANCEL");
    if (next) {
      const mine = ok(await api(next.user, "state")).mine;
      assert.equal(mine.find((row) => row.id === next.id)?.status, "BOOK");
      report.verification.fifoPromotions++;
    }
  }
}

async function crossCourt(slots) {
  const user = accounts[0];
  const cards = await Promise.all(
    slots.map((slot) => api(user, "prepare", slot)),
  );
  for (const card of cards) assert.equal(ok(card).action, "BOOK");
  const replies = await Promise.all(
    cards.map((card) => api(user, "confirm", card.body)),
  );
  // 两个事务同时更新会发生 409；若先后提交，后到者会在 decide 预检被业务 400 拒绝。
  const winner = replies.findIndex((reply) => reply.status === 200);
  assert.ok(winner >= 0);
  const loser = replies[1 - winner];
  assert.ok(
    loser.status === 409 ||
      (loser.status === 400 && loser.body.error.includes("其他预约时间冲突")),
  );
  report.verification.sameUserRace = replies.map(({ status, ms }) => ({
    status,
    ms,
  }));
  audit(slots[winner], 0);
  const cancel = ok(
    await api(user, "prepare", {
      ...slots[winner],
      id: replies[winner].body.id,
    }),
  );
  ok(await api(user, "confirm", cancel));
}
function cleanup() {
  // 精确限定本轮随机账号。slot 只有在脚本新建且不存在引用时才会回收。
  const removeSlots = createdSlots
    .map(
      (condition) =>
        "DELETE FROM slot WHERE " +
        condition +
        " AND NOT EXISTS(SELECT 1 FROM booking WHERE " +
        condition +
        ")" +
        " AND NOT EXISTS(SELECT 1 FROM confirmation WHERE " +
        condition +
        ");",
    )
    .join("\n");
  const checkSlots = createdSlots.length
    ? "(SELECT COUNT(*) FROM slot WHERE " + createdSlots[0] + ")"
    : "0";
  const counts = sql(`START TRANSACTION;
    DELETE FROM confirmation WHERE uid IN ${owners};
    DELETE FROM dialog WHERE uid IN ${owners};
    DELETE FROM booking WHERE uid IN ${owners};
    DELETE FROM account WHERE name IN (${names});
    ${removeSlots}
    COMMIT;
    SELECT (SELECT COUNT(*) FROM account WHERE name IN (${names})), ${checkSlots};`);
  const [accountsRemaining, slotsRemaining] = counts.split("\t").map(Number);
  report.cleanup = {
    accountsRemaining,
    slotsRemaining,
    createdSlotRows: createdSlots.length * 2,
  };
  assert.equal(accountsRemaining, 0);
  assert.equal(slotsRemaining, 0);
}

async function runBenchmark() {
  await launch(false);
  if (limited) {
    // 测默认限流时不改阈值，不把跨分钟导致的未命中误判为成功。
    if (new Date().getSeconds() >= 40)
      await sleep((61 - new Date().getSeconds()) * 1000);
    const { samples, ...summary } = await readPhase(50, 30000, 4040);
    report.limitCheck = { ...summary, samples };
    console.log("LIMIT", summary);
    assert.equal(summary.throttled, 40, "测试跨分钟或阈值不符，请查看原始结果");
    assert.equal(summary.success, 4000);
    return;
  }
  report.verification = {
    snapshots: 0,
    oversold: 0,
    crossCourt: 0,
    fifoPromotions: 0,
  };
  report.days = ok(await api(accounts[0], "state")).days;
  const slots = chooseSlots(report.days);
  // 构造 256 天、每天 8 行、已结束的历史记录，让七日范围查询有可排除的数据。
  sql(`INSERT INTO booking (id,uid,day_key,court,period_id,status)
    WITH RECURSIVE days(n) AS (SELECT 1 UNION ALL SELECT n+1 FROM days WHERE n<256)
    SELECT UUID(), a.id, DATE_SUB('${report.days[0]}',INTERVAL n DAY), MOD(n,4), hours.h, 'CANCEL'
    FROM days CROSS JOIN (SELECT 8 h UNION ALL SELECT 9 UNION ALL SELECT 10 UNION ALL SELECT 11
      UNION ALL SELECT 12 UNION ALL SELECT 13 UNION ALL SELECT 14 UNION ALL SELECT 15) hours
    JOIN account a ON a.name='${accounts[0].name}'`);
  report.historySeed = 2048;
  report.rounds = 12;
  for (let index = 0; index < report.rounds; index++) {
    if (interrupted) throw Error("interrupted");
    await contest(slots[0], index === 0);
  }
  await crossCourt(slots);
  assert.equal(
    sql("SELECT COUNT(*) FROM booking WHERE live_flag=1 AND uid IN " + owners),
    "0",
  );
  assert.equal(report.verification.fifoPromotions, report.rounds * 11);
}

assert.ok(
  existsSync(java) && existsSync(jar),
  "请先配置 JDK 21 并执行 Maven package",
);
report.environment.mysql = sql("SELECT VERSION()");
assert.equal(sql("SELECT @@port"), "23376");
assert.equal(
  sql("SELECT COUNT(*) FROM account WHERE name IN (" + names + ")"),
  "0",
);
const file = new URL(
  limited ? "benchmark-limits.json" : "benchmark.json",
  import.meta.url,
);
try {
  await runBenchmark();
  report.completed = true;
} finally {
  try {
    await stop();
    cleanup();
    console.log("CLEANUP", report.cleanup);
  } finally {
    for (const [key, samples] of groups) {
      const summary = stats(samples);
      report.writes[key] = { ...summary, samples };
      console.log(key, JSON.stringify(summary));
    }
    report.finishedAt = new Date().toISOString();
    writeFileSync(file, JSON.stringify(report) + "\n");
  }
}
