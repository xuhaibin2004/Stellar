# New Stellar（繁星阁）「动态敏感词词库」实现现状核查与开发指导文档

> **适用范围**：`backend/common/common-core`（匹配内核）、`backend/common/common-api`（跨服务契约与审计常量）、`backend/common/common-web`（Spring 装配、同步协调与 Redis Pub/Sub 基础设施）、`backend/services/governance-service`（敏感词持久化与后台管理、内部快照端点）、`backend/services/content-service`（Flyway 迁移主库 + 内容域校验）、`backend/services/notification-service`（私信域校验）、`backend/services/identity-service`（用户名 / 昵称 / 简介校验补全）、`backend/gateway`（后台管理路由与矩阵测试）。注：当前仓库根目录仅含 `backend`，无独立前端工程目录，故本文聚焦后端实现与接口契约。  
> **核查时间**：2026-11-30。核查方式：逐文件阅读核心源码、`pom.xml` 依赖、Flyway 脚本（至 `V52`）、网关配置与全仓测试基线，所有现状结论均附源码链接。  
> **需求原文**：**动态敏感词词库：目前仅靠启动环境变量静态加载，缺敏感词表、后台增删改查 API 及动态热更新同步（Nacos / Redis Pub/Sub）。**

---

## 一、总体实现结论全景矩阵

对照动态敏感词词库的 6 个核心能力域，当前仓库处于**「仅具备静态启动环境变量加载 + 单机暴力子串匹配 + 内容/私信写路径拦截，数据库词表、后台治理 CRUD API、跨服务实时热更新、身份资料拦截与误杀/绕过防护全部空白」**的状态：

