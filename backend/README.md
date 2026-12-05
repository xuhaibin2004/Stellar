# 繁星阁 StellarLoft —— 后端工程（新版骨架）

新版后端从 `Stellar/backend` 的 `platform-common` 迁出，按「变更频率 + 依赖方向」重排为 4 个 `common-*` 模块。
旧工程保持不动；新工程的坐标版本为 `0.2.0-SNAPSHOT`，避免覆盖本地仓库里的 `0.1.0-SNAPSHOT` 旧构件。

## 目录结构

```
backend/
├── pom.xml                       # 父 POM：Boot 3.5.16 + Cloud 2025.0.3 BOM，聚合 common + services + gateway
├── README.md
├── common/
│   ├── pom.xml                   # 平台公共层聚合
│   ├── common-core/              # 核心工具、常量（变更频率：极低，零框架依赖）
│   ├── common-api/               # 跨服务契约：统一返回、DTO / SPI（变更频率：中，零框架依赖）
│   ├── common-web/               # Web 配置、全局异常、统一返回装配、敏感词装配与热更新同步、Redis 限流支撑（变更频率：低）
│   └── common-security/          # JWT / 认证过滤器 / 令牌吊销 / 401·403 响应（变更频率：低）
├── services/
│   ├── pom.xml                   # 业务服务聚合
│   ├── mail-service/             # 8091
│   ├── content-service/          # 8090
│   ├── notification-service/     # 8092
│   ├── governance-service/       # 8093
│   └── identity-service/         # 8094
└── gateway/
    ├── pom.xml                   # 纯 WebFlux 网关：8080
    └── src/main/java/com/stellarloft/
        ├── StellarGatewayApplication.java
        └── gateway/SentinelGatewayConfig.java
```

## 业务服务分层

5 个服务各自保留独立 Boot 启动类与端口，主代码统一按三层组织：

| 层 | 包 | 职责 |
|---|---|---|
| 接口层 | `controller` | HTTP 入参校验、鉴权注解、调用 service；不直接依赖 Mapper |
| 业务层 | `service` + `service/impl` | 接口与实现分离；领域服务、命令/查询执行器按子包放置 |
| 持久层 | `map` | MyBatis-Plus `BaseMapper` 与注解 SQL；无 XML |
| 转换层 | `converter` | `Entity ↔ DTO ↔ VO` 的唯一转换入口；聚合根全量覆盖，复杂组合 VO 也在 converter 内组装 |

每个服务模块必须存在 `converter` 包。`ArchitectureGateTest` 在 `mvn verify` 阶段校验：
Controller 不直接 import Mapper、`*ServiceImpl` 位于 `service/impl`、`*Mapper` 位于 `map`、每个实体都有对应 converter。


## 模块职责

| 模块 | 职责 | 变更频率 | 编译期依赖 |
|---|---|---|---|
| `common-core` | 纯 JDK：Markdown 摘要、图片魔数、文本截断、邮箱脱敏、LIKE 清洗、敏感词匹配内核 | 极低 | 无 |
| `common-api` | 跨服务契约：`ApiResponse` / `PageResult` / `ErrorCode` / `BizException`，以及 `content.api`、`moderation.api` 等跨域 SPI | 中 | 无 |
| `common-web` | `CorsConfig` / `JacksonConfig` / `MyBatisPlusConfig` / `OpenApiConfig` / `WebMvcConfig`、`GlobalExceptionHandler`、`FileStorage`、`IpUtils`、`PageResults`、`SensitiveWordMatcherConfiguration`（配置 → Bean）、`lexicon/*`（动态词库同步：协调器 / 发布器 / 弹性订阅管理器，无 Supplier 时全程惰性）、`RedisSlidingWindow` / `RedisStartupCheck` / `RedisSupportConfiguration`（Redis 限流与启动自检，可降级）、`cache/*`（`CacheStore` + `JsonCache` + `UserSnapshotCache` 通用读缓存）、`remote/RemoteErrors`（远端错误还原） | 低 | `common-api` + `common-core` + Web / Redis 技术栈 |
| `common-security` | `JwtTokenProvider` / `JwtAuthenticationFilter` / `JwtProperties`、`TokenRevocationStore`（Redis / 内存双实现）、REST 401·403 响应（通过 `AutoConfiguration.imports` 自动注册，不含 `SecurityFilterChain`） | 低 | `common-api` + Spring Security + Redis |
| `gateway` | 纯 WebFlux 统一 API 网关：显式路由、Nacos 服务发现、Sentinel 网关流控、CORS、响应头去重 | 低 | `common-api` + Gateway / Nacos / Sentinel |

### 依赖规则

```
common-core ──┐
              ├──→ common-web      （Web 技术件 + 敏感词装配与热更新同步 + Redis 限流 / 通用缓存 + 远端错误还原）
common-api  ──┤
              └──→ common-security （JWT / 认证过滤器 / 令牌吊销 / 401·403）
```

1. `common-core` 与 `common-api` **零框架依赖**（禁止 Spring / MyBatis / Servlet / Swagger / Lombok），
   分别由 `CorePurityTest`、`ApiPurityTest` 在构建期强制校验。
2. `common-api` 只能向下依赖 `common-core`；`common-web` / `common-security` 不得被契约模块反向依赖。
3. `common-security` 不提供 `SecurityFilterChain`：安全过滤链仍由各 boot 模块自治。
4. 网关（WebFlux）只应依赖 `common-api` 与 Gateway / Nacos / Sentinel 技术栈，避免被 `common-web` 的 MVC 技术栈传染。

## API 网关

`gateway` 是独立聚合模块，应用名 `stellar-gateway`，默认端口 `8080`，保持纯 WebFlux：

- Nacos 服务发现 / 配置：`NACOS_ADDR`（**必填**，`cloud` profile 无默认值）、`NACOS_NAMESPACE`（默认 `public`）、
  `NACOS_USERNAME` / `NACOS_PASSWORD`（默认见「中间件」一节）
- Sentinel 网关流控：`gw-api` / `gw-flow` 两个 Nacos 数据源（与 Nacos 配置共用 `NACOS_NAMESPACE`），当 Nacos 未下发规则时自动回退加载 `gateway/src/main/resources/sentinel/` 基线 JSON（Nacos 推送后自动覆盖）；限流返回 HTTP 429 + 统一 JSON
- 全局 CORS：来源由 `STELLAR_CORS_ALLOWED_ORIGINS` 注入（默认 `http://localhost:5173,http://127.0.0.1:5173`），允许 credentials
- 默认过滤器：`DedupeResponseHeader=Access-Control-Allow-Origin Access-Control-Allow-Credentials Vary, RETAIN_UNIQUE`
- 可信代理：`spring.cloud.gateway.server.webflux.trusted-proxies` 必填（默认 loopback / RFC1918 / link-local / CGNAT / IPv6 ULA·link-local），生产用 `STELLAR_TRUSTED_PROXIES` 覆盖；未配置或配成 `.*` 会启动失败
- 内置转发头：`forwarded.enabled=false`，`x-forwarded.{for,host,proto,port,prefix}-enabled=false`；保留 `x-forwarded.enabled` 默认 true，避免 Gateway 4.3.5 重新注册 `RemoveXForwardedHeadersFilter`
- Host 允许列表：`stellar.gateway.allowed-hosts`（`STELLAR_ALLOWED_HOSTS`，默认 `localhost,127.0.0.1,[::1]`），只匹配 host、端口不参与，支持 `*.example.com`
- 连接超时 5s、响应超时 300s
- 不暴露 `/internal/**`、`/v3/api-docs`、`/swagger-ui`、`/actuator`；业务服务仅放行
  `GET /actuator/health/**`，metrics 只通过 JMX 暴露

路由表按 5 个服务显式拆分，共 7 条；`order` 用于处理真实路径冲突：

| order | 路由 | 目标 | 路径 |
|---:|---|---|---|
| 0 | `stellar-mail-route` | `lb://stellar-mail` | `/api/emails/**`、`/api/admin/suppressions/**` |
| 1 | `stellar-content-favorites-route` | `lb://stellar-content` | `/api/users/me/favorites` |
| 2 | `stellar-identity-avatar-route` | `lb://stellar-identity` | `/uploads/avatars/**` |
| 3 | `stellar-identity-route` | `lb://stellar-identity` | `/api/auth/**`、`/api/users/**`、`/api/account/**`、`/api/badges/**`、`/api/leaderboard/**`、`/api/admin/users/*/security/**` |
| 4 | `stellar-governance-route` | `lb://stellar-governance` | `/api/announcements/**`、`/api/reports/**`、`/api/admin/{reviews,reports,users,statistics,messages,logs,announcements}/**`、`/api/admin/{posts,questions,answers,comments,answer-comments,question-comments}/**` |
| 5 | `stellar-content-route` | `lb://stellar-content` | `/api/posts/**`、`/api/questions/**`、`/api/answers/**`、`/api/comments/**`、`/api/answer-comments/**`、`/api/question-comments/**`、`/api/boards/**`、`/api/tags/**`、`/api/search/**`、`/api/recommendations/**`、`/api/uploads/**`、`/uploads/**`、`/api/admin/{content,boards,tags}/**` |
| 6 | `stellar-notification-route` | `lb://stellar-notification` | `/api/notifications/**`、`/api/messages/**`、`/api/conversations/**` |

关键约定：

- `/api/users/me/favorites` 必须先于 identity 的 `/api/users/**`，否则会被身份服务截走。
- `/uploads/avatars/**` 必须先于 content 的 `/uploads/**`，否则头像会被内容服务截走并 404。
- `/api/admin/users/*/security/**` 必须先于 governance 的 `/api/admin/users/**`。
- 不设置 `/api/**` 兜底：多服务拆分后无法安全兜底，未知路径由网关直接 404。
- 网关不解析 JWT、不做权限校验，鉴权仍由各服务的 `SecurityConfig` 负责。
- 新增服务或新增顶层路径前缀时，必须同步 `gateway/src/main/resources/application.yml` 与
  `GatewayCorsDedupeAndPathMatrixTest`。

## 迁移对照

| 旧位置（`Stellar/backend/platform-common`） | 新位置 | 说明 |
|---|---|---|
| `common-core/common/api/*` | `common-api/common/api/*` | 统一返回 / 错误码 / 业务异常 / 分页；包名不变，服务侧 import 零改动 |
| `common-core/content/api/QuotaType` | `common-api/content/api/QuotaType` | 跨域配额枚举属契约 |
| `common-core/moderation/api/*` | `common-api/moderation/api/*` | 治理扩展点 SPI 与动作常量 |
| `common-core/util/*` | `common-core/util/*` | 纯 JDK 工具原样迁移 |
| `common-core/sensitive/SensitiveWordMatcher` | `common-core/sensitive/*` + `common-web` 装配 | 内核去掉 Spring 注解；配置绑定下沉到 `common-web` 的 `SensitiveWordMatcherConfiguration`；V53 起新增 `SensitiveWordNormalizer` / `MatchMode` / `SensitiveWordRule` / `AhoCorasickAutomaton`（自动机为包级私有）；阶段二新增 `common-web/lexicon/*`（协调器 / 发布器 / 弹性订阅管理器）；阶段三新增 `governance-service` 的 entity / map / service / controller 四层词库治理；阶段四在 `content` / `notification` / `identity` 各加一组 Feign 快照拉取适配器并补全身份域防线（见「动态敏感词词库」） |
| `common-web/*` | `common-web/*` | 包名与职责不变 |
| `common-security/*` | `common-security/*` | 原样迁移，补齐显式依赖 |
| `common-test/*` | 未迁移 | 旧门禁面向 46 个 pom 的全仓（services / contracts），骨架阶段无法运行；新边界门禁已内嵌到 core / api |

### 关键 API 变化

| 变化 | 原因 | 迁移方式 |
|---|---|---|
| `ErrorCode#getHttpStatus()` 由 `HttpStatus` 改为 `int`（如 `409`） | 避免契约模块为了枚举引入 `spring-web` | `ResponseEntity.status(int)` 可直接使用；断言改成数值 |
| `PageResult.from(IPage)` 移到 `common-web` 的 `PageResults.from(IPage)` | `IPage` 属持久化技术栈，契约模块不能依赖 MyBatis-Plus | 换 import：`com.stellarloft.common.web.PageResults` |
| `BizException` 去掉 Lombok `@Getter` | 契约模块零框架依赖 | `getErrorCode()` 签名不变 |
| `SensitiveWordMatcher` 由 `@Component` 改为纯类 | 内核与 Spring 装配分离 | 服务仍按类型注入；Bean 由 `common-web` 注册 |
| `JwtAuthenticationFilter` 构造器新增 `TokenRevocationStore` | 每次请求需校验令牌是否被即时吊销 | 过滤器仍由 `common-security` 自动配置创建，服务的 `SecurityConfig` 无需改动 |
| `JwtTokenProvider.TwoFactorChallenge` 新增 `jti` | 二次验证挑战令牌需一次性消费 | 记录构造为 provider 内部实现，外部只读 `userId` / `role` |
| `POST /api/auth/register` 新增必填 `emailCode`，`phone` 被拒绝 | 手机号注册关闭、邮箱需 6 位验证码证明归属 | 前端先调 `POST /api/auth/register/email-code` 拿码；移除手机号输入；详见「注册与邮箱验证码」 |
| `GET /api/admin/logs?operatorId=0` 由 400 变为合法筛选 | 到期自动解封 / 解禁以约定 ID `0` 记录，`@Positive` 会把它拦掉 | 改为 `@Min(0)`；`operatorId=0` 即「系统自动」，详见「到期解封 / 解禁（自动化）」 |
| `UserBanExpiryService` → `UserPunishmentExpiryService`、`UserBanExpiryJob` → `UserPunishmentExpiryJob` | 同一套逻辑同时覆盖封禁与禁言，并接入审计 / 通知 / 邮件 | 仅 identity 内部类名变化；`UserMapper.selectExpired{Ban,Mute}Ids` 新增游标参数 `afterId` |
| 新增 `PUT/DELETE /api/tags/{id}/follow`、`GET /api/tags/following`（V52） | 标签关注需要独立的写入口与「我关注的标签」列表 | `GET /api/tags/following` **必须登录**（Security 规则声明在 `/api/tags/**` 通配之前），游客 `401/10003` |
| `GET /api/posts` / `GET /api/questions` 新增 `followingTags` 参数（V52） | 只看我关注标签的内容 | 需登录；与 `following=true` 同传 → `400/10001`；可与 `boardId` / `tagId` / `sort` 组合 |
| `TagResponse` 新增 `followerCount` / `following`（V52） | 标签详情回显关注人数与当前用户是否已关注 | 游客与列表类接口的 `following` 为 `null`（前端据此隐藏关注按钮）；构造调用需补两个参数 |
| 新增 `/api/admin/sensitive-words/**` 与 `/internal/sensitive-words/snapshot`（V53） | 动态词库的后台治理与跨服务回源 | 后台接口仅 ADMIN（版主 403）；内部端点走 `X-Internal-Token` fail-closed；网关已加路由 |

## 安全基线（§3.4 审计修复）

### 客户端 IP：网关清洗 XFF，下游只接受合法字面量

生产拓扑约定：**客户端 → Nginx/ALB（TLS 终止）→ 私网网关（8080）**，业务服务端口不对外，网关端口不直接暴露公网。

1. `spring.cloud.gateway.server.webflux.trusted-proxies` 必须配置可信代理正则；否则 Gateway 4.3.5 会注册
   `RemoveXForwardedHeadersFilter`，在 `NettyRoutingFilter` 转发前删除全部 `x-forwarded-*`。
   生产应把 `STELLAR_TRUSTED_PROXIES` 收窄到 Nginx/ALB 的具体出口地址或网段；多层代理需列出每一层。
2. `XffSanitizeGlobalFilter`（`gateway`，`HIGHEST_PRECEDENCE`）先删除所有 `X-Forwarded-*`、`Forwarded`、
   `X-Real-IP`、`Proxy-Client-IP`、`WL-Proxy-Client-IP`、`Client-IP`、`True-Client-IP`、`CF-Connecting-IP` 等转发类头，
   再按可信代理链写入规范化值。对端可信时从右向左跳过可信代理跳，取第一个非可信 IP；对端不可信时完全忽略客户端 XFF。
3. `X-Forwarded-Host` 只接受 `stellar.gateway.allowed-hosts` 内的值：可信对端优先用上游值，否则回退 `Host`；
   都不匹配则删除该头。`X-Forwarded-Proto` / `X-Forwarded-Port` 在可信对端提供合法值时保留，否则按请求 scheme 与 Host 端口推导。
4. 网关同时写入 `X-Real-IP` 作为兜底。下游 `IpUtils.getClientIp` 依次取 XFF 首个合法 IP 字面量（最多 20 段）、
   `X-Real-IP`、`getRemoteAddr()`，都不可用返回 `unknown`。因此即使中间层再次删除 XFF，下游仍能拿到真实 IP。

