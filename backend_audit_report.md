# New Stellar（繁星阁）后端全量深度审计与功能状态报告

> **审计基准与验证方法**：基于 `D:\项目\Project\New Stellar\backend` 当前实际源码、配置与 Flyway 迁移脚本（`V1`–`V43`、`V45`–`V53`，共 52 份迁移脚本，`V44` 缺失）全量静态审计，并于 **2026-12-01** 在 `backend/` 实测执行 `.\mvnw.cmd -B -o verify`。  
> 本次重写已根据当前代码现实清理了 2026-11-24 旧版报告中已落地解决的历史问题，并新增了本轮重构/扩展过程中新引入或仍未收口的 P0/P1/P2 缺陷与功能边界盘点。

---

## 一、构建、迁移与测试基线（实测结果）

### 1.1 离线全量构建与单测实测

执行命令：`Set-Location backend; .\mvnw.cmd -B -o verify`（[pom.xml](file:///D:/项目/Project/New%20Stellar/backend/pom.xml)）  
实测结果：**13 个 Maven 模块全部 `BUILD SUCCESS`，共 292 个测试类 / 1,843 个测试用例全部通过（`0 Failures / 0 Errors / 0 Skipped`）**，总耗时 `03:15 min`。

> [!WARNING]
> **验证边界声明**：当前全部 1,843 个自动化用例均运行在 **H2 `MODE=MySQL` + Mock（或 `stellar.redis.enabled=false` + 禁用 Nacos/Sentinel）** 环境下——**尚未包含真实 MySQL 8.0、真实 Redis（单机/Cluster）与 Nacos 服务发现的在线联调测试**。后文 P0-1（[RedisViewCounter.renew()](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/RedisViewCounter.java#L224-L229) 在真实 Redis 下 100% 失败）正是被 Mockito 单测掩盖的典型真库盲区。

| 模块 | 测试类数 | 用例数 | 耗时 | 现状与主要覆盖盲区 |
| :--- | :---: | :---: | :---: | :--- |
| `common-core` | 10 | 70 | 2.708 s | 含 `CorePurityTest` 及 Aho-Corasick 敏感词/脱敏/魔数单测；`TextSnippets` 无单测，`ImageTypesTest` 缺 `null` 边界 |
| `common-api` | 10 | 48 | 1.052 s | 含 `ApiPurityTest`、敏感词/通知事件/治理动作枚举契约测试；缺通用 `ErrorCodeTest`、`ReportTargetTypeTest` |
| `common-web` | 28 | 148 | 8.787 s | 已补齐 `LocalFileStorageTest`、Outbox 6 个单测、`RedisLeaseLockTest`、`RedisSlidingWindowTest`、缓存与动态词库同步单测；**仍无** `CorsConfig`、`WebMvcConfig`、`MyBatisPlusConfig`、`OpenApiConfig`、`RedisCacheStore`、`RedisStartupCheck`、`ReadWriteDataSourceHealthIndicator`、`DataSourcePoolBudgetValidator`、`OutboxHealthIndicator`、`AfterCommitExecutor` 单测，`ReadWriteDataSourceConfigurationTest` 仍未测 `routingDataSource` 与 MyBatis 实际路由 |
| `common-security` | 10 | 57 | 4.162 s | 已补齐 `JwtSecretGuardTest`、`InternalTokenGuardTest`、`SecurityProfilesTest`、`RedisTokenRevocationStoreTest`、`InMemoryTokenRevocationStoreTest`；**仍无** `RestAuthenticationEntryPoint`、`RestAccessDeniedHandler` 单测，`RedisTokenRevocationStoreTest` 未测 `revokeAll` / `blacklist` |
| `mail-service` | 17 | 69 | 14.149 s | 脱离旧报告「极其薄弱」状态：已补 `EmailDispatcherTest`、`AccountMailServiceImplTest`、`EmailNotificationServiceImplTest`、`SmtpMailTransportTest`、`SmtpConnectionPoolTest`、`MailBounceClassifierTest`、`InternalMailControllerTest` 等；**仍无** `EmailController`、`AdminSuppressionController`、`EmailPreferenceServiceImpl`、`EmailSuppressionServiceImpl`、`EmailUnsubscribeServiceImpl` 测试 |
| `identity-service` | 76 | 390 | 25.149 s | 已覆盖注销/导出、2FA、会话与令牌轮换、防复用、登录审计、徽章 CRUD、到点解封/解禁、双向屏蔽、敏感词三防线；**仅有** `IdentityBootstrapSmokeTest` 做 `MockMvc` 测试，17 个控制器（含 `AuthController`、`UserController`、`AccountDeletionController`、`AccountSessionController`、`OAuthController`、`TwoFactorController` 等）及 `FollowServiceImpl`、`AccountTokenServiceImpl`、`LeaderboardServiceImpl` 无直接测试 |
| `content-service` | 66 | 463 | 46.528 s | 已覆盖敏感词热更新、标签治理与关注（V51/V52）、搜索过滤与 SQL 门禁、全局拉黑、并发锁/级联删除、`ViewFlushJob`、Outbox 投递；**仅** `AdminTag` / `Tag` / `Search` / `Recommendation` / `InternalAccountExport` / `InternalModerationTarget` 有控制器测试，核心读写控制器（`PostController`、`QuestionController`、`AnswerController`、`*Comment*Controller`、`InteractionController`、`UploadController`、`BoardController` 等 16 个）及 `BoardServiceImpl`、`QuestionServiceImpl`、`PostViewServiceImpl`、`QuestionViewServiceImpl`、`RedisCommentRateLimiter` 无直接测试 |
| `governance-service` | 33 | 249 | 25.127 s | 已覆盖敏感词与安全门禁（`MockMvc`）、日志筛选导出、公告排期/弹窗/已读、批量审处与举报收敛、Outbox 与审计对账；14 个控制器中 **6 个零测试**（`AdminAnnouncementController`、`AdminReportController`、`ReportController`、`AdminStatisticsController`、`AdminMessageController`、`InternalAccountPurgeController`），**0 个单测**覆盖 `StatisticsServiceImpl`、`UserFeignFacade`、`RedisReportRateLimiter`、`GovernanceOutboxHandler`/`RelayJob`；`ReviewServiceImpl.approve/reject` 与 `PunishmentServiceImpl.ban/unban/mute/unmute` 无直接单测 |
| `notification-service` | 36 | 185 | 54.642 s | 已覆盖私信撤回/单向删/隐藏（V46）、V36 摘要 SQL、SSE 集成（`NotificationSseIntegrationTest` 关闭 Redis）、`InboxGuard`、`ResilientSseBroadcastManager`、`NotificationBlockCleanupSqlTest`；`MessageController`、`ConversationController`、`NotificationController`、`NotificationDigestController`、`NotificationPreferenceController` 等 **6 个控制器**及 `NotificationPreferenceServiceImpl`、`NotificationExportProvider`、`NotificationAccountPurgeService`、`NotificationDigestScheduleMapper` SQL 仍无测试 |
| `gateway` | 6 | 164 | 12.426 s | 已补 `GatewayForwardedHeadersIntegrationTest` 及 133 条路径/CORS/去重矩阵测试；全部 `@SpringBootTest` 均禁用 Nacos 与 Sentinel，未测真实 `NettyRoutingFilter` 转发链路 |

### 1.2 数据库迁移与门禁基线

- 5 个业务服务仍共用单库 `stellarloft`，仅 [content-service/application.yml](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/application.yml#L18-L21) 启用 Flyway 统一管理迁移（共 **52 份 SQL**：`V1`–`V43` 与 `V45`–`V53`，其中 `V44` 跳号未用），其余 4 个服务均关闭 `flyway.enabled`。
- 架构与边界门禁（`ArchitectureGateTest`、`CorePurityTest`、`ApiPurityTest`、`CrossDomainReadOnlyMapperTest`、`StatisticsMapperBoundaryTest`、`MailUserDirectoryMapperBoundaryTest`）在全仓构建期均已生效且通过。

---

## 二、2026-11-24 旧审计项收敛核查矩阵

| 原报告问题 | 当前状态 | 实际代码落盘核查结果 |
| :--- | :---: | :--- |
| Gateway `RemoveXForwardedHeadersFilter` 剥离 XFF | **已修复** | [gateway/application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L36-L47) 配置 `trusted-proxies`（非空且拒绝 `.*`）并关闭自动写头；[XffSanitizeGlobalFilter.java](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/java/com/stellarloft/gateway/XffSanitizeGlobalFilter.java#L42-L160) 先剥离 11 类代理头再按可信链右向左提取客户端 IP 并写 `X-Real-IP` 兜底 |
| 跨服务导出与注销 SPI 孤立断链 & 摘要明细误删 | **已修复** | `content`、`notification`、`governance` 均已暴露 `/internal/account-export/{userId}` 与 `/internal/users/{userId}/*-data`；导出 ZIP 存 `t_account_export_archive` (`LONGBLOB`)；[NotificationDigestItemMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationDigestItemMapper.java#L14-L20) 已修复 `deleteByDigestIds(ids)`；`mail` 已清理 `t_email_outbox`（匿名行残留见 P0-3）；`anonymizeForDeletion` 已清 `totp_required`/`banned_until`/`muted_until`/`punish_reason` |
| 头像 `/uploads/avatars/**` 网关错位与路径穿越 | **部分修复** | 网关 `order 2` 已将 `/uploads/avatars/**` 路由至 `stellar-identity`，[identity SecurityConfig](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/SecurityConfig.java#L84-L85) 已放行 `GET/HEAD`；[LocalFileStorage.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/storage/LocalFileStorage.java#L87-L136) 已严格校验目录/单段文件名/符号链接并实现 `delete`。但**无 OSS/S3 实现**，多实例仍依赖共享挂载卷（见 P0-3） |
| 版主垂直越权（`assertCanModerate` 故障开放） | **多数已修复** | [ModerationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationServiceImpl.java#L410-L508) 与 [ReportServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReportServiceImpl.java#L426-L458) 已改用 `requireActiveUser` 实时查库验证激活态与 DB 角色，且 `roleOf`/`rolesOf` 仅豁免 `20004`；但 **`ReviewServiceImpl` 仍信任 JWT `role`**（见 P0-4） |
| 封禁踢下线 / 会话吊销 / 复用检测 / 2FA 挑战 / `dev,cloud` 守卫 | **已修复** | `UserServiceImpl.ban`/`updateRole`/`disableUser` 调用 `revokeAllByUserId`（`min_iat` + SSE 断开）；`AccountSessionServiceImpl` 调用 `revokeSession`；`TokenService` + `RefreshTokenReuseHandler` 实现 Reuse Detection；`AuthService.refresh` 先验状态/强制 2FA 再轮换；`markChallengeUsed` 已改为 **fail-closed**；[SecurityProfiles.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/SecurityProfiles.java#L15-L20) 修复 `dev,cloud` 绕过 |
| IP 限流重置旁路 / TOCTOU / 3 倍评论限额 / Cluster HashTag | **已修复** | [AuthService.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L290-L294) 登录成功不再清零 `ipWideKey`；各域限流统一走单键/带 `{hashTag}` 多键 Lua 原子 `RedisSlidingWindow`；[V32](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V32__content_daily_quota.sql#L1-L53) 将 3 类评论统一收敛为 `t_content_daily_quota` (`COMMENT`) 事务原子占位；内存退化组件均补 60s 周期清理 |
| `StatisticsMapper` 口径失真 & `t_*_view_daily` 永不落库 | **多数已修复** | `StatisticsMapper` 合并三类评论、过滤过期封禁与孤儿互动/评论；[ViewFlushJob.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/ViewFlushJob.java#L275-L301) 已批量回刷 `t_*_view_daily`。**但共享单库跨表查询仍未拆（反增至 19 外部表）**，且 **`RedisViewCounter.renew()` 新引入了 Redis 模式下计数无法落库的 P0 缺陷** |
| `REPEATABLE_READ` 冲突、状态锁序、私信未读/预览、`Follow` AB-BA | **多数已修复** | 注册/OAuth/会话冲突已改 `FOR UPDATE` 当前读，[GlobalExceptionHandler.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/exception/GlobalExceptionHandler.java#L95-L101) 返回 `DUPLICATE_RESOURCE`；内容状态迁改与举报收敛已加锁/CAS；私信 `markRead` 与 `updateLastMessageIfNewer` 已加锁序与 ID 保护；关注/取关/拉黑/注销统一用户 ID 升序锁。其余细粒度竞态见 P1-2 |
| 事务持锁外部调用 & `@Async` 丢事件 & 读写分离配置 | **多数已修复** | [V34](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V34__event_outbox.sql#L1-L48) 事务性 Outbox + `InboxGuard` 已覆盖通知/审计/声望/计数；治理处置与 `TaxonomyAdminServiceImpl` / `AuthService.register` / `OAuthServiceImpl.bindGitHub` 已将外部请求与 BCrypt 移出长事务；`ReadWriteDataSourceConfiguration` 已支持 `jdbc-url`、`readOnly=true`、预算校验（每实例总池 64）。剩余例外见 P0-2、P1-1、P1-5 |
| 邮件/通知/SSE/调度/公告审计/搜索截断（第 4 项细节） | **绝大多数已修复** | [EmailDispatcher.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/EmailDispatcher.java#L139-L160) `markDeliveryStarted` 租约与 `DELIVERY_UNKNOWN` 防重发、`SmtpConnectionPool`、统一 `MailClock`、`SECURITY` 免限流、`MailBounceClassifier` 递归、`NotificationStreamService` 原子快照与心跳异常兜底、`MessageStreamListener` `LinkedHashMap`、`AdminAnnouncementController` 传实际 `operatorId`、`SearchMapper` 去除了 `8000` 字 SQL 截断。仅剩少数边角问题见 P1/P2 |
| 原 P2 级契约与安全边界（Sentinel/RemoteErrors/Jackson/@Valid/YAML/NPE） | **几乎全部未修** | 除 `V47` 补齐日志导出与索引、`V33`/`V42` 补统计与拉黑索引外，Sentinel `"code":429`、Gateway `method` 缺失、`RemoteErrors`、`JacksonConfig`、`InternalMailController` `@Valid`、`mail` `/error` 漏放行、`/api/v2/account/deletion/**` 遗留、Swagger 未按 Profile 关闭、云端 IP 硬编码、`ImageTypes`/`ModerationAction` NPE、`IdentityUserApi` 死代码 **至今仍未修复** |

---

## 三、P0 级严重缺陷（生产可用性、数据一致性、越权风险）

### P0-1：默认 Redis 模式下 `RedisViewCounter.renew()` 参数错位，全站帖子/问题浏览计数永久无法回刷落库
- **位置**：[RedisViewCounter.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/RedisViewCounter.java#L93-L101), `#L215-L229`、[ViewFlushJob.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/ViewFlushJob.java#L198-L254)、[ViewKeys.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/ViewKeys.java#L31-L76)、[RedisViewCounterTest.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/test/java/com/stellarloft/content/support/view/RedisViewCounterTest.java#L144-L158)
- **缺陷根因**：
  1. `RENEW_LUA`（第 93–101 行）期待传入 **2 个 Key**：`KEYS[1]` 为 `receiptKey`（内容为 `token|delta`，Lua 校验 `string.sub(receipt, 1, len(ARGV[1])+1) == ARGV[1]..'|'`），`KEYS[2]` 为 `leaseKey`（写入新租约时间戳 `ARGV[2]`）。
  2. 但 `RedisViewCounter.renew(token, id, leaseKey)`（第 224–229 行）仅传了 **1 个 Key** `List.of(leaseKey.apply(id))`！脚本读取 `leaseKey`（值为时间戳而非 `token|delta`）必然不匹配，`RENEW_LUA` **恒定返回 `0`**（且若进入分支，`KEYS[2]` 为 `nil` 亦会直接触发 Redis Lua 报错）。
  3. [ViewFlushJob.renewPending()](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/ViewFlushJob.java#L234-L254) 仅对 `renewPost`/`renewQuestion` 返回 `true` 的记录执行写库和 ACK。在默认开启 `stellar.redis.enabled=true` 且 `stellar.view.buffered=true` 的生产环境下，**100% 的浏览增量会在 `renewPending` 被丢弃**，永远不会写入 `t_post.view_count` / `t_question.view_count` 与 `hot_score`，也无法触发 `ACK_LUA` 清理脏集合，最终随 `COUNT_TTL`（7 天）悄然丢失。
  4. **单测盲区**：`RedisViewCounterTest#renewExtendsOnlyMatchingReceiptLease` 使用 `mock(StringRedisTemplate.class)` 并显式断言了这个错误的单 Key 列表 `List.of(ViewKeys.questionLeaseKey(9L))`，导致构建期全绿却在真 Redis 上完全失效。
  5. **Redis Cluster `CROSSSLOT` 阻塞**：`ViewKeys` 生成的 `view:count:*`、`view:receipt:*`、`view:lease:*` 与全局集合 `view:dirty:post`/`view:dirty:question` **均无 `{hash_tag}`**，`INCREMENT_LUA`、`CLAIM_LUA`、`ACK_LUA`、`DISCARD_LUA` 均为多 Key Lua 脚本，在 Redis Cluster 环境下必然抛出 `CROSSSLOT Keys in request don't hash to the same slot`。

### P0-2：事务性 Outbox 状态回写缺少 `claim_id` 围栏，多实例慢投递可能覆写/丢失事件状态
- **位置**：[OutboxMapper.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/outbox/map/OutboxMapper.java#L52-L116)
- **问题**：
  - `OutboxMapper.markSending`（第 52–59 行）写入 `claim_id = #{claimId}`，且 `recoverStuck`（第 111–116 行）会在超过 `stuckMinutes`（默认 5 分钟）后把 `SENDING` 行重置回 `PENDING`（`claim_id = NULL`）供其他实例重领。
  - 与 `mail-service` 的 `EmailOutboxMapper`（全套状态更新均强制校 `AND claim_token = #{claimToken} AND lease_until >= #{now}`）不同，`OutboxMapper` 的 **`markSent`、`markSkipped`、`markFailed`、`markRetry` 四条终态/退避 SQL 均仅按 `WHERE id = #{id}` 更新**（第 71–109 行），完全未校 `AND status = 'SENDING' AND claim_id = #{claimId}`。
- **后果**：若实例 A 因 GC/下游慢响应持有事件超过 5 分钟触发 `recoverStuck`，实例 B 认领该行并正在重试或再次投递时，A 迟到的 `markRetry` / `markFailed` / `markSent` 会无条件覆写 `claim_id = NULL` 与状态，破坏 `attempts` 计数或导致两实例同时推进状态而丢事件/违背保序。

### P0-3：多实例非共享上传目录风险、无 2PC 注销半残状态与 `V40` 匿名验证码 PII 滞留
- **位置**：[LocalFileStorage.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/storage/LocalFileStorage.java#L26-L60)、[AccountDeletionServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountDeletionServiceImpl.java#L202-L216)、[AccountMailServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/AccountMailServiceImpl.java)、[MailAccountCleanupServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/MailAccountCleanupServiceImpl.java#L40-L59)
- **问题**：
  1. **无对象存储抽象实现**：`FileStorage` 仅存在 `LocalFileStorage`，且各服务默认 `STELLAR_UPLOAD_DIR: ./uploads`（[identity application.yml](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/resources/application.yml#L114)）。一旦 `identity` 或 `content` 多容器扩展且未挂载共享 POSIX 目录（NFS/EFS），用户头像与帖子配图必随机 404；且历史未入 `t_user_upload` 表或未被引用的上传图片永远无人清理。
  2. **注销远端顺序清理无补偿**：`AccountDeletionServiceImpl.confirm` 先在本地事务外按 `mail -> notification -> governance -> content` 顺序同步物理/逻辑删除远端数据，全部完成后再开本地事务消费 `token` 并匿名化。若最后一步 `content` 或本地事务失败，前序服务的邮件偏好/私信/通知/公告已读**已不可逆删除**而用户账号仍处于可用态（虽允许携带原 token 重试，但期间账号处于「半注销」数据损毁状态）。
  3. **匿名注册验证码 PII 注销漏网**：[V40](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V40__email_outbox_nullable_user.sql#L1-L6) 将 `t_email_outbox.user_id` 设为可空以发出注册 OTP（含明文 `to_email` 与 6 位验证码），但 `MailAccountCleanupServiceImpl.deleteUserMailData(userId)` 只按 `user_id` 删除 `t_email_outbox`（第 52 行）。用户注册后短时间内注销，该行匿名注册邮件 PII 仍滞留库中最长 30 天（至 `EmailDispatcher.cleanup` 清理）。

### P0-4：`ReviewServiceImpl` 审批链盲信 JWT 声明，存在权限撤回滞后与已删作者 404 断链
- **位置**：[ReviewController.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/ReviewController.java)、[ReviewServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReviewServiceImpl.java#L122-L191), `#L263-L278`
- **问题**：
  1. 与已修复为强一致实时查库的 `ModerationServiceImpl`（调用 `userService.requireActiveUser` 读取实时 DB 激活态与角色）不同，`ReviewController` 直接把 JWT 解析出的 `currentUser.role()` 传给 `ReviewServiceImpl.approve` / `reject` / `batchReview`。
  2. `ReviewServiceImpl.assertReviewerAllowed`（第 263–278 行）与 `batchReview`（第 169–174 行）均**未调用 `userService.requireActiveUser(operatorId)`**。由于 `RedisTokenRevocationStore` 在 Redis 不可用时对 `min_iat`/黑名单按 **fail-open** 处理（`stellar.redis.enabled=false` 时更是单机内存隔离），**被管理员降级或封禁的版主仍可在最长 30 分钟 access token 有效期内继续通过/驳回先审后发内容**。
  3. 单条审核 `assertReviewerAllowed`（第 274 行）调用 `userService.roleOf(authorId)` 时**未捕获 `ErrorCode.NOT_FOUND`（20004）**（而 `batchReview` 第 167 行明确放行了已注销作者），导致待审期间注销作者的内容在单条审核接口直接抛 `404` 无法处理。

---

## 四、P1 级重要缺陷（长事务、并发、缓存、网关、定时任务与运维）

### 1. 长事务持锁执行 Feign RPC 与 BCrypt 密码校验
- **账号导出长事务（连接池耗尽风险）**：[AccountExportServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountExportServiceImpl.java#L42-L61) `request()` 标注 `@Transactional`，并在事务内同步执行 `processor.process(row.getId(), userId)`——全程持有数据库连接（默认写池仅 10 个连接）跨越 **2 次同步 Feign 调用**（`ContentAccountClient` 与 `NotificationAccountClient` 读超时均为 **120 秒**）、全量 JSON 聚合、临时磁盘 ZIP 压缩与 `LONGBLOB`（上限 32MB）入库。下游抖动或大账号并发导出极易打满 `identity-service` 写连接池。
- **BCrypt 计算持用户行锁**：
  - [AccountDeletionServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountDeletionServiceImpl.java#L105-L128) `request()` 在 `selectByIdForUpdate` 锁定 `t_user` 行后才执行 `passwordEncoder.matches(...)`（第 111 行）；
  - [TwoFactorServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/TwoFactorServiceImpl.java#L135-L171), `#L237` 的 `disable` 与 `regenerateRecoveryCodes` 在 `@Transactional` + `selectByIdForUpdate` 持锁状态下执行 `BCrypt(10)` 密码比对。

### 2. 并发竞态、锁边界与读写可见性细微缺陷
- **三类评论投票缺失死锁重试**：[AnswerVoteCmdExe.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/answer/command/AnswerVoteCmdExe.java#L65-L81) 在 `READ_COMMITTED` 外包裹最多 3 次瞬态锁/死锁重试，而使用相同切票+`INSERT IGNORE` SQL 模式与 `READ_COMMITTED` 的 `CommentVoteServiceImpl`、`QuestionCommentVoteServiceImpl`、`AnswerCommentVoteCmdExe` 均无重试兜底，高并发反向切票偶发 500。
- **点赞/收藏计数 `REPEATABLE_READ` 快照回读**：`InteractionServiceImpl` 虽已消除前置 `SELECT` 并改用捕获 `DuplicateKeyException` 幂等落库，但默认 `REPEATABLE_READ` 事务在撞键前若已开启 ReadView，撞键后重读 `t_post` 的 `like_count`/`favorite_count` 仍可能返回并发赢家提交前的旧快照值。
- **内容锁行遗漏与 `AnswerServiceImpl.accept` 后置校验**：
  - `PostServiceImpl` 与 `QuestionServiceImpl` 的 `setPinned`/`setFeatured`/`setLocked` 未使用 `FOR UPDATE` 行锁，且 `delete`/`setHidden`/`moderateDelete`/`rejectReview` 未检查并发换版后的 `boardId` 漂移；
  - [AnswerServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L293-L357) `accept()` 锁定了板块与问题行，但**未锁定 `t_answer` 目标行 `FOR UPDATE`、未校验 `board.requireActive()`**，且仅校验提问者主动状态而**未在提交前校验答主是否为 `ACTIVE`**——若答主在采纳前瞬间被封禁/禁用，事务仍会先提交采纳与 15 声望/徽章事件，随后在 `toViewForViewer`（第 356 行）过滤 `BANNED/DISABLED` 作者时直接抛 `404`。
- **评论限流先行于配额校验**：[CommentServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentServiceImpl.java#L112-L119) 等三类评论 `create` 先调 `commentRateLimiter.tryAcquire` 再进入事务扣 `ContentQuotaService.reserve`，导致已达每日创作上限或事务回滚的失败提交白白消耗 60 秒频控窗口；此外 `ContentQuotaService` 使用 `Clock.systemDefaultZone()`，与 `PostViewServiceImpl` 显式指定的 `Asia/Shanghai` 不一致。
- **`FollowCleanupParticipant` 并发取关漏锁边界**：初始化通过普通 `SELECT` 收集关系人并按升序加锁，若其他活跃用户在首查与加锁间新建关注该待注销用户，原子 `GREATEST(..., 0)` 不会错账但会漏驱逐该关系人的 `UserSnapshotCache`。
- **单篇内容详情页未拦双向拉黑**：[PostServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L493-L509) 等单篇详情（`getDetail`）未调用 `listBlockedRelationIds` 拦截互黑作者直链访问（目前仅列表、搜索、推荐、评论区、个人主页实现了读隔离）；且 [ReportServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReportServiceImpl.java#L426-L458) `assertCanResolve` 拦截自为作者（`operatorId.equals(authorId)`）但未拦截「版主/管理员自批自己提交的举报」（`operatorId.equals(report.getReporterId())`）。
- **临时处罚到期与 `status='BANNED'` 读路径的 60 秒窗口期**：如 [backend/README.md](file:///D:/项目/Project/New%20Stellar/backend/README.md#L485-L488) 所述，在到期后至 `UserPunishmentExpiryJob`（60 秒周期）清扫前，依赖 `status='BANNED'` 过滤的读路径（可见性、排行榜、`@提及`、找回密码）仍短暂按封禁态处理。

### 3. 缓存设计漂移、敏感词协调器竞态与死代码残留
- **推荐缓存实际完全未接通（文档与代码不符）**：[backend/README.md](file:///D:/项目/Project/New%20Stellar/backend/README.md#L1121-L1122) 声称推荐流缓存 `rec:feed:v{version}:{viewerId}`（2 分钟）与相关推荐缓存 `rec:related:v{version}:{postId}`（10 分钟），但实际 [RecommendationCacheInvalidator.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/RecommendationCacheInvalidator.java#L1) 是只有 1 行 `package` 声明的空文件，[RecommendationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/RecommendationServiceImpl.java#L68-L100) 未注入 `JsonCache` 或 `CacheStore`，每次请求都实时执行至多 7 组查询并重算 300 条候选池打分。
- **`SensitiveWordSyncCoordinator` 跨线程调度竞态**：[SensitiveWordSyncCoordinator.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/lexicon/SensitiveWordSyncCoordinator.java#L190-L291) 中，`forceSync()`/`syncNow()` 直接在调用方线程以非阻塞 `syncing.compareAndSet(false, true)` 抢占，并与单线程 `executor` 上运行的 `runQueuedSync()` 竞争；并发 `poll` 与管理员 `POST /reload` 碰撞时 `forceSync()` 会直接返回 `false`（将 `forceRequested` 遗留到下次轮询），且 `runQueuedSync()` 在进入 `doSync` 前先清空 `syncQueued`，若撞上并发线程可静默吞掉追平信号；同时 [SensitiveWordServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/SensitiveWordServiceImpl.java#L136-L144) `adminPage` 对搜索词仅 `toLowerCase(Locale.ROOT)` 而未用 `SensitiveWordNormalizer.normalize`，全角输入搜不到归一化词。
- **`ResilientSseBroadcastManager` 运行期掉线巡检迟缓**：[ResilientSseBroadcastManager.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/ResilientSseBroadcastManager.java#L102-L145) 启动成功后的健康巡检间隔达 **5 分钟**，且 `trySubscribe()` 仅在 `!delegate.isRunning()` 时调用 `delegate.start()`；若容器在运行期发生仅 `isListening() == false` 断连，管理器不会主动 `stop()/start()` 重连容器，完全依赖底层 Spring Data Redis 自行恢复。
- **跨服务拆分后遗留未删 `@Async` 死代码**：`notification-service` 仍保留作为 `@Component` 装配的 `@Async` + `@TransactionalEventListener(AFTER_COMMIT)` 旧监听器 [NotificationEventListener.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/listener/NotificationEventListener.java#L48-L68) 与 [MentionNotificationListener.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/listener/MentionNotificationListener.java#L26-L72)（实际已被 V34 Outbox + `InternalNotificationEventController` 取代）；`content-service` 亦保留未再实际驱动跨服务投递的 `EventForwardConfig` 异步线程池。
- **`mute`/`unmute` 未逐出 `CachingUserFacade` 缓存**：因 `UserBrief` 不含 `mutedUntil` 影响有限，但 `CachingUserFacade` 未覆盖该方法族。

### 4. 网关企业级流控、SSE 长连接与异常统一缺失
- **全局 `response-timeout: 300s` 持续切断 SSE**：[gateway/application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L48-L50), `#L111-L115` 仍设置全局 `httpclient.response-timeout: 300s`，`stellar-notification-route` 未把 `/api/notifications/stream` 单独拆路由或覆写 `response-timeout`（`-1`），导致所有在线 SSE 客户端每 5 分钟被网关强制断开一次。
- **Sentinel 网关响应码违约 & API 分组配置陈旧**：
  - [SentinelGatewayConfig.java](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/java/com/stellarloft/gateway/SentinelGatewayConfig.java#L43-L52) 限流体返回 `"code": 429`，与契约 `ErrorCode.TOO_MANY_REQUESTS(30002)` 不一致；
  - [stellar-gateway-gw-api-rules.json](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/sentinel/stellar-gateway-gw-api-rules.json#L21-L45) 所有分组**仍未配置 HTTP `method`**（导致 `POST/PUT/DELETE /api/posts/**` 落入 `stellar_public_read_api` 800 QPS 组），且 `stellar_write_engagement_api` 中 `/api/answers/*/vote`（第 27 行）与实际控制器路径 `/api/answers/{id}/upvote`、`/downvote` 不匹配，同时遗漏评论投票、关注/拉黑、私信撤回、设备会话管理等端点。
- **缺少网关级 `ErrorWebExceptionHandler` 与 `X-Request-Id`**：全仓无自定义 `ErrorWebExceptionHandler`（未匹配路由或后端超时仍由 WebFlux 默认渲染而非统一 `{code,message,data}` JSON），也无 `X-Request-Id` 生成与 MDC 全链路透传；此外 [gateway/application-cloud.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application-cloud.yml#L1-L29) 仍未参数化 `globalcors.allowedOriginPatterns`，生产域名无法通过环境变量生效（仍写死 `localhost:5173` / `127.0.0.1:5173`）。

### 5. Outbox 运维缺口、调度分布式锁盲区与伪读写分离状态
- **Outbox 清理/健康指示/死信边界**：
  - [OutboxRetentionCleaner.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/outbox/OutboxRetentionCleaner.java#L35-L43) 仅清理 `SENT` 与 `FAILED`，**`SKIPPED` 状态行永久滞留**；
  - [OutboxHealthIndicator.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/outbox/OutboxHealthIndicator.java#L17-L40) 硬编码 `PRODUCERS = ["content", "identity", "governance"]`（`notification` 与 `mail` 若暴露健康端点也会扫描这 3 个 producer），且未捕获 `DataAccessException`，库断连时 `/actuator/health` 直接抛异常而非可控 `DOWN`；`OutboxWriter.append` 未校验非空 `aggregateKey`；全库无死信人工重放（Replay）接口。
- **分布式锁不统一 & 定时任务盲区**：
  - 虽引入了 [RedisLeaseLock.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/redis/RedisLeaseLock.java#L39-L85)，但未定义抽象接口与内存退化实现，且 `tryAcquire()`/`renew()` 未像 `release()` 那样兜住 Redis 异常（由各调用方各自判断与兜底）；
  - [AccountExportCleanupJob.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AccountExportCleanupJob.java#L24-L44) 单批 `200` 且无锁（超 200 条过期归档积压）、`ContentQuotaCleanupJob` 与 `ViewFlushJob`（日表回刷无全局任务锁，且 `t_view_flush_receipt`、`t_post_view_daily`、`t_question_view_daily` 全仓无定期清理逻辑）仍未接入分布锁或清理调度；
  - `NotificationDigestScheduler` 单独维护了一套基于数据库的单行租约（`V39 t_notification_digest_schedule`），且每次调度受 `tick-user-limit`（[notification/application.yml](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/resources/application.yml#L132) 默认 `1000`）限制，大站点高并发跨整点时剩余用户会顺延到下一轮调度。
- **读写分离配置与健康检查瑕疵**：
  - [ReadWriteDataSourceConfiguration.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/ReadWriteDataSourceConfiguration.java#L42-L138) 已正确绑定 `jdbc-url`/`url` 并强制 `readDataSource.setReadOnly(true)`，但全仓 5 个服务的 `application*.yml` 均未配置独立的 `read.jdbc-url`/`url`，**默认运行时双池实际仍连接同一 MySQL 主库**；
  - `ReadWriteDataSourceHealthIndicator` 仅检查 `HikariDataSource.isRunning()`，不执行探活 SQL，且 `mask()` 对无 `//` 前缀或 query 参数中的密码无脱敏；`DataSourcePoolBudgetValidator` 缺少 `@ConditionalOnBean(DataSource.class)`。

---

## 五、P2 级契约、边界与残余配置问题

1. **跨服务错误还原边界（[RemoteErrors.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/remote/RemoteErrors.java#L31-L49)）**：仍直接调用 `ErrorCode.of(codeNode.asInt())`——当下游非 2xx 错误体若含 `"code": 0` 时被误还原为 `ErrorCode.SUCCESS`（HTTP `200`）；当服务间 `X-Internal-Token` 配置不一致返回 `401 / 10003` 时，`RemoteErrors` 仍将其作为 `ErrorCode.UNAUTHORIZED`（401）透传给前端，导致终端用户被误踢登出。
2. **时间偏移截断 Bug（[JacksonConfig.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/JacksonConfig.java#L52-L67)）**：`LocalDateTimeDeserializer` 仍写为 `OffsetDateTime.parse(text).toLocalDateTime()`，丢弃时区偏移而未做 `.atZoneSameInstant(ZONE).toLocalDateTime()` 转换，导致前端传入 UTC（如 `...Z`）时比 `Asia/Shanghai` 慢 8 小时（影响 `V50` 公告 `scheduledPublishAt` / `popupExpiresAt` 及搜索时间筛选边界）。
3. **契约 DTO `@Valid` 空转致内部接口 NPE 500（[InternalMailController.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/controller/InternalMailController.java#L60-L169)）**：仅 `sendRegistrationCode`（第 81–94 行）手写了非空/格式校验；其余 `sendAccountToken`、`sendAccountNotice`、`enqueueNotification`、`enqueueDigest`、`clearSuppressionByEmail` 5 个接口仍将 `@Valid` 标在零框架依赖 `common-api` 的 DTO 上，字段为 `null` 时 `switch (request.purpose())`、`switch (request.noticeType())`、`request.groups().stream()` 仍抛 NPE（HTTP 500）。
4. **安全配置与开放文档遗留**：
   - `identity-service` [SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/SecurityConfig.java#L69-L70) 仍保留无控制器实现的 `/api/v2/account/deletion/**` `permitAll()` 规则；
   - `mail-service` [SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/config/SecurityConfig.java#L50-L60) 仍未放行 `/error` 与 `DispatcherType.ERROR`；
   - 5 个业务服务基础 `application.yml` 均启用 `springdoc` 并在各自 `SecurityConfig` 中全员 `permitAll` 了 `/v3/api-docs/**` 与 `/swagger-ui/**`，且 `application-cloud.yml` **均未禁用 Swagger**（仅依赖网关不路由外网路径）；
   - `content-service` [SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/config/SecurityConfig.java#L82) 对 `/uploads/**` 全量 `permitAll()`，与 [backend/README.md](file:///D:/项目/Project/New%20Stellar/backend/README.md#L168) 声称「content 的帖子配图仍需认证」不一致。
5. **多环境配置与 CORS 不一致**：
   - 全部 6 份 `application-cloud.yml`（如 [gateway](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application-cloud.yml#L7-L28)、[content](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/application-cloud.yml#L5-L22)）均硬编码默认地址 `175.24.132.52` 与 `useSSL=false`、`username: root`；
   - [CorsConfig.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/CorsConfig.java#L20-L33) 使用 `allowedOrigins`（未同步 `127.0.0.1:5173`）、缺失 `PATCH`、未开 `allowCredentials(true)`，与网关 `globalcors` 口径仍不一致；
   - Redis 开关在业务 YAML 中默认 `true`，但代码侧条件装配 `matchIfMissing = true`（如 `CacheSupportConfiguration`、`JwtSecurityAutoConfiguration`）以 `false` 为隐式兜底。
6. **公共库 NPE 与死代码 / 字段收口**：
   - [IdentityUserApi.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/identity/api/IdentityUserApi.java) 全库零引用；
   - [ImageTypes.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/main/java/com/stellarloft/common/util/ImageTypes.java#L49-L57) `extensionOf(null)`/`detect(null)`、[ModerationAction.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L221-L239) `targetTypeOf(null)` 以及新增的 [ReportTargetType.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ReportTargetType.java#L33-L35) `isValid(null)` 均抛 `NullPointerException`；
   - [RedisTokenRevocationStore.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/revocation/RedisTokenRevocationStore.java#L48-L82) 与 [InMemoryTokenRevocationStore.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/revocation/InMemoryTokenRevocationStore.java#L38-L73) 的 `revokeAll`/`blacklist` 对 `ttl == null` 缺空判断（与同类的 `revokeSession`/`markChallengeUsed` 不一致）；
   - `XffSanitizeGlobalFilter.resolveClientIp` 先对全量 comma 分割段逐一调 `normalizeIp` 再截取末 20 跳；
   - `UserMapper.anonymizeForDeletion` 匿名化 SQL 未复位 `email_verified_at`/`role`/`status`（虽紧接 `deleteById` 置 `deleted=1`）。

---

## 六、后端功能实施盘点与剩余缺口清单

对照当前（截至 `V53`）生产代码与 2026-11-24 所列缺失项，逐域盘点如下：

### 1. 业务与用户域
| 功能模块 | 当前状态 | 现状与剩余缺口详情 |
| :--- | :---: | :--- |
| 注册邮箱验证码闭环 | **已实现** | 启用 `POST /api/auth/register/email-code` + 6 位数字码（SHA-256 脱敏存 Redis，`max-verify-attempts=5`）与建号写 `email_verified_at`；GitHub OAuth 无已验证邮箱时拒绝自动建号 |
| **手机号验证与找回闭环** | **仍然缺失** | 注册侧已显式关闭手机号注册（`phone-enabled=false`）；仍无 `phone_verified_at`、短信 OTP 服务、换绑/解绑手机、手机号找回/重置密码能力；纯 OAuth 无密码用户仍无法直接发起注销（需先设密码）或换绑邮箱 |
| 跨服务数据导出与注销闭环 | **已实现** | 10 分区导出（`content` 6 + `notification` 2 + `identity` 2）落库 `t_account_export_archive` (`LONGBLOB`)；四服务 `/internal/**` 清理链路打通；遗留导出长事务与 `V40` 匿名验证码 PII 滞留问题 |
| **评论编辑、置顶与内容历史** | **仍然缺失** | 三类评论实体仍标注 `updatedAt` 「无编辑功能，字段预留」；帖子仍无编辑版本历史（Edit History）、定时发布（仅公告有 `V50`）、投票/附件；问答仍无问题草稿箱、问题收藏/关注（已由标签关注代替）与基于问答的推荐 |
| 全局屏蔽（Block）扩域 | **基本实现** | `V42`/`V43` 落地双向阻断全部社交互动写操作（私信、关注、回答、3 类评论、4 类投票、赞/藏、采纳）、`@` 提及与通知过滤（治理/安全/徽章/摘要豁免）、互黑取关及列表/搜索/推荐/评论/个人主页读隔离；仅剩**单篇内容详情 URL 访问**尚未拦互黑作者 |
| 私信扩展 / 登录历史 / 摘要跳转 | **已实现** | `V46` 落地 120s 撤回、单向删除、隐藏会话与清屏水位；`V45` 落地 `GET /api/account/login-history`；`V36` 补齐 `answer_comment_id`/`question_comment_id` 跳转路径 |

### 2. 平台治理、运营与风控
| 功能模块 | 当前状态 | 现状与剩余缺口详情 |
| :--- | :---: | :--- |
| **用户申诉（Appeal）系统** | **仍然缺失** | 针对封禁、禁言、审核驳回、内容隐藏/删帖的提交申诉与后台审理流程仍为 **0 实现**（无表、无迁移、无接口） |
| 自动到期解封/解禁（`V41`） | **已实现** | `UserPunishmentExpiryService` + `UserPunishmentExpiryJob`（60s）实现并发单赢家解除、`USER_AUTO_UNBAN`/`USER_AUTO_UNMUTE`（操作人 `0`）审计、站内通知与解封安全邮件；剩余「到期至清扫间隔内最长 60s 读路径 `status='BANNED'` 口径延迟」 |
| 动态敏感词词库（`V53`） | **已实现** | Phase 1–4 全量落地：NFKC+零宽去噪 Aho-Corasick（`CONTAINS`/`WHOLE_WORD`）、`t_sensitive_word` + `t_sensitive_word_meta` 单行版本锁、`governance` CRUD/批量导入/批量启停/试词/重载、`common-web` Single-Flight 同步引擎（Redis Pub/Sub + 30s 对账）、`content`/`notification`/`identity` Feign 热拉取与注册/资料/OAuth 守卫（不含 `nacos-config` 可选推送） |
| 角色/停用/徽章/积分运营（`V48`） | **已实现** | `AdminUserController` / `UserServiceImpl` 落地角色升降、DISABLED 启停（防自改、防末位活跃 ADMIN 降级）与人工调分；`AdminBadgeController` 落地徽章 CRUD 与手工颁撤 |
| 审计日志检索导出 & 登录审计（`V45`/`V47`） | **已实现** | `GET /api/admin/logs` + `export`（BOM CSV 防公式注入/JSONL，游标分批，上限 1 万行，`ADMIN_LOG_EXPORT` 审计）；`GET /api/admin/login-audits` 支持 `unmatchedOnly`/`clientIp` 反查及全量脱敏 |
| 批量审处与举报收敛（`V49`） | **已实现** | `batchReview`、`batchModerate`、`batchResolve` 与直接隐藏/删帖同目标 `PENDING` 举报自动收敛（`REPORT_AUTO_CONVERGE`）已落地 |
| 公告定时发布、已读与强制弹窗（`V50`） | **已实现** | `AnnouncementPublishJob`（30s `RedisLeaseLock`）、`t_announcement_read` 与 `IMPORTANT` SSE `announcement_popup` + `pending-popups`/`acknowledge` 双保险 |
| 搜索与标签治理增强（`V51`/`V52`） | **已实现** | `boardId`/`tagId`/`authorId`/`from..to`/`solved` 多维过滤、`relevance`/`latest`/`hot`/`likes` 排序、全文+标签/别名精确召回、标签启停与别名表、`t_tag_follow`（上限 100）与 `followingTags=true` 关注流 |
| 其他高危安全运营扩展 | **仍然缺失** | 图形验证码、连续登录失败阶梯临时锁定、异地登录告警邮件（见 [backend/README.md](file:///D:/项目/Project/New%20Stellar/backend/README.md#L524)）仍未实现 |

### 3. 架构隔离、存储与基础设施
| 能力域 | 当前状态 | 现状与剩余缺口详情 |
| :--- | :---: | :--- |
| **物理/Schema 垂直拆分** | **仍然缺失** | 5 个业务服务依然**共库 `stellarloft`**。全仓仍存在多处跨服务直查/共享表耦合：`governance` `StatisticsMapper` 直查外部 **19 张表**、`content` 侧 5 处直查 `t_user`（`SearchMapper`/`RecommendationMapper`/`ContentVisibility`/`FavoritePostQueryMapper`/`AnswerServiceImpl`）、`mail` `MailUserDirectoryMapper` 直查 `t_user`，以及多服务共用 `t_user_upload` / `t_event_outbox` / `t_event_inbox` |
| **事务性 Outbox 异步事件（`V34`）** | **已实现（待加固）** | `t_event_outbox` + `t_event_inbox` + `InboxGuard` 已取代原先跨服务直调与大部分 `@Async`；待补 `OutboxMapper` `claim_id` 围栏、`SKIPPED` 清理、健康异常捕获、死信重放接口及清理 `notification` 遗留死监听器 |
| **对象存储（OSS / S3 / MinIO）** | **仍然缺失** | 仅有 `LocalFileStorage`；缺云存储实现、`FileStorage.exists()` 探测与无引用媒体文件定期 GC |
| **企业级网关能力** | **部分实现** | 已补 `trusted-proxies` + `XffSanitizeGlobalFilter`、正确路线序与 Sentinel JSON 基线；仍缺 `ErrorWebExceptionHandler`、`X-Request-Id`、SSE `response-timeout` 豁免、`gw-api` HTTP Method 拆分与新接口路径、`paramItem` 细粒度流控及 `application-cloud.yml` CORS 参数化 |
| **分布式锁与读写分离** | **部分实现** | 已有 `RedisLeaseLock`（但缺接口抽象、缺异常容错，多项清理/日表任务未覆盖）与 `ReadWriteDataSourceConfiguration`（但 YAML 未配 `read.jdbc-url`，主从分离尚未在实际配置落地，且需补 2 实例以上 `max_connections` >= 148 运维规划） |

### 4. 可观测性与质量保障
- **可观测性（半落地）**：[common-web/pom.xml](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/pom.xml#L48-L51) 已引入 `spring-boot-starter-actuator`，5 个业务服务已开放 `GET /actuator/health/**`（含 `ReadWriteDataSourceHealthIndicator` 与 `OutboxHealthIndicator`）与 JMX 指标（及 Outbox/Block/View/SensitiveLexicon/Punishment/Mail/SSE Micrometer Counter）；但 **[gateway/pom.xml](file:///D:/项目/Project/New%20Stellar/backend/gateway/pom.xml#L18-L65) 完全未引入 Actuator**，未开放 HTTP Prometheus `/actuator/prometheus` 端点，且**全链路分布式追踪（Micrometer Tracing / OpenTelemetry / Zipkin）与 `X-Request-Id` 仍为 0**。
- **质量保障断层（1,843 绿灯背后的盲区）**：虽测试用例扩增至 1,843 个并含 V45–V53 真实 H2 SQL 校验，但 ① **无任何基于真实 MySQL 8.0 / Redis / Redis Cluster / Nacos（如 Testcontainers）的集成测试**；② 全服务仅 6 个 `MockMvc`/`WebMvcTest`/`SecurityFilterChain` 切片测试，**全部核心公开写业务控制器（认证/发帖/提问/回答/评论/上传/私信/举报/统计等 50+ 控制器）无端到端安全过滤链 + 参数校验 + 序列化 HTTP 回归**；③ `StatisticsServiceImpl`、`UserFeignFacade`、`BoardServiceImpl`、`QuestionServiceImpl`、`FollowServiceImpl`、邮件偏好/抑制等核心组件仍无独立测试。

---

## 七、后续优先整改建议（按风险排序）

1. **P0 紧急修复**：
   - 修复 [RedisViewCounter.renew()](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/view/RedisViewCounter.java#L224-L229) 传入 `[receiptKey, leaseKey]` 双键并补真 Redis Lua 测试；若目标生产部署 Redis Cluster，统一为 `ViewKeys` 增加 `{hash_tag}`；
   - 为 [OutboxMapper](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/outbox/map/OutboxMapper.java#L71-L109) 的 `markSent`/`markSkipped`/`markFailed`/`markRetry` 补齐 `AND status = 'SENDING' AND claim_id = #{claimId}` 乐观围栏；
   - 修复 [ReviewServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReviewServiceImpl.java#L263-L278) 改用 `userService.requireActiveUser(operatorId)` 验证 DB 激活态与实时角色，并处理单条审核时作者 `NOT_FOUND`（20004）异常；
   - 将 [AccountExportServiceImpl.request](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountExportServiceImpl.java#L42-L61) 的导出执行（Feigns + ZIP + `LONGBLOB`）移出 `@Transactional` 改为「落库 `PENDING` → 提交后异步/线程执行」，并将注销及 2FA 中的 `BCrypt` 验密移出 `selectByIdForUpdate` 事务。
2. **P1 稳定性与安全收敛**：
   - 网关为 `/api/notifications/stream` 单独拆分长超时路由或取消 `response-timeout: 300s`；修正 `SentinelGatewayConfig` 业务码为 `ErrorCode.TOO_MANY_REQUESTS.getCode()`（`30002`）并补全按 HTTP Method 隔离的 `gw-api` 规则；补 `ErrorWebExceptionHandler`、`X-Request-Id`、`actuator` 与 `application-cloud.yml` CORS 变量化；
   - `RecommendationServiceImpl` 补齐 `JsonCache` 或同步修正 `backend/README.md` 文档口径；修复 `SensitiveWordSyncCoordinator` 线程串行化和 `adminPage` 关键词 NFKC 归一；清理 `notification-service` 死代码 `@Async` 监听器与 `OutboxRetentionCleaner` `SKIPPED` 行；
   - 补齐 `AnswerServiceImpl.accept` 锁 `t_answer` + 提交前验答主 `ACTIVE` + 板块激活检查，为三类评论投票补死锁重试，`V40` 匿名验证码邮件增加更精细的匿名行清理或短 TTL 脱敏。
3. **P2 与中长期演进**：
   - 修复 `RemoteErrors`（拦截 `code: 0` 与内部 `401` 误透传）、`JacksonConfig`（`.atZoneSameInstant(ZONE)`）、`InternalMailController` DTO 显式校验、`mail-service` `/error` 放行、`identity-service` 清除 `/api/v2/account/deletion/**` 遗留规则、全服务 `application-cloud.yml` 关闭 Swagger 与消除 `175.24.132.52` 硬编码、修 `ImageTypes`/`ModerationAction`/`ReportTargetType`/`RedisTokenRevocationStore` 空边界并清理 `IdentityUserApi`；
   - 推进申诉（Appeal）系统、OSS/S3 存储与真实 MySQL 8.0 + Redis（Testcontainers/CI 冒烟）基线验证。
