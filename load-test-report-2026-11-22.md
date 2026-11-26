# StellarLoft 高并发 / 高并行压测报告

| 项 | 内容 |
|---|---|
| 测试日期 | 2026-11-22（00:24 环境就绪 – 01:37 主场景结束） |
| 被测版本 | stellarloft-backend 0.2.0-SNAPSHOT（2026-11-21 构建 exec jar，复测验证过的版本，未做任何修改） |
| 压测拓扑 | 本机 6 服务 + **全云中间件**（MySQL 8.4.10 / Redis / Nacos @ 175.24.132.52，凭据全程经 `MiddlewarePassword` 环境变量注入，未在任何输出中出现） |
| 加压方式 | Python 标准库闭环加压（http.client + 线程池），阶梯 20→50→100→200 并发；12 个场景（S0–S12） |
| 测试原则 | **问题只记录不修改**；负载脚本自身 5 处缺陷已修正并逐条标注（未混入结论） |
| 问题总数 | **12 项**（P0×2、P1×3、P2×3、P3×4），另含 9 项"并发下验证正确"的机制记录 |
| 明细记录 | [load-test-2026-11-22/cases.md](load-test-2026-11-22/cases.md)（逐场景执行明细） |
| 数据清理 | ✅ 已完成（见 §6） |

---

## 1. 结论速览

**并发正确性总体合格，但存在一个 P0 级功能缺陷与一个 P0 级性能塌陷：**

1. **SSE 实时推送在 Redis 模式下整体失效（ERR-03，P0）**——客户端只能收到连接建立瞬间的初始 unread，之后所有实时事件（含私信通知）0 送达。双重根因：订阅容器生命周期损坏（假阳性日志）+ emitter 建立后秒死。此链路在冒烟/复测中从未做过自动化断言，本次压测首次暴露。
2. **互动写路径并发塌陷（PERF-01，P0）**——121 线程点赞同一热点帖 95.9% 请求超时（1452 中仅 55 成功）；100 线程混合互动吞吐崩至 **5 rps**（纯读基线 590 rps），且**读路径被写路径完全饿死**（同一 DB 连接池）。
3. 并发一致性防守大体成功：计数器无一漂移、刷新令牌恰一胜者、登出吊销即时跨服务传播、会话/上传配额幂等精确。三个已识别的竞态窗口实际被击穿两次（登录限流超额、举报重复），一次未复现（双采纳）。

## 2. 问题清单（只记录，未修改）

### PERF — 性能 / 容量

| 编号 | 级别 | 问题 | 关键证据 | 疑似根因 |
|---|---|---|---|---|
| **PERF-01** | **P0** | 互动写路径并发塌陷且拖垮读路径：121 并发点赞同帖 1397/1452 客户端 30s 超时；100 线程风暴吞吐 5.0 rps；**读探针 5/5 采样全部 30s 超时** | content 日志 **789×`CannotCreateTransactionException`**（Hikari 连接池耗尽） | content 写事务内嵌 2–5 次 Feign 调 identity；identity `adjustReputation` 对 `t_user` 行 `FOR UPDATE`（`UserMapper.java:68`）→ 全体点赞在热点作者行锁上串行化 × 每请求 2 次公网往返 → DB 连接（默认池 10/服务）被长时间占用耗尽，读写共享同池互相拖死 |
| PERF-02 | P3 | 浏览计数 Redis 键无 TTL：`view:count:*`/`view:dirty:*` TTL=-1，仅靠 5min flush 兜底；且 dirty 集合 drain（SMEMBERS→GETDEL→SREM）非原子，存在理论丢失窗口（`RedisViewCounter.java:53-73`） | flush 对账本次无丢失（121→122 一致） | 设计取舍，故障场景下残留/丢失 |
| PERF-03 | P2 | 读尾部延迟随并发急剧劣化：200 并发 p95=2574ms / p99=9571ms / max=17835ms（p50 仅 69ms）；吞吐 ~590 rps 饱和（100→200 并发无增益） | S1 四档数据（§3） | 公网中间件 RTT × 连接池排队；无超时预算分层 |
| PERF-04 | P2 | 混合稳态（80 读+20 写，100 线程×8min）延迟中位 **2.4s**（p99=5.6s），聚合吞吐仅 44.6 rps | S11：21537 请求，0×5xx，534×429（评论限流） | 写热点串行化 + 池竞争拖累全体；对照纯读 200 并发 p50=69ms |