| # | 子能力域 | 归属模块 / 服务 | 当前状态 | 已具备的可复用基础 | 核心缺口与关键工程阻断点 |
|---|---|---|---|---|---|
| D1 | **匹配内核与抗绕过 / 性能** | `common-core` | ⚠️ **静态雏形** | [SensitiveWordMatcher](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/main/java/com/stellarloft/common/sensitive/SensitiveWordMatcher.java)（零框架依赖、`final` 类、大小写不敏感子串匹配、不回显命中词） | 1. 仅支持构造期一次性 `parse`，`words` 不可变，无锁外热替换能力；<br>2. `O(\|text\| × N)` 双层暴力 `String#contains`，万级词表下长正文 CPU 线性退化；<br>3. 无 NFKC 全半角与零宽隐形字符（`\u200B` 等）归一化；<br>4. 缺 `WHOLE_WORD` 词边界模式（纯技术词如 `Java`/`Class`/`Pass` 易被短英文敏感词误杀） |
| D2 | **Spring 装配与配置体系** | `common-web` + 5 业务服务 | ⚠️ **仅启动环境变量** | [SensitiveWordMatcherConfiguration](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/SensitiveWordMatcherConfiguration.java)（`@ConditionalOnMissingBean`，自动注入 5 个 Web 服务） | 1. 启动后 `@Value("${stellar.moderation.sensitive-words:}")` 永远冻结；<br>2. **YAML 键碰撞风险**：`stellar.moderation.sensitive-words` 已作为标量字符串使用（`content` L141、`notification` L108），动态扩展配置必须使用独立兄弟前缀 `stellar.moderation.sensitive-lexicon.*`；<br>3. `identity` / `governance` / `mail` 的 `application.yml` 未显式声明任何敏感词同步配置 |
| D3 | **数据库敏感词表与版本控制** | `content-service` (Flyway) + `governance-service` | ❌ **未实现** | Flyway 单点迁移（`V1–V52`，跳过 `V44`）；`t_moderation_log`（`V5`+`V34`）；`ModerationTargetType`（`VARCHAR(16)`） | 1. 无敏感词主表 `t_sensitive_word` 与版本号/纪元锁表 `t_sensitive_word_meta`；<br>2. [ModerationTargetType](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationTargetType.java#L17-L58) 缺少 `SENSITIVE_WORD`；<br>3. [ModerationAction#targetTypeOf](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L187-L202) 按**首个下划线**截断，`SENSITIVE_WORD_CREATE` 若不特判会错推成 `"SENSITIVE"` |
| D4 | **后台 CRUD / 批量 / 审计 / 网关** | `governance-service` + `gateway` | ❌ **未实现** | [SecurityConfig](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/config/SecurityConfig.java#L60) `/api/admin/**`；`ModerationLogService`；`AdminAnnouncementController` / `AdminTagController` 同款风格 | 1. 无 `/api/admin/sensitive-words/**` 控制器、Service、Mapper、Converter；<br>2. 无批量导入 / 批量启停 / 管理员试测 / 状态巡检 / 手动重推接口；<br>3. 审计 `detail` 与日志须严格禁止明文写入/打印敏感词；<br>4. [gateway application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L98-L102) `stellar-governance-route` 无此路径（网关无 `/api/**` 兜底，会直接 404） |
| D5 | **动态热更新同步（Redis Pub/Sub / Nacos）** | `common-web` + `governance` / `content` / `notification` / `identity` | ❌ **未实现** | `common-web` 已含 `StringRedisTemplate` 与双开关 `stellar.redis.enabled`；[SseBroadcastConfiguration](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/config/SseBroadcastConfiguration.java) & [ResilientSseBroadcastManager](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/ResilientSseBroadcastManager.java) 已验证弹性 Redis 订阅；`gateway` 已验证 `nacos-config` | 1. **边界限制**：[backend/pom.xml#L42](file:///D:/项目/Project/New%20Stellar/backend/pom.xml#L42) 规定 `common` 层不引入 Spring Cloud（无 OpenFeign / Nacos），因此 `common-web` 只能提供纯 Redis + 协调抽象与 SPI；<br>2. 5 个业务服务目前只配了 `nacos-discovery`，均未接入 `nacos-config`；<br>3. 缺少 `GET /internal/sensitive-words/snapshot` 内部快照契约、Redis Pub/Sub 频道广播与 `STELLAR_REDIS_ENABLED=false` 下的周期版本号对账兜底；<br>4. 需防护 5 服务 `*BootstrapSmokeTest` 在 H2 无表 / Nacos 关闭 / Redis 关闭场景下启动崩溃 |
| D6 | **业务写路径拦截覆盖度** | `content` + `notification` + `identity` | ⚠️ **2/3 服务覆盖** | `content` 7 处（帖/问/答/三类评论/标签名与别名）已接；`notification` 私信已接；统一返回 `400/10001`「内容包含敏感词，请修改后重试」 | 1. **`identity-service` 完全空白**：注册用户名 `AuthService#register`、个人资料修改 `UserServiceImpl#updateMyProfile`（`nickname`/`bio`/`techTags`）、OAuth 首次建号昵称/简介均未接入敏感词检查；<br>2. 需显式保持 `AnnouncementServiceImpl`（管理员公告）与 `ReportServiceImpl`（举报举证原文）豁免 |

**总结论**：动态词库的「数据库存储 + 后台运维 API + 跨服务热同步 + 匹配算法升级 + 身份域拦截」**整体尚未开发**；但工程底座（`SensitiveContentGuard` 统一门卫、`common-web` 自动装配、Redis 弹性 Pub/Sub 模板、同事务治理审计、`X-Internal-Token` 内部 Feign、`V1..V52` 迁移规范）已经高度成熟。按本文四阶段方案可在不破坏任何现有测试与架构门禁的前提下平滑落地。

### 1.1 当前构建与测试基线

依据 [backend/README.md#L890-L893](file:///D:/项目/Project/New%20Stellar/backend/README.md#L890-L893) 与全量 `.\mvnw.cmd -B -o verify` 验证基线：13 个 Maven 模块合计 **1,639 个测试用例**（268 个测试类，0 失败 / 0 错误 / 0 跳过）：

| 模块 / 领域 | 当前用例数 | 与本功能直接相关的现有测试与门禁 |
|---|---:|---|
| `common-core` | 41 | `CorePurityTest`（零框架依赖门禁）、[SensitiveWordMatcherTest](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/test/java/com/stellarloft/common/sensitive/SensitiveWordMatcherTest.java)（8 `@Test`） |
| `common-api` | 30 | `ApiPurityTest`（零框架依赖门禁）、[ModerationActionTest](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/test/java/com/stellarloft/moderation/api/ModerationActionTest.java)（审计动作与目标类型全集约束） |
| `common-web` | 115 | [SensitiveWordMatcherConfigurationTest](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/test/java/com/stellarloft/common/config/SensitiveWordMatcherConfigurationTest.java)（3 `@Test`）、`ReadWriteDataSourceConfigurationTest`、`CacheSupportConfigurationTest` |
| `common-security` | 57 | `InternalTokenFilterTest`、`InternalTokenGuardTest` |
| `mail-service` | 69 | [ArchitectureGateTest](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/test/java/com/stellarloft/mail/architecture/ArchitectureGateTest.java)（全局跨服务分层/Converter/契约门禁）、`MailBootstrapSmokeTest` |
| `content-service` | 446 | `ContentBootstrapSmokeTest`、`TagServiceImplTest`、`TagMapperTest`、`TagGovernanceMigrationTest`、`TagFollowMigrationTest`（均直接构造 `new SensitiveWordMatcher(...)`） |
| `governance-service` | 185 | `GovernanceBootstrapSmokeTest`、`AdminLogControllerTest`、`AdminAnnouncementControllerTest` |
| `identity-service` | 366 | `IdentityBootstrapSmokeTest`、`AuthServiceRegisterConflictTest`、`UserServiceImpl*Test` |
| `notification-service` | 177 | `NotificationBootstrapSmokeTest`、`ResilientSseBroadcastManagerTest`、`MessageServiceImpl*Test` |
| `gateway` | 153 | [GatewayCorsDedupeAndPathMatrixTest](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayCorsDedupeAndPathMatrixTest.java)、[GatewayBootstrapTest](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayBootstrapTest.java) |

> [!NOTE]
> Flyway 迁移脚本目前最大到 **`V52__tag_follow.sql`**（`V44` 为历史空号，**禁止回填**）。本功能新增迁移脚本从 **`V53`** 开始。

---

## 二、现状深度逐项核查（代码证据链）

### 2.1 `common-core` 匹配内核

- [SensitiveWordMatcher.java#L17-L61](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/main/java/com/stellarloft/common/sensitive/SensitiveWordMatcher.java#L17-L61)：
  - 构造器 `public SensitiveWordMatcher(String configured)` 直接将逗号分隔字符串拆分为 `private final List<String> words`（trim → 去空 → `toLowerCase(Locale.ROOT)` → `distinct()`）。
  - `contains(String... texts)` 对每个非空入参做 `text.toLowerCase(Locale.ROOT)` 后遍历 `words`，逐词调用 `lower.contains(word)`。
  - **局限性**：
    1. 词表一旦在构造期生成就**完全不可变**，没有任何刷新入口或版本标记；
    2. 时间复杂度 `O(|text| × N)`（帖子正文上限 10 万字时，若有 5,000 个敏感词，最坏情况单次提交需做数亿次字符比较）；
    3. 未做 Unicode NFKC 归一（全角 `"ＡＤ"`、带圈字符等无法匹配 `"ad"`），也未剥离零宽空格（`\u200B`/`\uFEFF`）绕过；
    4. 仅支持任意子串 `contains`，对短英文违禁词无法启用词边界判定（如拦截 `"av"` 会误杀 `"Java"`、`"Maven"`，拦截 `"ass"` 会误杀 `"Class"`、`"Pass"`）。
- [CorePurityTest.java#L26-L60](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/test/java/com/stellarloft/common/architecture/CorePurityTest.java#L26-L60)：强制 `common-core` 主源码**禁止任何 Spring / Jackson / MyBatis / Lombok / Servlet / Jakarta import**，匹配内核改进必须保持纯 JDK 实现。

### 2.2 `common-web` Spring 装配与各服务配置

- [SensitiveWordMatcherConfiguration.java#L20-L36](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/SensitiveWordMatcherConfiguration.java#L20-L36)：
  - 通过 `@Bean @ConditionalOnMissingBean` 读取 `@Value("${stellar.moderation.sensitive-words:}") String configured` 注册全局唯一的 `SensitiveWordMatcher`。
  - 严格遵守日志保密纪律（`L31-L32`）：`if (matcher.wordCount() > 0) log.info("敏感词过滤已启用: wordCount={}", matcher.wordCount());`，**不打印敏感词内容**。
- 各服务现状扫描范围：5 个业务服务的启动类（如 [StellarLoftApplication](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/StellarLoftApplication.java#L15-L16)、[StellarGovernanceApplication](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/StellarGovernanceApplication.java#L12)、[StellarIdentityApplication](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/StellarIdentityApplication.java#L11)、[StellarNotificationApplication](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/StellarNotificationApplication.java#L11)、[StellarMailApplication](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/StellarMailApplication.java#L11)）均包含 `scanBasePackages = "com.stellarloft.common"`，因此都会自动获得 `SensitiveWordMatcher` Bean。
- 各服务 `application.yml` 配置差异：
  - [content application.yml#L138-L141](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/application.yml#L138-L141) 与 [notification application.yml#L105-L108](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/resources/application.yml#L105-L108) 均把 `stellar.moderation.sensitive-words` 配成了**标量字符串** `${STELLAR_SENSITIVE_WORDS:}`（注：`content` 配置注释 `L140` 仍写了旧类名 `SensitiveWordChecker`，后续可一并修正）；
  - [identity application.yml](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/resources/application.yml)、[governance application.yml](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/resources/application.yml)、[mail application.yml](file:///D:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/resources/application.yml) 未显式配置该键，按默认空串装入 0 词放行 Bean。

### 2.3 业务服务敏感词拦截现状覆盖图

| 服务 | 门卫类 / 注入状态 | 已覆盖写入路径 | 未覆盖 / 刻意豁免路径 |
|---|---|---|---|
| **content-service** | ✅ [SensitiveContentGuard](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/domain/service/SensitiveContentGuard.java)（`REJECT_MESSAGE` 固定返回 `400/10001`） | 1. 帖子创建 / 编辑 / 草稿发布（[PostServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostServiceImpl.java#L112) `L112/174/290/310`）；<br>2. 问题创建 / 编辑（[QuestionServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionServiceImpl.java#L116) `L116/170`）；<br>3. 回答创建 / 编辑（[AnswerServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerServiceImpl.java#L126) `L126/177`）；<br>4. 帖子评论（[CommentServiceImpl#L111](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/CommentServiceImpl.java#L111)）；<br>5. 回答评论（[AnswerCommentServiceImpl#L117](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/AnswerCommentServiceImpl.java#L117)）；<br>6. 问题评论（[QuestionCommentServiceImpl#L113](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionCommentServiceImpl.java#L113)）；<br>7. 标签自动新建 / 管理员建标签 / 改名 / 别名（[TagServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L211) `L211/357/361/412/487`） | 板块名称/简介（[BoardServiceImpl](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/BoardServiceImpl.java)，仅 ADMIN）与标签 `description`（仅 ADMIN）未过敏感词 |
| **notification-service** | ✅ [SensitiveContentGuard](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/domain/service/SensitiveContentGuard.java)（与 content 口径一致） | 发送私信正文（[MessageServiceImpl#L643](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L643)） | 站内通知均为系统模板触发，无用户自由文本入口 |
| **identity-service** | ❌ **未建门卫类、全服务零调用**（容器内仅被动挂一个 0 词 Bean） | 无 | **缺口**：<br>• 注册 `username`（[AuthService#L114-L162](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L114-L162)）；<br>• 个人资料修改 `nickname / bio / techTags`（[UserServiceImpl#L196-L229](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L196-L229)）；<br>• OAuth 首次自动建号（[OAuthAccountProvisioner#L33-L55](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/OAuthAccountProvisioner.java#L33-L55)） |
| **governance-service** | 无 UGC 门卫 | — | **刻意豁免**：<br>• 公告是管理员内容，明确不过敏感词（[AnnouncementServiceImpl#L56](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/AnnouncementServiceImpl.java#L56)）；<br>• 举报描述（[ReportServiceImpl#L91-L110](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/ReportServiceImpl.java#L91-L110)）是用户举证原文，不可因引用违规内容而拒绝举报 |
| **mail-service** | 无 UGC 门卫 | — | 纯发信执行层，无终端用户自由文本入库接口 |

### 2.4 数据库、审计、网关与中间件基础设施核查

1. **数据库现状**：最新迁移为 [V52__tag_follow.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V52__tag_follow.sql)，全库没有任何敏感词表。过渡期 5 服务共用 `stellarloft` 库，但 [backend/README.md#L542-L555](file:///D:/项目/Project/New%20Stellar/backend/README.md#L542-L555) 严格限制跨域直连表范围：当前仅 `StatisticsMapper` / `SearchMapper` / `RecommendationMapper` / `MailUserDirectoryMapper` 四处白名单只读跨域。
2. **审计目标与动作前缀陷阱**：
   - `t_moderation_log`（[V5#L95-L108](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V5__init_moderation.sql#L95-L108)）中 `target_type` 为 `VARCHAR(16)`，`action` 为 `VARCHAR(32)`。
   - [ModerationAction.java#L187-L202](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java#L187-L202) 默认按**首个下划线前缀**推算 `targetType`。`SENSITIVE_WORD_CREATE` 若不预先做前缀匹配（类似 `ANSWER_COMMENT_` 与 `QUESTION_COMMENT_` 的特判），会被误推为 `"SENSITIVE"`！
3. **Nacos 与 Redis 实际装配现状**：
   - [backend/pom.xml#L42](file:///D:/项目/Project/New%20Stellar/backend/pom.xml#L42) 明确注释「当前 common 层不引入 Cloud 依赖」；
   - 仅 [gateway/pom.xml#L32-L34](file:///D:/项目/Project/New%20Stellar/backend/gateway/pom.xml#L32-L34) 引入了 `spring-cloud-starter-alibaba-nacos-config`；5 个业务服务均只引入 `spring-cloud-starter-alibaba-nacos-discovery` 与 `spring-cloud-starter-openfeign`（见 [governance-service/pom.xml](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/pom.xml)、[content-service/pom.xml](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/pom.xml)）。
   - Redis 支撑与 Pub/Sub 已全站就绪：`common-web` 已提供 `StringRedisTemplate` 与 `stellar.redis.enabled` 开关（[RedisSupportConfiguration](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/RedisSupportConfiguration.java)）；`notification-service` 已提供弹性订阅容错范式 [ResilientSseBroadcastManager](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/ResilientSseBroadcastManager.java)（启动期 Redis 失联不阻塞、后台重试、状态健康巡检）。
4. **网关路由现状**：[gateway application.yml#L98-L108](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L98-L108) `stellar-governance-route`（`order: 4`）采用显式路径白名单，不含 `/api/admin/sensitive-words/**`，且网关刻意不设 `/api/**` 兜底，必须显式补充路由并同步更新 [GatewayCorsDedupeAndPathMatrixTest](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayCorsDedupeAndPathMatrixTest.java)。

---

## 三、架构约束与全局硬红线（开发前必读）

以下 9 条约束直接关联现有 CI 门禁或生产稳定性，**任何一条违反都会在 `.\mvnw.cmd -B -o verify` 或线上环境造成阻断**：

1. **敏感词绝不外泄红线**：
   - 前端拒收提示继续固定为 `400 / 10001`「`内容包含敏感词，请修改后重试`」，**禁止在错误提示中回显命中词或命中位置**；
   - **禁止**在任何应用日志（`INFO / WARN / DEBUG`）、Redis Pub/Sub 消息载荷、Micrometer Tag、异常堆栈中打印或传输敏感词原文；日志只记 `wordId / wordCount / version / category / active`。
2. **公共层依赖边界（`CorePurityTest` / `ApiPurityTest`）**：
   - `common-core` 与 `common-api` 严格零框架依赖；
   - `common-web` **禁止引入 Spring Cloud / OpenFeign / Nacos**（遵守 `backend/pom.xml#L42`），跨服务调用治理接口必须通过「`common-web` 定义纯 Java SPI 接口 + 各业务服务用已有 OpenFeign 实现并携带 `X-Internal-Token`（与各自 `*FeignSupportConfig` 保持子上下文隔离，不加 `@Configuration`）」。
3. **服务分层与 Entity/Converter 门禁（`ArchitectureGateTest`）**：
   - Controller 禁止直接注入 Mapper；`*ServiceImpl` 必须位于 `service/impl`；`*Mapper` 必须位于 `map`；跨服务 import 仅允许 `api` / `event`；
   - **每建一个 `entity/*.java` 类，必须在同服务 `converter/` 下配套 `*Converter.java`**（例如 `SensitiveWord` → `SensitiveWordConverter`）。对无需外部转换的单行版本表 `t_sensitive_word_meta`，建议只放 Mapper 注解 SQL 读写标量 `Long`，避免为了计数小表硬凑 Entity。
4. **Flyway 单点迁移与 H2 双兼容（`V53`）**：
   - 迁移脚本只能放 `backend/services/content-service/src/main/resources/db/migration/V53__dynamic_sensitive_words.sql`（其余 4 服务保持 `flyway.enabled=false`）；
   - **`CREATE TABLE` / `ALTER TABLE` 内的索引严禁写索引级 `COMMENT '...'`**（H2 2.3.x `MODE=MySQL` 会报 `42001` 语法错误，见 `V51`/`V52` 注释），只保留列级和表级注释；不用 MySQL 专有 `GENERATED ALWAYS AS ... VIRTUAL` 列保证 H2 忠实建表可执行。
5. **无条件守护 5 个 `*BootstrapSmokeTest` 启动绿灯**：
   - 5 个服务的全容器冒烟测试均配置 `spring.flyway.enabled=false`（H2 无任何业务表）、`spring.cloud.nacos.discovery.enabled=false`、`stellar.redis.enabled=false`、`spring.task.scheduling.enabled=false`。
   - **启动加载器（`ApplicationReadyEvent`）严禁 fail-fast 抛异常**：遇到 DB 表不存在（`DataAccessException`）或下游治理服务不可达时，必须 fail-open 捕获并保留 `stellar.moderation.sensitive-words` 静态环境变量基线，仅打限频日志。
6. **YAML 配置键防撞红线**：
   - `stellar.moderation.sensitive-words` 在多处已作为**标量 String** 绑定；**严禁**在同一键下再挂 `.enabled`、`.sync-interval-ms` 等子键（Spring YAML 会直接报绑定冲突）。所有动态词库同步参数统一归入 **`stellar.moderation.sensitive-lexicon.*`**。
7. **审计枚举与列宽一致性（`ModerationActionTest`）**：
   - `ModerationTargetType.SENSITIVE_WORD = "SENSITIVE_WORD"` 长度 `14 ≤ VARCHAR(16)`；所有新动作常量长度 `≤ VARCHAR(32)`；
   - `ModerationAction.targetTypeOf` 必须先判断 `action.startsWith(ModerationTargetType.SENSITIVE_WORD + "_")`，否则按第一个下划线切分会出错；所有 `SENSITIVE_WORD_*` 动作必须加入独立类别 `"SENSITIVE_WORD"` 并同步补齐 `ModerationActionTest`。
8. **读写分离兼容（`ReadWriteDataSourceConfiguration`）**：
   - 治理服务的 `/internal/sensitive-words/snapshot` 与后台列表读取均标 `@Transactional(readOnly = true)`；
   - 所有涉及版本表行锁 `FOR UPDATE` 或写入 `t_sensitive_word` / `t_sensitive_word_meta` / `t_moderation_log` 的方法**严禁**标 `readOnly = true`。
9. **跨服务独立部署与白名单纪律**：
   - 通过 `governance-service` `/internal/sensitive-words/snapshot` RPC 同步，**不把 `t_sensitive_word` 塞进共享库跨域只读白名单**，保持面向「五库垂直拆分」零改造演进能力；仅 `governance-service` 本服务使用本地只读加载。

---

## 四、总体技术选型与热更新同步方案（Redis Pub/Sub vs Nacos 深度对比）

### 4.1 方案对比与最终选型决策

围绕「**词表存储在哪**」与「**多实例如何感知热更新**」两个维度，评估仓库现有的三种路线：

| 方案维度 | 方案 1（**推荐主方案**：DB 主表 + 内部快照 + Redis Pub/Sub 信号 + 周期对账） | 方案 2（Nacos Config 存储全量词表 + `@RefreshScope` / Listener） | 方案 3（DB 主表 + Nacos Config 仅做版本号信号通道，无 Redis 集群备选） |
|---|---|---|---|
| **词库持久化与运维能力** | MySQL `t_sensitive_word` 支持分类、匹配模式、启停、备注、分页检索、唯一键防重与 `t_moderation_log` 同事务联动 | 无行级 CRUD，万级词条塞进单份 YAML/JSON 导致 Nacos 配置膨胀；无法记录单条操作审计与停用历史 | MySQL 持久化完整，兼顾关系检索与治理审计 |
| **敏感词保密性** | Redis Pub/Sub **只传 `{version}` 数字信号**（不传词条）；快照走内网 `X-Internal-Token` 通道，不留 Nacos 历史明文快照 | 敏感词全量明文暴露在 Nacos 控制台配置与历史版本 diff 中 | Nacos 仅存 `{"version": 42}`，不暴露词条 |
| **依赖改动与容器侵入** | **零新增 POM 依赖**（复用 `common-web` 既有 Redis + 各服务已有 OpenFeign / `nacos-discovery`） | 需给 4 个服务引入 `nacos-config`、`@RefreshScope` 与 Nacos 写权限 ACL；且会破坏 `ApplicationContext` 懒重建 | 需给 4 个服务引入 `nacos-config` 及 `import-check.enabled=false`、`BootstrapSmokeTest` 测试开关 |
| **容错与降级一致性** | Redis 正常时亚秒级生效；Redis 丢包 / 宕机 / `STELLAR_REDIS_ENABLED=false` 时由「版本号比对周期轮询（30s）」与服务自检兜底**最终一致** | 依赖 Nacos 长轮询可用；DB 若与 Nacos 双写，部分失败即造成脑裂 | 无 Redis 多实例部署时仍能秒级推送，仍需周期轮询防 Nacos `publishConfig` 失败 |

**拍板结论**：
1. **主方案采用「方案 1」**：`governance-service` 持久化 `t_sensitive_word` + 单行版本表 `t_sensitive_word_meta` 作为全站唯一真相源；消费端通过 `GET /internal/sensitive-words/snapshot?afterVersion={v}` 拉取并合并本地静态环境变量基线（`staticRules ∪ dynamicRules`）；实时分发采用 **Redis Pub/Sub（频道 `stellar:sensitive-words:reload`，仅发版本号信号）+ 定时周期版本号对账**。
2. **Nacos 协同定位（两层边界）**：
   - **当前定位（推荐标配）**：Nacos 继续承担各服务发现（`stellar-governance` 地址解析），若团队后续为业务服务接入 `nacos-config`，Nacos 应只用来下发**紧急静态热补丁词条**（`stellar.moderation.sensitive-words`）或**调优参数**（`sync-interval-ms`、`check-identity`），不作为主词表存储；
   - **无 Redis 多实例备选接入（方案 3）**：若线上环境明确设置 `STELLAR_REDIS_ENABLED=false` 又希望多实例不等待 30s 轮询，本文第 `6.4` 节给出即插即用的 Nacos `ConfigService` 版本信号扩展点（同样只推 `{version}`，不影响主方案任何契约）。

### 4.2 热更新架构与时序全景

```mermaid
flowchart LR
    Admin["Admin 后台 (/api/admin/sensitive-words/**)"] -->|"HTTP JWT (ADMIN)"| GW["API 网关 (stellar-governance-route)"]
    GW -->|"lb://stellar-governance"| GOV["governance-service (写 t_sensitive_word + t_sensitive_word_meta + t_moderation_log)"]
    GOV -->|"事务提交后发布 {version} (无词原文)"| REDIS[("Redis Pub/Sub<br/>stellar:sensitive-words:reload")]
    GOV -.->|"可选备选 (无 Redis 多实例)"| NACOS[("Nacos Config<br/>仅存 {version}")]
    REDIS -->|"弹性订阅推送 (抖动 0-300ms)"| SYNC["content / notification / identity<br/>SensitiveWordSyncCoordinator"]
    SYNC -->|"GET /internal/sensitive-words/snapshot?afterVersion=v<br/>(X-Internal-Token)"| GOV
    POLL["30s 周期版本对账 (@Scheduled)<br/>Redis 停服或 STELLAR_REDIS_ENABLED=false 兜底"] --> SYNC
    SYNC -->|"off-lock 编译 AcAutomaton 后 CAS 指针切换"| MATCHER["SensitiveWordMatcher<br/>(staticRules ∪ dynamicRules)"]
```

```mermaid
sequenceDiagram
    autonumber
    participant Admin as "管理员 (ADMIN)"
    participant Gov as "governance-service"
    participant DB as "MySQL (stellarloft)"
    participant Redis as "Redis Pub/Sub"
    participant Sub as "content / notification / identity"

    Admin->>Gov: "POST /api/admin/sensitive-words (新增/编辑/启停/导入)"
    Gov->>DB: "开启本地写事务: UPDATE/SELECT t_sensitive_word_meta WHERE id=1 FOR UPDATE"
    Gov->>DB: "写 t_sensitive_word + version+1 + 写 t_moderation_log"
    DB-->>Gov: "事务 COMMIT (持有行锁至提交，保证版本号单调无倒挂)"
    Gov->>Gov: "TransactionSynchronization.afterCommit: 本地 Matcher 立即热刷新"
    Gov-->>Admin: "返回 201 / 200 (接口绝不依赖 Redis 成功才返回)"
    Gov-)Redis: "convertAndSend(channel, {version: N}) (fail-open 限频 WARN)"
    Redis-)Sub: "收到信号: 判断 msg.version > localVersion"
    Sub->>Sub: "Single-Flight + 随机抖动 0..300ms 防惊群"
    Sub->>Gov: "GET /internal/sensitive-words/snapshot?afterVersion=localVersion"
    Gov->>DB: "@Transactional(readOnly=true) 一致性快照读 meta 与 active words"
    Gov-->>Sub: "若 version 更高则返回全量有效规则; 否则 changed=false (O(1))"
    Sub->>Sub: "后台线程编译新 AcAutomaton，原子切换 AtomicReference"
```

---

## 五、数据库设计（Phase 1：`V53__dynamic_sensitive_words.sql`）

脚本路径：`backend/services/content-service/src/main/resources/db/migration/V53__dynamic_sensitive_words.sql`。

### 5.1 表结构与并发版本号设计说明

1. **`t_sensitive_word`（敏感词主表）**：
   - 采用 **`word`（展示原文）+ `normalized_word`（NFKC + 去零宽 + 小写后的规范词）** 双列，唯一键建在 `uk_sensitive_word_norm (normalized_word)`（MySQL `utf8mb4_0900_ai_ci`；H2 测试 DDL 建表使用 `VARCHAR_IGNORECASE(64)` 模拟不区分大小写）。这样可以彻底拦截仅改大小写或全半角、插入零宽字符的重复入库。
   - **生命周期约定（不建 `deleted` 列）**：参照 [Tag](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/entity/Tag.java) 与 [TagAlias](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/entity/TagAlias.java) 约定，需要临时下线某个词时通过 `is_active = 0` **停用保留**；删除接口执行**物理删除**（释放唯一键以便后续可重新录入同名词汇），完整操作轨迹永久保存在不可篡改的 `t_moderation_log`。
2. **`t_sensitive_word_meta`（单行版本与写锁表）**：
   - 预置固定唯一行 `id = 1, version = 1`。
   - **为什么不能用 `MAX(updated_at)` 或 `COUNT(*)` 充当版本**：① 词数不变的改词或一启一停会令 `COUNT(*)` 失真；② MySQL `DATETIME` 仅精确到秒且并发事务存在「先生成时间戳的后提交」倒挂问题；③ 任何写事务更新 `WHERE id = 1` 时即持有 InnoDB 排他行锁直至提交，**从数据库底层保证词表变更提交顺序与 `version` 递增顺序严格一致**；④ 消费端周期对账传 `?afterVersion=v` 时，服务端只查单行主键（`< 1ms`），无变更直接返回空列表不扫 `t_sensitive_word`。

### 5.2 完整 DDL（MySQL 8.0 / H2 `MODE=MySQL` 双兼容）

```sql
-- =============================================================
-- V53：动态敏感词词库与版本号元数据
-- 背景：敏感词此前仅靠启动环境变量 STELLAR_SENSITIVE_WORDS 静态加载，
--       缺少持久化词表、后台治理入口与跨服务热更新机制。
-- 说明：遵循 V51/V52 H2 兼容口径——不写索引级 COMMENT 子句，仅保留列级与表级 COMMENT；
--       is_active=0 表示临时停用保留，DELETE 为物理删除（历史审计留在 t_moderation_log）。
-- =============================================================

CREATE TABLE t_sensitive_word
(
    id              BIGINT       NOT NULL COMMENT '雪花 ID',
    word            VARCHAR(64)  NOT NULL COMMENT '管理员录入词条（去首尾空白）',
    normalized_word VARCHAR(64)  NOT NULL COMMENT '归一化词条（NFKC + 去零宽 + 小写；唯一键防变体重复）',
    category        VARCHAR(24)  NOT NULL DEFAULT 'OTHER' COMMENT '分类：ABUSE / PORNOGRAPHY / ILLEGAL / ADVERTISEMENT / SPAM / OTHER',
    match_mode      VARCHAR(16)  NOT NULL DEFAULT 'CONTAINS' COMMENT '匹配模式：CONTAINS（子串）/ WHOLE_WORD（ASCII 整词边界）',
    is_active       TINYINT      NOT NULL DEFAULT 1 COMMENT '状态：1 启用 / 0 停用（停用后不参与拦截，保留记录）',
    source          VARCHAR(16)  NOT NULL DEFAULT 'MANUAL' COMMENT '来源：MANUAL（单个录入）/ IMPORT（批量导入）',
    remark          VARCHAR(200) NULL COMMENT '管理员备注（误杀说明/来源工单等）',
    created_by      BIGINT       NOT NULL COMMENT '创建管理员 ID',
    updated_by      BIGINT       NOT NULL COMMENT '最近修改管理员 ID',
    created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (id),
    UNIQUE KEY uk_sensitive_word_norm (normalized_word),
    KEY idx_sensitive_word_active_id (is_active, id),
    KEY idx_sensitive_word_cat_active (category, is_active, id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='动态敏感词词库';

CREATE TABLE t_sensitive_word_meta
(
    id         TINYINT  NOT NULL COMMENT '固定主键 1（串行化写事务版本递增，防止并发提交版本号倒挂）',
    version    BIGINT   NOT NULL DEFAULT 1 COMMENT '单调递增词库版本号（任一增删改/启停/导入提交前 +1）',
    updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '最近变更时间',
    PRIMARY KEY (id)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_0900_ai_ci COMMENT ='动态敏感词词库全局版本元数据';

INSERT INTO t_sensitive_word_meta (id, version)
VALUES (1, 1);
```

---

## 六、契约层、匹配内核与动态热更新引擎设计（Phase 1 & Phase 2）

### 6.1 `common-core`：无锁快照 + Aho-Corasick 自动机升级（Phase 1）

全部位于 `backend/common/common-core/src/main/java/com/stellarloft/common/sensitive/`，**严格零框架依赖**：

1. **`SensitiveWordNormalizer.java`**：
   - `normalize(String raw)`：
     1. 若为 `null` 或空串返回 `""`；
     2. 使用 `java.text.Normalizer.normalize(raw, Normalizer.Form.NFKC)` 将全角字母数字与兼容字符归一（如 `"Ｓｐａｍ"` → `"Spam"`，`"２Ｂ"` → `"2B"`）；
     3. 剥离零宽与不可见格式干扰符（`\u200B`, `\u200C`, `\u200D`, `\u2060`, `\uFEFF`, `\u00AD`）；
     4. `toLowerCase(Locale.ROOT)`。
   - `normalizeWord(String raw)`：先执行 `trim()` 再做 `normalize(...)`。
   - **向后兼容验证**：[SensitiveWordMatcherTest](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/test/java/com/stellarloft/common/sensitive/SensitiveWordMatcherTest.java) 的全部 8 个现有用例（`"Spam"`, `"赌博"`, `" a ,, ,A ,b "`, `"广告,违规,敏感"`）经过该归一化结果完全不变。

2. **`MatchMode.java` 与 `SensitiveWordRule.java`**：
   - `MatchMode` 枚举：`CONTAINS`（默认，子串包含）、`WHOLE_WORD`（词边界匹配：仅当命中区间 `[start, end)` 在归一化文本中前一位 `start - 1` 与后一位 `end` **均不是 ASCII 字母或数字 `[a-z0-9]`** 时判定为命中）。
   - **技术社区防误杀验证**：若规则为 `("av", CONTAINS)` 会误杀 `"Java"` / `"Maven"`；改为 `("av", WHOLE_WORD)` 则 `"Java"`、`"Maven"` 放行，而 `"watch av now"`、`"av!"`、`"免费av视频"`（中文非 `[a-z0-9]` 边界）均准确拦截！若同一词条同时出现在静态基线与动态规则中，`CONTAINS` 优先覆盖 `WHOLE_WORD`（从严合并）。

3. **`AhoCorasickAutomaton.java`（包级私有不可变编译快照）**：
   - 节点采用 `Map<Character, Integer>` 或扁平结构存储转移边（字符集含中日韩与 emoji，不能用固定 128 长度 ASCII 数组），构造期用 BFS 构建 `fail` 指针并记录每个状态节点命中的模式列表 `List<MatchedPattern>`（其中 `MatchedPattern` 只存 `int length` 与 `MatchMode mode`，**不依赖返回命中词文本**）；
   - `boolean matchesAny(String normalizedText)`：单遍扫过文本 `i = 0..len-1`，沿 `fail` 指针回溯验证所有当前终止模式：
     - `CONTAINS`：立即返回 `true`（早退）；
     - `WHOLE_WORD`：计算 `start = i - pattern.length() + 1`、`end = i + 1`，校验 `!isAsciiAlphaNum(text, start - 1) && !isAsciiAlphaNum(text, end)`，成立即返回 `true`；
   - 时间复杂度：构建 `O(Σ|word_i|)`，单次校验 `O(|text|)`（与词库总规模 `N` 无关！）。

4. **`SensitiveWordMatcher.java`（向后兼容 + 无锁并发热更新）**：
   - 保留现有公共签名：`public SensitiveWordMatcher(String configured)`、`public boolean contains(String... texts)`、`public int wordCount()`，确保全仓既有单测、构造调用零报错；
   - 新增内部模型与操作方法：
     - `private final List<SensitiveWordRule> staticRules;`（来自构造入参，即环境变量基线，不可变或仅通过 `refreshStaticWords` 更新）；
     - `private final AtomicReference<WordSnapshot> snapshotRef;`（`WordSnapshot` 持有 `long dynamicVersion`、`int staticWordCount`、`int dynamicWordCount`、`int effectiveWordCount`、`AhoCorasickAutomaton automaton`、`LocalDateTime loadedAt`）；
     - `public boolean contains(String... texts)`：只读取一次 `WordSnapshot current = snapshotRef.get();`，**读取路径完全无锁**；
     - `public boolean updateDynamicRules(Collection<SensitiveWordRule> dynamicRules, long version)`：在独立私有写锁 `reloadMonitor` 内校验：若 `version < current.dynamicVersion()` 直接跳过（防乱序覆盖）；若 `version == current.dynamicVersion()` 且非强制（已有该版本），直接返回 `false`；否则在**锁外或替换指针前**编译好全新的 `AhoCorasickAutomaton(merge(staticRules, dynamicRules))`，最后原子执行 `snapshotRef.set(newSnapshot)`；
     - 可观测只读 getter：`dynamicVersion()`、`effectiveWordCount()`、`dynamicWordCount()`、`staticWordCount()`、`loadedAt()`（绝不暴露词列表 getter 给业务/日志意外调用，或者仅提供内部受控状态）。

### 6.2 `common-api`：跨服务快照契约与审计动作（Phase 1）

位置：`backend/common/common-api/src/main/java/com/stellarloft/moderation/api/`（**必须零框架依赖，通过 `ApiPurityTest`**）：

1. **新增快照与信号契约**：
   - `SensitiveWordConstants.java`：
     - `REDIS_SYNC_CHANNEL = "stellar:sensitive-words:reload"`
     - `CATEGORY_ABUSE = "ABUSE"`, `CATEGORY_PORNOGRAPHY = "PORNOGRAPHY"`, `CATEGORY_ILLEGAL = "ILLEGAL"`, `CATEGORY_ADVERTISEMENT = "ADVERTISEMENT"`, `CATEGORY_SPAM = "SPAM"`, `CATEGORY_OTHER = "OTHER"`（及 `CATEGORIES` 集合、`isValidCategory`）
     - `MATCH_MODE_CONTAINS = "CONTAINS"`, `MATCH_MODE_WHOLE_WORD = "WHOLE_WORD"`（及 `MATCH_MODES`、`isValidMatchMode`）
     - `MAX_WORD_LENGTH = 64`、`MAX_REMARK_LENGTH = 200`、`MAX_BATCH_IMPORT = 500`、`MAX_BATCH_STATUS = 200`
   - `SensitiveWordSnapshot.java`：`public record SensitiveWordSnapshot(long version, LocalDateTime updatedAt, boolean changed, List<SensitiveWordEntry> words)`
   - `SensitiveWordEntry.java`：`public record SensitiveWordEntry(String normalizedWord, String matchMode)`
   - `SensitiveWordSyncSignal.java`：`public record SensitiveWordSyncSignal(long version, String publishedAt, String reason)`（仅含版本号与时间/原因，绝不含词条！）
2. **扩展审计常量**：
   - [ModerationTargetType.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationTargetType.java)：
     - 新增 `public static final String SENSITIVE_WORD = "SENSITIVE_WORD";`（14 字符 ≤ `VARCHAR(16)`），并加入 `ALL`；
   - [ModerationAction.java](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java)：
     - 新增 7 个常量（全部 ≤ 32 字符）：
       - `SENSITIVE_WORD_CREATE` (21)
       - `SENSITIVE_WORD_UPDATE` (21)
       - `SENSITIVE_WORD_ACTIVATE` (23)
       - `SENSITIVE_WORD_DEACTIVATE` (25)
       - `SENSITIVE_WORD_DELETE` (21)
       - `SENSITIVE_WORD_BATCH_IMPORT` (27)
       - `SENSITIVE_WORD_RELOAD` (21)
     - 新增 `SENSITIVE_WORD_ACTIONS` 列表；
     - 在 `isValid`、`isValidFilter`、`resolveFilter` 中加入 `"SENSITIVE_WORD"` 类别分支；
     - **关键修复**：`targetTypeOf(String action)`（`L187-L194` 处）必须在 `action.indexOf('_')` 之前显式添加：
       ```java
       if (action != null && action.startsWith(ModerationTargetType.SENSITIVE_WORD + "_")) {
           return ModerationTargetType.SENSITIVE_WORD;
       }
       ```
       （对于无单一 `targetId` 的批量导入 `SENSITIVE_WORD_BATCH_IMPORT` 与手动全量重载 `SENSITIVE_WORD_RELOAD`，落库显式写 `target_type = "SENSITIVE_WORD"`、`target_id = 0L`）。
   - 同步扩充 [ModerationActionTest](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/test/java/com/stellarloft/moderation/api/ModerationActionTest.java)，校验长度 ≤ 32、`targetTypeOf` 返回 `SENSITIVE_WORD`、按类别 `"SENSITIVE_WORD"` 与精确动作名筛选均可命中。

### 6.3 `common-web`：通用同步协调器与 Redis 弹性 Pub/Sub（Phase 2）

保持 `common-web` 不引入 Spring Cloud，在 `com.stellarloft.common.sensitive` 与 `com.stellarloft.common.config` 下构建以下组件：

1. **`SensitiveLexiconProperties.java`**（`@ConfigurationProperties(prefix = "stellar.moderation.sensitive-lexicon")`）：
   - `enabled`（默认 `true`，控制动态拉取与同步总开关；设为 `false` 时完全退回原环境变量静态模式）；
   - `syncEnabled`（默认 `true`，控制后台定时兜底轮询）；
   - `syncIntervalMs`（默认 `30_000`，周期版本对账间隔）；
   - `syncInitialDelayMs`（默认 `15_000`）；
   - `maxJitterMs`（默认 `300`，收到 Pub/Sub 广播后的随机延迟抖动上限，防 10+ 实例同时打垮 `governance-service`）；
   - `startupRetries`（默认 `true`，启动后若初次拉取因 `governance` 仍在启动而失败，按 `2s / 5s / 10s` 做有界预热重试，绝不阻塞启动）。
2. **`SensitiveWordSnapshotSupplier.java`**（SPI 接口，由参与热同步的服务注册实现 Bean）：
   - `Optional<SensitiveWordSnapshot> fetchIfUpdated(long currentVersion);`
   - 约定：上游不可达 / 迁移尚未建表 / 超时时可抛出异常由 `SensitiveWordSyncCoordinator` 统一捕获并限频 `WARN`（绝不让未捕捉异常打崩消费端启动或请求线程）。
3. **`SensitiveWordSyncPublisher.java` + 双实现**：
   - `void publishReloadSignal(long version, String reason);`
   - `RedisSensitiveWordSyncPublisher`（`@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")`）：向 `SensitiveWordConstants.REDIS_SYNC_CHANNEL`（`stellar:sensitive-words:reload`）发送 JSON `SensitiveWordSyncSignal`；Redis 故障时按每分钟一条限频 `WARN`，**绝不向上抛 500**（数据库提交已成功，消费端可由 30s 对账兜底）；
   - `NoopSensitiveWordSyncPublisher`（`@ConditionalOnMissingBean` 或 `stellar.redis.enabled=false`）：无操作实现。
4. **`SensitiveWordSyncCoordinator.java`**：
   - 被 `SensitiveWordMatcherConfiguration` 在检测到存在 `SensitiveWordSnapshotSupplier` 且 `stellar.moderation.sensitive-lexicon.enabled=true` 时激活；
   - **Single-Flight 并发合并与防抖**：内部用 `AtomicBoolean syncing` + `AtomicLong pendingTargetVersion`（或同步锁 + 限流），保证无论同时收到多少次 Pub/Sub 帧或定时器并发唤醒，同一个实例同一时刻最多发**1 次** `/internal/sensitive-words/snapshot` RPC，若执行途中又有更高版本号信号到来则自动再追平一轮；
   - **生命周期协同**：
     - `@EventListener(ApplicationReadyEvent.class)` 触发异步首拉（在守护线程/调度池中跑，避免阻塞 Spring Boot 启动线，兼容多服务并发冷启动）；
     - `@Scheduled(fixedDelayString = "${stellar.moderation.sensitive-lexicon.sync-interval-ms:30000}", initialDelayString = "${stellar.moderation.sensitive-lexicon.sync-initial-delay-ms:15000}")` 执行周期对账（在 `*BootstrapSmokeTest` 中因 `spring.task.scheduling.enabled=false` 自动停用！）；
     - 实现 `DisposableBean` 在关停时 `shutdownNow()` 内部退避抖动执行器，避免测试结束线程泄漏；
   - **Micrometer 可观测指标**：通过全局 `Metrics.globalRegistry`（可参考 `common-web` 既有 `BlockMetrics` / `OutboxMetrics` 风格，不强绑可选 Bean）暴露：
     - Gauge `stellar.sensitive.words.effective`（当前有效总词数）
     - Gauge `stellar.sensitive.words.version`（当前动态版本号）
     - Counter `stellar.sensitive.words.sync`（tags：`trigger=startup|pubsub|poll|local|nacos`, `result=updated|unchanged|failed`）
5. **`ResilientSensitiveWordSyncManager.java` + `SensitiveWordRedisSyncSubscriber.java`**：
   - 1:1 复刻经过实战检验的 `notification-service` [ResilientSseBroadcastManager](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/ResilientSseBroadcastManager.java)：
     - 仅当 `@ConditionalOnBean(SensitiveWordSnapshotSupplier.class)` + `@ConditionalOnClass({StringRedisTemplate.class, RedisMessageListenerContainer.class})` + `@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled", havingValue = "true")` + `sensitive-lexicon.enabled=true` 时注册；
     - 在配置方法内 `new RedisMessageListenerContainer()` 并局部托管（**不把裸 `RedisMessageListenerContainer` 暴露为 Spring Bean**，防止与 `notification-service` 或未来其它监听器冲突！）；
     - Redis 失联时不抛启动异常、后台 30s 重试订阅、5 分钟巡检；重连成功后主动补调一次 `coordinator.syncAsync("redis_reconnected", 0L)`，防止断连期间错过的 Pub/Sub 消息造成长时间陈旧；
     - 订阅回调反序列化 `SensitiveWordSyncSignal`，若 `signal.version() <= matcher.dynamicVersion()` 直接忽略；否则带 `0..maxJitterMs` 抖动调度 `coordinator.syncOnSignal(signal.version())`。

### 6.4 可选扩展：Nacos Config 协同与无 Redis 集群备选实现

如第 `4.1` 节选型所述，主方案已可在 `STELLAR_REDIS_ENABLED=false` 下依赖 30s 周期对账稳定运行；**若后续出现「禁用 Redis 多实例集群要求亚秒级同步」或「通过 Nacos 运维台下发紧急禁用词」诉求，按以下规范接入**：

1. **Nacos 热更新紧急基线词（零改造核心代码）**：
   - 若为 `content` / `notification` / `identity` 引入 `spring-cloud-starter-alibaba-nacos-config`，并给 `SensitiveWordMatcherConfiguration` 增加 Nacos `ConfigService` 或 Spring `EnvironmentChangeEvent` 监听：当 `stellar.moderation.sensitive-words` 键发生变化时调用 `matcher.refreshStaticWords(newEnv.getProperty("stellar.moderation.sensitive-words", ""))`；合并后依然与动态 DB 规则 `staticRules ∪ dynamicRules` 并存。
2. **Nacos Config 作为版本触发器（替代 Redis Pub/Sub）**：
   - `governance-service`、`content-service`、`notification-service`、`identity-service` 的 `pom.xml` 引入 `spring-cloud-starter-alibaba-nacos-config`（**严禁加进 `common-web`**）；
   - `governance-service` 实现可选 `NacosSensitiveWordSyncPublisher`（`@ConditionalOnClass(NacosConfigManager.class)` + `@ConditionalOnProperty(prefix = "stellar.moderation.sensitive-lexicon.nacos-sync", name = "enabled", havingValue = "true")`），在提交后向 DataId `stellar-sensitive-words-version.json` 推送 `{"version": N}`；
   - 消费服务注册 `NacosSensitiveWordSyncListener`，收到配置回调后解析 `version` 并交给同一套 `SensitiveWordSyncCoordinator.syncOnSignal(version)`。
   - **必踩避坑检查表（对照 `gateway` 实况）**：
     - 各服务 `application.yml` 必须写 `spring.cloud.nacos.config.import-check.enabled: false`（对齐 [gateway application.yml#L26-L27](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L26-L27)），否则未起 Nacos 时无法启动；
     - **全部 5 个 `*BootstrapSmokeTest`**（以及 `@SpringBootTest` 测试）必须补充 `"spring.cloud.nacos.config.enabled=false"`（对齐 [GatewayBootstrapTest#L32](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayBootstrapTest.java#L32)），否则离线单测失败！

---

## 七、治理端词库管理、内部快照与网关契约（Phase 3：`governance-service` + `gateway`）

### 7.1 后台管理 API 清单（`AdminSensitiveWordController`）

路径前缀：`/api/admin/sensitive-words`，类级鉴权 `@PreAuthorize("hasRole('ADMIN')")`（与 [AdminAnnouncementController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminAnnouncementController.java#L42)、[AdminLogController](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/controller/AdminLogController.java#L49) 同口径）。

| 方法与路径 | 请求 / 参数校验 | 响应状态与返回契约 | 审计动作与副作用 |
|---|---|---|---|
| `GET /api/admin/sensitive-words` | `keyword` (`@Size(max=64)`，匹配 `word` 或 `normalizedWord`，走 `SqlLikeSupport.escape` 防通配符注入)；`category` (`ALL` 或 6 分类之一)；`active` (`Boolean` 可空)；`matchMode` (`ALL|CONTAINS|WHOLE_WORD`)；`page` (`@Min(1)` default 1)；`pageSize` (`@Min(1) @Max(50)` default 10) | `200` `PageResult<AdminSensitiveWordItem>`（含 `id, word, normalizedWord, category, matchMode, active, source, remark, createdBy, updatedBy, createdAt, updatedAt`） | `@Transactional(readOnly = true)` 走读池；按 `updated_at DESC, id DESC` 倒序 |
| `GET /api/admin/sensitive-words/{id}` | `@Positive Long id` | `200` `AdminSensitiveWordItem`；不存在 → `404/20004` | `@Transactional(readOnly = true)` |
| `POST /api/admin/sensitive-words` | Body `SensitiveWordCreateRequest`：`word` (`@NotBlank @Size(max=64)`，归一化后非空 ≤64)、`category`（默认 `OTHER`）、`matchMode`（默认 `CONTAINS`）、`active`（默认 `true`）、`remark`（`≤200`） | **`201 Created`** `AdminSensitiveWordItem`；归一化冲突 → `409/20007`（预检查 + 捕获 `DuplicateKeyException`）；空白或超长 → `400/10001` | 锁 `meta(id=1)` → 插表 → `version+1` → 同事务写 `SENSITIVE_WORD_CREATE`；提交后**仅当 `active=true`** 或始终随 `version` 同步（为使所有节点状态一致，统一触发同步；若 `active=false` 则有效规则集不变但 `version` 前进）；广播信号 |
| `PUT /api/admin/sensitive-words/{id}` | Body `SensitiveWordUpdateRequest`（覆盖 `word`、`category`、`matchMode`、`remark`；保留既有 `isActive`） | `200` `AdminSensitiveWordItem`；不存在 → `404/20004`；归一化撞其它行 `id != targetId` → `409/20007` | 锁 `meta(id=1)` → 更新词条（重算 `normalizedWord`）→ `version+1` → `SENSITIVE_WORD_UPDATE` → 提交后本地重载 + Redis Pub/Sub |
| `POST /api/admin/sensitive-words/{id}/activate` | `@Positive Long id` | `200` `AdminSensitiveWordItem`；**幂等**（已启用时不重复递增 `version`、不重复刷写审计与广播） | 由 0→1 时：锁 `meta(id=1)` → 更新 `is_active=1` → `version+1` → `SENSITIVE_WORD_ACTIVATE` → 提交后重载与广播 |
| `POST /api/admin/sensitive-words/{id}/deactivate` | `@Positive Long id`；可选 `SensitiveWordDeactivateRequest(reason)` | `200` `AdminSensitiveWordItem`；**幂等** | 由 1→0 时：锁 `meta(id=1)` → 更新 `is_active=0` → `version+1` → `SENSITIVE_WORD_DEACTIVATE` → 提交后重载与广播 |
| `DELETE /api/admin/sensitive-words/{id}` | `@Positive Long id` | `200` `ApiResponse<Void>`；不存在 → `404/20004` | 锁 `meta(id=1)` → 物理删行 → 若之前为 `is_active=1` 或为保版号单调，统一 `version+1` → `SENSITIVE_WORD_DELETE` → 提交后重载与广播 |
| `POST /api/admin/sensitive-words/batch-import` | Body `SensitiveWordBatchImportRequest`：`words` (`@NotEmpty @Size(max=500)`)、`category`、`matchMode`、`skipDuplicates`（默认 `true`）、`remark` | `200` `SensitiveWordBatchImportResponse` (`submitted, imported, skipped, version`)；`skipDuplicates=false` 且含冲突或词条不合法时整批回滚 `409/20007` 或 `400/10001` | 批量在**单一事务**内归一化去重并过滤已存在词；仅 `imported > 0` 时递增**一次** `version`、写一条 `SENSITIVE_WORD_BATCH_IMPORT`、发送**一条** Pub/Sub 信号（绝不发 500 次事件！） |
| `POST /api/admin/sensitive-words/batch-status` | Body `{ ids (@Size(max=200)), active (boolean), reason }` | `200` `SensitiveWordBatchStatusResponse` (`requested, updated, version`) | 单事务批量更新；仅 `updated > 0` 时 `version+1`、写审计、发一次广播 |
| `POST /api/admin/sensitive-words/test` | Body `{ text (@NotBlank @Size(max=5000)) }` | `200` `SensitiveWordDryRunResponse` (`hit, matcherWordCount, dynamicVersion, matchedCategories`) — 面向 ADMIN 试词调优，先实时用 `SensitiveWordMatcher`（或支持 `includeDisabled=false` 校验） | 只读接口 `@Transactional(readOnly = true)`，**绝不写入系统日志**，避免测试样本污染日志文件 |
| `GET /api/admin/sensitive-words/status` | 无 | `200` `SensitiveWordLexiconStatusResponse` (`dbVersion, localMatcherVersion, activeCount, inactiveCount, staticBaselineCount, effectiveCount, redisSyncEnabled, lastUpdatedAt`) | `@Transactional(readOnly = true)` |
| `POST /api/admin/sensitive-words/reload` | 无 | `200` `SensitiveWordLexiconStatusResponse` | 管理员手工兜底刷新：先执行本地 `SensitiveWordSyncCoordinator.forceSync()`，再发布当前 DB `version` 至 Redis Pub/Sub，记录 `SENSITIVE_WORD_RELOAD`（`targetId = 0L`） |

> [!IMPORTANT]
> **关于 `t_moderation_log.detail` 脱敏规范**：后台管理员审计日志可通过 `/api/admin/logs/export` 导出 CSV/JSONL。因此记录 `SENSITIVE_WORD_*` 审计的 `detail` 字段时，建议只写入结构化定位元信息而非直接拼接违禁词原词（例如：`category=ABUSE, matchMode=CONTAINS, active=1, remark=xxx`；管理员需要看具体词条时按日志的 `targetId` 跳转或查询 `t_sensitive_word`，`targetId` 被删除时保留掩码预览如 `"ad***（len=6）"`）。对于批量导入记录 `imported=120, skipped=5, category=SPAM`。

### 7.2 治理侧核心实现细节与并发保证

1. **`SensitiveWordServiceImpl`**（位于 `com.stellarloft.governance.service.impl`）：
   - **锁序规则**：一切写操作进入本地事务后的第一条写 SQL 先执行 `sensitiveWordMetaMapper.incrementAndGetVersion(...)`（或先 `SELECT version FROM t_sensitive_word_meta WHERE id = 1 FOR UPDATE` 拿到排他锁，完成校验和 CRUD 后再 `UPDATE t_sensitive_word_meta SET version = version + 1, updated_at = NOW() WHERE id = 1`）：
     - **为何先锁 `meta` 再操作 `t_sensitive_word`**：当「管理员 A 修改词 X 并发布」与「管理员 B 批量导入并生成快照版本」并发执行时，先获得 `meta(id=1)` 行锁的一方先完整写完 `t_sensitive_word` 并提交 `v+1`，后一方必然在它提交之后才看到最新词表并生成 `v+2`。这不仅消除了版本号倒挂，也顺便避免了同时导入相同规范词时的校验竞态！
   - **提交后回调（直接复用 [AfterCommitExecutor](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/outbox/AfterCommitExecutor.java)）**：调用 `AfterCommitExecutor.run("sensitive-word-reload", () -> ...)`（自动在事务 `afterCommit` 执行且异常 fail-open 记 WARN，无事务时立即执行）：
     1. 先触发本机 `SensitiveWordSyncCoordinator.applySnapshot(snapshot)`（无需等待 Redis 回环，管理员所在节点当即更新完毕，立刻调 `/test` 接口保证强一致！）；
     2. 再调 `SensitiveWordSyncPublisher.publishReloadSignal(newVersion, action)` 通知全站其它服务实例。
   - **Entity & Converter 门禁**：建 `SensitiveWord` 实体对应必须同时建 `converter/SensitiveWordConverter.java`，保证 `ArchitectureGateTest#everyEntityHasConverter` 绿灯。
2. **`InternalSensitiveWordController`**（位于 `com.stellarloft.governance.controller`）：
   - `@Hidden` + `@RequestMapping("/internal/sensitive-words")`，受 `governance` [SecurityConfig](file:///D:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/config/SecurityConfig.java#L54) 的 `InternalTokenFilter`（`X-Internal-Token`）保护；
   - `GET /internal/sensitive-words/snapshot`：接收 `@RequestParam(name = "afterVersion", defaultValue = "-1") long afterVersion`；
   - **强一致只读快照（`@Transactional(readOnly = true)`）**：
     ```java
     var meta = sensitiveWordMetaMapper.selectMeta(); // SELECT version, updated_at FROM t_sensitive_word_meta WHERE id = 1
     long currentVersion = meta == null ? 0L : meta.version();
     LocalDateTime updatedAt = meta == null ? null : meta.updatedAt();
     if (afterVersion >= 0 && currentVersion <= afterVersion) {
         return new SensitiveWordSnapshot(currentVersion, updatedAt, false, List.of());
     }
     List<SensitiveWordEntry> activeRules = sensitiveWordMapper.selectActiveEntries();
     return new SensitiveWordSnapshot(currentVersion, updatedAt, true, activeRules);
     ```
     注意：两条 `SELECT` **必须在同一个 `@Transactional(readOnly = true)` 事务内执行**。在 InnoDB `REPEATABLE READ` 下，该事务首次 `SELECT` 创建单一 ReadView，保证返回的 `words` 与 `currentVersion` 严格属于同一提交快照，绝不出现「拿到 `v=10` 的版本号却混入 `v=11` 半截写入数据」的问题。

### 7.3 网关路由与矩阵测试改动（`gateway`）

1. **[gateway/src/main/resources/application.yml#L98-L102](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L98-L102)**：
   - 在 `stellar-governance-route`（`order: 4`）的 `Path=` 列表中追加 `/api/admin/sensitive-words,/api/admin/sensitive-words/**`。
2. **[GatewayCorsDedupeAndPathMatrixTest.java#L103-L133](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayCorsDedupeAndPathMatrixTest.java#L103-L133)**：
   - 在 `routesGovernanceEndpointsToStellarGovernanceRoute` 参数列表中新增：
     - `"/api/admin/sensitive-words"`
     - `"/api/admin/sensitive-words/42"`
     - `"/api/admin/sensitive-words/batch-import"`
     - `"/api/admin/sensitive-words/status"`
   - 保持 `/internal/sensitive-words/snapshot` 不匹配任何网关公开路由（维持 `leavesInternalAndDocPathsUnmatchedByPublicRoutes` 断言）。
3. **Sentinel 规则**：`/api/admin/**` 本身已走 `stellar-governance-route` 整体路由限流（300 QPS / burst 50，[stellar-gateway-gw-flow-rules.json#L84-L91](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/sentinel/stellar-gateway-gw-flow-rules.json#L84-L91)），仅管理员有权限调用，无需额外修改 `gw-api` 分组文件。

---

## 八、消费端接入、身份域补全与异常降级策略（Phase 4）

### 8.1 `content-service` 与 `notification-service` 接入（零入侵既有拦截逻辑）

两者的业务拦截入口（`PostServiceImpl`、`QuestionServiceImpl`、`AnswerServiceImpl`、三类 `CommentServiceImpl`、`TagServiceImpl`、`MessageServiceImpl`）均已依赖本地 `SensitiveContentGuard`，而 `SensitiveContentGuard` 构造注入全局单例 `SensitiveWordMatcher` Bean——**业务服务层代码无需任何修改即可立刻拥有动态词库与 Aho-Corasick 热更新能力！**

两服务仅需新增各 1 组薄适配器：
1. **Feign 契约**（例：`content` 侧 `GovernanceSensitiveWordFeignApi`、`notification` 侧同结构声明）：
   - `@FeignClient(name = "stellar-governance", contextId = "contentSensitiveWordFeignApi", path = "/internal/sensitive-words", configuration = UserFeignSupportConfig.class)`（复用既有仅带 `X-Internal-Token` 拦截器且不标 `@Configuration` 的支持类，严守 [UserFeignSupportConfig#L12-L13](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/client/UserFeignSupportConfig.java#L12-L13) 子上下文规则）；
   - 将其注册进各自的 `@EnableFeignClients` 配置类（`content` 的 [GovernanceClientConfiguration](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/config/GovernanceClientConfiguration.java)、`notification` 的 [NotificationClientConfiguration](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/config/NotificationClientConfiguration.java)）。
2. **`SensitiveWordSnapshotSupplier` 实现 Bean**：调用上述 Feign API，将返回的 `ApiResponse<SensitiveWordSnapshot>` 转为 `Optional.ofNullable(resp == null ? null : resp.data())`。

### 8.2 `identity-service` 接入（补全全站文本防线）

参考 [architecture_security_analysis_report.md#L70](file:///D:/项目/Project/New%20Stellar/architecture_security_analysis_report.md#L70) 预留演进路径，补全身份域三大入口并严谨区分「主动输入拒收」与「第三方登录兜底」：

1. **基础设施接入**：
   - 在 `identity` 下新增 `GovernanceSensitiveWordFeignApi`（复用 [NotificationFeignSupportConfig](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/client/GovernanceAccountFeignApi.java#L14) 透传 `X-Internal-Token`）并登记进 `identity` 的 [GovernanceClientConfiguration](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/GovernanceClientConfiguration.java#L12)；
   - 新增 `com.stellarloft.identity.domain.service.SensitiveContentGuard`（与 `content` / `notification` 完全一致：`assertClean(String... texts)` 命中抛 `400 / VALIDATION_FAILED(10001)`「`内容包含敏感词，请修改后重试`」，并支持 `contains(String...)` 供 OAuth 兜底清洗）。
2. **三处写入入口的精准处理口径**：

| 入口 | 检查字段 | 命中后策略 | 执行顺序与注意事项 |
|---|---|---|---|
| `AuthService#register` | `username` | **拒绝注册**（`400/10001`） | 排在 `registrationService.verifyEmailCode` 之后或**之前**？**建议放在 `verifyEmailCode` 之前、`assertRegistrationAllowed` 之后**——避免用户因为用户名含敏感词而被无端消耗掉一次邮箱验证码尝试次数！ |
| `UserServiceImpl#updateMyProfile` | `nickname`、`bio`、`distinctTags`（用户技术栈标签） | **拒绝保存**（`400/10001`） | 在查 `requireUser` / 更新数据库之前全部拦截；**兼容性要求**：参照 `MessageServiceImpl` 改造经验，在 `AuthService` 与 `UserServiceImpl` 中保留向后兼容的旧参数重载构造器（或仅补充新依赖并同步更新既有单测构造调用），确保现有 366 个 `identity-service` 单测平滑迁移 |
| `OAuthAccountProvisioner#provisionNewUser` | GitHub 返回的 `login`/`username`、`name`（昵称）、`bio`（简介） | **软兜底清洗（不阻断登录！）** | 若直接 400 阻断会导致 GitHub 主页 bio 恰好触发某个词的新用户**永久无法通过第三方登录**：<br>• 先检生成的 `username`：若包含敏感词则改用 [OAuthUsernameGenerator#fallbackUsername](file:///D:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/OAuthUsernameGenerator.java#L63)（`gh_<随机10位>`）避开；<br>• 再检生成的 `nickname`：若包含敏感词则回退为干净的 `username`；<br>• 再检 `bio`：若包含敏感词则置为 `null`。用户可正常首次登录并随后自行完善资料 |

3. **配置开关预留**：
   - 在 `identity-service` 的 `application.yml` 补齐 `stellar.moderation.sensitive-words: ${STELLAR_SENSITIVE_WORDS:}` 与 `stellar.moderation.sensitive-lexicon.*` 节点，并可在 `SensitiveContentGuard` 上挂开关 `stellar.moderation.sensitive-lexicon.identity-enabled`（默认 `true`），便于线上按需灰度开关。

### 8.3 失败降级与边界容错清单

| 异常场景 | 期望系统行为 |
|---|---|
| **`governance-service` 启动慢于 `content/notification/identity`** | 消费端 `ApplicationContext` 正常启动；先使用 `STELLAR_SENSITIVE_WORDS` 静态基线；`StartupWarmup` 按 2s / 5s / 10s 退避重拉，直到拿到 `version >= 1` 的 DB 快照 |
| **`governance-service` 临时宕机或网络抖动** | 已加载进 `AtomicReference<WordSnapshot>` 的热词库**永久留在内存继续拦截请求**；定时对账捕获 `FeignException` 限频 `WARN`，恢复后自动追平最新版本 |
| **Redis 宕机或配为 `STELLAR_REDIS_ENABLED=false`** | `ResilientSensitiveWordSyncManager` 不阻断启动（失联时后台每 30s 重试订阅，禁用 Redis 时走 `NoopSensitiveWordSyncPublisher`）；所有热更新由 `30s` 周期版本号对账完成收敛 |
| **DB 词库为空（`t_sensitive_word` 0 条启用词）** | `dynamicVersion` 仍正常生效；`SensitiveWordMatcher` 仅生效静态环境变量基线词；静态与动态均为空时 0 词全放行，零性能开销 |
| **同一敏感词从启用切为停用或删除** | `version` 严格递增；消费端以全量最新启用集覆盖旧动态集（`dynamicRules` 全量替换而非仅增量 `add`），因此**停用与删除会在 1s（Pub/Sub）或 ≤30s（轮询）内全站生效取消拦截** |

---

## 九、分阶段实施清单与验收标准（Verification Plan）

建议拆为 4 个独立可验证的 Phase 推进；**每个 Phase 结束均须运行 `Set-Location backend; .\mvnw.cmd -B -o verify` 保持全量构建与全部架构/纯洁性门禁绿灯**。

### Phase 1：数据库迁移、纯内核算法升级与跨服务契约

- **改动文件清单**：
  1. 新增迁移：[V53__dynamic_sensitive_words.sql](file:///D:/项目/Project/New%20Stellar/backend/services/content-service/src/main/resources/db/migration/V53__dynamic_sensitive_words.sql)
  2. `common-core`：新增 `SensitiveWordNormalizer`、`MatchMode`、`SensitiveWordRule`、`AhoCorasickAutomaton`；升级 [SensitiveWordMatcher](file:///D:/项目/Project/New%20Stellar/backend/common/common-core/src/main/java/com/stellarloft/common/sensitive/SensitiveWordMatcher.java)（无锁快照 + `updateDynamicRules`）
  3. `common-api`：新增 `SensitiveWordConstants`、`SensitiveWordEntry`、`SensitiveWordSnapshot`、`SensitiveWordSyncSignal`；扩展 [ModerationTargetType](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationTargetType.java) 与 [ModerationAction](file:///D:/项目/Project/New%20Stellar/backend/common/common-api/src/main/java/com/stellarloft/moderation/api/ModerationAction.java)（修复 `targetTypeOf` `SENSITIVE_WORD_` 前缀解析）
- **必测验证项**：
  - `SensitiveWordMatcherTest`：补充 NFKC 全半角归一（`"Ｓｐａｍ"` / `"２b"`）、零宽字符穿透（`"赌\u200B博"`）、`WHOLE_WORD` 防技术词误杀（`"Java"` 不命中 `"av"`、`"Class"` 不命中 `"ass"`、`"bad av link"` 命中 `"av"`）、`updateDynamicRules` 并发读写压力与版本号防倒挂、停用/删词后撤销生效、超长文本（10 万字 × 5,000 词）基准断言；
  - `CorePurityTest` & `ApiPurityTest` 全绿；
  - `ModerationActionTest`：覆盖全部 `SENSITIVE_WORD_*` 动作的 `≤ 32` 长度校验、`targetTypeOf == "SENSITIVE_WORD"`、`resolveFilter("SENSITIVE_WORD")` 与单动作精确筛选互不串扰。

### Phase 2：`common-web` 热更新协调器与弹性 Redis Pub/Sub 引擎

- **改动文件清单**：
  1. `common-web`：`SensitiveLexiconProperties`、`SensitiveWordSnapshotSupplier`、`SensitiveWordSyncPublisher`、`RedisSensitiveWordSyncPublisher`、`NoopSensitiveWordSyncPublisher`、`SensitiveWordSyncCoordinator`、`SensitiveWordRedisSyncSubscriber`、`ResilientSensitiveWordSyncManager`；
  2. 更新 [SensitiveWordMatcherConfiguration](file:///D:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/config/SensitiveWordMatcherConfiguration.java) 注册协调器、发布器与条件化订阅管理器。
- **必测验证项**：
  - `SensitiveWordMatcherConfigurationTest`：无 `SensitiveWordSnapshotSupplier` 时行为与现网完全一致；注册 mock `Supplier` 后验证初始拉取、版本未变跳过覆盖、并发广播 Single-Flight 合并只查一次、YAML `stellar.moderation.sensitive-words` 与 `stellar.moderation.sensitive-lexicon.*` 共存无 `BindException`；
  - `SensitiveWordSyncCoordinatorTest`：验证 `Supplier` 抛异常时不崩溃、保留静态基线且 Micrometer Counter 记 `failed`；验证 `updateDynamicRules` 正确处理 `version` 单调性；
  - `ResilientSensitiveWordSyncManagerTest`：参照 [ResilientSseBroadcastManagerTest](file:///D:/项目/Project/New%20Stellar/backend/services/notification-service/src/test/java/com/stellarloft/notification/support/ResilientSseBroadcastManagerTest.java)，验证 Redis 启动不可用后台重试、恢复监听后触发补同步、坏 JSON 消息忽略不打断订阅线程、本地不向容器暴露多余 `RedisMessageListenerContainer` Bean。

### Phase 3：`governance-service` 持久化、CRUD/批量 API、内部快照与 `gateway` 路由

- **改动文件清单**：
  1. `governance-service`：`entity/SensitiveWord.java`、`converter/SensitiveWordConverter.java`、`map/SensitiveWordMapper.java`、`map/SensitiveWordMetaMapper.java`、`dto/*`（Create/Update/Deactivate/BatchImport/BatchStatus/DryRun）、`vo/*`、`service/SensitiveWordService.java`、`service/impl/SensitiveWordServiceImpl.java`（含本地 `SensitiveWordSnapshotSupplier` 与 `localSync` 注册）、`controller/AdminSensitiveWordController.java`、`controller/InternalSensitiveWordController.java`、`governance/application.yml` 增加 `stellar.moderation.sensitive-words` & `sensitive-lexicon`；
  2. `gateway`：[application.yml](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml) 追加路由、[GatewayCorsDedupeAndPathMatrixTest](file:///D:/项目/Project/New%20Stellar/backend/gateway/src/test/java/com/stellarloft/gateway/GatewayCorsDedupeAndPathMatrixTest.java) 追加路径断言。
- **必测验证项**：
  - `SensitiveWordSqlTest`（H2 `MODE=MySQL` + `DATABASE_TO_LOWER=TRUE`）：**逐字嵌入 `V53__dynamic_sensitive_words.sql`**（将 `normalized_word` 在 H2 适配 `VARCHAR_IGNORECASE` 或小写验证唯一约束），实测新建、大小写/NFKC 冲突转 `409/20007`、删后重建、批量导入单事务原子与跳过重复、启停幂等、`t_sensitive_word_meta` 版本号单调递增；
  - `AdminSensitiveWordControllerTest`（`@WebMvcTest` / MockMvc）：验证 `MODERATOR` / 普通用户 / 游客均返回 `403/401`，仅 `ADMIN` 可访问；校验 `@Valid` 错误转 `400/10001`、创建返回 `201`、任何响应/日志中绝不外泄测试样本与敏词原词；
  - `InternalSensitiveWordControllerTest`：验证无/错 `X-Internal-Token` 返回 `401`（非 dev 校验规则），携带正确令牌且 `afterVersion == dbVersion` 返回 `changed=false, words=[]`，过期版本返回全量有效列表；
  - `ArchitectureGateTest`（`mail-service`）、`GovernanceBootstrapSmokeTest`、`GatewayCorsDedupeAndPathMatrixTest` 全部通过。

### Phase 4：全业务消费端接入、`identity-service` 防线补全与全量验证

- **改动文件清单**：
  1. `content-service`：`client/GovernanceSensitiveWordFeignApi.java`、`client/FeignSensitiveWordSnapshotSupplier.java`、更新 `GovernanceClientConfiguration.java`、修正 `application.yml` 注释与新增 `sensitive-lexicon` 配置节点；
  2. `notification-service`：`client/GovernanceSensitiveWordFeignApi.java`、`client/FeignSensitiveWordSnapshotSupplier.java`、更新 `NotificationClientConfiguration.java`、更新 `application.yml`；
  3. `identity-service`：`domain/service/SensitiveContentGuard.java`、`client/GovernanceSensitiveWordFeignApi.java`、`client/FeignSensitiveWordSnapshotSupplier.java`、更新 `GovernanceClientConfiguration.java`、`AuthService`、`UserServiceImpl`、`OAuthAccountProvisioner`、更新 `application.yml`。
- **必测验证项**：
  - `ContentBootstrapSmokeTest`、`NotificationBootstrapSmokeTest`、`IdentityBootstrapSmokeTest`、`MailBootstrapSmokeTest`、`GovernanceBootstrapSmokeTest` 五服务全容器装配冒烟全部绿灯（即使 H2 无 `t_sensitive_word` 表与 Redis/Nacos 全关）；
  - `AuthServiceSensitiveWordTest` & `UserServiceImplSensitiveWordTest`：验证注册用户名命中敏感词拒绝（不消耗邮箱验证码）、修改昵称/简介/技术栈命中拒绝 `400/10001`、OAuth 首次登录 GitHub 名称/简介命中时优雅降级为随机安全昵称/置空简介且仍成功建号；
  - 热更新端到端行为单测：在 `PostServiceImpl` / `MessageServiceImpl` / `UserServiceImpl` 注入同一个 `SensitiveWordMatcher` 实例，初始放行某词 → 调用 `updateDynamicRules` 启用后立即拦截 `400/10001` → 调用 `updateDynamicRules` 移除该词后立即恢复放行；
  - 最终运行 `Set-Location backend; .\mvnw.cmd -B -o verify`，13 模块全量通过，0 失败 / 0 错误 / 0 跳过。

### 9.1 上线前真实 MySQL 8.0 + Redis + 多实例联调冒烟检查清单（H2 无法替代）

1. **Flyway `V53` 真库迁移与索引验证**：在 MySQL 8.0 执行迁移并确认 `t_sensitive_word`、`t_sensitive_word_meta(id=1, version=1)` 就位；在 `uk_sensitive_word_norm` 上验证 `"Ｆｒｅｅ"` 与 `"free"` 大小写+全半角唯一键互斥。
2. **多实例亚秒级热更新同步验证**：同时拉起 `governance` (8093)、`content` (8090 × 2 实例)、`notification` (8092)、`identity` (8094)、`gateway` (8080) 接入同一 Nacos 与 Redis：
   - 管理员调 `POST /api/admin/sensitive-words` 新加测试敏感词 → **1 秒内**分别通过帖子发布、私信发送、个人昵称修改 3 条入口请求该词，均应返回 `400/10001`「`内容包含敏感词，请修改后重试`」；
   - 管理员调 `POST /api/admin/sensitive-words/{id}/deactivate` 停用该词 → **1 秒内**三条入口恢复放行。
3. **Redis 断连降级与自愈验证**：
   - 将 `STELLAR_REDIS_ENABLED=false`（或临时停止 Redis），管理员新增/删除词条 → 确认治理端接口依然正常返回 `200/201`（不报错），各业务端等待 ≤ `30s`（一个对账周期）后自动追平最新版本号并按新词库拦截；
   - 恢复 Redis 连接 → 确认 `ResilientSensitiveWordSyncManager` 自动恢复监听、无进程重启即补拉同步且日志不刷屏（仅限频告警）。
4. **日志保密审计检查**：翻查 5 服务控制台与日志文件中的全部 `INFO / WARN / DEBUG` 以及 `t_moderation_log` / 导出文件，确认没有任何一条日志泄露明文敏感词条目或用户被拦截的正文。
