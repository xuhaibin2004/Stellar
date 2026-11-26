# New Stellar（繁星阁）“自动化到期解封/解禁”功能实现现状探索与补充实现设计文档

> **探索基准**：基于工作区当前源码（`backend/common/*`、`backend/services/{identity,governance,content,notification,mail}-service` 及 Flyway `V1–V40` 迁移脚本）静态梳理与交叉核对。  
> **核心结论**：该功能目前处于 **「仅完成临时封禁基础恢复、整体处于半成品」** 的状态——临时封禁（`status = BANNED` 且 `banned_until IS NOT NULL`）已具备「5 分钟定时清扫 + `REQUIRES_NEW` 独立写事务惰性解封 + 缓存驱逐」，但**临时禁言（`muted_until`）完全没有定时到期解禁机制**，且现行代码在**并发更新安全、封禁/禁言状态机互斥、治理审计（`t_moderation_log`）、站内/邮件通知唤醒、多实例调度协调、全站清扫窗口期口径一致性**等方面存在明确缺口。

---

## 一、功能边界与现状总览

### 1.1 “解封/解禁”在当前系统中的职责边界

在当前代码库中，涉及“限制账号/内容并可能解除”的机制共 7 类，需先明确“自动化到期解封/解禁”的精确边界：

| 机制 | 存储/状态载体 | 是否有到期字段 | 是否属于“自动化到期解封/解禁”范围 |
|---|---|---|---|
| **账号临时封禁（Ban）** | `t_user.status = 'BANNED'` + `banned_until`（非空） | 是（1–3650 天） | **属于**（到期恢复 `ACTIVE`） |
| **账号永久封禁（Permanent Ban）** | `t_user.status = 'BANNED'` + `banned_until IS NULL` | 否 | **不属于**（仅可人工 `unban`） |
| **账号临时禁言（Mute）** | `t_user.muted_until`（非空） | 是（1–365 天） | **属于**（到期清空 `muted_until`） |
| **账号停用（Disabled）** | `t_user.status = 'DISABLED'` | 否 | **不属于**（不可被自动/手动解封误恢复） |
| **用户拉黑（Block）** | `t_user_block` | 否 | 不属于（人工永久屏蔽） |
| **邮箱退信抑制（Suppression）** | `t_email_suppression` | 否 | 不属于（硬退信永久抑制，人工清除） |
| **登录/接口限流** | Redis ZSET 滑动窗口（`rl:*`） | 基于 TTL 自动过期 | 不属于（本身为无状态滑窗自动过期） |