> ⚠️ 直连业务服务（绕过网关）会让 XFF 重新变成可伪造的。这是**部署约束**，代码不提供
> 「信任开关」以免被误配成生产环境信任公网头。
>
> ⚠️ 对端不命中 `trusted-proxies` 时，内置 `XForwardedHeadersFilter` 仍会 fail-closed 删除所有 `x-forwarded-*`；
> 这是预期的「不支持公网直连网关」行为。`X-Real-IP` 兜底仍可让下游拿到真实对端 IP。

### 上传文件与静态资源

- **归属**：identity 只写 `uploads/avatars/**`，content 只写 `uploads/posts/**`；网关把
  `/uploads/avatars/**` 路由到 identity，其余 `/uploads/**` 路由到 content。identity 仅匿名放行
  `GET/HEAD /uploads/avatars/**`，帖子配图由 content 的 `SecurityConfig` 独立放行 `GET/HEAD /uploads/**`
  （浏览器 `<img>` 不带 `Authorization`）；两边的写方法（`POST`/`DELETE` 等）都必须认证。
- **多实例**：`STELLAR_UPLOAD_DIR` 必须是所有 identity/content 副本共享的**绝对路径**（NFS、EFS、
  CephFS 等），并保证各服务进程对同一目录有读写权限。使用本地相对目录（默认 `./uploads`）只适用于
  单实例；多副本会因文件只落在其中一台而出现随机 404。
- **启动门禁**：激活 `cloud` / `prod` / `production` / `staging` 任一 Profile 时，`LocalFileStorage`
  会在启动阶段校验「绝对路径 + 目录可写」，不满足直接 fail-fast 阻断启动（不再只打 WARN 静默运行）。
  单副本 cloud 联调确需相对路径时显式设置 `stellar.upload.allow-relative-in-cloud=true`；
  `dev` / `test` Profile 行为不变。
- **迁移**：切换到共享卷时，把历史 `uploads/avatars` 与 `uploads/posts` 原样复制到共享根目录；
  未复制、未登记的历史文件仍可能 404 或在注销后残留。
- **路径安全**：`LocalFileStorage` 要求 `category` 是存储根下的严格子目录、`filename` 是单段文件名，
  拒绝 `..`、绝对路径、反斜杠与符号链接目标；`delete` 只处理 `/uploads/...` 本地路径，外部头像 URL 直接忽略。
- **部署约束**：identity/content 端口不得直接暴露公网，所有静态请求经网关进入。

### 登录限流三维度

登录入口在执行 `BCrypt` 密码比对前，通过单次 Lua 脚本（`RedisSlidingWindow#tryAcquireAll`；降级时按 key 排序加锁）原子完成「全维度校验 + 占位」，彻底封堵并发穿透与 CPU 放大；任一维度超限即返回 `429 / 30002`，对外不暴露触发维度：

| 维度 | 阈值 | 拦截目标 |
|---|---|---|
| IP × 账号 | 5 次 / 1 分钟 | 单点爆破 |
| 纯账号 | 15 次 / 10 分钟 | 分布式代理池打同一账号 |
| 纯 IP | 30 次 / 1 分钟 | 单 IP 撞库海量账号 / 并发冲刷 |

凭证校验通过且允许登录后只清零「IP × 账号」与「纯账号」两个账号相关桶；**纯 IP 桶不清零**，
按窗口自然过期，避免攻击者每失败若干次就用自有账号成功登录一次来重置同 IP 撞库计数。
OAuth 回调的 `oauth-cb-ip:*` 同样不在成功后清零。两次验证注册的键也已拆分（`2fa-enroll-setup:` / `2fa-enroll-enable:`）：
此前共用一键且 setup 成功后会 reset，等于给了攻击者「试错码失败 → 重调 setup → 计数清零」的免费重置入口。

### 业务频控与等级化每日创作配额

除登录与网关 Sentinel 基线流控（认证 `80 QPS`、上传 `50 QPS`、SSE 建连 `100 QPS`、核心互动写 `400 QPS`、公开读 `800 QPS` 及各服务路由兜底阈值）外，业务接口另设单用户滑动窗口频控与声望等级每日创作上限（超限统一返回 `429 / 30002`）：

- **接口级频控**：发表评论 `5 次 / 分钟`、上传图片 `10 次 / 分钟`、发送私信 `20 次 / 分钟`、提交举报 `20 次 / 小时`。
- 所有接口频控均改为单次原子「检查 + 占位」，不再使用 `check/count` 后 `record/insert` 的两步竞态；
  邮箱验证 / 换绑 / 找回密码的令牌签发与邮件小时桶同样走原子限流。
- **每日创作配额（`ReputationLevel` + `QuotaPolicy`）**：由 `t_content_daily_quota` 在内容写事务内原子占位，
  并发不会超限；三类评论统一使用 `COMMENT` 一行，避免各自统计导致 3 倍限额。配额按提交次数累计
  （**包含草稿、待审核与已逻辑删除内容**，避免删帖绕过），仅作用于创作入口；历史行保留 7 天后清理：

| 等级 | 称号 | 声望门槛 | 每日发帖 | 每日提问 | 每日回答 | 每日评论 |
|---|---|---:|---:|---:|---:|---:|
| `L1` | 初来乍到 | 0 | 3 | 3 | 5 | 20 |
| `L2` | 见习成员 | 50 | 5 | 5 | 10 | 40 |
| `L3` | 正式成员 | 200 | 10 | 10 | 20 | 60 |
| `L4` | 资深成员 | 500 | 15 | 15 | 30 | 80 |
| `L5` | 技术专家 | 1200 | 20 | 20 | 40 | 100 |
| `L6` | 社区元老 | 3000 | 30 | 30 | 60 | 150 |

### 防账号枚举与计时侧信道

- 账号不存在与密码错误返回**同一个**错误码与文案（原有行为）。
- 账号不存在时也执行一次 BCrypt（哑哈希，构造期算一次后复用），使两条路径耗时同量级。
- 封禁校验仍在密码校验**之后**：未认证的攻击者不能靠响应差异探到封禁状态。

### 注册与邮箱验证码

本轮起注册方式收敛为**邮箱注册**，手机号注册暂时关闭：

- `POST /api/auth/register/email-code`（公开）发送 6 位数字验证码，10 分钟有效；同一邮箱 60 秒冷却、
  5 次/小时，同一 IP 20 次/小时（超限统一 `429/30002`）。邮箱已注册直接 `409/20002`，不额外制造枚举面。
- `POST /api/auth/register` 必须携带 `emailCode`；验证码校验在事务外完成，建号即写 `email_verified_at`，
  新账号无需再走「登录后验证邮箱」。验证码错误 / 过期 / 尝试超过 5 次统一 `400/20012`。
- 验证码只存摘要（`SHA-256(邮箱 + 码)`），Redis 键是邮箱的 SHA-256，**邮箱明文与验证码都不进 Redis、不进日志**；
  发码与校验都 fail-closed：Redis 不可用时返回 `500`，既不误判为「码错」也不误放行。
- 建号成功后才删除验证码：用户名冲突等失败场景允许用户用同一个正确码换参数重试。
- 验证码邮件走 `POST /internal/mails/registration-code`（`X-Internal-Token`），此时账号尚未创建，
  outbox 行 `user_id` 为 NULL（V40 放宽可空），调度器跳过「用户已删除」检查、正常投递。
- **GitHub OAuth 视同邮箱注册**：首次登录且 GitHub 没有已验证邮箱时拒绝自动建号（`409/20005`，审计记
  `OAUTH_EMAIL_MISSING`）；有已验证邮箱时行为不变（`email_verified_at` 直接写入，免验证码）。
- 验证码存储在 Redis（`stellar.redis.enabled=true`）；关闭 Redis 时退化为单实例内存，
  **多副本部署必须开启 Redis**，否则验证码只在发码的那台机器上有效。

| 环境变量 | 默认值 | 用途 |
|---|---:|---|
| `STELLAR_REGISTRATION_PHONE_ENABLED` | `false` | 手机号注册开关（`true` 恢复旧行为） |
| `STELLAR_REGISTRATION_EMAIL_CODE_REQUIRED` | `true` | 邮箱验证码开关（`false` 整体回滚为不验证邮箱） |
| `STELLAR_REGISTRATION_CODE_TTL` | `PT10M` | 验证码有效期 |
| `STELLAR_REGISTRATION_RESEND_COOLDOWN` | `PT60S` | 同邮箱重发冷却 |
| `STELLAR_REGISTRATION_MAX_VERIFY_ATTEMPTS` | `5` | 同码最多校验次数（达到即作废） |
| `STELLAR_REGISTRATION_MAX_CODES_PER_EMAIL` | `5` | 同邮箱每小时发码上限 |
| `STELLAR_REGISTRATION_MAX_CODES_PER_IP` | `20` | 同 IP 每小时发码上限 |

### 并发控制与锁序

- **唯一键冲突后的重查必须使用当前读**：MySQL 默认 `REPEATABLE READ` 下，撞唯一键后普通
  `SELECT` 仍读事务起始快照。私信 `findOrCreateConversation`、注册与 OAuth 绑定冲突恢复
  均改用 `FOR UPDATE` 锁定读，避免把并发赢家误判为不存在并返回 409。
- **投票事务统一 `READ_COMMITTED`**：回答投票与三类评论投票都采用「条件切换 UPDATE +
  `INSERT IGNORE`」；RC 消除反向切换的间隙锁/插入意向锁死锁，回答投票另加最多 3 次
  死锁/锁等待瞬态重试。
- **内容状态迁移先锁行**：帖子/问题/回答的发布、编辑、审核通过/驳回、隐藏、作者删除与管理员删除
  均在事务内锁定目标行；回答与评论删除遵守「先问题/顶级评论、后自身」的固定锁序，防止并发
  重复加减板块、标签、作者计数与声望。
- **互动计数不做插入前 SELECT**：点赞/收藏直接尝试插入，唯一键冲突视为幂等 no-op，避免 RR
  旧快照把并发赢家已更新的计数读回旧值。
- **私信未读与预览**：`markRead` 先锁会话行再清零；发送把「未读 +1」与「末条预览」拆成两条
  SQL，预览仅在 `last_message_id` 更新时覆盖，乱序消息不会回退列表摘要，也不会吞掉并发未读。
- **私信撤回 / 单向删除 / 隐藏会话**（V46）：撤回（`POST /api/messages/{id}/recall`，120 秒窗口
  `stellar.message.recall-window-seconds`）置 `status=RECALLED` 双向生效，原未读消息同步置已读并
  `GREATEST` 钳制扣减接收者未读，末条预览改占位文案并推 `message_recalled` 帧；单向删除
  （`DELETE /api/messages/{id}`）只置 `deleted_by_sender/receiver` 本侧标记，对方视图、未读、预览与
  举报取证零影响，删末条时回写本侧 `*_override_last_message_*` 局部预览；隐藏会话
  （`DELETE /api/conversations/{id}?clearHistory=`）清零本侧未读并可推进 `cleared_before_id` 清屏水位，
  对方发新消息时 `updateLastMessageIfNewer` 原子复位 `hidden=0`、覆写列清空（水位保留，老历史不回潮）。
  撤回后的消息拒绝新建举报（`reportRef` 404），已入库工单管理员 `adminRef` 仍可查证原文。
- **关注锁序**：关注、取消关注与注销清理统一按用户 ID 升序加行锁；注销编排不预先锁本人行，
  由关注清理按全局升序建立锁后用 `FOR UPDATE` 当前读重查关系；关注额度在持有本人行锁后
  判定，取消关注允许对端已注销并释放关注名额，返回的粉丝数以锁内重读为准。
- **举报处理幂等**：状态更新带 `WHERE status='PENDING'` 条件，只有赢家写审计与通知；处理人必须是
  活跃 MODERATOR/ADMIN，不能处理针对自己的举报，MODERATOR 不能处理 MODERATOR/ADMIN 作者的举报。

### 事务性 Outbox、审计状态机与幂等消费

跨服务通知、声望/计数同步、治理审计不再依赖 `@Async + AFTER_COMMIT + fail-open`：

- **Outbox 表**：`t_event_outbox` 与业务写在同一事务内插入，业务回滚则事件不落行；`event_id` 同时作为
  下游幂等键。状态为 `PENDING / SENDING / SENT / SKIPPED / FAILED`，按
  `30s → 2m → 10m → 30m → 2h → 6h` 退避重试，默认最多 10 次；`SENDING` 超过 5 分钟自动回收。
- **保序**：同一 `aggregate_key` 只允许最小 ID 的未终态行在途，确保同一用户的声望/计数命令严格按产生顺序
  投递，避免乱序导致 `0` 截断漂移。4xx 业务错误落 `FAILED`/`SKIPPED`；超时、5xx、429 进入退避重试。
- **消费幂等**：`t_event_inbox` 以 `(consumer,event_id)` 为主键；`InboxGuard` 在同一事务内执行
  `INSERT IGNORE + 业务动作`，动作失败会回滚 inbox 行，Outbox 可安全重试。内部端点统一接受
  `X-Event-Id`，notification 的 `NotificationEventEnvelope` 也携带 `eventId`。
- **治理审计状态机**：`t_moderation_log.status` 为 `PENDING / SUCCESS / FAILED / UNKNOWN`。治理处置先用
  `REQUIRES_NEW` 写 `PENDING`，远端动作期间不持有数据库连接与行锁；成功后短事务写 `SUCCESS` 并登记通知
  Outbox，失败写 `FAILED`。超过 5 分钟仍为 `PENDING` 的对账任务标记 `UNKNOWN` 并 ERROR 告警，后台日志页
  默认只展示 `SUCCESS` 行（`status=ALL` 可查 `FAILED`/`UNKNOWN` 对账异常）。
- **后台日志检索与安全导出（仅 ADMIN）**：`GET /api/admin/logs` 支持 `action`/`operatorId`/`targetType+
  targetId`（校验走 `ModerationTargetType` 全集，含 BOARD/TAG/ANNOUNCEMENT/LOG）/`status`/`from..to`；
  `GET /api/admin/logs/export` 流式导出 CSV（UTF-8 BOM + RFC-4180 + 公式注入转义）或 JSONL，游标分批
  （`id < lastId + ORDER BY id DESC + LIMIT 500`）、缺省近 30 天、跨度上限 90 天、单次 10,000 行硬上限
  （`X-Export-Truncated: true` + 尾行提示）；导出行为写 `ADMIN_LOG_EXPORT` 审计（REQUIRES_NEW 切写池）。
- **管理端登录审计检索（仅 ADMIN）**：`GET /api/admin/login-audits` 支持 `userId` / `unmatchedOnly`
  （`user_id IS NULL` 撞库与纯 IP 探测样本，与 userId 互斥）/ `result` / `reason` / `clientIp` 精确反查 /
  `accountMasked` 右前缀 / `from..to`（默认近 7 天，跨度不超过审计保留窗口）；响应与日志零明文 IP，
  一律 `IpMask` 脱敏。
- **管理员用户治理与徽章后台（仅 ADMIN）**：governance `/api/admin/users/**` 支持角色升降与 DISABLED
  停用/启用（防自改、防末位活跃 ADMIN 降级/停用、变更即吊销全部令牌并清缓存；启用绝不旁路解封 BANNED）
  与管理员人工调分（`SUM(delta)==reputation` 不变量、公开明细零泄漏操作人）；identity
  `/api/admin/badges/**`、`/api/admin/users/{id}/badges/**` 提供徽章后台 CRUD 与人工颁撤
  （`is_system=1` 保护、停用徽章禁止新颁）。
- **批量审处与举报自动收敛（MODERATOR/ADMIN）**：`POST /api/admin/reviews/batch`（批量审核）、
  `POST /api/admin/content/batch`（批量处置，能力矩阵 fail-fast）、`POST /api/admin/reports/batch-resolve`
  （批量处理举报，批内被前序收敛的工单记 `CONVERGED` 不报 409）；批量预检走 O(1) 批量 `adminRefs`
  与 fail-closed 批量角色查询（`/internal/users/roles`，禁用 fail-open 的 findBriefs）；执行按
  `(targetType, targetId ASC)` 排序、逐条独立短事务审计，单项失败不影响同批；举报受理与直接
  隐藏/删除内容均按 id 升序锁收敛同目标 PENDING 举报并逐个发 `ReportResolvedEvent`。
- **公告定时发布与 IMPORTANT 强制弹窗（管理端 ADMIN）**：governance `/api/announcements/**` 支持定时发布
  （`RedisLeaseLock` 抢占 + 条件更新单赢家，多实例只有一个到期发布成功）与已读/确认记录（`t_announcement_read`）；
  IMPORTANT 公告发布经 Outbox + Redis Pub/Sub 触发全站 SSE `announcement_popup` 强制弹窗，配合
  `GET /api/announcements/pending-popups` 拉取 + `POST /api/announcements/{id}/acknowledge` 确认双保险兜底，
  不写扩散 `t_notification`；权限口径：管理端 ADMIN，`pending-popups`/`read`/`acknowledge` 需登录，游客公告列表不受影响。
