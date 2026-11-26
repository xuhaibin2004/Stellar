# New Stellar（繁星阁）后端全量深度审计与功能缺口报告

> **审计基准与验证方法**：基于当前工作区实际源码与配置静态审计（含 2026-11-22 负载测试后的最新代码改动），并于 **2026-11-24** 在 `backend/` 实测执行 `.\mvnw.cmd -B test`。**已排除旧报告中已被代码修复的过时项**（如 `V28__report_and_notification_dedupe.sql` 举报/通知唯一键、`AnswerServiceImpl.accept` 悲观锁与死锁重试、`ReadWriteDataSourceConfiguration` 读写池分离、`RedisViewCounter` Lua `GETDEL+SREM`、`ResilientSseBroadcastManager` 假阳性修复及 `DispatcherType.ASYNC/ERROR` 放行）。

---

## 一、构建与测试基线（实测结果）

执行命令：`.\mvnw.cmd -B test`（工作目录：[backend](file:///D:/项目/Project/New%20Stellar/backend/pom.xml)）  
结果：**13 个模块 `BUILD SUCCESS`，共 87 个测试类 / 417 个测试用例全部通过（0 Failures / 0 Errors / 0 Skipped）**，耗时 `02:06 min`：

| 模块 | 测试类数 | 用例数 | 覆盖现状与局限 |
| :--- | :---: | :---: | :--- |
| `common-core` | 7 | 41 | 含 `CorePurityTest` 与纯函数工具类单测 |
| `common-api` | 3 | 7 | 含 `ApiPurityTest` 与 `ErrorCode` 单测 |
| `common-web` | 13 | 58 | **无** `LocalFileStorage`、`WebMvcConfig`、`CorsConfig`、`RedisCacheStore`、`MyBatisPlusConfig` 测试；`ReadWriteDataSourceConfigurationTest` 未测 Bean 装配与 MyBatis 真实路由 |
| `common-security` | 8 | 42 | **无** `RedisTokenRevocationStore`、`RestAuthenticationEntryPoint`、`RestAccessDeniedHandler` 测试 |
| `gateway` | 5 | 113 | 全部集成测试禁用 Nacos/Sentinel；未串联 `NettyRoutingFilter` 验证 XFF 透传 |
| `identity-service` | 18 | 66 | **0 个 Controller/安全过滤链测试**；核心 Service（`TokenService`、`TwoFactorServiceImpl`、`FollowServiceImpl`、`AccountDeletionServiceImpl`、`AccountExport*`、`AccountSecurity*`、`BlockServiceImpl` 等）基本无单测 |
| `content-service` | 13 | 41 | 全为 Mock + H2（禁用 Flyway）；**0 个 Controller 测试**；`PostServiceImpl`、`QuestionServiceImpl`、`SearchServiceImpl`、`RecommendationServiceImpl`、`Comment*ServiceImpl`、`TaxonomyAdminServiceImpl` 等无测试 |
| `governance-service` | 6 | 14 | **0 个 Controller 测试**；`ModerationServiceImpl`、`PunishmentServiceImpl`、`ReviewServiceImpl`、`AnnouncementServiceImpl`、`StatisticsServiceImpl`、`ModerationLogServiceImpl` 均 0 测试 |
| `notification-service` | 11 | 27 | `NotificationSseIntegrationTest` 强制关闭 Redis（`stellar.redis.enabled=false`）；`MessageServiceImpl`、`NotificationDigestServiceImpl`、`NotificationPreferenceServiceImpl` 均无测试 |
| `mail-service` | 3 | 8 | **极其薄弱**：仅启动冒烟 + 架构门禁 + Converter 冒烟；`EmailDispatcher`、`EmailNotificationServiceImpl`、`AccountMailServiceImpl`、`EmailUnsubscribeServiceImpl`、`EmailSuppressionServiceImpl`、`EmailPreferenceServiceImpl` 等核心逻辑 **0 测试** |

---

## 二、P0 级严重缺陷（安全越权、核心流程断裂、数据丢失/损坏）

### 1. 网关 `XffSanitizeGlobalFilter` 被 Spring Cloud Gateway 内置过滤器静默剥离
- **位置**：[application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L28-L56)、[XffSanitizeGlobalFilter.java](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/java/com/stellarloft/gateway/XffSanitizeGlobalFilter.java#L23-L77)、[IpUtils.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/util/IpUtils.java#L36-L58)
- **问题**：网关未配置 `spring.cloud.gateway.server.webflux.trusted-proxies`。Spring Cloud Gateway 4.3.5 在未配置 `trusted-proxies` 时默认注册 `RemoveXForwardedHeadersFilter`，在 `NettyRoutingFilter` 转发前**移除所有 `x-forwarded-*` 请求头**。导致 `XffSanitizeGlobalFilter`（优先级最高）刚写入的真实客户端 `X-Forwarded-For` 被全部清空，下游服务 `IpUtils.getClientIp()` 只能读到网关内网 IP。
- **后果**：全站公网用户共享同一个网关 IP 限流桶（`login-ip:{ip}` / `oauth-cb-ip:{ip}` / `anonymous` 浏览去重），`t_login_audit` 登录审计 IP 失真，且与 [backend/README.md](file:///D:/项目/Project/New%20Stellar/backend/README.md#L134-L139) 描述完全不符。此外 `XffSanitizeGlobalFilter` 直接覆盖原 `XFF` 且透传未校验的 `Host`，也未适配「Nginx/ALB -> Gateway」前驱代理拓扑。

### 2. 跨微服务 SPI 孤立断链：账号注销清理与数据导出形同虚设
- **位置**：
  - 导出：[AccountExportProcessor.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AccountExportProcessor.java#L41-L50)、`content-service` 的 6 个 `*ExportProvider`、`notification-service` 的 `MessageExportProvider` / `NotificationExportProvider`
  - 注销：[AccountDeletionServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountDeletionServiceImpl.java#L52-L84)、[MessageCleanupParticipant.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/MessageCleanupParticipant.java#L19-L48)、[NotificationCleanupParticipant.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationCleanupParticipant.java#L24-L59)
- **问题**：
  1. `identity-service` 通过 `List<AccountExportPartitionProvider>` 与 `List<UserDeletionParticipant>` 仅注入了**本地 JVM** 内的 Bean。`content-service`（6 个导出分区）与 `notification-service`（2 个导出分区 + 2 个注销清理器）**没有暴露任何 `/internal/**` HTTP/Feign 端点**，全部成为跨进程死代码。
  2. 用户请求数据导出时，`posts/questions/answers/comments/engagements/votes/messages/notifications` 全部静默缺失；且导出落在本地 `./data/exports`，多实例部署下载必 404。
  3. 用户注销后，其私信会话、消息、通知、偏好、摘要、帖子/问答/评论/投票/收藏/上传文件均未清理；`MailCleanupParticipant` 采用 fail-open 调用，且 [MailAccountCleanupServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/MailAccountCleanupServiceImpl.java#L48-L55) **未清理 `t_email_outbox`**，导致注销后已入队的 `TEST`/`SECURITY` 邮件仍可发出且保留收件邮箱 PII；[UserMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/UserMapper.java#L58-L62) 匿名化亦未清空 `totp_required`、`banned_until`、`muted_until`、`punish_reason`。
  4. **额外致命 Bug**：[NotificationCleanupParticipant.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationCleanupParticipant.java#L53-L57) 使用摘要主表 ID 列表（`digest_id`）调用 `notificationDigestItemMapper.deleteByIds(ids)`，误按明细表主键 `id` 删除（既留存孤儿行又可能误删他人数据），应改为 `WHERE digest_id IN (...)`。

### 3. 头像上传与静态资源跨服务路由错位（生产必 404）
- **位置**：[UserController.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/UserController.java#L85-L88)、[application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L75-L90)、[SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/SecurityConfig.java)、[LocalFileStorage.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/storage/LocalFileStorage.java#L36-L41)
- **问题**：
  - 头像上传请求由 `identity-service`（8094）处理并保存到其本地目录 `./uploads/avatars/...`，但网关只将 `/uploads/**` 路由到 `content-service`（8090），且 `identity-service` 的 `SecurityConfig` 也未放行 `/uploads/**`。一旦分离目录或多容器部署，全站头像访问直接 404。
  - `LocalFileStorage.save` 只校验 `target.startsWith(baseDir)` 而非 `target.startsWith(dir)`，允许 `filename` 中 `../` 跨 `category` 子目录写文件；多实例下帖子配图同样存在跨节点 404。

### 4. 版主垂直越权漏洞（`ModerationServiceImpl.assertCanModerate` 故障开放）
- **位置**：[ModerationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationServiceImpl.java#L202-L223)、`governance-service` `UserFeignFacade`
- **问题**：`assertCanModerate` 调用 fail-open 的 `userService.findBriefs`（超时/报错返回 `Map.of()`）。当版主 `UserBrief` 命中本地缓存而 `ADMIN` 作者未命中缓存且此时 `identity-service` 发生瞬断/超时时，`author` 为 `null` 被误判为「已注销用户孤儿内容」，**放行 `MODERATOR` 隐藏、锁定、取消置顶甚至逻辑删除 `ADMIN` 发布的内容**；同时 `operator` 未校激活态且信任 JWT 中可能已过期的 `role`。

### 5. 封禁用户未即时踢下线、JWT 吊销旁路与 `dev,cloud` 密钥防线形同虚设
- **位置**：[UserServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L448-L466)、[RedisTokenRevocationStore.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/revocation/RedisTokenRevocationStore.java#L102-L113)、[AccountSessionServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountSessionServiceImpl.java#L48-L64)、[IdentitySecurityValidationConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/IdentitySecurityValidationConfig.java#L47-L58)、[JwtSecretGuard.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/autoconfigure/JwtSecretGuard.java#L38-L40)
- **问题**：
  1. `UserServiceImpl.ban` 未调用 `userTokenService.revokeAllByUserId` 和 `TokenRevocationStore.revokeAll`，被封禁用户仍可在 access token 30 分钟内及 14 天 refresh 周期内访问未校验 `requireActiveUser` 的接口（含修改资料、上传头像、修改密码/邮箱、导出数据、关注/拉黑、回答采纳 `AnswerServiceImpl.accept`、保持已建连 SSE 等）。
  2. 用户主动踢除单个登录设备（`AccountSessionServiceImpl.revoke`/`revokeOthers`）仅吊销刷新令牌，未吊销对应 access token。
  3. `AuthService.refresh` 未开启 `@Transactional` 且先 `rotate` 落库新 refresh token 再检查 `requireLoginAllowed`，被封禁用户调用刷新也会在库中留下新令牌；且未校验 `totpRequired == 1 && !twoFactorService.isEnabled`，可绕过管理员强制 2FA。
  4. `TokenService.rotate` 无 Refresh Token Reuse Detection（重放已轮换令牌不会触发会话家族全吊销与审计告警）。
  5. `RedisTokenRevocationStore.markChallengeUsed` 在 Redis 异常或 `ttl <= 0` / `jti == null` 时 fail-open 返回 `true`，允许 5 分钟有效期的 2FA `challenge` JWT 被无限重放；`InMemoryTokenRevocationStore.markChallengeUsed` 同理。
  6. 所有 `application-cloud.yml` 注释均写 `SPRING_PROFILES_ACTIVE=cloud 或 dev,cloud`，一旦带上 `dev`，`JwtSecretGuard`、`InternalTokenGuard`、`IdentitySecurityValidationConfig` 会因 `acceptsProfiles(Profiles.of("dev"))` 全部失效，导致生产暴露源码硬编码 JWT/Internal 默认密钥与派生 TOTP 密钥。

### 6. IP 限流重置旁路与全站大面积 TOCTOU 非原子限流
- **位置**：[AuthService.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L192,L246-L250,L263-L267,L312-L321)、[RedisSlidingWindow.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/redis/RedisSlidingWindow.java#L41-L58,L103)
- **问题**：
  1. `AuthService.loginInternal` 虽已改用原子 `tryAcquireAll`，但任意一次登录成功都会执行 `loginRateLimiter.reset(ipWideKey)`（第 249 行）。攻击者只需每尝试 29 次撞库就登录一次自己的账号，即可**无限清零同 IP 限流计数**。
  2. 其余几乎所有限流仍停留在**「先 `check/count` 后 `record/insert`」两步非原子竞态**（TOCTOU）：`AuthService`（`verifyTwoFactor` / `enrollTwoFactorEnable`）、`TwoFactorServiceImpl`、`AccountPasswordServiceImpl.change`、`AccountSecurityServiceImpl`、`OAuthServiceImpl`（`oauth-cb-ip`）、`Comment*ServiceImpl`（`RedisCommentRateLimiter`）、`UploadController`（`RedisUploadRateLimiter`）、`MessageServiceImpl`（[RedisMessageRateLimiter.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/RedisMessageRateLimiter.java#L33-L43)）、`ReportServiceImpl`、`EmailNotificationServiceImpl.enqueueTest/enqueue`。
  3. 每日内容配额同样 TOCTOU 并发可超限，且 `CommentServiceImpl`/`QuestionCommentServiceImpl`/`AnswerCommentServiceImpl` 各自只统计单张表，**用户每日可发布 3 倍评论限额**。
  4. `RedisSlidingWindow.tryAcquireAll` 传多 Key 未加 `{hash_tag}`，**Redis Cluster 环境下必然抛 `CROSSSLOT` 降级为单机内存限流**；且所有 `InMemory*RateLimiter` / `localWindows` / `InMemoryViewDeduper` / `InMemoryCacheStore` / `InMemoryTokenRevocationStore` 对动态高基数 Key 均存在内存只增不减的泄漏风险。

### 7. 跨服务直接查 17 张表 & 运营统计关键指标失真
- **位置**：`governance-service` `StatisticsMapper.java`、`content-service` [BufferedViewWriteBuffer.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/BufferedViewWriteBuffer.java#L23)、[PostViewServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostViewServiceImpl.java#L47-L54)
- **问题**：
  1. 五个服务的 `*Application.java` 注释均宣称「独立 Schema `stellarloft_*`」，实际 `application-dev.yml` 与 `application-cloud.yml` 全部共库 `stellarloft`；`StatisticsMapper`（跨读 `identity`/`content`/`mail` 17 张表）、`SearchMapper`（直查 `t_user`）、`RecommendationMapper`（直查 `t_user`、`t_user_block`）、[MailUserDirectoryMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/map/MailUserDirectoryMapper.java#L16-L20)（直查 `t_user`）依然强耦合跨库表。
  2. 默认开启 `stellar.view.buffered=true` 后，浏览去重仅写 Redis，`t_post_view_daily` / `t_question_view_daily` 永不落库，导致后台统计 **`visitors` 与 `activeUsers` 趋势永久为 `0`**。
  3. `StatisticsMapper` 评论总数与趋势漏算 `t_answer_comment` 与 `t_question_comment`；`overview.bannedUsers` 未过滤已过期临时封禁；且未排除父帖子/父问题/父回答已被删除的孤儿评论与互动，全表扫描缺索引。

---

## 三、P1 级重要缺陷（并发、事务、一致性、缓存、消息与邮件）

### 1. 并发竞态、InnoDB 死锁与快照读 Bug
- **私信建会话 409 冲突**：`MessageServiceImpl.findOrCreateConversation` 在默认 `REPEATABLE_READ` 事务内捕获 `uk_pair` `DuplicateKeyException` 后仍使用普通 `SELECT`，读到事务起始快照返回 `null`，直接抛 `409 / 20005`（已见于 11-22 压测 S12）。
- **注册/OAuth 并发撞键误报**：`AuthService.register` 与 `OAuthServiceImpl.bindGitHub` 在 `@Transactional` 捕获 `DuplicateKeyException` 后于同一 `REPEATABLE_READ` 快照中重查，误走 [GlobalExceptionHandler.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/exception/GlobalExceptionHandler.java#L95-L100) 返回硬编码的 `USERNAME_EXISTS`（即便冲突在 `email`/`phone` 或其他唯一键）。
- **回答投票缺 `READ_COMMITTED`**：[AnswerCommentVoteCmdExe.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/answer/command/AnswerCommentVoteCmdExe.java#L67-L68) 与 [CommentVoteServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentVoteServiceImpl.java#L63-L64) 已切换 `ISOLATION_READ_COMMITTED` 避死锁，而 `AnswerVoteCmdExe` 仍用默认 `REPEATABLE_READ` 调 [AnswerVoteGatewayImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/gateway/impl/AnswerVoteGatewayImpl.java#L45-L68) 相同 SQL 模式且无重试。
- **点赞/收藏计数回读陈旧快照**：`InteractionServiceImpl` 的 `insertLikeIfAbsent` / `insertFavoriteIfAbsent` 先 `selectCount` 建立 RR 快照，撞键后再读 `countLike`/`countFavorite` 返回旧值。
- **内容/评论并发状态变更双倍计分与覆写**：`PostServiceImpl` / `QuestionServiceImpl` / `AnswerServiceImpl` 的 `publish`、`approveReview`、`rejectReview`、`setHidden`、`delete`、`moderateDelete`、`update` 及三类 `*CommentServiceImpl.delete`/`moderateDelete` 均缺少 `FOR UPDATE` 或条件 `WHERE status = ?` 与影响行数校验，并发审核/发布/删除会**双倍加减板块/标签/作者计数、声望与热度**。
- **私信未读清零与末条预览覆盖竞态**：`MessageServiceImpl.markRead` 与并发 `send` 交替执行时，[ConversationMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/ConversationMapper.java#L21-L45) `clearUnread` 可能将并发刚加的 `1` 清零而消息 `is_read=0`；`updateLastMessage` 缺少 `last_message_id < #{messageId}` 条件可乱序覆盖预览。
- **关注业务 AB-BA 死锁与竞态**：`FollowServiceImpl.follow`/`unfollow` 与 [FollowCleanupParticipant.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/FollowCleanupParticipant.java#L39-L46) 未按规范 ID 顺序更新行锁可能互锁；`MAX_FOLLOWING = 500` 存在 TOCTOU；关注后对方注销导致 `unfollow` 报 404 永久占名额；`followerCount` 返回更新前加减估算值。
- **举报并发重复受理**：`ReportServiceImpl.resolve` 更新未带 `WHERE status = 'PENDING'` 或行锁，并发处理会写双份审计日志与双条通知，且缺少角色层级/自处理（版主驳回对自己的举报）校验。

### 2. 跨进程缓存失效缺失（`UserSnapshotCache` / 公告 / 标签 / 推荐）
- **`identity-service` 零调用 `UserSnapshotCache.evict(userId)`**：修改昵称、换头像、封禁/解封、关注/取关、注销匿名化均不清理 `cache:user:{brief,level,snapshot,followees}:*` 缓存，且 `content-service` 在发帖/答/问调整计数后也不驱逐 `authorSnapshot`（影响新用户先审后发规则）；`UserSnapshotCache.activeUserIds` 使用 32 位 `List.hashCode()` 存在碰撞（如 `["0n"]` 与 `["20"]` 同 key `cache:user:names:65d:1`）且永不驱逐。
- **公告/标签/推荐缓存无失效**：`AnnouncementServiceImpl`（`ann:published:*`、`ann:latest:1..5`）、[TagServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L57-L66)（`tag:hot:*`）、`RecommendationServiceImpl`（`rec:feed:*` / `rec:related:*`）在删改、隐藏、重命名、合并后均不清理缓存；且推荐缓存按 `{page}:{pageSize}` 整池重算，无法翻页复用。

### 3. 长事务持锁调用 Feign / HTTP / BCrypt 与异步事件无 Outbox 静默丢数据
- **事务内外部调用**：`governance`（`ReviewServiceImpl`、`ModerationServiceImpl`、`PunishmentServiceImpl`）、`content`（`TaxonomyAdminServiceImpl`）、`identity`（`OAuthServiceImpl.bindGitHub`、`AccountSecurityAdminServiceImpl`、`AccountDeletionServiceImpl`、`AccountPasswordServiceImpl`、`AccountSecurityServiceImpl`、`TwoFactorServiceImpl`、`AuthService.register`）大量在 `@Transactional` 内执行 Feign RPC、GitHub HTTPS 请求或 BCrypt 计算；极易在网络抖动时打满 Hikari 连接池并造成跨库提交/本地回滚的审计分裂（Split-Brain）。
- **无事务性 Outbox 静默丢事件**：`UserSyncEventListener`、`NotificationEventForwarder` 全采用 `@Async + AFTER_COMMIT + fail-open`；跨服务声望、发帖数、徽章、通知在下游重启或线程池满时**永久静默丢失**，且声望同步乱序到达可能触发 `0` 截断漂移。
- **读写分离配置与路由风险**：[ReadWriteDataSourceConfiguration.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/ReadWriteDataSourceConfiguration.java#L75-L104) 绑定 `HikariDataSource` 仅支持 `jdbc-url`（误配 `url` 静默无效），不会暴露双池监控/健康检查，未对 `readPool` 默认 `readOnly=true`；HTTP `GET` 无 `@Transactional` 时强制走 `READ` 池，而 [InternalUserController.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/InternalUserController.java#L56-L59) 的 `GET` 触发惰性解封 `UPDATE`，在只读从库部署下必然失败；多实例总 Hikari `maximum-pool-size`（单实例 5 服务合计已达 130）2 实例即超 MySQL 默认 `151`。

### 4. 邮件、通知、SSE、调度与内容业务细节缺陷
- **邮件投递重复风险与配额问题**：`EmailDispatcher` 将 `transport.send` 与 `markSent` 包在同一 `try` 中，若发信成功后数据库瞬间抖动会触发重试重发；`SMTP` 无连接池逐封新建 TLS 会话；[MailProperties.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/config/MailProperties.java#L53-L102) 与 `EmailDispatcher` 混用 JVM 默认 `LocalDateTime.now()` 与 `Asia/Shanghai` 导致跨时区免打扰偏移；[SmtpMailTransport.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/gateway/impl/SmtpMailTransport.java#L38) 忽略 `message.from()`；`SECURITY` 类高优邮件占用普通用户每小时 10 封配额；硬退信遍历未递归 `failedMessages` 的 cause 链；无邮箱用户在注销/2FA 场景无阻断反而假返回邮件已发。
- **通知、SSE 与私信稳定性**：
  - `NotificationStreamService` 的 `register` 与 `remove` 对 `CopyOnWriteArrayList` 与 `ConcurrentHashMap` 同步不一致，极端并发下新建连接被孤立（收不到心跳与推送）；单线程 `heartbeatExecutor` 易被慢连接阻塞。
  - [ResilientSseBroadcastManager.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/ResilientSseBroadcastManager.java#L113-L114) 首次订阅成功后取消重试任务，运行期 Redis 断连不再由其主动巡检兜底；网关全局 `300s response-timeout` 定期切断 SSE 长连接。
  - [MessageStreamListener.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/listener/MessageStreamListener.java#L35-L42) 用 `Map.of(...)` 拼装 SSE 负载，若 `senderNickname` 等字段为 `null` 直接抛 NPE 丢帧；`NotificationServiceImpl.findActor` 遇 `identity-service` 失败或 `actorId==null` 时直接丢弃/NPE。
  - [InternalNotificationEventController.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/controller/InternalNotificationEventController.java#L64) 每次请求同步开/提交一次空 MySQL 事务只为触发 `AFTER_COMMIT`。
- **无分布式锁的多实例调度 & 批处理隐患**：`IdentityDataCleanupJob`（无 `LIMIT` 批量删）、`EmailDispatcher`（无 `SKIP LOCKED`）、[ViewFlushJob.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/ViewFlushJob.java#L34-L59)（先 `GETDEL` 全部浏览增量再逐条 UPDATE，异常即丢整批数据，停机无 `@PreDestroy` 回刷）、`NotificationDigestScheduler`（硬上限 `10,000` 人/小时且丢失 `answer_comment_id`/`question_comment_id`）均缺分布式锁协调。
- **内容工作流漏洞**：
  - [TagServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L246-L257) 允许删除仍关联在 `DRAFT`/`PENDING`/`REJECTED` 内容上的空计数标签；标签名不校验敏感词；可将旧草稿发布/审核通过到已停用板块。
  - 删除帖子/问题/回答不级联软删子评论，也不清理互动/投票行；`SearchMapper` 对正文截取 `LEFT(content_md, 8000)`（正文上限 10 万字）导致 8000 字后命中结果高亮缺失；全站内容查询与搜索未过滤 `BANNED`/`DISABLED` 作者内容；`MentionServiceImpl` 不拦截已拉黑用户的 `@` 骚扰。
- **公告审计记账错误**：[AdminAnnouncementController.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminAnnouncementController.java#L78-L97) 未传当前操作管理员 `userId`，导致发布/归档/删除全在 `t_moderation_log` 中误记为原创建人。

---

## 四、P2 级契约与边界问题

1. **契约与状态码违约**：
   - `SentinelGatewayConfig` 返回 `"code":429`，与 [ErrorCode](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/common/api/ErrorCode.java#L58) `TOO_MANY_REQUESTS(30002)` 不符；`stellar-gateway-gw-api-rules.json` 未配置 HTTP Method 导致读写规则混串、路径未匹配新版投票/会话路由。
   - [RemoteErrors.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/remote/RemoteErrors.java#L31-L49) 会把下游非 2xx 中的 `"code":0` 译为 HTTP 200，且将服务间 `X-Internal-Token` 失败（401）透传成终端用户的 401（导致前端误踢登录）。
   - [JacksonConfig.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/JacksonConfig.java#L54-L66) 反序列化带偏移时间仅截断未做 `.atZoneSameInstant(ZONE)` 转换（如 `Z` 时间少算 8 小时）。
   - [InternalMailController.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/controller/InternalMailController.java#L54-L122) 依赖无校验注解的 `common-api` DTO 导致 `@Valid` 失效，`null` 字段抛 500 NPE；[ReviewController.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/ReviewController.java#L85-L140) 6 个方法均漏写 `@Valid`。
2. **安全配置与残余入口**：
   - `identity-service` [SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/SecurityConfig.java#L67-L68) 遗留无实现类的 `/api/v2/account/deletion/**` `permitAll()`；`mail-service` `SecurityConfig` 漏放行 `/error` 与 `DispatcherType.ERROR`；全站 Swagger `/v3/api-docs/**` 在内网直连端口均未按环境关闭。
   - `application-cloud.yml` 硬编码云端 IP `175.24.132.52` 且与 [JwtSecurityAutoConfiguration](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/autoconfigure/JwtSecurityAutoConfiguration.java#L56-L65) / `CacheSupportConfiguration` / `README.md` 的 Redis 默认开关口径不一致。
3. **死代码与工具边界**：[IdentityUserApi.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/identity/api/IdentityUserApi.java) 全库零引用；[ModerationAction.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L120-L129) `targetTypeOf(null)` 抛 NPE；[ImageTypes.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/main/java/com/stellarloft/common/util/ImageTypes.java#L49-L56) `extensionOf(null)` 抛 NPE；[CorsConfig.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/CorsConfig.java#L20-L33) 与网关 CORS 规则不一致；`t_post` / `t_question` / `t_tag` 高频排序索引缺少 `is_pinned` 等覆盖列。

---

## 五、后端缺失功能清单

### 1. 业务与用户域缺失
- **手机号与注册验证完整闭环**：仅支持手机号注册/登录，但缺少 `phone_verified_at`、短信 OTP 发送与校验、换绑/解绑手机、手机号找回/重置密码；注册不发验证邮件、高危操作对无邮箱（纯手机/GitHub 无邮箱）用户阻塞。
- **跨服务「数据导出」与「账号注销」真实全量闭环**：打通 `content` 与 `notification` 的内部 RPC 清理/导出能力，覆盖外发邮件 PII 清理与本地/云端附件回收。
- **评论编辑、置顶与富文本/附件扩展**：三类评论表均预留 `updated_at` 但无编辑接口；帖子无版本编辑历史（Edit History）、无定时发布、无投票/附件，问答无问题收藏/关注/草稿箱，互动无收藏夹分组、无基于问答的推荐。
- **全局屏蔽（Block）拦截扩域**：目前仅拦截私信，未拦截关注、`@提及` 通知、个人主页/搜索/内容互动骚扰。
- **用户私信与邮件通知扩展**：无用户端撤回/删除单条私信或隐藏会话能力；无用户登录历史自主查询；摘要快照缺问答评论跳转 ID。

### 2. 平台治理、运营与风控缺失
- **申诉（Appeal）系统**：用户对封禁、禁言、驳回审核、内容隐藏/删帖无提交申诉与后台审理流程。
- **自动化到期解封/解禁**：临时封禁/禁言仅靠「惰性登录/发帖触发恢复」，缺定时扫描恢复与到期审计/通知。
- **动态敏感词词库**：目前仅靠启动环境变量静态加载，缺敏感词表、后台增删改查 API 及动态热更新同步（Nacos / Redis Pub/Sub）。
- **角色/状态/徽章/积分运营 API**：用户升迁版主/管理员、`DISABLED` 禁用管理、徽章 CRUD、管理员人工调分目前仅能手工执行 SQL 或种子脚本；缺用户登录审计日志 `t_login_audit` 查询接口（写后即盲）；缺审计日志导出与按目标/时间区间过滤；缺批量审核/批量处置/同目标关联举报自动收敛；缺公告定时发布、已读记录、重要公告强制弹窗推送。
- **搜索与标签治理增强**：搜索缺少按板块/标签/作者/时间范围/是否已解决过滤、缺按热度/点赞排序、缺标签匹配帖子；标签缺管理员新建/禁用/别名管理与关注订阅。

### 3. 架构隔离、存储与基础设施缺失
- **真正的库表垂直拆分**：独立出 `stellarloft_{identity,content,governance,notification,mail}` 五库并由各服务自管 Flyway，彻底消除 `StatisticsMapper` 等 4 处跨服务直连 SQL 与无外键风险。
- **可靠异步事件（Transactional Outbox / MQ）**：替代 `AFTER_COMMIT + @Async + fail-open` 直调 Feign，提供幂等 Key、指数退避重试、死信队列及计数对账任务。
- **对象存储（OSS / S3 / MinIO）实现**：扩展 `FileStorage` 支持删除/存在检查与对象存储直传/预签名，替代不可扩展的 `LocalFileStorage`；补充媒体元数据表与孤儿文件定期 GC 清理。
- **网关企业级能力**：按 IP/用户维度的精细限流（Sentinel `paramItem`）、`X-Request-Id` 全链路透传、网关统一异常 `ErrorWebExceptionHandler`（JSON `{code,message,data}`）、生产级 `trusted-proxies` 链路与安全响应头。
- **分布式锁统一抽象与真正的读写分离**：在 `common-web` 提供分布式锁（Redisson 或 Spring Integration / Lua Lock）护航各服务定时任务；支持真实主从 `read.jdbc-url` 与全服务只读事务规范标注。

### 4. 可观测性与质量保障缺失
- **可观测性全面缺失**：全仓库 6 个可运行服务均未引入 `spring-boot-starter-actuator`，无 `/actuator/health` 探针、Prometheus 指标、Micrometer/OTel 链路追踪（Gateway -> Service -> Feign -> Async）。
- **自动化验证断层**：全库测试多为 H2 + Mockito（417 用例中 0 个控制器权限测试、0 个真实 MySQL `REPEATABLE_READ` 并发/Flyway 校验测试、0 个真实 Redis 集成测试）；与前端或契约对照的 OpenAPI 聚合及 CI 门禁流水线亦未建齐。
