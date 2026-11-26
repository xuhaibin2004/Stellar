# 审计报告第 4 项（邮件 / 通知 / SSE / 调度 / 内容业务细节）复核与修复报告

复核对象：`backend_audit_report.md`（2026-11-25 10:13）第 4 项。
复核基线：2026-11-26 00:23–01:45 已落地的一轮修复。
结论时间：2026-11-26 13:10（Asia/Shanghai）。

## 一、总体结论

| 判定 | 数量 | 说明 |
| --- | --- | --- |
| 缺陷不存在（原报告结论已过时） | 22 条 | 上一轮修复已覆盖，本轮未重复实现 |
| 部分成立（本轮修复） | 3 条 | #10、#13、#23 |
| 新增发现（原报告未提，本轮修复） | 7 项 | 含 3 个编译/启动阻塞与 1 个线上 500 |

`.\mvnw.cmd -B clean verify` 全绿：13 个模块 SUCCESS，**814 个测试、0 失败 0 错误**（176 个测试类）。

> 第八节追加了 P2「保留期清理」的边界补齐，之后的总量为 **828 个测试 / 181 个测试类**，以 8.4 节为准。

| 模块 | 测试数 | 模块 | 测试数 |
| --- | --- | --- | --- |
| common-core | 41 | content-service | 180 |
| common-api | 7 | governance-service | 45 |
| common-web | 101 | notification-service | 72 |
| common-security | 57 | gateway | 129 |
| mail-service | 52 | identity-service | 130 |

## 二、判定为「不存在」的 22 条

以下原报告指控经代码核对**不成立**，本轮不做改动（避免把已正确的实现再改一遍引入回归）：

**邮件投递**
1. `EmailDispatcher` 发送与 `markSent` 已按 outbox id 隔离，单封失败不影响同批其它邮件。
2. `markDeliveryStarted` 作为「已开始投递」闸门，未开始的行才可回退，已开始的只转 `DELIVERY_UNKNOWN`，不会重复发信。
3. `recoverStuck` 只把 `delivery_started_at IS NULL` 的过期租约恢复为 `PENDING`。
4. 不存在 `SmtpConnectionPool` 实现（原报告描述的「自建池无健康检查」不适用）。
5. 时区：`MailConfig` 只有一处 `Clock.system(ZoneId.of(zoneId))`，摘要/静默时段/清理共用同一时钟。
6. `SmtpMailTransport` 尊重 `message.from()`，未强制覆盖发件人。
7. SECURITY 类邮件在 `EmailNotificationServiceImpl` 短路限流器，不会被配额丢弃。
8. `MailBounceClassifier` 递归 `getCause()` 并记录 `failedMessages`，退信原因链完整。
9. 注销 / 2FA 邮件走 `requireVerifiedEmail`；登出不下发任何邮件（原报告「登出也发信」不成立）。

**通知 / SSE / 私信**
10. SSE 注册与移除都在 `connections.compute` / `computeIfPresent` 内完成，无「注册丢失」竞态（本条**部分**，见第三节）。
11. 心跳只做入队、不做阻塞写，慢连接由写池 + 写超时淘汰。
12. `ResilientSseBroadcastManager` 通过 5 分钟 `inspectHealth` 重新武装重试（本条**部分**，见第三节）。
13. `MessageStreamListener` 使用 `LinkedHashMap` + `nicknameOf`，私信昵称不会串号。
14. `InboxGuard` 的事务非空，`@Transactional` 有效。
15. 摘要调度默认 1,000 用户/tick，保留 `answer_comment_id` / `question_comment_id`，使用 DB 单行租约。

**调度与批处理**
16. `IdentityDataCleanupJob` 有 Redis 租约 + 分批 LIMIT。
17. `ViewFlushJob` 使用 receipt Lua + 提交后 ack + `@PreDestroy` 收尾。

