# 第九章 Phase 1：搜索过滤与排序（模块 A）+ 列表 tagId EXISTS 化

## Context

`search_tag_governance_extension_design.md` 第九章 9.1 的 **Phase 1** = §四 模块 A（搜索过滤与排序，S1/S3/S4/S5/S6/S7）+ §4.5（列表侧 tagId 内存 IN 改 EXISTS）。**无迁移**；改动文件按 9.1：`SearchController`、`SearchService(Impl)`、`SearchMapper`、新增 `SearchFilter / SearchSort / SearchFilterEcho`、`SearchPageResponse`、`SearchOverviewResponse`、`PostServiceImpl`、`QuestionServiceImpl`。验收按 9.3 Phase 1 八条 + 9.2 测试策略。基线 1,464 例 0F/0E/0S。

探查已核实的现状：`SearchMapper` 15 个方法全是 `@Select`+`<script>`（排序现为 `latest` 布尔 `<choose>`）；`SearchServiceImpl` 仅注入 mapper+userFacade，`blockedIds` 来自 `userFacade.listBlockedRelationIds(viewerId)`（SQL 内 `NOT IN`）；`BoardService.requireById`/`TagService.requireById` 已存在（20004，不校验启停——恰好符合「停用板块可过滤」）；`t_answer.is_accepted` 存在（V4 L93）；`GlobalExceptionHandler` 已把 `MethodArgumentTypeMismatchException` 兜成 400/10001；列表 tagId 内存 IN 无任何测试锁定（改 EXISTS 零破坏）；`t_answer` 查询已 INNER JOIN `t_question qn`；`Post/Qustion/Answer` 实体表名 `t_post/t_question/t_answer`。

## 实施步骤

### 1. 新增 3 个类型
- `content/support/SearchFilter.java`（NEW）：`record (Long boardId, Long tagId, Long authorId, LocalDateTime fromInclusive, LocalDateTime toExclusive, Boolean solved)` + `static none()` + `isEmpty()`——Mapper `@Param("f")` 参数对象（4.4.1 原样）。
- `content/domain/service/SearchSort.java`（NEW）：enum `RELEVANCE/LATEST/HOT/LIKES` + `fromWire`（未知 → 10001「sort 仅支持 relevance / latest / hot / likes」）+ `wire()`，仿同包 `SearchType`。
- `content/vo/SearchFilterEcho.java`（NEW）：`record (Long boardId, Long tagId, Long authorId, LocalDate from, LocalDate to, Boolean solved)`。

### 2. SearchController
- `GET /api/search/{type}`：+6 可选参数（`@Positive` boardId/tagId/authorId、`@DateTimeFormat(iso = DATE) LocalDate` from/to、`Boolean solved`），sort 正则扩为 `relevance|latest|hot|likes`；控制器把 6 参组装成 `SearchFilter` 传入新重载。`@Operation` 描述同步。
- `GET /api/search`（概览）：+同样 6 参（无 sort）。
- `from=abc` 等解析失败由既有 `MethodArgumentTypeMismatchException` 处理器 → 400/10001「请求参数不合法」，无需新增。

