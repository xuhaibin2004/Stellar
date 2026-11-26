# New Stellar（繁星阁）“全局屏蔽（Block）拦截扩域”实现现状探索与补充实现设计文档

> **探索基准**：基于工作区当前源码（`backend/common/*`、`backend/gateway`、`backend/services/{identity,governance,content,notification,mail}-service` 及 Flyway `V1–V41` 迁移脚本）静态梳理与交叉核对。  
> **核心结论**：与早期 [backend_audit_report.md](file:///D:/项目/Project/New%20Stellar/backend_audit_report.md#L137)「目前仅拦截私信」的基线相比，当前代码库**已并非只拦私信**——后续轮次已补充了**站内通知总闸的双向屏蔽过滤**（包含关注、回复、点赞、收藏、赞同、`@提及` 等，进而同步阻断 SSE 与邮件镜像）、**`@提及` 解析阶段的单向上游预筛**，以及**推荐帖子流的单向 Author 过滤**。  
> 但「全局屏蔽（Block）拦截扩域」整体仍处于 **「通信通知半闭环、社交关系/内容互动/搜索主页全面缺失」** 的半成品状态：关注链路无拦截且拉黑不自动双向取关、12 处内容互动写入口完全裸奔、个人主页及其衍生接口未对被拉黑方做隔离、全站搜索/内容读路径基本不过滤、`@提及` 预筛仅查单向且存在治理类通知被用户拉黑误吞的风险，且全链路缺乏屏蔽关系缓存与并发限流防护。

---

## 一、现状盘点与差距全景矩阵

### 1.1 各业务域实现现状对照表

| 业务域 / 触点 | 当前状态 | 实际行为与屏蔽方向 | 关键代码定位 |
|---|---|---|---|
| **拉黑管理 API / 底层表** | ✅ 已实现（缺上限与缓存） | 单向落库 `(blocker_id, blocked_id)`；重复拉黑/解除均幂等；注销时双向物理清理；无屏蔽人数上限与缓存 | [BlockServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BlockServiceImpl.java#L41-L149)<br>[V8__init_message.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V8__init_message.sql#L16-L27) |
| **私信发送 / 发起会话** | ✅ **已完整拦截** | 发送前在事务外双向校验（先 `peer->me` 拒收，再 `me->peer` 已拉黑），均返回 `409/20005`；**fail-closed**；历史会话仍可读/标已读/举报 | [MessageServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L220-L221,L317-L324)<br>[BlockFeignFacade.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/client/BlockFeignFacade.java#L28-L56) |
| **站内通知落库 / SSE / 邮件** | ⚠️ **社交已双向拦，但误伤治理通知** | `NotificationServiceImpl.persist` 对所有 `actorId != null` 的通知双向查 `findBlockedPairs`（fail-closed）；拦截所有社交通知（含关注/`@提及`/赞/评/回答）及衍生邮件推送；**缺陷**：带 `actorId` 的治理通知未豁免 | [NotificationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L500-L511) |
| **`@提及` 上游解析与事件** | ⚠️ **仅单向预筛且 fail-open** | 解析出 `@username` 后仅查询 `(recipientId, actorId)`（对方拉黑我），**未查 `(actorId, recipientId)`（我拉黑对方）**；RPC 失败降级放行（依赖下游 `notification` 兜底，但会产生无效 Outbox） | [MentionServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/MentionServiceImpl.java#L105-L122) |
| **关注（Follow）与粉丝流** | ❌ **完全未拦截** | A 拉黑 B 后，B 仍可关注 A（写 `t_user_follow`、加 `follower_count`、触发徽章）；仅 `FOLLOW_USER` 通知被下游静默丢弃；拉黑时**不自动双向解除既有关注** | [FollowServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/FollowServiceImpl.java#L56-L106) |
| **个人主页与衍生接口** | ❌ **未拦截（仅单向标记）** | `GET /api/users/{id}` 仅返回 `blocked = isBlocked(viewerId, userId)` 布尔；被拉黑方可正常访问对方主页、粉丝/关注列表、用户名反查、声望明细、徽章墙及 TA 的帖/问列表 | [UserServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L167-L174)<br>[UserController.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/UserController.java#L108-L121) |
| **推荐流 & 相关推荐** | ⚠️ **仅推荐流单向过滤** | `recommendedPosts` 通过 `RecommendationMapper.findBlockedIds` 排除「我拉黑的人」，**未排除拉黑我的人**（被拉黑者仍被推荐受害者新作）；`relatedPosts` 完全不过滤 | [RecommendationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/RecommendationServiceImpl.java#L85-L92,L119-L136) |
| **全站搜索与联想** | ❌ **完全未过滤** | `SearchController` 三个接口均未获取 `viewerId`，`SearchMapper` 仅排除 `BANNED`/`DISABLED` 用户，不过滤拉黑用户及其帖子/问题/回答 | [SearchController.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/SearchController.java#L36-L76)<br>[SearchMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L43-L384) |
| **内容列表 / 详情 / 评论读** | ❌ **完全未过滤** | 帖子/问题/回答列表与详情、三类评论列表与回复、我的收藏夹均仅通过 `ContentVisibility` 排除 `BANNED`/`DISABLED` 作者，不过滤拉黑 | [ContentVisibility.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/ContentVisibility.java#L18-L58)<br>[FavoritePostQueryMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/FavoritePostQueryMapper.java#L23-L29) |
| **内容互动写（防骚扰）** | ❌ **12 处入口全未拦截** | 帖子评论/回复、写回答/驳回重提、问题评论/回复、回答评论/回复、采纳回答、点赞、收藏、回答投票（含点踩）、三类评论投票（含点踩）全部未校验 `t_user_block` | [CommentServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentServiceImpl.java#L91-L153)、[AnswerVoteCmdExe.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/answer/command/AnswerVoteCmdExe.java#L87-L141) 等 |
| **举报与平台治理** | ✅ 正常放行（符合预期） | 举报人无论与目标作者是否存在屏蔽关系，均可正常投诉 `POST` / `QUESTION` / `ANSWER` / `COMMENT` / `USER` / `MESSAGE` 等目标（须保持） | [ReportServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReportServiceImpl.java#L77-L123) |

---

### 1.2 已实现链路详述

1. **身份域基础设施**：
   - 表结构在 [V8__init_message.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V8__init_message.sql#L16-L27)：`t_user_block(id, blocker_id, blocked_id, created_at)`，含唯一键 `uk_blocker_blocked(blocker_id, blocked_id)` 与反向索引 `KEY idx_blocked(blocked_id)`。
   - 用户接口 [BlockController.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/BlockController.java#L42-L67)：`POST /api/users/{id}/block`、`DELETE /api/users/{id}/block`、`GET /api/users/me/blocks`。
   - 内部接口 [InternalUserController.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/InternalUserController.java#L54-L64)：`GET /internal/users/blocks/check`、`POST /internal/users/blocks/batch`，受 `X-Internal-Token` 保护。
   - 账号注销清理 [BlockCleanupParticipant.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/BlockCleanupParticipant.java#L30-L35)（`order=60`）：双向物理删除该用户的屏蔽关系。

2. **私信发送拦截**：
   - [MessageServiceImpl.validateSend](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L213-L227) 在进入 `TransactionTemplate` 之前调用 `assertNotBlocked(senderId, receiverId)`，先查 `blockService.isBlocked(peerId, meId)`（抛出 `409/20005` `"对方已拒收你的私信"`），再查 `blockService.isBlocked(meId, peerId)`（抛出 `409/20005` `"你已拉黑对方，请先解除"`）。
   - 下游使用 [BlockFeignFacade.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/client/BlockFeignFacade.java#L28-L91)，采用 **fail-closed** 策略（仅对 `null` 游客短路返回 `false`，远端不可用一律抛 `50000`）。

3. **通知中心总闸与 `@提及` 预筛**：
   - [NotificationServiceImpl.persist](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L500-L511) 在落库前对所有 `actorId != null` 的通知一次性查询 `(recipientId, actorId)` 与 `(actorId, recipientId)` 两对，任一存在即 `return null`，使落库、SSE 推送（`NotificationEventProcessor` / `NotificationEventListener`）、邮件镜像（`NotificationMailClient`）与后续摘要均不触发。
   - [MentionServiceImpl.dispatch](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/MentionServiceImpl.java#L105-L122) 在发布 `MentionEvent` 前先批量查询 `new BlockPair(recipientId, actorId)`。

4. **个性化推荐流单向排除**：
   - [RecommendationServiceImpl.computeRecommendedPosts](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/RecommendationServiceImpl.java#L85-L92) 通过 [RecommendationMapper.findBlockedIds](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/RecommendationMapper.java#L58-L63,L140-L142) 直查 `t_user_block WHERE blocker_id = #{userId}` 并将结果拼入候选 SQL 的 `p.author_id NOT IN (...)`。

---

### 1.3 详细差距与既有缺陷清单（10 项）

1. **【P0】关注域未拦截且未自动双向取关（产生「幽灵粉丝」）**：
   - [FollowServiceImpl.follow](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/FollowServiceImpl.java#L56-L106) 未检查 `BlockService`。B 被 A 拉黑后仍可关注 A，写入 `t_user_follow` 并递增 `follower_count` / `following_count`、触发 `BadgeEvaluationEvent`（`FOLLOWERS_10` 徽章）；仅 `UserFollowedEvent` 通知被下游吞掉。
   - [BlockServiceImpl.block](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BlockServiceImpl.java#L48-L70) 未解除双方既有的双向关注关系，导致 `t_user_follow` 与 `UserSnapshotCache` 的 `followees` 列表中仍保留对方，且关注流（`following=true`）继续展示对方动态。

2. **【P0】12 处内容互动写入口完全未拦截，允许持续骚扰与恶意踩/刷数**：
   - 被拉黑者或发起拉黑者仍可直接对目标内容执行以下写操作：
     - 帖子评论 / 回复（[CommentServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentServiceImpl.java#L91-L153)）
     - 问题写回答（[AnswerServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L113-L163)）及驳回后重新提交（[AnswerServiceImpl.update](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L186-L231)）
     - 问题评论 / 回复（[QuestionCommentServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionCommentServiceImpl.java#L94-L155)）
     - 回答评论 / 回复（[AnswerCommentServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerCommentServiceImpl.java#L96-L158)）
     - 帖子点赞（[InteractionServiceImpl.like](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/InteractionServiceImpl.java#L57-L79)）与收藏（[InteractionServiceImpl.favorite](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/InteractionServiceImpl.java#L104-L124)）
     - 回答赞同 / 反对（[AnswerVoteCmdExe.execute](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/answer/command/AnswerVoteCmdExe.java#L87-L110)）
     - 三类评论赞同 / 反对（[CommentVoteServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentVoteServiceImpl.java#L68-L121)、[AnswerCommentVoteCmdExe.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/answer/command/AnswerCommentVoteCmdExe.java#L78-L100)、[QuestionCommentVoteServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionCommentVoteServiceImpl.java#L68-L121)）
     - 提问者采纳被屏蔽者回答（[AnswerServiceImpl.accept](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L282-L335)）
   - 上述操作中即使通知被下游丢弃，**评论文本仍直接留在对方帖子/回答下造成可视骚扰**，**恶意点踩（Downvote）仍直接拉低对方得分排序**，且**写回答/点赞/收藏仍直接修改对方计数与声望**。

3. **【P0】`NotificationServiceImpl.persist` 误拦治理类系统/版主通知（既有隐藏 Bug）**：
   - [NotificationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L245-L268,L349-L358,L500-L511)：`onReportResolved`（`REPORT_RESULT`）、`onContentModerated`（`CONTENT_MODERATED`）和 `onAccountPunished`（`ACCOUNT_PUNISHED`）均将版主/管理员作为非空 `actorId` 传入 `persist()`（而 `onContentReviewed` 与 `onAccountPunishmentLifted` 传入 `actorId = null`）。
   - 由于 `persist()` 在偏好放行后对所有 `actorId != null` 无差别检查双向屏蔽，若用户预先拉黑了某个版主（或版主拉黑了该用户），其举报结果、删帖处置与封禁通知会被直接丢弃（连带 `MailCategoryRef.SECURITY` 邮件一起丢失）。

4. **【P0】`MentionServiceImpl` 单向过滤与 `UserFeignFacade.findBlockedPairs` fail-open 隐患**：
   - [MentionServiceImpl.java#L107-L115](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/MentionServiceImpl.java#L107-L115) 只构造了 `(recipientId, actorId)`，若作者自己拉黑了 `@` 对象，`MentionEvent` 仍写入 `content` 的 `t_event_outbox` 并跨服务 HTTP 调用到 `notification-service` 后才被丢弃（浪费 Outbox 与 RPC，且 [MentionServiceImplTest.java#L48](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/test/java/com/stellarloft/content/service/impl/MentionServiceImplTest.java#L45-L50) 把该单向语义写成了断言）。
   - 更致命的复用陷阱：[UserFeignFacade.findBlockedPairs](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/client/UserFeignFacade.java#L97-L103) 当前使用 `readOr(..., Set.of())`（**fail-open**）。若内容互动写守卫直接复用这个方法，一旦 `identity-service` 瞬时超时或不可用，所有拉黑拦截将当场失效！

5. **【P1】个人主页与用户衍生公开接口无反拉黑隔离**：
   - [UserServiceImpl.getPublicProfile](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L167-L174) 仅判断查看者是否拉黑对方（`blocked`）；反向拉黑时查看者仍可看到对方完整档案、技术栈、声望等级、计数。
   - 衍生入口同步裸奔：`GET /api/users/by-username/{username}`（未传 `viewerId`，允许 `@` 用户名反查 ID）、`GET /api/users/{id}/followers`、`GET /api/users/{id}/following`、`GET /api/users/{id}/reputation`、`GET /api/badges?userId={id}`、以及 `GET /api/posts?authorId={id}`、`GET /api/questions?authorId={id}`。

6. **【P1】全站搜索 / 联想 / 相关推荐 / 公开内容与评论列表读隔离缺失**：
   - [SearchController](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/SearchController.java#L36-L76) 未提取 `currentUser`，`SearchServiceImpl` 与 `SearchMapper` 对 `post` / `question` / `answer` / `user` 搜索及联想无拉黑排除。
   - `RecommendationServiceImpl` 存在三处不一致：① 仅排除单向 `blocker_id = viewerId`；② `relatedPosts` 完全不过滤；③ `RecommendationMapper.findBlockedIds` 直接跨越服务边界直读 `t_user_block`，且 SQL 用 `NOT IN (...)` 无条数封顶（另外 [backend/README.md#L595](file:///D:/项目/Project/New%20Stellar/backend/README.md#L595) 记载推荐流有 `rec:feed` 缓存，但当前 `RecommendationServiceImpl` 源码实际未注入 `JsonCache`）。
   - `PostServiceImpl.pagePublished/getDetail`、`QuestionServiceImpl.pagePublished/getDetail`、`AnswerServiceImpl.pageByQuestionForViewer`、三类 `CommentServiceImpl.pageRootComments/pageReplies/loadReplies`、`FavoritePostQueryMapper.selectFavoritePostIds` 均未排除屏蔽关系。

7. **【P1】无拉黑缓存、`findBlockedPairs` 查询无上限、无人数上限与频控**：
   - 扩域后，每次发评/投票/点赞/浏览列表都要查拉黑关系。当前 [CachingUserFacade.findBlockedPairs](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/client/CachingUserFacade.java#L85-L87) 未做任何缓存；每次调用均打到 `identity-service` 并直接 `SELECT t_user_block`。
   - [BlockServiceImpl.findBlockedPairs](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BlockServiceImpl.java#L111-L121) 构造动态 `OR` 链无批次上限，入参过大时易引发 SQL 编译/解析退化；[BlockServiceImpl.block](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BlockServiceImpl.java#L48-L70) 无单用户拉黑人数上限（对照 `t_user_follow` 有 `MAX_FOLLOWING = 500`）也无滑动窗口频控。

8. **【P1】读写分离场景下刚拉黑立刻拦截的潜在主从延迟风险**：
   - [ReadWriteDataSourceConfiguration.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/ReadWriteDataSourceConfiguration.java#L78-L92) 将所有无事务 HTTP `GET` 请求路由至 `stellar-read-pool`（只读从库）。
   - `POST /api/users/{id}/block` 写主库后，紧接着的 `GET /api/users/{id}` 或 `GET /internal/users/blocks/check` 若直查只读从库，在复制延迟窗口内可能出现「已提示拉黑成功，但刷新个人主页或刚发请求时仍未生效」的问题（尤其 `MessageServiceImpl` 调的是 `GET /internal/users/blocks/check`）。

9. **【P2】历史存量未同步（历史互关 + 历史通知/会话可读性口径缺失）**：
   - 扩展上线前数据库中可能已存在「既拉黑又互关」的 `t_user_block ∩ t_user_follow` 存量数据；若无一次性清理与计数校准 SQL，旧关注关系在扩域后仍残留。
   - 对拉黑前已产生的未读通知（`t_notification`、`t_notification_digest`）与未读角标未定义统一处理策略。

10. **【P2】文档注释、网关矩阵测试滞后及测试覆盖不足**：
    - [BlockController.java#L41](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/BlockController.java#L41)、[BlockService.java#L12](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/BlockService.java#L12)、[UserBlock.java#L13-L14](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/entity/UserBlock.java#L13-L14)、[V8__init_message.sql#L15,L27](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V8__init_message.sql#L15) 均仍硬编码「只拦私信；不影响关注、点赞等公开互动」。
    - [GatewayCorsDedupeAndPathMatrixTest.java#L71](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayCorsDedupeAndPathMatrixTest.java#L71) 路径断言写的是 `/api/users/me/blocked`，与 `BlockController` 实际路由 `/api/users/me/blocks` 不符。
    - [BlockServiceImplTest.java](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/test/java/com/stellarloft/identity/service/impl/BlockServiceImplTest.java) 仅有 2 个 Mock 用例，未覆盖 `block`/`unblock`/`pageBlocked`/自动取关/并发。

---

## 二、目标产品语义与核心业务规则

### 2.1 设计原则

1. **所有「社交互动写路径」一律采用「双向拦截（Bidirectional Block）」**  
   只要 `(A -> B)` 或 `(B -> A)` 任一方向存在拉黑记录，**双方均不得**向对方发起私信、关注、内容评论/回复、回答对方问题、对对方内容点赞/收藏/投票、`@提及` 通知或采纳操作。  
   *原因*：避免出现「单向霸凌漏洞（Block-and-Snipe）」——若仅拦截被拉黑方 B，则 A 可以在拉黑 B 后去 B 的帖子/回答下恶意评论、点踩，而 B 完全无法回复或反制。
2. **「不可逆 / 自我整理」写操作一律允许（防状态卡死）**  
   拉黑关系成立后，已存在的历史交互回收动作（`unfollow`、`unlike`、`unfavorite`、`cancelUpvote`、`cancelDownvote`、删除自己的评论/回答）必须保持可用，不得因双方互拉黑导致用户无法撤回历史赞/踩/关注。
3. **「读路径隔离」按公开性与上下文复杂度分层，且必须诚实面对匿名游客边界**  
   - 本站核心内容与主页（`/api/users/{id}`、`/api/posts/**`、`/api/questions/**`、`/api/search/**`）均为 `permitAll`（允许游客 `viewerId = null` 匿名访问）。
   - 因此 **拉黑读隔离的目标是「登录态下的防骚扰体验与可见性隔离」**，而非“绝对防窥密”（被拉黑方登出后作为游客访问公开互联网内容属于开放社区的固有属性，不应在文档中伪造保密保证）。
4. **「平台治理与安全通道」绝对豁免**  
   举报（`ReportServiceImpl`）、审核队列（`ReviewController`）、后台处置（`Admin*Controller`）及治理/安全通知不得受用户私人拉黑关系阻断。

---

### 2.2 全域规则矩阵表（假设 `A` 拉黑了 `B`）

| 交互场景 | 操作方 `A`（发起方）视角/行为 | 操作方 `B`（被拉黑方）视角/行为 | 错误码 / 处理方式 | 说明与依据 |
|---|---|---|---|---|
| **拉黑 / 解除拉黑** | 允许 `block(A,B)` / `unblock(A,B)` / 查 `/me/blocks` | 不感知对方 `/me/blocks`，若反向 `block(B,A)` 允许独立建立各自屏蔽记录 | 200 OK（幂等） | 互拉黑时双方各自维护一条 `t_user_block` 记录，解除单向只删自己那条 |
| **发起 / 发送私信** | ❌ 拦截：`409/20005`「你已拉黑对方，请先解除」 | ❌ 拦截：`409/20005`「对方已拒收你的私信」 | 维持 `MessageServiceImpl` 既有口径 | 优先校验 `peer -> me` 拒收，其次 `me -> peer` |
| **历史会话读 / 标已读** | ✅ 可查看历史记录、标记已读、举报单条私信 | ✅ 可查看历史记录、标记已读、举报单条私信 | 200 OK | 保留举证与已读清零能力 |
| **关注（`POST /follow`）** | ❌ 拦截：`409/20005`「你已拉黑对方，请先解除」 | ❌ 拦截：`409/20005`「无法关注该用户，对方已限制互动」 | 409 (`STATE_NOT_ALLOWED`) | 不产生 `t_user_follow`、不增计数、不触发徽章 |
| **拉黑时既有关注处理** | ✅ 自动双向删除 `(A->B)` 与 `(B->A)`，回扣粉丝/关注数并清缓存 | 同步取消对 A 的关注且不发通知 | `block()` 同事务完成 | 从根本上消除关注流与推荐使用 `listFolloweeIds` 残留 |
| **取消关注（`DELETE /follow`）** | ✅ 允许（幂等清理残余） | ✅ 允许（幂等清理残余） | 200 OK | 防止极端历史数据卡死配额 |
| **`@提及` 解析与通知** | 正文允许保留 `@B` 文本，**不发 `MentionEvent`** | 正文允许保留 `@A` 文本，**不发 `MentionEvent`** | 静默过滤接收者 | 编辑/正文文本不做硬拒绝（`@username` 可能是纯文本或后续才拉黑）；**`/api/search/suggest` 搜索联想过滤掉互黑用户**，从 UI 端阻止 `@` 自动补全 |
| **站内通知 / 邮件 / 摘要** | 社交互动通知（评/赞/藏/投票/答/采纳/关注/`@`）双向**不落库** | 同左 | 静默不落库 | **治理通知（`REPORT_RESULT`/`CONTENT_MODERATED`/`ACCOUNT_PUNISHED`/`CONTENT_REVIEWED`/`ACCOUNT_UNBANNED`/`ACCOUNT_UNMUTED`/`BADGE_EARNED`/`SYSTEM`）必须豁免** |
| **个人主页（`/api/users/{id}`）** | **建议展示屏蔽状态壳页（方案 α）**：保留基础昵称/头像 + `blocked=true` 方便 A 直接在主页点「解除拉黑」，隐藏简介/统计/内容/动态或由前端提示「你已屏蔽该用户」 | **拦截/受限展示（方案 α）**：对被拉黑方 B 返回 `403/10004` 或 `404/20004`（推荐 **`403/10004` 或特定提示「对方已设置权限/无法查看该主页」**，参见 4.1.4 节对比）；`by-username` 同理受限 | 见 4.1.4 节对比 | 确保 A 自己能在对方主页解除屏蔽，同时防止 B 通过接口直调 A 的公开主页、声望流与粉丝列表继续窥探动态 |
| **粉丝 / 关注 / 声望 / 徽章墙** | 对屏蔽列表外人查看自己时隐藏被拉黑者？列表分页过滤互黑用户；看 B 的衍生 Tab 受限 | 查看 A 的 `/followers`、`/following`、`/reputation`、`/badges?userId=A` 返回受限/403；看第三方列表中自动过滤互黑用户条目 | SQL 排除或拦截 | 注意 `/api/users/*/reputation` 暴露活跃目标 ID 与时间戳，属于重点防骚扰跟踪路径 |
| **全站搜索与联想（`/api/search/**`）** | 不出现 `B` 及 `B` 发布的帖子/问题/回答（含 `counts` 统计扣减） | 不出现 `A` 及 `A` 发布的帖子/问题/回答（建议双向隔离：防止被拉黑者继续在站内搜受害者新作进行骚扰） | SQL 过滤 | 含 `overview`、`search/{type}`、`suggest` 全部接入 `viewerId` |
| **个性化推荐与相关推荐** | 推荐流与相关推荐排除互黑作者 | 推荐流与相关推荐排除互黑作者 | SQL 过滤 | 修复当前仅单向过滤 `blocker_id=viewerId` 及 `relatedPosts` 裸奔问题 |
| **内容列表（`/api/posts`, `/api/questions`）** | 若指定 `authorId=B` 返回空页（或互黑隐藏）；全站列表中排除互黑作者 | 若指定 `authorId=A` 返回空页；全站列表中排除互黑作者 | SQL 排除 | 确保分页总数 `total` 与当页条数严格自洽 |
| **内容详情与评论区读取** | 帖子/问题直接访问若作者与查看者互黑：详情仍可访问（或仅在列表/推荐/搜索隐藏，参见 4.2.4 讨论）；**三类评论列表隐藏互黑作者的评论** | 访问 A 的帖子/问题详情可限制或允许读（参见 4.2.4 利弊对比）；评论区过滤互黑作者的评论与预取回复 | 见 4.2.4 节 | 若允许直链看公共问题下的第三方回答，至少 B 的评论/回答对 A 折叠屏蔽 |
| **帖子评论 / 回复（`CommentServiceImpl.create`）** | ❌ 若发在 B 的帖子下或回复 B 的评论，拦截 `409/20005` | ❌ 若发在 A 的帖子下或回复 A 的评论，拦截 `409/20005` | `409 (STATE_NOT_ALLOWED)` | 需同时校验 **内容主作者（`post.authorId`）** 与 **被回复父评论作者（`parent.authorId`）** |
| **回答问题 / 驳回重提（`AnswerServiceImpl`）** | ❌ 不能回答 B 的问题 | ❌ 不能回答 A 的问题；若回答此前被驳回现已被 A 拉黑，重提时一并拦截 | `409 (STATE_NOT_ALLOWED)` | 校验对象：`question.authorId()`；拦截点在配额 `reserve()` 之前 |
| **问题评论 / 回复（`QuestionCommentServiceImpl`）** | ❌ 拦截对 B 问题或 B 评论的互动 | ❌ 拦截对 A 问题或 A 评论的互动 | `409 (STATE_NOT_ALLOWED)` | 校验对象：`question.authorId()` +（若回复）`parent.authorId()` |
| **回答评论 / 回复（`AnswerCommentServiceImpl`）** | ❌ 拦截对 B 回答或 B 评论的互动 | ❌ 拦截对 A 回答或 A 评论的互动 | `409 (STATE_NOT_ALLOWED)` | **公共讨论区口径**：必查 `answer.authorId()` + `parent.authorId()`；是否在第三方 X 的回答下也阻断 B 评论取决于是否限制 A 问题全楼层（见 4.2.2 分析） |
| **帖子点赞 / 收藏（`InteractionServiceImpl`）** | ❌ `like` / `favorite` 拦截 | ❌ `like` / `favorite` 拦截 | `409 (STATE_NOT_ALLOWED)` | ✅ `unlike` / `unfavorite` 保持允许 |
| **回答与三类评论投票（含点踩）** | ❌ `upvote` / `downvote` 对 B 的内容拦截 | ❌ `upvote` / `downvote` 对 A 的内容拦截 | `409 (STATE_NOT_ALLOWED)` | ✅ `cancelUpvote` / `cancelDownvote` 保持允许；彻底封死恶意点踩骚扰 |
| **采纳回答（`AnswerServiceImpl.accept`）** | ❌ 若提问者 A 已拉黑回答者 B 或被 B 拉黑，拦截采纳（需先解除） | （仅提问者可采纳，非提问者本来就是 `403`） | `409 (STATE_NOT_ALLOWED)` | 避免产生「互黑还强制颁发 15 声望 + `FIRST_ACCEPTED` 徽章」的矛盾状态；顺带在 `accept` 入口补上 `requireActiveUser` |
| **举报与后台治理** | ✅ 永远允许互相举报（帖/问/答/评/私信/用户） | ✅ 永远允许举报 | 201 / 200 | 保障安全合规底线 |

---

## 三、架构与数据层演进设计

### 3.1 目标拦截拓扑与跨服务交互

```mermaid
flowchart TB
    Client["用户请求 (Gateway JWT / permitAll + Bearer)"]

    subgraph Identity["identity-service (8094)"]
        BlockCtrl["BlockController<br/>POST/DELETE /block"]
        FollowSvc["FollowServiceImpl<br/>follow() 持锁双向检查"]
        BlockSvc["BlockServiceImpl<br/>block() 锁用户+双向取关+插t_user_block"]
        ProfileSvc["UserServiceImpl / Reputation / Badge<br/>主页与衍生视角拦截"]
        InternalBlock["InternalUserController<br/>/internal/users/blocks/{check,batch,relations}"]
        BlockCache[("BlockCache<br/>Redis + 内存双实现<br/>afterCommit 失效")]
        DB_Id[("t_user_block / t_user_follow")]
    end

    subgraph Content["content-service (8091)"]
        WriteGuard["ContentBlockGuard<br/>事务外 · 配额前 · Fail-Closed<br/>评论/回复/回答/赞/藏/投票/采纳"]
        Mention["MentionServiceImpl<br/>双向预筛 + 联想排除"]
        ReadFilter["Search / Recommendation / Post / Question / Answer / Comment<br/>基于有界 blockedIds 的 SQL 过滤"]
    end

    subgraph Notification["notification-service (8092)"]
        DM["MessageServiceImpl<br/>发信双向检查 (Fail-Closed)"]
        NotifPersist["NotificationServiceImpl.persist<br/>社交通知兜底双向拦<br/>⚠️ 治理通知豁免"]
    end

    subgraph Governance["governance-service (8093)"]
        Report["ReportServiceImpl<br/>✅ 绝对豁免拉黑拦截"]
    end

    Client --> BlockCtrl --> BlockSvc --> DB_Id
    BlockSvc -->|afterCommit| BlockCache
    Client --> FollowSvc --> DB_Id
    Client --> ProfileSvc --> BlockSvc

    Client --> WriteGuard -->|Feign 批量/单对 Fail-Closed| InternalBlock
    Client --> Mention -->|Feign 双向 Fail-Open 预筛| InternalBlock
    Client --> ReadFilter -->|Feign 取有界屏蔽集合 cache hit| InternalBlock
    Client --> DM -->|Feign 双向 Fail-Closed| InternalBlock
    Content -->|Outbox 异步投递| NotifPersist -->|Feign Fail-Closed 兜底| InternalBlock
    InternalBlock -->|优先读| BlockCache
    InternalBlock -->|回源或写池直查| DB_Id
    Client --> Report
```

### 3.2 数据库索引、容量上限与历史对账（`V42`）

按项目约定，所有 Flyway 脚本统一由 `content-service` 管理，当前最新脚本为 `V41__user_mute_expiry_index.sql`，因此本功能增量脚本命名为 **`V42__user_block_expansion.sql`**：

1. **现有索引审计**（[V8__init_message.sql#L22-L24](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V8__init_message.sql#L22-L24)）：
   - `UNIQUE KEY uk_blocker_blocked (blocker_id, blocked_id)`：已能高效服务 `(blocker_id = ? AND blocked_id = ?)` 及 `WHERE blocker_id = ?`。
   - `KEY idx_blocked (blocked_id)`：仅包含 `(blocked_id, id)`，按 `WHERE blocked_id = ?` 取 `blocker_id` 时仍需回表读取聚簇索引行。
   - `pageBlocked` 分页排序 `WHERE blocker_id = ? ORDER BY created_at DESC, id DESC` 缺少按时间排序的复合索引。

2. **建议索引优化（`V42__user_block_expansion.sql`）**：
   ```sql
   -- V42: 全局屏蔽（Block）扩域支撑索引
   -- 1) 反向查询覆盖索引：替代/升级原单列 idx_blocked，查询「谁拉黑了我」时无需回表（Using index）
   ALTER TABLE t_user_block
       ADD INDEX idx_blocked_blocker (blocked_id, blocker_id),
       DROP INDEX idx_blocked;

   -- 2) 已屏蔽列表按拉黑时间倒序分页索引，消除 filesort
   ALTER TABLE t_user_block
       ADD INDEX idx_blocker_created (blocker_id, created_at, id);
   ```
   *(注：H2 `MODE=MySQL` 下 `ALTER TABLE ... ADD INDEX ..., DROP INDEX ...` 若存在语法差异，可拆分为两条独立 `ALTER TABLE` 语句或单独 `CREATE INDEX` / `DROP INDEX`，须经 `IdentityBootstrapSmokeTest` 验证。)*

3. **拉黑人数上限与操作频控（防资源放大与缓存膨胀）**：
   - 在 `UserBlock` 实体类声明常量 **`public static final int MAX_BLOCKED = 500;`**（与 `UserFollow.MAX_FOLLOWING = 500` 对齐，或 `1000`）。
   - *架构意义*：一旦单人发起拉黑数有明确上限，且读路径使用 `我拉黑的人 ∪ 拉黑我的人` 集合（通常远小于上限，仅当大 V 被 >1000 人同时拉黑时才需考虑切换），需要特别评估 **「被拉黑方反向数量无上限」** 的热点大 V 场景！
   - **关键容量分析（大 V 被上万人拉黑怎么办？）**：
     - 「我拉黑的人（`blocker_id = viewerId`）」可通过 `MAX_BLOCKED = 500` 强制有界；
     - 但「拉黑我的人（`blocked_id = viewerId`）」是被动的，不能限制多少人拉黑你！若全网有 5,000 人拉黑了某争议用户 U，当 U 刷首页帖子列表或搜全站时，把 5,000 个 ID 全放进 Java `List<Long>` 和 SQL `NOT IN (5000个ID)` 会触发长 `IN` 列表解析和大缓存对象。
     - **两种稳健解决方式**：
       1. **分治设计（推荐）**：写路径拦截永远只查点对点 `(actor, target)`（最多 1–4 个 `BlockPair`），完全不依赖全量集合，受大 V 零影响！读路径中，对「我拉黑的人」（有界 `<=500`）用 Cache + SQL `author_id NOT IN (...)`（含 `RecommendationServiceImpl` / `SearchMapper` / 列表）；对「拉黑我的人」在读路径采取**写阻断 + 主页直查阻断 + （可选）过渡期共库 `NOT EXISTS` 仅在列表/搜索做定向小集合排除或截断**；或者如果产品坚持列表/搜索必须对大 V 也双向隐身，在共库期间于 Allowlist Mapper 中使用 `AND NOT EXISTS (SELECT 1 FROM t_user_block b WHERE (b.blocker_id = #{viewerId} AND b.blocked_id = p.author_id) OR (b.blocker_id = p.author_id AND b.blocked_id = #{viewerId}))`（MySQL 优化器对双单行唯一索引查找或半连接性能远优于上千个 `NOT IN` 字面量），并用 `listBlockedRelationIds` 仅缓存/返回 `<= 1000` 的普通用户集合、超阈值降级为 SQL `NOT EXISTS`。设计文档建议在正文给出这一清晰对比！
   - 为 `BlockController` 的 `block` / `unblock` 增加防刷滑动窗口限流（复用 `RedisSlidingWindow` / `InMemorySlidingWindow`，如 `rl:identity:block:{userId}` 每分钟 30 次），防止恶意反复拉黑-解除攻击数据库行锁与缓存失效。

4. **存量历史脏数据一次性清洗策略**：
   - 上线「拉黑自动双向取关」前，可能已存在同时存在于 `t_user_block` 与 `t_user_follow` 的关系行。应在上线脚本或运维脚本中按批次清洗这部分 `t_user_follow` 记录，并对受影响用户重算 `t_user.follower_count` 与 `t_user.following_count`（`COUNT(*)` 对账更新）。

---

### 3.3 跨服务契约扩展（`common-api`）

遵守 [ApiPurityTest](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/test/java/com/stellarloft/common/architecture/ApiPurityTest.java)（零框架依赖）与 [ArchitectureGateTest](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/test/java/com/stellarloft/mail/architecture/ArchitectureGateTest.java#L62-L79)（跨服务仅允许 `api`/`event` 包）：

1. 在 `com.stellarloft.identity.api` 新增不可变枚举/记录（纯 Java，无注解）：
   ```java
   public enum BlockDirection {
       NONE,
       /** 对方拉黑了我（target -> actor） */
       BLOCKED_BY_TARGET,
       /** 我拉黑了对方（actor -> target） */
       BLOCKED_BY_ACTOR,
       /** 双方互相拉黑（校验优先级仍以对方拒收优先） */
       MUTUAL
   }
   ```
2. 扩展 `BlockFacade`（保留原 `isBlocked(Long blockerId, Long blockedId)` 兼容既有调用与单测）：
   - `BlockDirection checkDirection(Long actorId, Long targetId);`（或直接用已有 `Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs)` 由各域实现，建议补充到 `BlockFacade` 接口！）
   - `Set<BlockPair> findBlockedPairs(Collection<BlockPair> pairs);`
   - `List<Long> listBlockedRelationIds(Long userId, int limit);`（返回当前用户屏蔽与被屏蔽的用户去重集合，专供读路径过滤，有界限额）
3. `InternalUserController`（`identity-service`）现状已有 `/blocks/check` 与 `/blocks/batch`：
   - 建议新增 `GET /internal/users/{userId}/block-relations`（可选参数 `bidirectional=true/false` 与 `limit`），以及将 `POST /internal/users/blocks/batch` 做好批量防膨胀保护（单次查询 pair 数量上限如 `200`，超过分片或拒绝 `400`）。

---

## 四、各服务详细补充与改造方案

### 4.1 `identity-service` 改造方案

#### 4.1.1 引入 `BlockSnapshotCache`（解决跨 JVM 一致性与读放大）

当前 [UserSnapshotCache.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/cache/UserSnapshotCache.java) 位于 `common-web`，被 `content` / `governance` / `notification` 各自封装为 `CachingUserFacade` 消费。**对于拉黑缓存，切忌放在消费侧 `CachingUserFacade`！** 原因如下：
- 若放在 `content-service` 的 `CachingUserFacade` 中，当用户在 `identity-service` 点击「拉黑/解除拉黑」时，`identity-service` 无法直接得知或仅依赖 Redis TTL；更严重的是，在 `stellar.redis.enabled=false` 降级环境下，`InMemoryCacheStore` 是各服务进程隔离的（见 [backend/README.md#L538-L540](file:///D:/项目/Project/New%20Stellar/backend/README.md#L538-L540)），`identity` 的 `evict` 完全无法作用于 `content` 或 `notification` 的 JVM 内存！
- **正确做法：将屏蔽缓存内聚在 `identity-service` 的 `BlockServiceImpl`（或内部 `BlockCache` 组件）中**：
  - 使用 `JsonCache`（`TTL = 5–10 分钟`，`±10%` 抖动），Key 设计：
    - `cache:identity:block:out:{userId}`：我拉黑的用户 ID 集合（有界 `<= 500`，空集缓存空标记 `[]` 防穿透）
    - `cache:identity:block:in:{userId}`：拉黑我的用户 ID 集合（设定合理阈值如超过 `2000` 时只缓存标记 `OVERFLOW`，回退直查或 `findBlockedPairs` 点查，避免大 V 热 Key）
    - 对于点对点高频写校验（`isBlocked(a, b)` / `findBlockedPairs`）：可直接在请求到达 `identity` 时先读双方的 `out` 集合（若命中缓存，**O(1) 判断 `b ∈ out(a)` 即可，连 `in` 集合都不需要维护！**）。
    - **想一想这个绝妙优化**：只要缓存每个用户的 **「我主动拉黑的人集合 `out(u)`」**（单人上限严格 `<= 500`，体积极小、永不膨胀），那么对于任意一对 `(A, B)` 的双向校验，只需分别读 `out(A)` 和 `out(B)` 两个极小缓存键（均仅 `<= 500` 个 Long）！
      - 若 `A ∈ out(B)` -> 对方拉黑了我！
      - 若 `B ∈ out(A)` -> 我拉黑了对方！
      - 彻底绕开了「热点用户 `in` 集合膨胀上万」的大 Key 难题！
  - **失效时机**：`BlockServiceImpl.block` / `unblock` 写入后，以及 `BlockCleanupParticipant.deleteUserData` 清理时，通过 `CacheInvalidation.afterCommit(() -> ...)` 主动驱逐 `blockerId` 的 `out` 缓存（与 `in` 缓存，若存在）。
  - **主从读写分离防延迟（极重要）**：在 [ReadWriteDataSourceConfiguration](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/ReadWriteDataSourceConfiguration.java#L78-L92) 下，`GET /internal/users/blocks/check` 默认路由只读从库 `READ` 池，而 `POST /internal/users/blocks/batch` 会路由写库 `WRITE` 池！
    - 当发生**缓存未命中（cache miss）回源数据库**时，建议用于写守卫与个人主页屏蔽判定的点查接口（如 `POST /internal/users/blocks/batch` 和 `BlockService.isBlockedForGuard`）保留在 `WRITE` 池（走 `POST` 或 `@Transactional(readOnly = false)`），确保刚拉黑后的毫秒级回源也读取主库最新提交快照；并且回填缓存时避免用从库延迟旧值覆盖缓存（回填前走主库或在写时直接主动更新/删除缓存 + 短暂保护期）。

#### 4.1.2 `BlockServiceImpl.block()` 与安全无环的双向自动取关

1. **避免 Spring Bean 循环依赖**：  
   现行 [UserServiceImpl.java#L90-L91](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L90-L91) 注入了 `BlockService`，而 [FollowServiceImpl.java#L50](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/FollowServiceImpl.java#L50) 注入了 `UserService`。因此 `BlockServiceImpl` **绝对不能**注入 `FollowService` 或 `UserService`，只能直接注入 `UserFollowMapper`、`UserMapper`、`UserBlockMapper` 和 `UserSnapshotCache`（与 `FollowCleanupParticipant` 完全一致）。

2. **统一锁序 + 事务内原子切换（消除 AB-BA 死锁与 TOCTOU 并发脏数据）**：  
   必须复刻 [FollowCleanupParticipant.java#L45-L75](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/FollowCleanupParticipant.java#L45-L75) 的「按用户 ID 升序加行锁 + 当前读重查」模式，改造 `BlockServiceImpl.block(blockerId, blockedId)`：
   ```
   1) 参数检查：blockerId.equals(blockedId) → 400；requireUser(blockedId)；requireUser(blockerId)
   2) 校验 MAX_BLOCKED 上限（countByBlocker < MAX_BLOCKED，或锁 blocker 行后再 count 防并发超限）
   3) 按 ID 升序执行 userMapper.selectByIdForUpdate(minId)、userMapper.selectByIdForUpdate(maxId)
      （与 FollowServiceImpl.follow/unfollow、FollowCleanupParticipant 共享全库唯一锁序）
   4) 持锁状态下（RR 当前读）：
      - 查询双方之间是否存在 (blockerId -> blockedId) 或 (blockedId -> blockerId) 关注行
      - 存在哪几条就物理删除哪几条（delete 返回实际影响行数），并精准调用 adjustFollowerCount(..., -1) / adjustFollowingCount(..., -1)
      - 查询或直接 INSERT UserBlock（若已存在则幂等跳过，DuplicateKeyException 兜底；建议即便历史已拉黑，若此前遗漏清理过关注也顺便清理）
   5) 事务提交后失效双方缓存：
      - userSnapshotCache.evictAfterCommit(blockerId) / evictAfterCommit(blockedId)（清 followees 缓存与资料计数缓存）
      - blockCache.evictAfterCommit(blockerId) / evictAfterCommit(blockedId)
   ```

#### 4.1.3 `FollowServiceImpl.follow()` 双向拉黑拦截

在 [FollowServiceImpl.follow](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/FollowServiceImpl.java#L56-L106) 中：
- 依赖注入 `BlockService`（`FollowServiceImpl -> BlockService -> UserBlockMapper/UserMapper/UserFollowMapper`，**无环**！）。
- **关键并发细节**：必须在执行 `lockUsersInOrder(followerId, followeeId)` **之后**再检查拉黑关系（或者持锁后复用当前读查数据库 `t_user_block`，禁止直接依赖 RR 下加锁前开启的普通 `SELECT` 快照或仅依赖缓存！）：
  - 若 `blockService.isBlockedDirect(followeeId, followerId)`（对方拉黑了我）→ 抛 `BizException(ErrorCode.STATE_NOT_ALLOWED, "对方已限制你的关注")`（409/20005）
  - 若 `blockService.isBlockedDirect(followerId, followeeId)`（我拉黑了对方）→ 抛 `BizException(ErrorCode.STATE_NOT_ALLOWED, "你已拉黑对方，请先解除")`（409/20005）
- 因为 `BlockServiceImpl.block()` 与 `FollowServiceImpl.follow()` 均先按 ID 升序锁定同一对 `t_user` 行，两者的并发执行在数据库锁层面完全串行化：**绝不可能**同时提交「A 成功拉黑 B」且「B 成功关注 A」。

#### 4.1.4 个人主页与衍生接口隔离方案

在 `UserController`、`FollowController`、`ReputationController`、`BadgeController` 统一提取可选的 `@AuthenticationPrincipal AuthPrincipal currentUser`（取 `viewerId = currentUser == null ? null : currentUser.userId()`）：

1. **`GET /api/users/{id}`（`UserServiceImpl.getPublicProfile(userId, viewerId)`）**：  
   - **当 `viewerId != null && !viewerId.equals(userId)` 时**，调用 `blockService.checkDirection(viewerId, userId)`：
     - **被拉黑方看拉黑方（`BLOCKED_BY_TARGET` 或 `MUTUAL`）**：
       - **推荐方案（明确拒绝 `403 / FORBIDDEN` 或 `409 / STATE_NOT_ALLOWED`）**：抛出 `BizException(ErrorCode.FORBIDDEN, "对方已限制查看主页")`（或新建/沿用提示，不返回简介、粉丝数、关注数、声望、等级）；不伪装成 `404`（避免与「用户已注销」语义混淆，且本身允许游客读故不存在匿名保密问题；当然若产品偏好统一「对被拉黑者伪装不可访问」，也可统一返回 `404/20004`）。
       - **补充建议**：若 `BLOCKED_BY_ACTOR`（仅 A 拉黑了 B，A 点进 B 的主页），**不应直接 403/404 把路堵死**，否则 A 在页面上想顺手点「解除屏蔽」时打不开入口！此时应返回 `UserProfileResponse` 的「已屏蔽脱敏壳页」：`blocked = true`，保留 `id / username / nickname / avatarUrl`，将 `bio`、技术标签及部分计数置空/隐藏，由前端渲染「你已屏蔽该用户 · [解除屏蔽]」。
2. **衍生接口统一收敛**：
   - `GET /api/users/by-username/{username}`：传入 `viewerId`；互黑时同主页策略拒绝或脱敏，阻止被拉黑方通过用户名枚举探测最新昵称/头像/ID。
   - `GET /api/users/{id}/followers` & `GET /api/users/{id}/following`：
     - 若查看者与 `id` 互黑（且非发起方自查），直接拒绝（`403/10004`）；
     - 即使看第三方大 V 的粉丝/关注列表，对登录查看者过滤掉互黑用户条目（或在列表项中剔除）。
   - `GET /api/users/{id}/reputation` & `GET /api/badges?userId={id}`：
     - 若查看者与 `id` 存在双向任一拉黑关系（`viewerId != id`），拒绝访问（避免 B 通过声望流水跟踪 A 刚刚评论/回答了哪篇文章或帖子 ID）。
   - `GET /api/posts?authorId={id}` & `GET /api/questions?authorId={id}`（`content-service`）：
     - 若 `authorId` 与 `viewerId` 存在拉黑关系，直接返回空分页 `PageResult.empty()` 或拒绝（与全站列表隐藏语义对齐，不暴露作品列表）。

---

### 4.2 `content-service` 改造方案

#### 4.2.1 新增 `ContentBlockGuard`（Fail-Closed 写拦截守卫）

1. **修复 Client 契约风险**：  
   当前 [UserFeignFacade.findBlockedPairs](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/client/UserFeignFacade.java#L97-L103) 使用 `readOr(..., Set.of())`（**fail-open**）。  
   必须在 `UserFacade` 中严格区分两类方法：
   - **写守卫专用（Fail-Closed）**：新增 `Set<BlockPair> checkBlockedPairs(Collection<BlockPair> pairs)`（内部调用 `unwrap(...)`，网络超时或 `identity-service` 5xx 一律抛出 `INTERNAL_ERROR`，拒绝写请求，与 `requireActiveUser` / `BlockFeignFacade` 口径完全统一）；
   - **读展示/降级专用（Fail-Open）**：保留 `findBlockedPairs`（给 `MentionServiceImpl` 等不阻塞主发文事务的异步/旁路逻辑）以及新增 `List<Long> listBlockedRelationIds(Long viewerId)`（用 `readOr(..., List.of())`，identity 短暂异常时列表最多退化为不过滤拉黑，不至于全站首页 500）。

2. **统一 `ContentBlockGuard`（可放在 `com.stellarloft.content.support`）**：
   ```java
   public void assertNotBlocked(Long actorId, Long... rawTargetUserIds)
   ```
   - 逻辑：过滤掉 `null` 和等于 `actorId` 的目标用户 ID 后去重；若为空直接返回（**不发 RPC**，自己给自己内容/评论操作零开销！）。
   - 对所有去重后的 `targetId`，在**同一次**批量请求里提交两对：`new BlockPair(targetId, actorId)` 与 `new BlockPair(actorId, targetId)`。
   - 调用 `userFacade.checkBlockedPairs(pairs)`（Fail-Closed）。
   - 先遍历是否命中任何 `targetBlocksActor`（`pair(targetId, actorId)`）→ 抛 `BizException(ErrorCode.STATE_NOT_ALLOWED, "对方已限制与你的互动")`（409/20005）；再遍历是否命中 `actorBlocksTarget`（`pair(actorId, targetId)`）→ 抛 `BizException(ErrorCode.STATE_NOT_ALLOWED, "你已拉黑对方，请先解除")`（409/20005）。

#### 4.2.2 12 处内容互动写入口逐一接入清单

> **事务与配额铁律（遵循既有 `PERF-01` 架构约束）**：
> 1. 所有 `ContentBlockGuard.assertNotBlocked(...)` 调用必须放在 **`TransactionTemplate` 之前**（避免持数据库连接等待 Feign 网络 I/O）；
> 2. 必须放在 **`ContentQuotaService.reserve(...)` 和 `CommentRateLimiter.tryAcquire(...)` 之前**（避免被拦截的请求消耗每日创作配额或触发限流惩罚）；
> 3. 对「回复子评论」需在进事务前先读取一次 `parentComment` 拿到 `parent.getAuthorId()`，进事务加锁或复读后再比对 `parentId` 有效性（若 `parent` 作者与事前校验不一致可按状态变化重试，但 `parentId` 在本系统中不可变、author_id 亦不可变）。

| # | 业务入口 | 代码位置 | 需校验的目标作者 ID | 放行/例外边界 |
|---|---|---|---|---|
| 1 | **帖子评论 / 回复创建** | [CommentServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentServiceImpl.java#L91-L115) | `post.authorId()`；若 `request.parentId() != null`，事前查一次父评论（先校验同属该帖防跨帖探测！再取 `parent.getAuthorId()`） | 删除自己的评论 `delete()` 永远放行 |
| 2 | **回答创建** | [AnswerServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L113-L125) | `question.authorId()` | 作者删除自己既有回答 `delete()` 永远放行 |
| 3 | **被驳回回答重提** | [AnswerServiceImpl.update](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L166-L176) | 若 `Answer.STATUS_REJECTED.equals(pre.getStatus())`，需与 `create` 一致校验 `question.authorId()`（事务外查问题作者） | 对已 `PUBLISHED` 回答勘误编辑一般放行（或按需收紧） |
| 4 | **问题评论 / 回复创建** | [QuestionCommentServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionCommentServiceImpl.java#L94-L118) | `question.authorId()`；若 `request.parentId() != null`，校验同问题并取 `parent.getAuthorId()` | 删除自己评论放行 |
| 5 | **回答评论 / 回复创建** | [AnswerCommentServiceImpl.create](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerCommentServiceImpl.java#L96-L121) | `answerRef.authorId()`；若 `request.parentId() != null`，校验同回答并取 `parent.getAuthorId()` *(注 1)* | 删除自己评论放行 |
| 6 | **采纳回答** | [AnswerServiceImpl.accept](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L282-L298) | `pre.getAuthorId()`（即回答者；注意在事务外顺带补全 `userService.requireActiveUser(operatorId)`！） | — |
| 7 | **帖子点赞** | [InteractionServiceImpl.like](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/InteractionServiceImpl.java#L57-L65) | `post.authorId()` | ✅ `unlike` **不拦截**（允许取消历史点赞） |
| 8 | **帖子收藏** | [InteractionServiceImpl.favorite](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/InteractionServiceImpl.java#L104-L111) | `post.authorId()` | ✅ `unfavorite` **不拦截**（允许取消历史收藏） |
| 9 | **回答赞同 / 反对** | [AnswerVoteCmdExe.validate](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/answer/command/AnswerVoteCmdExe.java#L87-L124) | 若 `!cmd.action().retract()`（即 `cast` 赞/踩，**含从 UP 切换成 DOWN**），校验 `answer.authorId()` *(注 2)* | ✅ `retract`（撤票 `cancelUpvote`/`cancelDownvote`）**不拦截** |
| 10 | **帖子评论赞同 / 反对** | [CommentVoteServiceImpl.upvote / downvote](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentVoteServiceImpl.java#L68-L137) | `comment.authorId()` | ✅ `cancelUpvote` / `cancelDownvote` **不拦截** |
| 11 | **回答评论赞同 / 反对** | [AnswerCommentVoteCmdExe.validate](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/answer/command/AnswerCommentVoteCmdExe.java#L78-L120) | `!cmd.action().retract()` 时校验 `comment.authorId()` | ✅ `retract`（撤票）**不拦截** |
| 12 | **问题评论赞同 / 反对** | [QuestionCommentVoteServiceImpl.upvote / downvote](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionCommentVoteServiceImpl.java#L68-L137) | `comment.authorId()` | ✅ `cancelUpvote` / `cancelDownvote` **不拦截** |

> *(注 1)* **关于「公共问题楼中第三方回答」的归属边界**：当提问者是 A，第三方正常用户 X 回答了 A 的问题，被 A 拉黑的 B 前去评论 X 的回答。推荐口径是：禁止 B 回答 A 的问题、禁止 B 评论 A 的问题、禁止 B 回复 A 发的评论；但 **放行 B 在第三方 X 回答下的非针对 A 的讨论**（`AnswerCommentServiceImpl` 校验 `answer.authorId()` 与 `parent.authorId()`，不连坐 `question.authorId()`），既避免公共问答生态过度连坐误伤，又完全防止对 A 的骚扰。若产品确定需要「提问者领地全禁」，在校验列表中加入 `question.authorId()` 即可。  
> *(注 2)* **校验顺序注意**：务必先执行 `requirePublishedRef` / `voteRef` 判断内容是否存在及可见，并确保跨帖/跨回答 `parentId` 归属检查在先（仍按 `NOT_FOUND` 返回，不泄漏非公开/跨帖资源的存在性），**最后再校验拉黑关系**，与 `MessageServiceImpl` 校验链保持一致。

#### 4.2.3 `@提及` 闭环修正（`MentionServiceImpl`）

修改 [MentionServiceImpl.dispatch](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/MentionServiceImpl.java#L105-L122)：
1. 将原本只构造单向 `recipients.stream().map(r -> new BlockPair(r, actorId))` 改为同时提交双向 Pair：
   ```java
   List<BlockPair> pairs = recipients.stream()
           .flatMap(recipientId -> Stream.of(
                   new BlockPair(recipientId, actorId),
                   new BlockPair(actorId, recipientId)))
           .toList();
   ```
2. 过滤逻辑改为：
   ```java
   List<Long> visibleRecipients = recipients.stream()
           .filter(recipientId -> !blocks.contains(new BlockPair(recipientId, actorId))
                   && !blocks.contains(new BlockPair(actorId, recipientId)))
           .toList();
   ```
3. 同步更新 [MentionServiceImplTest.java#L45-L73](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/test/java/com/stellarloft/content/service/impl/MentionServiceImplTest.java#L45-L73)，将 `(recipientBlocksActor=false, actorBlocksRecipient=true)` 的期望值由 `aliceVisible = true` 修正为 **`false`**。

#### 4.2.4 搜索、推荐与内容读路径隔离设计

1. **统一屏蔽集合获取（兼顾架构边界与分页正确性）**：
   - 不要在 `PostMapper`、`QuestionMapper`、`AnswerMapper`、`CommentMapper` 等业务 Mapper 中大面积直连 `t_user_block`（会加剧跨库耦合，违背 `backend_audit_report.md` 与 `CrossDomainReadOnlyMapperTest` 垂直拆库方向）。
   - 推荐在 `content-service` 提供辅助 `List<Long> viewerBlockedIds(Long viewerId)`：
     - `viewerId == null` 时返回 `List.of()`（零开销、不影响公共缓存/游客）；
     - 登录时调 `userFacade.listBlockedRelationIds(viewerId)`（命中 `identity` 的 `BlockCache`；fail-open 降级为空表）。
   - 将非空的 `blockedIds` 作为 SQL **`NOT IN`** 参数下推到数据库分页查询中（确保 `PageResult.total` 与条数精确）：
     - 若需同时防范「某争议账号被 >1,000 人拉黑」导致的超大 `IN` 列表：`listBlockedRelationIds(viewerId)` 可设置硬上限（如 `1000`，优先取我拉黑的人 + 最近拉黑我的人），或者在过度期对共库白名单 Mapper（`SearchMapper` / `RecommendationMapper`）采用 SQL `NOT EXISTS` 处理超高基数分支。

2. **全站搜索与联想（`SearchController` / `SearchServiceImpl` / `SearchMapper`）**：
   - [SearchController.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/SearchController.java#L36-L76) 的 `overview`、`suggest`、`search` 三个端点均增加 `@AuthenticationPrincipal AuthPrincipal currentUser`，向下传递 `viewerId`。
   - [SearchMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L43-L384) 的以下 10 条 SQL 统一增加 `<if test="blockedIds != null and blockedIds.size() > 0">` 条件：
     - 帖子 `countPosts` / `searchPosts` / `suggestPostTitles`：`AND p.author_id NOT IN (...)`
     - 问题 `countQuestions` / `searchQuestions` / `suggestQuestionTitles`：`AND qn.author_id NOT IN (...)`
     - 回答 `countAnswers` / `searchAnswers`：`AND a.author_id NOT IN (...) AND qn.author_id NOT IN (...)`（与 `AnswerMapper.selectVisibleById` 排除问题作者同口径！）
     - 用户 `countUsers` / `searchUsers` / `suggestUsers`：`AND id NOT IN (...)`

3. **推荐流与相关推荐（`RecommendationServiceImpl` / `RecommendationMapper`）**：
   - [RecommendationServiceImpl.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/RecommendationServiceImpl.java#L85-L92)：用 `userService.listBlockedRelationIds(viewerId)` 替换 `recommendationMapper.findBlockedIds(viewerId)`，实现**双向排除**并消除 `RecommendationMapper` 对 `t_user_block` 的跨表 SQL 依赖！
   - `RecommendationController.related` 增加 `@AuthenticationPrincipal AuthPrincipal currentUser`，在 `RecommendationServiceImpl.relatedPosts` 传入 `viewerId`，同样在 SQL 过滤互黑作者（或按 `viewerId != null` 走 SQL `blockedIds`）。

4. **帖子 / 问题 / 回答 / 评论 / 收藏 列表与详情**：
   - `PostServiceImpl.pagePublished` / `QuestionServiceImpl.pagePublished` / `FavoritePostQueryMapper.selectFavoritePostIds` / `AnswerServiceImpl.pageByQuestionForViewer`：当 `viewerId != null` 且 `blockedIds` 非空时，`wrapper.notIn(authorIdColumn, blockedIds)`；其中 `AnswerServiceImpl` 若问题作者已被双向拉黑（在 `blockedIds` 内），其回答流或问答详情策略保持一致。
   - **三类评论列表与回复（`CommentServiceImpl`、`AnswerCommentServiceImpl`、`QuestionCommentServiceImpl`）**：
     - `pageRootComments`、`pageReplies`、`loadReplies`（预取前 3 条回复与计算 `replyCount`）三处齐头并进加上 `wrapper.notIn(author_id, blockedIds)`！
     - **子回复防孤儿**：顶级评论过滤后，其下回复在列表页自然一并隐藏；在 `pageReplies(rootId, ...)` 展开时若查出 `root.getAuthorId()` 在 `blockedIds` 中，返回空页或 `404`（推荐直接按条件过滤，避免暴露隐藏评论）。
   - **关于「详情直链（`GET /api/posts/{id}`、`/api/questions/{id}`）」的取舍**：
     - *保守派（常见社区，如知乎/Discourse）*：帖子/问题作为公共知识资产，搜索/列表/主页隐藏即可，凭直链 `URL` 仍可浏览（但所有评论/回答/赞/踩/关注互动全被锁死，互黑人评论区折叠不可见）。
     - *严格派（如 Twitter/X）*：在 `PostServiceImpl.getDetail` / `QuestionServiceImpl.getDetail` 传 `viewerId` 时，若与作者双向拉黑直接抛 `403` / `404`（注意此时需先过拦截再调 `recordView`，别让被屏蔽方触发对方的 `viewCount` 增长）。
     - 文档建议优先按**公共内容可直链阅读（但评论区互隐 + 全写禁止）**或明确开关配置，避免误打破第三方在被拉黑前参与同一公共问题讨论的链接可访问性。

---

### 4.3 `notification-service` 与 `mail-service` 改造方案

1. **修复 [NotificationServiceImpl.persist](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L500-L511) 误拦治理通知的缺陷**：
   - 对比 [NotificationPreferenceServiceImpl.categoryOf](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationPreferenceServiceImpl.java#L85-L104)：通知偏好明确对治理/安全类返回 `null`（恒开启）。
   - 在 `NotificationServiceImpl` 中增加白名单判断 `isSocialNotification(type)`（或 `isExemptFromBlock(type)`）：
     ```java
     private static boolean isExemptFromBlock(String type) {
         return Notification.TYPE_REPORT_RESULT.equals(type)
                 || Notification.TYPE_CONTENT_MODERATED.equals(type)
                 || Notification.TYPE_CONTENT_REVIEWED.equals(type)
                 || Notification.TYPE_ACCOUNT_PUNISHED.equals(type)
                 || Notification.TYPE_ACCOUNT_UNBANNED.equals(type)
                 || Notification.TYPE_ACCOUNT_UNMUTED.equals(type)
                 || Notification.TYPE_BADGE_EARNED.equals(type)
                 || Notification.TYPE_DIGEST.equals(type)
                 || Notification.TYPE_SYSTEM.equals(type);
     }
     ```
   - 仅当 `actorId != null && !isExemptFromBlock(type)` 时才调用 `blockService.findBlockedPairs`！

2. **将 `MessageServiceImpl.assertNotBlocked` 的 2 次串行 RPC 合并为 1 次**：
   - 当前 [MessageServiceImpl.java#L317-L324](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L317-L324) 连续两次调用 `blockService.isBlocked(peerId, meId)` 和 `blockService.isBlocked(meId, peerId)`。
   - 复用 `BlockFeignFacade.findBlockedPairs(List.of(new BlockPair(peerId, meId), new BlockPair(meId, peerId)))`（已实现，且同样是 **fail-closed**！），在内存按「先 `(peerId, meId)` 后 `(meId, peerId)`」判定并抛完全相同的错误信息，直接砍半发私信链路上的跨服务 HTTP 往返。

3. **邮件与摘要链路复核**：
   - `notification -> mail` 的所有用户触发邮件均由 [NotificationEventProcessor.push](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationEventProcessor.java#L138-L155) 和 [NotificationEventListener](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/listener/NotificationEventListener.java#L255-L282) 在 `NotificationServiceImpl.onXxx()` 返回非 `null` 时触发；[NotificationDigestMapper.java](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/map/NotificationDigestMapper.java#L44-L49) 直接从 `t_notification` 聚合。
   - 因此，站内通知在 `persist()` 拦截即自动实现「站内 + SSE + 实时邮件 + 每日/每周摘要」四通道全闭环零泄漏。

4. **历史遗留通知处理口径（可选增强）**：
   - 拉黑发生**之前**已经落库的 `t_notification` 记录，默认仍作为历史事件保留（与 `Notification` Javadoc「不随后续漂移」口径一致）。
   - 若产品要求「拉黑后连同之前来自对方的历史通知与未读角标也隐藏」，则在 `BlockController.block` 后发布一个轻量事件（如 `UserBlockedEvent`）通知 `notification-service` 把双方之间未读的历史社交通知自动置为 `is_read = 1`（或读时过滤），但不做物理删除以免影响已生成的历史摘要审计对账。

---

## 五、架构门禁、跨服务契约与风险提示

1. **`common-api` 纯净性门禁（`ApiPurityTest`）**：  
   任何新增的 DTO / 枚举 / Facade 接口不得引入 Spring / Lombok / Jackson / Jakarta 注解。
2. **模块分层与跨服务调用门禁（`ArchitectureGateTest`）**：  
   - `BlockCache` 若新增实体或 VO，必须注意所有 `entity` 必须拥有对应的 `*Converter`；
   - `Controller` 不得直接注入任何 `Mapper`；
   - `content` / `notification` / `governance` 只能依赖 `com.stellarloft.identity.{api,event}`，不得跨越导入 `identity.service` / `identity.map`。
3. **跨域只读白名单同步（`CrossDomainReadOnlyMapperTest` & `backend/README.md`）**：  
   - 若在 `RecommendationServiceImpl` 改用 `userService.listBlockedRelationIds(viewerId)`，建议同步移除 `RecommendationMapper.findBlockedIds`，将 `backend/README.md` 白名单中 `RecommendationMapper` 的读取权限收敛回 `identity t_user`（减少耦合）；
   - 反之，若最终选择在 `SearchMapper` / `PostMapper` 使用 `NOT EXISTS (SELECT 1 FROM t_user_block ...)` 做过渡期直连 SQL 过滤，则必须先更新 `backend/README.md` 白名单及 `CrossDomainReadOnlyMapperTest` 断言！
4. **`IdentityBootstrapSmokeTest` / `@SpringBootTest` 启动无 Redis 兼容性**：  
   - `BlockCache` 注入 `JsonCache`（`common-web` 自动配置，在 `stellar.redis.enabled=false` 时回退 `InMemoryCacheStore`），无需外部 Redis 即可启动并跑通全套单元测试。
5. **网关与路径断言一致性顺带修复**：  
   - 核对 [BlockController.java#L58](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/BlockController.java#L58)（`@GetMapping("/me/blocks")`）与 [SecurityConfig.java#L76](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/SecurityConfig.java#L76)（`/api/users/me/blocks`），同步修正 [GatewayCorsDedupeAndPathMatrixTest.java#L71](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayCorsDedupeAndPathMatrixTest.java#L71) 中的 `/api/users/me/blocked` 为 `/api/users/me/blocks`。

---

## 六、分阶段实施路线图与验收测试清单

### 6.1 分阶段落地计划

#### Phase 1（P0 — 切断骚扰源头与修复关键逻辑漏洞）
- **1.1 治理通知豁免与 `@提及` 修复**：
  - [NotificationServiceImpl.persist](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L500) 跳过治理/安全通知类型；
  - [MentionServiceImpl.dispatch](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/MentionServiceImpl.java#L105) 补全双方向过滤，并同步更新 `MentionServiceImplTest`。
- **1.2 关注域拦截与拉黑自动双向取关**：
  - [BlockServiceImpl.block](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/BlockServiceImpl.java#L48) 增加 `MAX_BLOCKED` 限制、按用户 ID 升序加行锁、原子清理双向 `t_user_follow` 并回扣计数与驱逐 `UserSnapshotCache`；
  - [FollowServiceImpl.follow](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/FollowServiceImpl.java#L56) 注入 `BlockService`，持用户行锁后校验双向拉黑拦截；
  - 编写历史互关+拉黑存量数据对账清理 SQL / 运维剧本。
- **1.3 `content-service` 12 处内容互动写入口全面封堵**：
  - 在 `UserFacade` / `UserFeignFacade` 拆分 Fail-Closed 的 `checkBlockedPairs` 方法（决不能沿用 fail-open 的 `findBlockedPairs`）；
  - 实现 `ContentBlockGuard` 并接入评论（帖子/回答/问题 × 创建/回复）、回答创建/驳回重提、点赞、收藏、四类投票（非撤票）、采纳回答（均置于事务外与配额扣减之前）。
- **1.4 `MessageServiceImpl` 优化**：
  - 改用单次批量查询替代 2 次串行 `isBlocked` RPC。

#### Phase 2（P1 — 缓存基础设施、个人主页/搜索/推荐与列表隔离）
- **2.1 DB 索引与 `BlockCache` 落地**：
  - `content-service` 新增 `V42__user_block_expansion.sql`（升级反向覆盖索引 `idx_blocked_blocker` 与分页索引 `idx_blocker_created`）；
  - `identity-service` 落地 `out(userId)` 读缓存与 `afterCommit` 主动失效，主从模式下 `checkBlockedPairs` 回源读主库（`WRITE` 池）。
- **2.2 个人主页与衍生接口隔离**：
  - 改造 `UserController.publicProfile` / `byUsername`、`FollowController`、`ReputationController`、`BadgeController`；实现「发起方保留简化解锁壳页 / 被拉黑方拒绝访问」。
- **2.3 搜索、推荐与内容读列表过滤**：
  - `InternalUserController` 暴露 `/internal/users/{userId}/block-relations`（受 `MAX_BLOCKED` 有界控制）；
  - 改造 `SearchController` / `SearchServiceImpl` / `SearchMapper`（全类型搜索与联想接入 `viewerId`）；
  - 改造 `RecommendationServiceImpl` 双向过滤与 `relatedPosts` 过滤（移除对 `t_user_block` 直连 SQL）；
  - 改造 `PostServiceImpl`、`QuestionServiceImpl`、`AnswerServiceImpl`、三类 `CommentServiceImpl`、`FavoritePostQueryMapper` 列表读过滤。

#### Phase 3（P2 — 体验、文档、监控与全仓门禁验收）
- 更新 `BlockController` / `BlockService` / `UserBlock` / `backend/README.md` 与 `GatewayCorsDedupeAndPathMatrixTest#L71`；
- （可选）拉黑后异步标记旧社交未读通知已读 / 增加拉黑拦截 Micrometer Counter 指标；
- （可选）全仓测试补齐与全模块 `.\mvnw.cmd -B clean verify`。

---

### 6.2 核心验收测试清单

| 类别 | 必测场景与断言 | 推荐落点 |
|---|---|---|
| **并发与死锁安全** | A 并发 `block(A,B)` 与 B 并发 `follow(B,A)`：均遵循 ID 升序锁，不死锁；最终两张表绝不共存关系，`follower_count`/`following_count` 精确 | `BlockServiceImplConcurrencyTest`、`FollowServiceImplConcurrencyTest` |
| **Fail-Closed 语义** | `identity-service` 超时/返回 5xx 时：私信发送、关注、评论、回答、点赞、收藏、投票（含点踩）全部抛 `50000`，**不落库、不扣配额** | `ContentBlockGuardTest`、`MessageServiceImpl` / `CommentServiceImpl` 等单测 |
| **防单向霸凌** | `A` 拉黑 `B` 后：`B` 不能互动 `A`（409），`A` 同样不能评论/回复/回答/赞/踩/关注 `B`（409）；但双方均可 `unlike`/`unfavorite`/`cancelVote`/`unfollow` 撤回历史记录 | 各 Service 单测参数化 4 象限矩阵（无拉黑 / A→B / B→A / 互黑） |
| **配额与父子评论** | 被屏蔽拦截时不消耗 `ContentQuotaService` 配额也不触发限流；回复第三方帖子下对方楼层时正确拦截 `parent.authorId` | `CommentServiceImplTest`、`AnswerCommentServiceImplTest` |
| **通知 & `@提及`** | `MentionServiceImpl` 双向 `@` 过滤测试通过；用户拉黑版主后，版主执行 `CONTENT_MODERATED` / `REPORT_RESULT` / `ACCOUNT_PUNISHED` 仍正常收到通知与安全邮件 | `MentionServiceImplTest`、`NotificationServiceImplTest` |
| **举报与治理豁免** | `A` 与 `B` 互黑后，仍可相互举报 `USER` / `POST` / `MESSAGE` / `COMMENT` | `ReportServiceImplTest` |
| **读隔离与分页一致** | 搜索 `overview`/`suggest`/`search`、帖子/问题/评论分页在过滤互黑作者后，`total` 与列表条数自洽；游客视角（`viewerId=null`）零影响 | `SearchServiceImplTest`、`CommentBlockVisibilityTest` |
| **建筑门禁与全量构建** | 在 `backend/` 下执行 `.\mvnw.cmd -B clean verify` 全模块绿灯（含 `ApiPurityTest`、`ArchitectureGateTest`、`CrossDomainReadOnlyMapperTest`、`*BootstrapSmokeTest`） | 全仓 CI / 本地 Maven Verify |
