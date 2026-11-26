# StellarLoft 高并发/高并行压测 — 用例执行记录

- 测试日期：2026-11-22（00:24 环境就绪 – 01:35 主场景结束）
- 被测版本：stellarloft-backend 0.2.0-SNAPSHOT（2026-11-21 构建的 exec jar，复测验证过）
- 压测拓扑：本机 6 服务 + **全云中间件**（MySQL 8.4.10 / Redis / Nacos @ 175.24.132.52，凭据经环境变量 `MiddlewarePassword` 注入，全程未回显）
- 负载端：Python 标准库（http.client + 线程池），闭环加压，阶梯 20→50→100→200 并发
- 原则：**问题只记录不修改**；负载脚本自身缺陷已修正并标注（未混入结论）
- 服务启动日志：`logs/{content,identity,mail,notification,governance,gateway}.log`（全程落盘）

## S0 环境预检

| # | 检查项 | 结果 |
|---|---|---|
| P0-1 | 6 服务启动 + 云 Nacos 注册 + 云 MySQL/Redis 连接 | ✅ 6/6 |
| P0-2 | 网关探活 /api/boards（5 板块种子） | ✅ 200 |
| P0-3 | 云库基线 | ✅ 全新库（业务表 0，种子 board=5/badge=8，Flyway v27） |
| P0-4 | Sentinel 网关流控规则（只读拉取 Nacos） | ⚠️ **ENV-01**：`stellar-gateway-gw-flow-rules` / `gw-api-rules` 均不存在 → 网关层无任何流控生效 |
| P0-5 | OpenAPI 路径/schema 确认 | ✅（register/login 字段为 `account`；上传 multipart 字段 `file`） |

## 测试账号与数据

- 注册 load_hot_author（作者）+ load_u001–u121（121 用户）+ load_race2_000–199（S2-B）+ load_dup_race（S2-A）
- 热点帖 3 篇（board 1）、问题 1 + 回答 2（S6 靶子）、举报目标 = 热点帖 3
- 注：作者 Lv.1 每日发帖配额 3 篇（DOC-01），第 4 篇起 429/30002「今日发帖已达上限（Lv.1 每日 3 篇）」

## S1 读基线（5 端点混合：boards/列表/详情/搜索/推荐，各档 60s）

| 并发 | rps | p50(ms) | p95(ms) | p99(ms) | max(ms) | 错误 |
|---|---|---|---|---|---|---|
| 20 | 217.0 | 25 | 331 | 387 | 716 | 0 |
| 50 | 460.6 | 24 | 529 | 1550 | 2110 | 0 |
| 100 | 587.6 | 36 | 1190 | 4145 | 6449 | 0 |
| 200 | 591.1 | 69 | 2574 | 9571 | 17835 | 0 |

- 吞吐 ~590 rps 饱和（100→200 并发无增益）；**尾部延迟随并发急剧劣化**（200 档 p95=2.6s / p99=9.6s）→ PERF-03
- 全程 0 业务错误 ✅

## S2 注册/登录风暴

| # | 用例 | 结果 |
|---|---|---|
| A | 同名注册 120 并发 | ✅ 恰 1×201 + 119×409/20001，0×500（唯一键兜底收敛正确） |
| B | 独立名注册 200 并发（100 线程×2 轮，全局唯一名） | ✅ 200×201，rps≈40 |
| C | 同账号并行 20 次错误密码 | ❌ **RACE-01：20/20 全部 401，0×429**——IP×账号 5/min 限流完全未生效（check-then-record 两次往返间隙穿透）；随后账号维度 15 次/10min 生效（u121 被锁 10 分钟，令牌获取阶段 12 轮 429 佐证） |
| D1 | 单线程登录 30s | rps=2.3（p50=416ms，BCrypt(10)+云 RTT） |
| D2 | 50 并发独立账号登录 | ✅ 50/50 成功，聚合 ~42 rps（p50=1067ms）——**成功登录重置限流桶，纯 IP 30/min 对成功路径不生效** |

## S3 令牌并发

| # | 用例 | 结果 |
|---|---|---|
| A | 同 refreshToken 并行刷新 ×10 | ✅ 恰 1×200 + 9×401/10003；旧 token 重放 401（单次轮换原子） |
| B | logout 与 10 线程持续请求并发 | ✅ logout 204 后 908 个请求 401（共享 Redis 吊销即时传播）；9 个按完成时间落在登出后的在途请求属预期窗口 |

## S4 热点互动竞态

| # | 用例 | 结果 |
|---|---|---|
| like | 121 线程 × 6 轮 like/unlike 同帖（1452 请求） | ❌ **PERF-01：1397 个 30s 超时，仅 55 成功**；content 日志 789 次 `CannotCreateTransactionException`（Hikari 默认 10 连接耗尽）。根因链：点赞事务内嵌 2 次 Feign（identity adjustReputation 对 t_user FOR UPDATE）→ 连接被网络往返占满 |
| 一致性 | like_count vs COUNT(t_post_like) | ✅ 9 == 9 |
| fav | 60 线程 × 4 轮 fav/unfav（480 请求） | 394 成功 + 86 超时（无声望路径，劣化显著轻于 like）；一致性 ✅ 0 == 0 |
| report | 单用户并行 20 次举报同一目标 | ❌ **RACE-02：10 行重复举报**（同 reporter+target+reason）+ 10×409/20006 被预检拦截（预检穿透 50%，t_report 无唯一键） |

## S5 评论/投票竞态

| # | 用例 | 结果 |
|---|---|---|
| comment | 121 用户并发评论同帖 | ✅ 121/121×201（6.1s）；**comment_count == COUNT(t_comment) == 241** |
| vote | 30 线程 × 8 轮 up/down 切换同评论（240 请求） | 232×200 + 8×400/10001「不能给自己的评论投票」——**业务规则并发下正确生效** ✅（8 次=评论作者轮到投票槽位次数） |

