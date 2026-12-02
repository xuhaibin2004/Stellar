# New Stellar（繁星阁）「平台治理、运营闭环与公告推送扩展」实现现状核查与开发指导文档

> **核查对象**：`backend_audit_report.md` 五.2 节（平台治理、运营与风控缺失）第 4 项及用户指定任务  
> **「角色/状态/徽章/积分运营 API：用户升迁版主/管理员、DISABLED 禁用管理、徽章 CRUD、管理员人工调分目前仅能手工执行 SQL 或种子脚本；缺用户登录审计日志 `t_login_audit` 查询接口（写后即盲）；缺审计日志导出与按目标/时间区间过滤；缺批量审核/批量处置/同目标关联举报自动收敛；缺公告定时发布、已读记录、重要公告强制弹窗推送。」**  
> **核查基准**：基于当前工作区实际源码、Flyway 迁移脚本（`V1`–`V43`、`V45`–`V46`，注：`V44` 号段已跳过）与网关/安全配置静态核查；并于 **2026-11-29** 在 `backend/` 实测执行离线全量校验 `.\mvnw.cmd -B -o verify`，结果 **13 个模块 `BUILD SUCCESS`（1,219 个测试用例如数通过：0 Failures / 0 Errors / 0 Skipped，耗时 `02:40 min`）**。

---

## 一、总体实现结论全景矩阵

对照任务清单的 5 大域（11 个子功能点），当前仓库处于**「仅用户本人登录历史查询与底层状态防御就位，其余后台运营 CRUD、管理端登录审计、治理日志过滤导出、批量审处与自动收敛、公告定时/已读/弹窗推全链空白」**的状态：