### 3. SearchService / SearchServiceImpl
- 接口加重载：`overview(query, limit, viewerId, SearchFilter)`、`search(query, type, page, pageSize, sort, viewerId, SearchFilter)`；**旧 3/6 参签名改 default 委托 `SearchFilter.none()`**（现有 8 个单测与全部调用方零改动）。
- Impl 注入 `BoardService` + `TagService`（`@RequiredArgsConstructor` 加字段；二者不依赖搜索，无环）。
- `search()` 流程：`requireQuery` → `SearchType.fromWire` → **resolveFilter（严格侧）**：user/tag 且 `!filter.isEmpty()` → 10001「user / tag 类型不支持内容过滤条件」；post 且 solved≠null → 10001「solved 仅适用于 question / answer」；boardId/tagId 非空 → `requireById`（404/20004）；from>to → 10001「from 不能晚于 to」；换算 `from.atStartOfDay()` / `to.plusDays(1).atStartOfDay()`（纯自然日边界，无时区换算）→ `parseSort` 返回 `SearchSort` + 适用性断言（LIKES：question → 10001「问题不支持按点赞排序」；user/tag → 10001）→ blockedIds → **authorId ∈ blockedIds 短路**：内容三类计数直接 0 不查库、列表不查（total==0 天然跳过），user/tag 计数照常 → counts 循环（内容类型带 f；全文 0→LIKE 回退两次计数都带 f，逻辑不变）→ items（`sort` 线上值字符串直传 mapper）。
- `overview()`：宽松——存在性与日期校验仍做、**不做适用性 400**；内容类型带 f 计数/取数，user/tag 原样；blocked authorId → 内容分组空+0 不查库。
- 日志纪律不变：只记 type/total/fulltext，绝不记 q/过滤 ID 之外的语义（authorId 数字本身也不记）。

### 4. SearchMapper（8 个方法签名升级）
- 6 个内容方法：`count*` 尾加 `@Param("f") SearchFilter f`；`search*` 的 `latest` 布尔替换为 `@Param("sort") String sort` + 尾加 f。
- `searchUsers`/`searchTags`：`latest` → `sort` 字符串（hot 分支：user `reputation DESC, id DESC`；tag `(post_count + question_count) DESC, id DESC`）；**不加 f**，`countUsers`/`countTags` 签名不动（user/tag 不受内容过滤影响）。
- 过滤片段 = 接口内 `static final` 文本块常量 `POST_FILTERS / QUESTION_FILTERS / ANSWER_FILTERS`，`<if test="f.xxx != null">` 拼进 `@Select`；`<script>` 内 `<`/`>` 一律 `&lt;`/`&gt;`。
- 4.2 矩阵：post→`p.board_id` / `EXISTS(t_post_tag)` / `p.author_id` / `p.published_at`；question→`qn.board_id` / `EXISTS(t_question_tag)` / `qn.author_id` / `qn.created_at` / solved→`qn.accepted_answer_id IS [NOT] NULL`；answer→`qn.board_id`（复用既有 JOIN）/ `EXISTS(t_question_tag ON a.question_id)` / `a.author_id` / `a.created_at` / solved→`qn.accepted_answer_id`。
- ORDER BY `<choose>` 白名单（4.3）：relevance=fulltext? `score DESC, published_at DESC, id DESC` : 同 latest；hot：post `p.hot_score`、question `qn.hot_score`、answer `a.is_accepted DESC, (a.upvote_count - a.downvote_count) DESC`、user `reputation`、tag `(post_count+question_count)`；likes：post `p.like_count`、answer `a.upvote_count`；**全部不含 is_pinned**。
- 硬红线：只读 `@Select`；`#{}` 禁 `${}`；`deleted = 0 AND status = 'PUBLISHED'` 原样保留；`MATCH` 列组合与 V10 完全一致；封禁作者排除与 blockedIds `NOT IN` 不动。

### 5. 响应 record 扩展（只增不改）
- `SearchPageResponse` +`(SearchFilterEcho filters, String sort)`；`SearchOverviewResponse` +`(SearchFilterEcho filters)`。
- 构造点波及：`SearchServiceImpl` 2 处 + `SearchAndRecommendationControllerTest` 4 处（补实参）。

### 6. 列表 tagId EXISTS 化（4.5）
- `PostServiceImpl` L379-391：删「selectList 查关联 ID + 空页短路」，保留 `tagService.requireById(tagId)`；L419-421 `wrapper.in(Post::getId, tagPostIds)` → `wrapper.apply("EXISTS (SELECT 1 FROM t_post_tag pt WHERE pt.post_id = t_post.id AND pt.tag_id = {0})", tagId)`。
- `QuestionServiceImpl` L360-373 / L400-402：同款 `t_question_tag qt WHERE qt.question_id = t_question.id`。
- `{0}` 占位符走预编译参数；EXISTS 天然空结果，提前短路分支删除。