### RACE — 竞态 / 一致性

| 编号 | 级别 | 问题 | 关键证据 | 疑似根因 |
|---|---|---|---|---|
| **RACE-01** | **P1** | **登录限流超额**：同账号并行 20 次错误密码，**20/20 全部 401、0×429**——文档承诺 IP×账号 5/min 完全未生效（穿透 4 倍）；并发越大穿透越多 | S2-C；随后账号维度 15 次/10min 生效（u121 被锁 10min） | `RedisSlidingWindow` 的 `checkLimit`（Lua ZCARD）与 `record`（ZADD）为**两次独立往返**，check-then-record 间隙内并发全部通过（`AuthService.java:153-155` 先 check、失败后才 record） |
| RACE-02 | P2 | **重复举报**：单用户并行 20 次举报同一目标 → **10 行完全相同举报**（+10×409/20006 被预检拦截） | t_report 中 reporter+target+reason 全同的 10 行 | t_report 无唯一键（V5 迁移注释自认"并发窗口写进已知取舍"），应用层预检被并发穿透 50% |
| RACE-05 | P3 | 通知去重被并发穿透：753 条通知中出现 1 组同 (actor,type,target) 重复行 | S8 对账：`existsSameNotification` check-then-insert 无唯一键兜底 | 通知表无去重唯一索引 |

**并发下验证正确的机制**（防守成功，记录在案）：
- ✅ 并发同名注册 120 路 → 恰 1 成功、其余 409/20001、0×500（DB 唯一键兜底）
- ✅ 并发采纳双答 84 次尝试 → **双采纳未复现**，最终状态始终一致（代码层无锁窗口被 t_question 行锁串行化掩盖——见 ERR-01 的代价是死锁 500）
- ✅ 刷新令牌 10 路并发轮换 → 恰 1 胜者，旧 token 重放 401
- ✅ logout 并发下吊销即时跨服务传播（吊销后 908 请求全部 401）
- ✅ like/favorite/comment 计数列 == 明细行数（9==9 / 0==0 / 241==241）
- ✅ 浏览去重：121 唯一用户 → Redis 计数恰 121；同用户 200 并发 → 恰 +1；flush 对账无丢失
- ✅ 同对并发首信 → 恰 1 会话（uk_pair 幂等；输家收 409/20005 需客户端重试）
- ✅ 上传配额 10/min/user 并发下**精确执行**（120×200+24×429，无超额）；评论配额 5/min/user 同样精确（S11 的 534×429）
- ✅ leaderboard 缓存未观察到 TTL 惊群尖峰（p95 平坦 78–86ms；当前数据量小，风险随规模增长）
- ✅ 投票"不能给自己的评论投票"规则在并发下正确生效

### ERR — 错误 / 异常