| 功能模块 | 归属服务 / 模块 | 当前状态 | 已具备的基础设施 | 尚存核心缺口与阻断点 |
| :--- | :--- | :---: | :--- | :--- |
| **1A. 用户角色升迁 / 降级** | `governance-service`<br>`identity-service`<br>`common-security` | ❌ **未实现** | `t_user.role`（`V1`：`USER / MODERATOR / ADMIN`）；契约常量 `UserRole`；全量令牌吊销 `UserTokenServiceImpl.revokeAllByUserId`（写 `min_iat` + 发 `UserSessionsRevokedEvent`）；`UserSnapshotCache` | 无任何变更 `role` 的管理端点（仍须手动 SQL）；现有 JWT `role` claim 在 30 分钟内有效，角色变更必须强制全量踢下线并驱逐 `UserSnapshotCache`（及 `governance`/`content` 缓存）+ 守卫「至少保留 1 名 `ACTIVE ADMIN`」 |
| **1B. `DISABLED` 禁用与恢复** | `governance-service`<br>`identity-service` | ⚠️ **消费防御完备，写端与筛选空白** | `t_user.status` 含 `DISABLED`、`UserStatus.DISABLED`；登录/发帖/到期解封（`unban` 不误恢复 `DISABLED`、`mute` 拒绝 `DISABLED`、`UserPunishmentExpiryService` 仅扫 `BANNED`/`ACTIVE`）及检索/问答可见性过滤已全链尊重 `DISABLED` | **无 `disable`/`enable` API**；[AdminUserController.list](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminUserController.java#L47-L59) 与 [UserServiceImpl.adminPage](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L485-L488) 未放行 `status=DISABLED` 单独筛选；缺 `DISABLED -> ACTIVE` 与 `BANNED` 的严格互斥恢复守卫 |
| **1C. 徽章 CRUD 与人工颁撤** | `identity-service`<br>（联动 `gateway`） | ❌ **未实现** | `V7` `t_badge`（8 条固定小 ID 种子）+ `t_user_badge`（`uk_user_badge` 幂等）；[BadgeController](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/BadgeController.java) 仅公开读；[BadgeServiceImpl.award](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BadgeServiceImpl.java#L89-L103) + `BadgeAwardedEvent` | `t_badge` 缺 `is_system` / `is_active` / 审计时间戳 / `deleted`；无管理员徽章 CRUD；无管理端手动颁发（`/api/admin/users/{userId}/badges`）与错发撤销；须保护 1–8 号代码内置规则徽章禁止改 `code` 或删除 |
| **1D. 管理员人工调分** | `governance-service`<br>`identity-service`<br>`common-api` | ❌ **未实现** | 实际表名为 `t_user.reputation` + `t_reputation_log`（无 `t_point_log` 表）；`applyReputation` 以 `FOR UPDATE` 严格保证 `SUM(delta) == t_user.reputation` 不变量 | [ReputationAction](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/identity/api/ReputationAction.java) 无人工调分动作；`t_reputation_log` 缺 `operator_id` / `reason`；无管理员加减分接口（含 0 下限截断与公开明细脱敏隐藏操作人） |
| **2. 登录审计 `t_login_audit` 查询** | `identity-service`<br>（联动 `gateway`） | ⚠️ **用户自助已通 / 管理端写后即盲** | `V26` `t_login_audit`、`V38` 清理索引、`V45` 用户查询索引；[AccountLoginHistoryController](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/AccountLoginHistoryController.java) 已开放用户自助查本人历史（`IpMask` 脱敏、`readOnly=true`） | **管理端 / 安全运维端完全空白**：无法按 `userId` / `clientIp` / `accountMasked` / `result` / `reason` / 时间区间排查，**无法查见 `user_id IS NULL` 的撞库与纯 IP 限流攻击样本** |
| **3. 治理审计日志过滤与导出** | `governance-service`<br>`common-api` | ⚠️ **库索引已备 / 接口缺过滤与导出** | `V5` `t_moderation_log` **已建 `idx_target (target_type, target_id)` 与 `idx_created`**；`V34` 已加 `status`/`error` 及 `idx_moderation_log_status_created` | [AdminLogController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminLogController.java) 仅收 `action` 与 `operatorId`，且写死 `status='SUCCESS'`，不支持 `targetType`/`targetId`/`from`/`to`/`status`（如核查 `FAILED`/`UNKNOWN`）过滤，也无 CSV/JSONL 导出；`ReportTargetType` 未覆盖 `BOARD`/`TAG`/`ANNOUNCEMENT` |
| **4. 批量审核 / 批量处置 / 同目标举报收敛** | `governance-service`<br>`content-service`<br>`common-api` | ❌ **未实现** | `ModerationTargetHandler` SPI + `ModerationAuditTemplate`（短事务状态机）；`t_report` 有 `idx_target (target_type, target_id)`；[ReportServiceImpl.resolve](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReportServiceImpl.java#L159-L191) 有条件更新并发闸门 | 审核、处置、举报全为单 ID 接口（且 `ReviewController` 6 处仍漏 `@Valid`）；同一目标的多人 `PENDING` 举报不会自动收敛；跨服务批量容易踩 `3s` Feign 读超时与批内重复收敛误报 `409` 的坑 |
| **5. 公告定时发布 / 已读 / 重要弹窗推送** | `governance-service`<br>`notification-service`<br>`identity-service`<br>`common-api` | ❌ **未实现** | `V6` `t_announcement`（`DRAFT/PUBLISHED/ARCHIVED`，`NORMAL/IMPORTANT`）；`JsonCache`（`ann:published`/`ann:latest`）；`NotificationStreamService` + Redis Pub/Sub SSE 底座 | 无 `SCHEDULED` 状态与定时发布调度/锁；无 `t_announcement_read` 已读确认表（注意绝不能污染共享 `JsonCache`）；无 `pending-popups`；`SsePushSubscriber` 按 `recipientId != null` 硬限制不支持全站 SSE 广播；`SecurityConfig` `/api/announcements/**` `permitAll()` 须防越前截走登录校验 |

### 1.1 当前构建与测试基线（2026-11-29 实测）

执行命令：`Set-Location backend; .\mvnw.cmd -B -o verify`（耗时 `02:40 min`，退出码 `0`）：

| 模块 | 测试数 | Failures / Errors / Skipped | 核心相关测试覆盖现状 |
| :--- | :---: | :---: | :--- |
| `common-core` | 41 | 0 / 0 / 0 | 含 `CorePurityTest`、`SqlLikeSupportTest` |
| `common-api` | 15 | 0 / 0 / 0 | 含 `ApiPurityTest`、`ModerationActionTest`、`NotificationEventTypesTest` |
| `common-web` | 115 | 0 / 0 / 0 | 含 `ReadWriteDataSourceConfigurationTest`、`PageResultsTest`、`OutboxRetentionCleanerTest` |
| `common-security` | 57 | 0 / 0 / 0 | 含 `JwtTokenProviderTest`、`JwtAuthenticationFilterTest` |
| `mail-service` | 69 | 0 / 0 / 0 | 含全局跨服务 **`ArchitectureGateTest`**、账号安全邮件模板测试 |
| `identity-service` | 301 | 0 / 0 / 0 | 含 `AccountSecurityAdminServiceImplTest`、`AccountLoginHistoryControllerTest`、`AccountLoginHistorySqlTest`、`UserServiceImplBanTest`、`UserPunishmentExpiryServiceTest`、`UserServiceImplReputationTest` |
| `content-service` | 273 | 0 / 0 / 0 | 含 `CrossDomainReadOnlyMapperTest`、问答/帖子审核与处置相关测试 |
| `governance-service` | 53 | 0 / 0 / 0 | 含 `AdminLogControllerTest`、`ReportServiceImplTest`、`ModerationServiceImplTest`、`AnnouncementServiceImplCacheTest`、`StatisticsMapperTest` |
| `notification-service` | 162 | 0 / 0 / 0 | 含 `NotificationSseIntegrationTest`、`ResilientSseBroadcastManagerTest`、`NotificationStreamServiceTest` |
| `gateway` | 133 | 0 / 0 / 0 | 含 `GatewayCorsDedupeAndPathMatrixTest`、`GatewaySentinelRuleTest` |
| **合计** | **1,219** | **0 / 0 / 0** | 后续所有迭代完成后必须保持 13 模块全量 `verify` 绿灯（含全部架构与纯洁性门禁） |

---

## 二、现状深度逐项核查（代码证据链）

### 2.1 角色、状态、`DISABLED`、徽章与声望积分运营

1. **用户角色与权限传输链**：
   - 表结构：[V1__init_user.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V1__init_user.sql#L18) 定义 `role VARCHAR(16) NOT NULL DEFAULT 'USER' COMMENT '角色：USER / MODERATOR / ADMIN'`；[V5__init_moderation.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V5__init_moderation.sql#L7) 注明「角色提升由运维用 SQL 手工执行」。
   - 无状态认证语义：[JwtTokenProvider.createAccessToken](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/JwtTokenProvider.java#L58-L72) 将 `role` 写入 JWT Claim；下游服务通过 [JwtAuthenticationFilter](file:///D:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/JwtAuthenticationFilter.java#L52-L54) 直接授予 `ROLE_<role>`，[AdminUserController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminUserController.java#L38) / [AdminLogController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminLogController.java#L30) 等均以 `@PreAuthorize` 校该权限。
   - **推论约束**：若仅 `UPDATE t_user SET role = ...` 而不调用 [UserTokenServiceImpl.revokeAllByUserId](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserTokenServiceImpl.java#L77-L91)，被降级版主在 30 分钟内仍持旧 `MODERATOR` JWT 自由呼通仅校验 Security 上下文的接口；同时 `identity`、`governance`、`content` 共用的 [UserSnapshotCache](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/cache/UserSnapshotCache.java#L47-L51) 也缓存了包含 `role` 的 `UserBrief`（TTL 10 分钟）与 `AuthorSnapshot`（TTL 5 分钟）。
2. **`DISABLED` 账号状态的消费现状 vs 管理空白**：
   - **下游防御已就绪**：[UserServiceImpl.requireLoginAllowed](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L429-L435) 与 `requireActiveUser` 均拦截非 `ACTIVE` 返回 `ACCOUNT_DISABLED(10005)`；`unban`（[第 524 行](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L524-L527)）对 `DISABLED` 保持不动；`mute`（[第 585–589 行](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L585-L589)）拒绝 `DISABLED`；[UserPunishmentExpiryService](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/UserPunishmentExpiryService.java#L70-L85) 只解除 `status='BANNED' AND banned_until IS NOT NULL`；`content` 全站读 SQL（[ContentVisibility.RESTRICTED_AUTHOR_STATUSES](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/ContentVisibility.java#L20)）亦同步屏蔽 `'BANNED','DISABLED'`。
   - **管理缺口**：[AdminUserController.list](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminUserController.java#L55-L57) 白名单仅放行 `ALL / ACTIVE / BANNED`（传入 `DISABLED` 直接抛 `400/10001`）；全仓**零代码**将用户写入 `DISABLED` 或将其重新启用为 `ACTIVE`；[IdentityDataCleanupJob](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/IdentityDataCleanupJob.java) 与 [AccountMailServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/AccountMailServiceImpl.java) 亦无停用通知模板。
3. **徽章定义与人工授予现状**：
   - `V7` 建 `t_badge(id, code, name, description, icon, sort_order)`（无 `is_system` / `is_active` / `created_at` / `updated_at` / `deleted`）与 `t_user_badge(id, user_id, badge_id, awarded_at)`；预置 8 条固定 ID 种子。
   - [BadgeServiceImpl.collectCandidates](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BadgeServiceImpl.java#L105-L129) 与内容模块硬编码依赖 `FIRST_POST`、`FIRST_QUESTION`、`FIRST_ANSWER`、`FIRST_ACCEPTED`、`POSTS_10`、`ANSWERS_10`、`FOLLOWERS_10`、`REPUTATION_500` 共 8 个 `code`。
   - 对外仅暴露 [BadgeController](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/BadgeController.java) `GET /api/badges`；唯一写入入口 [InternalUserController.awardBadge](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/InternalUserController.java#L201-L206) 仅面向内部 Feign，管理后台无权新建/修改/停用/删除徽章，也无法对用户手动发章或撤回误发徽章。
4. **声望 / 积分系统现状**：
   - **命名映射澄清**：本项目无 `t_point_log` 表，积分领域由 `V7` `t_user.reputation` + `t_reputation_log` 承担，对外公开明细接口为 [ReputationController](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/ReputationController.java) `GET /api/users/{id}/reputation`。
   - **核心不变量**：[UserServiceImpl.applyReputation](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L655-L691) 严格维护 `SUM(t_reputation_log.delta) == t_user.reputation`——负向扣减先 `selectReputationForUpdate` 并按 `0` 下限截断，`applied == 0` 时**不插流水行**；正向同步增加且触发 `BadgeEvaluationEvent`（`REPUTATION_500`）与 `UserSnapshotCache.evictAfterCommit`。
   - **管理端缺口**：[ReputationAction](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/identity/api/ReputationAction.java) 只有 15 个互动/内容治理枚举，无管理员手动调分动作；`t_reputation_log` 没有记录运营操作人 `operator_id` 与调分原因 `reason` 的字段，亦无后台人工调分接口。

### 2.2 登录审计 `t_login_audit` 查询端现状

1. **写入与用户自助端（✅ 已落地）**：
   - `V26` 建 `t_login_audit`，`V38` 补 `(created_at, id)` 清理索引，`V45` 补 `idx_user_created_id` / `idx_user_result_created_id`；[LoginAuditRecorder](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/LoginAuditRecorder.java) 已在密码、2FA、OAuth、Refresh 重放全链路 fail-open 记录，`IdentityDataCleanupJob` 每日清理超过 `retentionDays`（默认 30 天）的旧行。
   - [AccountLoginHistoryController](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/AccountLoginHistoryController.java) 与 [AccountLoginHistoryServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountLoginHistoryServiceImpl.java) 已于近期迭代交付 **`GET /api/account/login-history`**，允许登录用户查**本人**（强制 `WHERE user_id = currentUserId`）按 `result` / `days` 筛选的历史记录，严格走 `@Transactional(readOnly = true)` 并以 `IpMask.mask` + `DeviceLabels.of` 脱敏。
2. **后台 / 安全运维查询端（❌ 仍然完全盲区）**：
   - [LoginAuditMapper](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/LoginAuditMapper.java) 除了继承 `BaseMapper` 与 `deleteOlderThan` 外无管理端检索逻辑；
   - 安全管理员目前**无法查询**：① 特定违规用户 / 被盗风险用户的登录轨迹；② 同 `client_ip` 或同 `account_masked` 的集中试错；③ **`user_id IS NULL` 的全部不存在账号探测与 IP 限流拦截流水**（用户自助查询永远看不到 `user_id IS NULL` 记录）。

### 2.3 治理审计日志（`t_moderation_log`）过滤与导出

1. **底层结构其实已具备目标索引**：
   - [V5__init_moderation.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V5__init_moderation.sql#L95-L108) 在创建 `t_moderation_log` 时已自带 `KEY idx_operator_created (operator_id, created_at)`、`KEY idx_created (created_at)`、`KEY idx_target (target_type, target_id)`；[V34__event_outbox.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V34__event_outbox.sql#L44-L48) 已补充 `status`（`PENDING/SUCCESS/FAILED/UNKNOWN`）、`error` 及 `idx_moderation_log_status_created (status, created_at)`。
2. **上层接口严重收窄，且 `targetType` 常量错位陷阱明显**：
   - [AdminLogController.list](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminLogController.java#L39-L54) 仅支持 `action`、`operatorId`、`page`、`pageSize`；[ModerationLogServiceImpl.adminPage](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationLogServiceImpl.java#L94-L105) 强制 `wrapper.eq(ModerationLog::getStatus, "SUCCESS")`——**既无法按 `targetType + targetId` 回溯某个用户/帖子/举报的历史，也无法按 `from ~ to` 时间区间筛选，更看不到对账任务（[ModerationAuditReconciliationJob](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/ModerationAuditReconciliationJob.java)）标出的 `FAILED`/`UNKNOWN` 异常日志**；
   - [AdminLogItem](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/vo/AdminLogItem.java) 未暴露 `status` / `error`；全系统无日志导出接口；
   - **隐藏踩坑点**：[ReportTargetType.ALL](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ReportTargetType.java#L27-L28) 只有 8 类举报目标（`POST / COMMENT / QUESTION / ANSWER / USER / MESSAGE / ANSWER_COMMENT / QUESTION_COMMENT`），但 `t_moderation_log.target_type` 实际已经写入 `"ANNOUNCEMENT"`（`AnnouncementServiceImpl`）、`"BOARD"`、`"TAG"`（`TaxonomyAdminServiceImpl`），未来还将写入 `"BADGE"` 等。校验日志 `targetType` 时绝不可直接调用 `ReportTargetType.isValid(...)`。

### 2.4 批量审核、批量处置与同目标关联举报自动收敛

1. **审核队列与内容处置**：
   - [ReviewController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/ReviewController.java#L83-L141) 只有 6 个单 ID 端点（且 6 个 `@RequestBody` 参数**仍遗漏 `@Valid` 注解**，仅靠 Service 层 `note.trim()` 判长）。[ModerationTargetHandler](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationTargetHandler.java) 与 [InternalModerationTargetController](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/InternalModerationTargetController.java) 也只有单个 `targetId` 接口。
   - [AdminContentController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminContentController.java) & [ModerationServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationServiceImpl.java) 全为单个处置端点，无批量隐藏/删除/锁定/置顶/加精；
   - **重要基础约束（并发锁序与 Feign 超时）**：
     - 内容域通过审查与处置方法已内置严格锁序（`PostServiceImpl` `board -> post`、`QuestionServiceImpl` `board -> question`、`AnswerServiceImpl` `board -> question -> answer`、`MessageServiceImpl` `conversation -> message`）与 `STATUS_PENDING` 单次通过/驳回幂等闸门；
     - `governance-service` [application.yml](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/resources/application.yml#L41-L42) 配置了默认 Feign `read-timeout: 3000ms`——若一次性把 50 个目标通过单次批量 RPC 塞进 `content-service` 大事务执行，极易触发读超时与长事务行锁持有！
2. **举报队列与关联收敛**：
   - [AdminReportController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminReportController.java) 仅有 `POST /api/admin/reports/{id}/resolve` 单条接口；
   - [V28__report_and_notification_dedupe.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V28__report_and_notification_dedupe.sql#L24-L27) 建立的 `uk_pending_report (reporter_id, target_type, target_id, pending_active)` 只约束**同一举报人**，不同用户仍会对同一个违规目标产生几十条并存的 `PENDING` 工单；
   - [ReportServiceImpl.resolve](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReportServiceImpl.java#L171-L188) 仅条件更新单个 `reportId`，**未收敛同目标其它 `PENDING` 工单**；同样 [ModerationServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationServiceImpl.java) 在直接删除/隐藏目标时也未清理关联 `PENDING` 举报。

### 2.5 公告定时发布、已读记录与重要公告强制弹窗推送

1. **公告表与调度现状**：
   - [V6__init_review_announcement_admin.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V6__init_review_announcement_admin.sql#L74-L90) 建表 `t_announcement`，`status` 仅 `DRAFT / PUBLISHED / ARCHIVED`，`level` 仅 `NORMAL / IMPORTANT`。无 `scheduled_publish_at` / `force_popup` / `popup_expires_at`；
   - [GovernanceSchedulingConfig](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/config/GovernanceSchedulingConfig.java) 已开启 `@EnableScheduling`，目前仅运行 Outbox relay 与审计对账，尚无基于 `RedisLeaseLock` 的多实例分布式锁或定时发布作业，也未显式注入 `Asia/Shanghai` `Clock`。
2. **已读记录与缓存隔离现状**：
   - 全库无公告已读表；[AnnouncementServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/AnnouncementServiceImpl.java#L64-L116) 将公开分页结果直接缓存至版本化 `JsonCache`（`ann:published` / `ann:latest`，TTL 5 分钟）。
   - **架构警告**：公开缓存**严禁混入当前登录用户的 `isRead` 状态**，否则不同用户的已读标识会直接通过共享缓存互相串号污染。
3. **重要公告强制弹窗 & SSE 全站广播断层**：
   - **鉴权顺序陷阱**：[governance SecurityConfig](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/config/SecurityConfig.java#L55) 写着 `.requestMatchers(HttpMethod.GET, "/api/announcements", "/api/announcements/**").permitAll()`。若后续新增 `GET /api/announcements/pending-popups` 而不将该路径排在 `/api/announcements/**` 之前并设为 `.authenticated()`，游客访问会绕过登录并在 Controller 内 `currentUser` 判空异常；
   - **SSE 单播局限**：[NotificationStreamService](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationStreamService.java#L167-L204) 仅按单一 `userId` 定向 `dispatch`，且 [SsePushSubscriber.onMessage](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/SsePushSubscriber.java#L25-L33) 硬判断 `if (push.recipientId() != null)` 才投递，**完全不具备向多实例全体在线连接全站广播的协议通道**；
   - **绝对禁忌（禁做写扩散）**：[t_notification](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V3__init_engagement.sql#L87-L104) 是个人维度收件箱，**严禁在发布重要公告时对全站活跃用户执行批量 `INSERT INTO t_notification`**（不仅会随用户规模膨胀导致秒级锁库、Outbox 阻塞和未读铃铛误报，还会错误触发个人偏好与邮件轰炸）。正确模式是「**全站公告主表读扩散 + 用户维度的 `t_announcement_read` 确认水位 + SSE 在线广播唤醒**」。

---

## 三、架构约束与全局硬红线（开发前必读）

本轮新增与修改代码必须全部通过现有仓库 CI 门禁（否则 `.\mvnw.cmd -B -o verify` 失败）：

1. **Flyway 单点迁移（接续 `V47+`）**：
   - `identity`、`governance`、`notification`、`mail` 均关闭 Flyway，所有迁移脚本**仅允许新增在 `backend/services/content-service/src/main/resources/db/migration/`**；
   - 当前最新版本号已达 **`V46`**（`V45__login_audit_user_query_index.sql`、`V46__user_message_recall_delete_hide.sql`，`V44` 已永久跳过切勿补插）。本轮脚本按四阶段实施顺序规划为 **`V47__...`、`V48__...`、`V49__...`、`V50__...`** 顺序编号；同表多个 `ADD/DROP/MODIFY` 分句拆清，保证 **MySQL 8.0+ 与 H2 `MODE=MySQL` 双兼容**。
2. **网关路由优先级红线（[gateway/application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L71-L114)）**：
   - `stellar-identity-route`（`order: 3`）当前拦截 `/api/admin/users/*/security/**`，而 `stellar-governance-route`（`order: 4`）兜底 `/api/admin/users/**`、`/api/admin/logs/**`、`/api/admin/announcements/**` 等。
   - **新增直落 `identity-service` 的后台路径**（如 `/api/admin/badges/**`、`/api/admin/login-audits/**`、`/api/admin/users/*/badges`、`/api/admin/users/*/badges/**`）**必须明确加入 `stellar-identity-route`（`order: 3`）并在 `GatewayCorsDedupeAndPathMatrixTest` 锁定用例**，防止落入 `order: 4` 误路由至 `governance-service` 返回 404！
3. **`common-api` 与服务分层门禁（[ApiPurityTest](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/test/java/com/stellarloft/common/architecture/ApiPurityTest.java) / [ArchitectureGateTest](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/test/java/com/stellarloft/mail/architecture/ArchitectureGateTest.java)）**：
   - `common-api` 零 Spring / MyBatis / Jackson / Lombok / Jakarta 依赖；跨服务仅引 `.api.*` 与 `.event.*`；
   - 本服务 `*Controller` 必须在 `.controller`，`*ServiceImpl` 必须在 `.service.impl`，`*Mapper` 必须在 `.map`，且 Controller 禁止直引本服务 `.map.*`；
   - **每个新增 `@TableName` 实体（如 `AnnouncementRead`）必须在 `.converter` 包有同名 `<EntityName>Converter` 类**（如 `AnnouncementReadConverter`），否则 `ArchitectureGateTest.everyEntityHasConverter` 直接拦截！
4. **读写分离路由红线（[ReadWriteDataSourceConfiguration](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/ReadWriteDataSourceConfiguration.java)）**：
   - 无显式 `@Transactional` 的 `GET / HEAD` 请求强制走 `stellar-read-pool`（只读连接），**禁止在 `GET` 读链路直接 `INSERT`/`UPDATE`**；
   - 纯查询方法统一标注 `@Transactional(readOnly = true)`；若 `GET` 端点确实需要记录导出或取证审计（如 `GET /api/admin/logs/export` 写审计日志），要么改用 `POST` 触发/流式导出，要么审计写入方法必须独立标注 `@Transactional(propagation = Propagation.REQUIRES_NEW)` 切回 `WRITE` 池执行！
5. **契约序列化、日志隐私与时区统一**：
   - `Long` ID 由全局 Jackson 自动转为 JSON 字符串，分页元数据（`total / page / pageSize`）用 `int` 复用 [PageResult](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/common/api/PageResult.java)；时间按 `Asia/Shanghai` ISO-8601 格式序列化，服务内定时调度与时间边界统一注入 `Clock.system(ZoneId.of("Asia/Shanghai"))`；
   - 严禁在应用日志中输出用户明文账号、邮箱、手机号、`clientIp`、Token、密码。
6. **远端 RPC 与 DB 事务分离 & Outbox 状态机**：
   - `governance-service` 跨越调 `identity-service` / `content-service` 时**绝不在 `@Transactional` 内等待 Feign**；遵循 [ModerationAuditTemplate](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/ModerationAuditTemplate.java) 的「`PENDING`（短事务）→ 远端动作（无锁）→ `SUCCESS/FAILED`（短事务）」，异步事件通过 `t_event_outbox` + `InboxGuard` 投递。

---

## 四、模块一开发指导：角色 / 状态 / 徽章 / 声望运营 API

### 4.1 跨服务归属规划（契合现有职责切分）

| 能力 | 推荐对外入口与归属 | 内部交互方式 | 审计通路 | 权限闸门 |
| :--- | :--- | :--- | :--- | :--- |
| **用户角色升迁/降级** | `PUT /api/admin/users/{id}/role`<br>(`governance` `AdminUserController`) | Feign `UserFeignApi` → `identity` `InternalUserController` | `ModerationAuditTemplate`（同步写 `t_moderation_log`） | `@PreAuthorize("hasRole('ADMIN')")` |
| **`DISABLED` 启用 / 停用 & 列表筛选** | `POST /api/admin/users/{id}/disable`<br>`POST /api/admin/users/{id}/enable`<br>`GET /api/admin/users?status=DISABLED`<br>(`governance` `AdminUserController`) | Feign `UserFeignApi` → `identity` `InternalUserController` | `ModerationAuditTemplate`（`USER_DISABLE` / `USER_ENABLE`） | 启/停：`ADMIN`<br>列表：`MODERATOR/ADMIN` |
| **管理员人工调分（声望）** | `POST /api/admin/users/{id}/reputation`<br>(`governance` `AdminUserController`) | Feign `UserFeignApi` → `identity` `InternalUserController` | `ModerationAuditTemplate`（`USER_REPUTATION_ADJUST`）+ 本地 `t_reputation_log` | `@PreAuthorize("hasRole('ADMIN')")` |
| **徽章 CRUD & 手动颁撤** | `/api/admin/badges/**`<br>`/api/admin/users/{userId}/badges/**`<br>(`identity` 新增 `AdminBadgeController`) | `identity` 本地 `BadgeServiceImpl`（与 `AdminTagController`、`AccountSecurityAdminController` 同模式） | [FeignAuditRecorder](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/client/FeignAuditRecorder.java)（`MODERATION_AUDIT` Outbox） | `@PreAuthorize("hasRole('ADMIN')")` + 网关 `order: 3` 路由 |

> [!TIP]
> **为什么把用户角色/停用/调分放在 `governance.AdminUserController`，而把徽章 CRUD 放在 `identity.AdminBadgeController`？**  
> 因为 `/api/admin/users/**` 下的列表、`ban`、`unban`、`mute`、`unmute` 已经全部由 `governance` `AdminUserController` 统一承载并与 `ModerationAuditTemplate` / `AdminUserItem` 对齐；而徽章表结构及防环依赖（[BadgeServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BadgeServiceImpl.java#L37-L39)）完全内聚在 `identity`，参照 `content` [AdminTagController](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/AdminTagController.java) + `AuditRecorder` 模式原地暴露 CRUD，只需将路径登记到 `stellar-identity-route`（`order: 3`），可避免编写大量纯透传的跨服 Feign 胶水代码。

### 4.2 数据库迁移设计（Phase 2：`V48__admin_badge_and_reputation_ops.sql`）

```sql
-- =============================================================
-- V48：徽章管理增强 & 声望账本人工调整可追溯字段
-- =============================================================

-- 1) t_badge：补充系统内置保护位、启用开关、创建时间、更新时间、逻辑删除
ALTER TABLE t_badge
    ADD COLUMN is_system TINYINT NOT NULL DEFAULT 0 COMMENT '系统内置规则徽章（不可删/不可改 code）：1 是 / 0 否' AFTER sort_order;

ALTER TABLE t_badge
    ADD COLUMN is_active TINYINT NOT NULL DEFAULT 1 COMMENT '是否启用：1 启用 / 0 停用（停用后不可新授予）' AFTER is_system;

ALTER TABLE t_badge
    ADD COLUMN created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间' AFTER is_active;

ALTER TABLE t_badge
    ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间' AFTER created_at;

ALTER TABLE t_badge
    ADD COLUMN deleted TINYINT NOT NULL DEFAULT 0 COMMENT '逻辑删除：0 否 / 1 是' AFTER updated_at;

-- 把 V7 预置的 8 枚系统自动规则徽章标为系统内置
UPDATE t_badge
SET is_system = 1
WHERE id IN (1, 2, 3, 4, 5, 6, 7, 8)
   OR code IN ('FIRST_POST', 'FIRST_QUESTION', 'FIRST_ANSWER', 'FIRST_ACCEPTED',
               'POSTS_10', 'ANSWERS_10', 'FOLLOWERS_10', 'REPUTATION_500');

ALTER TABLE t_badge
    ADD KEY idx_badge_active_sort (deleted, is_active, sort_order, id);

-- 2) t_reputation_log：为管理员人工调分补充操作人与调分原因（仅后台审计与 ADMIN_ADJUST 写入）
ALTER TABLE t_reputation_log
    ADD COLUMN operator_id BIGINT NULL COMMENT '操作人用户 ID；自动声望事件为 NULL，仅 ADMIN_ADJUST 写入' AFTER target_id;

ALTER TABLE t_reputation_log
    ADD COLUMN reason VARCHAR(255) NULL COMMENT '管理员人工调分原因；自动声望事件为 NULL' AFTER operator_id;

ALTER TABLE t_reputation_log
    MODIFY COLUMN action VARCHAR(32) NOT NULL COMMENT '见 ReputationAction 枚举（含 ADMIN_ADJUST）';
```

### 4.3 详细设计与硬不变量约束

#### 1. 用户角色升迁 / 降级（`PUT /api/admin/users/{id}/role`）
- **请求 DTO**：`AdminRoleUpdateRequest(@NotBlank String role, @Size(max = 255) String reason)`（建议要求 `reason` 必填 1–255 字符或在审计中记录 `"oldRole -> newRole: reason"`）。
- **核心校验链（`identity` `UserServiceImpl.updateRole(operatorId, targetId, role, reason)`，`@Transactional`）**：
  1. **操作者核查（Service 第二道防线）**：`requireUser(operatorId)` 必须 `ACTIVE` 且 `User.ROLE_ADMIN.equals(operator.getRole())`（否则 `403/10004`）；
  2. **合法性与自操作拦截**：`role` 仅允许 `USER / MODERATOR / ADMIN`（否则 `400/10001`）；`operatorId.equals(targetId)` → `400/10001`（「不能修改自己的角色」）；
  3. **行锁读取与状态守卫**：`User target = userMapper.selectByIdForUpdate(targetId)`（不存在 → `404/20004`）；若 `!User.STATUS_ACTIVE.equals(target.getStatus())` → 抛 `409/20005`（「非正常状态账号不可调整角色」）；
  4. **幂等与最后一名活跃 `ADMIN` 防死锁守卫**：若 `newRole.equals(target.getRole())` 直接幂等返回 `UserConverter.toAdminItem(target)`；若 `User.ROLE_ADMIN.equals(target.getRole()) && !User.ROLE_ADMIN.equals(newRole)`，加锁统计 `userMapper.countActiveAdminsForUpdate()`，若 `<= 1` 抛 `409/20005`（「系统至少需保留一名正常状态管理员」）；
  5. **落库 + 令牌吊销 + 缓存全清**：
     - 更新 `t_user.role = newRole`；
     - **关键安全动作**：调用 `userTokenService.revokeAllByUserId(targetId)`，强制吊销所有刷新令牌、写入用户级 `min_iat` 令该用户持有的旧 JWT（内嵌旧 `role` claim）**立即失效**、关闭现有 SSE，迫使其重新登录签发带新角色的令牌；
     - 调用 `userSnapshotCache.evictAfterCommit(targetId)` 与 `userSnapshotCache.evictUsernameIndexAfterCommit()`；同时 `governance` `CachingUserFacade.updateRole` 成功后调用 `cache.evict(targetId)`。
  6. **账密与系统通知**：写 `ModerationAction.USER_ROLE_CHANGE`（`detail = oldRole + " -> " + newRole + "：" + reason`）；可选按账号安全邮件或 `SYSTEM` 通知提醒用户权限已变更。

#### 2. `DISABLED` 禁用管理与列表筛选修复
- **`AdminUserController.list` 与 `UserServiceImpl.adminPage` 同步修复**：
  - 将白名单校验扩展为 `ALL / ACTIVE / BANNED / DISABLED`；`UserServiceImpl.adminPage`（[第 485 行](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L485-L488)）同步支持 `User.STATUS_DISABLED.equals(status)` 过滤；
  - 评估在 `StatisticsMapper.accountStats()`（`AccountStatsResponse`）中将原有的「用户双态」升级为统计 `activeUsers` / `bannedUsers` / `disabledUsers`（向后兼容新增只读字段），避免停用账号人数对运营看板黑盒不可见。
- **停用 `POST /api/admin/users/{id}/disable`（`@PreAuthorize("hasRole('ADMIN')")`）**：
  - 入参 `AdminUserDisableRequest(@NotBlank @Size(max = 255) String reason)`；
  - 守卫：操作者必须 `ACTIVE` 且为 `ADMIN`；禁止停用自己（`400/10001`）；若目标当前是 `ADMIN`，校验不能是最后 1 名活跃 `ADMIN`（或禁止停用其他管理员，按团队治理策略二选一并在 Javadoc 锁定——推荐：**允许停用其他普通/版主用户；对另一个 `ADMIN` 需禁止停用，若要停用须先经角色降级且保留至少 1 名活跃管理员**，与 `requirePunishable` 一致最安全！）；
  - 状态写入：`target` 已是 `DISABLED` 时可更新理由或幂等返回；由 `ACTIVE` / `BANNED` 转为 `DISABLED` 时，**强制同时将 `banned_until = NULL, muted_until = NULL`**（死守「`DISABLED` 不带任何封禁/禁言到期时间」不变量），写 `punish_reason = reason`；
  - **即时踢下线 & 缓存清理**：调用 `userTokenService.revokeAllByUserId(targetId)`（含 `min_iat` 与 SSE disconnect）、`userSnapshotCache.evictAfterCommit(targetId)`、`userSnapshotCache.evictUsernameIndexAfterCommit()`，`governance` `CachingUserFacade` 侧同步 `cache.evict(targetId)`；写 `ModerationAction.USER_DISABLE` 审计；可选经 `AccountNoticeOutbox` 发 `ACCOUNT_DISABLED` 安全邮件（并在 `IdentityOutboxHandler.ACCOUNT_NOTICE_TYPES`、`AccountMailServiceImpl`、`MailTemplates` 登记模板）。
- **重新启用 `POST /api/admin/users/{id}/enable`（`@PreAuthorize("hasRole('ADMIN')")`）**：
  - `target = selectByIdForUpdate(targetId)`：
    - 若 `User.STATUS_DISABLED.equals(target.getStatus())`：将 `status = ACTIVE`, `banned_until = NULL`, `muted_until = NULL`, `punish_reason = NULL`，驱逐缓存，写 `USER_ENABLE` 审计；可选发 `ACCOUNT_ENABLED` 邮件；
    - 若 `User.STATUS_ACTIVE.equals(target.getStatus())`：**幂等返回**；
    - 若 `User.STATUS_BANNED.equals(target.getStatus())`：**严禁放行！直接抛 `409 / STATE_NOT_ALLOWED`（「封禁账号请使用解封接口，不可直接启用」）**，彻底堵住通过 `enable` 旁路绕过封禁/审计的风险！

#### 3. 徽章 CRUD 与人工授予 / 回收（`identity` `AdminBadgeController`）
- **端点清单（全部 `@PreAuthorize("hasRole('ADMIN')")`）**：
  - `GET /api/admin/badges`：分页或全量列表（含 `id`、`code`、`name`、`description`、`icon`、`sortOrder`、`isSystem`、`isActive`、`holderCount`（一次 `GROUP BY badge_id COUNT(*)` 组装，**禁止 N+1**）、`createdAt`、`updatedAt`）。
  - `POST /api/admin/badges`：校验 `code` 匹配 `^[A-Z][A-Z0-9_]{1,31}$`、`name`（1–32）、`description`（1–200）、`icon`（1–16）、`sortOrder`（>=0）、`isActive`（默认 `true`）；`is_system` 恒 `0`；捕获 `uk_code` 冲突转 `409 / DUPLICATE_RESOURCE(20007)`（注：**历史软删除占用 `code` 问题**——若要求已删徽章可复用编码或避免冲突，建议新建冲突统一报错或把 `uk_code` 改为 `code` 永不复用并在错误文案明示；因为 MyBatis-Plus `@TableLogic deleted` 下 `uk_code(code)` 仍全局唯一，**若允许重建，可改 `t_badge` 走停用 `is_active=0` 替代删除，或删除仅允许从未授予过的自定义徽章物理删**！这是一个极重要的 MySQL `@TableLogic` 与 `UNIQUE KEY` 冲突踩坑点：**推荐对已被授予过的自定义徽章只允许停用 `isActive=false`，未授予过的允许物理删或逻辑删；若保留逻辑删，必须在说明文档标明 `code` 一旦创建全局占坑**）。
  - `PUT /api/admin/badges/{id}`：仅修改 `name`、`description`、`icon`、`sortOrder`、`isActive`（**锁定 `code` 只读不可改**；若 `isSystem == 1` 且企图将 `isActive` 置为 `false`，直接抛 `409/20005` 防止代码自动发奖规则失效）。
  - `DELETE /api/admin/badges/{id}`：若 `isSystem == 1` → `409/20005`（「系统内置徽章禁止删除」）；若 `t_user_badge` 已有持有用户（`COUNT > 0`）→ `409/20005`（「已有用户获得该徽章，请改为停用」）；无人持有才执行删除并记 `BADGE_DELETE` 审计。
  - `POST /api/admin/users/{userId}/badges`（入参 `AdminBadgeGrantRequest(@NotBlank String badgeCode, @Size(max = 255) String reason)`）：校验目标用户存在且未删、目标徽章存在且 `deleted=0 AND is_active=1`（停用徽章禁止新颁，`409/20005`），委托 `badgeService.grantManual(operatorId, userId, badgeCode, reason)`（复用既有 `grantInTransaction` 唯一键防重与 `BadgeAwardedEvent`！幂等重复授予可返 `granted=false` 且写 `BADGE_GRANT` 或仅新增时发事件）；
  - `DELETE /api/admin/users/{userId}/badges/{badgeCode}`（入参可选 `reason`）：仅允许管理员对误颁/作弊撤销 `t_user_badge` 行，并写入 `ModerationAction.BADGE_REVOKE` 到 Outbox 审计。
- **公开接口微调（[BadgeServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BadgeServiceImpl.java#L172-L194)）**：
  - `listDefinitions()`（游客图鉴）：只查 `isActive == 1`（`@TableLogic` 自动过滤 `deleted = 0`）；
  - `listWithOwnership(userId, viewerId)`：仅展示「`isActive == 1` 的全部启⽤定义」∪「该用户已经获得（`owned`）的历史徽章」（即停用的旧活动徽章，已持有者个人徽章墙仍可纪念展示，未获得者不再看到灰色占位）。

#### 4. 管理员人工调分（`POST /api/admin/users/{id}/reputation`）
- **Contract 扩展**：[ReputationAction](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/identity/api/ReputationAction.java) 新增：
  ```java
  ADMIN_ADJUST(0, "管理员调整声望", "USER")
  ```
- **请求 / 响应契约**：
  - 请求 `AdminReputationAdjustRequest(@NotNull @Min(-10000) @Max(10000) Integer delta, @NotBlank @Size(max = 255) String reason)`（`delta == 0` 在 Service 抛 `400/10001`）；
  - 响应 `AdminReputationAdjustResponse(Long userId, int previousReputation, int nominalDelta, int appliedDelta, int currentReputation, ReputationLevel currentLevel)`。
- **写路径规则（[UserServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L655-L691)）**：
  1. 校操作者 `ACTIVE ADMIN`，目标用户存在且未注销（不存在 → `404/20004`，**人工调分不同于孤儿清理，目标不存在必须显式报错**；允许对任意合法活跃/受罚用户调分或按需限制，至少禁止对自己调分防止刷分 `400/10001`）；
  2. `@Transactional` 内对 `userMapper.selectReputationForUpdate(userId)` 加行锁，计算 `applied = Math.max(old + nominalDelta, 0) - old`；
  3. 仅当 `applied != 0` 时，执行 `userMapper.adjustReputation(userId, applied)` 并向 `t_reputation_log` 插入 `action = ADMIN_ADJUST`、`delta = applied`、`targetType = "USER"`、`targetId = userId`、`operatorId = operatorId`、`reason = trimmedReason`（**若原本为 `0` 且继续扣分致 `applied == 0`，死守「`applied == 0` 不插入 `t_reputation_log` 行」与 `SUM(delta) == t_user.reputation` 不变量，响应返 `appliedDelta=0`，并在治理日志中写明 `applied=0`**）；
  4. `applied != 0` 时调用 `userSnapshotCache.evictAfterCommit(userId)`；`applied > 0` 时同步发布 `BadgeEvaluationEvent(userId)` 触发 `REPUTATION_500` 判定；`governance` 侧以 `ModerationAuditTemplate` 记录 `USER_REPUTATION_ADJUST`；
  5. **隐私纪律**：公开端点 [ReputationController](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/ReputationController.java) 的 [ReputationLogItem](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/identity/api/ReputationLogItem.java) 字段保持不变，**严禁向普通用户/游客暴露 `operatorId`**；只展示 `ReputationAction.ADMIN_ADJUST.label()`（「管理员调整声望」）。

---

## 五、模块二开发指导：`t_login_audit` 后台安全检索接口

### 5.1 功能定位与权责边界
既然用户本人端 `GET /api/account/login-history` 已由 [AccountLoginHistoryController](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/AccountLoginHistoryController.java) 完成，本模块补齐的是**仅限 `ADMIN` 的全站登录审计检索能力**（用于排查账号被盗、撞库来源、IP 限流事件以及 `user_id IS NULL` 的无效账号探测流水）。

### 5.2 数据库索引迁移（Phase 1：`V47__login_audit_and_moderation_log_indexes.sql`）
```sql
-- 覆盖管理端按「结果 + 时间范围」与全局倒序分页：
ALTER TABLE t_login_audit
    ADD INDEX idx_login_audit_result_created_id (result, created_at, id);
```
> 注：`V26` 已存在 `idx_ip_time (client_ip, created_at)` 与 `idx_account_time (account_masked, created_at)`，`V38` 已存在 `idx_login_audit_created_id (created_at, id)`，`V45` 已存在 `idx_user_created_id` / `idx_user_result_created_id`。因此全部主流管理过滤组合均可直接命中索引，无需回填历史行。

### 5.3 接口契约与工程细节（`identity-service`）
1. **Controller：`AdminLoginAuditController`（`/api/admin/login-audits`，`@PreAuthorize("hasRole('ADMIN')")`）**：
   - `GET /api/admin/login-audits`（入参校验 `@Validated`）：
     - `userId`（可选 `@Positive`）：筛选指定命中用户；
     - `unmatchedOnly`（可选 `Boolean`，默认 `false`）：为 `true` 时筛选 `user_id IS NULL`（撞库探测 / 未知账号，与传 `userId` 互斥，同时传返 `400/10001`）；
     - `result`（可选）：校验白名单 `SUCCESS / FAILED / BLOCKED / CHALLENGE / RATE_LIMITED`；
     - `reason`（可选 `@Size(max = 32)`）：精确匹配细分原因（如 `REFRESH_TOKEN_REUSE`、`BAD_CREDENTIALS`、`TWO_FACTOR_INVALID`）；
     - `clientIp`（可选 `@Size(max = 45)`）：**仅精确匹配 `t_login_audit.client_ip = #{clientIp}`**（命中 `idx_ip_time`，严禁 `LIKE '%...%'` 全表扫；对输入先 `trim()` 并用简单格式或 `InetAddress`/正则做基本校验）；
     - `accountMasked`（可选 `@Size(max = 64)`）：**仅右前缀或精确匹配**（命中 `idx_account_time`，禁止前导 `%` 通配符）；
     - `from` / `to`（可选 ISO-8601 `LocalDateTime`）：`from > to` 抛 `400/10001`；未传时默认 `to = now(Asia/Shanghai)`、`from = to.minusDays(7)`；强制约束区间跨度不得超过配置保留期 `stellar.audit.login-retention-days`（默认 `30` 天，超出抛 `400/10001`）；
     - `page`（`>=1`）、`pageSize`（`1..50`）。
2. **脱敏与取证平衡**：
   - 响应 `AdminLoginAuditItem` 包含：`id`、`userId`（可空）、`accountMasked`、`result`、`resultLabel`、`reason`、`reasonLabel`、`ipMasked`、`deviceLabel`、`userAgent`（截断 120 字符）、`createdAt`；
   - **关于完整 `clientIp`**：默认分页列表**仍遵守 `V26` 红线不回传明文 `clientIp`**（只返回 `ipMasked`，同时支持用已知攻击 IP 精确传参 `clientIp` 反查过滤）。如安全团队确需查看原始 IP 取证，建议单独设立 `POST /api/admin/login-audits/{id}/reveal-ip`（仅 `ADMIN`，校验理由必填、强制写 `t_moderation_log` 审计 `LOGIN_AUDIT_IP_REVEAL`，且**不在应用 log 文件打印 IP**）——使用 `POST` 也能天然绕开 `GET` 只读库限制顺利写审计！
3. **读写分离与时钟**：
   - `AdminLoginAuditServiceImpl.page` 必须标记 `@Transactional(readOnly = true)`（走 `stellar-read-pool`），注入 `Clock.system(ZoneId.of("Asia/Shanghai"))` 计算时间窗口，结果包装为 `PageResult<AdminLoginAuditItem>`；
   - Gateway 在 `stellar-identity-route`（`order: 3`）追加 `/api/admin/login-audits,/api/admin/login-audits/**`。

---

## 六、模块三开发指导：治理审计日志按目标 / 时间过滤与导出

### 6.1 目标类型统一与数据库索引补强

1. **解决 `ReportTargetType` 与日志目标不对齐的坑**：
   - 保持 [ReportTargetType](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ReportTargetType.java)（仅 8 类可举报目标）语义纯洁不变；
   - 在 `common-api` `com.stellarloft.moderation.api` 中提取或扩充常量判断（或在 `ModerationAction` 增加 `ALL_TARGET_TYPES` / 新增 `ModerationTargetType` 常量类，受 `ApiPurityTest` 约束零框架依赖），覆盖全部 12 类：
     `POST`、`COMMENT`、`QUESTION`、`ANSWER`、`USER`、`MESSAGE`、`ANSWER_COMMENT`、`QUESTION_COMMENT`、`REPORT`、`ANNOUNCEMENT`、`BOARD`、`TAG`、`BADGE`（含本轮新增目标）。
2. **补充复合索引（同 Phase 1 `V47__login_audit_and_moderation_log_indexes.sql`）**：
   - `V5` 已有 `idx_target (target_type, target_id)`，`V34` 已有 `idx_moderation_log_status_created (status, created_at)`。补充：
     ```sql
     ALTER TABLE t_moderation_log
         ADD INDEX idx_mod_log_target_created_id (target_type, target_id, created_at, id),
         ADD INDEX idx_mod_log_created_id (created_at, id);
     ```
     支持按目标追溯、全域时间区间翻页及游标导出严格按 `(created_at DESC, id DESC)` / `id < lastId` 稳定走索引。

### 6.2 `GET /api/admin/logs` 筛选增强与 [AdminLogItem](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/vo/AdminLogItem.java) 扩展

1. **新增筛选参数**（保持既有 `action`、`operatorId`、`page`、`pageSize` 完全向后兼容）：
   - `targetType`（可选）：传 `ALL` 或空表示不限；否则校验属于 `ModerationTargetType` 白名单（否则 `400/10001`）；
   - `targetId`（可选 `@Positive`）：若单独传 `targetId` 而未传 `targetType`，拒绝返回 `400/10001`（「按目标 ID 筛选须同时指定 targetType」），强制命中 `idx_mod_log_target_created_id`；
   - `status`（可选，默认 `"SUCCESS"` 保持既有视图语义不变）：允许 `"ALL" / "PENDING" / "SUCCESS" / "FAILED" / "UNKNOWN"`（非法值 `400/10001`），使管理员能够排查对账失败记录；
   - `from` / `to`（可选 ISO-8601 `LocalDateTime`）：`from != null && to != null && from.isAfter(to)` 抛 `400/10001`；查询条件为 `created_at >= from`、`created_at <= to`。
2. **`AdminLogItem` 字段扩充**（JSON 向后兼容新增字段）：
   - 保留既有 `(id, operator, action, targetType, targetId, detail, createdAt)` 7 参构造器委托默认 `"SUCCESS", null`，新增完整构造含 `String status`、`String error`（非 `FAILED/UNKNOWN` 时为 `null`），避免破坏既有单元测试。

### 6.3 审计日志流式导出（`POST` 或 `GET /api/admin/logs/export`）

> [!IMPORTANT]
> **导出接口到底用 `GET` 还是 `POST`，如何兼容读写分离与审计闭环？**  
> 本库 [ReadWriteDataSourceConfiguration](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/ReadWriteDataSourceConfiguration.java#L78-L91) 规定无显式 `@Transactional` 的 `GET` 会进入只读库 `stellar-read-pool`。如果在 `GET /api/admin/logs/export` 里直接同步写 `t_moderation_log`（`ADMIN_LOG_EXPORT`），未来 `governance-service` 开启 `rw-split` 时会在从库报只读错。  
> **推荐二选一方案**：
> - **方案 A（推荐）**：继续提供 `GET /api/admin/logs/export` 供浏览器直接触发下载（复用筛选参数，主查询走 `@Transactional(readOnly = true)` 游标分批读取），若要记录导出行为，将 `recordExportAudit` 标记 `@Transactional(propagation = Propagation.REQUIRES_NEW)` 显式切到写池先落一条审计，流式写响应体放事务外，避免长导出霸占写库连接；
> - **方案 B**：使用 `POST /api/admin/logs/export`（携带过滤体 JSON 下载流），默认即路由写池或读批独立只读事务、审计独立 `REQUIRES_NEW`。

**导出核心技术规范（无论方案 A/B 均须严格满足）**：
1. **强制时间范围保护**：若未传 `from/to`，默认导出近 30 天；`from` 与 `to` 跨度**上限 90 天**（超限抛 `400/10001`），防止导出跨年全表数据拖死数据库。
2. **游标分批流式吐出（禁 OOM + 禁大 `OFFSET`）**：
   - 使用 `ResponseEntity<StreamingResponseBody>`，禁止 `selectList` 把上万条对象全部装入 JVM `List`；
   - 按 **`id < lastId` + `ORDER BY id DESC` + `LIMIT 500`** 循环取批（或严格 `(created_at, id)` 关键游标），每批批量调用 1 次 `userService.findBriefs(operatorIds)` 组装操作人昵称后立刻写入 `OutputStream` 并 `flush()`；
   - 设置硬行数上限 `MAX_EXPORT_ROWS = 10_000`；超出时停止读取，并在 HTTP 响应头返回 `X-Export-Count` 与 `X-Export-Truncated: true`（CSV 末尾或文档提示前端展示「已达单次导出上限 10,000 条，请缩小时间范围分批导出」）。
3. **CSV 编码与公式注入防护（Mandatory）**：
   - 响应头：`Content-Type: text/csv; charset=UTF-8`，`Content-Disposition: attachment; filename="moderation-logs-yyyyMMddHHmmss.csv"`（用白名单固定前缀拼时间戳，防 Header 注入），文件流首写入 UTF-8 BOM `\uFEFF` 兼容 Excel 中文直接打开；
   - 列头：`id,createdAt,operatorId,operatorNickname,action,targetType,targetId,status,detail,error`（`id` 作为数字字符串原样输出，**严禁泄露敏感字段**）；
   - **CSV Formula Injection 消毒**：构造纯函数 `CsvCellSanitizer.escape(String raw)`——若去除前导空白或直接观察首字符属于 `'='`, `'+'`, `'-'`, `'@'`, `'\t'`, `'\r'`，必须在值前拼接单引号 `'`（即使被双引号包裹，Excel 对 `"=1+1"` 仍会执行公式！必须变更为 `"'=1+1"` 再做 RFC-4180 双引号及 `""` 转义！）。
   - 同时可选支持 `format=jsonl`（`application/x-ndjson; charset=UTF-8`）逐行输出 `AdminLogItem` JSON。

---

## 七、模块四开发指导：批量审核、批量处置与同目标关联举报自动收敛

### 7.1 总体架构权衡：为什么跨服务批量不能搞「50 条包进一个长事务」？

1. 仓库所有 `ModerationTargetHandler` 实现（[PostServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L639-L668)、[QuestionServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L628-L659)、[AnswerServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L559-L598)）在单条审批/处置时都会**锁行（`board -> question -> answer/post`）+ 维护板块/标签计数 + 写 Outbox 同步作者计数与声望 + 触发 `@提及` 解析 + 发审核通知**。
2. 既有的 `governance` ↔ `content` 链路无分布式 XA 事务，且 `FEIGN_READ_TIMEOUT` 默认仅 **`3000ms`**；若把 50 个目标放进一个 DB 事务甚至一条 HTTP 请求去批量写库，一旦第 38 条遇到已处理 409 或板块停用或版主越权，不仅 3 秒必超时重试雪崩，还会持锁引发死锁。
3. **推荐工程架构（Bulk Pre-check + Ordered Per-item Short Audit Transactions + Partial-Success Result）**：
   - **第一步：O(1) 批量前置预检（无事务）**：增加一个只读批量内部接口一次性查询 N 个目标的 `AdminTargetRef`（消除 N 次 `adminRef` 网络往返），并一次调用 `userService.findBriefs(authorIds)` 预判自审与版主越权（**批前可立即识别全部硬性无权项**；即使个别待审项已被他人抢先审核，也只在执行阶段独立返回 409，绝不牵连其它正常待审项！）；
   - **第二步：确定性加锁排序（防并发批与单条交叉死锁）**：入参去重后，先按 `targetType` 分组、组内强制按 **`targetId ASC` 升序排列**再执行；
   - **第三步：单条独立复用 `ModerationAuditTemplate`**：每条各自开启「`PENDING` 短事务 → 单条 Feign 执行 → `SUCCESS/FAILED` 短事务 + 事件发布」，**单条失败（`BizException` / 状态变化 `409` / 不存在 `404` / 板块已停用）仅记录该条结果并标记该条审计为 `FAILED`，不中断同批其它条**；
   - **第四步：结构化逐项返回 `BatchOperationResponse`**：清楚告知前端每条的 `success`、`status`、`errorCode`、`message`，便于后台 UI 高亮展示「成功 47 条，2 条已被其他管理员处理，1 条越权失败」。

### 7.2 批量审核（`ReviewController` + `ReviewServiceImpl`）

1. **顺带修复现有 `@Valid` 缺口**：先给 [ReviewController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/ReviewController.java#L85-L141) 现有 6 个单条端点（`approvePost`/`rejectPost`/`approveQuestion`/`rejectQuestion`/`approveAnswer`/`rejectAnswer`）补齐 `@Valid`（遵循 `backend_audit_report.md` 四.1 遗留缺陷修复）。
2. **新增批量审核端点 `POST /api/admin/reviews/batch`**（`@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")`）：
   - 请求 `BatchReviewRequest`：
     - `@NotBlank String decision`（仅 `APPROVE` / `REJECT`，否则 `400/10001`）；
     - `@NotEmpty @Size(max = 50) @Valid List<TargetKey> items`（每项 `@NotBlank String targetType`（仅 `POST / QUESTION / ANSWER`）、`@NotNull @Positive Long targetId`）；
     - `@Size(max = 255) String note`（`REJECT` 时 trim 后必填 1–255 字符，`APPROVE` 时可选）；
   - 批量 `adminRef` 扩展（消除 N 次 RPC）：
     - 在 [ModerationTargetHandler](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationTargetHandler.java) 增加默认方法 `Map<Long, AdminTargetRef> adminRefs(Collection<Long> targetIds)`；
     - 在 `content` [InternalModerationTargetController](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/InternalModerationTargetController.java) 新增 `POST /internal/moderation/targets/{targetType}/admin-refs`；
     - 在 `ReviewServiceImpl.batchReview` 中按类型分别批查 `adminRefs`（最多 3 次 RPC 替代 50 次），合并作者 `userService.findBriefs(authorIds)`（注意对权限敏感判定仍**按 [ModerationServiceImpl.assertCanModerate](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationServiceImpl.java#L162-L201) 口径，禁止因 `findBriefs` fail-open 误放行！**——对 `MODERATOR` 批量审核时，作者角色查询建议内部走 fail-closed `roleOf` 批量版 `/internal/users/roles`，若远程失败宁可阻断也不误放 `ADMIN` 作者内容给版主审核！这是一个比 `findBriefs` 更安全的关键设计！）；
   - 对每一项去重后按 `targetId ASC` 调 `approve` / `reject` 经 `ModerationAuditTemplate` 落地各自审计 `POST_APPROVE/REJECT` 等与 `ContentReviewedEvent`。

### 7.3 批量内容处置（`AdminContentController` + `ModerationServiceImpl`）

1. **新增批量处置端点 `POST /api/admin/content/batch`**（`@PreAuthorize("hasAnyRole('MODERATOR','ADMIN')")`）：
   - 请求 `BatchModerationRequest`：
     - `@NotBlank String action`（枚举：`HIDE / UNHIDE / LOCK / UNLOCK / PIN / UNPIN / FEATURE / UNFEATURE / DELETE`）；
     - `@NotEmpty @Size(max = 50) @Valid List<TargetKey> items`（允许 `POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT`，视需要可包含或排除 `MESSAGE`；默认建议仅内容/评论 6 类，或明确支持白名单校验能力矩阵）；
     - `@Size(max = 500) String reason`；
     - `Boolean convergePendingReports`（默认 `true`，仅当 `action` 为 `HIDE` 或 `DELETE` 生效：成功后顺带收敛同目标待处理举报）。
   - **前置矩阵校验（Fail-fast）**：整批进循环前，根据 [ModerationTargetHandler](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationTargetHandler.java#L16-L27) 能力矩阵检查是否存在不合法组合（如对 `ANSWER` 执行 `PIN/LOCK/FEATURE`，或对 `COMMENT` 执行 `HIDE`），发现即整单 `400/10001` 拒绝；
   - **权限校对安全**：复用批量 `adminRefs` + fail-closed 批量角色校验（`POST /internal/users/roles`，不可走 fail-open 的 `findBriefs`！），确保版主绝对越权不了 `ADMIN`/`MODERATOR` 作者内容；
   - **逐项执行与计数/声望完整一致**：依次复用 `applyFlag` / `deleteTarget`（内部 `ModerationAuditTemplate`），保证删帖追回赞藏声望、删回答追回赞同声望、删评论扣减 `1 + 回复数` 与通知发出完全与单条处置同口径；当单条 `HIDE`/`DELETE` 成功后，若 `convergePendingReports == true`，调用 `reportService.convergeByTargetModeration(operatorId, targetType, targetId, reason)` 收敛同目标遗留 `PENDING` 举报（见下节）。

### 7.4 同目标关联举报自动收敛与批量举报处理

#### 1. 索引与字段契约调整（Phase 3：`V49__report_converge_index.sql` / `t_report`）
- `V5` 已建 `KEY idx_target (target_type, target_id)`，为加速 `WHERE target_type = ? AND target_id = ? AND status = 'PENDING'` 收敛扫表并避免大量历史已处理举报回表，新增：
  ```sql
  ALTER TABLE t_report
      ADD INDEX idx_report_target_status_id (target_type, target_id, status, id);
  ```
- **通知与审计枚举确认**：
  - [ModerationAction](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java) 可保持 `REPORT_RESOLVE`（兼容既有日志筛选 `REPORT` 分类），并在扩展收敛/批量场景清晰记录 `detail`，或新增 `REPORT_AUTO_CONVERGE`（同步登记入 `ModerationAction.resolveFilter("REPORT")` 的动作列表中，否则按 `"REPORT"` 筛日志会漏掉自动收敛动作！这是极易疏漏的联动点）。

#### 2. 单条 `resolve` 的同目标关联举报自动收敛语义（[ReportServiceImpl.resolve](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReportServiceImpl.java#L159-L191)）
- 扩展请求体 [ResolveReportRequest](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/dto/ResolveReportRequest.java)（保留 2 参兼容构造器 `(result, note)`，避免破坏现有测试！）：
  ```java
  public record ResolveReportRequest(
      @NotBlank @Size(max = 16) String result,
      @Size(max = 500) String note,
      Boolean convergeSameTarget,   // null 默认视为 true
      String targetAction           // 可选：NONE(默认) / HIDE / DELETE（仅 ACCEPTED 时生效）
  ) {
      public ResolveReportRequest(String result, String note) {
          this(result, note, Boolean.TRUE, null);
      }
  }
  ```
- **执行顺序（严守「远端 RPC 不进本地事务」红线）**：
  1. **读取主工单与权限校验（事务外）**：读取 `report`，校验 `PENDING` 与 `assertCanResolve(operatorId, report)`；
  2. **可选目标处置（事务外）**：若 `ACCEPTED` 且 `targetAction` 为 `HIDE` / `DELETE`（注意：`USER` 不支持内容处置、注释已表明，如传非内容动作抛 `400`；`MESSAGE` 仅支持 `DELETE`），**先在本地举报事务外**调用 `moderationService` 执行处置（处置失败直接报错中断，待审举报保持 `PENDING`；若目标在审批前已被他人删除/隐藏返 `404`/`409`，明确按策略选择继续受理收敛或返错——建议若目标在治理前已 `DELETE` 时允许受理收敛举报并注明「目标已不存在/已被清理」）；
  3. **开启本地短事务 `@Transactional` 更新主工单 + 收敛同目标其余工单**：
     - 主工单条件更新：`WHERE id = #{reportId} AND status = 'PENDING'`（影响 `0` 行抛 `409/20005`）；
     - 当 `convergeSameTarget != Boolean.FALSE` 时，锁定读取同目标其余待审工单：`SELECT * FROM t_report WHERE target_type = #{targetType} AND target_id = #{targetId} AND status = 'PENDING' AND id <> #{reportId} ORDER BY id FOR UPDATE`（`ORDER BY id` 防死锁；加安全上限如一次锁/更新最多 `1000` 条防止极端热门爆帖长锁，超量可循环批次）；
     - 批量把上述关联工单更新为 `status = request.result()`, `handled_by = operatorId`, `handled_at = now`, `handle_note = convergedNote`（例如 `StringUtils.hasText(note) ? note : "同目标关联举报自动收敛（主工单 #" + reportId + "）"`，截断至 500）；
     - **举报人通知精确发送**：为主工单及每一条被收敛的关联工单分别发布 `ReportResolvedEvent`（`reportId` 各用各的 ID！Outbox 的 `aggregateKey = "notif:user:" + r.getReporterId()`，注意：**需测试验证同一工单只会通知一次、同一并发窗口不会双发；若同用户本就不可能对同目标存在两条 `PENDING`（`V28 uk_pending_report`），则每条关联工单 `reporterId` 必然互异！**因此完全不存在「同一人收到多条同目标通知」的烦恼！）；
     - **审计记录**：主工单记录 `REPORT_RESOLVE`（`detail` 附带 `[converged=N]` 方便回溯）；如收敛行数 `N > 0`，可在审计 `detail` 写清，或在 `ModerationAction` 里单记一条 `REPORT_AUTO_CONVERGE`（写明 `targetType:targetId, count=N`）。
- **内容直接隐藏 / 删除时的联动收敛**：当管理员不经过举报队列、而是直接在后台帖子/问答/评论/私信页面调用 `hide` 或 `delete` 时，成功提交后调用 `reportService.convergeByTargetModeration(operatorId, targetType, targetId, reason)`：将指向该目标的 `PENDING` 工单自动置为 `ACCEPTED`（`handle_note = "目标内容已被管理员处置，关联举报自动受理收敛"`），写 `REPORT_AUTO_CONVERGE` 审计（别忘了在 `ModerationAction.resolveFilter("REPORT")` 中纳入 `REPORT_AUTO_CONVERGE`！）并向各 `reporter_id` 发 `ReportResolvedEvent(true)`！

#### 3. 批量处理举报（`POST /api/admin/reports/batch-resolve`）
- **入参 `BatchResolveReportRequest`**：
  - `@NotEmpty @Size(max = 50) List<@NotNull @Positive Long> reportIds`；
  - `@NotBlank String result`（`ACCEPTED / REJECTED`）；
  - `@Size(max = 500) String note`；
  - `Boolean convergeSameTarget`（默认 `true`）。
- **必避的坑：同批包含「同一目标的多条举报」时的自动收敛误判！**：
  - 假设批量提交 `[101, 102, 103]`，其中 `101` 和 `102` 均举报 `POST:999`。
  - 处理 `101` 时如果 `convergeSameTarget = true`，`102` 在数据库层面已被 `101` 更新为 `ACCEPTED/REJECTED`。紧接着遍历到 `102` 时，**如果简单复调单条 `resolve(102)` 会因为 `status != PENDING` 抛出 `409 STATE_NOT_ALLOWED`，前端误以为 `102` 处理失败！**
  - **正确实现**：批处理循环维护一个批内已收敛映射 `Map<Long, Long> convergedInBatch`（由 `resolve` 内部返回被它顺带收敛的 `convergedReportIds`）。轮到 `102` 时命中 `convergedInBatch.containsKey(102L)`，直接写入明细项：`outcome = "CONVERGED"`（标注 `convergedByReportId = 101L`、`success = true`），绝不报错且不重复写审计与通知！唯有被**批外并发管理员**抢先处理的才返回 `outcome = "CONFLICT"` / `success = false`。

---

## 八、模块五开发指导：公告定时发布、已读记录与重要公告强制弹窗推送

### 8.1 核心设计思想（读扩散 + 双保险推送，杜绝向 `t_notification` 写扩散）

- **定时发布**：由数据库状态机 `DRAFT -> SCHEDULED -> PUBLISHED` 与 `governance-service` 定时调度任务 `AnnouncementPublishJob`（`RedisLeaseLock` 互斥 + `WHERE status = 'SCHEDULED' AND scheduled_publish_at <= #{now}` 条件更新单赢家）闭环实现；
- **已读与强制弹窗确认**：通过用户维度小表 `t_announcement_read` 分别记录 `read_at` 与 `acknowledged_at`。**所有全站公共公告列表缓存（`ann:published` / `ann:latest`）绝不存储用户态字段**，已登录读请求先从缓存取公告骨架，再单条 `IN (...)` 查本人阅读记录在内存拼装；
- **强制弹窗双保险推送（在线秒弹 + 离线重登不漏弹）**：
  1. **在线实时唤醒**：当一条 `force_popup = 1` 的重要公告首次进入 `PUBLISHED` 状态（无论管理员手动立刻发布，还是定时任务到点自动发布），同事务向 `t_event_outbox` 写入 `ANNOUNCEMENT_POPUP` 事件；Outbox relay 投递到 `notification-service`，后者**不向 `t_notification` 批量插表**，而是经 Redis Pub/Sub 广播通道把 `event: announcement_popup` 推向全集群全部在线 SSE 连接！
  2. **离线 / 断线兜底查询**：无论刚登录、刷新页面、还是从网关 `300s response-timeout` 断线重连，前端调用 `GET /api/announcements/pending-popups` 直接从权威 DB 查询未确认的生效弹窗，点击确认后调用 `POST /api/announcements/{id}/acknowledge` 落库 `acknowledged_at`（并可向该用户其余在线标签页定向推一条 `announcement_acknowledged` 同步关闭弹窗）。

```mermaid
sequenceDiagram
    autonumber
    participant Admin as "ADMIN / 定时任务 AnnouncementPublishJob"
    participant Gov as "governance-service (DB + Outbox)"
    participant Relay as "GovernanceOutboxRelayJob"
    participant Notif as "notification-service"
    participant Redis as "Redis Pub/Sub (stellar:sse:push)"
    participant Client as "在线前端 (SSE + REST)"

    Admin->>Gov: 发布/到点触发 (WHERE status='SCHEDULED' -> PUBLISHED)
    Note over Gov: 同事务写 t_moderation_log + t_event_outbox(ANNOUNCEMENT_POPUP)
    Gov-->>Gov: 事务提交后失效 JsonCache (ann:published / ann:latest)
    Relay->>Notif: POST /internal/notification-events (X-Event-Id 幂等)
    Notif->>Redis: publish(broadcast=true, event="announcement_popup")
    Redis-->>Notif: 所有实例 SsePushSubscriber 收到广播
    Notif-->>Client: SSE event: announcement_popup (在线用户即时弹窗)
    Note over Client: 离线登录 / 断线重连用户：页面初始化调 GET /api/announcements/pending-popups
    Client->>Gov: POST /api/announcements/{id}/acknowledge (写入 acknowledged_at)
```

### 8.2 数据库迁移设计（Phase 4：`V50__announcement_schedule_read_popup.sql`）

```sql
-- =============================================================
-- V50：公告定时发布 + 强制弹窗控制 + 用户已读/确认记录
-- =============================================================

-- 1) t_announcement 扩展：定时发布时间、强制弹窗开关、弹窗截止时间、status 说明扩充
ALTER TABLE t_announcement
    ADD COLUMN scheduled_publish_at DATETIME NULL COMMENT '定时发布时间；仅 status=SCHEDULED 时非空' AFTER published_at;

ALTER TABLE t_announcement
    ADD COLUMN force_popup TINYINT NOT NULL DEFAULT 0 COMMENT '是否对在线/新登录用户强制弹窗：0 否 / 1 是' AFTER is_pinned;

ALTER TABLE t_announcement
    ADD COLUMN popup_expires_at DATETIME NULL COMMENT '强制弹窗有效截止时间；NULL 表示发布期内持续对未确认用户生效' AFTER force_popup;

ALTER TABLE t_announcement
    MODIFY COLUMN status VARCHAR(16) NOT NULL DEFAULT 'DRAFT'
        COMMENT 'DRAFT / SCHEDULED / PUBLISHED / ARCHIVED';

ALTER TABLE t_announcement
    ADD KEY idx_ann_status_scheduled (status, scheduled_publish_at) COMMENT '定时发布到期扫表';

ALTER TABLE t_announcement
    ADD KEY idx_ann_popup (status, force_popup, deleted, popup_expires_at, is_pinned, published_at)
        COMMENT '登录/刷新拉取待确认弹窗';

-- 2) 公告已读与重要弹窗确认记录表
CREATE TABLE t_announcement_read
(
    id              BIGINT   NOT NULL COMMENT '雪花 ID',
    announcement_id BIGINT   NOT NULL COMMENT '公告 ID（t_announcement.id）',
    user_id         BIGINT   NOT NULL COMMENT '用户 ID',
    read_at         DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '首次阅读时间',
    acknowledged_at DATETIME NULL COMMENT '强制弹窗确认时间（未弹窗确认时为 NULL）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_ann_user (announcement_id, user_id),
    KEY idx_user_read (user_id, read_at) COMMENT '用户已读查询 / 注销清理',
    KEY idx_ann_ack (announcement_id, acknowledged_at) COMMENT '单条公告确认数统计'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='公告用户已读与弹窗确认记录';
```

> [!WARNING]
> **实体门禁提醒**：新增 `@TableName("t_announcement_read")` 实体 `AnnouncementRead` 后，**必须在 `governance-service` 的 `.converter` 包中创建 `AnnouncementReadConverter`**（例如转换阅读状态 VO / 统计项），否则全局 `ArchitectureGateTest.everyEntityHasConverter` 校验直接失败！

### 8.3 `t_announcement` 新状态机与详细接口契约

1. **状态流转矩阵**：
   - `DRAFT`：新建默认状态，支持 `update`、`publish`（立即发布并清空 `scheduledPublishAt`）、`schedule`（转 `SCHEDULED`）、`delete`；**不可 `archive`**（沿用现有规则）；
   - `SCHEDULED`：已排期待发布，前台游客与 `pending-popups` 完全不可见；支持 `update`（允许修改正文/弹窗属性）、`schedule`（修改排期时间）、`cancelSchedule`（退回 `DRAFT` 并置 `scheduledPublishAt = NULL`）、`publish`（立即提前发布并清空 `scheduledPublishAt`）、`delete`；**不可直接 `archive`**（还未发布）；
   - `PUBLISHED`：前台公开可见；支持 `update`（编辑正文/弹窗，**编辑不改变 `status` 也不再次触发强制弹窗广播**，仅 `popupExpiresAt` 延后可对未确认用户恢复拉取生效）、`archive`（转为 `ARCHIVED`，从横幅与待弹窗消失，归档后旧 `t_announcement_read` 保留，如重新 `publish` 是否需重新弹窗？建议归档重发视为一次新发布，保留或按版本，默认仍以 `(announcement_id, user_id)` 确认过即不再重复轰炸已看过的用户；若运营真需要重新全员触达应复制发新公告）、`delete`；
   - `ARCHIVED`：已下线；支持重新 `publish` 或重新 `schedule`、`delete`。

2. **后台管理接口（[AdminAnnouncementController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminAnnouncementController.java)，仅 `ADMIN`）**：
   - `GET /api/admin/announcements?status=ALL|DRAFT|SCHEDULED|PUBLISHED|ARCHIVED`（正则白名单扩充 `SCHEDULED`）；
   - [AnnouncementSaveRequest](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/dto/AnnouncementSaveRequest.java)：保留既有 4 参构造兼容，新增可空 `@Nullable Boolean forcePopup`、`@Nullable LocalDateTime popupExpiresAt`（强校验：`forcePopup == true` 时通常要求 `level == IMPORTANT`，或若传 `NORMAL + forcePopup=true` 报错 `400/10001`「仅 IMPORTANT 重要公告支持强制弹窗推送」，避免滥用弹窗打扰用户！`popupExpiresAt` 非空时必须晚于 `now(Asia/Shanghai)` 且不早于 `scheduledPublishAt`）；
   - `POST /api/admin/announcements/{id}/schedule`：请求体 `AnnouncementScheduleRequest(@NotNull LocalDateTime scheduledPublishAt)`，校验至少晚于当前 `Asia/Shanghai` 时间（例如 `isAfter(now.plusSeconds(30))`，否则 `400/10001`），仅 `DRAFT / SCHEDULED / ARCHIVED` 允许调用（已 `PUBLISHED` 不可回退为 `SCHEDULED` → `409/20005`）；写 `ANNOUNCEMENT_SCHEDULE` 审计；
   - `POST /api/admin/announcements/{id}/cancel-schedule`：仅 `SCHEDULED` 可撤销回 `DRAFT`（已到点抢先发布返回 `409/20005`），清空 `scheduled_publish_at`，写 `ANNOUNCEMENT_SCHEDULE_CANCEL` 审计；
   - `GET /api/admin/announcements/{id}/stats`：返回 `AnnouncementReadStatsResponse(Long announcementId, long readCount, long acknowledgedCount)`（`SELECT COUNT(*)` 与 `COUNT(acknowledged_at)`）。

3. **定时发布任务 `AnnouncementPublishJob`（`governance-service`）**：
   - 依赖：`RedisLeaseLock`（`OptionalProvider<RedisLeaseLock>`，`common-web`）、`Clock.system(ZoneId.of("Asia/Shanghai"))`、`AnnouncementMapper`、`AnnouncementService`；
   - 调度间隔：`@Scheduled(fixedDelayString = "${stellar.announcement.publish-interval-ms:30000}")`；
   - 多实例防重：**参照 [UserPunishmentExpiryJob](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/UserPunishmentExpiryJob.java#L22-L35) 降级策略**——获取 `RedisLeaseLock` 键 `stellar:governance:announcement-publish:lock`（TTL 2 分钟），其他实例持锁时跳过；Redis 未配置/异常时 WARN 并降级为无锁执行（靠 DB 条件 `WHERE status = 'SCHEDULED' AND scheduled_publish_at <= #{now} AND deleted = 0` 保证每条公告有且仅有一个获胜实例！）；
   - 游标推进 `id > afterId ORDER BY id LIMIT 100`，单条 `@Transactional(propagation = Propagation.REQUIRES_NEW)` 中执行条件更新，影响行数 `== 1` 时写 `ModerationAction.ANNOUNCEMENT_AUTO_PUBLISH`（操作人 `SystemOperator.ID = 0`，并在 `ModerationAction.ANNOUNCEMENT_ACTIONS` 登记且扩展 [AdminLogController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminLogController.java) 允许 `operatorId=0`），若 `forcePopup == 1` 且未过 `popupExpiresAt` 则写 `OutboxWriter.append("governance", "NOTIFICATION_EVENT", NotificationEventTypes.ANNOUNCEMENT_POPUP, "announcement:" + id, event)`，提交后调用 `invalidatePublishedAfterCommit()`！

4. **公开/登录用户读取、已读、待弹窗与确认接口（[AnnouncementController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AnnouncementController.java)）**：
   - `GET /api/announcements` / `GET /api/announcements/latest` / `GET /api/announcements/{id}`：
     - **缓存绝对纯净**：`JsonCache ann:published` / `ann:latest` 继续只存游客视角的无用户态列表（`isRead = null / false`）；
     - 若 `@AuthenticationPrincipal AuthPrincipal currentUser != null`，Service 对返回结果收集 `announcementIds` 后调用 `announcementReadMapper.findByUserAndAnnouncementIds(currentUser.userId(), ids)` 在内存中拷贝新 `AnnouncementListItem` / `AnnouncementDetail` 填充 `Boolean isRead` 与 `Boolean acknowledged`（游客或未携带 Token 时固定 `null` 或 `false`，与既有 DTO 兼容）；
     - 且详情页查看可由前端决定是否主动调 `POST /api/announcements/{id}/read`（**切勿在 `GET /{id}` 里顺便做 `INSERT t_announcement_read` 懒写入！否则违背第 3 章 `ReadWriteDataSourceConfiguration` `GET` 走只读连接池红线！**）。
   - `POST /api/announcements/{id}/read`（需登录）：校验公告存在且 `status == PUBLISHED`（否则 `404/20004`），幂等插入 `t_announcement_read`（撞 `uk_ann_user` 视为已读成功返回）。
   - `GET /api/announcements/pending-popups`（**必须登录**）：`@Transactional(readOnly = true)`，查询 `status = 'PUBLISHED' AND deleted = 0 AND force_popup = 1 AND (popup_expires_at IS NULL OR popup_expires_at > #{now})` 且不存在 `(announcement_id = a.id AND user_id = #{userId} AND acknowledged_at IS NOT NULL)`，按 `is_pinned DESC, published_at DESC, id DESC LIMIT 5` 返回 `List<AnnouncementPopupItem>`（含 `id, title, summary, contentMarkdown, level, pinned, publishedAt`）；
   - `POST /api/announcements/{id}/acknowledge`（**必须登录**）：校验公告 `PUBLISHED` 且未删，在事务内幂等确保存在 `t_announcement_read` 行并将 `acknowledged_at = COALESCE(acknowledged_at, #{now})`；如果本行是首次确认，可向 `t_event_outbox` 写一条定向用户 `SSE` 同步帧或忽略（单人多标签同步确认属于体验优化项）。
   - **🚨 `governance` [SecurityConfig](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/config/SecurityConfig.java#L55) 规则排序红线**：
     ```java
     // 必须在 GET /api/announcements/** permitAll() 之前声明！
     .requestMatchers(HttpMethod.GET, "/api/announcements/pending-popups").authenticated()
     .requestMatchers(HttpMethod.POST, "/api/announcements/*/read", "/api/announcements/*/acknowledge").authenticated()
     .requestMatchers(HttpMethod.GET, "/api/announcements", "/api/announcements/**").permitAll()
     ```

5. **跨服务 SSE 全站广播链路改造（`common-api` → `notification-service`）**：
   - `common-api` 新增事件 `AnnouncementPopupEvent(Long announcementId, String title, String summary, String contentMarkdown, String level, boolean pinned, LocalDateTime publishedAt, LocalDateTime popupExpiresAt)`，并在 [NotificationEventTypes](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/notification/api/NotificationEventTypes.java) 注册 `ANNOUNCEMENT_POPUP`；
   - `notification-service`：
     - [NotificationEventProcessor](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationEventProcessor.java) 处理 `ANNOUNCEMENT_POPUP`：校验当前尚未过 `popupExpiresAt()` 后，通过 `AfterCommitExecutor.afterCommit(() -> notificationStreamService.broadcast("announcement_popup", payload))` 执行全站广播，**绝不写入 `t_notification` 或 `t_email_outbox`**；
     - [RedisSsePushPublisher](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/RedisSsePushPublisher.java#L52-L53) 扩展 `SsePushMessage(Long recipientId, String event, String jsonPayload, boolean broadcast)`（保留 3 参向后兼容构造器，反序列化缺省 `broadcast = false`）；
     - [SsePushSubscriber](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/SsePushSubscriber.java#L25-L35)：当 `push.broadcast()` 为 `true` 时调用 `notificationStreamService.deliverBroadcast(push.event(), push.jsonPayload())`；否则按原有 `push.recipientId() != null` 走单用户 `deliver`；
     - [NotificationStreamService](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationStreamService.java)：新增 `broadcast(String event, Object payload)` 与 `deliverBroadcast(String event, String data)`——序列化异常只 WARN 不抛（避免阻断其它通知），分发时对 `new HashMap<>(connections).keySet()`（参考 [sendHeartbeat](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationStreamService.java#L228-L240) 既有的线程安全 snapshot 迭代与局部异常隔离模式）向本实例所有活跃连接异步入队写入！

---

## 九、跨服务影响清单与踩坑自检表

| 检查维度 | 详细影响与开发自检要求 |
| :--- | :--- |
| **Gateway 路由与矩阵测试** | `stellar-identity-route`（`order: 3`）必须加入 `/api/admin/badges/**`、`/api/admin/login-audits/**`、`/api/admin/users/*/badges`、`/api/admin/users/*/badges/**`；若将角色/停用/调分直接落到 `governance` `AdminUserController`，则已被现有 `order: 4` `/api/admin/users/**` 自动覆盖，但切记不可在 `order: 3` 误配 `/api/admin/users/**` 抢断治理路径；同步扩展 [GatewayCorsDedupeAndPathMatrixTest](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayCorsDedupeAndPathMatrixTest.java) 与 Sentinel 规则核对 |
| **JWT Claim 陈旧与 SSE 立即断连** | ① 用户被修改 `role`（升权/降权）或被设为 `DISABLED` 时，**必须调用 `userTokenService.revokeAllByUserId(targetId)`** 写用户级 `min_iat` 踢下线并关闭 SSE；② **禁止仅靠清数据库而不吊销 token** |
| **UserSnapshotCache 跨服务污染** | 角色/停用/启用/人工调分成功后，必须在 **`identity` 侧事务提交后驱逐 `userSnapshotCache`**（含 `evictUsernameIndexAfterCommit`），**且必须在 `governance` `CachingUserFacade` 侧同步 `cache.evict(targetId)`**（若共 Redis 则共享 key 即刻失效，单机无 Redis 也能覆盖本机装饰器） |
| **账号注销全链路扩展** | 新增了用户关联表 `t_announcement_read`！必须在 `governance-service` 新增 `DELETE /internal/users/{userId}/governance-data`（清理该用户的 `t_announcement_read`，**绝不删 `t_moderation_log` 与 `t_report` 取证记录**），并接入 `identity` [AccountRemoteDataPurger](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AccountRemoteDataPurger.java) |
| **读写分离只读池误写防线** | `GET /api/announcements/{id}` **严禁**顺便插 `t_announcement_read`；`GET /api/admin/logs`、`GET /api/admin/login-audits` 标记 `@Transactional(readOnly = true)`；若 `GET` 导出日志要落审计行，审计写入必须走 `REQUIRES_NEW` 或独立采用 `POST` 导出端点 |
| **Feign 超时与权限 fail-closed** | `governance` 默认 Feign `read-timeout` 为 3 秒，批量审核/批量处置不得用单个超长 RPC 跨库大锁包干；批量预检时版主鉴权**禁止使用 fail-open 的 `findBriefs`** 判断目标作者角色，必须提供 fail-closed 批量角色查询 `/internal/users/roles` |
| **并发死锁与批量收敛冲突** | ① 批量审核/批量处置内部按 `(targetType, targetId ASC)` 顺序锁定执行；② 收敛同目标 `PENDING` 举报时加 `ORDER BY id FOR UPDATE`；③ `batch-resolve` 批内前项自动收敛掉后项时，必须记为 `CONVERGED` 而非报错 `409` |
| **实体 / API 门禁与兼容构造器** | 新增 `AnnouncementRead` 必配 `AnnouncementReadConverter`；扩展 `ResolveReportRequest` / `AdminLogItem` / `SsePushMessage` / `AnnouncementSaveRequest` 时**全部保留旧参数个数兼容构造器**；`ModerationAction`、`ModerationTargetType`、`AnnouncementPopupEvent` 放 `common-api` 且零框架 import |
| **真实 MySQL 8.0+ 验证** | 上线前在真实 MySQL 实例校验 `V47`–`V50` 按序接续 `V46` 迁移、`EXPLAIN` 验证 `t_login_audit`、`t_moderation_log`、`t_report`、`t_announcement` 复合索引命中情况，以及 `t_badge` 小 ID `1-8` 后再通过雪花算法插自定义行无主键冲突 |

---

## 十、分阶段实施路线与最低验收测试用例清单

### 10.1 建议开发迭代顺序

| 阶段 | 任务主题 | 涉及模块 / 核心产物 | 核心完成标准（DoD） |
| :---: | :--- | :--- | :--- |
| **Phase 1**<br>（低风险只读与审计补强） | **登录审计后台检索 + 治理日志多维过滤与安全导出** | `content-service` (`V47__login_audit_and_moderation_log_indexes.sql`)、`common-api` (`ModerationTargetType`/`ModerationAction.ADMIN_LOG_EXPORT`)、`identity-service` (`AdminLoginAuditController` / `Service` / `VO`)、`governance-service` (`AdminLogController`, `ModerationLogServiceImpl`, `CsvCellSanitizer`)、`gateway` (路由与单测) | ① `GET /api/admin/login-audits` 支持 `userId`/`unmatchedOnly`/`clientIp`/`accountMasked`/`result`/`from..to` 且受 30 天上限保护；② `GET /api/admin/logs` 支持 `targetType`/`targetId`/`status`/`from..to`，放行 `BOARD/TAG/ANNOUNCEMENT`；③ 导出支持 UTF-8 BOM CSV + 公式注入转义 + `10,000` 行游标分批；④ 仅 `ADMIN` 可调 |
| **Phase 2**<br>（身份与激励后台闭环） | **角色升降 / `DISABLED` 管理 / 徽章 CRUD / 人工调分** | `content-service` (`V48__admin_badge_and_reputation_ops.sql`)、`common-api` (`ReputationAction.ADMIN_ADJUST`, `ModerationAction` 新动作, 内部 DTO)、`identity-service` (`AdminBadgeController`, `BadgeServiceImpl`, `UserServiceImpl`, `InternalUserController`, `UserMapper`)、`governance-service` (`AdminUserController`, `UserFeignApi`, `CachingUserFacade`, `PunishmentServiceImpl`)、`gateway` | ① 角色变更防自改、防末位活跃 `ADMIN` 降级、必清 JWT (`revokeAll`) 与缓存；② `disable`/`enable` 严格与 `BANNED` 隔离，`AdminUserController.list` 放行 `DISABLED`；③ 徽章 CRUD 保护 `is_system=1` 不可删改 `code`，支持手颁/回收；④ 人工调分严守 `SUM(delta)==reputation` 且公开接口零泄漏 `operatorId` |
| **Phase 3**<br>（治理批量效率与举报收敛） | **批量审核 / 批量处置 / 同目标关联举报自动收敛** | `content-service` (`V49__report_converge_index.sql`, `InternalModerationTargetController` 批量 `adminRefs`)、`common-api` (`ModerationTargetHandler.adminRefs`, `REPORT_AUTO_CONVERGE`)、`governance-service` (`ReviewController` 补 `@Valid` + `/batch`, `AdminContentController` `/batch`, `AdminReportController` `/batch-resolve`, `ReportServiceImpl`, `ModerationServiceImpl`)、`identity-service` (批量 `roles` fail-closed 查询) | ① 单条与批量审核/处置严守版主层级且防 `findBriefs` fail-open；② `resolve` 受理/驳回及内容 `HIDE`/`DELETE` 可同一事务按 `id` 升序锁定收敛同目标其余 `PENDING` 举报并逐个发 `ReportResolvedEvent`；③ 批内已被前序收敛的工单返 `CONVERGED` 不报 `409`；④ 单条与批量全部落 `t_moderation_log` |
| **Phase 4**<br>（公告定时、已读与 SSE 弹窗闭环） | **公告定时发布、已读记录、重要公告强制弹窗推送** | `content-service` (`V50__announcement_schedule_read_popup.sql`)、`common-api` (`AnnouncementPopupEvent`, `NotificationEventTypes`)、`governance-service` (`AnnouncementRead` + `AnnouncementReadConverter`, `AdminAnnouncementController`, `AnnouncementController`, `AnnouncementPublishJob`, `SecurityConfig`, 注销内部端点)、`notification-service` (`NotificationEventProcessor`, `NotificationStreamService`, `RedisSsePushPublisher`, `SsePushSubscriber`)、`identity-service` (`AccountRemoteDataPurger`) | ① 到点定时发布走 `RedisLeaseLock` + DB 条件更新单赢家，`SCHEDULED` 对前台不可见，自动失效 `JsonCache`；② 共享缓存零污染，`isRead`/`acknowledged` 登录态独立合并；③ `SecurityConfig` `pending-popups` 排在 `permitAll` 之前；④ 重要公告不写扩散 `t_notification`，通过 Redis Pub/Sub 全站 SSE `announcement_popup` + `GET /pending-popups` + `POST /acknowledge` 形成双保险；⑤ 账号注销清理 `t_announcement_read` |

### 10.2 最低验收测试用例清单（交付前必跑）

1. **角色 / 状态 / 徽章 / 声望（H2 SQL + 单测 + 鉴权测试）**：
   - `MODERATOR` 尝试调用角色变更 / `disable` / `enable` / 徽章 CRUD / 人工调分 → 全部 `403/10004`；
   - `ADMIN` 修改自身角色或试图把全站最后一名 `ACTIVE ADMIN` 降级/停用 → `409/20005` 或 `400/10001`；
   - `USER -> MODERATOR` 升迁后，原 access token 立即失效（`min_iat` 拦截 401），重新登录后携带新 `role`；
   - `BANNED` 用户调用 `POST /enable` → `409/20005`（绝不误解封）；`disable` 后 `banned_until` 与 `muted_until` 均被清为 `NULL`，且 `UserPunishmentExpiryJob` 不恢复 `DISABLED` 用户；`GET /api/admin/users?status=DISABLED` 准确分页；
   - 试图删除或修改 1–8 号系统徽章 `code` → `409/20005`；自定义徽章 `code` 冲突 → `409/20007`；
   - 当前声望 `10`，管理员调分 `-50` → `appliedDelta = -10`、`currentReputation = 0`、`t_reputation_log.SUM(delta) == 0`；再次 `-20` → `appliedDelta = 0` 且**不新增 `t_reputation_log` 行**；调分 `+600` 自动评估并颁发 `REPUTATION_500` 徽章；公开 `GET /api/users/{id}/reputation` 不返回 `operatorId`。
2. **后台登录审计 & 治理审计日志过滤与导出（H2 SQL + CSV 安全单测）**：
   - `GET /api/admin/login-audits?unmatchedOnly=true` 能正确检索到 `user_id IS NULL` 记录；`from`~`to` 超 30 天 → `400/10001`；默认返回 `ipMasked` 不含明文 `clientIp`；
   - `GET /api/admin/logs` 传入 `targetType=ANNOUNCEMENT&targetId=10`、`targetType=POST&targetId=20`、`status=UNKNOWN` 与 `from..to` 在 H2 `MODE=MySQL` 精准命中；只传 `targetId` 不传 `targetType` → `400/10001`；
   - CSV 导出包含 UTF-8 BOM，针对以 `=CMD|`、`+1`、`-1`、`@SUM` 开头的 `detail`/`error` 输出严格转义为 `'=CMD|` 等防公式注入格式；超过导出上限时设置 `X-Export-Truncated: true`。
3. **批量审处 & 同目标关联举报自动收敛（并发 + H2 SQL + 编排测试）**：
   - 批量审核含 1 条本人内容 + 1 条 `ADMIN` 作者内容（操作者为版主）+ 2 条正常普通用户待审内容 → 仅 2 条通过并加计数/写 `SUCCESS` 审计，其余 2 条精确记 `FAILED` 不影响同批；
   - `ReviewController` 单条 `reject` 传超过 255 字被 `@Valid` 拦截返回 `400/10001`；
   - 对同一篇帖子存在 3 名不同用户的 `PENDING` 举报（id 11, 12, 13）：受理 `11` 时，同事务将 `12, 13` 一并收敛为 `ACCEPTED` 并发出 3 条各自对应工单 ID 的 `ReportResolvedEvent`；
   - `batch-resolve` 同时勾选 `[11, 12, 13]` 时，返回 `11=RESOLVED, 12=CONVERGED, 13=CONVERGED` 且无 `409` 报错、无重复通知；
   - 管理员直接 `hide` 或 `delete` 某帖子时，指向该帖子的 `PENDING` 举报自动收敛并通知举报人。
4. **公告定时发布、已读记录与 SSE 全站弹窗（H2 SQL + SSE 集成 + 安全链路测试）**：
   - 未登录访问 `GET /api/announcements/pending-popups` 或 `POST /api/announcements/1/read` → `401/10003`（未被 `permitAll()` 误放行）；游客访问 `GET /api/announcements` 正常 `200` 且返回已发布列表（`SCHEDULED` 公告绝不出现）；
   - 并发/双线程触发 `AnnouncementPublishJob` 对同一条到点 `SCHEDULED` 公告执行发布 → 仅 1 个赢家更新成功，只写 1 条 `ANNOUNCEMENT_AUTO_PUBLISH`（`operatorId=0`）并只推送 1 次 `ANNOUNCEMENT_POPUP` Outbox 事件；
   - `NotificationSseIntegrationTest` 扩展验证：`notificationStreamService.broadcast("announcement_popup", ...)` 使多个已建连的不同用户均收到 `event:announcement_popup` 帧，且 `t_notification` 表保持 `0` 条写扩散行；
   - 用户 A 调用 `/read` 与 `/acknowledge` 后，用户 B 的 `GET /api/announcements`（命中同一共享缓存）仍显示未读、B 的 `/pending-popups` 仍返该重要弹窗，彻底验证共享缓存零污染；用户 A 注销账号后 `t_announcement_read` 中 A 的记录被清除；
   - 全部改动完成后运行 `Set-Location backend; .\mvnw.cmd -B -o verify`，要求 13 模块全绿、`0 Failures / 0 Errors / 0 Skipped`。
