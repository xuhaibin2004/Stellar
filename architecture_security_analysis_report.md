# New Stellar 后端架构与安全专项分析报告

> **分析基准**：基于 `d:/项目/Project/New Stellar/backend` 当前全部 14 个 Maven 模块（`common-*` 5 个、`services/*` 5 个、`gateway` 1 个及 3 个聚合 POM）源码与配置审计；文中所有结论均与代码实际实现逐一核对。

---

## 执行摘要（Executive Summary）

| 分析维度 | 核心结论 | 优先级 / 建议动作 |
|---|---|---|
| **1. `common-spring` 模块实用性** | **当前实用性极低（近乎冗余）**：模块仅含 2 个主类（共 93 行有效源码），其中 `SpringContextHolder` 在全仓生产代码中 **0 处调用**（纯粹死代码）；仅 `SensitiveWordMatcherConfiguration` 被 `content-service` 与 `notification-service` 两个服务使用。 | **建议移除独立 `common-spring` 模块**，直接删除 `SpringContextHolder`；将 `SensitiveWordMatcherConfiguration` **合并至 `common-web`**（方案 A，推荐），或下沉至两个消费服务的配置类（方案 B，边界最洁净）。 |
| **2. Redis 引入需求分析** | 当前项目 **零 Redis 依赖**，已出现明确的**多实例正确性阻塞点**与**高并发写放大隐患**：6 个内存限流器均留有替换 Redis 的接口与 TODO、SSE 连接表仅驻留单机 JVM、JWT 无状态导致登出/封禁后最长 30 分钟仍有效、浏览去重每次读请求直接写库并依赖异常捕获。 | **分阶段引入 Redis**：<br>**P0（上线/多实例必选）**：分布式限流、JWT 即时吊销/状态黑名单、SSE 多实例 Pub/Sub 广播；<br>**P1（高收益优化）**：浏览防刷聚合、跨服务 `UserFacade` 热数据缓存、推荐流打分缓存、榜单/板块/标签/统计看板缓存；<br>**P2**：未读角标、每日配额、调度分布式锁。 |
| **3. 账户登录保密工作审计** | **密码学选型与防泄露纪律整体优秀**：密码采用 `BCrypt(10)`、Refresh Token 与一次性账号令牌只存 SHA-256 哈希、TOTP 种子采用 `AES-256-GCM` 加密存储、恢复码单向哈希、全仓日志与 Mapper 严格零敏感字段打印、防账号枚举策略严谨。<br>但同时存在 **4 项高优先级工程/安全隐患**。 | **高优先修复**：<br>1. **4 个服务启动类漏扫 `com.stellarloft.security`**（运行时安全组件无法装配）；<br>2. `AuthController` 使用 `IpUtils` 信任未清洗的 `X-Forwarded-For` 首段，**可被伪造请求头绕过登录限流**；<br>3. 无状态的 `accessToken` 在登出/改密/强退/封禁后最长 30 分钟内依然有效；<br>4. 5 个业务服务均硬编码激活 `dev` profile，且含默认公开 JWT 密钥。 |

---

## 一、`common-spring` 模块实用性评估与合并/移除分析

### 1.1 模块现状盘点