| 编号 | 级别 | 问题 | 关键证据 | 疑似根因 |
|---|---|---|---|---|
| **ERR-03** | **P0** | **SSE 实时推送整体失效**：51 连接全部 HTTP 200，但每连接仅收到建立瞬间的初始 unread，**之后所有实时事件 0 送达**（10 条触发私信的通知事件全部丢失；直接 PUBLISH 到频道的合成消息同样不达）。证据链：①消息→事件→publisher→Redis 频道 ✅（频道监视收到负载）；②**Redis 中无任何订阅连接**（CLIENT LIST 无 `cmd=subscri`）→ `SsePushSubscriber.onMessage` 从未被调用；③32s 窗口**零心跳** → emitter 建立后立即从注册表移除 | notification 日志 50 组 `Unable to handle the Spring Security Exception because the response is already committed` + 1×`AsyncRequestNotUsableException`（数量与连接数吻合） | 双重根因：**(a)** F2 修复（BUG-02）改造后 `SseBroadcastConfiguration.java:47-55` 手动 `new RedisMessageListenerContainer()` 包入 `ResilientSseBroadcastManager`，该容器**从未经过 afterPropertiesSet()**（启动 WARN「Subscriber not created…afterPropertiesSet()」为真因），重试路径 `delegate.start()` 未抛异常即记「订阅已建立」（`ResilientSseBroadcastManager.trySubscribe()`）——**假阳性**；**(b)** SSE 异步分发出错导致 emitter 秒死并被 onCompletion 移除，客户端 TCP 仍开放，表面"连接正常" |
| ERR-01 | P1 | 并行采纳触发 **11 次 MySQL 死锁 → HTTP 500** | content 日志 `DeadlockLoserDataAccessException` ×11；死锁点 `QuestionMapper.adjustHotScore`（`UPDATE t_question SET hot_score=GREATEST(hot_score+?,0)`）；identity 侧 0 ERROR | 同题并行采纳的 hot_score 更新与 t_answer/t_reputation_log 更新顺序交叉；无重试/无死锁规避顺序 |
| ERR-02 | P3 | SSE 断开产生 ERROR 日志噪音：每条连接断开 → 一组 ERROR（50 连接 → ~100 行 ERROR） | notification 日志分类 | 断开属正常生命周期，未降级处理 |

### ENV / DOC — 环境 / 文档

| 编号 | 级别 | 问题 | 证据 |
|---|---|---|---|
| ENV-01 | P1 | **Sentinel 网关流控规则未配置**——Nacos 中 `stellar-gateway-gw-flow-rules` / `stellar-gateway-gw-api-rules` 均 "config data not exist"；网关具备 429 响应格式（`SentinelGatewayConfig.java`）但无任何规则生效，高并发下网关层无自我保护（PERF-01 的塌陷无闸门） | S0 只读拉取 Nacos 配置 |
| DOC-01 | P3 | README 未记载**等级化每日发帖配额**：Lv.1 每日 3 篇，第 4 篇起 429/30002「今日发帖已达上限（Lv.1 每日 3 篇），明天再来或提升等级」 | Phase A 发帖时实测；README 速率限制小节无此条 |
| ERR-04 | P3 | gateway 1 次上游过早断连 `PrematureCloseException`（与 SSE 测试时段吻合，单次） | gateway 日志 01:01:10 |

## 3. 逐场景结果总表

| 场景 | 内容 | 结果 |
|---|---|---|
| S0 | 预检（健康/规则/基线/OpenAPI） | ✅ 6/6 启动注册；⚠️ ENV-01；云库全新基线 |
| S1 | 读基线 4 档（20/50/100/200） | 0 错误；591 rps 饱和；p99 劣化 387→9571ms（PERF-03） |
| S2 | 注册/登录风暴 | A/B ✅；C ❌ RACE-01；D ✅（登录 rps 2.3 单线程 / 42 聚合） |
| S3 | 令牌并发 | ✅ 刷新恰 1 胜者；logout 吊销传播 |
| S4 | 热点互动竞态 | ❌ PERF-01（95.9% 超时）+ RACE-02（10 行重复举报）；计数一致性 ✅ |
| S5 | 评论/投票竞态 | ✅ 计数一致 241==241；自投票规则生效 |
| S6 | 采纳竞态 | 双采纳未复现；❌ ERR-01 死锁 500×11 |
| S7 | 浏览计数并发 | ✅ 去重原子 + flush 对账无丢失 |
| S8 | 通知风暴 5min | ❌ 吞吐 5 rps + 读饿死；通知对账 753 条/1 组重复（RACE-05）；关注一致 |
| S9 | SSE 并发 | ❌ ERR-03 推送整体失效 |
| S10 | 缓存惊群 | ✅ 1703 rps 无尖峰 |
| S11 | 混合稳态 8min | ❌ PERF-04（p50 2.4s）；限流精确；0×5xx |
| S12 | 上传/私信并发 | ✅ 配额精确；会话幂等 |