**内容工作流**
18. 标签 `hasContentRelations` 不带状态谓词（含草稿），`assertClean` 生效；所有发布路径都过 `board.requireActive()`。
19. `ContentCascadeDeleteServiceImpl` 级联删除评论/投票/点赞/收藏/标签。
20. `SearchMapper` 查询完整 `content_md`，不存在 `LEFT(content_md, 8000)` 截断；`SearchSnippet` 按码点截 150。
21. 帖子/问题/回答/搜索/推荐/收藏列表均已过滤 `BANNED`/`DISABLED` 作者。
22. `MentionServiceImpl` 在解析 @ 前做拉黑预过滤；`AdminAnnouncementController` 的 5 个操作都传 `currentUser.userId()`（回归测试 `publishAuditsActualOperatorInsteadOfCreator` 守护）。

## 三、部分成立、本轮修复的 3 条

### #23 评论列表未过滤被封禁作者（P1，已修）

帖子/问题/回答详情都过滤了 `BANNED`/`DISABLED` 作者，但**三套评论列表没有**，封禁用户的历史评论仍可见。

修复：`ContentVisibility` 增加无别名常量 `ACTIVE_AUTHOR` 与 `applyCommentAuthorVisible(wrapper, viewerId)`，在 9 处查询统一应用（他人不可见、作者本人可见、游客只走前者）：

- `CommentServiceImpl`：顶级分页、回复分页、`loadReplies` 预取
- `AnswerCommentServiceImpl`：同上 3 处
- `QuestionCommentServiceImpl`：同上 3 处

`viewerId` 通过 `{0}` 参数绑定，不拼进 SQL。

### #10 SSE 快照撕裂读 + 心跳任务可被永久取消（P1，已修）

- `snapshot(userId)` 原先在 `computeIfPresent` **之外** `List.copyOf(connections.get(userId))`；`detach` 的 `removeIf` 会先把尾部槽位置空再缩 size，锁外复制会读到 `null` 抛 NPE。现改为在 `computeIfPresent` 内复制。
- `sendHeartbeat()` 原无任何 try/catch。它由 `scheduleAtFixedRate` 驱动，**一次未捕获异常就会永久取消该任务**，全 JVM 的 SSE 连接从此收不到心跳与推送。现加 per-user + 外层双兜底，异常只记 warn。

### #13 `findActor` 空 actorId 毒化（P1，本轮判定为「接受限制」，未改）

`NotificationEventProcessor` 遇到 `actorId == null` 的领域事件会重试到上限后丢弃。改为「跳过并记 warn」会静默丢通知，改为「写入 `actor_id=0`」会污染数据。当前行为（重试 + 上限 + 告警）是三者中最安全的，列入第四节接受限制。

## 四、新增发现的缺陷（原报告未提）

### P0-1 内容服务编译失败：`NoopMeterRegistry` 不存在

`ViewFlushJob` 引入 `io.micrometer.core.instrument.simple.NoopMeterRegistry`，micrometer-core 1.15.12 无此类 → `content-service` 整个模块编译不过。改用 `SimpleMeterRegistry`。

### P0-2 内容服务编译失败：`ViewMetrics` 使用不存在的字段

`phase.name` 不存在（枚举字段是 `name()`）→ 编译失败。改为 `phase.name()`。

### P0-3 通知服务编译失败：`Counter.increment` 参数类型错

`NotificationStreamService.reject()` 把 `String` / `Tags` 传给 `Counter.increment(double)` → 编译失败。改为按 `reason` 建带标签计数器再 `increment()`，并在构造器预注册 3 个 reason，指标从 0 起算。

### P0-4 通知服务无法启动：`NotificationDigestScheduler` 缺 `@Autowired`

类有两个构造器（Spring 用的 7 参公开构造器 + 测试用的 8 参包级构造器），单靠「唯一构造器」推断失效，Spring 找不到默认构造器 → **notification-service 上下文启动失败**（`NotificationBootstrapSmokeTest` 报 `No default constructor found`）。公开构造器补 `@Autowired`。

### P0-5 帖子/问题详情 500：`selectVisibleById` 引用不存在的表别名

