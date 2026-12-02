# New Stellar（繁星阁）「用户私信与邮件通知扩展」实现现状核查与开发指导文档

> **审计对象**：`backend_audit_report.md` 五.1 节所列缺口  
> **「用户私信与邮件通知扩展：无用户端撤回/删除单条私信或隐藏会话能力；无用户登录历史自主查询；摘要快照缺问答评论跳转 ID」**  
> **核查基准**：基于当前工作区实际源码、Flyway 迁移脚本（`V1`–`V43`）与网关/安全配置静态核查；并于 **2026-11-29** 在 `backend/` 实测执行离线全量校验 `.\mvnw.cmd -B -o verify`，结果 **13 个模块 `BUILD SUCCESS`（1,132 个测试用例如数通过：0 Failures / 0 Errors / 0 Skipped，耗时 `02:31 min`）**。

---

## 一、总体实现结论全景矩阵

对应原审计条目的三大子项，当前仓库处于**「一域已核心闭环、两域仍完全空白」**的状态：

| 子项 | 归属服务 / 模块 | 当前状态 | 已具备的基础设施 | 尚存核心缺口与阻断点 |
| :--- | :--- | :---: | :--- | :--- |
| **1. 用户端撤回 / 删除单条私信或隐藏会话能力** | `notification-service`<br>（联动 `governance` / `gateway`） | ❌ **未实现** | 一对一归一化会话（`t_conversation`）、消息主体（`t_message`）、`t_conversation -> t_message` 统一排他锁序、管理员软删（`DELETED`）、举报快照（`MessageModerationHandler`）、多实例 SSE（`NotificationStreamService` + Redis Broadcast） | 无用户撤回（时间窗、`RECALLED` 状态、未读回扣、SSE 实时撤回帧）；无单向删除单条消息（不能影响对方与举报取证）；无按侧隐藏/清屏会话及每侧预览隔离；`MessageExportMapper` 尚未按撤回/单向删隔离原文 |
| **2. 用户登录历史自主查询** | `identity-service`<br>（联动 `common-core`） | ⚠️ **写通读盲** | `V26` `t_login_audit` + `V38` 清理索引；`LoginAuditRecorder` 已全链路接入密码登录、2FA、OAuth、Refresh 重放；`IdentityDataCleanupJob` 30 天定时清理；`IpMask` / `DeviceLabels` / `AccountMask` 已存在 | **零对外查询接口**（[LoginAuditMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/LoginAuditMapper.java#L13) 与 [backend/README.md](file:///D:/项目/Project/New%20Stellar/backend/README.md#L355) 均明确「只增不查」）；缺 VO / Converter / 筛选分页索引；需严格防止 `clientIp` 明文泄露与 `user_id IS NULL` 记录越权串号 |
| **3. 摘要快照缺问答评论跳转 ID** | `notification-service`<br>`mail-service`<br>`common-api` | ⚠️ **站内闭环 / 邮件与测试待补** | `V36` 已给 `t_notification_digest_item` 增加 `answer_comment_id` / `question_comment_id`；`NotificationDigestMapper` / `DigestAggregator` / `DigestGroup` / `NotificationDigestItemResponse` 全链已打通；`NotificationEmailMapper.linkPathOf` 已支持问答评论定位 | ① **邮件摘要通道断链**：`DigestMailListener` 转 `DigestMailGroupDto` 丢弃了全部跳转 ID，摘要邮件分组无直达链接；② **站内快照缺权威 `targetPath`**：调用方须按 6 个目标 ID + `groupKey` 自行拼装，易与 `NotificationEmailMapper` 漂移；③ **缺真实 H2 SQL 测试与 `MailTemplates.digest` 单测** |

### 1.1 当前构建与测试基线（2026-11-29 实测）

执行命令：`Set-Location backend; .\mvnw.cmd -B -o verify`（耗时 `02:31 min`，退出码 `0`）：

| 模块 | 测试数 | Failures / Errors / Skipped | 核心相关测试覆盖情况 |
| :--- | :---: | :---: | :--- |
| `common-core` | 41 | 0 / 0 / 0 | 含 `CorePurityTest`、`AccountMaskTest`、`MailMaskTest` |
| `common-api` | 15 | 0 / 0 / 0 | 含 `ApiPurityTest`、`NotificationEventTypesTest` |
| `common-web` | 115 | 0 / 0 / 0 | 含 `JacksonConfigTest`、`ReadWriteDataSourceConfigurationTest`、`PageResultsTest` |
| `common-security` | 57 | 0 / 0 / 0 | JWT / 吊销存储 / 安全门禁单测 |
| `mail-service` | 62 | 0 / 0 / 0 | 含 `ArchitectureGateTest`、`EmailNotificationServiceImplTest`（**缺 `enqueueDigest`/`MailTemplates.digest` 用例**） |
| `identity-service` | 283 | 0 / 0 / 0 | 含 `AccountSessionServiceImplTest`、`LoginAuditRecorderTest`、`IdentityDataCleanupJobTest` |
| `content-service` | 273 | 0 / 0 / 0 | 含 `CrossDomainReadOnlyMapperTest`、问答评论与通知事件转发单测 |
| `governance-service` | 53 | 0 / 0 / 0 | 含举报与内容/私信处置逻辑单测 |
| `notification-service` | 102 | 0 / 0 / 0 | 含 `MessageServiceImplConcurrencyTest`、`MessageServiceImplBlockGuardTest`、`NotificationDigestServiceImplTest`（Mock Mapper）、`NotificationBlockCleanupSqlTest` |
| `gateway` | 131 | 0 / 0 / 0 | 含 `GatewayCorsDedupeAndPathMatrixTest`、`GatewaySentinelRuleTest` |
| **合计** | **1,132** | **0 / 0 / 0** | 后续开发任何修改后均须保持全模块 `verify` 绿灯（含架构门禁测试） |

---

## 二、现状深度逐项核查（代码证据链）

### 2.1 子项一：用户端私信撤回 / 删除单条 / 隐藏会话

1. **端点现状**：
   - [ConversationController.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/controller/ConversationController.java#L37-L101) 仅提供 5 个接口：`GET /api/conversations`、`GET /api/conversations/{id}`、`GET /api/conversations/{id}/messages`、`POST /api/conversations/{id}/messages`、`POST /api/conversations/{id}/read`。
   - [MessageController.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/controller/MessageController.java#L29-L50) 仅提供 `POST /api/messages` 与 `GET /api/messages/unread-count`。
   - **没有任何用户端 `DELETE` / `POST /recall` / 隐藏会话端点**。
2. **数据表与状态机现状**：
   - `t_message`（[V8__init_message.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V8__init_message.sql#L51-L67)、[Message.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/entity/Message.java#L20-L54)）`status` 仅定义 `STATUS_NORMAL = "NORMAL"` 与 `STATUS_DELETED = "DELETED"`（管理员删除，内容保留供审计，[MessageConverter.toView](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/converter/MessageConverter.java#L22-L26) 对参与者置 `content = ""`、`isDeleted = true`）。
   - `t_conversation`（[V8__init_message.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V8__init_message.sql#L30-L48)、[Conversation.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/entity/Conversation.java#L15-L51)）**无逻辑删除或按侧可见性字段**，注释明确写着「本表无逻辑删除：会话不删除」。且 `last_message_id` / `last_message_at` / `last_message_preview` 为双方共享字段。
3. **既有不变式与强耦合点（后续开发绝不能破坏）**：
   - **未读计数不变式**：`a_unread / b_unread` 必须恒等于 `COUNT(t_message WHERE receiver_id = 该侧 AND is_read = 0)`（[V8__init_message.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V8__init_message.sql#L8-L10)）。
   - **统一加锁顺序**：[MessageServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L126-L206) 的 `send`、`start`、`markRead`、`adminDelete` 以及注销清理 [MessageCleanupParticipant.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/MessageCleanupParticipant.java#L43-L51) 严格遵循 **`先锁 t_conversation（selectByIdForUpdate）→ 再操作 t_message`** 的锁序。
   - **举报与治理闭环**：[MessageServiceImpl.reportRef](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L171-L184) 与 [MessageModerationHandler](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/MessageModerationHandler.java) 依赖非参与者一律 404、`adminRef` 仍需读出 `t_message` 原文、举报提交时快照截断至 `t_report.target_title`。
   - **数据导出隐私缺陷隐患**：[MessageExportMapper.messages](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/MessageExportMapper.java#L14-L24) 当前直接导出参与会话的 `m.content, m.status`，如果上线用户撤回/单向删而不联动导出 Mapper，接收方仍可通过「账号数据导出」读回他人撤回内容或自身已删内容。
   - **全局屏蔽（Block）口径**：[MessageServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L54-L55) 已明确拉黑仅拦截新发送与建会话，历史会话与消息保留只读查看、标已读与举报。

### 2.2 子项二：用户登录历史自主查询

1. **写入端现状（已完整投产）**：
   - `V26__login_audit.sql` 建表 `t_login_audit`（含 `user_id`, `account_masked`, `result`, `reason`, `client_ip`, `user_agent`, `created_at` 与 `idx_user_time (user_id, created_at)`），`V38__cleanup_indexes.sql` 补充 `idx_login_audit_created_id (created_at, id)`。
   - [LoginAuditRecorder.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/LoginAuditRecorder.java) 遵循「仅存 `AccountMask.mask` 脱敏账号、fail-open 写入、日志不打账号/IP」三条纪律。
   - 调用点已覆盖完整认证路径：
     - 密码登录（[AuthService.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L197-L280)）：`RATE_LIMITED`、`FAILED(BAD_CREDENTIALS)`、`BLOCKED`、`CHALLENGE(TWO_FACTOR_REQUIRED / TWO_FACTOR_ENROLL_REQUIRED)`、`SUCCESS(null)`。
     - 2FA 验证与强制注册（[AuthService.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L303-L362)）：`FAILED(TWO_FACTOR_INVALID)`、`SUCCESS(TWO_FACTOR_TOTP / TWO_FACTOR_RECOVERY_CODE / TWO_FACTOR_ENROLL_COMPLETED)`。
     - GitHub OAuth 回调与完成段（[OAuthServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/OAuthServiceImpl.java#L118-L287) + [AuthService.completeOAuthLogin](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L236-L246)）：`RATE_LIMITED`、`FAILED(OAUTH_*)`、`BLOCKED`、`CHALLENGE(OAUTH_GITHUB_2FA*)`、`SUCCESS(OAUTH_GITHUB)`。
     - Refresh Token 重放检测（[RefreshTokenReuseHandler.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/RefreshTokenReuseHandler.java#L31-L32)）：`FAILED(REFRESH_TOKEN_REUSE)`。
   - [IdentityDataCleanupJob.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/IdentityDataCleanupJob.java#L36-L85) 每日 `03:20` 通过 Redis 租约锁清理超过 `stellar.audit.login-retention-days`（默认 30 天）的历史审计行。
2. **读取端现状（完全缺失）**：
   - `identity-service` 仅提供「活跃刷新会话（在线设备）管理」接口 `GET /api/account/sessions`（[AccountSessionController.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/AccountSessionController.java) -> 查 `t_user_token` 未吊销且未过期记录）。
   - `LoginAuditMapper` 除继承 `BaseMapper.insert` 与自定义 `deleteOlderThan` 外无任何查询方法，Controller/Service/VO/DTO 均空白。
   - **细节卡点发现**：
     1. `LoginAudit` 存储的是完整 `client_ip`，但 `V26` 与实体注释明确禁止返回完整 IP 给前端，必须像 [AccountSessionServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountSessionServiceImpl.java#L45-L47) 一样在展示层强过 `IpMask.mask(...)` 与 `DeviceLabels.of(...)`。
     2. `LoginAuditRecorder`（[第 56 行](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/LoginAuditRecorder.java#L56)）与 `IdentityDataCleanupJob`（[第 67 行](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/IdentityDataCleanupJob.java#L67)）均使用 `LocalDateTime.now()` 默认系统时钟，未显式绑定 `Asia/Shanghai` 时区时钟（与 `JacksonConfig` / `MailConfig` / `NotificationDigestScheduler` 口径不完全统一）。
     3. 现有索引仅有 `idx_user_time (user_id, created_at)`，若增加按 `result` 筛选且 `ORDER BY created_at DESC, id DESC` 稳定分页，同秒内多条事件（如先 `CHALLENGE` 后 `SUCCESS`）将缺少 `id` 序保证或产生额外排序开销。

### 2.3 子项三：摘要快照缺问答评论跳转 ID

1. **✅ 已落地的核心闭环（对照 `backend_audit_report.md` 报告后由后续迭代补齐）**：
   - **上游事件与站内通知**：[Notification.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/entity/Notification.java#L111-L115) 与 [NotificationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L128-L393) 已在回答评论、问题评论、回答/问题评论赞同、`@提及` 评论及内容治理处置通知中持久化 `answer_comment_id` 与 `question_comment_id`。
   - **表结构迁移**：[V36__notification_digest_comment_ids.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V36__notification_digest_comment_ids.sql) 已为 `t_notification_digest_item` 新增 `answer_comment_id BIGINT NULL` 与 `question_comment_id BIGINT NULL`。
   - **聚合 SQL → 实体 → VO 全链路**：
     - [NotificationDigestMapper.aggregateGroups](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationDigestMapper.java#L20-L53) 窗口函数已取出 `answer_comment_id` 与 `question_comment_id`；
     - [DigestGroupRow](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/DigestGroupRow.java#L20-L21)、[DigestAggregator.merge](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/domain/service/DigestAggregator.java#L53-L54)、[DigestGroup](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/domain/service/DigestGroup.java#L15-L16)、[NotificationDigestItem](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/entity/NotificationDigestItem.java#L39-L41)、[NotificationDigestServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationDigestServiceImpl.java#L200-L201)、[NotificationDigestConverter](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/converter/NotificationDigestConverter.java#L55-L60) 到 [NotificationDigestItemResponse](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/vo/NotificationDigestItemResponse.java#L20-L21) 均已完整透传。
   - **单条通知链接规则**：[NotificationEmailMapper.linkPathOf](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationEmailMapper.java#L46-L74) 已实现 `questionCommentId`（`?questionComment=` 无 `#answer-`）与 `answerCommentId`（`?answerComment=...#answer-...`）的完整跳转规则；[NotificationExportMapper](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationExportMapper.java#L15-L17) 已导出这两个字段。
2. **⚠️ 仍存在的缺口与工程完善项**：
   - **缺口 1：跨服务邮件摘要投递丢失分组跳转链接**：[DigestMailListener.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/listener/DigestMailListener.java#L36-L41) 把 `DigestGroup` 映射为 [DigestMailGroupDto](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/mail/api/DigestMailGroupDto.java) 时，仅传入 `(label, count, sampleContent)`，导致后续 [NotificationMailFeignClient](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/client/NotificationMailFeignClient.java#L48-L50)、[InternalDigestMailTriggerRequest.GroupItem](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/mail/api/InternalDigestMailTriggerRequest.java#L27-L32)、[DigestMailGroup](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/dto/DigestMailGroup.java) 及 [MailTemplates.digest](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/domain/service/MailTemplates.java#L118-L173) 均无法提供分组样本的直达链接（点击邮箱中的问答评论摘要样本无法直接定位到该问题/回答评论，只能点底部总按钮去 `/notifications/digests/{digestId}`）。
   - **缺口 2：站内摘要分组 DTO 缺少后端权威计算好的 `targetPath`**：`NotificationDigestItemResponse` 虽有 6 个 ID，但无 `targetPath`。对于合并组（如 `COMMENT` 组同时含帖子/问题/回答评论、`INTERACTION` 组同时含点赞/收藏/四类投票、`REPORT` 组无任何 ID 须跳 `/reports/mine`），前端需重新写一遍与 `NotificationEmailMapper.linkPathOf` 顺序完全一致的推断分支，极易遗漏 `questionComment` 与 `#answer-` 的互斥顺序或错判 `REPORT`。
   - **缺口 3：零 SQL 级与邮件渲染级回归测试**：[NotificationDigestServiceImplTest.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/test/java/com/stellarloft/notification/service/NotificationDigestServiceImplTest.java#L73) 对 `digestMapper.aggregateGroups` 全靠 Mock；全库无任何 H2 `MODE=MySQL` 测试真实运行 `aggregateGroups` 窗口函数验证 `answer_comment_id` / `question_comment_id` 投影映射；`mail-service` 中对 `enqueueDigest` 与 `MailTemplates.digest` 也是 0 单元测试。

---

## 三、架构约束与全局硬红线（开发前必读）

任何本轮新增代码必须严格满足仓库现有 CI 门禁与架构规范（由各模块测试在 `mvn verify` 阶段强制检查）：

1. **数据库迁移单点归属**：过渡期 5 服务共享 `stellarloft` 库，所有 Flyway 脚本**只允许落在 `backend/services/content-service/src/main/resources/db/migration/`**，版本接在 `V43` 之后（如 `V44__...`、`V45__...`）。禁止在其它服务下创建 `db/migration`；DDL 必须同时兼容 **MySQL 8.0+** 与 **H2 `MODE=MySQL`**（同一张表的 `ADD/DROP/MODIFY` 分语句写清晰）。
2. **`common-api` 纯净门禁（`ApiPurityTest`）**：禁止引入 Spring / MyBatis / Jackson / Lombok / Servlet / Swagger 等注解和导入；跨服务引用仅允许 `com.stellarloft.<svc>.api.*` 与 `com.stellarloft.<svc>.event.*`。
3. **服务分层与实体门禁（`ArchitectureGateTest`）**：
   - `Controller` 必须在 `.controller`，`ServiceImpl` 必须在 `.service.impl`，`Mapper` 必须在 `.map`。
   - `Controller` 严禁直接导入本服务的 `.map.*`。
   - **每个 `@TableName` 实体必须有对应的 `<EntityName>Converter`（位于 `.converter` 包）**，或显式登记在 `ArchitectureGateTest.everyEntityHasConverter` 的例外映射中。
4. **读写分离路由红线（`ReadWriteDataSourceConfiguration`）**：
   - 无显式 `@Transactional` 的 HTTP `GET / HEAD` 请求强制走只读连接池 `stellar-read-pool`（`readOnly = true`）；**禁止在读接口中懒写库**。
   - 查询接口应显式声明 `@Transactional(readOnly = true)` 或保持纯只读；所有写入/锁定读必须走 `@Transactional`（默认 `readOnly = false`）。
5. **雪花 ID 与时间契约（`JacksonConfig` / `MyBatisPlusConfig`）**：
   - JSON 中的 `Long` / `long` 全局自动序列化为**字符串**（防 JS 精度丢失），`LocalDateTime` 按 `Asia/Shanghai` 序列化为带偏移 ISO-8601；分页面限 `pageSize` 最大 `50`。
   - `ApiResponse.ok(...)` 包装所有 REST 响应（仅 SSE 流返回 `ResponseEntity<SseEmitter>`）。
6. **错误码复用（`ErrorCode`）**：优先复用既有错误码：`VALIDATION_FAILED(10001, 400)`、`UNAUTHORIZED(10003, 401)`、`FORBIDDEN(10004, 403)`、`ACCOUNT_DISABLED(10005, 403)`、`ACCOUNT_MUTED(10006, 403)`、`NOT_FOUND(20004, 404)`、`STATE_NOT_ALLOWED(20005, 409)`、`TOO_MANY_REQUESTS(30002, 429)`。**非参与者访问/操作他人会话或消息统一返回 `404 / NOT_FOUND`**，防止泄漏会话或消息存在性。

---

## 四、模块一开发指导：用户端私信撤回、单向删除与隐藏会话

### 4.1 目标产品语义与核心规则

| 操作 | 作用范围 | 权限与时效规则 | 对双方视图、未读、预览、举报与导出的影响 |
| :--- | :--- | :--- | :--- |
| **撤回单条消息** | **双向生效** | 仅消息 `senderId` 本人；`status == NORMAL`；发送后 **120 秒**（可配置，默认 2 分钟）内；不限制用户当前是否被禁言/拉黑对端（但封禁/禁用账号 `requireActiveUser` 仍拦截） | `status` 置 `RECALLED`，`recalled_at` 落库；双方聊天窗返 `isRecalled=true` 且 `content=""`（前端按 `senderId` 渲染「你撤回了一条消息」/「对方撤回了一条消息」）；若接收方原本 `is_read=0`，同步置 `is_read=1` 并扣减接收方未读计数；若为 `last_message_id`，更新会话共用预览并推送 SSE 帧 `message_recalled`；**已提交的举报快照保留，`reportRef` 拒绝针对已撤回消息新建举报**；账号导出脱敏为空串 |
| **用户删除单条消息** | **仅当前操作方单向隐藏** | 会话双侧参与者任一方（`senderId` 或 `receiverId`）均可操作任意历史消息（无论是否超过撤回时间、无论对方是否已读，也兼容对已撤回/已被管理员删除的占位条做清理） | 仅修改 `deleted_by_sender = 1` 或 `deleted_by_receiver = 1`；**绝不修改 `t_message.status` 或 `content`**；对方视图、对方未读数、对方会话预览与后台治理取证/举报均完全不受影响；若本人未读该消息（`receiver_id=me && is_read=0`），同步标已读并扣减己方未读；若恰好删了己方当前会话列表中最后可见的那一条，为己方重新定位下一条可见消息并写己方预览覆写列；己方导出过滤该条 |
| **隐藏 / 删除会话** | **仅当前操作方单向生效** | 会话双侧参与者任一方；支持两种模式参数（建议默认 `clearHistory=true`） | ① 将己方 `hidden` 置 `1`；② 清零己方未读数（同步执行同 `markRead` 的 `t_message.is_read=1`）；③ `clearHistory=true` 时把己方清屏水位 `cleared_before_id` 推进到当前会话最大消息 ID（`id <= 水位` 的老消息对该侧永久隐藏）；④ **复活规则**：当对方发来新消息或己方再次向对方发起/发送私信时，自动将 `hidden` 恢复为 `0` 并在会话列表重新浮出（仅展示新于清屏水位的消息，未清屏则显示全部）；直接按 URL 打开 `/conversations/{id}` 访问发消息亦只按清屏水位过滤返回 |

> [!IMPORTANT]
> **为什么用户「删除单条私信」必须单向化、不能复用 `adminDelete` 的 `DELETED` 状态？**  
> 因为在社交骚扰或交易争议场景，如果发送方可以「双向物理或全局逻辑删除」已发送消息，发送方发完骚扰/欺诈内容后过几小时直接删掉，接收方既失去举证聊天记录，也无法发起 `REPORT_TARGET_TYPE = MESSAGE` 举报。单向删除只影响「操作者自己看不见」，完美兼顾收件箱整理与安全举证两条底线。

### 4.2 数据库迁移设计（`content-service` Flyway `V44__user_message_recall_delete_hide.sql`）

保持 `V8` 不变，在 `V44` 中新增最小必要列与索引（MySQL 8.0 & H2 `MODE=MySQL` 双兼容，拆分独立 `ALTER` 语句）：

```sql
-- =============================================================
-- V44：用户端私信扩展（撤回 / 单向删除 / 会话按侧隐藏与清屏水位）
-- =============================================================

-- 1) t_message：补充撤回时间与双侧单向删除标记，扩展 status 注释
ALTER TABLE t_message
    ADD COLUMN recalled_at DATETIME NULL COMMENT '发送者撤回时间' AFTER read_at;

ALTER TABLE t_message
    ADD COLUMN deleted_by_sender TINYINT NOT NULL DEFAULT 0 COMMENT '发送者单向删除：0 否 / 1 是' AFTER status;

ALTER TABLE t_message
    ADD COLUMN deleted_by_receiver TINYINT NOT NULL DEFAULT 0 COMMENT '接收者单向删除：0 否 / 1 是' AFTER deleted_by_sender;

ALTER TABLE t_message
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'NORMAL'
        COMMENT 'NORMAL / RECALLED（发送者撤回） / DELETED（管理员删除）';

-- 2) t_conversation：按侧隐藏、清屏水位及预览辅助字段（镜像 a_unread / b_unread 对称建模）
ALTER TABLE t_conversation
    ADD COLUMN a_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'A 侧隐藏会话：0 否 / 1 是' AFTER b_unread;

ALTER TABLE t_conversation
    ADD COLUMN b_hidden TINYINT NOT NULL DEFAULT 0 COMMENT 'B 侧隐藏会话：0 否 / 1 是' AFTER a_hidden;

ALTER TABLE t_conversation
    ADD COLUMN a_cleared_before_id BIGINT NULL COMMENT 'A 侧清屏水位（<= 该 ID 的消息对 A 不可见）' AFTER b_hidden;

ALTER TABLE t_conversation
    ADD COLUMN b_cleared_before_id BIGINT NULL COMMENT 'B 侧清屏水位（<= 该 ID 的消息对 B 不可见）' AFTER a_cleared_before_id;

ALTER TABLE t_conversation
    ADD COLUMN last_message_sender_id BIGINT NULL COMMENT '最后一条共享消息的发送者 ID' AFTER last_message_preview;

ALTER TABLE t_conversation
    ADD COLUMN last_message_status VARCHAR(16) NULL COMMENT '最后一条共享消息状态：NORMAL / RECALLED / DELETED' AFTER last_message_sender_id;

-- 当某侧单向删除了当前 last_message_id 时，仅覆写该侧看到的末条摘要；收到新消息时置 NULL 恢复共享口径
ALTER TABLE t_conversation
    ADD COLUMN a_override_last_message_id BIGINT NULL COMMENT 'A 侧局部覆写末条消息 ID（0 表示 A 侧无可见消息）' AFTER last_message_status;

ALTER TABLE t_conversation
    ADD COLUMN a_override_last_message_at DATETIME NULL COMMENT 'A 侧局部覆写末条时间（用于排序回退）' AFTER a_override_last_message_id;

ALTER TABLE t_conversation
    ADD COLUMN a_override_last_message_preview VARCHAR(120) NULL COMMENT 'A 侧局部覆写末条预览' AFTER a_override_last_message_at;

ALTER TABLE t_conversation
    ADD COLUMN b_override_last_message_id BIGINT NULL COMMENT 'B 侧局部覆写末条消息 ID（0 表示 B 侧无可见消息）' AFTER a_override_last_message_preview;

ALTER TABLE t_conversation
    ADD COLUMN b_override_last_message_at DATETIME NULL COMMENT 'B 侧局部覆写末条时间' AFTER b_override_last_message_id;

ALTER TABLE t_conversation
    ADD COLUMN b_override_last_message_preview VARCHAR(120) NULL COMMENT 'B 侧局部覆写末条预览' AFTER b_override_last_message_at;

-- 3) 会话可见列表双路索引（支撑 UNION ALL 消除 OR 扫描）
ALTER TABLE t_conversation
    ADD KEY idx_a_visible_time (user_a_id, a_hidden, last_message_at, id);

ALTER TABLE t_conversation
    ADD KEY idx_b_visible_time (user_b_id, b_hidden, last_message_at, id);
```

> [!TIP]
> **为什么不新建 `t_conversation_member` 表，而在 `t_conversation` 上对称加列？**  
> `t_conversation` 天然是 `uk_pair(user_a_id, user_b_id)` 确定性 2 人会话，既有 `a_unread / b_unread` 与 `MessageServiceImplConcurrencyTest` 全部围绕这一张表加 `FOR UPDATE` 行锁串行化。对称加列后，**无需修改锁模型、无需维护跨表未读同步、无需改造注销清理器 `MessageCleanupParticipant` 删表顺序**，风险最小且与 V8 架构完全同构。

### 4.3 API 契约与 DTO / VO 演进（`notification-service`）

1. **新增 REST 端点（全部要求登录、只操作当前 `@AuthenticationPrincipal`）**：

| 接口 | Controller | 描述与状态码约定 |
| :--- | :--- | :--- |
| `POST /api/messages/{id}/recall` | `MessageController` | **撤回单条消息**。成功返回 `200 + ApiResponse<MessageView>`；非会话参与者或消息不存在 → `404/20004`；是接收方而不是发送方（或本人已单向删该消息）→ `403/10004` 或 `409/20005`（推荐：`!senderId.equals(userId)` 返回 `403/10004`「只能撤回自己发送的消息」，确保本人看不到也不泄信息：若非参与者一律先判并返回 `404/20004`！）；已超撤回时间窗 / 已被管理员删除 / 已撤回 → `409/20005`；若原本处于封禁/禁用 → `403/10005` |
| `DELETE /api/messages/{id}` | `MessageController` | **单向删除单条消息（仅对自己隐藏）**。成功返回 `200 + ApiResponse<MessageDeleteResponse>`（含 `{ deleted: true, conversationUnreadCount, totalUnreadCount }`，方便前端同步角标，也可无负载返回 `200` 封装；避免 204 让前端多一次请求读未读总数）；非参与者或不存在或**己方已删过** → `404/20004` |
| `DELETE /api/conversations/{id}` | `ConversationController` | **隐藏会话**。支持可选参数 `@RequestParam(defaultValue = "true") boolean clearHistory`。成功返回 `200 + ApiResponse<ConversationHideResponse>`（含 `{ hidden: true, cleared: clearHistory, totalUnreadCount }`）；非参与者或不存在 → `404/20004` |

> [!NOTE]
> 检查 [gateway/src/main/resources/application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L109-L113) 与 [notification/config/SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/config/SecurityConfig.java#L59)：  
> `/api/messages/**` 与 `/api/conversations/**` 均已路由至 `stellar-notification-route` 且受 `.authenticated()` 保护，Gateway 的 `globalcors` 已放行 `POST` / `DELETE`，**无需额外改动网关或安全过滤器规则**。如需对 `recall`/`delete` 做 Sentinel 精细流控，可在 Nacos `stellar-gateway-gw-api-rules` 与 `GatewaySentinelRuleTest` 同步补充。

2. **既有 VO 扩展（完全向后兼容，新增可空/布尔字段）**：
   - **`MessageView`**（[MessageView.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/vo/MessageView.java)）：
     - 保留原字段：`id`, `conversationId`, `senderId`, `receiverId`, `content`, `isDeleted`, `createdAt`。
     - 新增字段：`@Schema(description = "消息状态：NORMAL / RECALLED / DELETED") String status`、`@Schema(description = "是否已被发送者撤回") Boolean isRecalled`、`@Schema(description = "撤回时间", nullable = true) LocalDateTime recalledAt`。
     - 脱敏规则：`MessageConverter.toView` 中当 `RECALLED` 或 `DELETED` 时，强制输出 `content = ""`，避免任何场景泄露原文。
   - **`ConversationItem`**（[ConversationItem.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/vo/ConversationItem.java)）：
     - 新增：`@Schema(description = "当前我方视图末条消息状态", nullable = true) String lastMessageStatus`、`@Schema(description = "当前我方视图末条消息发送者 ID", nullable = true) Long lastMessageSenderId`。
     - 计算逻辑：若我方 `override_last_message_id == null`，使用共享列（`lastMessagePreview / lastMessageAt / lastMessageSenderId / lastMessageStatus`）；若 `override_last_message_id == 0`，返回空摘要（`""`）或清屏/删空后的最近可见时间，并可由前端判断展示「暂无可见消息」；若 `override_last_message_id > 0`，直接使用 `override_*` 字段与局部预览。

### 4.4 核心并发、事务与边界实现细节

#### 1) 撤回单条消息（`recall(Long userId, Long messageId)`）
1. **配置**：`stellar.message.recall-window-seconds: 120`（通过 `@Value` 或 `@ConfigurationProperties` 注入，加 `Clock` 便于测试控制时间边界）。
2. **前置账号校验（事务外）**：调用 `userService.requireActiveUser(userId)`（封禁/禁用账号禁止写操作；不限制禁言与已拉黑状态）。
3. **锁序与原子执行（`TransactionTemplate` 内）**：
   - 先普通查 `Message pre = messageMapper.selectById(messageId)`；若为空抛 `404/20004`。
   - 检查 `pre` 是否参与者（`senderId == userId || receiverId == userId`）及是否被 `userId` 单向删（`senderId == userId && deletedBySender == 1` 等），不满足一律抛 **`404/20004`**（防存在性泄露）。
   - 若 `!pre.getSenderId().equals(userId)` 抛 **`403/10004`**（`"只能撤回自己发送的消息"`）。
   - **进入严格锁序**：
     1. `Conversation conv = conversationMapper.selectByIdForUpdate(pre.getConversationId())`；
     2. `Message msg = messageMapper.selectByIdForUpdate(messageId)`；
     3. 复核 `msg != null` 且未单向删；若 `Message.STATUS_DELETED.equals(msg.getStatus())` 抛 `409/20005`（`"该消息已被删除"`）；若 `Message.STATUS_RECALLED.equals(msg.getStatus())` 抛 `409/20005`（`"该消息已被撤回"`）；
     4. 时间窗校验：`LocalDateTime now = LocalDateTime.now(clock)`，若 `msg.getCreatedAt().plusSeconds(recallWindowSeconds).isBefore(now)` 抛 `409/20005`（`"发送超过 2 分钟的消息无法撤回"`）；
     5. 更新 `t_message`：若原本 `msg.getIsRead() == 0`，**连同置 `is_read = 1, read_at = now`** 写入 `status = 'RECALLED', recalled_at = now`（注意带上 `WHERE id = #{id} AND status = 'NORMAL'`）；
     6. 维护接收者未读计数：若原 `msg.getIsRead() == 0`，调用 `conversationMapper.decrementUnread(conv.getId(), msg.getReceiverId(), 1)`（SQL 用 `GREATEST(a_unread - #{delta}, 0)`）；
     7. 维护双方预览：
        - 若 `Objects.equals(conv.getLastMessageId(), messageId)`：调用 `fixPreviewOnRecall(conv.getId(), messageId, RECALLED_PLACEHOLDER, Message.STATUS_RECALLED)`（共用预览写中性文案 `"对方撤回了一条消息"` 或 `"该消息已撤回"`，前端也可结合 `lastMessageSenderId == currentUserId` 渲染「你撤回了一条消息」）；
        - 同时检查并刷新 `a_override_last_message_id == messageId` 或 `b_override_last_message_id == messageId`（仅当对方此前单向删了更新一条导致局部覆写刚好落到本消息上时更新其覆写预览为 `RECALLED_PLACEHOLDER`）；
     8. 计算接收方当前全站未读总数 `receiverTotalUnread = conversationMapper.sumUnread(msg.getReceiverId())`，发布领域事件 `DirectMessageRecalledEvent`（`AFTER_COMMIT` 异步推 SSE）。

#### 2) 单向删除单条消息（`deleteForUser(Long userId, Long messageId)`）
1. 前置校验 `userService.requireActiveUser(userId)`（事务外）。
2. 先 `selectById` 确认存在性与参与性 + 未对本侧删过；进入事务后严格按 **`t_conversation FOR UPDATE` → `t_message FOR UPDATE`** 加锁：
   - 若我是 `senderId`：置 `deleted_by_sender = 1`；若我是 `receiverId`：置 `deleted_by_receiver = 1`（同为 `AND deleted_by_* = 0` 条件更新）；
   - **未读守恒**：若 `userId.equals(msg.getReceiverId()) && Integer.valueOf(0).equals(msg.getIsRead())`：将 `msg` 的 `is_read = 1, read_at = now`，并原子执行 `conversationMapper.decrementUnread(conv.getId(), userId, 1)`；
   - **己方局部预览刷新**：判断我方当前有效末条消息 ID（`myOverrideId != null ? myOverrideId : conv.getLastMessageId()`）是否等于 `messageId`；仅当相等时，查询我方仍可见的最新 1 条消息（`WHERE conversation_id = #{cid} AND <我未单向删> AND (<clearedBeforeId IS NULL> OR id > #{clearedBeforeId}) ORDER BY id DESC LIMIT 1`），把它的 `(id, createdAt, previewByStatus)` 写入我方的 `*_override_last_message_*`（若查不到任何消息，将 `*_override_last_message_id = 0`, `*_override_last_message_preview = ""`, `*_override_last_message_at = conv.getLastMessageAt()`）。**对方任何字段零改动**。

#### 3) 隐藏会话与恢复可见（`hideConversation(Long userId, Long conversationId, boolean clearHistory)`）
1. 前置校验 `userService.requireActiveUser(userId)`（事务外）。
2. 事务内先 `selectByIdForUpdate(conversationId)` 校验参与者（非参与者 404）：
   - 置 `hidden = 1`（根据 `userId` 为 A 还是 B 落 `a_hidden` / `b_hidden`）；
   - 无论 `clearHistory` 为 true/false，**清零当前用户的本会话未读**（调用 `messageMapper.markRead(conversationId, userId)` + `conversationMapper.clearUnread(conversationId, userId)` —— 完全满足 V8 `a_unread / b_unread == COUNT(is_read=0)` 不变量！）；
   - 若 `clearHistory == true`：将 `*_cleared_before_id` 推进到 `GREATEST(COALESCE(*_cleared_before_id, 0), COALESCE(conv.getLastMessageId(), 0))`，并将我方 `*_override_last_message_id = 0`、`*_override_last_message_preview = ""`。
3. **`send` / `start` 发新消息时的会话状态重置**：
   - 在 `ConversationMapper` 更新 `last_message_*` 的同一条原子 `UPDATE`（已有 `selectByIdForUpdate` 行锁保护）中同步执行：
     `a_hidden = 0, b_hidden = 0, a_override_last_message_id = NULL, a_override_last_message_at = NULL, a_override_last_message_preview = NULL, b_override_last_message_id = NULL, b_override_last_message_at = NULL, b_override_last_message_preview = NULL, last_message_sender_id = #{senderId}, last_message_status = 'NORMAL'`。
   - **效果**：A 清屏并隐藏会话后，当 B 发来新消息或 A 重新发起私信时，双方 `hidden` 归 0 且展示最新消息预览，而 A 的 `a_cleared_before_id` 水位依然有效，老历史消息不会重新冒出！
4. **读写列表与详情查询改造**：
   - `listConversations(userId, page, pageSize)`：在 `ConversationMapper` 编写显式 `UNION ALL` + 排序分页 SQL（`@Select`，只读），分别命中 `idx_a_visible_time` 与 `idx_b_visible_time`：
     - 分支 A：`user_a_id = #{userId} AND a_hidden = 0`（排序时间取 `COALESCE(a_override_last_message_at, last_message_at)`）；
     - 分支 B：`user_b_id = #{userId} AND b_hidden = 0`（排序时间取 `COALESCE(b_override_last_message_at, last_message_at)`）；
     - 单独一条 `countVisibleConversations(userId)`（两分支 `COUNT(*)` 相加）组装 `PageResult`，避免 MyBatis-Plus 分页插件对 `UNION ALL` 的 SQL 解析兼容性风险。
   - `getConversation(userId, conversationId, beforeId, pageSize)`：在 `MessageMapper` 过滤条件加入：
     - `((sender_id = #{userId} AND deleted_by_sender = 0) OR (receiver_id = #{userId} AND deleted_by_receiver = 0))`
     - 若该侧 `clearedBeforeId != null`，额外加 `AND id > #{clearedBeforeId}`；
     - 同样对 `ConversationItem` 计算当前侧可见末条摘要。

#### 4) SSE 实时推送与关联模块联动（**必查清单**）
1. **SSE 多实例推送**：
   - 新增事件 [DirectMessageRecalledEvent](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/event/)（`receiverId`, `senderId`, `conversationId`, `messageId`, `recalledAt`, `receiverUnreadCount`, `senderUnreadCount`, `wasLastMessage`, `lastMessagePreview`）。
   - 在 [MessageStreamListener.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/listener/MessageStreamListener.java) 新增 `@Async("notificationExecutor") @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)` 监听 `onMessageRecalled`：使用 `LinkedHashMap`（禁止 `Map.of` 遇到 null 抛 NPE）向 `receiverId`（以及 `senderId` 多端同步）推送 `event: "message_recalled"`。底层 `NotificationStreamService.push` 自动经 `SsePushPublisher` 广播到全集群在线连接。
   - 单向删除未读消息或隐藏会话时，若本端未读总数减少，可向 `operatorUserId` 推送同步事件（如 `message_unread` `{ totalUnreadCount, conversationId }`）刷新多标签页角标（**严禁推送给对方**）。
2. **举报拦截口径**：[MessageServiceImpl.reportRef](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L171-L179) 增加己方单向删除拦截与 `RECALLED` 拦截：
   ```java
   if (!participant || !Message.STATUS_NORMAL.equals(message.getStatus()) || isDeletedForUser(message, reporterId)) {
       throw new BizException(ErrorCode.NOT_FOUND, "消息不存在");
   }
   ```
   已入库的 `t_report` 工单仍可通过 `adminRef()` 查看审计字段与提交快照，不受单向删/撤回影响；管理员 `adminDelete` 对 `RECALLED` 消息若允许继续处置（置 `DELETED`）或返回 `409`，需在 `adminDelete` 与测试中明确规定（推荐：已 `RECALLED` 仅记录已撤回或允许管理升级为 `DELETED`——为与「违规消息仍可被管理员追责」兼容，推荐允许管理员将已举报的 `RECALLED` 消息升级处置为 `DELETED` 并记录审计）。
3. **账号数据导出隐私修复**：修改 [MessageExportMapper.messages](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/MessageExportMapper.java#L14-L24)，仅导出当前 `userId` 未单向删、高于其 `cleared_before_id` 水位且 `status = 'NORMAL'` 的原文（或对 `RECALLED` / `DELETED` 将 `content` 列投影为 `CASE WHEN m.status = 'NORMAL' THEN m.content ELSE '' END AS content`），堵死「借数据导出读他人撤回私信」漏洞！

---

## 五、模块二开发指导：用户登录历史自主查询

### 5.1 目标产品语义与隐私红线

1. **可见范围边界（核心隐私隔离）**：
   - 用户只能查询 **`t_login_audit.user_id = 当前登录用户 ID`** 的记录，禁止按 `account_masked` 模糊反查（`account_masked` 存在跨账号碰撞，且限流/不存在账号记录的 `user_id` 本就为 `NULL`）。
   - 返回记录涵盖该 `userId` 名下全部已落地类型：`SUCCESS`（密码 / OAuth / 2FA / 强制 2FA 完成）、`FAILED`（错密 / 2FA 错码 / Refresh Token 重放检测）、`BLOCKED`（封禁或禁用态尝试登录）、`CHALLENGE`（主凭证通过等待 2FA）、`RATE_LIMITED`（若已关联到 `userId`）。
2. **IP 与账号脱敏红线**：
   - `client_ip` **绝不直接作为 API 响应字段，绝不打印到日志**；统一通过 [IpMask.mask(row.getClientIp())](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/IpMask.java) 转为 `ipMasked`（IPv4 前 3 段 / IPv6 前 4 组）。
   - `userAgent` 经 [DeviceLabels.of(row.getUserAgent())](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/DeviceLabels.java) 提取设备短标签，原 UA 字符串截断到 `120` 字符（与 [UserTokenConverter.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/converter/UserTokenConverter.java#L9) 保持一致）。
   - `accountMasked` 若为 `""`（如 `RefreshTokenReuseHandler` 传入 `account = null`）或 `null`，Converter 层保留 `null` 或按需展示。
3. **保留窗口一致性**：
   - 由于 `IdentityDataCleanupJob` 默认每晚清扫超过 `stellar.audit.login-retention-days`（默认 `30` 天）的数据，接口默认展示留存窗口内历史，并在响应中透出 `retentionDays` 字段供前端提示「仅保留近 30 天记录」。

### 5.2 数据库迁移设计（`content-service` Flyway `V45__login_audit_user_query_index.sql`）

保持 `V26` 与 `V38` 不变，为个人登录历史按结果筛选及按 `(created_at DESC, id DESC)` 稳定分页增加覆盖序索引：

```sql
-- =============================================================
-- V45：用户登录历史自主查询复合索引
-- 覆盖 WHERE user_id = ? [AND result = ?] ORDER BY created_at DESC, id DESC
-- 先新增后删旧 idx_user_time（新索引含前缀 (user_id, created_at) 可部分替代，或保留单路排序能力）
-- =============================================================

ALTER TABLE t_login_audit
    ADD INDEX idx_user_created_id (user_id, created_at, id);

ALTER TABLE t_login_audit
    ADD INDEX idx_user_result_created_id (user_id, result, created_at, id);

ALTER TABLE t_login_audit
    DROP INDEX idx_user_time;
```

> [!NOTE]
> 同时存在 `idx_user_created_id (user_id, created_at, id)`（全量翻页免 filesort）和 `idx_user_result_created_id (user_id, result, created_at, id)`（按结果过滤免 filesort），由于用户维度审计表每 30 天定期物理清理且单人行数有限，两条索引写放大极微而读性能最优。

### 5.3 写入端顺带加固（`identity-service`）

1. **统一 `Asia/Shanghai` 时钟**：检查 [LoginAuditRecorder.java:56](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/LoginAuditRecorder.java#L56) 与 [IdentityDataCleanupJob.java:67](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/IdentityDataCleanupJob.java#L67)，将 `LocalDateTime.now()` 改为使用 `Clock`（默认 `Clock.system(ZoneId.of("Asia/Shanghai"))`，双构造器 `@Autowired` 注入以保留单测可控时钟能力——与 `NotificationDigestScheduler` 同范式）。
2. **可选：登录方式与 reason 枚举收敛**：提取 `LoginAuditReason` 常量或工具映射（例如 `null` -> 密码登录成功；`OAUTH_GITHUB` -> GitHub 登录；`TWO_FACTOR_TOTP` -> 两步验证；`TWO_FACTOR_RECOVERY_CODE` -> 恢复码验证；`BAD_CREDENTIALS` -> 密码或账号校验未通过；`REFRESH_TOKEN_REUSE` -> 检测到令牌重放异常），确保前端有稳定清晰的文案且与旧历史行完全兼容（未知 reason 回落默认说明或原值透传，绝不报错 500）。

### 5.4 REST API 与四层类设计（`identity-service`）

1. **控制器与路径**：新增 `AccountLoginHistoryController`（或扩展在 `/api/account` 下），路由：
   - **`GET /api/account/login-history`**
   - 权限：由 [identity/config/SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/SecurityConfig.java#L71) 既有的 `.requestMatchers("/api/account/**").authenticated()` 自动覆盖；Gateway `stellar-identity-route`（[application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L95)）已包含 `/api/account/**`，**网关与安全链零改动**（注意更新 `GatewayCorsDedupeAndPathMatrixTest` 补充路由矩阵用例）。
   - 请求参数：
     - `page`（`int`，默认 `1`，`@Min(1)`）
     - `pageSize`（`int`，默认 `10`，`@Min(1) @Max(50)`）
     - `result`（`String`，可选；若非空仅允许 `SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED`，否则抛 `BizException(ErrorCode.VALIDATION_FAILED, "result 筛选值不合法")`）
     - `days`（`Integer`，可选；若传值要求 `@Min(1) @Max(30)`，且实际按 `Math.min(days, retentionDays)` 截断过滤 `created_at >= now.minusDays(effectiveDays)`）
2. **响应 VO 设计（遵循 `ArchitectureGateTest` 与 `JacksonConfig`）**：
   - `LoginHistoryItem` record：
     - `Long id`（JSON 为字符串）
     - `String result`（`SUCCESS` / `FAILED` / `BLOCKED` / `CHALLENGE` / `RATE_LIMITED`）
     - `String resultLabel`
     - `String reason`（nullable）
     - `String reasonLabel`（nullable）
     - `String accountMasked`（nullable，空串归一为 null）
     - `String deviceLabel`（如 `"Chrome · Windows"`）
     - `String userAgent`（nullable，<=120 字符）
     - `String ipMasked`（nullable，严格走 `IpMask.mask`）
     - `LocalDateTime createdAt`
   - `LoginHistoryResponse` record（或复用 `PageResult<LoginHistoryItem>` 并带 `retentionDays`）：
     ```java
     public record LoginHistoryResponse(
             List<LoginHistoryItem> items,
             int total,
             int page,
             int pageSize,
             int retentionDays) {}
     ```
     （注意：`PageResult<T>` 本身字段名也是 `records, total, current, size`，`AccountSessionListResponse` 则是 `items, total`；建议与全站列表接口习惯统一用 `PageResult<LoginHistoryItem>` 或在 Swagger 上明确记录字段命名，推荐直接沿用全站分页标准 `PageResult<LoginHistoryItem>` 并通过响应头或内嵌字段声明保留期，或使用清晰分页结构，防止前端多套分页解析适配。）
3. **Service 与 Mapper**：
   - `AccountLoginHistoryService` + `AccountLoginHistoryServiceImpl`（位于 `.service.impl` 包），方法加 `@Transactional(readOnly = true)`（确保无事务切换、直连 `stellar-read-pool`）。
   - 只允许查当前用户：`LambdaQueryWrapper<LoginAudit>` 强制 `.eq(LoginAudit::getUserId, userId)`、可选 `.eq(hasText(result), LoginAudit::getResult, normalizedResult)`、可选 `.ge(days != null, LoginAudit::getCreatedAt, cutoff)`、`.orderByDesc(LoginAudit::getCreatedAt).orderByDesc(LoginAudit::getId)`，调用 `loginAuditMapper.selectPage(new Page<>(page, pageSize), wrapper)`。
   - 转换逻辑集中收敛在 `LoginAuditConverter.toHistoryItem(LoginAudit row)`，与 `LoginAudit` 实体一对一满足 `ArchitectureGateTest` 门禁。

---

## 六、模块三开发指导：摘要快照问答评论跳转 ID 完整收口

如第二章核查所示，**站内快照（`t_notification_digest_item`）与 API（`NotificationDigestItemResponse`）已经具备 `answerCommentId` 与 `questionCommentId`**。本节重点指导开发补齐**剩余的 3 个工程缺口**：跨服务摘要邮件跳转链接、站内权威跳转路径收口、端到端 SQL 与邮件模板验证。

### 6.1 补齐跨服务摘要邮件的分组直达链接

1. **防腐层原则（红线）**：`mail-service` 绝对不解析通知类型、问题/回答/评论层级关系；由 `notification-service` 的 [NotificationEmailMapper](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationEmailMapper.java#L46-L74) 统一生成相对路径 `linkPath`，再随内部契约传给 `mail-service`。
2. **抽出共用目标路径计算函数（防逻辑重复）**：
   - 在 [NotificationEmailMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationEmailMapper.java) 中提取私有共享纯函数 `resolveTargetPath(String notificationType, String groupKeyName, Long questionId, Long answerId, Long answerCommentId, Long questionCommentId, Long postId, Long commentId, Long actorId)`：
     1. **`questionId != null`（严格顺序不可调换）**：
        - 若 `questionCommentId != null` → `"/questions/" + questionId + "?questionComment=" + questionCommentId`（问题评论直接挂在问题下，不拼 `#answer-`）；
        - 否则先拼 `anchor = (answerId != null ? "#answer-" + answerId : "")`；
        - 若 `answerCommentId != null` → `"/questions/" + questionId + "?answerComment=" + answerCommentId + anchor`；
        - 否则 → `"/questions/" + questionId + anchor`。
     2. **关注用户**：`TYPE_FOLLOW_USER.equals(notificationType)` 或 `"FOLLOW".equals(groupKeyName)` 且 `actorId != null` → `"/users/" + actorId`。
     3. **举报结果**：`TYPE_REPORT_RESULT.equals(notificationType)` 或 `"REPORT".equals(groupKeyName)` → `"/reports/mine"`。
     4. **帖子与帖子评论**：`postId != null` → `"/posts/" + postId + (commentId != null ? "#comment-" + commentId : "")`。
     5. **兜底**：`"/notifications"`。
   - 基于该共享函数，同时提供：
     - `linkPathOf(NotificationResponse notification)`（单条通知邮件与站内用，行为 100% 保持不变）；
     - `linkPathOf(DigestGroup group)`（传给 `DigestMailListener` 拼装摘要邮件各分组样本直达链接）；
     - `linkPathOf(NotificationDigestItem item)`（供 `NotificationDigestConverter` 为站内摘要详情填充权威 `targetPath`！）。
3. **扩展 `common-api` 与 `mail-service` 契约（全部保持向后兼容，可空）**：
   - [DigestMailGroupDto.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/mail/api/DigestMailGroupDto.java)：增加 `String linkPath`（并保留 3 参兼容构造器 `DigestMailGroupDto(label, count, sampleContent) { this(label, count, sampleContent, null); }`，既有测试无需大面积重写）。
   - [InternalDigestMailTriggerRequest.GroupItem](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/mail/api/InternalDigestMailTriggerRequest.java#L27-L32)：增加 `String linkPath`（可为 null，同样保留 3 参兼容构造器）。
   - [DigestMailGroup.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/dto/DigestMailGroup.java)：增加 `String linkPath`（保留 3 参兼容构造器）。
   - **链路传递改造**：
     - [DigestMailListener.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/listener/DigestMailListener.java#L37-L40)：传入 `NotificationEmailMapper.linkPathOf(group)`；
     - [NotificationMailFeignClient.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/client/NotificationMailFeignClient.java#L49)：透传 `g.linkPath()`；
     - [InternalMailController.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/controller/InternalMailController.java#L148)：透传 `item.linkPath()`；
     - [EmailNotificationServiceImpl.enqueueDigest](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/EmailNotificationServiceImpl.java#L151-L158)：对 `trigger.groups()` 中的每个 `g.linkPath()` 做 `normalizePath`（安全防开放重定向：仅接收 `/` 开头相对路径，否则回落摘要总链接或 null）并拼接 `properties.getBaseUrl()` 传入 `MailTemplates.digest(...)`。
4. **模板安全渲染（[MailTemplates.digest](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/domain/service/MailTemplates.java#L118-L173)）**：
   - 为保持旧签名测试兼容，可重载或扩展 `DigestMailGroup` 内含 `link`（由 `EmailNotificationServiceImpl` 把相对路径拼好完整 URL 或传 `baseUrl`）；
   - HTML 正文中当分组具备有效链接时，把样本摘要或「查看详情」渲染为 `<a href="escape(groupUrl)">...</a>`（同样经 `HtmlUtils.htmlEscape` 转义，`oneLine` 清洗）；纯文本正文在样本行尾追加直达 URL，确保 HTML 与 Text 正文一致。

### 6.2 站内摘要快照 `targetPath` 一致性收口（零 DDL 改动）

在 [NotificationDigestItemResponse.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/vo/NotificationDigestItemResponse.java) 中**新增只读派生字段**：

```java
@Schema(description = "后端权威计算的分组样本站内相对跳转路径", nullable = true)
String targetPath
```

- 在 [NotificationDigestConverter.toItem](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/converter/NotificationDigestConverter.java#L55-L61) 中直接调用 `NotificationEmailMapper.linkPathOf(item)` 填充 `targetPath`（`V36` 之前的老摘要行缺失问答评论 ID 时也会自动按现有非空字段降级跳问题/回答，绝不抛异常，且不需改动 `t_notification_digest_item` 表结构）。
- **语义边界提示（须写入 Swagger / 接口说明）**：每条分组快照只代表该 `groupKey` 在窗口内**最新一条未读样本通知**的定位目标；同一分组若既含回答评论又含帖子评论，保留最新时间者（若恰好同秒则按原始 `type` 字典序稳定取一）。

### 6.3 补齐 H2 真实 SQL 与邮件模板验证用例

1. **新增 `NotificationDigestSqlTest`**（放在 `notification-service`，参考 [NotificationBlockCleanupSqlTest.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/test/java/com/stellarloft/notification/service/impl/NotificationBlockCleanupSqlTest.java)）：
   - 使用 H2 `MODE=MySQL;DATABASE_TO_LOWER=TRUE` + 真实 MyBatis `NotificationDigestMapper` & `NotificationDigestItemMapper`；
   - 构造混合通知数据：`COMMENT_POST` + `ANSWER_COMMENT`（带 `question_id, answer_id, answer_comment_id`）+ `COMMENT_QUESTION`（带 `question_id, question_comment_id`）+ `VOTE_QUESTION_COMMENT` + `MENTION`（`@` 在回答评论下）+ `DIGEST`（必须被排除）；
   - 实测执行 `digestMapper.aggregateGroups(...)` -> `DigestAggregator.merge` -> `itemMapper.insert(...)` -> `NotificationDigestConverter.toItem`，验证：
     - 窗口函数 SQL 在 MySQL 方言下的列映射（下划线转驼峰）确实正确读出了 `answerCommentId` 与 `questionCommentId`；
     - `COMMENT` 分组按 `latestAt` 取最新样本且 `targetPath` 精确等于 `/questions/{qid}?questionComment={qcid}` 或 `/questions/{qid}?answerComment={acid}#answer-{aid}`；
     - 补充验证 `NotificationCleanupParticipant` 清理摘要时通过 `itemMapper.deleteByDigestIds(ids)` 精确删掉明细、绝不误删他人的 `t_notification_digest_item`。
2. **新增 `NotificationEmailMapperTest` 与 `MailTemplatesDigestTest`**：
   - 验证 `questionCommentId` 与 `#answer-` 严格不混用；
   - 验证 `MailTemplates.digest` 渲染含 `questionComment=` / `answerComment=` 链接的分组、HTML XSS 转义、特殊 `\r\n` 字符过滤与超长样本截断。

---

## 七、跨服务影响清单与踩坑自检表

| 检查项 | 详细影响说明与自检要求 |
| :--- | :--- |
| **账号注销清理闭环** | ① `t_login_audit` 继续按 `backend/README.md` 口径保留 30 天（用于风控审计取证，不随注销立即删除）；② 私信新列全部挂在 `t_conversation` 与 `t_message` 上，既有的 [MessageCleanupParticipant](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/MessageCleanupParticipant.java) 仍可一键双清，**无需修改注销链路** |
| **账号数据导出闭环** | ① `MessageExportMapper` 必须更新：按导出方过滤己方已单向删除、低于 `cleared_before_id` 水位及 `RECALLED` / `DELETED` 消息的原文；② 登录历史与摘要明细本轮暂不加入 10 分区导出强校验清单，若后续要扩展为第 11 分区，须同步放行 [AccountExportProcessor.EXPECTED_PARTITIONS](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AccountExportProcessor.java#L36-L38) |
| **并发与死锁（私信）** | 所有私信写入口（`send` / `start` / `markRead` / `adminDelete` / **`recall`** / **`deleteForUser`** / **`hideConversation`**）必须 100% 遵循 **`先 selectByIdForUpdate(conversationId) → 再 selectByIdForUpdate(messageId)`** 锁序，并复用 `TransactionTemplate` 把 `userService` 远程调用留在事务之外 |
| **全局屏蔽（Block）** | 撤回、单向删除、隐藏会话**均不得**因双方存在拉黑记录而报错拦截（允许受害者整理/清除或撤回历史消息）；同时确保 `hideConversation` 恢复可见后，`send/start` 依然优先被双向拉黑守卫拦截 |
| **实体与架构门禁** | 本设计严格避免无谓新建 `@TableName` 实体，如实施过程中拆出独立实体（如私信隐藏状态表），必须补齐对应 `*Converter` 类，确保 `ArchitectureGateTest.everyEntityHasConverter` 通过 |
| **Gateway / CORS / Sentinel** | `notification`（`/api/messages/**`, `/api/conversations/**`）与 `identity`（`/api/account/**`）已在现有路由与白名单前缀覆盖内，CORS 已含 `DELETE`/`POST`/`GET`；需补充 `GatewayCorsDedupeAndPathMatrixTest` 验证 `/api/messages/42/recall`、`/api/account/login-history` 路由命中正确 |
| **线上真实 MySQL 校验** | `V44`、`V45` 除在 H2 `MODE=MySQL` 下运行单元测试外，**上线前必须在真实 MySQL 8.0+ 实例验证** Flyway 迁移顺序（接在 `V43` 后）、`UNION ALL` 会话列表排序计划与 `idx_user_result_created_id` 索引生效情况 |

---

## 八、分阶段实施路线与验收测试清单

### 8.1 建议开发迭代顺序

| 阶段 | 任务主题 | 涉及模块 / 核心产物 | 核心完成标准（DoD） |
| :---: | :--- | :--- | :--- |
| **Phase 1**<br>（低风险收尾） | **摘要问答评论跳转 ID 全链路收口 + 测试补全** | `common-api` (`DigestMailGroupDto`, `InternalDigestMailTriggerRequest`)、`notification-service` (`NotificationEmailMapper`, `DigestMailListener`, `NotificationDigestItemResponse`, `NotificationDigestConverter`)、`mail-service` (`DigestMailGroup`, `EmailNotificationServiceImpl`, `MailTemplates`) | ① `MailTemplates.digest` 支持每组直达链接含 `?questionComment=` / `?answerComment=#answer-`；② 站内摘要快照下发权威 `targetPath`；③ `NotificationDigestSqlTest`（H2 SQL）、`NotificationEmailMapperTest`、`MailTemplatesDigestTest` 全绿 |
| **Phase 2**<br>（独立高价值安全能力） | **用户登录历史自主查询** | `content-service` (`V45__login_audit_user_query_index.sql`)、`identity-service` (`AccountLoginHistoryController`, `AccountLoginHistoryService`, `AccountLoginHistoryServiceImpl`, `LoginAuditConverter`, `LoginHistoryItem`, `LoginAuditRecorder` 时钟统一)、`gateway` (路由矩阵测试) | ① `GET /api/account/login-history` 支持 `page`/`pageSize`/`result`/`days`；② `WHERE user_id = currentUserId` 强制隔离；③ `IpMask` 严格脱敏、`@Transactional(readOnly = true)` 走读池；④ 新增 Controller 鉴权/脱敏测试与 H2 SQL 索引/排序测试 |
| **Phase 3**<br>（并发与多端状态密集） | **用户端私信撤回、单向删除与隐藏会话** | `content-service` (`V44__user_message_recall_delete_hide.sql`)、`notification-service` (`MessageController`, `ConversationController`, `MessageServiceImpl`, `ConversationMapper`, `MessageMapper`, `MessageConverter`, `MessageView`, `ConversationItem`, `MessageStreamListener`, `DirectMessageRecalledEvent`, `MessageExportMapper`) | ① `recall`（120s 时间窗、未读减 1、SSE `message_recalled` 多实例推送）；② `deleteForUser`（单向标记不伤对方与取证、末条局部预览覆写）；③ `hideConversation`（隐藏+可选清屏水位+新消息自动浮出）；④ `MessageExportMapper` 隔离导出原文；⑤ 并发锁序测试、时间边界测试、H2 真实 SQL 过滤测试、SSE 帧测试全绿 |

### 8.2 验收测试用例清单（最低要求）

1. **私信撤回（`MessageController` + `MessageServiceImpl`）**：
   - 发送者在时间窗内（如 `119s`）撤回未读消息：`status=RECALLED`，`content=""`，接收方 `is_read` 置 1 且 `b_unread` / `a_unread` 原子减 1，共用预览更新并向双方推送 `message_recalled` SSE 帧；
   - 发送者在超时后（如 `121s`）撤回 → `409/20005`；
   - 接收方尝试撤回对方发来的消息 → `403/10004`；非参与者调用 → `404/20004`；已被管理员 `DELETED` 的消息撤回 → `409/20005`；
   - 撤回后接收方尝试 `reportRef` 举报 → `404/20004`，但撤回前已创建的举报工单管理员 `adminRef` 仍可查证。
2. **私信单向删除与隐藏会话（H2 SQL + Service 并发）**：
   - A 单向删除最新消息：A 列表看到回退后的上一条局部预览（全部删光展示空预览），B 列表仍保留该条消息与原预览且未读不变；A 单向删本人未读消息时己方未读同步减 1；
   - A 隐藏并清屏会话（`clearHistory=true`）：A 列表看不见该会话且未读清零；B 发新消息到来后，A 列表自动浮出且仅返回新消息（老消息不可见），B 全程无感知；
   - `MessageExportMapper` 对撤回/管理员删消息返回脱敏空串，且不导出己方单向删及清屏水位以下消息。
3. **用户登录历史自主查询（Controller + SQL + 安全测试）**：
   - 返回记录严格限于 `userId == currentUserId`，`user_id IS NULL`（撞库限流/不存在账号）和他人 `user_id`（即便 `account_masked` 前缀相同）绝不出现；
   - 响应只含 `ipMasked`（IPv4 末段打星、IPv6 前四组、`unknown -> null`），绝不含 `clientIp` 明文；非法 `result`（如 `HACK`）或 `days > 30` 返回 `400/10001`；
   - 无显式写语句，读路径在 `stellar-read-pool`（只读 `Hikari`）可执行。
4. **摘要问答评论跳转与邮件渲染（H2 SQL + Mail 测试）**：
   - H2 `MODE=MySQL` 下实跑 `NotificationDigestMapper.aggregateGroups`，验证 `ANSWER_COMMENT` / `COMMENT_QUESTION` / `VOTE_ANSWER_COMMENT` / `MENTION(QUESTION_COMMENT)` 的 `answer_comment_id` 与 `question_comment_id` 完整落库、映射为 `targetPath` 并透传进摘要邮件文本与 HTML；
   - `.\mvnw.cmd -B -o verify` 全模块全绿通过。