## S6 采纳竞态

| # | 用例 | 结果 |
|---|---|---|
| round1 | 12 轮 × 双答并行采纳（24 请求） | 24×200；最终恰 1 采纳 + 指针吻合 |
| round2 | 60 路交替并发采纳 | 49×200 + **11×500**；最终仍恰 1 采纳（A2）、hot_score=140 无虚增 |
| 结论 | 双采纳未复现（84 次并行尝试） | 代码层无锁/无版本窗口存在，但被 t_question 行锁串行化掩盖（"理论窗口、实测未触发"） |
| ❌ ERR-01 | **MySQL 死锁 → 500** | `DeadlockLoserDataAccessException` ×11，死锁点 `QuestionMapper.adjustHotScore`（UPDATE t_question hot_score）；identity 侧 0 ERROR |

## S7 浏览计数并发

| # | 用例 | 结果 |
|---|---|---|
| unique | 121 唯一用户并发浏览 | ✅ Redis 计数恰 121 |
| repeat | 同用户 200 并发重复浏览 | ✅ 计数恰 +1（SET NX 去重原子） |
| flush | 5min flush 后对账 | ✅ DB view_count=122（121 用户 + 1 访客），无丢失 |
| 附注 | view:count:*/view:dirty:* TTL=-1 | PERF-02（候选）：无过期时间，依赖 flush 兜底 |

## S8 通知链路风暴（100 线程 × 5min）

- ❌ **PERF-01 量化升级**：总吞吐 **5.0 rps**（对比 S1 读基线 590）；1518 请求 = 931×200 + 121×201 + 466×30s 超时
- ❌ **读饿死**：帖子详情 GET 探针每 30s 采样 **5/5 全部 30s 超时**——写路径池耗尽殃及读路径（同一 10 连接池）
- 通知对账：author 753 条通知；**去重穿透 1 组**（RACE-05，~0.13%）；follow 行数==follower_count==100 ✅

## S9 SSE 并发（10 用户×5 连接 + 第 6 连接 + 定向复测）

- ❌ **ERR-03（确认）订阅假阳性**：51 连接全 200，但每连接仅收到初始 unread；触发私信的通知事件 0 送达。二分定位：消息→事件→publisher→Redis 频道 ✅（频道监视收到负载）；**Redis 无任何订阅连接**（CLIENT LIST 无 cmd=subscri）→ SsePushSubscriber 从未被调用。根因：F2 改造后手动 `new RedisMessageListenerContainer()` 未经过 afterPropertiesSet()（启动 WARN「Subscriber not created」），重试记「订阅已建立」为假阳性
- ❌ **ERR-04（确认）emitter 秒死**：32s 窗口零心跳 + 合成消息（直接 PUBLISH）不达 → emitter 建立后立即被异步分发出错终止（日志 50 组 `Unable to handle the Spring Security Exception because the response is already committed` + 1×`AsyncRequestNotUsableException`，数量与连接数吻合），onCompletion 移除注册表；客户端断开时再产生 ERROR 日志噪音
- 第 6 连接：HTTP 200（挤占语义无法验证——连接本身即失效）

## S10 缓存惊群（leaderboard 100 并发 ×180s）

- ✅ 1703 rps，p50=56 / p95=80 / p99=92 / max=556ms；5s 桶 p95 序列平坦（78–86ms），**未见 TTL 到期惊群尖峰**（数据量小、重建成本低；理论风险随数据量增长）

## S12 上传/私信并发

| # | 用例 | 结果 |
|---|---|---|
| upload | 12 用户 × 12 并发上传（144 次） | ✅ 120×200 + 24×429——**配额精确执行**（每人恰 10 成功 + 2 拒绝，无超额） |
| msg-same | 同对并发首信 ×10 | 1×201 + 9×409/20005「会话创建冲突，请重试」→ 恰 1 会话（uk_pair 幂等 ✅；输家收 409 需客户端重试，行为记录） |
| msg-diff | 20 对不同用户并发首信 | ✅ 20×201 |

## S11 混合稳态（100 线程 × 8min，80 读 + 20 写）

（执行结果见报告正文）

## 日志扫描（全程）

| 服务 | ERROR | WARN | 主要内容 |
|---|---|---|---|
| content | 800（全为未预期异常） | 52 | 789 池耗尽 CannotCreateTransaction + 11 死锁 |
| identity | **0** | 388 | 全为业务异常 WARN（409 用户名已存在 ×333、密码错误 ×18、登录态无效 ×10）——409 级业务拒绝记 WARN 属日志噪音 |
| notification | 128 | 14 | 50×2 组 SSE response-committed 异常 + AsyncRequestNotUsable + 1 未预期 |
| governance / mail | 0 | 13 / 2 | 干净 |
| gateway | 2 | 55 | 1 次上游 PrematureCloseException（与 SSE 测试时段吻合） |

## 测试脚本自身缺陷记录（已修正，不影响结论）

1. s2-B 首轮 run_pool 的 idx 复用导致同名重复注册（100×409）→ 改全局唯一计数器重跑
2. s3-B 首轮 logout 漏传 Authorization → 401（修正后 204）
3. s5 首轮 tokens[121] 越界（121 名单只有 120 token）→ 取模修正重跑
4. SSE 读取首版用裸 sock.recv 绕过 http.client 缓冲 → 改 r.readline() 后重测（ERR-03/04 结论建立在修正版读取上）
5. 登录字段为 `account` 而非 `username`（首次 canary 发现即修正）