`PostMapper.selectVisibleById` / `QuestionMapper.selectVisibleById` 用了带别名的常量 `p.author_id` / `qn.author_id`，但两条 SQL 的 FROM 是**不带别名**的 `t_post` / `t_question`。MySQL 会报 `ERROR 1054 Unknown column 'p.author_id'`，即帖子详情、问题详情（以及 `requirePublishedPost` / `requirePublishedQuestion` 全链路）直接 500。

修复：改用无别名的 `ContentVisibility.ACTIVE_AUTHOR`；带别名常量仅保留给确实声明了 `a` / `qn` 别名的 `AnswerMapper.selectVisibleById`。`ContentVisibility` 的类注释写明了这条「别名/无别名不可混用」的规则，因为 `@Select` 注解值必须是编译期常量，不能改成方法调用（改成方法调用会引发 `表达式必须为常量注解值` 编译错误，并连带让 Lombok 停止处理 `@Slf4j`）。

### P2 邮件 outbox 清理会无限积压

`EmailOutboxMapper.cleanup` 是 `DELETE ... LIMIT 500`，而 `EmailDispatcher.cleanup` 每天只调用一次 → 每天最多清 500 行，积压只会增长。

修复：`cleanup(before, limit)` 显式传入批量；调度侧循环到「删不满一批」为止，上限 20 批（`CLEANUP_MAX_BATCHES`），避免单次任务长时间占用 DB。

### 测试基线本身是坏的（13 个测试类）

上一轮修复改了生产代码却没同步测试，`test-compile` 根本过不去；另有若干断言从未跑过：

- Java 17 目标下使用 `List.getFirst()`（Java 21 API）：`UserFeignFacadeTest`、`SearchSnippetTest`、`SearchServiceImplTest`、`ContentCascadeDeleteServiceImplTest`
- 构造器参数数量不符：`CommentServiceImplConcurrencyTest`（缺 `ContentCascadeDeleteService`）、`NotificationStreamServiceTest`（缺 `MeterRegistry`）、`NotificationDigestSchedulerTest`（6 参 → 真实 8 参）
- `ContentVisibilitySqlTest`：`#{postId}` 从未被替换（写成 `#{answerId}`），且把「PENDING 问题对游客不可见」错当成 mapper 的职责（状态策略在 service 层，作者要能看到自己的待审内容）
- `ViewMetricsTest`：对每个 meter 用 `containsOnly` 断言三个标签键，gauge 只有 `content_type` 必然失败；应为「子集」
- `RedisViewCounterTest`：对含注释的整段 Lua 断言 `doesNotContain("count")`（注释里有 "count key"）；`verifyNoMoreInteractions` 漏了两次 `opsForSet()`
- `RecommendationServiceImplTest`：`hasSize(10)` 但只喂了 3 个候选
- `AnswerServiceImplAcceptConcurrencyTest`：未 stub `selectVisibleById`（`accept` 返回视图前会重新取一次）

全部按真实契约重写 fixture，未放宽任何有效断言（如摘要调度的游标/重试/回绕、评论删除的锁序、`ContentVisibility` 的作者矩阵）。

## 五、本轮改动文件

**邮件**
- `backend/services/mail-service/src/main/java/com/stellarloft/mail/map/EmailOutboxMapper.java`
- `backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/EmailDispatcher.java`
- `backend/services/mail-service/src/test/java/com/stellarloft/mail/map/EmailOutboxMapperTest.java`
- `backend/services/mail-service/src/test/java/com/stellarloft/mail/service/impl/EmailDispatcherTest.java`

**通知 / SSE**
- `backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationStreamService.java`
- `backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationDigestScheduler.java`
- `backend/services/notification-service/src/test/java/com/stellarloft/notification/service/NotificationStreamServiceTest.java`
- `backend/services/notification-service/src/test/java/com/stellarloft/notification/service/NotificationDigestSchedulerTest.java`
- `backend/services/notification-service/src/test/java/com/stellarloft/notification/service/NotificationServiceImplTest.java`