- **搜索过滤与排序扩展（content，游客可读）**：`GET /api/search/{type}` 与 `GET /api/search` 新增可选
  `boardId/tagId/authorId/from/to/solved` 过滤（`from/to` 自然日闭区间含当天；`authorId` 命中查看者互黑直接空页；
  `type=user|tag` 传内容过滤或 `type=post` 传 `solved` 均 400/10001，概览为宽松口径并以 `filters` 回显），
  `sort` 扩为 `relevance|latest|hot|likes` 白名单（`likes` 仅 post/answer，问题无点赞列显式拒绝；
  搜索排序不带 `is_pinned`），`counts` 按同一组过滤条件统计；列表侧 `tagId` 过滤由内存 `IN` 改为
  参数绑定的 `EXISTS` 子查询（`{0}` 占位符走预编译参数）。
- **搜索按标签匹配内容（content，游客可读）**：整词精确命中启用标签（含别名）后，该标签下的帖子 / 问题
  一并纳入结果，`relevance` 下标签命中排前（`hot / latest / likes` 不受影响）；`SearchItemResponse` 新增
  `tags`（仅 post / question 有值，每页一次批量加载）与 `matchedByTag`。详见下文
  「搜索按标签匹配内容（Phase 3）」。
- **长事务拆分**：`AuthService.register` 的 BCrypt、`OAuthServiceImpl.bindGitHub` 的 GitHub HTTPS 请求，以及
  密码校验/BCrypt、邮件投递均移到事务外；治理处置保留同步 API 语义，但不再在长事务内执行 Feign。
- **通知同步消费**：notification 内部事件端点按 `eventId` 幂等落库；邮件入队与 SSE 推送经
  `AfterCommitExecutor` 移到提交后，任一步失败向上抛出由 Outbox 重试。identity 的账号邮件普通通知仍为
  best-effort，注销清理 `DELETE_USER_MAIL_DATA` 为 fail-closed。
- **清理与健康**：各 producer 清理 7 天前 `SENT`、30 天前 `FAILED`；各 consumer 清理 30 天前 inbox 行。
  删除一律走 `OutboxRetentionCleaner`：单批 `DELETE ... LIMIT 500`，循环到删不满一批为止，最多 20 批
  （单次上限 10,000 行，触顶打 warn 并把剩余留给下次调度），避免积压时一条无界 DELETE 长时间持锁、
  与 `OutboxDispatcher` 的认领/状态更新争锁。单表 SQL 失败只记 warn，不阻断同次任务的其它表。
  `OutboxHealthIndicator` 在存在 `FAILED` 或最老 `PENDING` 超过 10 分钟时转 `DOWN`。

Outbox 参数默认值：`dispatch-interval-ms=2000`、`batch-size=50`、`max-attempts=10`、`retention-days=7`、
`inbox-retention-days=30`、`cleanup-batch-size=500`、`cleanup-max-batches=20`，可用 `STELLAR_OUTBOX_*` 覆盖。

### 读写分离与连接池预算

- `stellar.datasource.rw-split` 启用后装配 `stellar-read-pool` / `stellar-write-pool` 两个 Hikari 池；
  角色级配置同时支持 `url` 与 `jdbc-url`（`jdbc-url` 优先），未配置角色 URL/账号时回退
  `spring.datasource.*`。读池强制 `readOnly=true`，写池为默认路由。
- `@Transactional(readOnly=true)` 走读池；无事务的 `GET/HEAD` 也走读池，其他请求与写事务走写池。
  `LazyConnectionDataSourceProxy` 保证命中缓存、未实际访问 JDBC 的只读请求不提前占用连接。
- 惰性解封改为 `UserPunishmentExpiryService.expireBanIfNeeded` 的独立写事务，读路径不会在只读从库执行 `UPDATE`；
  另有每 1 分钟批量清扫到期封禁与到期禁言（`UserPunishmentExpiryJob`），避免只读部署下依赖请求触发。
- 双池通过 `ReadWriteDataSourceHealthIndicator` 暴露 `active / idle / total / waiting`；仅
  `GET /actuator/health/**` 走 HTTP，Hikari metrics 通过 JMX 暴露。
- 连接池预算：`cluster-pool-size × expected-instances + reserve` 必须不超过 MySQL `max_connections`。
  默认单实例总池 64（content 12+10、identity 10+10、governance 8、notification 8、mail 6），按 2 实例 +
  20 预留需要至少 148 个连接；3 实例需要提高 `max_connections` 或下调池大小。cloud profile 下
  `fail-fast=true`，预算不足直接启动失败；dev 只记录 ERROR。

| 环境变量 | 默认值 | 用途 |
|---|---:|---|
| `STELLAR_RW_SPLIT_ENABLED` | `true` | 是否启用读写双池 |
| `STELLAR_DB_READ_MAX_POOL` | 各服务见上表 | 读池最大连接数 |
| `STELLAR_DB_WRITE_MAX_POOL` | 各服务见上表 | 写池最大连接数 |
| `STELLAR_DB_CLUSTER_POOL_SIZE` | `64` | 单实例总池预算 |
| `STELLAR_EXPECTED_INSTANCES` | `2` | 预算计算的实例数 |
| `STELLAR_DB_RESERVE_CONNECTIONS` | `20` | 运维预留连接 |
| `STELLAR_DB_BUDGET_FAIL_FAST` | dev `false` / cloud `true` | 预算不足是否阻止启动 |
| `STELLAR_OUTBOX_DISPATCH_INTERVAL_MS` | `2000` | Outbox 扫描间隔 |
| `STELLAR_OUTBOX_BATCH_SIZE` | `50` | 单轮认领条数 |
| `STELLAR_OUTBOX_MAX_ATTEMPTS` | `10` | 最大投递次数 |
| `STELLAR_OUTBOX_RETENTION_DAYS` | `7` | `SENT` 保留天数 |
| `STELLAR_OUTBOX_INBOX_RETENTION_DAYS` | `30` | Inbox 保留天数 |
| `STELLAR_OUTBOX_CLEANUP_BATCH_SIZE` | `500` | 保留期清理单批行数（`DELETE ... LIMIT`） |
| `STELLAR_OUTBOX_CLEANUP_MAX_BATCHES` | `20` | 单次清理最多批数（默认单次上限 10,000 行） |

### Profile 与密钥（非 dev 环境 fail-fast）

- 5 个服务的 `spring.profiles.active` 改为 `${SPRING_PROFILES_ACTIVE:dev}`，生产必须显式指定。
- 密钥守卫只在**仅 `dev`** 时跳过；只要同时激活 `cloud` / `prod` / `production` / `staging`，
  就按生产口径校验。因此 `SPRING_PROFILES_ACTIVE=dev,cloud` 不再让 JWT / Internal / TOTP 三道守卫失效。
- `JwtSecretGuard`（`common-security`，5 个服务自动生效）：非 dev 环境拒绝
  **源码公开的 dev 默认密钥**与短于 32 字节的密钥。
- `IdentitySecurityValidationConfig`（identity）：非 dev 环境强制 `STELLAR_INTERNAL_TOKEN`
  与独立的 `STELLAR_TOTP_KEY`（不再允许静默由 JWT secret 派生，否则轮换 JWT 密钥会让全站 2FA 种子不可解密）。
- 已删除 `stellar.security.deletion-status-key`：全仓无代码读取它，留着只会被误认为「生产也有默认密钥」。

| 环境变量 | 用途 | 非 dev 是否必填 |
|---|---|---|
| `STELLAR_JWT_SECRET` | JWT 签名密钥（≥32 字节，且不得等于 dev 默认值） | 是 |
| `STELLAR_TOTP_KEY` | TOTP 种子加密密钥 | 是（identity） |
| `STELLAR_INTERNAL_TOKEN` | 服务间 `/internal/**` 共享令牌 | 是 |
| `STELLAR_TRUSTED_PROXIES` | Gateway 可信代理 IP 正则（非 CIDR）；需覆盖每一层 Nginx/ALB 出口网段 | 是（gateway） |
| `STELLAR_ALLOWED_HOSTS` | 允许写入 `X-Forwarded-Host` 的 host 列表，逗号分隔，支持 `*.example.com` | 是（gateway，生产域名） |
| `STELLAR_EXPORT_MAX_BYTES` | 单个账号导出 ZIP 上限（字节，默认 33554432） | 否（identity） |
| `STELLAR_UPLOAD_DIR` | 上传文件根目录；多实例必须是所有 identity/content 副本共享的绝对路径（生产 Profile 下相对路径或不可写会启动失败） | 是（多实例） |

### 登录审计与数据清理

`t_login_audit`（V26）记录五类结果：`SUCCESS` / `FAILED` / `BLOCKED` / `CHALLENGE` / `RATE_LIMITED`。

- **只存脱敏账号**（`a***@example.com` / `138****5678` / `st***`），不存明文账号、密码、令牌、验证码。
- `client_ip` 存完整值仅用于取证，**不返回前端、不打印日志**；写审计失败只记一条 WARN（fail-open），
  不影响登录本身。
- 无按 `account_masked` 反查入口（防跨账号碰撞）；用户可经 `GET /api/account/login-history`
  分页查询本人留存窗口内的登录历史（强制 `user_id = 当前登录用户`，IP/设备严格脱敏）。

`IdentityDataCleanupJob` 每天 03:20 执行两件事：

| 任务 | 删除条件 | 保留期配置 |
|---|---|---|
| `t_user_token` | `expires_at` 早于保留期，或 `revoked_at` 早于保留期 | `stellar.token-cleanup.retention-days`（默认 7） |
| `t_login_audit` | `created_at` 早于保留期 | `stellar.audit.login-retention-days`（默认 30） |

只删「已过期 / 已吊销」的令牌行，**活跃会话永远不受影响**。

### 会话吊销与封禁即时生效

- access token 带可选 `sid`（会话家族 ID）；`t_user_token.session_id` 在同一登录设备的多次 refresh 轮换间保持不变。
- **封禁**：`UserServiceImpl.ban` 调用 `revokeAllByUserId`，同时吊销全部 refresh token、写入用户级 `min_iat`，
  已签发 access token 立即失效；`revokeAllByUserId` 发布 `UserSessionsRevokedEvent`，notification 在事务提交后
  异步调用 `DELETE /internal/users/{userId}/stream` 关闭该用户已建立的 SSE。
- **单设备下线**：`AccountSessionServiceImpl.revoke` / `revokeOthers` 除吊销 refresh 行外，还按 `session_id`
  写入 `auth:session:revoked:{sessionId}`；`revokeOthers` 保留当前 `X-Device-Id`，只踢其他设备。
- **refresh**：先校验令牌与用户状态（含封禁、强制 2FA 未完成）再轮换；已轮换令牌重放会触发
  `RefreshTokenReuseHandler` 的独立事务全量吊销与 `t_login_audit` 审计（`FAILED` / `REFRESH_TOKEN_REUSE`）。
- **2FA challenge**：消费标记 fail-closed；Redis 不可用、`jti` 缺失或 TTL 非正时按「已使用」处理，
  宁可登录失败也不允许 5 分钟挑战令牌被重放。
- 部署前签发的 access token 没有 `sid`，无法按设备精确吊销；会在 30 分钟内自然过期，封禁/改密等全量吊销仍通过
  `min_iat` 立即生效。

### 到期解封 / 解禁（自动化）

临时封禁（`status=BANNED` 且 `banned_until` 非空）与临时禁言（`muted_until` 非空）到期后自动恢复，
两条触发路径共用同一个写入口 `UserPunishmentExpiryService`：

| 路径 | 触发时机 | 入口 |
|---|---|---|
| 惰性解除 | 用户请求命中状态校验时 | `requireActiveUser` / `requireLoginAllowed` / `assertCanCreateContent` |
| 定时清扫 | 每 60 秒（`UserPunishmentExpiryJob`） | 扫 `banned_until` / `muted_until` 已到期的 ID，逐条调用 |

四条不变式（改这里之前请先读完）：

1. **并发单赢家**：解除一律是带到期条件的原子 `UPDATE ... WHERE ... AND <到期时间> <= now`。
   只有影响行数为 `1` 的那次调用才继续写审计、发通知、发邮件、清缓存；影响 `0` 行说明「已被别人解除」
   或「管理员刚好续期 / 改停用」，必须返回 `false` 让调用方**重读**最新状态——
   惰性路径上「读到期 → 管理员续封 → 写失败」这个窗口里，绝不能在内存里伪造 `ACTIVE` 放行。
2. **状态互斥**：`ban()` 清空 `muted_until`；`mute()` 拒绝 `BANNED` / `DISABLED` 目标（含已到期但尚未清扫的
   封禁），保证任何时刻都不会出现「封禁中且禁言中」的双处罚叠加与 `punish_reason` 互相覆盖。
   `DISABLED` 永不参与自动恢复。
3. **写事务隔离**：所有可能由 `GET` 触发的解除都走 `@Transactional(REQUIRES_NEW)`，
   绝不在 `stellar-read-pool` 上执行 `UPDATE`。
4. **门禁兼容**：`common-api` 保持零框架依赖；跨服务只引用 `api` / `event`；5 个服务各自维护自己的
   Flyway 基线（`db/migration/V1__init_<domain>.sql`），不再由 content-service 代管。

**审计**：`USER_AUTO_UNBAN` / `USER_AUTO_UNMUTE` 写入 `t_moderation_log`，与状态恢复同事务（经 Outbox）。
操作人是约定虚拟 ID `0`（`SystemOperator.ID`，`t_moderation_log.operator_id` 为 `NOT NULL` 且无外键，
零 DDL 迁移）；后台日志把它渲染成「系统自动」，并支持用 `?operatorId=0` 筛选，与人工 `USER_UNBAN` 区分。

**通知与邮件**：解封 / 解禁都写站内通知（`ACCOUNT_UNBANNED` / `ACCOUNT_UNMUTED`，摘要分组 `PUNISHMENT`
「处罚与解封」）。解封**额外**发一封账号安全邮件（`ACCOUNT_UNBANNED`，`transactional=1`）——
封禁期间用户无法登录看站内信，且普通通知邮件受 `t_email_preference.enabled` 总开关（默认关闭）与免打扰约束，
只有账号安全通道能保证触达。解禁不发邮件（用户本来就能登录）。两条通道不会双发：
`NotificationEmailMapper.categoryOf` 对这两个类型返回 `null`。

**清扫任务细节**：

- 游标推进 `id > lastId ORDER BY id LIMIT batchSize`，不是每轮从头 `LIMIT`：处理失败的坏行会一直留在结果集里，
  从头取会让它永久占住队首、后面的用户永远轮不到。单条异常按 `try/catch` 隔离并计入
  `stellar.punishment.expiry.errors{type}`，游标继续前进；下一轮仍会重试该行。
- 达 `maxBatches` 打 WARN，剩余留待下次调度（不丢数据）。
- 多实例用 `RedisLeaseLock`（`stellar:identity:punishment-expiry:lock`）互斥，批间 `renew()`。
  **与 `IdentityDataCleanupJob` 刻意不同**：没有 Redis（`stellar.redis.enabled=false`）或 `tryAcquire`
  抛异常时**降级为无锁执行**而不是跳过——清理可以等，解封不能停。无锁并发由第 1 条闸门保证不重复解除。
- 索引：`idx_user_status_banned_until`（V33）与 `idx_user_muted_until`（V41）。

| 环境变量 | 默认值 | 用途 |
|---|---|---|
| `STELLAR_PUNISHMENT_EXPIRY_ENABLED` | `true` | 清扫任务总闸（`false` 时只剩惰性解除） |
| `STELLAR_PUNISHMENT_EXPIRY_INTERVAL_MS` | `60000` | 扫描间隔（原为 5 分钟） |
| `STELLAR_PUNISHMENT_EXPIRY_BATCH_SIZE` | `500` | 单批行数 |
| `STELLAR_PUNISHMENT_EXPIRY_MAX_BATCHES` | `20` | 单次最多批数 |
| `STELLAR_PUNISHMENT_EXPIRY_LOCK_TTL` | `PT2M` | 多实例租约 TTL |
| `STELLAR_PUNISHMENT_EXPIRY_AUDIT_ENABLED` | `true` | 是否写治理审计 |
| `STELLAR_PUNISHMENT_EXPIRY_NOTIFY_ENABLED` | `true` | 是否发站内通知 |
| `STELLAR_PUNISHMENT_EXPIRY_UNBAN_EMAIL_ENABLED` | `true` | 解封是否发账号安全邮件 |
| `STELLAR_PUNISHMENT_EXPIRY_SYSTEM_OPERATOR_ID` | `0` | 系统操作人虚拟 ID |