根据 [common-spring/pom.xml](file:///d:/项目/Project/New%20Stellar/backend/common/common-spring/pom.xml) 与源码扫描，`common-spring` 的全部资产仅包含 **2 个生产类 + 2 个单元测试类**：

| 类文件 | 代码职责 | 外部引用情况 |
|---|---|---|
| [SpringContextHolder.java](file:///d:/项目/Project/New%20Stellar/backend/common/common-spring/src/main/java/com/stellarloft/common/spring/SpringContextHolder.java)（59 行） | 实现 `ApplicationContextAware` 与 `DisposableBean`，提供静态方法 `getBean` / `getBeanOrNull` / `getProperty` / `getActiveProfiles` | **全仓生产代码 0 次引用**（仅被自身的 [SpringContextHolderTest.java](file:///d:/项目/Project/New%20Stellar/backend/common/common-spring/src/test/java/com/stellarloft/common/spring/SpringContextHolderTest.java) 调用，以及在 [README.md](file:///d:/项目/Project/New%20Stellar/backend/README.md#L55) 中被提及） |
| [SensitiveWordMatcherConfiguration.java](file:///d:/项目/Project/New%20Stellar/backend/common/common-spring/src/main/java/com/stellarloft/common/spring/config/SensitiveWordMatcherConfiguration.java)（34 行） | `@Configuration(proxyBeanMethods = false)`，读取 `stellar.moderation.sensitive-words`（默认空串）并注册 `@ConditionalOnMissingBean` 的 `SensitiveWordMatcher` Bean | 仅 2 个服务在 `pom.xml` 中声明依赖 `common-spring`：[content-service/pom.xml](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/pom.xml#L32-L34) 与 [notification-service/pom.xml](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/pom.xml#L32-L34) |

进一步排查 5 个业务服务与网关的依赖拓扑：

```mermaid
flowchart LR
    CORE["common-core (纯 JDK 工具与敏感词内核)"]
    API["common-api (纯契约 DTO / ErrorCode / 事件)"]
    WEB["common-web (WebMVC / MP / OpenAPI / 全局异常)"]
    SEC["common-security (JWT / 认证过滤器 / 401·403)"]
    SPR["common-spring (SpringContextHolder + SensitiveWordMatcherConfiguration)"]

    API -.->|"不依赖"| CORE
    WEB --> API
    SEC --> API
    SPR --> CORE

    GW["gateway (WebFlux)"] --> API
    SVC_C["content / notification"] --> CORE
    SVC_C --> API
    SVC_C --> WEB
    SVC_C --> SEC
    SVC_C --> SPR
    SVC_O["identity / mail / governance"] --> CORE
    SVC_O --> API
    SVC_O --> WEB
    SVC_O --> SEC
```

### 1.2 实用性诊断：为什么 `common-spring` 当前「名大实小」

1. **50% 的代码为闲置死代码**：全工程所有业务服务均严格采用构造器注入（`@RequiredArgsConstructor`），没有任何异步任务、遗留静态工具或框架回调调用 `SpringContextHolder`。保留该类不仅无收益，反而为后续开发留下“绕过构造器注入、滥用全局静态上下文”的反模式隐患。
2. **包装密度极低**：剥离 `SpringContextHolder` 后，整个 Maven 子模块只剩一个 **34 行的单 `@Bean` 配置类**。为了这 1 个 `@Bean` 单独维护独立的 `pom.xml`、父 POM `<dependencyManagement>` 声明、Maven 构建生命周期与测试目录，工程性价比较低。
3. **未能实现依赖隔离的预期优势**：
   - `common-spring` 未注册 `AutoConfiguration.imports`，仍依赖服务启动类的 `@SpringBootApplication(scanBasePackages = {..., "com.stellarloft.common"})` 进行包扫描；而 `common-web` 同样位于 `com.stellarloft.common` 根包下，**5 个服务全量依赖 `common-web` 且全量扫描 `com.stellarloft.common`**。
   - 此外，[notification-service/application.yml](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/resources/application.yml) 甚至未声明 `stellar.moderation.sensitive-words` 配置项（依赖 `@Value` 的空默认值），且 [content-service/SensitiveContentGuard.java](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/domain/service/SensitiveContentGuard.java) 与 [notification-service/SensitiveContentGuard.java](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/domain/service/SensitiveContentGuard.java) 两份完全相同的 32 行门卫类各自复制在服务内。

### 1.3 可行性评估：移除 vs 合并

#### 1) 能否合并到 `common-core`？—— **不可行（严禁）**
[CorePurityTest.java](file:///d:/项目/Project/New%20Stellar/backend/common/common-core/src/test/java/com/stellarloft/common/architecture/CorePurityTest.java#L26-L35) 在构建期强制禁止 `common-core` 出现任何 `org.springframework.*` 导入及 `@Component` / `@Configuration` 注解。将配置类放回 `common-core` 会破坏纯 JDK 内核边界，污染潜在的纯 Java 调用方。

#### 2) 能否合并到 `common-web`？（方案 A）—— **完全可行，推荐用于当前纯 Web 服务架构**
- **依赖安全性**：当前全部 5 个业务服务均已显式依赖 `common-core` + `common-web`；纯 WebFlux 的 `gateway` 仅依赖 `common-api`，不依赖 `common-web`。因此让 `common-web` 依赖 `common-core`（零传递依赖的纯 JDK 小包），**不会向任何服务或网关引入额外技术栈**。
- **对非敏感词服务的影响**：`identity`、`mail`、`governance` 扫描 `com.stellarloft.common` 后会多注册一个空词库（0 词）的 `SensitiveWordMatcher` Bean（`wordCount == 0` 时不打印日志、无性能开销），反而在未来 `identity-service` 需要校验用户名/昵称/简介敏感词时可开箱即用。
- **潜在耦合代价（需知悉）**：从语义纯度看，`SensitiveWordMatcherConfiguration` 并非 Web 层技术；若未来引入**不带 Spring MVC 的纯后台 Worker / MQ 消费服务**，并将其接入 `common-web` 会引入 Servlet/Web 依赖。同时排查发现 [common-web](file:///d:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/storage/LocalFileStorage.java#L27) 本身也存在一处强绑定：`WebMvcConfig` 与 `LocalFileStorage` 均要求必填 `${stellar.upload.dir}`（无默认值），但 `identity`、`mail`、`governance`、`notification` 的 `application.yml` 中均未配置该项，实际部署时若不补默认空值/默认值会阻碍 `common-web` 的复用。

#### 3) 能否彻底移除 `common-spring`？（方案 B）—— **可行，边界最纯粹**
- 删除 `common-spring` 模块及 `SpringContextHolder`。
- 将 `@Bean SensitiveWordMatcher`（仅 5 行工厂方法）直接放入 `content-service` 与 `notification-service` 各自的配置类中（`common-core` 继续保留纯算法内核 `SensitiveWordMatcher`）。
- **优缺点**：`common-web` 保持与 `common-core` 解耦；Maven 模块数从 14 减至 13；代价仅是在 2 个服务里各自多写 1 个 5 行的 `@Bean` 方法。

#### 4) 什么时候才应该保留 `common-spring`？（方案 C）
仅当团队明确规划后续会新增**非 Web 形态的 Spring Boot 服务**（如纯调度/消息处理 Worker），且准备在公共层沉淀更多**与 Web 无关的 Spring 基础设施**（例如统一线程池配置、Redis/分布式锁通用装配、`AutoConfiguration.imports` 规范化）时，`common-spring` 才有独立存在的长期价值——即便如此，也建议清理无用的 `SpringContextHolder`，并将公共配置升级为标准的 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`。

### 1.4 结论与建议

> **推荐决策**：**移除 `common-spring` 模块，删除死代码 `SpringContextHolder`**。
> - 若后续服务仍以当前 5 个 Spring Boot Web 微服务为主（无纯非 Web 服务规划），推荐采用 **方案 A**：将 `SensitiveWordMatcherConfiguration` 迁入 `common-web`（顺带给 `LocalFileStorage`/`WebMvcConfig` 的 `${stellar.upload.dir:./uploads}` 补齐默认值或条件装配）；
> - 若更看重模块语义边界洁净（不让 `common-web` 承载非 Web 配置），则采用 **方案 B**：彻底移除 `common-spring`，由 `content-service` 与 `notification-service` 各自声明 5 行的 `SensitiveWordMatcher` Bean。

---

## 二、项目对于 Redis 缓存与分布式状态引入的需求分析

### 2.1 当前缓存与状态管理基线

经全仓检索，项目目前**尚未引入任何 Redis 客户端或缓存框架**（无 `spring-boot-starter-data-redis`、`lettuce`、`redisson`、`caffeine` 或 `@Cacheable`）。各服务目前依赖：
1. **单机 JVM 内存容器（`ConcurrentHashMap`）**：6 个内存限流器 + 1 个 SSE 连接注册表；
2. **MySQL 直查/直写**：所有榜单、板块、标签、统计看板、浏览去重、未读数、每日配额、Token 校验均直达数据库；
3. **条件 SQL 抢占**：定时任务通过数据库行条件更新协调并发。

随着工程已按微服务形态拆分（5 个独立 Spring Boot 服务 + Nacos 服务发现 + Gateway 负载均衡），引入 Redis 已不仅是“性能优化”，而是**多实例正确性**与**安全闭环**的刚需。以下按优先级分层论证：

### 2.2 P0 级刚性需求（多实例正确性与安全缺陷阻塞）

#### 1. 替换 6 处单机内存滑动窗口限流器（代码中已显式预留 Redis 替换接口）
全项目有 **4 个服务共 6 处** 使用 `ConcurrentHashMap<String, Deque<Long>>` 实现限流，且源码 Javadoc 均明确注明“多实例需替换为 Redis”：

| 服务 | 接口与当前实现 | 限流阈值与窗口 | 当前实现缺陷 |
|---|---|---|---|
| `identity-service` | [InMemoryLoginRateLimiter](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/support/InMemoryLoginRateLimiter.java#L16-L49) | 5 次 / 1 分钟（登录失败、2FA 校验、改密、换绑） | 1. 多实例部署下实际允许 `N × 5` 次；<br>2. 无过期 Key 清理线程，撞库/随机账号扫描会导致 Map 无限膨胀 OOM；<br>3. `checkLimit` 与 `recordFailure` 非原子同步 |
| `identity-service` | [InMemoryAccountRateLimiter](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/support/InMemoryAccountRateLimiter.java#L12-L49) | 找回密码 10 次/h、重置 20 次/h、2FA Setup 5 次/h | 同样无 Key 淘汰机制，受大量攻击 IP 影响持续占用堆内存；多实例限流失效 |
| `content-service` | [InMemoryCommentRateLimiter](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/InMemoryCommentRateLimiter.java#L15-L44) | 5 次 / 1 分钟 | 多实例失效，重启丢失 |
| `content-service` | [InMemoryUploadRateLimiter](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/support/InMemoryUploadRateLimiter.java#L14-L43) | 10 次 / 1 分钟 | 多实例失效，重启丢失 |
| `notification-service` | [InMemoryMessageRateLimiter](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/support/InMemoryMessageRateLimiter.java#L14-L43) | 20 次 / 1 分钟 | 多实例失效，重启丢失 |
| `governance-service` | [InMemoryReportRateLimiter](file:///d:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/support/InMemoryReportRateLimiter.java#L13-L42) | 20 次 / 1 小时 | 多实例失效，重启丢失 |

- **Redis 落地方案**：直接为上述 6 个已抽象接口提供 Redis 实现（`ZSET` 滑动窗口 + Lua 脚本原子判定与写入 + `EXPIRE` 自动淘汰），彻底解决多实例一致性与 JVM 内存泄漏问题。

#### 2. JWT 访问令牌即时吊销与状态协同（填补 30 分钟安全空窗）
- **现状问题**：[JwtTokenProvider](file:///d:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/JwtTokenProvider.java#L46-L89) 签发的 `accessToken` 有效期 30 分钟，且 [JwtAuthenticationFilter](file:///d:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/JwtAuthenticationFilter.java#L43-L48) 仅验签和校验过期时间，不查询数据库或缓存。
- **导致的安全断层**：当用户主动登出（`/api/auth/logout`）、下线设备（`/api/account/sessions/**`）、修改/重置密码、注销账号，或管理员执行“强制下线（`/force-logout`）”“封禁账号（`ban`）”时，系统**仅吊销了 `t_user_token` 中的 Refresh Token**。已签发的 Access Token 在最长 30 分钟内仍可在全部 5 个微服务通行（例如封禁用户在 Token 过期前仍可访问 `/api/users/me`、读通知或未调 `requireActiveUser` 的接口）。此外，2FA `challengeToken`（5 分钟）也没有“单次消费后立即作废”的状态记录。
- **Redis 落地方案**：
  - `auth:user:min_iat:{userId}`（记录强退/改密/注销/封禁时间戳，TTL = 30m）：所有微服务在 `JwtAuthenticationFilter` 中校验 `claims.getIssuedAt() >= minIat`；
  - `auth:jwt:blacklist:{jti}`（单设备登出/下线使用，TTL = 剩余有效期）；
  - `auth:2fa:challenge_used:{jti}`（TTL = 5m）：防止 `challengeToken` 在验证通过或重设种子后被重复利用。

#### 3. SSE 实时推送跨实例路由（`NotificationStreamService`）
- **现状问题**：[NotificationStreamService](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationStreamService.java#L44-L136) 使用单机 `ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>>` 维护用户长连接。
- **多实例故障**：`stellar-notification` 启动 ≥2 个实例时，用户建立 SSE 连接落在实例 A，而触发私信/评论事件的消息处理或调度落在实例 B；实例 B 在本地 `connections` 中找不到接收者连接，实时通知与私信帧将被静默丢弃。
- **Redis 落地方案**：使用 **Redis Pub/Sub**（如 `stellar:sse:push` 频道）。发送端将 `{recipientId, event, jsonPayload}` 发布到频道，所有 `stellar-notification` 实例订阅后检查本地 `connections` 是否持有该 `recipientId`，持有则直接下推。

---

### 2.3 P1 级高价值需求（消除数据库写放大、跨服务 RPC 瓶颈与重计算）

#### 1. 帖子与问题浏览去重及计数缓冲（消除读路径写放大）
- **现状问题**：[PostViewServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/PostViewServiceImpl.java#L36-L51) 与 [QuestionViewServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/QuestionViewServiceImpl.java#L36-L52) 在每次 `GET /api/posts/{id}` / `GET /api/questions/{id}` 详情请求时，**必然执行一次 `@Transactional` 的 `INSERT INTO t_*_view_daily`**，依靠捕获 `DuplicateKeyException` 来判定“今日已读”，首次阅读还会立即 `UPDATE t_post` / `t_question` 增加 `view_count` 与 `hot_score`。
- **瓶颈风险**：高并发热点帖文阅读、刷新或爬虫请求会直接冲击主库唯一索引写入、产生大量事务回滚与异常堆栈构造开销，并在高并发下引发单行热点锁争用（`UPDATE t_post WHERE id = ?`）。
- **Redis 落地方案**：
  - 使用 `SET view:{type}:{id}:{yyyyMMdd}:{viewerKey} 1 EX 86400 NX` 完成毫秒级去重（替代 DB 唯一键冲突抛异常）；
  - 浏览增量写入 `HINCRBY view:delta:{type} {id} 1`，由定时任务每隔 N 秒批量聚合刷写回 MySQL（并按需同步日访客明细供 [StatisticsMapper](file:///d:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/StatisticsServiceImpl.java#L80) 统计 UV）。

#### 2. 跨服务 `UserFacade` 高频只读契约缓存（防止服务间 RPC 雪崩）
- **现状问题**：[content-service/UserFacade](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/client/UserFacade.java#L17-L48)、[notification-service/UserFacade](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/client/UserFacade.java#L9-L16)、[governance-service/UserFacade](file:///d:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/client/UserFacade.java#L15-L32) 在演进为 OpenFeign 远程调用后，帖子列表组装（`findBriefs`）、发帖鉴权与禁言校验（`requireActiveUser` / `assertCanCreateContent` / `levelOf` / `authorSnapshot`）、关注流过滤（`listFolloweeIds`）都会高频跨网络请求 `stellar-identity`。
- **Redis 落地方案**：在 `identity-service` 侧（或公共只读缓存层）缓存 `UserBrief`、`UserStatus/Mute` 快照、`ReputationLevel`、`listFolloweeIds`（Hash / String / Set，TTL 5–15 分钟 + 资料更新/封禁/禁言/关注/声望变更时主动失效），大幅削减 Feign 扇出延迟与 `identity-service` DB 压力。

#### 3. 个性化推荐流与相关推荐缓存（避免读时全量重复打分）
- **现状问题**：[RecommendationServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/RecommendationServiceImpl.java#L41-L157) 每次请求 `/api/recommendations/posts` 需执行 **7 组查询**（拉取近 180 天最多 2000 条点赞/收藏兴趣、500 个关注、拉黑名单、最新/最热共 300 条候选帖及其标签），在 Java 内存中全量打分排序后切片分页。**用户在前端翻到第 2 页时，整个全量查询与打分计算会完整重跑一遍**；相关推荐同样在每次帖子详情页加载时执行 4 组查询与 100 条打分。
- **Redis 落地方案**：
  - 用户兴趣画像（Top 5 标签 + Top 3 板块）按 `rec:interest:{userId}` 缓存 15–30 分钟；
  - 推荐结果列表按 `rec:feed:{userId}` 缓存 3–5 分钟，使翻页操作直接 O(1) 切片；
  - `relatedPosts` 按 `rec:related:{postId}` 缓存 15–30 分钟。

#### 4. 低变更/重聚合只读业务数据缓存
- **排行榜**（[LeaderboardServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/LeaderboardServiceImpl.java#L27-L80)）：代码注释明确说明“不缓存、每次直查”；其中 `accepted` 采纳榜涉及跨表聚合。引入 Redis（缓存 Top-N 结果 1–5 分钟或使用 `ZSET` 实时维护）可显著降低全表扫描排序成本。
- **板块与热门标签**（[BoardServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/BoardServiceImpl.java#L41-L69)、[TagServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/service/impl/TagServiceImpl.java#L49-L65)）：导航栏、下拉框、热门标签在全站几乎所有页面高频读取且变更极低（仅管理员操作或发帖改计数），适合 Cache-Aside 缓存（写时删除或短 TTL）。
- **已发布公告**（[AnnouncementServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/AnnouncementServiceImpl.java#L71-L84)）：全站首页横幅必查 `latest`，应在发布/归档/修改时精准刷新缓存。
- **运营统计看板**（[StatisticsServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/service/impl/StatisticsServiceImpl.java#L54-L196)）：仅 `trend(90)` 单次请求即触发 **9 条**跨多表 `GROUP BY` 聚合 SQL，`overview`/`qa`/`mailStats`/`accountStats`/`engagementStats` 均含大量 `COUNT(*)` 扫表。缓存 1–5 分钟可防止后台刷新拖慢线上库。

---

### 2.4 P2 级增强需求与架构边界说明

1. **通知未读角标与偏好开关**（[NotificationServiceImpl#countUnread](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationServiceImpl.java#L428-L433)、[MessageServiceImpl#countUnread](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/MessageServiceImpl.java#L106-L108)、[NotificationPreferenceServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/impl/NotificationPreferenceServiceImpl.java#L62-L81)）：高频轮询与事件触发过滤可缓存为轻量 Hash/String，标记已读/新建通知/更新偏好时删缓存或原子增减。
2. **每日创作配额 & 邮件小时限流/抑制名单**：[PostMapper#countCreatedSince](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/map/PostMapper.java#L47-L48) 与 `QuestionMapper` 等 4 处日配额校验，以及 [EmailNotificationServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/EmailNotificationServiceImpl.java#L72-L80) 每封邮件的 `countRecent` 与 `isSuppressed` 校验，可通过 Redis 计数器与 Set 缓存减压（注意日配额需保留“含已软删提交次数”语义）。
3. **定时任务分布式协调**：[EmailDispatcher](file:///d:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/service/impl/EmailDispatcher.java#L60-L68)（每 30 秒轮询 + 03:30 清理）与 [NotificationDigestScheduler](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/service/NotificationDigestScheduler.java#L39-L55)（每小时轮询）虽有数据库条件更新兜底，但多实例下仍会每周期并发空扫索引，可通过 Redis 分布式锁（如 Redisson / ShedLock）避免无效抢锁。
4. **明确不应放入 Redis（或不可仅依赖 Redis）的领域**：
   - **强事务账本与审计真相**：声望账本（`t_user.reputation` + `SELECT ... FOR UPDATE` + `t_reputation_log`）、一次性恢复码/账号令牌消费记录、Refresh Token 审计历史、审核/处罚日志（`t_moderation_log`）必须留在 MySQL，Redis 只做派生缓存或防重放前置挡板。
   - **本地文件与导出 ZIP**：[LocalFileStorage](file:///d:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/storage/LocalFileStorage.java) 与 [AccountExportProcessor](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AccountExportProcessor.java) 当前落本地磁盘，多实例部署需配合对象存储（OSS/MinIO），Redis 不能替代大文件存储。
   - **骨架测试兼容性**：引入 Redis 时建议通过抽象接口 + `@ConditionalOnProperty` / 默认内存降级或 Testcontainers，保留当前无需外部中间件即可跑通单测/切片测试的能力，并注意防范缓存穿透（空值短缓存）、击穿（热点短互斥）与雪崩（TTL 随机抖动）。

---

## 三、当前项目账户登录操作保密工作情况审计

本节围绕**身份凭证存储、认证流程与令牌隔离、防枚举与隐私脱敏、日志/内部通信防护、以及现存安全缺陷**五个层面，对账户登录及关联账号安全链路进行全面审计。

### 3.1 密码与敏感凭证的存储与加密机制（亮点突出）

| 凭证 / 秘密数据 | 加密与存储机制 | 代码位置 | 评估 |
|---|---|---|---|
| **用户登录密码** | `BCryptPasswordEncoder(strength = 10)` 单向加盐哈希；注册校验 8–32 位且含字母+数字；注销时置为空串 `''` 彻底不可匹配 | [SecurityConfig.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/SecurityConfig.java#L83-L85)、[RegisterRequest.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/dto/RegisterRequest.java#L31-L35)、[UserMapper.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/UserMapper.java#L58-L61) | **规范稳健** |
| **Refresh Token** | 32 字节 `SecureRandom` 生成 opaque 随机串（43 字符 Base64URL），数据库 `t_user_token.token_hash` **仅存 SHA-256 十六进制**；支持轮换（旧 Token 原子 `markRevoked`） | [TokenService.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/TokenService.java#L44-L111)、[UserTokenServiceImpl.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserTokenServiceImpl.java#L48-L55) | **优秀**（拖库不泄露有效 Refresh Token） |
| **Access Token & 2FA 挑战令牌** | `HS256` 签名 JWT；`@PostConstruct` 强制校验 secret ≥ 32 字节否则启动失败；使用 `scope` claim 严格隔离 `access`（30 分钟）与 `2fa`（5 分钟） | [JwtTokenProvider.java](file:///d:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/JwtTokenProvider.java#L32-L104) | **隔离清晰**（见 3.5 无状态吊销短板） |
| **TOTP 两步验证种子** | 20 字节 `SecureRandom` 种子；落库前采用 **AES-GCM (`AES/GCM/NoPadding`) + 每次随机 12 字节 IV + 128-bit 认证标签**加密（`v1:` 前缀）；校验时用 `MessageDigest.isEqual` 常量时间比对，并用 `totp_last_used_step` 条件更新防同一时间步重放 | [TotpSecretCipher.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/TotpSecretCipher.java#L35-L81)、[TotpAlgorithm.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/TotpAlgorithm.java#L67-L85)、[UserServiceImpl.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/UserServiceImpl.java#L245-L250) | **密码学实现非常严谨**（仅密钥回退耦合见 3.5） |
| **2FA 恢复码** | 10 个 80-bit 随机码（`XXXX-XXXX-XXXX-XXXX`），仅启用/重生成响应明文返回一次；库表 `t_user_recovery_code` **只存 SHA-256**，通过原子 `UPDATE ... WHERE used_at IS NULL` 一次性消费 | [RecoveryCodes.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/RecoveryCodes.java#L26-L55)、[UserRecoveryCodeMapper.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/UserRecoveryCodeMapper.java#L19-L28) | **规范稳健** |
| **重置密码 / 换绑 / 注销令牌** | 32 字节 `SecureRandom` 明文仅发邮件一次；库表 `t_account_token` **仅存 SHA-256**；签发新令牌同事务作废旧令牌；条件 UPDATE 防止并发双消费 | [AccountTokens.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/AccountTokens.java#L26-L50)、[AccountTokenMapper.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/AccountTokenMapper.java#L20-L41) | **规范稳健** |

### 3.2 登录认证流程与防信息泄露设计

```mermaid
sequenceDiagram
    autonumber
    actor U as 客户端
    participant GW as Gateway (:8080)
    participant ID as identity-service (:8094)
    participant DB as MySQL (t_user / t_user_token)

    U->>GW: POST /api/auth/login (account, password, X-Device-Id)
    GW->>ID: 路由转发（透传请求头）
    ID->>ID: LoginRateLimiter.checkLimit(ip + "|" + account)
    ID->>DB: 按邮箱/11位手机/用户名查询 User
    ID->>ID: BCrypt.matches 校验密码（失败统一返回 401/10002）
    ID->>DB: requireLoginAllowed (先校验密码再查封禁/禁用态)
    alt 已开启 2FA 或 totpRequired == 1
        ID-->>U: 返回 challengeToken (scope=2fa, 5min), token 与 user 均为 null
        U->>ID: POST /api/auth/2fa/verify 或 /2fa/enroll/enable
        ID->>ID: 校验 scope=2fa + 防重放 TOTP / 恢复码
    end
    ID->>DB: 写入 t_user_token (SHA-256(refreshToken), 截断 UA/IP)
    ID-->>U: 返回 accessToken(30m) + refreshToken(14d) + 用户摘要
```

在信息保密与防枚举方面，代码已落地多项细致防御：
1. **防账号存在性与状态枚举**：
   - 登录时账号不存在与密码错误均返回同一 `401 / 10002 ("账号或密码错误")`；账号封禁/禁用校验 `requireLoginAllowed` 刻意放在**密码校验通过之后**（[AuthService.java#L130-L136](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L130-L136)），避免未认证攻击者枚举封禁状态。
   - 找回密码（`POST /api/account/password/forgot`）无论邮箱是否存在、是否禁用或触发邮箱限流，恒定返回 `200 {accepted: true}`。
   - 强制 2FA 下用户尝试关闭 2FA（[TwoFactorServiceImpl.java#L136-L139](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/TwoFactorServiceImpl.java#L136-L139)）**先校验强制标志、再校验密码与验证码**，防止借响应码差异探测密码是否正确。
2. **返回视图最小化暴露（零 PII 扩散）**：
   - [UserConverter.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/converter/UserConverter.java#L18-L69)：公开视图 `toProfile` / `toBrief` / `toCard` / `toAdminItem` 与登录摘要 `toLogin` 均排除 `email`、`phone`、`passwordHash`、`totpSecret`；仅本人视图 `toDetail` 才返回本人 `email`、`phone`、`status`。
   - 登录设备列表 [AccountSessionServiceImpl](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/impl/AccountSessionServiceImpl.java#L38-L42) 对 IP 使用 [IpMask](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/domain/service/IpMask.java) 脱敏（如 `192.168.1.*`），`User-Agent` 截断并转换为短设备标签。
   - 重置密码确认信息、邮箱换绑确认信息均使用 [MailMask.maskEmail](file:///d:/项目/Project/New%20Stellar/backend/common/common-core/src/main/java/com/stellarloft/common/util/MailMask.java) 脱敏，账号导出 [UserExportMapper](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/map/UserExportMapper.java#L17-L24) 明确只查非凭证列。

### 3.3 日志审计与通道边界保密情况

1. **全仓认证日志“零凭据泄露”**：经逐一核查 `identity-service`、`common-security` 与 `gateway` 中全部 `log.*` 调用，**未发现任何日志打印明文密码、JWT、Refresh Token、TOTP 种子/URI、验证码、恢复码、完整邮箱、手机号、IP 或 `X-Device-Id`**；均仅记录 `userId`、`tokenId`、`sessionId`、`operatorId` 与状态/计数。
2. **MyBatis SQL 参数日志抑制**：5 个服务的 `application-dev.yml` 均显式将 `com.stellarloft.<svc>.map` 日志级别压在 `info`（如 [identity-service/application-dev.yml#L10](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/resources/application-dev.yml#L10)），防止全局 `com.stellarloft: debug` 导致 MyBatis 打印 SQL 中的哈希/密文/邮箱等敏感绑定参数。
3. **Feign 日志静默与内部鉴权**：[IdentityMailFeignSupportConfig](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/config/IdentityMailFeignSupportConfig.java#L24-L25) 锁定 `Logger.Level.NONE` 防止泄露 `X-Internal-Token` 与安全邮件链接；`mail-service` 的 [InternalTokenFilter](file:///d:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/support/InternalTokenFilter.java#L45-L58) 采用常量时间比对；网关不路由 `/internal/**`、`/v3/api-docs/**`、`/swagger-ui/**`、`/actuator/**`。
4. **安全关键动作闭环通知**：改密、重置密码、2FA 变更、强制下线等操作均发送不受免打扰与小时限流抑制的 `SECURITY` 告警邮件（[AccountMailClient](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/client/AccountMailClient.java)），并同步吊销全部 Refresh Token。

---

### 3.4 审计发现的关键安全隐患与保密薄弱点（按严重程度分级）

#### 【严重 / 阻断级】1. 4 个业务服务启动类漏配 `com.stellarloft.security` 扫描包
- **事实核查**：[README.md#L174-L180](file:///d:/项目/Project/New%20Stellar/backend/README.md#L174-L180) 明确说明 `common-security` 未使用 `AutoConfiguration.imports`，要求各启动类在 `scanBasePackages` 中显式包含 `"com.stellarloft.security"`。
- **代码现状**：除 `content-service`（[StellarLoftApplication.java#L11-L12](file:///d:/项目/Project/New%20Stellar/backend/services/content-service/src/main/java/com/stellarloft/content/StellarLoftApplication.java#L11-L12)）外，[StellarIdentityApplication.java#L9](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/StellarIdentityApplication.java#L9)、[StellarMailApplication.java#L11](file:///d:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/StellarMailApplication.java#L11)、[StellarGovernanceApplication.java#L9](file:///d:/项目/Project/New%20Stellar/backend/services/governance-service/src/main/java/com/stellarloft/governance/StellarGovernanceApplication.java#L9)、[StellarNotificationApplication.java#L9](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/StellarNotificationApplication.java#L9) **均只写了 `"com.stellarloft.<svc>", "com.stellarloft.common"`**，未扫描 `com.stellarloft.security`，且没有任何 `@Import`/`@ComponentScan` 补救。
- **影响**：由于这些服务当前只有纯 POJO Converter 单元测试而无 `@SpringBootTest` 启动测试，构建测试虽绿，但**实际启动 `identity-service` 等 4 个服务时会直接因找不到 `JwtTokenProvider` / `JwtAuthenticationFilter` Bean 而启动失败**！
- **建议**：直接为 `common-security` 添加标准的 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`（一劳永逸消除各服务漏配风险），同时补齐这 4 个服务的 `scanBasePackages` 及 `@SpringBootTest` 启动冒烟测试。

#### 【高危】2. 登录限流可被 `X-Forwarded-For` 请求头伪造完全绕过，且存在策略矛盾与重置漏洞
- **伪造绕过**：[AuthController.java#L54](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/AuthController.java#L54) 使用 [IpUtils.getClientIp](file:///d:/项目/Project/New%20Stellar/backend/common/common-web/src/main/java/com/stellarloft/common/util/IpUtils.java#L17-L23) 获取客户端 IP，该方法**无条件取 `X-Forwarded-For` 请求头的第一段**；而 `gateway` 并未剥离客户端伪造的 `X-Forwarded-For`。攻击者每次请求只需更换请求头 `X-Forwarded-For: 1.1.1.x`，即可无限变换 `rateLimitKey = ip + "|" + account.toLowerCase()`，**彻底绕过每分钟 5 次的登录防爆破限流**！
- **前后口径矛盾**：同服务的 [AccountPasswordController.java#L31](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/controller/AccountPasswordController.java#L31) 已意识到该问题，刻意改用 `request.getRemoteAddr()`，但在未配置 `server.forward-headers-strategy` 的网关/反代架构下，`getRemoteAddr()` 会导致所有公网用户共享同一个网关内网 IP 而互相连坐触发 429。
- **维度与并发短板**：
  - 登录限流**缺少纯账号维度**（分布式代理池可多 IP 并发爆破同一账号）与**纯 IP 维度**（单 IP 可对海量账号撞库）；同一用户的用户名/邮箱/手机号各自占用独立计数桶（相当于 15 次/分钟）；
  - [AuthService.java#L194-L198](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L194-L198) 中 `enrollTwoFactorSetup` 与 `enrollTwoFactorEnable` 共用 `"2fa-enroll:" + userId` 键，且 `setup` 成功后会调用 `loginRateLimiter.reset(rateLimitKey)`，客观上会在连续试错未满 5 次时通过重调 `setup` 清零失败计数（虽 `setup` 自身有 5 次/小时兜底，仍属逻辑耦合瑕疵）。

#### 【高危】3. Access Token 无状态无法即时失效（登出/改密/强退/封禁 30 分钟窗口期）
- 如 2.2 节所述，[JwtAuthenticationFilter](file:///d:/项目/Project/New%20Stellar/backend/common/common-security/src/main/java/com/stellarloft/security/JwtAuthenticationFilter.java) 不查库也不查缓存。用户登出、下线设备、修改/重置密码、注销或被管理员封禁/强制下线后，原 `accessToken` 在 30 分钟过期前**仍具有完整身份与角色权限**。同时 Refresh Token 轮换发现旧 Token 重放时仅拒绝当前请求，未触发“吊销该用户/设备族全部会话”的盗用保护（Reuse Detection）。

#### 【中高危】4. `dev` Profile 默认激活与静态兜底密钥暴露风险
- **5 个业务服务的 `application.yml`**（如 [identity-service/application.yml#L7-L8](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/resources/application.yml#L7-L8)）均写死 `spring.profiles.active: dev`（不同于 [gateway/application.yml#L8](file:///d:/项目/Project/New%20Stellar/backend/gateway/src/main/resources/application.yml#L8) 的 `${SPRING_PROFILES_ACTIVE:dev}`）。一旦生产部署未显式覆盖 profile，将默认以 `dev` 模式运行：
  - 使用源码公开的兜底 JWT Secret（`dev-only-secret-key-0123456789abcdef0123456789abcdef`），任何人可离线伪造任意用户甚至 `ADMIN` 的有效 JWT；
  - 全局打开 `com.stellarloft: debug` 日志与 `allowPublicKeyRetrieval=true` / `useSSL=false` 数据库参数。
- [identity-service/application.yml#L54-L55](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/resources/application.yml#L54-L55) 中 `deletion-status-key` 直接在基础配置写了默认开发密钥；`totp-key` 留空时会静默退回由 `STELLAR_JWT_SECRET` 派生（若未独立配置 `STELLAR_TOTP_KEY`，未来轮换 JWT 密钥会导致全站已启用 2FA 用户的种子无法解密）。
- `identity-service` 缺少类似 `mail-service` 中 [InternalSecurityValidationConfig](file:///d:/项目/Project/New%20Stellar/backend/services/mail-service/src/main/java/com/stellarloft/mail/config/InternalSecurityValidationConfig.java) 的非 dev 环境启动强校验（未校验 `STELLAR_TOTP_KEY`、`STELLAR_INTERNAL_TOKEN`、`STELLAR_DELETION_STATUS_KEY` 及是否误用 dev 默认 JWT Secret）。

#### 【中低危】5. 其他登录安全细节短板
1. **计时侧信道（Timing Oracle）**：[AuthService.java#L131](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/service/AuthService.java#L131) 在 `user == null` 时短路跳过 `passwordEncoder.matches`（BCrypt 耗时约 60–100ms，空用户直接微秒级返回），统计响应耗时即可区分账号是否存在。可在 `user == null` 时对一个预计算的哑 BCrypt 哈希执行一次 `matches` 均衡耗时。
2. **输入长度校验缺失**：[LoginRequest.java](file:///d:/项目/Project/New%20Stellar/backend/services/identity-service/src/main/java/com/stellarloft/identity/dto/LoginRequest.java) 未对 `account` 与 `password` 加 `@Size(max=...)` 上限（对比 `ChangePasswordRequest` 限制了 32 字符），超长输入会放大序列化与内存开销。
3. **跨服务内部安全冗余/隐患**：[notification-service/SecurityConfig.java#L45](file:///d:/项目/Project/New%20Stellar/backend/services/notification-service/src/main/java/com/stellarloft/notification/config/SecurityConfig.java#L45) 放行了 `.requestMatchers("/internal/**").permitAll()` 却未配置 `InternalTokenFilter`（目前因尚无 `/internal/**` 控制器暂未暴露，后续新增内部接口时极易误暴露）。
4. **缺少登录审计、异地告警与图形验证码机制**：登录成功/失败当前均无结构化登录审计日志表（仅凭 `t_user_token` 无法追踪失败爆破与短历史登录，且 `t_user_token` 缺少定时清理过期/已吊销记录的任务）；仅依靠 1 分钟 5 次的冷却窗口防爆破，面对持续低频撞库缺少阶梯锁定或验证码挑战；全站依赖传输层 HTTPS 保护 Bearer Token 与明文密码（生产反向代理必须强制开启 TLS 与 HSTS）。

---

## 四、综合落地路线图建议

```mermaid
flowchart TD
    S1["阶段 1：阻断修复（立即执行）"] --> S2["阶段 2：安全加固与模块精简（近期）"]
    S2 --> S3["阶段 3：Redis 基础设施落地（多实例前）"]

    S1_A["修复 4 个服务 scanBasePackages 漏扫，补齐 common-security 自动装配"]
    S1_B["统一可信代理 IP 解析（代理覆盖 XFF + forward-headers-strategy）"]
    S1_C["改用 SPRING_PROFILES_ACTIVE 默认策略，非 dev 环境禁连默认密钥"]
    S1 --> S1_A
    S1 --> S1_B
    S1 --> S1_C

    S2_A["移除 common-spring（删 SpringContextHolder），装配迁入 common-web 或服务内"]
    S2_B["登录计时均衡 + LoginRequest 长度上限 + 2FA enroll 限流键解耦"]
    S2 --> S2_A
    S2 --> S2_B

    S3_A["P0：6 处限流器 Redis 化 + JWT 即时吊销缓存 + SSE Redis Pub/Sub"]
    S3_B["P1：浏览写缓冲 + UserFacade 热缓存 + 推荐/榜单/板块/标签/统计缓存"]
    S3 --> S3_A
    S3 --> S3_B
```

### 行动清单汇总

1. **架构精简（`common-spring`）**：移除 `SpringContextHolder`；建议将 `SensitiveWordMatcherConfiguration` 合并至 `common-web`（同时为 `LocalFileStorage`/`WebMvcConfig` 补齐默认目录或条件开关）后删除 `common-spring` 模块，或若坚持 `common-web` 与 `common-core` 解耦则直接删模块并将 5 行 `@Bean` 下沉至 `content`/`notification`。
2. **启动与保密红线修复（无需等待 Redis）**：
   - 修复 4 个服务启动类的 `com.stellarloft.security` 扫描缺失并补齐 `AutoConfiguration.imports`；
   - 配置网关与反向代理的真实 IP 清洗策略，替换掉盲信客户端首段 `X-Forwarded-For` 的 `IpUtils` 实现；
   - 取消 5 个服务硬编码的 `spring.profiles.active: dev`，在非 dev 环境对 `STELLAR_JWT_SECRET`、`STELLAR_TOTP_KEY`、`STELLAR_INTERNAL_TOKEN`、`STELLAR_DELETION_STATUS_KEY` 实施启动期 fail-fast 强校验；
   - 补齐登录哑哈希防计时侧信道、`LoginRequest` 长度上限与 `notification-service` 的 `/internal/**` 鉴权防线。
3. **Redis 分批引入**：优先按“**P0（限流 / JWT 吊销 / SSE 广播）→ P1（浏览写缓冲 / `UserFacade` / 推荐与热点只读缓存）→ P2（角标 / 配额 / 调度锁）**”顺序接入，通过接口实现切换保持现有单元测试与业务层零侵入。