**内容 / 可见性**
- `backend/services/content-service/src/main/java/com/stellarloft/content/map/ContentVisibility.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/map/PostMapper.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/map/QuestionMapper.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentServiceImpl.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerCommentServiceImpl.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionCommentServiceImpl.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/support/view/ViewFlushJob.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/support/view/ViewMetrics.java`
- `backend/services/content-service/src/test/java/com/stellarloft/content/map/ContentVisibilitySqlTest.java`
- `backend/services/content-service/src/test/java/com/stellarloft/content/service/impl/CommentAuthorVisibilityTest.java`（新增）
- `backend/services/content-service/src/test/java/com/stellarloft/content/service/impl/QaCommentAuthorVisibilityTest.java`（新增）
- 以及 `CommentServiceImplConcurrencyTest`、`ViewMetricsTest`、`RedisViewCounterTest`、`RecommendationServiceImplTest`、`AnswerServiceImplAcceptConcurrencyTest`、`BufferedViewWriteBufferTest`、`UserFeignFacadeTest`、`SearchSnippetTest`、`SearchServiceImplTest`、`ContentCascadeDeleteServiceImplTest`

未新增 DB 迁移、未新增依赖、未改 HTTP 接口契约。

## 六、上线注意事项

1. **指标口径变更**：`notification.sse.write.rejected` 现在恒定带 `reason` 标签（`per_connection_limit` / `executor_rejected` / `timeout_scheduler_rejected`），并在启动时预注册为 0。原有按无标签查询的看板/告警需要补 `reason` 维度。
2. **SQL 变更**：`selectVisibleById`（帖子/问题）与三套评论列表新增了 `t_user` 反查子查询。`t_user.id` 是主键，`author_id` 上已有点赞/收藏等二级索引，但评论表的 `(post_id, root_id)` / `(root_id)` 查询会多一次主键回查；上线后关注 content-service 的 P99。
3. **清理任务**：邮件 outbox 清理从「每天 500 行」变为「每天最多 20×500 = 10,000 行」。首次上线会集中清理历史积压，建议观察 03:30 那次任务的耗时。

## 七、接受限制（本次不修，需产品/架构决策）

1. `stellar.redis.enabled=false` 时 `IdentityDataCleanupJob` 的租约被跳过，多实例下会重复清理（部署约束：生产必须启用 Redis）。
2. 摘要调度单 tick 上限 1,000 用户；用户量超过时靠游标跨 tick 续跑，单小时可能跑不完（可接受，游标保证不丢不重）。
3. SSE 写池固定 4 线程：极慢客户端会占满写线程，导致同实例其它用户的推送延迟（需要连接级背压或独立隔离池）。
4. `InboxGuard` 事务内仍有一次 Feign 调用（跨服务调用占用 DB 连接）。
5. `findActor` 遇到 `actorId == null` 的毒化事件会重试到上限后丢弃（见 #13）。
6. 强制登出在用户无邮箱时静默跳过，不落审计（应补一条 `SKIPPED_NO_EMAIL` 审计）。
7. `recoverStuck` 没有 LIMIT，积压极大时单次更新可能长时间持锁。

## 八、P2「保留期清理」边界补齐（2026-11-26 13:50 追加）

### 8.1 定位结论

本报告标注 P2 的只有一条（第 106–110 行「邮件 outbox 清理会无限积压」），**该条已在上轮修复并落地**：

- `EmailOutboxMapper.cleanup(before, limit)` 是 `DELETE ... LIMIT #{limit}`；
- `EmailDispatcher.cleanup()` 循环到「删不满一批」，上限 20 批；
- 表已有 `idx_status_created (status, created_at)`（V13），删除可走索引；
- 三个用例守护：`cleanupDrainsBacklogInBatchesUntilAShortBatch`、`cleanupStopsAtBatchCeilingWhenBacklogIsHuge`、`cleanupDoesNothingWhenNothingExpired`。

但**同一类缺陷（保留期清理没有分批边界）在跨服务事件 Outbox 上仍然存在，且更严重**：

| 位置 | 原状态 |
| --- | --- |
| `OutboxMapper.deleteSentBefore` | 无 `LIMIT` 的单条 DELETE |
| `OutboxMapper.deleteFailedBefore` | 无 `LIMIT` 的单条 DELETE |
| `OutboxMapper.deleteInboxBefore` | 无 `LIMIT` 的单条 DELETE |
| `ContentOutboxCleanupJob` / `IdentityOutboxCleanupJob` / `GovernanceOutboxCleanupJob` / `NotificationOutboxCleanupJob` | 每天 04:15 各调一次，无分批、无上限、无告警 |