**已知取舍**：清扫间隔 60 秒意味着到期后最多有 60 秒「数据库仍显示 BANNED」的窗口期，
这期间仍按 `status` 判断的读路径（内容可见性、后台列表、排行榜、`@提及`、找回密码等）会短暂把用户
当作封禁中。判定口径统一（把所有 `status='BANNED'` 换成「有效封禁」谓词）需要改动 10+ 处热路径 SQL，
尚未纳入本轮；惰性路径已覆盖登录、发内容与互动类校验，窗口只影响「不再发请求的用户」的可见性展示。

### 账号数据导出与注销（跨服务闭环）

导出与注销不再依赖本地 JVM 的 SPI Bean，而是由 `identity-service` 编排、数据所有者通过 `/internal/**` 执行：

| 能力 | 内部端点 | 数据所有者 |
|---|---|---|
| 导出分区 | `GET /internal/account-export/{userId}` | content（posts / questions / answers / comments / votes / engagement） |
| 导出分区 | `GET /internal/account-export/{userId}` | notification（messages / notifications） |
| 注销清理 | `DELETE /internal/users/{userId}/content-data` | content |
| 注销清理 | `DELETE /internal/users/{userId}/notification-data` | notification |
| 注销清理 | `DELETE /internal/users/{userId}/announcement-data` | governance（公告已读/确认记录） |
| 邮件清理 | `DELETE /internal/mails/users/{userId}` | mail（既有端点） |

- **导出**：identity 聚合本地 `profile/reputation` 与两个远端 bundle，共 10 个分区；ZIP 写入 `t_account_export_archive`（`LONGBLOB`），
  任意 identity 实例均可下载，不再依赖本地 `./data/exports`。单包上限 `stellar.account.max-bytes`（默认 32MB），
  超出即 `FAILED`；要求 MySQL `max_allowed_packet >= 64M`。过期归档由每日任务与发起导出时的惰性清理共同回收。
- **注销**：`confirm` 先做只读校验，再按 **mail → notification → governance → content** 调用远端清理，全部成功后才在本地事务中消费 token、
  应用 content 返回的计数/声望修正并执行 identity 本地参与者与匿名化。任一远端失败即报错且不消费 token；所有清理接口幂等，
  用户可用同一 token 重试。远端已提交的清理不会因本地失败而回滚，这是无 2PC 下的明确取舍。
- **content 清理范围**：本人帖子/问题/回答/三类评论逻辑删除（`deleted=1`），级联删除会变成孤儿的评论/回答；
  物理删除点赞/收藏/四类投票/标签关联/浏览去重；清理后按源表重算帖子、回答、问题、板块、标签计数与 `hot_score`，
  并清空指向已删回答的 `accepted_answer_id`。跨域修正（获赞数、回答数、声望）作为返回值交给 identity 回写。
- **notification 清理范围**：本人参与的私信会话与消息、通知（recipient 或 actor 命中）、通知偏好、摘要设置/摘要头；
  摘要明细按 `digest_id IN (...)` 删除，绝不再把摘要主表 ID 当明细主键。
- **governance 清理范围**：`t_announcement_read` 公告已读/确认记录，按用户全量删除（幂等）。
- **mail 清理范围**：邮件偏好、退订令牌、抑制记录与 `t_email_outbox` 全部状态行；`EmailDispatcher` 发信前经
  `GET /internal/users/{userId}/mail-profile` 复查用户仍存活（404 或 `deleted=true` 均视为已注销），
  注销后的残留 outbox 会标记 `USER_DELETED` 而不是继续投递。
- **附件**：`t_user_upload` 登记 identity 头像与 content 帖子配图；注销时删除登记文件，并 best-effort 扫描本人帖子
  `content_md` 中的 `/uploads/posts/...` 路径。未登记的历史头像、上传后从未被帖子引用的历史文件可能残留。
- **保留数据**：`t_report`、`t_moderation_log` 因治理审计保留；`t_login_audit` 按 30 天保留期清理，不随注销立即删除。
- **部署要求**：生产必须配置 `STELLAR_INTERNAL_TOKEN`，网关不得路由 `/internal/**`；Gateway/各服务端口不得直接暴露公网。

### 已知未做（需要产品或部署配合）

- 图形验证码、阶梯锁定（连续失败后临时锁定 N 分钟）、异地登录告警邮件。
- TLS / HSTS / 安全响应头（部署层，Nginx 或网关前置）。
- `notification-service` 的 `/internal/**`（`MESSAGE` 处置目标内部端点）已补齐 `InternalTokenFilter` 与非 `dev` 强校验；
  现在 5 个业务服务的 `/internal/**` 全部受 `X-Internal-Token` fail-closed 保护。
- 浏览日表（`t_post_view_daily` / `t_question_view_daily`）暂未做定期清理；缓冲修复上线前的历史缺失无法回补，
  `visitors` / `activeUsers` 从本版本上线后开始恢复。

## 中间件

默认 `dev` profile 指向本机中间件（MySQL `root/123456`、本地 Redis、本地 Nacos）；`application-cloud.yml` 不保留任何默认地址与默认账号（不含公网 IP / `root` / `useSSL=false`），连接信息必须由部署环境显式注入，缺失即启动失败。生产使用 `SPRING_PROFILES_ACTIVE=cloud` 并注入生产密钥；`dev,cloud` 仅用于本地联调，密钥守卫仍按生产口径校验。密码可统一注入 `MiddlewarePassword`，或用下表环境变量按中间件分别覆盖：

| 中间件 | 默认地址（`dev`） | 账号 | 密码配置项 | 覆盖用环境变量 |
|---|---|---|---|---|
| MySQL（5 库） | `127.0.0.1:3306/stellar_{identity,content,governance,notification,mail}` | `root` | `spring.datasource.password`（默认 `123456`） | `STELLAR_<DOMAIN>_DB_URL`（见下表）/ `STELLAR_DB_USERNAME` / `STELLAR_DB_PASSWORD` |
| Redis | `127.0.0.1:6379`（db 0） | 无 | `spring.data.redis.password`（默认空） | `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` / `REDIS_DATABASE` |
| Nacos | `127.0.0.1:8848` | `nacos` | `spring.cloud.nacos.*.password`（默认空） | `NACOS_ADDR` / `NACOS_USERNAME` / `NACOS_PASSWORD` / `NACOS_IP` |

`cloud` profile 启动前**必须**注入本服务自己的 `STELLAR_<DOMAIN>_DB_URL`、共用的 `STELLAR_DB_USERNAME`、
`REDIS_HOST`、`NACOS_ADDR`（content / identity 还可单独注入 `STELLAR_<DOMAIN>_DB_READ_URL` 指向只读从库，
不配则读写两池共用同一个库），以及网关与 5 个业务服务共用的 `STELLAR_CORS_ALLOWED_ORIGINS`。
该 profile 同时通过 `springdoc.api-docs.enabled=false` / `springdoc.swagger-ui.enabled=false` 关闭 OpenAPI，
安全链在开关关闭时也不再放行 `/v3/api-docs/**`、`/swagger-ui/**`，形成「配置 + 安全链」双保险。

### 独立 Schema（垂直拆分 Phase 5 之后）

每个服务独占一个库，库名与服务一一对应，**不再共享 `stellarloft`**：跨域数据只能走内部 RPC 或本域投影表
（见「跨域访问：零跨域直查」一节），因此任何一张表如果出现在两个库里，都说明又退回了共库时代。

| 服务 | 库 | 基线脚本 | 表数 | 连接串变量 |
|---|---|---|---|---|
| `identity-service` | `stellar_identity` | `db/migration/V1__init_identity.sql` | 17 | `STELLAR_IDENTITY_DB_URL` |
| `content-service` | `stellar_content` | `db/migration/V1__init_content.sql` + `db/migration-mysql/V2__search_fulltext.sql` | 26 | `STELLAR_CONTENT_DB_URL` |
| `governance-service` | `stellar_governance` | `db/migration/V1__init_governance.sql` | 9 | `STELLAR_GOVERNANCE_DB_URL` |
| `notification-service` | `stellar_notification` | `db/migration/V1__init_notification.sql` | 9 | `STELLAR_NOTIFICATION_DB_URL` |
| `mail-service` | `stellar_mail` | `db/migration/V1__init_mail.sql` | 4 | `STELLAR_MAIL_DB_URL` |

- **各自迁移**：5 个服务全部开启 `spring.flyway.enabled=true`，各自跑自己那份 `V1__init_<domain>.sql`，
  写自己的 `flyway_schema_history`。共库时代「只有 content-service 开 Flyway」的约定已作废。
- **不接受既有库**：`baseline-on-migrate` 保持 `false`。存量单库切换必须先按
  `docs/migration/vertical_split_data_migration.sql` 的步骤建空库 → 跑基线 → 搬数 → 对账，
  否则整库会被标记为基线，`V1` 的建表语句被静默跳过。
- **方言分家**：`FULLTEXT ... WITH PARSER ngram` 是 MySQL 专有语法，单独放在 `db/migration-mysql`，
  只有 `dev` / `cloud` 两条真 MySQL 的 profile 会追加这个 location；H2 测试永远只加载可移植基线。
- **三张「多副本」表**：`t_user_upload`（`service` 列区分 identity / content）、`t_event_outbox`
  （`producer` 列）、`t_event_inbox`（`consumer` 列）拆库后每个服务各持一份，靠判别列分流而非共享物理表。
- **原 V1–V57 迁移链**已从运行期 classpath 移出，作为测试夹具归档在
  `services/content-service/src/test/resources/db/migration-legacy/`：Flyway 不会扫描该路径，
  但标签治理 / 敏感词 / 申诉 / 冻结 / 采纳计数等 6 个「增量 DDL 语义」回归测试仍逐字执行它们。
- **门禁测试**：每个服务都有 `SchemaBaselineMigrationTest`（在空 H2 里跑本域基线，断言表集合与白名单
  **完全相等**）与 `SchemaIsolationBoundaryTest`（扫描全部 SQL 注解与 `QueryWrapper`，只允许本域表名）。


各服务的基线脚本由原 `content-service` 集中管理的 V1–V57 折叠而来（`ALTER` 全部合并进 `CREATE TABLE`，
存量回填语句移到 `docs/migration/vertical_split_data_migration.sql`），`dev` 的 JDBC URL 都带
`createDatabaseIfNotExist=true`，本机首次启动会自动建库建表。各服务已排除 `UserDetailsServiceAutoConfiguration` 避免生成临时密码警告，并屏蔽常见 TUN 虚拟网卡（`Mihomo` / `utun.*` / `tun.*`）干扰 Nacos 选址。以下为基线里对应的历史迁移要点（编号指原共库脚本，仅作溯源）：V34 新增 `t_event_outbox` / `t_event_inbox`，并给 `t_moderation_log` 增加 `status` / `error` 与状态索引。V40 把 `t_email_outbox.user_id` 放宽为可空：注册验证码在账号创建前发出，没有用户行。V41 给 `t_user.muted_until` 加索引（`idx_user_muted_until`），支撑每分钟的到期禁言扫描。V42 给 `t_user_block` 增加 `(blocked_id, blocker_id)` 覆盖索引与 `(blocker_id, created_at, id)` 分页索引（替换旧 `idx_blocked`）。V43 更新 `t_user_block` 表注释，明确单向记录、双向全局阻断社交写互动与登录态读隔离。V51 引入标签治理：`t_tag` 增 `is_active` / `description` / `updated_at` 与 `idx_tag_active_hot`，并新建别名表 `t_tag_alias`（见下节）。V52 引入标签关注：`t_tag` 增 `follower_count`，并新建关注关系表 `t_tag_follow`（见「标签关注（V52）」）。V53 引入动态敏感词词库：新建 `t_sensitive_word`（归一化列唯一键）与单行版本表 `t_sensitive_word_meta`（见「动态敏感词词库（V53）」）。

### 跨域访问：零跨域直查（垂直拆分 Phase 1–4 之后）

同库共连时代的「只读跨域 Mapper 白名单」已经清空：跨域数据不再靠「只读 SELECT」自我约束，
而是只能通过**内部 RPC** 或**本域投影表**获得。四类替代通道与对应的门禁：

| 原跨域读 | 现状 | 替代机制 | 门禁测试 |
|---|---|---|---|
| `StatisticsMapper`（governance 直查 identity / content / mail 共 19 张表） | 已清零 | `GET /internal/statistics/{identity,content,mail}` 三个数据所有者端点；governance 侧只留本域 7 张表 | `StatisticsMapperBoundaryTest` |
| `SearchMapper` / `RecommendationMapper` / 可见性子句（content 直查 `t_user`） | 已清零 | 本域投影表 `t_content_user_projection`（建表在 content 基线 `V1__init_content.sql`）+ `UserProfileSyncedEvent` Outbox 同步 + `POST /internal/user-projections/sync`（`version` 单调防乱序） | `CrossDomainReadOnlyMapperTest` |
| 用户搜索本体（content `SearchMapper` 直查 `t_user`） | 已迁出 | `GET /internal/users/search` / `/suggest`（identity 侧执行；content 侧 fail-closed 上抛） | `SearchServiceImplTest` |
| `MailUserDirectoryMapper`（mail 直查 `t_user`） | 已删除 | `GET /internal/users/{userId}/mail-profile`；404 → `Optional.empty()`（业务上不存在），5xx / 超时 → 可重试异常，绝不静默丢信 | `MailUserDirectoryMapperBoundaryTest` |
| 采纳榜（identity 直查 content `t_answer`） | 已清零 | `t_user.accepted_answer_count`（建列在 identity 基线 `V1__init_identity.sql`）+ content 采纳链路 `AdjustAcceptedAnswerCount` Outbox 异步增减 | `LeaderboardMapperSqlTest` |

- 统计口径不变：评论总量与趋势合并 `t_comment` / `t_answer_comment` / `t_question_comment`，
  并排除父内容已删除或未发布的孤儿评论与互动；`bannedUsers` 只统计永久封禁或未到期封禁。
- 治理域统计的失败策略是 **fail-closed**：数据所有者不可用时看板报错，绝不下发「全 0 的假看板」。
- 新增任何跨域数据需求，只允许新增「内部端点 + 契约 Record」，不允许再引入跨域 Mapper。

### 标签治理：停用与别名（V51）

标签（`t_tag`）在 V51 之后有「启用 / 停用」两种状态，并可以有别名（`t_tag_alias`）。五条不变量写在
`TagServiceImpl` 的类注释里，这里只列对外可见的口径：

| 位置 | 停用标签 | 别名 |
|---|---|---|
| `GET /api/tags`（热门 / 发帖联想） | **排除**（SQL 层 `is_active = 1`） | — |
| `GET /api/tags/{id}` | **正常返回**，`active=false`（旧链接可用） | — |
| `GET /api/posts?tagId=` / `GET /api/questions?tagId=` | **正常返回**（既有内容可访问） | — |
| 搜索联想 `suggestTags`、标签页签 `countTags` / `searchTags` | **排除** | 命中别名时返回规范标签，`snippet` / 副标题写「别名：xxx」；页签**逐词 AND**（词内 `name` / 别名取或），联想按**整串短语** |
| `GET /api/search/{post,question}?q=`（按标签匹配内容） | **不参与匹配**（`is_active = 1`） | 命中别名时按**规范标签**匹配它名下的内容 |
| `PUT /api/tags/{id}/follow`（V52） | **拒绝关注**（`409/20005`），但**允许取关**（否则用户清不掉） | 关注只接受规范标签 ID；别名不是实体，没有自己的关注关系 |
| `GET /api/tags/following`（V52） | **包含**已停用标签（带 `active=false`），方便用户取关 | — |
| `GET /api/posts` / `GET /api/questions?followingTags=true`（V52） | 只按**启用**标签匹配内容 | — |
| 发帖 / 提问选标签 | 新增时拒绝（`409/20005`）；编辑时允许保留原有关联（**仅**已发布编辑 / 草稿保存 / 隐藏内容编辑） | 自动归一到规范标签，不新建 `t_tag` 行 |
| 帖子 / 问题详情里展示的标签 | 照常展示（数据真实） | — |

- **页签与联想的两种匹配口径**（刻意不同，不要「统一」掉）：搜索**页签**（`countTags` / `searchTags`）按词拆开，
  **每个词都要命中名称或某个别名**（逐词 `AND`、词内 `name OR 别名`）；**联想**（`suggestTags`）只接收一个
  「整串短语」模式，多词输入要求名称或别名连续包含该短语——补全场景下整串匹配更贴近意图，拆词会把不相关标签
  塞进下拉框。别名一律用 `EXISTS` 而不是 `JOIN`，名称与别名同时命中时仍只算 1 行。
  实现上 `OR EXISTS` **必须写在 `<foreach>` 内部**：`<foreach>` 只把 item 绑定成 `__frch_pattern_N`，
  循环外的 `#{pattern}` 没有对应参数，MyBatis 直接抛 `BindingException: Parameter 'pattern' not found`
  （整个页签 500，不是「结果不准」）。`SearchMapperFilterSqlTest` 用 H2 实测守这条，
  `SearchServiceImplTest` 另有 SQL 文本断言守写法。