> 注：早期 [backend_audit_report.md](file:///D:/项目/Project/New%20Stellar/backend_audit_report.md#L142) 第五节第 2 条已明确将该缺口定义为：**「自动化到期解封/解禁：临时封禁/禁言仅靠『惰性登录/发帖触发恢复』，缺定时扫描恢复与到期审计/通知」**。

---

### 1.2 当前实现进度全景矩阵

| 子能力 | 临时封禁（`banned_until`） | 临时禁言（`muted_until`） | 关键代码定位 |
|---|---|---|---|
| **数据库字段** | ✅ 已建 `banned_until`、`punish_reason` | ✅ 已建 `muted_until`、`punish_reason` | [V5__init_moderation.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V5__init_moderation.sql#L42-L50) |
| **数据库到期扫描索引** | ✅ 已建 `idx_user_status_banned_until (status, banned_until)` | ❌ **缺失**（无 `muted_until` 索引） | [V33__statistics_indexes.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V33__statistics_indexes.sql#L9) |
| **定时调度开关** | ✅ `identity-service` 已启用 `@EnableScheduling` | ✅ 同服务可复用 | [IdentitySchedulingConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/IdentitySchedulingConfig.java#L15-L17) |
| **定时批量扫描与恢复** | ⚠️ **半成品**：每 5 分钟单批 `LIMIT 500`；缺排水循环、分布式锁、单条异常隔离 | ❌ **完全缺失** | [UserBanExpiryJob.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/UserBanExpiryJob.java#L19-L45) |
| **独立写事务解除（防只读池写失败）** | ✅ `UserBanExpiryService.expireIfNeeded`（`REQUIRES_NEW` + 条件更新） | ❌ **未独立抽离**（内联在 `UserServiceImpl.assertCanCreateContent`） | [UserBanExpiryService.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/UserBanExpiryService.java#L24-L40) |
| **惰性解除入口并发安全** | ⚠️ **有 Bug**：未校验 `expireIfNeeded` 返回值，并发重封时内存伪造 `ACTIVE` | ❌ **严重 Bug**：`UPDATE` 缺 `muted_until <= now` 条件，并发会抹除新禁言 | [UserServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L435-L442,L728-L739) |
| **封禁/禁言状态机互斥** | ✅ `ban()` 会清空 `muted_until` | ❌ **缺失**：`mute()` 未拦截 `BANNED`/`DISABLED` 用户 | [UserServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L487-L531) |
| **缓存失效** | ✅ `evictAfterCommit` + `evictUsernameIndexAfterCommit` | ⚠️ 禁言目前不影响 `UserBrief`/`names` 缓存，但如扩展视图需评估 | [UserSnapshotCache.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/cache/UserSnapshotCache.java#L194-L220) |
| **治理审计（`t_moderation_log`）** | ❌ **完全缺失**（无自动解封审计记录） | ❌ **完全缺失**（无自动解禁审计记录） | [ModerationAction.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L48-L51) |
| **站内通知 & 邮件唤醒** | ❌ **完全缺失**（无解封事件/通知/邮件） | ❌ **完全缺失**（无解禁事件/通知） | [AccountPunishedEvent.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/governance/event/AccountPunishedEvent.java#L8) |
| **全站状态口径一致性** | ⚠️ **窗口期撕裂**：`StatisticsMapper` 已兼容到期；内容/搜索/推荐/排行/账号业务仅认 `status` | ✅ 仅 `assertCanCreateContent` + `StatisticsMapper` 判断 `muted_until` | [ContentVisibility.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/ContentVisibility.java#L20-L33) |
| **测试覆盖** | ⚠️ 仅有 `UserBanExpiryServiceTest`（3 用例），`UserBanExpiryJob` **0 测试** | ❌ **0 测试** | [UserBanExpiryServiceTest.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/test/java/com/stellarloft/identity/service/UserBanExpiryServiceTest.java) |

---

## 二、现有实现链路详述

### 2.1 已有封禁到期恢复链路

在 [backend/README.md](file:///D:/项目/Project/New%20Stellar/backend/README.md#L299-L300) 中记录了本轮已落地的临时封禁到期恢复机制：

1. **定时清扫路线**：
   - [UserBanExpiryJob.sweep](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/UserBanExpiryJob.java#L26-L44) 每 `300_000 ms`（5 分钟）执行一次；
   - 调用 [UserMapper.selectExpiredBanIds](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/UserMapper.java#L35-L41)：
     ```sql
     SELECT id FROM t_user
     WHERE status = 'BANNED' AND banned_until IS NOT NULL AND banned_until <= #{now} AND deleted = 0
     ORDER BY id
     LIMIT #{limit}
     ```
   - 逐个 ID 调用 `banExpiryService.expireIfNeeded(id)`。

2. **独立写事务与读写分离适配**：
   - 在 [ReadWriteDataSourceConfiguration.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/ReadWriteDataSourceConfiguration.java#L78-L92) 中，HTTP `GET`/`HEAD` 无事务请求默认路由至 `stellar-read-pool`（`readOnly = true`）。
   - 为防止诸如 `GET /internal/users/{userId}`（`requireActiveUser`）在只读从库上执行解封 `UPDATE`，[UserBanExpiryService.expireIfNeeded](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/UserBanExpiryService.java#L24-L40) 使用 `@Transactional(propagation = Propagation.REQUIRES_NEW)` 强制开启写连接池新事务，执行条件更新：
     - `WHERE id = #{userId} AND status = 'BANNED' AND banned_until IS NOT NULL AND banned_until <= NOW()`
     - `SET status = 'ACTIVE', banned_until = NULL, punish_reason = NULL`
   - 若影响行数 `updated > 0`，注册事务提交后驱逐 `UserSnapshotCache`（`brief` / `level` / `snapshot` / `followees` 与用户名索引版本号）。

3. **惰性触发入口**：
   - [UserServiceImpl.requireUserWithLazyUnban](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L728-L739) 仅被以下三个方法调用：
     - `requireActiveUser(Long userId)`（`GET /internal/users/{userId}` 及本服务内部守卫）
     - `requireLoginAllowed(Long userId)`（密码登录、GitHub OAuth 登录、2FA 校验/注册、Refresh Token 刷新）
     - `assertCanCreateContent(Long userId)`（`POST /internal/users/{userId}/create-check`）

### 2.2 现有禁言到期解除链路

1. **无定时清扫**：不存在 `UserMuteExpiryJob`、`selectExpiredMuteIds` 或独立写事务方法。
2. **仅存单点内联惰性解除**：
   - 只有当用户发起发帖、提问、回答、发表评论或发送私信，进而触发 [UserServiceImpl.assertCanCreateContent](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L426-L445) 时，若发现 `mutedUntil != null && !mutedUntil.isAfter(LocalDateTime.now())`，直接用 `userMapper.update` 清空 `muted_until = NULL` 与 `punish_reason = NULL`。

### 2.3 全站状态校验与展示口径差异盘点

| 调用方 / 接口 | 当前判断口径 | 临时封禁刚到期（尚未清扫）时的表现 |
|---|---|---|
| [AuthService](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L222,L239,L298,L377,L421) | 走 `requireLoginAllowed`（含惰性解封） | ✅ 可立即登录/刷新并恢复为 `ACTIVE` |
| [InternalUserController.requireActiveUser](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/InternalUserController.java#L68-L70) | 走 `requireActiveUser`（含惰性解封） | ✅ 投票/点赞/评论/私信发送方/举报等可立即恢复 |
| [MessageServiceImpl.requireAvailableReceiver](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L308) | 调 `userService.requireActiveUser(receiverId)` | ✅ 私信接收方也可触发惰性解封 |
| [FollowServiceImpl.follow](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/FollowServiceImpl.java#L67-L69) | 直接判断 `target.getStatus().equals("ACTIVE")` | ❌ **窗口期内拒绝他人关注已到期用户（403/10005）** |
| [AccountPasswordServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountPasswordServiceImpl.java#L73,L116,L135) | 直接判断 `user.getStatus().equals("ACTIVE")` | ❌ **窗口期内无法找回/重置密码** |
| [AccountSecurityServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountSecurityServiceImpl.java#L177,L205) | 直接判断 `user.getStatus().equals("ACTIVE")` | ❌ **窗口期内无法确认邮箱验证/换绑** |
| [AccountDeletionServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountDeletionServiceImpl.java#L179,L199,L245) | 直接判断 `user.getStatus().equals("ACTIVE")` | ❌ **窗口期内无法确认账号注销** |
| [UserServiceImpl.findActiveUserIdsByUsernames](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L781-L784) | `.eq(User::getStatus, User.STATUS_ACTIVE)` | ❌ **窗口期内无法被 `@提及`** |
| [LeaderboardMapper](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/LeaderboardMapper.java#L34) / [LeaderboardServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/LeaderboardServiceImpl.java#L89) | `status <> 'BANNED'` | ❌ **窗口期 + 1 分钟缓存内仍被排行榜排除** |
| [ContentVisibility](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/ContentVisibility.java#L23-L32) / [SearchMapper](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L48-L49) / [RecommendationMapper](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/RecommendationMapper.java#L54-L55) / [FavoritePostQueryMapper](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/FavoritePostQueryMapper.java#L26-L27) / [AnswerServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L655-L658) | `au.status IN ('BANNED','DISABLED')` | ❌ **窗口期内帖子/问题/回答/评论对全站仍不可见** |
| [UserServiceImpl.adminPage](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L454-L473) | 直接按 `status` 筛选并返回原始列 | ❌ **后台筛选 `BANNED` 仍列出已过期用户，且返回过期 `mutedUntil`** |
| [StatisticsMapper](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/map/StatisticsMapper.java#L47-L49) | `banned_until IS NULL OR banned_until > NOW()`、`muted_until > NOW()` | ✅ 已按实时时间口径统计 |

---

## 三、深度问题清单（10 项核心缺陷与约束卡点）

### 1. 禁言到期（`muted_until`）缺少定时扫描与索引
- **现状**：`UserBanExpiryJob` 和 `UserMapper` 完全不管 `muted_until`；`t_user` 也无 `muted_until` 索引。
- **后果**：若用户禁言到期后不再发帖/评论/发私信，数据库 `muted_until` 和 `punish_reason` 永久残留；后台列表持续显示过期处罚信息；若直接补 SQL 扫描而不建索引，在大用户量下会退化为全表扫描。

### 2. `assertCanCreateContent` 惰性解禁存在并发覆盖（Lost Update）与只读池风险
- **位置**：[UserServiceImpl.java#L435-L441](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L435-L441)
- **代码**：
  ```java
  if (!mutedUntil.isAfter(LocalDateTime.now())) {
      userMapper.update(null, new LambdaUpdateWrapper<User>()
              .eq(User::getId, userId)
              .set(User::getMutedUntil, null)
              .set(User::getPunishReason, null));
      return;
  }
  ```
- **问题**：
  1. **无前置条件更新**：未带 `.isNotNull(User::getMutedUntil).le(User::getMutedUntil, now)`。若线程 A 读到过期 `mutedUntil` 后、执行 `UPDATE` 前，管理员刚好通过线程 B 重新对该用户禁言 30 天，线程 A 会将新写入的 `muted_until` 与 `punish_reason` 直接覆盖为 `NULL`。
  2. **事务未独立**：未走 `REQUIRES_NEW` 写事务。

### 3. `requireUserWithLazyUnban` 未校验返回值，并发下在内存中放行新处罚
- **位置**：[UserServiceImpl.java#L728-L739](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L728-L739)
- **问题**：调用 `banExpiryService.expireIfNeeded(userId)` 后**忽略返回值**，无条件执行 `user.setStatus(User.STATUS_ACTIVE)`。若两步之间管理员恰好将该账号延长封禁或设为 `DISABLED`，`expireIfNeeded` 返回 `false`（数据库仍是 `BANNED`/`DISABLED`），但当前请求仍会放行登录或业务操作。

### 4. `mute()` 未拦截 `BANNED` / `DISABLED` 用户，破坏单 `punish_reason` 状态机
- **位置**：[UserServiceImpl.java#L520-L531](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L520-L531)
- **问题**：`ban()` 明确清空 `muted_until`（体现“封禁覆盖禁言”的互斥设计），`unmute()` 第 539 行注释也假定「被封禁的用户 `muted_until` 恒 `null`，不会误清封禁原因」。但 `mute()` 本身**不检查目标用户当前是否 `BANNED` 或 `DISABLED`**！一旦管理员对封禁中用户执行 `mute()`，就会产生双处罚叠加并覆写 `punish_reason`，之后自动解封或手动 `unmute()` 都会连带把另一方的 `punish_reason` 清空。

### 5. 治理审计缺失与系统操作人契约卡点
- **现状**：`UserBanExpiryService` 和 `assertCanCreateContent` 均未注入或调用 [AuditRecorder](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/AuditRecorder.java)。
- **必须提前处理的 4 个契约卡点**：
  1. `t_moderation_log.operator_id` 建表为 `BIGINT NOT NULL`（[V5__init_moderation.sql#L98](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V5__init_moderation.sql#L98)）。
  2. [InternalModerationController.recordAudit](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/InternalModerationController.java#L33-L36) 强制校验 `request.operatorId() != null`。
  3. [ModerationLogServiceImpl.adminPage](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationLogServiceImpl.java#L107-L115) 会拿着 `operatorId` 去 `userService.findBriefs` 反查头像昵称；查不到时 [ReportConverter.toSummary](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/converter/ReportConverter.java#L50-L54) 返回 `UserSummary(fallbackId, null, null)`（前端操作人显示为空）。
  4. [AdminLogController.list](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminLogController.java#L42) 对筛选入参 `operatorId` 标注了 `@Positive`——若系统虚拟 ID 用 `0L`，后台将无法按 `operatorId=0` 过滤系统自动操作日志。

### 6. 通知与邮件唤醒缺失，且存在 `findActor(null)` 毒化与通道分流问题
- **业务体验断层**：账号封禁期间用户无法登录，仅靠站内信无法提前告知已解封；没有邮件通知会导致用户不知道何时恢复可用。
- **通知消费端陷阱**：[NotificationServiceImpl.findActor](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L450-L459) 在 `actorId == null` 时会直接抛出 `BizException(ErrorCode.INTERNAL_ERROR)`，如果新事件错用它，Outbox 将不断重试直到标记 `FAILED` 告警。必须像 `onContentReviewed` / `onBadgeAwarded` 一样绕过 `findActor`。
- **数据库列宽硬约束**：`t_notification.type` 为 `VARCHAR(24) NOT NULL`（[V20__question_comments.sql#L37](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V20__question_comments.sql#L37)），新通知类型名长度 **不得超过 24 字符**（`t_email_outbox.template_code` 已在 [V15__init_two_factor_and_sessions.sql#L36](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V15__init_two_factor_and_sessions.sql#L36) 扩至 `VARCHAR(64)`）。
- **邮件偏好差异**：通过 [NotificationEmailMapper](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationEmailMapper.java#L35-L36) 走 `MailCategoryRef.SECURITY` 时，仍受 `t_email_preference.enabled` 总开关控制（默认 `0` 关闭，[V13__init_email_notification.sql#L15](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V13__init_email_notification.sql#L15)）；而通过 [AccountNoticeOutbox](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/outbox/AccountNoticeOutbox.java) → `transactional = 1` 走账号安全邮件则不受偏好开关限制。

### 7. `UserBanExpiryJob` 多实例协调与批处理韧性不足
- **单批截断**：[UserBanExpiryJob](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/UserBanExpiryJob.java#L21,L30) 每次只取 1 批（`BATCH = 500`）即结束，不循环排水；大批量集中到期时消化极慢。
- **缺少分布式锁**：未接入项目现有的 [RedisLeaseLock](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/redis/RedisLeaseLock.java)。多副本部署时所有实例同时扫出相同 500 个 ID 并发执行 `UPDATE` 抢锁。
- **循环无单条容错**：`for (Long id : ids)` 内未捕获单条异常，一旦某个用户处理失败，同一批后面的用户都会跳过。
- **参数不可配 & 无监控指标**：`300_000` 和 `500` 均为硬编码常量。

### 8. 全站内容/社交/安全链路存在“最长 5 分钟”状态撕裂
- 在用户到期后、定时清扫跑完前的最多 5 分钟内，或尚未通过登录触发惰性解封时，第 2.3 节表中标记 ❌ 的 10 余处接口仍把用户视为 `BANNED`：作者帖子/问答/评论仍全站隐藏、不能被关注、不能 `@`、不能重置密码/确认邮箱/注销，后台管理列表也继续将其展示为封禁中。

### 9. 时钟注入未统一
- `identity-service` 内使用 `LocalDateTime.now()`，未像 `mail-service`（[MailConfig](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/config/MailConfig.java)）那样统一注入 `Clock`（`Asia/Shanghai`），多容器节点时区漂移或单元测试时间控制都会受限。

### 10. 测试盲区与注释漂移
- `UserBanExpiryJob`、`UserMapper.selectExpiredBanIds`、`UserServiceImpl.requireUserWithLazyUnban` 与 `assertCanCreateContent` 到期恢复均缺乏单元测试/H2 SQL 测试。
- [User.java#L81](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/entity/User.java#L81) 与 [UserFacade.java#L97,L105](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/api/UserFacade.java#L97) 注释仍声称“无定时任务”，与已有 `UserBanExpiryJob` 矛盾。

---

## 四、补充与完善方案设计

### 4.1 目标闭环架构

```mermaid
flowchart TD
    Job["UserPunishmentExpiryJob (@Scheduled)<br/>1. 可选抢占 RedisLeaseLock 并续租<br/>2. 分批循环(batchSize=500, maxBatches=20)"] --> BanQuery["selectExpiredBanIds (idx_user_status_banned_until)"]
    Job --> MuteQuery["selectExpiredMuteIds (idx_user_muted_until)"]

    Lazy["惰性入口: requireActiveUser / requireLoginAllowed /<br/>assertCanCreateContent / follow / reset / etc."] --> Service

    BanQuery --> Service["UserPunishmentExpiryService (@Transactional REQUIRES_NEW)"]
    MuteQuery --> Service

    Service -->|"条件原子 UPDATE (WHERE ... AND until <= now)"| Win{"updated == 1 ?<br/>(并发唯一赢家闸门)"}
    Win -->|"false (已被他人解封或已续封/停用)"| Skip["不写 Outbox / 不清缓存 / 惰性入口重查最新行校验"]
    Win -->|"true (首次到期恢复成功)"| Outbox["同事务写入 t_event_outbox:<br/>1) MODERATION_AUDIT (USER_AUTO_UNBAN/UNMUTE)<br/>2) NOTIFICATION_EVENT (ACCOUNT_UNBANNED/UNMUTED)<br/>3) 可选 ACCOUNT_NOTICE (封禁到期唤醒邮件)"]
    Outbox --> Cache["afterCommit 驱逐 UserSnapshotCache<br/>& 记录 Micrometer 指标"]

    Outbox --> Relay["IdentityOutboxRelayJob (已有)"]
    Relay --> GovAudit["governance: /internal/moderation/audit<br/>(InboxGuard 幂等写 t_moderation_log)"]
    Relay --> Notif["notification: /internal/notification-events<br/>(InboxGuard 幂等写站内通知 + SSE)"]
    Relay --> Mail["mail: /internal/mails/account-notice<br/>(transactional=1 安全唤醒邮件)"]
```

**必须坚守的四条架构不变式**：
1. **并发单赢家（`updated == 1` 闸门）**：无论定时任务、多实例副本还是用户请求惰性触发并发撞车，MySQL 行锁下只有 `UPDATE ... WHERE ... <= now` 影响行数为 `1` 的那一次调用才允许写 `Outbox` 和清缓存——彻底杜绝重复审计、重复站内通知和重复发邮件。
2. **互斥状态不变量**：任何时刻用户不能同时处于「封禁中（`status=BANNED`）」和「禁言中（`muted_until != NULL`）」，且 `DISABLED` 永不参与自动解封/解禁。
3. **写事务隔离**：所有可能由 `GET` 路径或只读事务触发的惰性恢复，一律进入 `Propagation.REQUIRES_NEW` 独立写事务，绝不在 `stellar-read-pool` 执行写 SQL。
4. **门禁红线兼容**：保持 `common-api` 零框架依赖（`ApiPurityTest`）、跨服务仅依赖 `api`/`event`（`ArchitectureGateTest`）、所有 Flyway 迁移放 `content-service`（`V41+`）、无 Redis 时自动降级可跑通测试（`IdentityBootstrapSmokeTest`）。

---

### 4.2 数据库变更设计（`content-service` Flyway `V41`）

由于 5 个服务过渡期共库且由 `content-service` 统一管理迁移，需新增迁移脚本：
- **文件路径**：`backend/services/content-service/src/main/resources/db/migration/V41__user_mute_expiry_index.sql`
- **内容**：
  ```sql
  -- V41：补充禁言到期扫表索引，避免 UserPunishmentExpiryJob 全表扫描
  ALTER TABLE t_user
      ADD KEY idx_user_muted_until (muted_until) COMMENT '到期禁言扫描 / 活跃禁言统计';
  ```
- **列宽自检结论（无需改旧表列宽）**：
  - `t_moderation_log.action` 为 `VARCHAR(32)`（[V5__init_moderation.sql#L99](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V5__init_moderation.sql#L99)），`USER_AUTO_UNBAN`（15）、`USER_AUTO_UNMUTE`（16）完全够用；
  - `t_notification.type` 为 `VARCHAR(24)`（[V20__question_comments.sql#L37](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V20__question_comments.sql#L37)），`ACCOUNT_UNBANNED`（16）、`ACCOUNT_UNMUTED`（15）完全够用；
  - `t_email_outbox.template_code` 为 `VARCHAR(64)`（[V15__init_two_factor_and_sessions.sql#L36](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V15__init_two_factor_and_sessions.sql#L36)），`ACCOUNT_UNBANNED`（16）完全够用。

---

### 4.3 `identity-service` 状态机与核心到期服务改造

#### A. 修复 `UserServiceImpl.mute` 状态互斥校验
在 [UserServiceImpl.mute](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L520-L532) 获取 `target` 后、校验天数前后增加互斥校验：
1. 若 `target` 处于到期临时封禁，先视业务口径处理（或直接拦截）；
2. 若 `User.STATUS_DISABLED.equals(target.getStatus())` 或 `User.STATUS_BANNED.equals(target.getStatus())`（有效封禁中），抛出 `new BizException(ErrorCode.STATE_NOT_ALLOWED, "封禁或停用账号不可设置禁言")`（或 `ACCOUNT_DISABLED`）；
3. 更新条件建议显式加 `.eq(User::getStatus, User.STATUS_ACTIVE)` 并校验影响行数，防止并发期间被另一个管理员同时 `ban()` 或 `disable()`。

#### B. 统一到期服务 `UserPunishmentExpiryService`（或扩展 `UserBanExpiryService`）
建议保留 `UserBanExpiryService` 兼容类名或重构为 `UserPunishmentExpiryService`（以下以扩展/重命名接口语义为例）：

1. **Mapper 新增查询**（[UserMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/UserMapper.java)）：
   - 保留 `selectExpiredBanIds(LocalDateTime now, int limit)`；
   - 新增 `selectExpiredMuteIds(LocalDateTime now, int limit)`：
     ```java
     @Select("""
             SELECT id FROM t_user
             WHERE deleted = 0
               AND status = 'ACTIVE'
               AND muted_until IS NOT NULL
               AND muted_until <= #{now}
             ORDER BY id
             LIMIT #{limit}
             """)
     List<Long> selectExpiredMuteIds(@Param("now") LocalDateTime now, @Param("limit") int limit);
     ```
     > 注意：`idx_user_muted_until` 放在 `muted_until` 上，`muted_until IS NOT NULL AND muted_until <= #{now}` 可直接走范围扫描，因为正常用户绝大多数 `muted_until` 为 `NULL`，选择性极高。

2. **`expireBanIfNeeded(Long userId)`（替代原 `expireIfNeeded`）**：
   - `@Transactional(propagation = Propagation.REQUIRES_NEW)`
   - 获取统一时间 `LocalDateTime now = LocalDateTime.now(clock);`
   - 条件更新：
     ```java
     int updated = userMapper.update(null, new LambdaUpdateWrapper<User>()
             .eq(User::getId, userId)
             .eq(User::getDeleted, 0) // @TableLogic 通常已附加，显式无害
             .eq(User::getStatus, User.STATUS_BANNED)
             .isNotNull(User::getBannedUntil)
             .le(User::getBannedUntil, now)
             .set(User::getStatus, User.STATUS_ACTIVE)
             .set(User::getBannedUntil, null)
             .set(User::getMutedUntil, null) // 防御历史脏数据
             .set(User::getPunishReason, null));
     if (updated == 0) {
         return false;
     }
     ```
   - 若 `updated > 0`：
     - 同一事务写入审计 Outbox（见 4.5）；
     - 同一事务写入站内通知 Outbox + 可选账号解封唤醒邮件 Outbox（见 4.6）；
     - 提交后驱逐缓存：`userSnapshotCache.evictAfterCommit(userId)` + `userSnapshotCache.evictUsernameIndexAfterCommit()`；
     - 记录指标并返回 `true`。

3. **`expireMuteIfNeeded(Long userId)`（新增）**：
   - `@Transactional(propagation = Propagation.REQUIRES_NEW)`
   - 条件更新（**彻底解决并发覆盖 Bug**）：
     ```java
     LocalDateTime now = LocalDateTime.now(clock);
     int updated = userMapper.update(null, new LambdaUpdateWrapper<User>()
             .eq(User::getId, userId)
             .eq(User::getStatus, User.STATUS_ACTIVE)
             .isNotNull(User::getMutedUntil)
             .le(User::getMutedUntil, now)
             .set(User::getMutedUntil, null)
             .set(User::getPunishReason, null));
     if (updated == 0) {
         return false;
     }
     ```
   - 若 `updated > 0`：
     - 同一事务写入 `USER_AUTO_UNMUTE` 审计 Outbox；
     - 同一事务写入 `ACCOUNT_UNMUTED` 站内通知 Outbox；
     - 记录指标并返回 `true`。

#### C. 修复 `UserServiceImpl` 惰性路径的并发返回值 Bug
1. **`requireUserWithLazyUnban(Long userId)` 修复**：
   ```java
   private User requireUserWithLazyUnban(Long userId) {
       User user = requireUser(userId);
       LocalDateTime until = user.getBannedUntil();
       if (User.STATUS_BANNED.equals(user.getStatus())
               && until != null && !until.isAfter(LocalDateTime.now(clock))) {
           if (expiryService.expireBanIfNeeded(userId)) {
               user.setStatus(User.STATUS_ACTIVE);
               user.setBannedUntil(null);
               user.setMutedUntil(null);
               user.setPunishReason(null);
           } else {
               // 并发下可能已被管理员续期封禁或改为 DISABLED，必须重读最新状态
               user = requireUser(userId);
           }
       }
       return user;
   }
   ```
2. **`assertCanCreateContent(Long userId)` 修复**：
   ```java
   @Override
   public void assertCanCreateContent(Long userId) {
       User user = requireUserWithLazyUnban(userId);
       if (!User.STATUS_ACTIVE.equals(user.getStatus())) {
           throw new BizException(ErrorCode.ACCOUNT_DISABLED);
       }
       LocalDateTime mutedUntil = user.getMutedUntil();
       if (mutedUntil == null) {
           return;
       }
       if (!mutedUntil.isAfter(LocalDateTime.now(clock))) {
           if (expiryService.expireMuteIfNeeded(userId)) {
               return;
           }
           // 并发下可能已被管理员续期禁言或封禁，重读一次保证不误放行
           User latest = requireUser(userId);
           if (!User.STATUS_ACTIVE.equals(latest.getStatus())) {
               throw new BizException(ErrorCode.ACCOUNT_DISABLED);
           }
           mutedUntil = latest.getMutedUntil();
           if (mutedUntil == null || !mutedUntil.isAfter(LocalDateTime.now(clock))) {
               return;
           }
       }
       throw new BizException(ErrorCode.ACCOUNT_MUTED,
               "账号已被禁言至 " + mutedUntil.format(PUNISH_TIME_FORMAT) + "，期间不能发布内容");
   }
   ```

---

### 4.4 定时清扫任务改造（`UserPunishmentExpiryJob`）

参照同模块 [IdentityDataCleanupJob.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/IdentityDataCleanupJob.java) 与 [OutboxRetentionCleaner.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/outbox/OutboxRetentionCleaner.java) 的成熟模式，改造如下：

1. **配置属性化（`application.yml`）**：
   ```yaml
   stellar:
     punishment-expiry:
       enabled: ${STELLAR_PUNISHMENT_EXPIRY_ENABLED:true}
       fixed-delay-ms: ${STELLAR_PUNISHMENT_EXPIRY_INTERVAL_MS:60000} # 建议由 5 分钟缩短至 1 分钟，降低窗口滞后
       batch-size: ${STELLAR_PUNISHMENT_EXPIRY_BATCH_SIZE:500}
       max-batches: ${STELLAR_PUNISHMENT_EXPIRY_MAX_BATCHES:20}
       lock-ttl: ${STELLAR_PUNISHMENT_EXPIRY_LOCK_TTL:PT2M}
       audit-enabled: ${STELLAR_PUNISHMENT_EXPIRY_AUDIT_ENABLED:true}
       notify-enabled: ${STELLAR_PUNISHMENT_EXPIRY_NOTIFY_ENABLED:true}
       unban-email-enabled: ${STELLAR_PUNISHMENT_EXPIRY_UNBAN_EMAIL_ENABLED:true}
       system-operator-id: ${STELLAR_PUNISHMENT_EXPIRY_SYSTEM_OPERATOR_ID:0}
   ```
   > 若希望沿用 `@ConditionalOnProperty` 或开关字段控制，建议在 `sweep()` 入口判断 `properties.isEnabled()`（`IdentityBootstrapSmokeTest` 已设 `spring.task.scheduling.enabled=false`，仍会装配 Bean）。

2. **锁与降级策略（关键区分）**：
   - 通过 `ObjectProvider<RedisLeaseLock>` 获取分布式租约锁（Key：`stellar:identity:punishment-expiry:lock`）。
   - **当 `RedisLeaseLock` 存在且可用时**：尝试 `tryAcquire`；抢不到说明其他实例正在清扫，本次直接跳过；每轮批之间执行 `lease.renew()`。
   - **当 `stellar.redis.enabled=false`（`leaseLock == null`）时**：**不要像 `IdentityDataCleanupJob` 那样跳过**！单机/测试环境关闭 Redis 时仍必须正常完成到期解封/解禁；若开启 Redis 但获取锁抛异常（Redis 瞬断），可以打 WARN 后降级执行或跳过（推荐在 `DataAccess`/Redis 异常时打 WARN 后继续靠 DB 条件更新 `updated == 1` 幂等兜底，确保 Redis 抖动不会卡死全站解封）。

3. **分批循环排水与单条隔离**：
   - 对「到期封禁」与「到期禁言」分别执行 `drain(fetcher, handler, lease)`：
     - 每批查询 `LIMIT #{batchSize}`（`ORDER BY id`）；
     - 批内循环 `for (Long id : ids)` **必须包 `try { ... } catch (RuntimeException e)`**，单条失败记 WARN/指标并继续下一条；
     - **死循环防护**：由于已由 `for` 内 `try/catch` 隔离单条异常，若某条记录长期异常且仍在前 `batchSize` 内，下一轮如果按相同条件捞取会重复捞到同一批异常 ID 导致死循环！因此必须采用 **游标推进（`WHERE id > #{lastId} ... ORDER BY id LIMIT #{batchSize}`）**！每批结束更新 `lastId = ids.get(ids.size() - 1)`，读到 `ids.size() < batchSize` 或达到 `maxBatches` 即退出，达到 `maxBatches` 时打 WARN 告警；
     - 批间对 `lease` 续租（若有租约且 `renew() == false` 则中止后续批次）。

---

### 4.5 治理审计接入设计（`t_moderation_log`）

#### A. 动作常量扩展（`common-api`）
在 [ModerationAction.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java) 新增：
```java
public static final String USER_AUTO_UNBAN = "USER_AUTO_UNBAN";
public static final String USER_AUTO_UNMUTE = "USER_AUTO_UNMUTE";
```
并同步加入 `USER_ACTIONS` 列表：
- `targetTypeOf("USER_AUTO_UNBAN")` 取第一个 `_` 前缀，仍返回 `"USER"`，无需特判；
- `isValid(...)`、`resolveFilter("USER")`、`isValidFilter("USER_AUTO_UNBAN")` 自动生效。

#### B. 系统操作人（`operatorId`）适配方案

现有体系下，`t_moderation_log.operator_id` 为 `BIGINT NOT NULL`，且 [InternalModerationController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/InternalModerationController.java#L33-L36) 拒绝 `operatorId == null`。推荐采用 **“系统约定 ID = `0L` + 展示/筛选适配”**（零 DDL 迁移、向后兼容）：

1. **写入侧（`identity-service`）**：
   - 在 `UserPunishmentExpiryService` 的 `REQUIRES_NEW` 写事务内，当 `updated == 1` 且开启审计时调用 `auditRecorder.record(systemOperatorId, action, ReportTargetType.USER, userId, detail)`（默认 `systemOperatorId = 0L`，`detail` 如 `"封禁到期自动解除"` / `"禁言到期自动解除"`）。
   - 该调用通过 [FeignAuditRecorder](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/client/FeignAuditRecorder.java) 写入 `t_event_outbox`（`producer = "identity"`, `topic = "MODERATION_AUDIT"`, `aggregateKey = "audit:USER:" + userId`），与 `t_user` 状态恢复**同事务提交**。
2. **查询/展示侧（`governance-service`）**：
   - 修改 [ModerationLogServiceImpl.adminPage](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ModerationLogServiceImpl.java#L107-L115)：
     - 批量查询 `findBriefs` 时过滤掉系统操作人 ID（`0L`），避免无效 RPC；
     - 在 `ModerationLogConverter.toAdminItem` 中，当 `row.getOperatorId() != null && row.getOperatorId() == 0L` 时构造固定摘要 `new AdminReportItem.UserSummary(0L, "系统自动", null)`。
   - 修改 [AdminLogController.list](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminLogController.java#L41-L42)：将 `operatorId` 的 `@Positive` 改为 `@Min(value = 0, message = "操作人 ID 不合法")`，使管理员可以按 `operatorId=0` 筛选系统自动解除记录。

> **注（与 `ModerationLogConverter` 对比）**：若未来需要 `t_moderation_log` 与用户表彻底解耦，也可新增迁移把 `operator_id` 改为可空，但会联动修改 `InternalModerationController` 判空、`AdminLogController` 参数语义及前端 null 渲染，成本高于 `0L` 约定方案。

---

### 4.6 站内通知与邮件唤醒设计

#### A. 跨服务事件契约（`common-api`）
在 `com.stellarloft.governance.event`（或 `com.stellarloft.identity.event`，注意 [ArchitectureGateTest](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/test/java/com/stellarloft/mail/architecture/ArchitectureGateTest.java#L62-L79) 允许任意服务的 `.event` 包，且已有惩罚事件在 `governance.event`，而解除由 `identity` 发出，建议放 `com.stellarloft.identity.event.AccountPunishmentLiftedEvent`）新增纯 JDK record：
```java
package com.stellarloft.identity.event;

import java.time.LocalDateTime;

/**
 * 账号限制解除事件（目前用于封禁/禁言到期自动解除后的站内通知）。
 *
 * @param recipientId 被解除限制的用户 ID
 * @param unban       true=解封，false=解除禁言
 * @param automatic   true=到期自动解除，false=管理员手动解除
 * @param liftedAt    解除时间
 */
public record AccountPunishmentLiftedEvent(
        Long recipientId,
        boolean unban,
        boolean automatic,
        LocalDateTime liftedAt
) {
}
```
在 [NotificationEventTypes.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/notification/api/NotificationEventTypes.java) 登记：
- `public static final String ACCOUNT_UNBANNED = "ACCOUNT_UNBANNED";`（16 字符 ≤ `VARCHAR(24)`）
- `public static final String ACCOUNT_UNMUTED = "ACCOUNT_UNMUTED";`（15 字符 ≤ `VARCHAR(24)`）
- `TYPES` 映射：`Map.entry(ACCOUNT_UNBANNED, AccountPunishmentLiftedEvent.class)`、`Map.entry(ACCOUNT_UNMUTED, AccountPunishmentLiftedEvent.class)`。

#### B. `identity-service` Outbox 投递
在 `UserPunishmentExpiryService` 的 `REQUIRES_NEW` 写事务内（仅 `updated == 1` 且 `notifyEnabled=true` 时）：
- 方式 1：直接通过 `OutboxWriter.append("identity", "NOTIFICATION_EVENT", eventType, "notif:user:" + userId, event)` 写入 `t_event_outbox`（与 [NotificationEventForwarder](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/listener/NotificationEventForwarder.java) 保持同一聚合键前缀 `"notif:user:" + userId`）；
- 方式 2：发布 Spring `ApplicationEvent`，由 `NotificationEventForwarder` 的 `@EventListener`（同步加入当前事务）写 `t_event_outbox`。推荐与 `NotificationEventForwarder` 统一，保持转发出口单一。

#### C. `notification-service` 消费与偏好/摘要适配
1. **[Notification.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/entity/Notification.java)**：新增常量
   - `TYPE_ACCOUNT_UNBANNED = "ACCOUNT_UNBANNED"`
   - `TYPE_ACCOUNT_UNMUTED = "ACCOUNT_UNMUTED"`
2. **[NotificationEventProcessor.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationEventProcessor.java)**：新增 `ACCOUNT_UNBANNED` / `ACCOUNT_UNMUTED` 分支，转入 `notificationService.onAccountPunishmentLifted(e)`，再走 `push(e.recipientId(), ...)`。
3. **[NotificationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java)**：
   - **严禁调用 `findActor`**（`actorId` 为 `null` 会抛 500）。效仿 `onContentReviewed` / `onBadgeAwarded`：
     ```java
     @Override
     @Transactional
     public NotificationResponse onAccountPunishmentLifted(AccountPunishmentLiftedEvent event) {
         if (event == null || event.recipientId() == null) {
             return null;
         }
         String type = event.unban() ? Notification.TYPE_ACCOUNT_UNBANNED : Notification.TYPE_ACCOUNT_UNMUTED;
         String content = event.unban()
                 ? (event.automatic() ? "你的账号封禁已到期，现已恢复正常使用" : "你的账号已被解除封禁，现已恢复正常使用")
                 : (event.automatic() ? "你的账号禁言已到期，现已恢复发言权限" : "你的账号已被解除禁言，现已恢复发言权限");
         return persist(event.recipientId(), null, type,
                 null, null, null, null, content, false, null);
     }
     ```
   - `dedupe` 设为 `false`：多次封禁/禁言到期均应通知，不去重；幂等由 `InboxGuard`（`(consumer, event_id)`）保证。
4. **[NotificationPreferenceServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationPreferenceServiceImpl.java#L86-L108)**：确认新类型在 `categoryOf` 返回 `null`（即治理安全类通知始终开启，不受普通开关过滤）。
5. **[DigestGroupKey.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/domain/service/DigestGroupKey.java#L24-L46)**：将 `TYPE_ACCOUNT_UNBANNED`、`TYPE_ACCOUNT_UNMUTED` 归入 `PUNISHMENT`（或 `SYSTEM`；建议归入 `PUNISHMENT` 或在 `PUNISHMENT` 文案兼容为「处罚与解封」）。

#### D. 邮件唤醒通道选型（防双发与偏好拦截）

两条既有邮件链路特性对比：

| 对比维度 | 通道 A：`NotificationEmailMapper` → `/internal/mails/notifications` | 通道 B：`AccountNoticeOutbox` → `/internal/mails/account-notice` |
|---|---|---|
| `t_email_outbox.transactional` | `0`（普通通知邮件） | `1`（账号安全事务邮件） |
| 是否受 `t_email_preference.enabled` 总开关控制 | **受控制**（未主动开启总开关的用户**收不到**） | **不受控制**（已绑定邮箱即发送） |
| 是否受退信抑制（`t_email_suppression`）跳过 | 不受（`SECURITY` 不可退订） | 不受 |
| 适用场景 | 禁言到期（用户本来可登录站内看通知，或仅给开启邮件的用户发） | **封禁到期唤醒（强烈推荐）**——用户被封禁期间无法登录查看站内信 |

**推荐落地策略**：
- **禁言到期**：只发站内通知（`NotificationEmailMapper` 返回 `null` 或按需映射 `MailCategoryRef.SECURITY`），不走 `AccountNoticeOutbox`。
- **封禁到期**：
  - 站内通知照常生成（`NotificationEmailMapper.categoryOf(TYPE_ACCOUNT_UNBANNED)` 返回 **`null`**，避免与下方重复发信）；
  - 当 `unbanEmailEnabled=true` 时，在 `UserPunishmentExpiryService.expireBanIfNeeded` 内同事务调用 `accountNoticeOutbox.append(userId, "ACCOUNT_UNBANNED", now)`（前提可在 `IdentityOutboxHandler.dispatchAccountNotice` 按已有规则检查 `user != null && hasText(user.getEmail())`，并复用 `EmailDispatcher` 的 `userDirectoryMapper.findById` 跳过已注销用户）。
  - 同步在以下 4 处补齐 `ACCOUNT_UNBANNED` 模板：
    1. [IdentityOutboxHandler.java#L35-L37](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/outbox/IdentityOutboxHandler.java#L35-L37)：`ACCOUNT_NOTICE_TYPES` 加入 `"ACCOUNT_UNBANNED"`；
    2. [InternalMailController.java#L101-L145](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/controller/InternalMailController.java#L101-L145)：`sendAccountNotice` `switch` 新增 `"ACCOUNT_UNBANNED"` 分支；
    3. [AccountMailServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/AccountMailServiceImpl.java) & `AccountMailService`：新增 `sendAccountUnbannedNotice`；
    4. [MailTemplates.java](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/domain/service/MailTemplates.java)：新增 `accountUnbanned(nickname, unbannedAt, settingsUrl)`（走 `accountMail(...)` 统一安全页脚，正文说明“你的账号封禁已于 yyyy-MM-dd HH:mm（北京时间）到期并自动恢复，现可正常登录使用”）。
  - **额外注意**：手动管理员 `unban` 是否要同步发通知/审计？目前 `PunishmentServiceImpl.unban`/`unmute` 已写 `USER_UNBAN`/`USER_UNMUTE` 审计且注释刻意不发通知（见 [AccountPunishedEvent.java#L8](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/governance/event/AccountPunishedEvent.java#L8)），如果产品要求“手动解封也通知”，可通过同一个 `AccountPunishmentLiftedEvent(automatic=false)` 无缝复用。

---

### 4.7 跨模块清扫窗口期一致性补齐

即使调度间隔从 5 分钟缩短为 1 分钟，依然存在 0–60 秒的窗口期。建议一并把下列状态读取口子统一为「有效封禁」口径（`status = 'BANNED' AND (banned_until IS NULL OR banned_until > NOW())`）：

1. **`identity-service` 业务守卫统一惰性解封**：
   - [FollowServiceImpl.follow](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/FollowServiceImpl.java#L61-L70)：在持有 `FOR UPDATE` 行锁时，若发现 `target` 为到期临时封禁，可调用 `UserBanExpiryService.expireBanIfNeeded(followeeId)`（`REQUIRES_NEW` 前需注意：**切勿在已持有 `t_user` 行锁的事务内对同一 `userId` 开 `REQUIRES_NEW` 更新同一行，会锁等待死锁！** 正确做法：先在事务外或加锁前调 `userService.requireActiveUser(followeeId)` 完成惰性解封，或者加锁后在当前事务内用条件判断放行并异步/交由定时任务清理，不要在持锁期间 `REQUIRES_NEW` 更新同一行！）。
   - [AccountPasswordServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountPasswordServiceImpl.java)（`forgot` / `getResetInfo` / `reset`）、[AccountSecurityServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountSecurityServiceImpl.java)（`getEmailConfirm` / `confirmEmail`）、[AccountDeletionServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountDeletionServiceImpl.java)（`confirmInfo` / `confirm`）、[UserServiceImpl.getMyDetail](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L156)：统一改用 `requireUserWithLazyUnban`（注意 `AccountDeletionServiceImpl.confirm` 与 `AccountSecurityServiceImpl.confirmEmail` 持有 `FOR UPDATE` 锁前先做惰性解封，或加锁后在同事务校验）。
2. **`identity-service` 列表/索引查询对齐实时口径**：
   - [UserServiceImpl.findActiveUserIdsByUsernames](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L781-L784)：允许 `status = 'ACTIVE'` 或 `(status = 'BANNED' AND banned_until IS NOT NULL AND banned_until <= now)`。
   - [LeaderboardServiceImpl.countBoard](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/LeaderboardServiceImpl.java#L85-L94) & [LeaderboardMapper.acceptedTop](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/LeaderboardMapper.java#L34)：由 `status <> 'BANNED'` 改为 `(status <> 'BANNED' OR (banned_until IS NOT NULL AND banned_until <= NOW()))`（同时注意如果原意也要排除 `DISABLED`，可顺便确认产品口径）。
   - [UserServiceImpl.adminPage](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L454-L473)：查询 `status=BANNED` 时增加 `(banned_until IS NULL OR banned_until > now)` 过滤；查询 `status=ACTIVE` 时合并 `(status = 'ACTIVE' OR (status = 'BANNED' AND banned_until IS NOT NULL AND banned_until <= now))`；转换 `AdminUserItem` 时对内存中的过期字段做展示归一化（不返回已过期的 `bannedUntil`/`mutedUntil` 与旧 `punishReason`）。
3. **`content-service` 内容作者可见性对齐实时口径**：
   - [ContentVisibility.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/ContentVisibility.java#L20-L33) 将 `RESTRICTED_AUTHOR_STATUSES` 升级为完整谓词常量：
     - 无别名版：`NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id AND (u.status = 'DISABLED' OR (u.status = 'BANNED' AND (u.banned_until IS NULL OR u.banned_until > NOW()))))`
     - `p` / `qn` / `a` 别名版同口径升级。
   - 同步更新 [SearchMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java)、[RecommendationMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/RecommendationMapper.java)、[FavoritePostQueryMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/FavoritePostQueryMapper.java)、[AnswerServiceImpl.applyPublicAuthorVisibility](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L652-L667)。
   - 严格保持 `ContentVisibility` 字段为**编译期常量**，以满足 `@Select` 注解限制。

---

## 五、分阶段实施路线与验收清单

### 5.1 实施顺序建议

| 阶段 | 优先级 | 改造内容 | 涉及模块 |
|---|---|---|---|
| **Phase 1：安全止血与禁言清扫补齐** | **P0** | 1. 修复 `requireUserWithLazyUnban` 未判断返回值 bug<br>2. 修复 `assertCanCreateContent` 无条件 `UPDATE` 覆盖漏洞<br>3. 修复 `UserServiceImpl.mute()` 缺 `BANNED`/`DISABLED` 互斥校验<br>4. 新增 `V41__user_mute_expiry_index.sql`<br>5. 抽离/扩展 `UserPunishmentExpiryService`（`expireBanIfNeeded` + `expireMuteIfNeeded`，`REQUIRES_NEW` + 条件更新 + `Clock`）<br>6. 升级 `UserBanExpiryJob` → `UserPunishmentExpiryJob`（同时扫描封禁+禁言、`id > lastId` 循环排水、`RedisLeaseLock`+无 Redis 降级、单条异常隔离、配置化参数） | `content-service`（仅迁移脚本）、`identity-service` |
| **Phase 2：审计与通知/邮件闭环** | **P1** | 1. `ModerationAction` 新增 `USER_AUTO_UNBAN` / `USER_AUTO_UNMUTE`<br>2. `AdminLogController` 放宽 `@Min(0)` + `ModerationLogServiceImpl` / `ModerationLogConverter` 适配系统操作人 `0L`（"系统自动"）<br>3. `UserPunishmentExpiryService` 在 `updated == 1` 时同事务写入 `MODERATION_AUDIT` Outbox<br>4. 新增 `AccountPunishmentLiftedEvent`、`NotificationEventTypes` 登记 `ACCOUNT_UNBANNED`/`ACCOUNT_UNMUTED`<br>5. `notification-service` 消费（绕过 `findActor`、`NotificationPreferenceServiceImpl`、`DigestGroupKey`、`NotificationEmailMapper` 返回 `null`）<br>6. `AccountNoticeOutbox` + `IdentityOutboxHandler` + `mail-service` 增加 `ACCOUNT_UNBANNED` 事务性唤醒邮件（受 `unbanEmailEnabled` 控制） | `common-api`、`identity-service`、`governance-service`、`notification-service`、`mail-service` |
| **Phase 3：全站窗口期口径统一与收尾** | **P2** | 1. `ContentVisibility` / `SearchMapper` / `RecommendationMapper` / `FavoritePostQueryMapper` / `AnswerServiceImpl` 统一有效封禁过滤（排除已到期 `banned_until <= NOW()`）<br>2. `Leaderboard*`、`findActiveUserIdsByUsernames`、`adminPage`、`FollowServiceImpl`（注意锁顺序，先外置解封再锁表！）、`AccountPasswordServiceImpl`、`AccountSecurityServiceImpl`、`AccountDeletionServiceImpl` 同步口径<br>3. 补充 Micrometer 指标（`stellar.punishment.expiry.count{type=ban|mute}`、`stellar.punishment.expiry.errors`）<br>4. 更新 `User.java` / `UserFacade.java` / `backend/README.md` 过时注释 | `identity-service`、`content-service`、`backend/README.md` |

---

### 5.2 关键踩坑警告（开发自查）

1. **禁止在持锁事务内对同一 `userId` 开 `REQUIRES_NEW`**：如 `FollowServiceImpl.follow` 持有 `FOR UPDATE` 行锁时，若调 `REQUIRES_NEW` 更新同一行 `t_user` 会立刻自锁超时。必须先惰性解封再加行锁，或在同一事务内更新。
2. **`EmailDispatcher` 与 `AccountMailServiceImpl` 注销过滤**：`UserMapper.anonymizeForDeletion` 已清空 `banned_until`、`muted_until`、`punish_reason`、`email` 且逻辑删除 `deleted=1`，但若邮件入队与注销并发发生，`EmailDispatcher` 会在发信前复查 `userDirectoryMapper.findById(row.getUserId())` 并标 `USER_DELETED` 跳过，不会向已注销用户发信。
3. **测试 H2 方言兼容**：`UserBanExpiryJob` / `UserMapper` 在 H2 `MODE=MySQL` 下跑集成测试时，确保 SQL 中不使用 H2 不兼容语法；`V41` 索引语句使用标准 `ALTER TABLE t_user ADD KEY ...`。
4. **不要破坏既有单元测试与门禁**：
   - `ArchitectureGateTest`（`mail-service` 中运行全仓扫描）：新类按 `controller`/`service/impl`/`map`/`converter` 分包；跨服务只引用 `api`/`event`。
   - `ApiPurityTest`：`AccountPunishmentLiftedEvent`、`ModerationAction`、`NotificationEventTypes` 禁止引入任何 Spring/Lombok/Jackson 注解。
   - `IdentityBootstrapSmokeTest`：注意在 `UserBanExpiryJob` / `UserPunishmentExpiryJob` 中通过 `ObjectProvider<RedisLeaseLock>` 和 `ObjectProvider<AuditRecorder>`（或确保 SmokeTest 已有 `AuditRecorder` Bean）保证 `stellar.redis.enabled=false` 时容器正常启动。

---

### 5.3 验证与测试用例清单

完成代码修改后，至少应补充并跑通以下测试，最终执行 `.\mvnw.cmd -B clean verify` 全绿：

| 模块 | 建议新增/更新测试类 | 核心验证点 |
|---|---|---|
| `common-api` | `ApiPurityTest`（现有）+ `ModerationActionTest` | `USER_AUTO_UNBAN`/`USER_AUTO_UNMUTE` 归属 `USER_ACTIONS`、`targetTypeOf` 返回 `"USER"`、`NotificationEventTypes` 映射 |
| `identity-service` | `UserPunishmentExpiryServiceTest`（扩展原 `UserBanExpiryServiceTest`） | 1. 封禁/禁言到期返回 `true`、写入审计与通知（及封禁邮件）Outbox、驱逐缓存<br>2. 未到期/永久封禁/`DISABLED` 返回 `false`、**不写 Outbox**、不驱逐缓存<br>3. 验证 `REQUIRES_NEW` 注解（读写分离安全） |
| `identity-service` | `UserPunishmentExpiryJobTest`（新增） | 1. 多批游标排水（`batchSize=2` 扫 5 条分 3 轮完成且不遗漏）<br>2. 达到 `maxBatches` 截断并结束<br>3. 单条异常不中断同批后续 ID<br>4. 有 `RedisLeaseLock` 时抢锁/续租/互斥跳过；`leaseLock==null`（Redis 关闭）仍执行 |
| `identity-service` | `UserServiceImplPunishmentExpiryTest`（新增/扩展 `UserServiceImplBanTest`） | 1. 并发重封时 `expireBanIfNeeded` 返回 `false` → `requireUserWithLazyUnban` 重读数据库且**不放行**<br>2. `assertCanCreateContent` 在管理员刚重设禁言时 `expireMuteIfNeeded` 返回 `false` → 重读后仍抛 `ACCOUNT_MUTED`<br>3. `mute()` 对 `BANNED`/`DISABLED` 用户抛业务异常 |
| `identity-service` | `UserMapperExpirySqlTest`（H2 MySQL 模式，新增） | 验证 `selectExpiredBanIds` 与 `selectExpiredMuteIds` 在 `deleted=1`、永久封禁、`DISABLED`、未到期、刚好到期、游标 `id > lastId` 下的精准筛选 |
| `governance-service` | `ModerationLogServiceImplTest` / `AdminLogControllerTest` | 1. `operatorId=0L` 返回 `"系统自动"` 且不调用 `UserFacade.findBriefs`<br>2. `GET /api/admin/logs?operatorId=0` 不再被 `@Positive` 拒绝 |
| `notification-service` | `NotificationEventProcessorTest` / `NotificationServiceImplTest` | `ACCOUNT_UNBANNED` / `ACCOUNT_UNMUTED` 消费成功（`actorId=null` 不抛异常）、幂等、不受普通偏好关闭影响、`NotificationEmailMapper` 返回口径正确 |
| `mail-service` | `MailTemplatesTest` / `AccountMailServiceImplTest` | `ACCOUNT_UNBANNED` 模板渲染转义、`InternalMailController` 入队成功 |
| `content-service` | `ContentVisibilitySqlTest`（扩展） | H2 验证作者 `status='BANNED'` 且 `banned_until <= NOW()` 时，帖子/问题/回答/评论对他人立即恢复可见；永久封禁、`banned_until > NOW()`、`DISABLED` 仍不可见 |
