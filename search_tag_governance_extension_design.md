# New Stellar（繁星阁）「搜索与标签治理增强」实现现状核查与开发指导文档

> 适用范围：`backend/services/content-service`（搜索、标签、帖子、问答同属该服务）、`backend/common/common-api`（审计动作常量）、`backend/gateway`（路由 / Sentinel 规则）。注：当前仓库根目录仅含 `backend`，无独立前端工程目录，故本文聚焦后端实现与接口契约。
> 核查时间：2026-11-30。核查方式：逐文件阅读源码、Flyway 脚本、网关配置与现有测试，所有结论均附代码证据链接。
> 需求原文：**搜索缺少按板块 / 标签 / 作者 / 时间范围 / 是否已解决过滤、缺按热度 / 点赞排序、缺标签匹配帖子；标签缺管理员新建 / 禁用 / 别名管理与关注订阅。**

---

## 一、总体实现结论全景矩阵

| # | 子需求 | 结论 | 现状要点（证据见第二章） |
|---|---|---|---|
| S1 | 搜索按**板块**过滤 | ❌ 搜索未实现（列表侧已有） | `/api/search/{type}` 只有 `q/page/pageSize/sort`；`GET /api/posts`、`GET /api/questions` 列表有 `boardId`，但走 `LIKE` 关键词而非全文检索 |
| S2 | 搜索按**标签**过滤 | ❌ 搜索未实现（列表侧已有） | 同上；列表侧 `tagId` 先把该标签下**全部** ID 拉进内存再 `IN`，标签越热 SQL 越长 |
| S3 | 搜索按**作者**过滤 | ❌ 搜索未实现（列表侧已有） | 列表侧 `authorId` 已有，且对互相拉黑的作者直接返回空页 |
| S4 | 搜索按**时间范围**过滤 | ❌ 全站未实现 | 搜索与列表都没有 `from/to` 参数 |
| S5 | 搜索按**是否已解决**过滤 | ❌ 搜索未实现（问题列表已有） | 搜索结果已返回 `solved` 字段但不能按它过滤；问题列表有 `answered/solved` |
| S6 | 搜索按**热度**排序 | ❌ 搜索未实现（列表侧已有） | 搜索 `sort` 只有 `relevance\|latest`；列表 `sort=hot` 按 `hot_score` |
| S7 | 搜索按**点赞**排序 | ❌ 全站未实现 | 帖子有 `like_count`、回答有 `upvote_count`，但没有任何按它们排序的入口；**问题表没有点赞 / 投票列** |
| S8 | **标签匹配帖子** | ❌ 未实现 | 帖子 / 问题搜索只匹配 `title + content_md`，完全不看 `t_post_tag / t_question_tag`；「标签」页签只返回标签本身 |
| T1 | 管理员**新建**标签 | ❌ 未实现 | 标签只能由用户发帖 / 提问时自动创建；后台只有分页 / 改名 / 合并 / 删除空标签 |
| T2 | 管理员**禁用**标签 | ❌ 未实现 | `t_tag` 没有状态列；无法阻止某个标签继续被使用 |
| T3 | 标签**别名**管理 | ❌ 未实现 | 无别名表；**合并会物理删除源标签，源标签名之后又能被用户重新自动创建**，碎片化会反复出现 |
| T4 | 标签**关注订阅** | ❌ 未实现 | 只有用户之间的关注（`t_user_follow`）；`TagController` 只有列表与详情 |

**结论：12 项子需求全部未在目标位置实现。** 可以直接复用的基础有：MySQL ngram 全文索引（V10）、`SearchQueryNormalizer` 清洗与全文 / `LIKE` 回退、搜索里已有的拉黑与封禁作者过滤、`TaxonomyAdminService` + `AuditRecorder` 同事务审计、`tag:hot` 版本化缓存、网关已把 `/api/search/**`、`/api/tags/**`、`/api/admin/tags/**` 路由到内容服务。

### 1.1 当前构建与测试基线

- 上一次全量 `.\mvnw.cmd -B -o verify`（2026-11-30 00:14）：13 个模块，**1,464 个测试**，0 失败 / 0 错误 / 0 跳过；其中 `content-service` 276 个。
- 与本功能直接相关的测试文件（按 `@Test` 注解计数；参数化测试的实际运行次数可能更多）：

| 测试文件 | `@Test` 数 | 覆盖点 |
|---|---|---|
| `SearchServiceImplTest` | 8 | 全文为 0 时回退 `LIKE`、分页越界不查库、拉黑 ID 下推、联想、投影不截断正文 |
| `SearchSnippetTest` | 9 | 摘要与高亮区间 |
| `TagServiceImplTest` | 7 | 标签服务 |
| `TagServiceImplCacheTest` | 2 | 热门标签缓存 |
| `TagMapperTest` | 2（另有参数化） | H2 手写 DDL 的 Mapper 测试 |
| `CrossDomainReadOnlyMapperTest` | 2 | 校验 `SearchMapper` / `RecommendationMapper` 只读注解约束 |

> [!NOTE]
> Flyway 脚本目前最大到 `V50`（`V44` 在仓库里是空号，属历史遗留，**不要回填**）。本功能新增脚本从 **`V51`** 开始。

---

## 二、现状逐项核查（代码证据链）

### 2.1 搜索入口与参数