- **命名空间互斥**：同一个字符串要么是某个标签的名字、要么是某个标签的别名。应用层在同一事务里先锁标签行
  （`SELECT ... FOR UPDATE`）再同时查两张表，冲突返回 `409/20007`「标签名或别名已存在」；库侧只有 `uk_name` /
  `uk_tag_alias` 两道唯一键兜底。
- **合并**：源标签的全部别名改指向目标标签，源标签名自动成为目标标签的别名（`source=MERGE`，
  `merged_from_tag_id` 记录被合并掉的源 ID，便于旧链接溯源）；目标标签必须启用，否则 `409/20005`。
- **改名与别名**：`keepOldNameAsAlias=true` 时把旧名加成别名；**只改大小写不算改名**（`java` → `Java`
  在 `utf8mb4_0900_ai_ci` 下是同一个词），此时忽略该开关，否则会造出「名称 == 别名」的行破坏 I1。
- **删除空标签**：别名一并删除，避免别名指向不存在的标签。
- **审计**：`TAG_CREATE` / `TAG_ACTIVATE` / `TAG_DEACTIVATE` / `TAG_ALIAS_ADD` / `TAG_ALIAS_REMOVE` 与既有
  `TAG_RENAME` / `TAG_MERGE` / `TAG_DELETE` 同属 `TAXONOMY` 类别，后台按「分类学」或精确动作名都能筛到。
- **自动建标签开关**：`stellar.content.tag.auto-create`（`STELLAR_TAG_AUTO_CREATE`，默认 `true`）。设为 `false`
  后发帖 / 提问只能选已有且启用的标签（别名仍自动归一），适合标签库完全由管理员维护的站点。

> [!IMPORTANT]
> 别名与标签名分属两张表，数据库无法原子保证互斥，仍存在极小竞态窗口（管理员给 A 加别名 `js` 的同时，
> 有用户发帖自动创建了名为 `js` 的标签）。**不要**为此引入 `GET_LOCK`（H2 不支持，测试会失效）。
> 上线后按需执行巡检 SQL，发现冲突由管理员合并：
>
> ```sql
> SELECT a.id AS alias_id, a.alias, a.tag_id AS alias_tag_id, t.id AS tag_id, t.name
> FROM t_tag_alias a
> JOIN t_tag t ON t.name = a.alias;
> ```

### 搜索按标签匹配内容（Phase 3）

把**整个规范化查询词**当作候选标签名做精确匹配（大小写不敏感由库排序规则保证），命中启用标签的名称或
任一别名后，该标签名下的帖子 / 问题一并纳入搜索结果。回答不参与（它没有自己的标签）。

- **刻意保守的匹配语义**：搜 `Spring Boot` 命中标签「Spring Boot」；搜 `C++` / `C#` 命中同名标签
  （正好补上 ngram 全文检索对纯符号无能为力的短板）；但搜 `Java 并发` **不会**因为存在标签「Java」
  就把所有 Java 帖子拉进来——这类需求用 `tagId` 过滤。停用标签不参与匹配。
- **红线：外层括号**。文本条件与标签 `OR EXISTS` 必须被同一对括号包住：
  `AND ( <MATCH / LIKE 条件> OR EXISTS(标签关联) )`。少了这对括号，`OR` 会越过
  `deleted = 0` / `status = 'PUBLISHED'` / 封禁作者 / 拉黑作者四道门，草稿、隐藏内容与被拉黑作者的内容
  就会泄漏。`SearchServiceImplTest#tagOrExistsIsWrappedInTheSameParenthesesAsTheTextCondition`
  用 SQL 文本断言守着这条（反射读 `@Select`，从 `OR EXISTS` 往前找配对的左括号，再断言四道门都在它之前）。
- **回退判定只用纯文本计数**。「全文为 0 才回退 `LIKE`」的判定必须用 `matchedTagId = null` 的纯文本计数，
  否则搜 `C++` 时标签命中让总数大于 0，系统不再回退，正文里写了 `C++` 却没打标签的帖子会被漏掉。
  实现是两段式：先用 `null` 判 `fulltext` 标志，再（仅当命中标签时）用最终标志算一次「文本 OR 标签」。
  纯文本已大于 0 时也要算这一次，否则 `counts` 与列表口径不一致。
- **结果字段**：`tags` 只对 post / question 有值（`[{id, name}]`，其它类型空数组），每页用一次批量查询
  `selectTagsByPostIds` / `selectTagsByQuestionIds` 加载，禁止 N+1；`matchedByTag` 按条目真实关联判定
  （同一页里文本命中与标签命中可以共存，前端只对后者显示徽标、不强求文本高亮）。
- **排序**：`relevance` 下标签命中优先（`tag_hit DESC` 在最前），`hot / latest / likes` 完全不受影响。
  这是产品决策，调整只改 `SearchMapper` 里对应的那一个 `<choose>` 分支。
- **上线前真库冒烟（必做）**：执行 `V51` 迁移后，对 `OR EXISTS` 分支做 `EXPLAIN` 确认走
  `t_post_tag` / `t_question_tag` 索引；用真实「C++」标签验证标签命中与 `matchedByTag`。
  标签页签另需验证多词查询（`Kotlin 协程` 这类「一个词命中名称、另一个词命中别名」的输入）在真实
  `_ai_ci` 排序规则下命中且不重复。注意 `EXPLAIN` 里别名的 `LIKE '%词%'` 必然是
  `type=ALL`（前导通配符用不上 `uk_tag_alias`），标签量上到万级后需要改为 ngram 全文或前缀匹配。

### 标签关注（V52）

`t_tag_follow(user_id, tag_id)` 记录「谁关注了哪个标签」，`t_tag.follower_count` 是它的冗余计数。
关注是**读扩散**：只写关系表，绝不向关注者写 `t_notification`——写扩散会让一次发帖的写入量随关注人数
线性放大，与公告模块采用读扩散的理由一致。

| 接口 | 鉴权 | 行为 |
|---|---|---|
| `PUT /api/tags/{id}/follow` | 登录 | 幂等关注，返回 `{tagId, following:true, followerCount}`；停用标签 `409/20005`；第 101 个 `409/20005` |
| `DELETE /api/tags/{id}/follow` | 登录 | 幂等取关，返回 `{tagId, following:false, followerCount}`；标签不存在也返回成功（`followerCount=0`） |
| `GET /api/tags/following?page&pageSize` | 登录 | 我关注的标签，按关注时间倒序，`pageSize ≤ 50`，**含已停用标签** |
| `GET /api/tags/{id}` | 公开 | 增 `followerCount`；登录时再加 `following`（游客 `null`） |
| `GET /api/posts?followingTags=true` / `GET /api/questions?followingTags=true` | 登录 | 带有任一我关注的**启用**标签的内容；与 `following=true` 互斥（`400/10001`） |

- **上限与 TOCTOU**：`TagFollow.MAX_FOLLOWING = 100`。先 `SELECT tag_id FROM t_tag_follow WHERE user_id = ?
  FOR UPDATE` 拿到行锁（InnoDB RR 下对该索引区间加 next-key 锁，同一用户的并发关注被串行化），再判上限。
  锁的是本域表，不是 `t_user`，因此不会与 identity 的关注 / 拉黑写路径交叉死锁。判定顺序是
  **先「是否已关注」再「是否满额」**：否则满 100 时重复关注同一个标签会误报超限。
- **计数不漂移**：只有 `INSERT` 真的成功才 `follower_count + 1`（撞 `uk_tag_follow` 视为已关注），
  只有 `DELETE` 影响行数为 1 才 `GREATEST(follower_count - 1, 0)`；合并与账号清理一律用 `COUNT` 重算兜底。
- **关注流 SQL**：先取我关注的启用标签 ID（≤100 个），再用参数绑定的
  `EXISTS (SELECT 1 FROM t_post_tag ft WHERE ft.post_id = t_post.id AND ft.tag_id IN ({0},{1},...))`；
  占位符由程序按数量生成，**标签 ID 一个都不拼进 SQL**（`FollowingTagFilter` 的注释里写了这条边界）。
  关注了 0 个可用标签时直接空页，连身份服务的拉黑查询都不发；`applyPublicAuthorVisibility` 与
  `blockedIds` 排除照旧叠加。
- **合并 / 删除联动**：合并时把源标签的关注者去重后补插到目标（撞 `uk_tag_follow` 会回滚整笔合并），
  删除源标签的关注行，再 `COUNT` 重算目标的三个计数；删除空标签时一并删除它的关注行。
- **账号注销**：`ContentAccountPurgeService` 按「先采集受影响的标签 ID → 删除关注行 → 重算 `follower_count`」
  的顺序处理。**漏掉重算会让关注数永久虚高**，`ContentAccountPurgeServiceTest` 用 `InOrder` 守着这个顺序。
- **限流**：`/api/tags/*/follow` 已加入网关的 `stellar_write_engagement_api` 组（写互动 400 QPS / burst 100），
  否则刷关注只能被公共读限流约束。`GatewaySentinelRuleTest` 直接读规则 JSON 断言这条。
- **上线前真库冒烟（必做）**：执行 `V52` 迁移后验证并发关注上限（两个请求同时关注第 100 / 101 个标签）、
  `SELECT ... FOR UPDATE` 的执行计划命中 `idx_tag_follow_user_created`，以及合并后 `follower_count`
  与 `SELECT COUNT(*) FROM t_tag_follow WHERE tag_id = ?` 一致。

### 动态敏感词词库（V53，阶段一）

`V53` 建两张表：`t_sensitive_word`（词条）与 `t_sensitive_word_meta`（单行版本号 + 写锁）。
本阶段只落「数据库 + 匹配内核 + 跨服务契约」——后台 CRUD、Redis Pub/Sub 热更新、各服务接入与
身份域防线属后续阶段。装配与调用方**零改动**：词表仍来自 `stellar.moderation.sensitive-words`，
拦截入口仍是 content 的 7 处与私信 1 处。变的只有匹配算法本身，方向是**收紧**——全角与零宽拆字绕过
从此被拦住；静态配置一律按 `CONTAINS` 解析，因此不存在「模式放宽」的可能。

| 表 | 关键点 |
|---|---|
| `t_sensitive_word` | `word`（展示原文）+ `normalized_word`（NFKC + 去零宽 + 小写）；唯一键 `uk_sensitive_word_norm` 建在归一化列上，只改大小写 / 全半角 / 插零宽的变体在入库时就被挡住 |
| `t_sensitive_word_meta` | 固定 `id = 1`，`version` 单调递增。写事务先 `SELECT ... FOR UPDATE` 拿这一行，把「词表变更的提交顺序」与「版本号递增顺序」绑死 |

- **为什么版本号不用 `MAX(updated_at)` 或 `COUNT(*)`**：`DATETIME` 只精确到秒，且存在「先生成时间戳、
  后提交」的倒挂；`COUNT(*)` 对「改词」和「一启一停」完全失真。单行行锁把并发写串行化，消费端对账
  只读这一行主键（`< 1ms`），版本未变就直接返回空列表，不扫词条表。
- **生命周期**：临时下线用 `is_active = 0`（保留记录，仍占唯一键）；删除是**物理删除**（释放唯一键，
  同名词之后可重新录入）。两种操作的历史都留在不可篡改的 `t_moderation_log`。
- **匹配内核升级**（`common-core`，零框架依赖）：`String#contains` 的双层暴力扫描换成 Aho-Corasick
  单遍扫描——单次校验 `O(|文本|)`，与词表规模无关（10 万字正文 × 5000 词仍在毫秒级，用例里有对比断言）；
  匹配前统一走 `SensitiveWordNormalizer`（NFKC + 剥离 `\u200B` 等六类隐形符 + `Locale.ROOT` 小写），
  堵掉全角 `Ｓｐａｍ` 与零宽拆字 `赌\u200B博` 两类绕过；新增 `WHOLE_WORD` 模式，短英文违禁词 `av`
  不再误杀 `Java` / `Maven` / `Class`（汉字与标点算边界，因此 `免费av视频` 仍被拦）。
- **读路径无锁**：`SensitiveWordMatcher` 用 `AtomicReference<WordSnapshot>` 持有「已编译好的自动机」，
  `contains` 只在入口取一次快照；动态规则热替换在私有监视器内完成「归一化 → 合并 → 编译 → 原子换指针」，
  读者永远看不到半截词表。版本号只增不减，迟到的旧版本（乱序广播、慢节点回放）被静默丢弃。
- **审计**：`ModerationTargetType.SENSITIVE_WORD`（14 字符 ≤ `VARCHAR(16)`）与 7 个 `SENSITIVE_WORD_*`
  动作（最长 27 ≤ `VARCHAR(32)`）已就位，后台日志按 `targetType=SENSITIVE_WORD` 或类别
  `action=SENSITIVE_WORD` 筛选可用。`ModerationAction#targetTypeOf` 对它做了**前缀特判**——
  按「首个下划线」切会得到 `SENSITIVE`，它恰好也塞得进 `VARCHAR(16)`，落库不报错但筛选会直接 400。
- **YAML 键纪律**：`stellar.moderation.sensitive-words` 已作为标量字符串绑定，动态词库的同步参数
  必须用独立前缀 `stellar.moderation.sensitive-lexicon.*`（`enabled` / `sync-interval-ms` 等），
  否则 Spring 会报绑定冲突。
- **H2 口径**：`SensitiveWordMigrationTest` 直接执行迁移脚本原文，只有一处替换——`normalized_word`
  在 H2 用 `VARCHAR_IGNORECASE(64)` 模拟 MySQL 的 `utf8mb4_0900_ai_ci`，否则「大小写变体撞唯一键」
  在 H2 上永远为绿。`ON UPDATE CURRENT_TIMESTAMP` 属 MySQL 侧行为，H2 只验证建表可执行。
- **上线前真库冒烟（必做）**：MySQL 8.0 执行 `V53` 后验证 ① `uk_sensitive_word_norm` 对 `"Ｆｒｅｅ"`
  与 `"free"` 互斥；② `t_sensitive_word_meta` 只有一行且 `version` 单调递增；③ `updated_at` 的
  `ON UPDATE CURRENT_TIMESTAMP` 生效（`UPDATE t_sensitive_word SET remark = 'x' WHERE id = 1` 后时间前进）。

### 动态敏感词词库（阶段二：热更新同步引擎）

阶段一把内核做成「能热替换」，阶段二解决「谁来喂词」。`common-web` 新增 `com.stellarloft.common.lexicon`
包，把「拉取 → 合并 → 编译 → 原子换指针」串成一条自动流水线；**`common-core` / `common-api` 与 5 个业务服务的
Java 代码一行未改**，也没有新增任何 POM 依赖。

| 组件 | 职责 |
|---|---|
| `SensitiveWordSnapshotSupplier` | 纯 Java SPI：`fetchIfUpdated(currentVersion)`。由各业务服务用**已有的** OpenFeign 实现（阶段四已在 `content` / `notification` / `identity` 接线），`common-web` 仍不引入 Spring Cloud |
| `SensitiveWordSyncCoordinator` | 同步中枢：启动首拉、广播抖动、周期对账、Single-Flight 合并、失败降级、指标 |
| `SensitiveWordSyncPublisher` | `RedisSensitiveWordSyncPublisher`（只发版本号信号）/ `NoopSensitiveWordSyncPublisher`（Redis 关闭时） |
| `ResilientSensitiveWordSyncManager` | 弹性托管订阅容器：启动失联后台重试、5 分钟巡检、恢复即补拉 |
| `SensitiveLexiconProperties` | `stellar.moderation.sensitive-lexicon.*` 参数（默认值即生产值） |

- **四个触发源**：`startup`（`ApplicationReadyEvent` 后的异步首拉，失败按 2s / 5s / 10s 退避）、
  `pubsub`（收到广播，带 `[0, max-jitter-ms]` 抖动）、`poll`（`@Scheduled` 周期对账，Redis 停服时的
  最终一致兜底）、`local` / `manual`（治理侧本机重载与管理员手动重载）。
- **Single-Flight 合并**：同一实例同一时刻最多 1 个在飞 RPC；在飞期间到达的信号不排队、不重复拉，
  只让排队标志再置一次。于是 **20 条并发广播最多产生 2 次 RPC**（1 次立即 + 1 次追平），不是 20 次。
  第二个 RPC 是必需的——信号 v12 可能在服务端提交 v12 之前就到了，第一次只拿得到 v11。
  用例 `concurrentSignalsAreCoalesced` 盯着这条；去掉合并闸门后实测变成 6 次（用例红）。
- **同版本强制重编译**：`changed=true` 且版本号与本地相同时按 `force` 重建。这条不是优化而是**必需**：
  `t_sensitive_word_meta` 缺行时治理侧版本恒为 0，消费端也是 0，若按「同版本跳过」处理，
  引导期的第一份全量词表永远装不进内核。