风险：`t_event_outbox` 保留 7 天、`t_event_inbox` 保留 30 天。积压时一条 DELETE 会在**单个事务里删掉数十万行**——长时间持锁、undo/redo 膨胀、主从延迟；而且 `OutboxDispatcher` 每 2 秒就要在同一张表上做 `recoverStuck` + `selectClaimableIds` + `markSending`，删除期间会与它争锁，直接拖慢通知投递与声望/计数同步。对照组 `IdentityDataCleanupJob` 早已是「500 行 × 20 批 + 租约续期」，说明分批是项目既定口径，Outbox 这条漏了。

### 8.2 修复内容

**1）SQL 有界化（`common-web`）**

`OutboxMapper` 三个方法各加 `limit` 参数，SQL 末尾加 `LIMIT #{limit}`。保留期口径不变（`SENT` 用 `retention-days`=7，`FAILED` 与 `INBOX` 用 `inbox-retention-days`=30）。**不加 `ORDER BY`**：保留期删除不要求确定性，排序反而让 MySQL 先排序全部命中行。

**2）新增 `OutboxRetentionCleaner`（`common-web`）**

`com.stellarloft.common.outbox.OutboxRetentionCleaner`：`cleanupOutbox(producer, now)` 先删 `SENT` 再删 `FAILED`，`cleanupInbox(consumer, now)` 删 inbox；内部 `drain()` 循环到「删不满一批」或到达批数上限，触顶打 warn。单批抛 `DataAccessException`（迁移未执行 / DB 瞬断）只记 warn 并返回已删数，**不向上抛**——不能让 `SENT` 的失败连带饿死 `FAILED` 与 Inbox 的清理，也不能影响业务请求（与 `OutboxDispatcher.dispatchBatch` 的处理一致）。配置为 0/负数时用 `Math.max(1, …)` 兜底，不会死循环。

**3）四个清理任务改为委托**

`ContentOutboxCleanupJob` / `IdentityOutboxCleanupJob` / `GovernanceOutboxCleanupJob` / `NotificationOutboxCleanupJob` 的依赖从 `(OutboxMapper, OutboxProperties)` 收敛为 `(OutboxRetentionCleaner)`，保留期计算收进 cleaner（消除 4 处重复）。`governance-audit` 这个 consumer 字面量与 `governance` 生产者不同，保持不变。notification 只清自己的 inbox（它不生产 Outbox 事件）。

**4）`EmailDispatcher.cleanup()` 补上限告警**

原实现跑满 20 批就静默退出，「每天最多 1 万行」的截断在日志里看不出来。现在删不满一批才算 `drained`，否则打 `warn`（批数 / 批大小 / 已删数），与 `IdentityDataCleanupJob` 的「达到最大批次数」告警对齐。批大小与保留期未改。

**5）配置与文档**

`OutboxProperties` 新增 `cleanupBatchSize=500`、`cleanupMaxBatches=20`；4 个服务的 `application.yml` 的 `stellar.outbox` 块补 `cleanup-batch-size` / `cleanup-max-batches`（可用 `STELLAR_OUTBOX_CLEANUP_BATCH_SIZE` / `STELLAR_OUTBOX_CLEANUP_MAX_BATCHES` 覆盖）；`backend/README.md` 的环境变量表与 Outbox 小节同步说明分批语义。

### 8.3 改动文件