## 测试（按 9.2 策略）

1. **SearchServiceImplTest**：构造器 +2 mock；8 个既有用例 stub arity 全部同步（sort 字符串 + f 尾参）；L152 `getMethod` 参数表同步为新签名；新增 ~12 例覆盖 9.3 八条（boardId/tagId 404、blocked authorId 短路且不查列表、`to` 当天包含（f.toExclusive == to+1 00:00）、from>to 400、solved 适用矩阵、likes 适用矩阵、user/tag 过滤 400、hot/likes sort 直传、概览宽松 + filters 回显）；SQL 文本断言扩展：8 个 list 方法无 `${`、含 `DELETED = 0`/`STATUS = 'PUBLISHED'`、MATCH 列组合不变、无 `IS_PINNED`、问题 SQL 无 `LIKE_COUNT`。
2. **新建 `SearchMapperFilterSqlTest`**（TagMapperTest harness：UnpooledDataSource H2 + MybatisConfiguration + addMapper + 手写最小 DDL；`fulltext=false` 的 LIKE 分支在 H2 可执行）：~8 例——各过滤维度逐个生效、solved 真/假、hot/likes 实际排序顺序（含 answer is_accepted + 净赞数）、封禁作者与过滤叠加仍排除、`f=none()` 与无过滤基线一致。
3. **SearchAndRecommendationControllerTest**：4 个既有构造点适配新 record；+转发用例（过滤参数逐字段传到 service、sort=hot 透传、游客/登录 viewerId 不变）。
4. **新建 `SearchControllerValidatedTest`**（仿 ReviewControllerValidatedTest 的 standalone MockMvc + GlobalExceptionHandler）：`sort=foo` / `boardId=-1` / `from=abc` → 400/10001。
5. **ContentListAndFavoriteBlockVisibilityTest** +2：列表 tagId 改 EXISTS 后 `wrapper.getSqlSegment()` 含 EXISTS 与 `t_post_tag`/`t_question_tag`、参数绑定值包含 tagId、`postTagMapper`/`questionTagMapper.selectList` 不再被调用。
6. README 检索能力 bullet 加一行（过滤/排序一句话）。

## 验证

1. `cd backend && ./mvnw -B -o -pl services/content-service -am test` 全绿。
2. 全量 `./mvnw -B -o verify`：13 模块 0F/0E/0S，预计 1,464 → ~1,491。
3. 清理本轮 /tmp 过程产物（测试后清理口径）。

## 明确不做

- Phase 2/3/4 内容（V51 别名与停用、标签命中 `matchedTagId`、`tag_hit`、关注 V52）：本轮搜索不引入标签匹配语义。
- 网关路由 / Sentinel / SecurityConfig / `ModerationAction`：零改动（搜索仍公开只读、无新审计动作）。
- MySQL 8.0 真实库全文分支 `EXPLAIN` 冒烟：上线前人工步骤（9.2.4），不在本轮。
- 未要求不提交 git。

## 关键约束

- 向后兼容是硬验收（9.3 第 7 条）：`f=none()` 时所有 `<if>` 片段不渲染，SQL 与现在逐字等价；旧 Service 重载保持可用。
- `CrossDomainReadOnlyMapperTest` 对新签名自动生效（方法必须仍 `@Select`-only）。
- 热度/点赞排序列必须真实存在（`p.hot_score`/`p.like_count`/`qn.hot_score`/`a.is_accepted`/`a.upvote_count`/`a.downvote_count` 均已在迁移中核实）。
- `SearchServiceImplTest` 反射 `getMethod` 与全部 Mockito stub 的参数个数必须与 mapper 新签名同步，否则 `NoSuchMethodException`。