- **无 Supplier 时全程惰性**：`hasSupplier()` 用 `ObjectProvider` 运行时解析，为空时首拉 / 对账 / 信号 /
  订阅全部直接返回，连 `RedisMessageListenerContainer.afterPropertiesSet()` 都不调——**mail 这类不参与词库的
  服务不会多出一条 Redis 订阅连接**。这也是「阶段二结束时线上行为零变化」的技术保证。
- **为什么不用 `@ConditionalOnBean(SensitiveWordSnapshotSupplier.class)`**：`common-web` 是组件扫描类库
  （启动类 `scanBasePackages` 里服务包在前、`com.stellarloft.common` 在后），`@ConditionalOnBean` 只在
  自动配置里可靠。今天恰好能命中，但只要有人把 `com.stellarloft.common` 排到前面，全站同步就会被静默关掉。
  改用 `ObjectProvider` 换零顺序依赖。
- **发布器为什么是两个互斥的 `@ConditionalOnProperty`**：在组件扫描的 `@Configuration` 里
  `@ConditionalOnMissingBean` 依赖 `@Bean` 方法注册顺序（Spring 只在自动配置里保证），
  改用「Redis 开 → Redis 实现；Redis 关/缺省 → Noop」的属性互斥，结果与顺序无关。
- **失败降级**：Supplier 抛异常（治理服务宕机 / 表未建 / 超时）只限频 WARN + 记 `failed` 指标，
  内存里的旧词库继续拦截；Redis 广播失败**吞掉不抛**（数据库已提交，广播失败不能让管理员看到 500）。
  坏 JSON 只记 debug，绝不打断订阅线程。
- **保密**：Redis 载荷只有 `{version, publishedAt, reason}`；日志只有 `version` / `count` / `trigger`；
  指标标签只有有限枚举（`trigger` 5 个值、`result` 3 个值），不含版本号或词条。
- **Jackson 陷阱**：`JacksonConfig` 把 `long` 全局序列化成字符串，所以 Redis 里的载荷实际是
  `{"version":"42",...}`。反序列化回 `long` 依赖 Jackson 默认的 String→number 强转，
  `RedisSensitiveWordSyncPublisherTest` 有一条专门的往返用例守着——某天有人收紧 `CoercionConfig`
  就会在这里先红，而不是线上静默丢帧。

参数（`stellar.moderation.sensitive-lexicon.*`，全部有生产默认值，服务不配也能跑）：

| 键 | 默认 | 说明 |
|---|---|---|
| `enabled` | `true` | 总开关；关掉后协调器 / 发布器 / 订阅管理器全部不注册，退回纯静态词表 |
| `sync-enabled` | `true` | 周期对账开关；关掉只留「启动首拉 + 广播」，Redis 丢包会长期陈旧，生产不建议关 |
| `sync-interval-ms` | `30000` | 对账间隔，也是 Redis 不可用时的收敛上限 |
| `sync-initial-delay-ms` | `15000` | 首次对账延迟，给治理服务留启动时间 |
| `max-jitter-ms` | `300` | 广播后的随机抖动上限，防 10+ 实例同时回源；设 0 表示不抖动 |
| `startup-retries` | `true` | 启动首拉失败是否按 2s / 5s / 10s 有界重试 |

> 阶段二**不接业务服务**：当时没有服务注册 `SensitiveWordSnapshotSupplier`，所以引擎全程惰性——
> 匹配结果、线程数、Redis 连接数与阶段一完全一致。三个消费端的 Feign Supplier 与 identity 防线由阶段四补上。

### 动态敏感词词库（阶段三：治理端词库管理）

阶段二解决了「谁来喂词」，阶段三解决「词从哪来、谁能改」。`governance-service` 成为词库的
**唯一真相源**：后台 CRUD / 批量 / 试测 / 巡检 / 手动重载，外加 `/internal/sensitive-words/snapshot`
只读快照；`gateway` 放行 `/api/admin/sensitive-words/**`。**`common-core` / `common-api` / `common-web`
一行未改，也没有新增任何 POM 依赖。**

| 层 | 新增 |
|---|---|
| `entity` | `SensitiveWord`（无 `@TableLogic`——表里没有 `deleted` 列，删除是物理删除） |
| `map` | `SensitiveWordMapper`（快照读取 / 归一化冲突预检 / 批量存在性预检 / 条件启停 / 显式列更新）、`SensitiveWordMetaMapper`（单行版本表的标量 SQL，不建 entity） |
| `service` | `SensitiveWordService` + `impl/SensitiveWordServiceImpl` |
| `controller` | `AdminSensitiveWordController`（`/api/admin/sensitive-words`）、`InternalSensitiveWordController`（`/internal/sensitive-words/snapshot`） |
| `dto` / `vo` | 7 个请求对象 + 5 个响应对象 + `SensitiveWordQuery` |

端点（全部 ADMIN；`/api/admin/**` 的 MODERATOR 放行之外再收紧一层）：

| 方法与路径 | 要点 |
|---|---|
| `GET /api/admin/sensitive-words` | `keyword`（≤64，同时匹配原文与归一化词，`% _ \` 已剥离）、`category` / `matchMode`（支持 `ALL`）、`active`、`page` / `pageSize`（≤50）；按 `updated_at DESC, id DESC` |
| `GET /{id}` · `POST ""` · `PUT /{id}` · `DELETE /{id}` | 创建返回 **201**；不存在 `404/20004`；归一化撞唯一键 `409/20007`；删除是**物理删除**并释放唯一键 |
| `POST /{id}/activate` · `POST /{id}/deactivate` | **幂等**：状态未翻转就不递增版本、不写审计、不广播 |
| `POST /batch-import` | 单事务：整批最多递增**一次**版本、写**一条**审计、广播**一次**；`skipDuplicates=false` 时有重复即整批 409 |
| `POST /batch-status` | 仅真正翻转的行计入 `updated`；`updated=0` 时什么都不做 |
| `POST /test` | 只读试词：`hit` / `matcherWordCount` / `dynamicVersion` / `matchedCategories`；**不落库、不写日志、不回显命中词** |
| `GET /status` | `dbVersion` 与 `localMatcherVersion` **并排**——两者不等就是「本机还没追平」 |
| `POST /reload` | 本机 `forceSync()` → 广播当前 DB 版本 → 写 `SENSITIVE_WORD_RELOAD`（`targetId=0`） |
| `GET /internal/sensitive-words/snapshot?afterVersion=` | 供各服务回源；版本未前进时只读单行版本表返回 `changed=false`，不扫词条表 |

- **写事务的锁序是这套设计的地基**：进事务后第一条 SQL 恒为
  `SELECT version FROM t_sensitive_word_meta WHERE id = 1 FOR UPDATE`。它拿 InnoDB 排他行锁并持有到提交，
  于是「词表变更的提交顺序」与「版本号递增顺序」被数据库绑死——同时解决三件事：版本号倒挂、
  并发导入同一归一化词的校验竞态、以及快照读到的版本与词条不同源。用例
  `concurrentWritesSerializeOnTheMetaRowLock` 用双线程真库验证：版本 `+2`、两条审计都落库。
- **快照必须在事务内构造**。`incrementVersion()` 之后、提交之前读启用词条，读到的正是「本版本号对应的词表」；
  若改成提交后再读，另一个管理员的下一次写入可能已经插进来，快照就会带着 v10 的版本号装 v11 的词。
  `/snapshot` 的版本号与词条同理由同一个 `@Transactional(readOnly = true)` 事务保证
  （InnoDB `REPEATABLE READ` 共享一个 ReadView）。
- **治理服务自己就是本机 Supplier**：`SensitiveWordService extends SensitiveWordSnapshotSupplier`。
  它既是写入方也要喂本机内核（管理员改完词要立刻能在 `/test` 里看到），两者读的是同一份数据，
  拆成两个 Bean 只会多一处可能漂移的实现。于是治理端自动获得「启动首拉 + 30s 对账 + 广播触发」。
- **幂等靠条件更新的影响行数，不靠先查后写**：`WHERE is_active <> #{active}` 影响 0 行即「无需变更」。
  先查后写在并发下会漏判——两次点击都读到旧状态，审计里就会出现两条。
- **`updateById` 有个坑**：它按 `NOT_NULL` 策略生成 SET，传 `null` 的字段被整列跳过，
  于是「清空备注」永远清不掉。编辑走 `updateWordById`（显式列 + `remark` 标 `jdbcType=VARCHAR`），
  用例 `updateRecomputesNormalizedWordAndKeepsUnsetFields` 盯着这条。
- **审计 detail 绝不出现词条**：只写 `wordLen=6, category=ABUSE, matchMode=CONTAINS, active=1, source=MANUAL`
  （`remark` / `reason` 是管理员自撰且本就存在于词表，同可见级别）。`t_moderation_log` 能通过
  `/api/admin/logs/export` 导出 CSV/JSONL，一旦把词拼进去，整张词表就顺着日志导出流到了运维笔记本上。
  `wordLen` 是刻意保留的——排查「为什么拦不住」时长度往往是关键线索，而长度不足以还原词条。
  反证实测：把 `word` 拼进 detail 后，单元 / SQL / HTTP 三层用例同时变红。
- **审计 `target_type` 是 `SENSITIVE_WORD`**：`ModerationAction#targetTypeOf` 对它做了前缀特判。
  按「首个下划线」切会得到 `SENSITIVE`——它恰好也塞得进 `VARCHAR(16)`，落库不报错但后台按词库筛选永远查不到。
- **试词按「配置真值」作答，不用本机内核**：`/test` 现编一台探针内核（静态基线 ∪ 数据库当前启用词条），
  版本号取数据库版本。理由：本机内核可能落后于库（刚改完词还没对账、实例刚重启、Redis 丢包），
  用它回答「这段文本会不会被拦」会给出「刚加的违规词显示放行」这种致命误判——而那正是管理员要验证的事。
  代价是探针要现编译一次自动机（管理员低频调用，可接受）；本机是否已追平看 `/status` 的两个版本号。
  用例 `dryRunAnswersFromTheDatabaseEvenWhenTheLocalMatcherLags` 把这条钉死，并顺带断言诊断
  **不改动**生产匹配路径（探针是独立实例）。
- **试词的分类归因是重新编译**：探针只回答「命中/未命中」，不保留命中的是哪条规则、更不保留分类
  （分类只存在于库里，不下发）。所以按分类各编译一台临时自动机分别试（最多 6 次）。
  静态基线的命中不参与归因——静态词条没有分类，不臆造一个 `STATIC` 伪分类，因此
  `hit=true` 且 `matchedCategories=[]` 是合法组合（命中来自环境变量基线）。
- **批量导入的三档计数**：`submitted = imported + skipped + 批内重复`。批内重复（同一批里的大小写 / 全半角变体）
  被归一化去重吃掉，既不计入 `imported` 也不计入 `skipped`——它不是「库里已有」，而是「这一批自己重复了」。
- **`meta` 缺行时自愈**：非迁移路径部署时版本按 0 处理，首次写走 `insertVersion(1)`；
  快照在「版本表缺行」时一律返回全量 `changed=true`，因为无法证明「无变化」。
- **`/status` 的 `redisSyncEnabled` 看实现不看配置**：判定依据是「发布器实际装配成了哪个实现」。
  配置写着 `stellar.redis.enabled=true` 但客户端类缺失时会降级成 Noop，那时必须如实说「没走 Redis」。
- **网关必须显式加路由**：网关没有 `/api/**` 兜底，不写就是直接 404。已在 `stellar-governance-route`
  追加 `/api/admin/sensitive-words` 与 `/api/admin/sensitive-words/**`，并在 `GatewayCorsDedupeAndPathMatrixTest`
  里补了 10 条正向路径与 2 条负向断言（`/internal/sensitive-words/snapshot` **不得**被公开路由匹配）。

> 阶段三**仍不接业务服务**：`content` / `notification` / `identity` 还没有 Feign Supplier，
> 也没有 `identity` 的 `SensitiveContentGuard`。因此后台改词的即时效果只体现在治理端自己的 `/test` 与
> `/status`。这一层由阶段四补齐（见下一节）。

### 动态敏感词词库（阶段四：全业务消费端接入与身份域防线）

阶段三让词库有了治理入口，阶段四解决「谁来消费」。`content` / `notification` / `identity` 各新增
**一组薄适配器**（Feign 契约 + SPI 实现 + 子上下文配置），加上身份域三处写入入口的文本防线。
**`common-core` / `common-web` 一行未改**（阶段二的引擎早已就绪，注册 Bean 即激活）；
`common-api` 只加了两个路径常量。

#### 接入形态（三个服务完全同构）

| 文件 | 职责 |
|---|---|
| `client/GovernanceSensitiveWordFeignApi` | `@FeignClient(name = "stellar-governance", path = SensitiveWordConstants.SNAPSHOT_PATH)`，每服务独立 `contextId` |
| `client/FeignSensitiveWordSnapshotSupplier` | `@Component` 实现 `SensitiveWordSnapshotSupplier`，`api.snapshot(currentVersion)` → `Optional.ofNullable(data)` |
| `client` / `config` 下的 `SensitiveWordFeignSupportConfig` | `X-Internal-Token` 拦截器 + `Logger.Level.NONE` + **2s 连接 / 10s 读**超时；不标 `@Configuration`（Feign 子上下文专用） |

- **注册 Supplier 就是「激活」**：协调器用 `ObjectProvider` 运行时解析该类型，在此之前全程惰性
  （不建线程、不建 Redis 订阅、不发 RPC）。所以「这个服务有没有 Supplier」就是「它是否消费动态词库」
  的唯一开关，不需要任何额外配置。三个 `*BootstrapSmokeTest` 各加两条断言
  （`SensitiveWordSnapshotSupplier` 的实现类是 `FeignSensitiveWordSnapshotSupplier`、
  `SensitiveWordSyncCoordinator#hasSupplier()` 为 true），覆盖的正是这个事实而不是「Bean 能 new 出来」。
- **超时是 2s / 10s，不是复用既有 Feign 支持类**：`content` / `notification` 的 `UserFeignSupportConfig`
  用 Feign 默认值（读 60s），`identity` 的 `NotificationFeignSupportConfig` 为慢导出配了 **120s**。
  两者都大于 30s 对账周期——一次卡住的读请求会让词库收敛停滞两到四轮，与「≤30s 收敛」的承诺直接冲突。
  快照端点在「版本未变」时只读单行版本表（O(1)），全量时最多 5000 条（约 200KB JSON），10s 是宽松上界。
- **`Logger.Level.NONE` 是硬要求而不是省事**：快照响应体里有归一化后的**词条明文**，
  Feign 的 `FULL` 级别会把整段响应打进 DEBUG 日志，等于把整张敏感词表写进磁盘。
- **适配器刻意极薄**：不重试、不降级、不打日志、**不吞异常**。协调器已统一捕获、限频 WARN、
  保留旧词库继续拦截并记 `failed` 指标；适配器再 catch 一次只会把「治理服务不可达」变成
  「拉到了空快照」，而后者会被当成「词库被清空」并**整体清空动态规则**——一次网络抖动就让全站敏感词失效。
- **路径走契约常量**：`SensitiveWordConstants.SNAPSHOT_PATH` / `SNAPSHOT_AFTER_VERSION_PARAM` 同时被
  治理端的 `@RequestMapping` 与三个 `@FeignClient#path` 引用。改路径漏改一处时，报错发生在**编译期**
  而不是联调期的 404。

#### 身份域三处入口（`identity`）

新增 `domain/service/SensitiveContentGuard`，与 `content` / `notification` 的同名类共享同一套对外契约
（`REJECT_MESSAGE` 逐字一致 + `400/10001`），但多一个 `contains(String...)` 供「不能拒收」的场景使用。

| 入口 | 检查字段 | 策略 | 关键顺序 |
|---|---|---|---|
| `AuthService#register` | `username` | **拒绝注册**（`400/10001`） | 排在 `assertRegistrationAllowed` **之后**、`verifyEmailCode` **之前** |
| `UserServiceImpl#updateMyProfile` | `nickname` / `bio` / `techTags` | **拒绝保存**（`400/10001`） | 排在 `requireUser` 与任何写库动作**之前** |
| `OAuthAccountProvisioner#provisionNewUser` | GitHub `login` / `name` / `bio` | **软兜底清洗，绝不阻断登录** | 三档降级：用户名换 `gh_<10 位随机>`、昵称退回用户名、简介置 `null` |

- **注册为什么必须在 `verifyEmailCode` 之前**：后者每失败一次都会消耗
  `max-verify-attempts`（默认 5）里的一次机会。排在它后面，用户会经历「填对验证码 → 被告知用户名含敏感词
  → 改名 → 再填码」的循环，改几次名字就把码烧光，最后连正确验证码都用不了——而他从头到尾没做错任何事。
  用例 `sensitiveUsernameIsRejectedBeforeTheEmailCodeIsConsumed` 钉这条（同时断言
  `verifyEmailCode` / `consumeEmailCode` / `createUser` 全部 `never()`）。