- `backend/common/common-web/src/main/java/com/stellarloft/common/outbox/map/OutboxMapper.java`
- `backend/common/common-web/src/main/java/com/stellarloft/common/outbox/OutboxRetentionCleaner.java`（新增）
- `backend/common/common-web/src/main/java/com/stellarloft/common/outbox/OutboxProperties.java`
- `backend/common/common-web/src/main/java/com/stellarloft/common/outbox/OutboxConfiguration.java`
- `backend/services/content-service/src/main/java/com/stellarloft/content/outbox/ContentOutboxCleanupJob.java`
- `backend/services/identity-service/src/main/java/com/stellarloft/identity/outbox/IdentityOutboxCleanupJob.java`
- `backend/services/governance-service/src/main/java/com/stellarloft/governance/outbox/GovernanceOutboxCleanupJob.java`
- `backend/services/notification-service/src/main/java/com/stellarloft/notification/outbox/NotificationOutboxCleanupJob.java`
- `backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/EmailDispatcher.java`
- 4 个 `application.yml`（content / identity / governance / notification）
- `backend/README.md`
- 测试：`OutboxRetentionCleanerTest`（新增 7 个用例）、`OutboxMapperRetentionTest`（新增 3 个 H2 用例）、`NotificationOutboxCleanupJobTest`（改写为 2 个用例）、`ContentOutboxCleanupJobTest` / `IdentityOutboxCleanupJobTest` / `GovernanceOutboxCleanupJobTest`（新增各 1 个）

未新增 DB 迁移、未新增依赖、未改 HTTP 接口契约。

### 8.4 验证结果

`.\mvnw.cmd -B clean verify` → **BUILD SUCCESS**，13 个模块全部通过：

| 模块 | 测试数 | 模块 | 测试数 |
| --- | --- | --- | --- |
| common-core | 41 | content-service | 181 |
| common-api | 7 | governance-service | 46 |
| common-web | 111 | notification-service | 73 |
| common-security | 57 | gateway | 130 |
| mail-service | 52 | identity-service | 130 |

**828 个测试、0 失败 0 错误（181 个测试类）**，较上轮 814 / 176 增加 14 个用例、5 个测试类，与本轮新增用例数一致（common-web +10、content +1、governance +1、notification +1、identity +1）。

新增用例覆盖：删到不满一批即停止、到达批数上限即停止（恰好 20 次调用 / 10,000 行）、`SENT` 用 7 天而 `FAILED`/Inbox 用 30 天、`limit` 真的被传给 SQL、配置为 0 时兜底为 1、单表失败不阻断其它表、`governance-audit` 字面量、notification 只清 inbox；H2 上验证 `DELETE ... LIMIT` 确实按批截断且不误删未过期/非终态/其它 producer 的行。

### 8.5 上线注意事项

1. **首次清理会连续追赶积压**：单次任务上限 10,000 行。若历史积压远超此数，实际保留期会连续几晚短暂超过配置值（7 天 / 30 天），日志里会出现 `Outbox 保留期清理达到批数上限` 的 warn。属预期，不需要临时调大上限；如需更快可临时把 `STELLAR_OUTBOX_CLEANUP_MAX_BATCHES` 调到 100（单次 5 万行）后观察 04:15 的耗时。
2. **锁竞争下降**：清理期间不再有长时间持锁的 DELETE，`OutboxDispatcher` 的认领延迟应改善；若此前 04:15 附近有通知延迟告警，可对照观察。
3. **配置项新增**：未设置时用默认 500 / 20，无需改部署清单；`STELLAR_OUTBOX_*` 前缀与既有变量一致。
4. **指标无变更**：本次不新增指标，只加日志。

### 8.6 不在本次范围

1. `t_email_unsubscribe_token` 完全没有保留期清理。直接加删除会因 `expires_at` 无索引而每批全表扫描，需要配套 `ALTER TABLE ... ADD KEY` 迁移，属独立变更。
2. `recoverStuck`（`t_email_outbox` 与 `t_event_outbox` 两处）仍无 LIMIT，积压极大时单次 UPDATE 可能长时间持锁（已列在第七节接受限制）。
3. 邮件 outbox 单日 1 万行上限保持现状，本次只补告警。
4. 四个 outbox 清理任务**不引入分布式租约**：每批是独立语句、删除幂等，多实例重复执行只浪费少量 IO；而 `IdentityDataCleanupJob` 那种「无 Redis 就整体跳过」在 `stellar.redis.enabled=false` 下会变成完全不清理，对保留期任务风险更大。