## 4. 日志统计（全程，6 服务）

| 服务 | ERROR | WARN | 说明 |
|---|---|---|---|
| content | **871**（全为"未预期异常"） | 586 | 789 池耗尽 + 11 死锁事件 |
| identity | **0** | 388 | WARN 全为业务拒绝（409×333、密码错×18 等）——4xx 记 WARN 属噪音级观察项 |
| notification | **128** | 14 | SSE response-committed ×50 组 + 1 未预期 |
| governance / mail | 0 | 13 / 2 | 干净 |
| gateway | 2 | 55 | 1 次 PrematureClose |

## 5. 改进建议（仅建议，未实施）

1. **[P0] 修复 SSE 链路（ERR-03）**：把 `RedisMessageListenerContainer` 交回 Spring 托管（或手动调用 `afterPropertiesSet()`）；重试成功判定改为实际校验订阅存在；排查异步分发异常根因（security chain 在 async dispatch 上的行为）；emitter 异常降级为 DEBUG + 修正断开日志噪音。
2. **[P0] 拆解写路径热点（PERF-01）**：声望调整移出事务（AFTER_COMMIT 异步）或改批量/缓冲累计；事务内禁跨服务调用；按服务独立调大 Hikari 池并显式配置（当前全默认 10）；为读路径与写路径隔离资源。
3. **[P1] 登录限流原子化（RACE-01）**：check+record 合并为一次 Lua 调用（与上传限流实测精确形成对照）。
4. **[P1] 并发采纳收敛（ERR-01）**：hot_score/计数更新按固定顺序加锁，或 UPDATE 加条件/版本；死锁重试。
5. **[P1] 网关加流控闸门（ENV-01）**：在 Nacos 配置 gw-flow 规则（压测已证明无规则时下游无保护）。
6. **[P2] 举报唯一键或原子 upsert（RACE-02）**；通知去重加唯一索引兜底（RACE-05）。
7. **[P3] 文档**：README 速率限制节补充每日发帖配额（DOC-01）、成功登录重置限流桶语义；view 键加 TTL（PERF-02）。

## 6. 数据清理确认

- ✅ 云端库业务表全部清零（删除 423 用户及全部互动/通知/举报/私信/审计数据）；**保留**：板块种子 5、徽章种子 8、Flyway v27 结构
- ✅ Redis 删除 499 个应用键（浏览去重/限流窗口/缓存/吊销标记）；`coupon:stock:1/2` 两个非本项目键未动
- ✅ Nacos 实例数 0（强杀后临时实例已自愈，仅空服务名壳）
- ✅ 6 服务 + 网关已停止，端口 8080/8090–8094 全部释放
- ✅ **追记（2026-11-22，应用户要求）**：测试生成的过程文件已全部移除——`scripts/`、`raw/`、`logs/`、`tools/`、S12 落盘的 120 个上传文件（`uploads/`）、`state.json`、`tiny.png`；保留本报告与 `cases.md`。移除前复核：业务表 8 项计数均为 0、Redis DBSIZE=2（仅剩非本项目键 `coupon:stock:1/2`），无数据残留

## 7. 产物

- 本报告：`load-test-report-2026-11-22.md`
- 用例明细：[load-test-2026-11-22/cases.md](load-test-2026-11-22/cases.md)（含测试脚本自身缺陷的 5 条修正记录）
- 负载脚本（可复现）：`load-test-2026-11-22/scripts/`（common.py + s1–s12 场景 + get_tokens + sqlcheck/redis_tool）
- 原始数据：`load-test-2026-11-22/raw/`（各场景 JSON + findings.md 发现台账 + OpenAPI 快照）
- 服务日志（全程）：`load-test-2026-11-22/logs/`（content 871 ERROR 等统计见 §4）

---
*压测执行：ZCode · 2026-11-22。全程未修改任何业务代码与配置；云凭据仅经环境变量注入，未出现在任何代码、日志、脚本或报告中。*