- **改资料为什么必须早于 `requireUser`**：命中就该拒绝，不该先打一次数据库；更不该等到
  `userTechTagMapper.delete` 之后才抛——虽然事务会回滚，但那是在用户已付出一次数据库写代价之后。
  用例同时断言 `selectById` / `updateById` / `delete` 全部 `never()`。
- **OAuth 为什么是软兜底**：`login` / `name` / `bio` 都是第三方数据，用户自己控制不了。
  若按注册路径拒收，一个 GitHub 主页简介恰好触发某个词的新用户**将永久无法通过第三方登录**——
  既不能改 GitHub 资料（他可能根本不知道是哪个词），也没有别的入口能建号。
  用户名兜底复用 `OAuthUsernameGenerator#fallbackUsername`（`gh_<10 位>`，恒满足 `^[a-z0-9_]{3,20}$`），
  最多试 8 次取干净值；**8 次全命中仍按最后一次建号**——「不阻断登录」优先于「一定干净」。
  用户随后自行完善资料时走的是 `updateMyProfile` 的硬拒收路径：主动输入必须干净，第三方数据只做兜底。
- **`providerUsername` 不做清洗**：`t_user_oauth_account.provider_username` 存的是 GitHub 原始 login，
  是第三方数据快照、不作为本站展示身份，改写它会破坏绑定核对。
- **`identity-enabled` 灰度开关**（`stellar.moderation.sensitive-lexicon.identity-enabled`，默认 `true`）：
  关闭后 `assertClean` 空转、`contains` 恒 `false`。这是**安全降级**而非功能开关，所以关闭时
  `SensitiveContentGuard` 会在构造期打一条 WARN——静默失效比配置错误更难排查。
  `IdentityBootstrapSmokeTest` 额外断言该 Bean 的 `isEnabled()` 为 `true`，防止 YAML 被改错。

#### 端到端热更新行为（进程内证明）

`PostServiceImplSensitiveWordHotReloadTest` / `MessageServiceImplSensitiveWordHotReloadTest` 注入
**真实的** `SensitiveWordMatcher` 与 `SensitiveContentGuard`（其余全 mock），分三步断言：

1. 词库为空 → 请求越过守卫，撞上「守卫之后」的哨兵异常；
2. `updateDynamicRules([词], v+1)` → 立刻 `400/10001`，且哨兵**没有被走到**（说明拦截发生在守卫处）；
3. `updateDynamicRules([], v+2)` → 立刻恢复放行。

**`PostServiceImpl` / `MessageServiceImpl` / `SensitiveContentGuard` 的生产代码一行未改**——
它们仍然只依赖 `SensitiveContentGuard`，变的只是它注入的那个内核单例。这就是「零入侵接入」的定义，
也是本阶段最重要的证据：任何后续业务入口只要用了 `SensitiveContentGuard`，就自动获得动态词库能力。

## Redis 的用途与降级

`stellar.redis.enabled`（默认 `true`，可用 `STELLAR_REDIS_ENABLED=false` 关闭）控制是否启用共享实现。
关闭后自动退回进程内实现，单机行为与引入 Redis 之前完全一致。

| 能力 | 共享实现 | 降级实现 | 关键 Key |
|---|---|---|---|
| 接口限流 | `RedisSlidingWindow`（ZSET + Lua 原子判定） | 各服务 `InMemory*RateLimiter`（共用 `InMemorySlidingWindow` 清扫） | `rl:identity:login:*`、`rl:content:comment:*`、`rl:mail:*` 等 |
| JWT 即时吊销 | `RedisTokenRevocationStore` | `InMemoryTokenRevocationStore` | `auth:user:min_iat:{userId}`、`auth:jwt:blacklist:{jti}`、`auth:session:revoked:{sessionId}`、`auth:2fa:challenge_used:{jti}` |
| SSE 跨实例广播 | `RedisSsePushPublisher`（Pub/Sub） | 仅本机连接 | 频道 `stellar:sse:push` |
| 浏览去重 | `RedisViewDeduper`（`SET NX` + 24h TTL） | `InMemoryViewDeduper` | `view:post:{postId}:{date}:{viewerKey}` |
| 浏览计数聚合 | `RedisViewCounter`（`INCR` + 脏集合） | `InMemoryViewCounter` | `view:{post}:count:{postId}`、`view:{post}:receipt:{postId}`、`view:{post}:lease:{postId}`、`view:{post}:dirty`（问题域对称 `{question}`；同一实体四键同槽位，避免 Cluster `CROSSSLOT`） |
| 浏览日行缓冲 | `RedisViewDailyBuffer`（`SADD` + 2d TTL） | `InMemoryViewDailyBuffer` | `view:rows:post`、`view:rows:question` |
| 通用读缓存 | `RedisCacheStore` | `InMemoryCacheStore` | `cache:*`、`cache:version:*`、`rec:*`、`lb:*`、`stats:*`、`board:*`、`tag:*`、`ann:*` |
| 敏感词热更新广播 | `RedisSensitiveWordSyncPublisher`（Pub/Sub，只发版本号） | `NoopSensitiveWordSyncPublisher`（靠 30s 周期对账收敛） | 频道 `stellar:sensitive-words:reload`；订阅方为 `governance` / `content` / `notification` / `identity` |

普通 JWT 吊销在 Redis 不可用时 fail-open（只影响即时性，token 仍会自然过期）；2FA challenge 消费是唯一
fail-closed 的路径：存储不可用时按「已使用」处理，禁止挑战令牌重放。

- 限流与吊销在 Redis 不可用时**自动降级**（不抛 500），每分钟最多打一条 WARN。
- Redis Cluster 的多 Key 限流必须显式提供 hash tag；登录三维度统一使用 `{rl:identity:login}`，
  避免 CROSSSLOT 后静默降级，也避免按 IP/账号分别打 tag 造成某一维度被拆分。
- `InMemorySlidingWindow`、`InMemoryViewDeduper`、`InMemoryCacheStore`、`InMemoryTokenRevocationStore`
  均按分钟节流做全局过期清扫；`InMemoryCacheStore.increment` 计数器默认 24h TTL，避免高基数键永久驻留。
- 读缓存支持命名空间版本：`JsonCache.versionedKey(namespace, suffix)` 生成
  `{namespace}:v{uuid}:{suffix}`，写事务提交后 `bumpVersionAfterCommit` 更换版本；旧键不删除、按原 TTL 过期。
  不依赖 `SCAN/KEYS`，Redis Cluster 下只操作单键。
- JWT 增加 `jti` claim；`iat` 按秒截断后与 `min_iat` 比较，避免误杀同一秒内新签发的令牌。
- 广播通道只在 `stellar.redis.enabled=true` 时装配（`SseBroadcastConfiguration` 带 `@ConditionalOnProperty`）；
  Redis 启动期不可达不再拖垮 notification-service（订阅容器 `ResilientSseBroadcastManager` 后台重试），
  广播失败回退本机直投（`RedisSsePushPublisher`）。
- **降级模式（`STELLAR_REDIS_ENABLED=false`）已知限制**：`InMemoryTokenRevocationStore` 是各服务进程内私有，
  登出吊销**不跨服务传播**——identity 端立即 401，其他服务在 30 分钟 TTL 内仍接受该 token；
  限流、浏览去重/计数同样退化为单机语义。需要全局一致语义时必须启用 Redis。
- 全部单测与 `@SpringBootTest` 装配测试不依赖外部中间件即可执行 `mvn verify`（服务装配测试使用 H2 MySQL 模式）。

## P1：写放大、跨服务 RPC 与重计算

### 浏览计数：请求路径三次 Redis 写，日表与计数统一回刷

改造前每次「当天首次浏览」= `INSERT t_post_view_daily` + `UPDATE t_post`（热点行），热门帖会把同一行
锁成串行。现在请求路径只剩 `SET NX`（去重）+ `INCR`（计数）+ `SADD`（日行缓冲），写库由定时任务合并：

| 组件 | 位置 | 职责 |
|---|---|---|
| `BufferedViewWriteBuffer` | `content/support/view` | 先占去重位，成功才 `INCR` 并写日行缓冲；日行缓冲失败只记 WARN，不影响浏览计数 |
| `ViewFlushJob` | 同上 | `@Scheduled` 每 5 分钟回刷：计数 `UPDATE ... view_count + delta`，日行 `INSERT IGNORE` 到 `t_*_view_daily` |
| `ViewDeduper` / `ViewCounter` / `ViewDailyBuffer` | 同上 | 接口 + Redis / 内存双实现，`stellar.redis.enabled` 二选一 |

开关：`stellar.view.buffered`（默认 `true`，`STELLAR_VIEW_BUFFERED=false` 回到旧的同步写库路径）、
`stellar.view.flush-interval-ms`（默认 `300000`）、`stellar.view.flush-initial-delay-ms`（默认 `60000`）。

去重语义没变：同一 viewer（登录用户 id 或 IP）对同一帖当天只计一次；差异是「计数落库延迟最多 5 分钟」，
`PostServiceImpl.getDetail` 仍会为当次浏览给响应里的 `viewCount` 补 1，读者感知不到延迟。
运营统计的 `visitors` / `activeUsers` 直接读取两张日表，因此开启缓冲后最多滞后一个回刷周期，不再永久为 0；
日行缓冲采用 peek / ack，数据库插入失败的行保留到下一轮重试，重复插入由唯一键 + `INSERT IGNORE` 幂等。

### 跨服务 RPC：identity 内部接口 + Feign 客户端 + 读缓存

`content` / `governance` / `notification` 的 `UserFacade` 此前只有接口没有实现（服务起不来）。
现在链路是：`XxxUserFacadeImpl`（Feign）→ identity 的 `/internal/users/**`（21 个端点）→ `UserServiceImpl`。

- 鉴权：`/internal/**` 不走 JWT，由 `IdentityInternalTokenFilter` 校验 `X-Internal-Token`
  （`stellar.internal.token`，默认空 = 拒绝所有内部调用，生产必须用 `STELLAR_INTERNAL_TOKEN` 配一个强随机值）。
- 失败策略按调用方能否继续工作分三类：**守卫类** fail-closed（身份服务挂了不放行封禁用户）、
  **读取类** fail-open（少显示一个昵称好过整页 500）、**计数写入** fire-and-forget（派生计数丢一次可重算）。
- 内容处置授权**不使用** `findBriefs` 读缓存：操作者用 `requireActiveUser` 实时校验 `ACTIVE` + 角色，
  作者用 `roleOf` 实时查询角色；只有 identity 明确返回 `20004` 才视为作者已注销并允许孤儿内容清理，
  超时 / 连接失败 / 5xx / 裸 404 一律 fail-closed。
- 读取类外面套一层 `CachingUserFacade`，用 `UserSnapshotCache` 挡掉重复 RPC：

| 数据 | TTL | Key | 主动失效 |
|---|---|---|---|
| 作者摘要 `UserBrief` | 10 分钟 | `cache:user:brief:{userId}` | 资料/头像更新、封禁/解封、注销后驱逐 |
| 声望等级 | 10 分钟 | `cache:user:level:{userId}` | 声望变更后驱逐 |
| 作者快照（角色 / 注册天数 / 内容数） | 5 分钟 | `cache:user:snapshot:{userId}` | 发帖/回答/提问计数变化后驱逐 |
| 关注列表 | 5 分钟 | `cache:user:followees:{userId}` | 关注/取关/注销清理后驱逐 |
| 用户名 → id | 5 分钟 | `cache:user:names:v{version}:{sha256}:{size}` | 注册、注销、封禁/解封后 bump 命名空间版本 |

`findBriefs` 的 fail-open 仅用于列表 / 详情展示，严禁用于权限判断；`roleOf` 与
`requireActiveUser` 直连 identity，不经过 `UserSnapshotCache`，失败时上抛。
`UserSnapshotCache` 的驱逐在写事务提交后执行，避免读请求在提交前用旧值回填；Redis 关闭时只保证本进程内失效，
跨实例仍受 TTL 约束。

### 全局屏蔽（Block）写路径拦截

拉黑的口径已从「只拦私信」扩为**双向阻断所有社交互动写操作**。存在任一方向 `(A→B)` 或 `(B→A)` 的
`t_user_block` 记录时，双方都不能互相发私信、关注、评论/回复、回答对方问题、点赞、收藏、投票（含点踩）或采纳回答。

| 写入口 | 校验位置 | 目标作者 |
|---|---|---|
| 私信发送 | `MessageServiceImpl.validateSend`（事务外，**单次批量 RPC**） | 对端 |
| 关注 | `FollowServiceImpl.follow`（**持用户行锁后**） | 被关注者 |
| 帖子评论 / 回复 | `CommentServiceImpl.create`（事务外 + 配额前） | `post.authorId` + 父评论作者 |
| 回答创建 / 驳回重提 | `AnswerServiceImpl.create` / `.update` | `question.authorId` |
| 问题评论 / 回复 | `QuestionCommentServiceImpl.create` | `question.authorId` + 父评论作者 |
| 回答评论 / 回复 | `AnswerCommentServiceImpl.create` | `answer.authorId` + 父评论作者（**不含** `question.authorId`） |
| 采纳回答 | `AnswerServiceImpl.accept`（**提问者校验与问题可见性之后**） | 回答作者 |
| 点赞 / 收藏 | `InteractionServiceImpl.like` / `.favorite` | `post.authorId` |
| 回答投票 | `AnswerVoteCmdExe.validate`（仅非撤票） | `answer.authorId` |
| 三类评论投票 | `CommentVoteServiceImpl` / `AnswerCommentVoteCmdExe` / `QuestionCommentVoteServiceImpl`（仅非撤票） | `comment.authorId` |

四条不变式：

1. **双向**。只拦被拉黑方会留下「单向霸凌漏洞」：A 拉黑 B 后仍可到 B 的帖子下恶意评论、点踩，而 B 无法反制。
   错误文案区分方向——先报「对方已限制与你的互动」，再报「你已拉黑对方，请先解除」（与私信口径一致）。
2. **fail-closed**。content 侧守卫走 `UserFacade.checkBlockedPairs`（远端超时 / 5xx / 空响应一律 `50000`），
   **绝不能复用** fail-open 的 `findBlockedPairs`——后者只给 `MentionServiceImpl` 这类旁路预筛用。
   identity 故障时宁可让这次写请求失败，也不能让拉黑当场失效。
3. **事务外 + 配额前 + 权限后**。守卫必须在 `TransactionTemplate` 之前（不能持数据库连接等 Feign），
   且必须在 `ContentQuotaService.reserve` 与 `CommentRateLimiter.tryAcquire` 之前——
   被拦截的请求不该白扣每日创作配额或触发限流惩罚。
   同时必须排在**资源存在性 / 可见性 / 操作者权限**校验之后：否则「404 / 403」与「409 被拉黑」
   的结果差异本身就是一条侧信道，第三方可借此探测「某内容的作者是否拉黑了我」。
   采纳是最容易写反的一处：`accept` 先校验所属问题公开可见（否则 404），再校验操作者是提问者（否则 403），
   最后才查拉黑。
4. **撤回类放行**。`unlike` / `unfavorite` / `cancelUpvote` / `cancelDownvote` / `unfollow` / 删除自己的内容
   一律不拦截，否则互黑后用户无法清理历史互动，状态永久卡死。

写操作与全链路拦截点另暴露低基数 Micrometer Counter：`BlockMetrics` 记录 `stellar.block.operations`
（`action` / `result`）与 `stellar.block.intercepted`（`service` / `scene` / `direction`），标签值均为有限枚举，不写入 userId。

拉黑时会**在同一事务内自动解除双方既有的双向关注关系**并回扣粉丝/关注计数，否则 B 会以「幽灵粉丝」
形式留在 A 的关注流里（`listFolloweeIds` 走缓存/DB 的关注关系，不受写守卫影响）。
锁序与 `FollowServiceImpl.follow/unfollow`、`FollowCleanupParticipant` 共用「按用户 ID 升序锁定 `t_user` 行」，
因此「A 拉黑 B」与「B 关注 A」在数据库层完全串行化，不可能同时提交出「已拉黑」且「仍互关」的矛盾状态。
取关前的重查必须是 `selectPairForUpdate` 当前读：`block()` 里的 `isBlocked` 是一次普通一致性读，
RR 下它一执行就确定了事务快照，随后的普通 SELECT 会沿用同一快照，漏掉「快照建立后刚提交的并发关注」。

拉黑成功后在同一事务内发布 `UserBlockedEvent`，由 identity 的 Outbox 转发为 `NOTIFICATION_EVENT`
（`USER_BLOCKED`）。notification 消费端异步将双方之间历史未读社交通知置为已读（写入 `read_at`），
保留治理 / 安全 / 徽章通知与历史摘要、不做物理删除；随后通过 `AfterCommitExecutor` 推送最新
`unread` SSE 角标（`{"count": ...}`）。