- [SearchController.java#L62-L81](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/SearchController.java#L62-L81)：`GET /api/search/{type}` 只接收 `type`、`q`（≤50）、`page`、`pageSize`（≤20）、`sort`，其中 `sort` 的正则是 `relevance|latest`。概览 `GET /api/search`（[L36-L47](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/SearchController.java#L36-L47)）只有 `q` 和 `limit`。
- [SearchServiceImpl.java#L179-L187](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/SearchServiceImpl.java#L179-L187)：`parseSort` 只认这两个值，其它值抛 `10001`。
- [SearchServiceImpl.java#L93-L123](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/SearchServiceImpl.java#L93-L123)：每次分类型分页都会把 5 种类型的数量全算一遍（`counts`），之后只查当前类型的列表。
- [SearchServiceImpl.java#L193-L209](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/SearchServiceImpl.java#L193-L209)：内容类型先走全文；全文结果为 0（如 `C++`、`C#`、停用词）时，再用 `LIKE` 数一次。

### 2.2 搜索 SQL（`SearchMapper`）

- [SearchMapper.java#L74-L121](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L74-L121)：帖子搜索的 `WHERE` 只有 `deleted/status`、封禁 / 禁用作者排除、拉黑排除、`MATCH(p.title, p.content_md)` 或 `LIKE`。**没有板块 / 标签 / 作者 / 时间条件，也没有 JOIN `t_post_tag`。**
- [SearchMapper.java#L107-L111](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L107-L111)：排序只有「最新」和「相关度分数」两种。问题（[L189-L193](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L189-L193)）和回答（[L283-L287](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L283-L287)）一样。
- [SearchMapper.java#L351-L385](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L351-L385)：标签页签只对 `t_tag.name` 做 `LIKE`（注释写明「t_tag 没有 deleted 列」），没有状态和别名的概念。
- [SearchMapper.java#L18-L37](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/SearchMapper.java#L18-L37)：类注释给出了**必须继续遵守**的约束：只读；显式写 `deleted = 0` 与 `status = 'PUBLISHED'`；只用 `#{}`；`MATCH` 的列必须和 V10 索引一致；作者 `LEFT JOIN` 的 `u.deleted = 0` 必须写在 `ON` 里。
- [V10__init_search_fulltext.sql#L15-L22](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V10__init_search_fulltext.sql#L15-L22)：全文索引是 `ft_post_title_content(title, content_md)`、`ft_question_title_content(title, content_md)`、`ft_answer_content(content_md)`，都用 ngram 解析器。

### 2.3 列表侧已有的过滤与排序（可借鉴语义，不能直接替代搜索）

- [PostController.java#L54-L79](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/PostController.java#L54-L79)：`boardId / tagId / authorId / keyword / sort=latest|hot / following`。
- [QuestionController.java#L55-L82](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/QuestionController.java#L55-L82)：在上面基础上多了 `answered / solved`。
- [PostServiceImpl.java#L379-L391](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L379-L391)：`tagId` 过滤先查出该标签下所有 `post_id` 再 `wrapper.in(...)`；问题列表同样处理（[QuestionServiceImpl.java#L360-L373](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L360-L373)）。**热门标签下关联行有上万条时，这个 `IN` 列表会非常长，属于已知的扩展性隐患。**
- [PostServiceImpl.java#L426-L432](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L426-L432)：`hot` 的含义是 `is_pinned DESC, hot_score DESC, published_at DESC, id DESC`。
- 热度分来源：帖子 `hot_score = 浏览 + 点赞×5 + 收藏×10 + 评论×15`（[V3__init_engagement.sql#L9-L18](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V3__init_engagement.sql#L9-L18)）；问题 `hot_score = 浏览 + 回答×20 + 采纳×50`（[V4__init_qa_follow.sql#L52-L66](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V4__init_qa_follow.sql#L52-L66)）；回答只有 `upvote_count / downvote_count`（[V16__answer_votes.sql#L8-L10](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V16__answer_votes.sql#L8-L10)），**没有 `hot_score`**。

### 2.4 标签数据模型

- [V2__init_content.sql#L26-L36](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V2__init_content.sql#L26-L36)：`t_tag(id, name VARCHAR(20), post_count, created_at)`，`uk_name` 依赖 `utf8mb4_0900_ai_ci` 实现大小写不敏感去重；[V4#L31-L32](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V4__init_qa_follow.sql#L31-L32) 增加 `question_count`。**没有 `deleted`、状态、描述、更新时间列。**
- 关联表：[`t_post_tag`](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V2__init_content.sql#L71-L82) 和 [`t_question_tag`](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V4__init_qa_follow.sql#L109-L120)，都有 `uk(内容ID, tag_id)` 和 `idx_tag(tag_id)`。
- [Tag.java#L18-L33](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/entity/Tag.java#L18-L33)：实体只有 `id / name / postCount / questionCount / createdAt`。

### 2.5 标签接口与服务

- 前台 [TagController.java#L34-L49](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/TagController.java#L34-L49)：只有 `GET /api/tags`（热门 + 联想）和 `GET /api/tags/{id}`。
- 后台 [AdminTagController.java#L38-L87](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/controller/AdminTagController.java#L38-L87)：类级 `@PreAuthorize("hasRole('ADMIN')")`，提供 `GET` 分页、`PUT /{id}` 改名、`POST /merge` 合并、`DELETE /{id}` 删除空标签。**没有新建、停用、别名接口。**
- [TagServiceImpl.java#L131-L149](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L131-L149)：`findOrCreateByNames` 对不存在的名称直接建标签。调用方为三处底层入口：`PostServiceImpl#publish`（[L309](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L309)）、`PostServiceImpl#saveTags`（[L859](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L859)，被创建与编辑 `replaceTags` 复用）以及 `QuestionServiceImpl#saveTags`（[L790](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L790)，经 `findOrCreateRefs` 被创建与编辑 `replaceTags` 复用）。
- [TagServiceImpl.java#L215-L254](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L215-L254)：合并会迁移帖子关联，再用 `COUNT` 重算计数，最后在 [L248-L249](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L248-L249) **物理删除源标签**，旧名字不留任何痕迹。
- [TaxonomyAdminServiceImpl.java#L83-L101](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TaxonomyAdminServiceImpl.java#L83-L101)：合并的编排顺序是先迁移问题关联（`questionService.mergeTagRelations`），再处理帖子侧（`tagService.merge`），最后写审计，全部在同一事务内。
- [TagServiceImpl.java#L71-L87](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L71-L87)：热门标签按 `post_count + question_count` 排序，缓存命名空间是 `tag:hot`（10 分钟），写操作提交后 bump 版本。

### 2.6 审计、安全、网关、限流

- [ModerationAction.java#L108-L115](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L108-L115) / [L155-L158](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L155-L158)：`TAXONOMY_ACTIONS` 目前只有 4 个板块动作和 `TAG_RENAME / TAG_MERGE / TAG_DELETE`。[L179-L194](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L179-L194) 的 `targetTypeOf` 按第一个下划线前的前缀推目标类型，所以新动作只要以 `TAG_` 开头就会得到 `TAG`。
- [SecurityConfig.java#L62-L81](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/config/SecurityConfig.java#L62-L81)：`GET /api/tags/**`、`GET /api/search/**` 公开；需要登录的 GET 子路径（如 `/api/posts/mine`）必须写在通配规则**之前**。
- [gateway application.yml#L103-L108](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L103-L108)：内容服务路由已经包含 `/api/tags/**`、`/api/search/**`、`/api/admin/tags/**`，**本功能不需要改网关路由**。
- [stellar-gateway-gw-api-rules.json#L20-L44](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/sentinel/stellar-gateway-gw-api-rules.json#L20-L44)：`/api/tags/**` 和 `/api/search/**` 都在 `stellar_public_read_api` 组；写互动组 `stellar_write_engagement_api` 里还没有标签关注路径。

---

## 三、架构约束与硬红线（开发前必读）

1. **迁移位置唯一**：所有 Flyway 脚本只能放在 `backend/services/content-service/src/main/resources/db/migration/`，版本从 `V51` 开始；每个 `ALTER` 单独一条语句（与 V4、V6 的写法一致），保证 MySQL 8.0 能执行，也方便 H2 测试手写 DDL。
2. **`SearchMapper` 红线不变**：只读；只用 `#{}`（排序用 `<choose>` 白名单，禁止 `${}` 拼列名）；内容表显式写 `deleted = 0 AND status = 'PUBLISHED'`；`MATCH(...)` 列和 V10 索引完全一致（否则 MySQL 报 1191）；新增条件不能破坏已有的封禁作者排除和 `blockedIds` 排除。
3. **新表都属于内容域**：`t_tag_alias`、`t_tag_follow` 由 content-service 自己读写，**不需要**更新 README「过渡期共库与只读跨域 Mapper 白名单」。**不要**为了限制关注数量去锁 identity 的 `t_user` 行（跨域写锁）。
4. **日志不记搜索词**：沿用 [SearchServiceImpl.java#L40-L44](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/SearchServiceImpl.java#L40-L44) 的约定，新日志只能记类型、数量、是否全文、过滤项是否存在（布尔），不能记 `q`、标签名、作者 ID。
5. **停用 ≠ 删除**：停用标签采用和板块 `is_active` 一样的语义（[V6#L62-L67](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V6__init_review_announcement_admin.sql#L62-L67)）：**前台不推荐、新内容不能选，既有内容和旧链接照常可访问**。
6. **管理动作必须同事务审计**：新增的后台写操作都要经过 `TaxonomyAdminService` 编排，并用 `AuditRecorder` 在同一事务内写审计；新动作常量要加进 `ModerationAction.TAXONOMY_ACTIONS`，并同步更新 `ModerationActionTest`。
7. **缓存在提交后失效**：任何会改变热门标签结果的写操作（新建、停用、启用、改名、合并、删除）都要调用 `cache.bumpVersionAfterCommit("tag:hot")`。
8. **计数靠重算兜底**：`follower_count` 和已有的 `post_count / question_count` 一样，合并、账号清理等批量路径用 `COUNT` 重算，不要累加增量。
9. **H2 的限制**：H2 不支持 `MATCH ... AGAINST`，也不会模拟 `utf8mb4_0900_ai_ci` 的大小写不敏感。全文分支只能靠「SQL 文本断言 + 真实 MySQL 冒烟」验证；H2 测试 DDL 要用 `VARCHAR_IGNORECASE` 才能模拟大小写不敏感的唯一键。
10. **读写分离兼容**：`content-service` 启用了读写双连接池（[application.yml#L90-L100](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/application.yml#L90-L100) `stellar.datasource.rw-split`）。纯检索与关注列表读接口沿用 `@Transactional(readOnly = true)`，而任何包含 `FOR UPDATE` 行锁或写入的方法（例如关注上限并发锁）**禁止**标成 `readOnly = true`。

---

## 四、模块 A：搜索过滤与排序（Phase 1，无迁移）

### 4.1 接口契约

`GET /api/search/{type}` 和 `GET /api/search` 新增可选参数（全部可空，不传时行为与现在完全一致）：

| 参数 | 类型 / 校验 | 说明 |
|---|---|---|
| `boardId` | `@Positive Long` | 板块；不存在 → `404/20004`（复用 `BoardService.requireById`）；已停用的板块**允许**过滤（既有内容仍可访问） |
| `tagId` | `@Positive Long` | 标签；不存在 → `404/20004`（复用 `TagService.requireById`，与列表一致） |
| `authorId` | `@Positive Long` | 作者；如果在查看者的 `blockedIds` 里，直接返回空结果，不查库（与列表一致，防止探测） |
| `from` / `to` | `@DateTimeFormat(iso = DATE) LocalDate` | 自然日闭区间，服务端换算成 `[from 00:00, to+1 00:00)`；`from > to` → `400/10001`；按服务端写入 `DATETIME` 的同一时区解释，不做时区换算 |
| `solved` | `Boolean` | 只对 `question` / `answer` 生效（见 4.2） |
| `sort`（仅 `/{type}`） | `relevance\|latest\|hot\|likes` | 控制器正则扩展为四个值；按类型的适用范围见 4.3 |

**响应扩展**（新增字段，只增不改）：

- `SearchPageResponse`、`SearchOverviewResponse` 增加 `filters`（`SearchFilterEcho`：回显规范化后的 `boardId / tagId / authorId / from / to / solved`）；`SearchPageResponse` 再加 `sort` 回显。
- `counts` 改为**按同一组过滤条件**统计（内容类型）；`user` / `tag` 两种类型不受内容过滤影响。

**严格与宽松的边界**：

- **分类型接口（严格）**：`type=user|tag` 时传了任何内容过滤参数 → `400/10001`「user / tag 类型不支持内容过滤条件」；`type=post` 时传 `solved` → `400/10001`「solved 仅适用于 question / answer」。
- **概览接口（宽松）**：过滤条件只作用于适用的类型，其余类型原样返回；前端靠 `filters` 回显知道当前生效的条件。

### 4.2 过滤条件适用矩阵

| 过滤 | post | question | answer | user / tag |
|---|---|---|---|---|
| `boardId` | `p.board_id = ?` | `qn.board_id = ?` | `qn.board_id = ?`（所属问题的板块；回答查询已有 `JOIN t_question qn`） | 400（分类型）/ 忽略（概览） |
| `tagId` | `EXISTS (t_post_tag)` | `EXISTS (t_question_tag)` | `EXISTS (t_question_tag ON a.question_id)` | 同上 |
| `authorId` | `p.author_id = ?` | `qn.author_id = ?` | `a.author_id = ?` | 同上 |
| `from/to` | `p.published_at` | `qn.created_at` | `a.created_at` | 同上 |
| `solved` | 400 / 忽略 | `qn.accepted_answer_id IS [NOT] NULL` | 所属问题 `qn.accepted_answer_id IS [NOT] NULL` | 同上 |

### 4.3 排序矩阵（白名单，`<choose>` 实现）

| sort | post | question | answer | user | tag |
|---|---|---|---|---|---|
| `relevance` | 全文时 `score DESC, published_at DESC, id DESC`；`LIKE` 回退时同 latest（保持现状） | 同左（`created_at`） | 同左（`created_at`） | 现有逻辑 | 现有逻辑 |
| `latest` | `published_at DESC, id DESC` | `created_at DESC, id DESC` | `created_at DESC, id DESC` | 现有 | 现有 |
| `hot` | `p.hot_score DESC, p.published_at DESC, p.id DESC` | `qn.hot_score DESC, qn.created_at DESC, qn.id DESC` | `a.is_accepted DESC, (a.upvote_count - a.downvote_count) DESC, a.created_at DESC, a.id DESC` | `reputation DESC, id DESC` | `(post_count + question_count) DESC, id DESC`（Phase 4 后可加 `follower_count`） |
| `likes` | `p.like_count DESC, p.published_at DESC, p.id DESC` | **400**「问题不支持按点赞排序」 | `a.upvote_count DESC, a.created_at DESC, a.id DESC` | 400 | 400 |

> [!IMPORTANT]
> - 问题表没有点赞 / 投票列，**不要**拿 `answer_count` 冒充点赞数，用户会误解；如果产品确实要问题点赞，需要另起需求，新增问题投票表和计数列。
> - 搜索排序**不带** `is_pinned`：置顶是板块列表的运营语义，混进搜索会让置顶帖压过真正相关的结果。

### 4.4 Mapper 实现方式

1. 新建过滤参数对象 `SearchFilter`（record：`boardId, tagId, authorId, fromInclusive(LocalDateTime), toExclusive(LocalDateTime), solved`），以 `@Param("f")` 传进 6 个内容查询方法（3 个 count + 3 个 search）。
2. 过滤片段写成接口常量，用编译期常量拼接复用（注解 SQL 里不能 `<include>` XML 片段，但 `static final` 文本块拼接仍然是编译期常量，可以放进 `@Select`）：

```java
String POST_FILTERS = """
        <if test="f.boardId != null"> AND p.board_id = #{f.boardId} </if>
        <if test="f.authorId != null"> AND p.author_id = #{f.authorId} </if>
        <if test="f.tagId != null">
          AND EXISTS (SELECT 1 FROM t_post_tag fpt WHERE fpt.post_id = p.id AND fpt.tag_id = #{f.tagId})
        </if>
        <if test="f.fromInclusive != null"> AND p.published_at &gt;= #{f.fromInclusive} </if>
        <if test="f.toExclusive != null"> AND p.published_at &lt; #{f.toExclusive} </if>
        """;

@Select("<script> SELECT COUNT(*) FROM t_post p WHERE p.deleted = 0 AND p.status = 'PUBLISHED' ..."
        + POST_FILTERS + " ... </script>")
int countPosts(..., @Param("f") SearchFilter f);
```

3. 排序参数改为传线上值字符串 `sort`，在 `<choose>` 里用 `test="sort == 'hot'"` 比较。值都是多字符字符串，没有 OGNL 单字符被当成 `char` 的问题；但**不要**引入单字符枚举值。
4. `<script>` 里的 `<` / `>` 必须转义成 `&lt;` / `&gt;`，否则 MyBatis 解析 XML 失败（启动期才报错）。
5. `SearchServiceImpl`：
   - `parseSort` 改为返回 `SearchSort` 枚举，并按 4.3 做类型适用校验；
   - `blockedIds.contains(authorId)` 时直接返回空页 / 空分组（`counts` 中内容类型为 0）；
   - `countType` 的「全文为 0 再回退 `LIKE`」逻辑保持不变，只是两次计数都带上 `f`。

### 4.5 顺手修复：列表侧 `tagId` 的内存 `IN`

把 [PostServiceImpl.java#L379-L391](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L379-L391) 和 [QuestionServiceImpl.java#L360-L373](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L360-L373) 改成参数绑定的 `EXISTS`：

```java
wrapper.apply("EXISTS (SELECT 1 FROM t_post_tag pt WHERE pt.post_id = t_post.id AND pt.tag_id = {0})", tagId);
```

`apply` 的 `{0}` 占位符会走预编译参数，不是字符串拼接。保留「标签不存在 → 20004」的行为，删掉「关联为空 → 提前返回空页」这个分支（`EXISTS` 天然返回空）。Phase 4 的关注流也复用这种写法。

---

## 五、模块 B：标签治理——新建 / 停用 / 别名（Phase 2，`V51`）

### 5.1 迁移脚本 `V51__tag_governance_active_alias.sql`

```sql
-- V51：标签治理（停用开关 + 描述 + 更新时间 + 别名表）
-- 只增不改；历史标签默认启用；别名命名空间与 t_tag.name 互斥（由应用层保证，见 5.3）

ALTER TABLE t_tag
    ADD COLUMN is_active TINYINT NOT NULL DEFAULT 1
        COMMENT '1 启用 / 0 停用：前台不推荐、新内容不可选，既有内容与旧链接仍可访问' AFTER question_count;

ALTER TABLE t_tag
    ADD COLUMN description VARCHAR(200) NULL COMMENT '标签简介（管理员维护，可空）' AFTER is_active;

ALTER TABLE t_tag
    ADD COLUMN updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP
        COMMENT '更新时间' AFTER created_at;

ALTER TABLE t_tag
    ADD KEY idx_tag_active_hot (is_active, post_count, question_count) COMMENT '热门标签 / 联想只取启用标签';

CREATE TABLE t_tag_alias
(
    id                 BIGINT      NOT NULL COMMENT '雪花 ID',
    alias              VARCHAR(20) NOT NULL COMMENT '别名；utf8mb4_0900_ai_ci 下唯一键不区分大小写，与 t_tag.name 同口径',
    tag_id             BIGINT      NOT NULL COMMENT '指向的规范标签 ID',
    source             VARCHAR(16) NOT NULL DEFAULT 'MANUAL' COMMENT 'MANUAL（管理员添加）/ MERGE（合并时由源标签名自动生成）',
    merged_from_tag_id BIGINT      NULL COMMENT 'source=MERGE 时记录被合并掉的源标签 ID（旧链接溯源用）',
    created_by         BIGINT      NULL COMMENT '操作管理员 ID',
    created_at         DATETIME    NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_alias (alias),
    KEY idx_tag_alias_tag (tag_id),
    KEY idx_tag_alias_merged_from (merged_from_tag_id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='标签别名（输入别名时归一到规范标签）';
```

> [!NOTE]
> 用 `is_active TINYINT`，而不是 `status VARCHAR`，是为了和 `t_board.is_active`（V6）、`t_badge.is_active`（V48）保持一致；接口和审计动作也沿用板块的 `activate / deactivate` 命名。

### 5.2 实体与响应

- `Tag` 实体增加 `isActive (Integer)`、`description`、`updatedAt`；新增 `TagAlias` 实体与 `TagAliasMapper`。
- `TagResponse` 增加 `active (Boolean)`、`description`（Phase 4 再加 `followerCount`、`following`）。`TagResponse` 是 record，**所有构造调用（`TagConverter` 和测试）都要一起改**。
- 新增后台响应 `AdminTagResponse(id, name, description, postCount, questionCount, active, aliases: List<TagAliasItem>, createdAt, updatedAt)`。

### 5.3 核心不变量

| # | 不变量 | 落地方式 |
|---|---|---|
| I1 | **别名和标签名不能重名**（大小写不敏感）：任何字符串要么是某个标签的名字，要么是某个标签的别名，最多二者之一 | 新建 / 改名 / 加别名时在同一事务里同时查 `t_tag.name` 和 `t_tag_alias.alias`；先 `selectByIdForUpdate` 锁住目标标签行；冲突 → `409/20007`「标签名或别名已存在」；再用两张表各自的唯一键兜底 `DuplicateKeyException` |
| I2 | 别名只能指向**规范标签**，不能形成链（别名 → 别名） | `tag_id` 只能引用 `t_tag.id`；合并时把源标签已有的别名整体改指向目标标签（`UPDATE t_tag_alias SET tag_id = #{target} WHERE tag_id = #{source}`） |
| I3 | 用户输入别名时，**归一到规范标签**，不新建标签 | 改造 `findOrCreateByNames`，见 5.4 |
| I4 | 停用的标签不能被**新**内容使用，但已有关联可以保留 | 改造 `findOrCreateByNames`，见 5.4 |
| I5 | 合并后，**源标签名自动变成目标标签的别名** | 改造 `TagServiceImpl.merge`，见 5.6 |

> [!WARNING]
> I1 跨两张表，数据库无法原子保证。仍有一个极小的竞态窗口：管理员给 A 加别名 `js` 的同时，有用户发帖自动创建了名为 `js` 的标签。可以接受这个窗口，处理办法是在运维手册里放一条巡检 SQL（`SELECT a.alias FROM t_tag_alias a JOIN t_tag t ON t.name = a.alias`），发现后由管理员合并。**不要**为此引入 `GET_LOCK`：H2 不支持，测试会失效。

### 5.4 改造 `findOrCreateByNames`（I3 / I4）

新增重载，旧方法委托给它，避免改动现有调用的语义：

```java
/** 创建场景：retainableTagIds 为空 */
List<Tag> findOrCreateByNames(List<String> names);

/** 编辑场景：retainableTagIds = 该内容当前已关联的标签 ID（允许保留已停用的旧标签） */
List<Tag> findOrCreateByNames(List<String> names, Set<Long> retainableTagIds);
```

处理流程：

1. `TagNames.normalize` + `sensitiveContentGuard.assertClean`（保持现状）。
2. **别名解析**：`SELECT alias, tag_id FROM t_tag_alias WHERE alias IN (...)`，命中的名字换成对应的规范标签。
3. 剩下的名字按现有 `findByNames` 查。
4. **按 `tagId` 二次去重**（关键）：用户同时输入 `js` 和 `JavaScript` 时，两者会解析到同一个标签，不去重的话插入 `t_post_tag` 会撞 `uk_post_tag`，计数也会被重复调整。
5. 对 `is_active = 0` 且不在 `retainableTagIds` 里的标签 → `409/20005`「标签「xxx」已停用，请更换」。
6. 仍然不存在的名字：建议新增配置项 `stellar.content.tag.auto-create`（当前 `application.yml` 尚无此项；默认 `true`，保持现状）为 `true` 时自动创建；为 `false` 时 → `400/10001`「标签「xxx」不存在，请从已有标签中选择」。

调用方需对齐现有的板块停用留存规则（见 [PostServiceImpl.java#L201-L213](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L201-L213)、[QuestionServiceImpl.java#L193-L199](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L193-L199)），`findOrCreateRefs` 同步新增带 `retainableTagIds` 的重载：
- **新建 / 草稿发布 / 驳回重提**：`PostServiceImpl#create`（[L150](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L150)）、`PostServiceImpl#publish`（[L309](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L309)）、`QuestionServiceImpl#create`（[L141](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L141)），以及 `update` 中的 `wasRejected` / `(!wasPublished && toPublish)` 分支均传空集合，强校验所有标签必须启用（草稿时期打上的标签若后续被停用，发布时提示更换，与 `board.requireActive()` 一致）。
- **已发布编辑 / 草稿保存**：`PostServiceImpl#update`（[L213](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L213) 建议在非 `wasRejected` 且非草稿发布场景均加载 `oldTags`）与 `QuestionServiceImpl#update`（[L193](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L193)）**必须在 `replaceTags` 执行删除之前**提取 `oldTagIds` 传给 `retainableTagIds`，从而允许保留原有的已停用标签。

### 5.5 后台接口（`AdminTagController`，类级 `hasRole('ADMIN')` 不变）

| 方法与路径 | 请求体 / 参数 | 行为 | 审计动作 |
|---|---|---|---|
| `GET /api/admin/tags` | 新增 `active=true\|false`（不传表示全部）；`keyword` 同时匹配名称和别名 | 返回 `PageResult<AdminTagResponse>`（别名批量查，禁止 N+1） | — |
| `POST /api/admin/tags` | `{ name, description?, aliases?: List<String> (≤10) }` | 新建启用标签；名称和别名都走 `TagNames` 校验、敏感词校验和 I1 校验 | `TAG_CREATE`（别名写进 detail） |
| `PUT /api/admin/tags/{id}` | 现有 `{ name }` 扩展为 `{ name, description?, keepOldNameAsAlias?: Boolean }` | 改名时增加 I1 校验；如果新名字正好是**本标签自己**的别名，就删掉那个别名再改名；`keepOldNameAsAlias=true` 时把旧名字加成别名（默认 `false`，兼容现有行为） | `TAG_RENAME`（已有） |
| `POST /api/admin/tags/{id}/deactivate` | `{ reason? (≤200) }` | 停用；幂等（已停用直接返回）；`reason` 只写进审计 detail | `TAG_DEACTIVATE` |
| `POST /api/admin/tags/{id}/activate` | — | 启用；幂等 | `TAG_ACTIVATE` |
| `GET /api/admin/tags/{id}/aliases` | — | 列出别名（含 `source`、`mergedFromTagId`） | — |
| `POST /api/admin/tags/{id}/aliases` | `{ alias }` | 新增别名；I1 冲突 → `409/20007` | `TAG_ALIAS_ADD` |
| `DELETE /api/admin/tags/{id}/aliases/{aliasId}` | — | 删除别名；别名不属于该标签 → `404/20004`；成功返回 `204` | `TAG_ALIAS_REMOVE` |
| `POST /api/admin/tags/merge` | 不变 | 见 5.6 | `TAG_MERGE`（已有） |
| `DELETE /api/admin/tags/{id}` | 不变 | 删除空标签时**同时删除它的别名**（Phase 4 后还要删关注关系） | `TAG_DELETE`（已有） |

在 `ModerationAction` 中新增 `TAG_CREATE`、`TAG_ACTIVATE`、`TAG_DEACTIVATE`、`TAG_ALIAS_ADD`、`TAG_ALIAS_REMOVE`，并加进 `TAXONOMY_ACTIONS`。它们的 `targetTypeOf` 按前缀会得到 `TAG`，不需要加例外分支，但要在 `ModerationActionTest` 里补断言。所有写操作都在 `TaxonomyAdminServiceImpl` 里用 `@Transactional` 编排，并调用 `auditRecorder.record(operatorId, action, "TAG", tagId, detail)`。

### 5.6 合并流程改造（I2 / I5）

在 `TaxonomyAdminServiceImpl.mergeTags` 原有的同一事务里，顺序为：

1. 校验：目标标签必须是启用状态，否则 → `409/20005`「不能合并到已停用的标签」；源标签可以是停用状态。
2. `questionService.mergeTagRelations(source, target)`（保持现状）。
3. `tagService.merge(source, target)` 内部新增两步：
   - a. `UPDATE t_tag_alias SET tag_id = target WHERE tag_id = source`（源标签原有的别名改指向目标标签）；
   - b. 插入别名 `alias = source.name, tag_id = target, source = 'MERGE', merged_from_tag_id = sourceId`（I1 天然满足：源标签马上会被删除，名字随之空出来。要求**先删 `t_tag` 源行、再插别名**，或者在同一事务里先插后删，确保唯一键检查不冲突；推荐先删后插）。
4. 物理删除源标签、重算计数（保持现状）。Phase 4 之后这里还要迁移关注关系并重算 `follower_count`。
5. 审计（保持现状）。

旧链接：`GET /api/tags/{源ID}` 继续返回 `404/20004`（保持现有测试语义）。前端如果想做跳转，可以调用可选接口 `GET /api/tags/resolve?legacyId={id}`（按 `merged_from_tag_id` 查找目标标签）；这个接口不在本期必做范围内。

### 5.7 前台可见性规则

| 位置 | 停用标签 | 别名 |
|---|---|---|
| `GET /api/tags` 热门 / 联想（`loadHot`） | **排除**（`is_active = 1`） | `keyword` 命中别名时返回规范标签（可选增强） |
| `GET /api/tags/{id}` | **正常返回**，`active=false`（旧链接可用） | — |
| `GET /api/posts?tagId=` / `GET /api/questions?tagId=` | **正常返回**（既有内容可访问） | — |
| 搜索联想 `suggestTags`、标签页签 `countTags/searchTags` | **排除** | 命中别名时返回规范标签，`snippet` 写「别名：xxx」 |
| 发帖 / 提问选标签 | 新增时拒绝（5.4 第 5 步）；编辑时允许保留 | 自动归一 |
| 帖子 / 问题详情里展示的标签 | 照常展示（数据真实），前端可置灰 | — |

---

## 六、模块 C：搜索按标签匹配内容（Phase 3，无迁移，依赖 Phase 2 的别名）

### 6.1 匹配语义（刻意保守，结果可预期）

- 把规范化后的**整个查询词**（`SearchQueryNormalizer.joined(terms)`）当作候选标签名，**精确**匹配（大小写不敏感，靠库排序规则）：
  `SELECT id FROM t_tag WHERE name = #{q} AND is_active = 1` UNION `SELECT a.tag_id FROM t_tag_alias a JOIN t_tag t ON t.id = a.tag_id AND t.is_active = 1 WHERE a.alias = #{q}`。
  因为标签名唯一、并且与别名互斥（I1），结果**最多 1 个** `matchedTagId`。
- 只对 `post` 和 `question` 生效。回答没有自己的标签，不参与。
- 举例：搜 `Spring Boot` 能命中标签「Spring Boot」；搜 `C++` 能命中标签「C++」（**这正好补上全文检索对 `C++`、`C#` 无能为力的短板**）；搜 `Java 并发` **不会**因为标签「Java」把所有 Java 帖子都拉进来（这类需求用 4.1 的 `tagId` 过滤满足）。
- 停用的标签不参与匹配。

### 6.2 SQL 改造要点

把现在平铺的文本条件**整体包进括号**，再在括号内用 `OR` 接上标签命中：

```xml
AND (
  <choose>
    <when test="fulltext"> MATCH(p.title, p.content_md) AGAINST(#{booleanQuery} IN BOOLEAN MODE) </when>
    <otherwise>
      <foreach collection="patterns" item="pattern" separator=" AND ">
        (p.title LIKE #{pattern} OR p.content_md LIKE #{pattern})
      </foreach>
    </otherwise>
  </choose>
  <if test="matchedTagId != null">
    OR EXISTS (SELECT 1 FROM t_post_tag mpt WHERE mpt.post_id = p.id AND mpt.tag_id = #{matchedTagId})
  </if>
)
```

> [!CAUTION]
> 现在的写法是 `AND MATCH(...)` / `AND (...) AND (...)`。如果不加外层括号就直接追加 `OR EXISTS`，`OR` 会越过 `deleted = 0 AND status = 'PUBLISHED'` 和封禁 / 拉黑条件，**导致草稿、隐藏内容和被拉黑作者的内容泄漏**。这是本模块风险最高的点，必须有对应的 SQL 文本断言测试。

### 6.3 全文 / `LIKE` 回退判定不能被标签命中干扰

`countType` 的「全文为 0 → 回退 `LIKE`」必须**只根据纯文本计数**判断。否则搜 `C++` 时，标签命中让总数大于 0，系统就不会回退到 `LIKE`，正文里写了 `C++` 但没打标签的帖子会被漏掉。做法：

1. 第一步沿用现有逻辑，用 `matchedTagId = null` 判定 `fulltext` 标志；
2. 只有 `matchedTagId != null` 时才额外跑一次「文本 OR 标签」的最终计数，列表查询也用这组参数。

额外的这次查询只在命中标签时发生，开销可以接受。

### 6.4 排序与结果展示

- `relevance` 下的排序：`SELECT` 里增加 `<if test="matchedTagId != null">, EXISTS(...) AS tag_hit</if>`，排序变为 `tag_hit DESC, score DESC, published_at DESC, id DESC`（全文模式），或 `tag_hit DESC, published_at DESC, id DESC`（`LIKE` 模式）。**产品决策**：精确命中标签被视为强意图信号，排在前面；如果需要调整，只改这一处 `<choose>`。`latest / hot / likes` 排序不受 `tag_hit` 影响。
- `SearchItemResponse` 新增：
  - `tags: List<SearchTagBrief(id, name)>`：仅 post / question 有值，其它类型为空数组。每页结果用**一次**批量查询加载：`SELECT pt.post_id, t.id, t.name FROM t_post_tag pt JOIN t_tag t ON t.id = pt.tag_id WHERE pt.post_id IN (...)`，问题同理，禁止 N+1。
  - `matchedByTag: Boolean`：前端据此显示「标签命中」徽标，并且不对这类结果强求文本高亮。
- `SearchItemResponse` 是有 14 个组件的 record，新增组件会改动 `SearchServiceImpl` 里 5 个 `toXxxItem` 方法和相关测试。建议同时把构造集中到一个静态工厂里，减少以后改字段时的波及面。

---

## 七、模块 D：标签关注订阅（Phase 4，`V52`）

### 7.1 迁移脚本 `V52__tag_follow.sql`

```sql
-- V52：标签关注（读扩散：关注流实时查询，不向 t_notification 写扩散）

ALTER TABLE t_tag
    ADD COLUMN follower_count INT NOT NULL DEFAULT 0 COMMENT '关注人数（关注 +1 / 取消 -1；合并与账号清理时 COUNT 重算）' AFTER question_count;

CREATE TABLE t_tag_follow
(
    id         BIGINT   NOT NULL COMMENT '雪花 ID',
    user_id    BIGINT   NOT NULL COMMENT '关注者用户 ID',
    tag_id     BIGINT   NOT NULL COMMENT '标签 ID',
    created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '关注时间（我的关注列表按此倒序）',
    PRIMARY KEY (id),
    UNIQUE KEY uk_tag_follow (user_id, tag_id),
    KEY idx_tag_follow_user_created (user_id, created_at, id) COMMENT '我关注的标签分页',
    KEY idx_tag_follow_tag (tag_id) COMMENT '合并 / 删除标签时迁移与清理'
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='标签关注关系';
```

### 7.2 接口契约（都在现有 `/api/tags/**` 路由下，网关不用改）

| 方法与路径 | 鉴权 | 行为 |
|---|---|---|
| `PUT /api/tags/{id}/follow` | 登录 | 幂等关注，返回 `{ tagId, following: true, followerCount }`；标签已停用 → `409/20005`；超过上限 → `409/20005`「最多关注 100 个标签」 |
| `DELETE /api/tags/{id}/follow` | 登录 | 幂等取关，返回 `{ tagId, following: false, followerCount }`；标签不存在时也返回成功（幂等） |
| `GET /api/tags/following?page&pageSize` | 登录 | 我关注的标签，按关注时间倒序，`pageSize ≤ 50`；包含已停用标签，带 `active` 字段，方便用户取关 |
| `GET /api/tags/{id}` | 公开 | 增加 `followerCount`；登录时再加 `following`（游客为 `null`） |
| `GET /api/posts?followingTags=true` / `GET /api/questions?followingTags=true` | 登录（Service 层强制，未登录 → `401/10003`，与 `following=true` 相同） | 返回带有任一我关注的**启用**标签的内容；与 `following=true` 互斥（同时传 → `400/10001`）；可以和 `boardId / sort` 等参数组合 |

**安全配置必须同步修改**：在 [SecurityConfig.java](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/config/SecurityConfig.java#L62-L75) 的 GET 公开规则**之前**加上 `.requestMatchers(HttpMethod.GET, "/api/tags/following").authenticated()`；否则它会被 `GET /api/tags/**` 的 `permitAll` 放行，`currentUser` 会是 `null`。`PUT/DELETE` 会落到 `anyRequest().authenticated()`，不需要额外配置。Spring MVC 里字面量路径 `/following` 优先于 `/{id}`，不会被误当成 ID 解析。

### 7.3 写路径细节

1. **用户状态**：调用 `UserFacade.requireActiveUser(userId)`（见 [UserFacade.java#L21](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/client/UserFacade.java#L21)、[AnswerCommentServiceImpl.java#L231-L232](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerCommentServiceImpl.java#L231-L232)），`DISABLED / BANNED` 账号统一拒绝并返回 `403/10005`；禁言不影响关注管理（不调 `assertCanCreateContent`），与 identity 的 `FollowServiceImpl` 口径一致。
2. **上限**：常量 `TagFollow.MAX_FOLLOWING = 100`。为了避免并发下先查后插的 TOCTOU，先执行 `SELECT id FROM t_tag_follow WHERE user_id = #{userId} FOR UPDATE`：InnoDB 在 RR 隔离级别下会对 `user_id` 索引区间加 next-key 锁，同一用户的并发关注会被串行化。这样做的思路与 `FollowServiceImpl` 第 94–97 行「持有行锁后再计数」一致，但**锁的是本域表，不是 `t_user`**。
3. **幂等与计数**：`INSERT` 遇到 `DuplicateKeyException` 视为已经关注，不加计数；只有插入成功才执行 `follower_count + 1`。取关时只有 `DELETE` 影响行数为 1 才执行 `GREATEST(follower_count - 1, 0)`。
4. **关注流 SQL**：先查出我关注的启用标签 ID（最多 100 个），再用 MyBatis-Plus 的 `apply` 加上参数绑定的 `EXISTS (... pt.tag_id IN ({0},{1},...))`，占位符由程序生成，值走预编译参数；关注列表为空时直接返回空页。仍然要叠加现有的 `applyPublicAuthorVisibility` 和 `blockedIds` 排除。
5. **合并**（接在 5.6 第 3 步后）：给目标标签补插源标签中目标还没有的关注者，删除源标签的关注行，再用 `COUNT` 重算目标的 `follower_count`。
6. **删除空标签**：同时删除该标签的关注行。
7. **账号清理**：在 `ContentAccountPurgeService` / [AccountPurgeMapper](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/AccountPurgeMapper.java#L147-L155) 里沿用「先收集受影响标签 ID → 删除关联 → 重算计数」的模式（现有的标签计数重算见 [L486-L490](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/AccountPurgeMapper.java#L486-L490)），加上 `t_tag_follow` 的删除和 `follower_count` 重算。**这一步漏掉会导致关注数永久虚高。**
8. **Sentinel**：在 `stellar_write_engagement_api` 组中加入 `{ "pattern": "/api/tags/*/follow", "matchStrategy": 1 }`，写法与 `/api/posts/*/like` 一致。

### 7.4 可选增强（不在本期必做范围）

- **推荐画像**：把关注的标签作为 `RecommendationServiceImpl` 兴趣画像的一个信号；关注或取关后要 bump `rec:feed` 缓存版本。
- **摘要通知**：在 notification-service 的摘要任务中加入「关注标签的新内容」小节，通过 content-service 的内部只读接口（`/internal/**`，`X-Internal-Token`）按「用户 + since」拉取。**禁止**每发一帖就向所有关注者写 `t_notification`（写扩散），理由和公告模块采用读扩散一致。
- **账号导出**：把关注的标签列表加进账号导出包。

---

## 八、跨模块影响清单与踩坑自检表

| 影响点 | 需要做什么 | 不做的后果 |
|---|---|---|
| `SearchMapper` 外层括号 | 6.2 的 `AND ( 文本 OR 标签 )` | 草稿 / 隐藏 / 被拉黑作者的内容泄漏 |
| 回退判定 | 6.3：只用纯文本计数判定是否回退 `LIKE` | `C++` 等查询漏掉正文命中的结果 |
| `<script>` 中的比较符 | 写成 `&lt;` / `&gt;` | 应用启动时 MyBatis 解析失败 |
| `MATCH` 列 | 不改动 V10 的索引列组合 | MySQL 1191 |
| 别名解析后的去重 | 5.4 第 4 步按 `tagId` 去重 | 撞 `uk_post_tag` / `uk_question_tag`，计数被重复调整 |
| 别名与标签名重名 | 5.3 I1 双表校验 + 巡检 SQL | 同一个词有两种含义，归一结果不确定 |
| 合并时别名迁移 | 5.6 第 3 步 a / b | 旧名字被重新自动创建，碎片化反复出现 |
| `GET /api/tags/following` 鉴权 | 7.2 中 Security 规则放在通配规则之前 | 拿不到 `currentUser`，出现 NPE 或返回空数据 |
| 账号清理 | 7.3 第 7 步 | `follower_count` 永久虚高 |
| 热门标签缓存 | 新建 / 停用 / 启用 / 改名 / 合并 / 删除都要 bump `tag:hot` | 停用后 10 分钟内仍出现在热门列表 |
| record 构造器 | `TagResponse`、`SearchItemResponse`、`SearchPageResponse`、`SearchOverviewResponse` 新增组件后，同步修改所有构造调用和测试 | 编译失败 |
| 审计常量 | `TAXONOMY_ACTIONS` + `ModerationActionTest` | 治理日志按动作筛选时看不到新动作 |
| Sentinel | `/api/tags/*/follow` 加进写互动组 | 关注接口只受公共读限流，刷关注无法被单独限制 |
| H2 测试 DDL | 标签名 / 别名列使用 `VARCHAR_IGNORECASE` | 大小写不敏感相关的用例在 H2 上表现与 MySQL 不一致 |
| `SearchMapper` 方法签名 | 新增 `SearchFilter` / `sort` / `matchedTagId` 时，同步修改 [SearchServiceImplTest.java#L150-L152](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/test/java/com/stellarloft/content/service/impl/SearchServiceImplTest.java#L150-L152) 的 `getMethod(...)` 反射参数列表 | 现有单测报 `NoSuchMethodException` |
| 日志 | 不记录 `q`、标签名、作者 ID | 违反现有搜索日志约定 |

---

## 九、分阶段实施路线与最低验收用例

### 9.1 迭代顺序

| 阶段 | 内容 | 迁移 | 主要改动文件 |
|---|---|---|---|
| **Phase 1** | 模块 A：搜索过滤与排序；4.5 列表 `tagId` 改为 `EXISTS` | 无 | `SearchController`、`SearchService(Impl)`、`SearchMapper`、新增 `SearchFilter / SearchSort / SearchFilterEcho`、`SearchPageResponse`、`SearchOverviewResponse`、`PostServiceImpl`、`QuestionServiceImpl` |
| **Phase 2** | 模块 B：新建 / 停用 / 别名；合并时生成别名；`findOrCreateByNames` 改造 | `V51` | `Tag`、新增 `TagAlias(Mapper)`、`TagService(Impl)`、`TaxonomyAdminService(Impl)`、`AdminTagController`、`TagResponse`、`TagConverter`、`ModerationAction`、`SearchMapper`（标签页签与联想排除停用、支持别名） |
| **Phase 3** | 模块 C：搜索按标签匹配内容；结果附带标签 | 无 | `SearchMapper`、`SearchServiceImpl`、`SearchItemResponse`、新增 `SearchTagBrief` |
| **Phase 4** | 模块 D：标签关注、关注流、清理与合并联动 | `V52` | 新增 `TagFollow(Mapper)` / `TagFollowService(Impl)`、`TagController`、`SecurityConfig`、`PostController / PostServiceImpl`、`QuestionController / QuestionServiceImpl`、`AccountPurgeMapper / ContentAccountPurgeService`、`TagServiceImpl.merge / deleteIfEmpty`、Sentinel 规则 JSON |
| Phase 5（可选） | 7.4 的推荐信号 / 摘要通知 / 导出 | 视情况 | — |

每个阶段结束都必须执行一次全量 `.\mvnw.cmd -B -o verify`（在 `backend` 目录下），确保测试总数只增不减、0 失败。

### 9.2 测试策略

1. **Service 单测（Mockito，沿用 `SearchServiceImplTest` 的风格）**：参数校验、适用矩阵中的 400 分支、`blockedIds` 命中 `authorId` 时提前返回空、`SearchFilter` 原样传给 Mapper、回退判定只用纯文本计数（6.3）。
2. **SQL 文本断言（反射读取 `@Select` 注解，沿用 `SearchServiceImplTest#contentProjectionsSelectFullMarkdownWithoutTruncation` 的做法；变更 `SearchMapper` 方法签名时记得同步更新该测试的 `getMethod(...)` 参数清单）**：不出现 `${`；`MATCH` 列组合保持不变；文本条件和 `OR EXISTS` 被同一对括号包住；`deleted = 0` 与 `status = 'PUBLISHED'` 仍然存在；排序只出现白名单中的列。
3. **H2 Mapper 测试（沿用 `TagMapperTest` 的手写 DDL 方式）**：别名、关注、计数重算、`LIKE` 分支（`fulltext=false`）的过滤条件可以在 H2 上实际执行。
4. **真实 MySQL 8.0 冒烟（上线前必做）**：执行 `V51/V52` 迁移；全文分支 + 过滤条件的 `EXPLAIN`；`C++` 的标签命中；并发关注上限。

### 9.3 最低验收用例清单

**Phase 1**
- [ ] `GET /api/search/post?q=spring&boardId=1` 只返回板块 1 的帖子，`counts.post` 与过滤后的结果一致
- [ ] `tagId` 不存在 → `404/20004`；`authorId` 是被拉黑用户 → 空页，且不发出列表查询
- [ ] `from=2026-11-01&to=2026-11-30` 包含 11-30 当天的内容；`from > to` → `400/10001`
- [ ] `GET /api/search/question?q=x&solved=true` 只返回已采纳的问题；`/post?...&solved=true` → `400/10001`
- [ ] `sort=hot` / `sort=likes` 在 post 上分别按 `hot_score` / `like_count` 降序；`/question?sort=likes` → `400/10001`
- [ ] `/user?q=x&boardId=1` → `400/10001`；概览接口带 `boardId` 时 user / tag 分组不受影响，`filters` 回显正确
- [ ] 不传任何新参数时，现有 8 个 `SearchServiceImplTest` 用例保持通过（向后兼容）
- [ ] 列表 `GET /api/posts?tagId=` 改为 `EXISTS` 后结果与改动前一致

**Phase 2**
- [ ] `POST /api/admin/tags` 新建成功并写入 `TAG_CREATE` 审计；名称与已有标签或别名重复（大小写不敏感）→ `409/20007`；版主（MODERATOR）调用 → `403`
- [ ] 停用后，热门标签与搜索联想中不再出现该标签；`GET /api/tags/{id}` 返回 `active=false`；`GET /api/posts?tagId=` 照常返回
- [ ] 新帖使用停用标签 → `409/20005`；编辑一个已经带有该停用标签的帖子并保留它 → 成功
- [ ] 添加别名 `js` → `JavaScript` 后，发帖输入 `js` 关联到 JavaScript，`t_tag` 不新增行；同时输入 `js` 和 `JavaScript` 不报唯一键冲突，计数只加 1
- [ ] 合并 A → B 后，用户再输入 A 的旧名字会关联到 B（不再重新创建 A）；A 原有的别名全部指向 B；合并到停用标签 → `409/20005`
- [ ] 删除空标签时，它的别名一并删除；新增的 5 个审计动作都能在治理日志中按动作筛选到

**Phase 3**
- [ ] 帖子打了标签「C++」但正文没有 `C++`：`/post?q=C++` 能搜到，并且 `matchedByTag=true`
- [ ] 正文包含 `C++` 但没打标签的帖子仍然能搜到（回退 `LIKE` 没有被标签命中干扰）
- [ ] 带有该标签的草稿、隐藏帖子、被拉黑或封禁作者的帖子**搜不到**（外层括号生效）
- [ ] 通过别名搜索能命中规范标签下的内容；停用标签不参与匹配
- [ ] 结果中的 `tags` 字段为每页一次批量加载（Mapper 调用次数断言）

**Phase 4**
- [ ] 重复关注 / 取关是幂等的，`followerCount` 不漂移；关注停用标签 → `409/20005`；第 101 个 → `409/20005`
- [ ] 游客访问 `GET /api/tags/following` → `401`；`GET /api/tags/{id}` 对游客返回 `following=null`
- [ ] `GET /api/posts?followingTags=true` 只返回带有我关注的启用标签的内容，并排除被拉黑作者；与 `following=true` 同时传 → `400/10001`
- [ ] 合并后关注关系迁移到目标标签，目标 `follower_count` 等于 `COUNT` 结果；注销账号后相关标签的 `follower_count` 被正确重算
- [ ] Sentinel 规则 JSON 中包含 `/api/tags/*/follow`；`GatewayCorsDedupeAndPathMatrixTest` 补充 `/api/tags/1/follow`、`/api/tags/following`、`/api/admin/tags/1/aliases` 路由到内容服务的用例

---

> [!TIP]
> 建议按 Phase 1 → 2 → 3 → 4 的顺序推进：Phase 1 不涉及迁移、风险最低，能最快让前端拿到过滤和排序能力；Phase 3 依赖 Phase 2 的别名和停用语义，倒过来做会返工；Phase 4 相对独立，但它的合并和清理联动必须在 Phase 2 的合并改造之后实现。