治理通道**绝对豁免**：举报（`ReportServiceImpl`）、审核队列、后台处置不受拉黑影响。
`NotificationServiceImpl.persist` 对 `BLOCK_EXEMPT_TYPES` 跳过拉黑过滤，该名单含两类：

- **治理 / 安全**：`REPORT_RESULT`、`CONTENT_MODERATED`、`CONTENT_REVIEWED`、`ACCOUNT_PUNISHED`、
  `ACCOUNT_UNBANNED`、`ACCOUNT_UNMUTED`。这些通知的 `actorId` 可能是版主 / 管理员，不豁免的话
  用户只要预先拉黑某位版主，就能让举报结果、删帖处置与封禁通知连同 `SECURITY` 邮件一起消失。
- **系统 / 平台颁发**：`BADGE_EARNED`、`DIGEST`、`SYSTEM`。触发者是平台而非具体用户，没有社交骚扰语义
  （`DIGEST` / `SYSTEM` 的 `actorId` 恒为 null，本就不触发拉黑查询）。

注意这份名单**不是** `NotificationPreferenceServiceImpl.categoryOf` 里「返回 `null` 即恒开启」的集合：
`BADGE_EARNED` 在偏好里映射为 `SwitchKey.BADGE`，用户可以关闭，却依然豁免拉黑。两处判据不同
（这里判「是否属于用户间社交互动」，那里判「是否有独立开关」），改动任一处都必须分别复核，不能互相推导。

**已实现（P1 读路径隔离全量收口）**：个人主页与 `by-username` 在登录态下按双向拉黑关系隔离——
发起方看到脱敏壳页，被拉黑方访问返回 403；粉丝/关注列表、声望与徽章墙、全站搜索与联想、
个性化推荐流与相关推荐、帖子/问题/回答列表、三类评论区（顶级评论、预览回复、回复分页与
`replyCount`）以及我的收藏夹均已接入 `UserFacade.listBlockedRelationIds` 过滤。内容列表在
`authorId` 精确查询命中互黑作者时直接返回空页；评论区在父评论作者被屏蔽时短路返回空页，
不泄漏孤儿回复。`SearchMapper` / `RecommendationMapper` 不再直连 `t_user_block`，作者信息一律读本域
`t_content_user_projection`（由 identity 的 `USER_PROJECTION_SYNC` 事件同步，注销/封禁/停用即时生效）。

匿名边界保持不变：`viewerId == null` 的游客不查询拉黑关系，公开内容仍按原样可读。
基础设施已全量落地：`BlockCache`、`UserBlock.MAX_BLOCKED = 500`、`BlockRateLimiter`（30 次/分）、
`V42` 索引迁移，以及 `BlockPrimaryReader`（`readOnly = false` 回源主库，规避主从延迟）。

**存量脏数据**（不进 Flyway，需人工执行；完整可执行脚本见
`backend/ops/cleanup_block_follow_dirty_data.sql`）：上线前可能已存在同时出现在 `t_user_block` 与
`t_user_follow` 的关系行。排查与清洗按批执行，最后重算计数：

```sql
-- 1) 排查：既是拉黑关系又互关的行（先记录 id 与受影响用户 ID 集合）
SELECT f.id, f.follower_id, f.followee_id FROM t_user_follow f
JOIN t_user_block b
  ON (b.blocker_id = f.follower_id AND b.blocked_id = f.followee_id)
   OR (b.blocker_id = f.followee_id AND b.blocked_id = f.follower_id)
LIMIT 1000;

-- 2) 分批删除：MySQL 8.0 不支持 DELETE ... JOIN ... LIMIT，改用单表 DELETE + EXISTS，
--    每批 1000 行，循环至 affected rows = 0
DELETE FROM t_user_follow
WHERE EXISTS (SELECT 1 FROM t_user_block b
              WHERE (b.blocker_id = t_user_follow.follower_id AND b.blocked_id = t_user_follow.followee_id)
                 OR (b.blocker_id = t_user_follow.followee_id AND b.blocked_id = t_user_follow.follower_id))
LIMIT 1000;

-- 3) 计数对账：按第 1 步记录的受影响用户 ID 集合重算粉丝/关注数
UPDATE t_user u SET
  u.follower_count  = (SELECT COUNT(*) FROM t_user_follow f WHERE f.followee_id = u.id),
  u.following_count = (SELECT COUNT(*) FROM t_user_follow f WHERE f.follower_id = u.id)
WHERE u.id IN (<受影响用户 ID>);
```

清理完成前，这些用户仍会通过关注流看到对方动态（写路径已保证不再新增）。
`UserSnapshotCache` 的 `cache:user:followees:{userId}`、`cache:user:snapshot:{userId}`、
`cache:user:brief:{userId}` TTL 为 5–10 分钟；需立即生效时清理对应 Redis 键，否则等待 TTL 自然过期。

历史私信不受清理影响：拉黑仅拦截新的私信发送与建会话，双方既有的历史会话与历史消息仍保留
只读查看、标已读与举报举证能力。

### 重计算：七处读缓存

| 页面 | TTL | Key | 失效方式 |
|---|---|---|---|
| 推荐流 | 2 分钟 | `rec:feed:v{version}:{viewerId}` | 帖子发布/编辑/隐藏/删除/审核通过、标签关系变化后 bump；按完整排序结果缓存，分页时切片 |
| 相关推荐 | 10 分钟 | `rec:related:v{version}:{postId}` | 帖子可见性或标签变化后更新缓存版本。共享排序候选池，读取后按当前用户的双向拉黑关系过滤，再应用 `limit`。 |
| 排行榜 | 1 分钟 | `lb:{type}:{limit}` | TTL |
| 运营统计看板（7 个接口） | 1–5 分钟 | `stats:overview` / `stats:trend:{days}` / `stats:qa` / `stats:moderation` / `stats:mail` / `stats:account` / `stats:engagement` | TTL |
| 板块列表 | 10 分钟 | `board:active` | 板块增改后主动 `evict` |
| 热门标签 | 10 分钟 | `tag:hot:v{version}:{limit}:{keyword}` | 标签新建/改名/启停/别名增删/合并/删除、帖子/问题计数变化后 bump |
| 公告列表 | 5 分钟 | `ann:published:v{version}:{page}:{pageSize}` / `ann:latest:v{version}:{limit}` | 公告创建/编辑/发布/归档/删除后 bump（空页不缓存） |

通用实现在 `common-web` 的 `com.stellarloft.common.cache`：`CacheStore`（接口）→ `RedisCacheStore` /
`InMemoryCacheStore`，外面套 `JsonCache` 负责 JSON 编解码、TTL ±10% 抖动（防雪崩）与 fail-open 降级。
缓存故障只会让接口变慢，不会让接口变 500。版本键为 `cache:version:{namespace}`（UUID，30 天 TTL）；
推荐/标签/公告的写操作在事务提交后 bump 版本，旧键按各自 TTL 自然过期；点赞、收藏、浏览、评论计数等高频互动
继续由推荐流 2 分钟 / 相关推荐 10 分钟 TTL 兜底，避免全局缓存抖动。


## 构建

```powershell
cd "D:\项目\Project\New Stellar\backend"
mvn -B clean verify
# 或使用仓库自带 Maven Wrapper（无需本机预装 Maven，首次运行自动下载对应版本）：
.\mvnw.cmd -B clean verify
```

当前结果（编译目标 Java 17，Maven `JAVA_HOME` JDK 21）：13 个 Maven 模块全部构建通过，**2335 个用例全绿**
（297 个测试类，0 失败 / 0 错误 / 0 跳过；common 389：core 72 / api 60 / web 194 / security 63；
services 1766：mail 123 / identity 467 / content 556 / governance 410 / notification 210；
gateway 180）。

## 跨服务契约

服务 POM 之间不再互相依赖。跨服务调用只允许依赖 `common-api` 中的契约：

- 用户、角色、徽章、举报相关 DTO：`com.stellarloft.identity.api`
- 内容事件：`com.stellarloft.content.event`
- 治理事件：`com.stellarloft.governance.event`
- 身份事件：`com.stellarloft.identity.event`
- 邮件 RPC DTO / 枚举：`com.stellarloft.mail.api`
- 治理扩展点 SPI：`com.stellarloft.moderation.api`

服务内部对远端能力的依赖均已通过 OpenFeign + `/internal/**` + `X-Internal-Token` 完成接线：

- **用户门面 `UserFacade`**：`content` / `governance` / `notification` 通过 `*UserFeignFacade` → `identity` `/internal/users/**`，并外包 `CachingUserFacade` 读缓存。
- **治理审计 `AuditRecorder`**：`identity` / `content` 的 `FeignAuditRecorder` 先写本地 `MODERATION_AUDIT` Outbox（与业务事务同提交），再由 relay 携带 `X-Event-Id` 投递到 `governance` `/internal/moderation/audit`；审计写入与业务写入不再跨事务绑定，失败由 Outbox 重试。
- **处置目标 `ModerationTargetHandler`（8 类目标）**：`governance` 的 `RemoteModerationTargetHandler`（fail-closed）按目标归属分派至 `content`（`POST` / `QUESTION` / `ANSWER` / `COMMENT` / `ANSWER_COMMENT` / `QUESTION_COMMENT`）、`identity`（`USER`）、`notification`（`MESSAGE`）的 `/internal/moderation/targets/**`。
- **拉黑校验 `BlockFacade`**：`notification` 的 `BlockFeignFacade`（fail-closed）→ `identity` 的
  `/internal/users/blocks/batch`（主库，一次批量往返，私信守卫与通知过滤都走它）；
  `content` 的写守卫走 `UserFacade.checkBlockedPairs`（同样 fail-closed）→ 同一个 batch 接口，
  只有 `MentionServiceImpl` 的旁路预筛用 fail-open 的 `findBlockedPairs`。
  单点查询 `/internal/users/blocks/check` 走读池，只用于展示类场景，**不可用于写守卫**——
  从库延迟窗口会放行刚被拉黑的互动。
- **通知/摘要邮件 `NotificationMailClient`**：`notification` 的 `NotificationMailFeignClient`（fail-open）→ `mail` `/internal/mails/{notifications,digests}`。
- **账号邮件 `AccountMailClient`**：`identity` → `mail` `/internal/mails/{account-token,account-notice,registration-code,users,suppressions/clear-by-email}`；普通通知 fail-open，注册验证码与注销清理 fail-closed。
- **通知事件转发 `NotificationEventForwarder`**：`content` / `identity` / `governance` 先写本地 `NOTIFICATION_EVENT` Outbox，relay 通过 `POST /internal/notification-events`（信封 `NotificationEventEnvelope` 携带 `eventId`）同步投递到 `notification`；notification 以 `(consumer,event_id)` 幂等落库，邮件/SSE 在事务提交后执行。类型映射登记在 common-api `com.stellarloft.notification.api.NotificationEventTypes`。


## 服务模块如何接入

```xml
<dependency>
  <groupId>com.stellarloft</groupId>
  <artifactId>common-web</artifactId>
  <version>0.2.0-SNAPSHOT</version>
</dependency>
<dependency>
  <groupId>com.stellarloft</groupId>
  <artifactId>common-security</artifactId>
  <version>0.2.0-SNAPSHOT</version>
</dependency>
```

`common-security` 通过 `META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports`
自动注册 `JwtProperties` / `JwtTokenProvider` / `JwtAuthenticationFilter` / `TokenRevocationStore` 与 REST 401·403 处理器，
服务启动类无需扫描 `com.stellarloft.security`，也不需要在 `SecurityConfig` 上重复
`@EnableConfigurationProperties(JwtProperties.class)`。服务只需扫描自身包与 `com.stellarloft.common`：

```java
@SpringBootApplication(scanBasePackages = {
        "com.stellarloft.<service>", "com.stellarloft.common"})
```

自动配置中的 Bean 均带 `@ConditionalOnMissingBean`，服务可以声明同类型 Bean 覆盖默认实现。

敏感词 Bean（`SensitiveWordMatcher`）由 `common-web` 的 `SensitiveWordMatcherConfiguration` 注册，
5 个 Web 服务随 `common-web` 依赖自动获得；读取 `stellar.moderation.sensitive-words`，留空即 0 词放行。
动态词库的热更新引擎（`SensitiveLexiconConfiguration`）同样随依赖自动装配，但**是否真的去拉词库取决于该服务
有没有注册 `SensitiveWordSnapshotSupplier` Bean**：不注册就是纯静态词表，不建线程、不建 Redis 订阅、不发 RPC。
目前 **4 个服务**注册了：`governance-service` 自己实现
（`SensitiveWordService extends SensitiveWordSnapshotSupplier`，因为治理端既是词库的写入方也要喂本机内核），
`content` / `notification` / `identity` 各有一个 `FeignSensitiveWordSnapshotSupplier`（阶段四）。
`mail-service` 没有注册——它不接收用户文本，保持纯静态词表、引擎全程惰性。
只需要契约 DTO 的消费者（如网关）只依赖 `common-api`；需要 Markdown 摘要、图片魔数等纯工具的服务再显式声明 `common-core`（公共模块只声明自己真正使用的依赖，不做“全家桶”转递）。

## 与参考结构的差异

参考结构为 `common-{core,web,api,spring}`，本工程落地为 4 个模块，差异均有明确原因：

- **保留 `common-security`**：JWT 签发 / 解析与认证过滤器是现成资产，塞进 `common-web` 会让 Web 技术件承担认证职责；
  参考结构未列安全模块，但清单本身是可裁剪的。
- **移除 `common-spring`**：该模块曾承载容器上下文持有者与敏感词配置装配两项职责，但 `SpringContextHolder`
  在全仓生产代码零引用（纯死代码，且为「绕过构造器注入」留后门），剥离后仅剩一个 34 行的单 `@Bean` 配置类，
  不足以支撑独立模块的 POM / 生命周期 / 测试目录成本。现按以下方式收编：
  - `SpringContextHolder` 直接删除；
  - `SensitiveWordMatcherConfiguration` 迁入 `common-web` 的 `com.stellarloft.common.config`，
    与 `CorsConfig` 等同包，靠服务启动类的 `scanBasePackages = "com.stellarloft.common"` 生效；
    `common-web` 因此新增对 `common-core` 的编译期依赖（纯 JDK 包，不引入额外技术栈）。
- **`common-test` 暂不迁入**：旧的 8 个源码门禁依赖 `services/`、`platform-contracts/` 与前缀常量；
  骨架阶段迁移只会产生红灯。新的 `CorePurityTest` / `ApiPurityTest` 已直接落在 core / api 模块内，
  等 services 迁入后再恢复全仓门禁。

## 后续演进约定

- 新增跨服务 DTO / Feign 客户端 / 事件：放 `common-api`（建议 `com.stellarloft.common.api.dto` /
  `.client` / `.event`，或按域放 `com.stellarloft.<domain>.api`），并保持零框架依赖。
- 新增 Web 层通用能力（过滤器、拦截器、统一返回增强）：放 `common-web`。
- 新增与 Web 无关的通用装配（线程池、分布式锁等）：先评估是否真有必要；确需沉淀时放 `common-web` 的
  `com.stellarloft.common.config`，**不再为单一 `@Bean` 新建 `common-*` 模块**。
- 新增需要多实例共享的状态（限流、缓存、分布式锁、广播）：一律「接口 + Redis 实现 + 内存实现」双实现，
  用 `@ConditionalOnProperty(prefix = "stellar.redis", name = "enabled")` 二选一，保证无 Redis 也能跑通构建与单测；
  直接依赖 `RedisSlidingWindow` 等服务端原子原语，不要在各服务里重复写 Lua。
- 新增读缓存：用 `common-web` 的 `JsonCache`，键统一 `域:资源:参数`（如 `rec:feed:v{version}:{viewerId}`），
  必须设 TTL（`JsonCache` 会加 ±10% 抖动防雪崩）；分页/参数化键无法枚举时用 `versionedKey` + 提交后
  `bumpVersionAfterCommit` 整体失效，禁止 `SCAN/KEYS`；空结果不要缓存（否则「刚发布就看不到」会被放大成 TTL 那么久）。
- 新增跨服务调用：内部接口统一挂 `/internal/**`，用 `X-Internal-Token`（`stellar.internal.token`）而非用户 JWT；
  调用方用 `RemoteErrors.toBizException` 还原远端业务码，并显式选择 fail-closed（守卫）/ fail-open（读）/ 忽略（派生计数）。
- 新增服务或新增顶层 API 前缀：同步更新 `gateway` 路由表与路径矩阵测试；不要恢复 `/api/**` 兜底。
- 属于单个服务的配置（`SecurityConfig`、业务 `ReviewProperties` 等）不得下沉到 common。
