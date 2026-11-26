# StellarLoft 后端冒烟测试报告

| 项 | 内容 |
|---|---|
| 被测系统 | 繁星阁 StellarLoft 后端（stellarloft-backend 0.2.0-SNAPSHOT） |
| 测试类型 | API 级黑盒冒烟测试（经网关，不测 UI） |
| 测试日期 | 2026-11-21 21:05 – 21:30 |
| 被测构建 | `target/` 下 2026-11-21 15:22–15:24 构建的 6 个可执行 jar（13 个 Maven 模块） |
| 测试入口 | `http://127.0.0.1:8080`（stellar-gateway），6 个服务本机运行 |
| 执行环境 | Windows 11 / Java 24.0.1；本地 MySQL 127.0.0.1:3306/stellarloft、本地 Nacos standalone、Redis 以进程内降级实现替代 |
| 结论 | **有条件通过（Pass with issues）**：核心业务链路全部可用；发现 1 个功能缺陷（互动通知链路断裂）+ 1 组环境阻塞（cloud profile 凭据全部失效），均只记录未修改 |
| 明细记录 | [smoke-test-2026-11-21/cases.md](smoke-test-2026-11-21/cases.md)（逐条请求/响应与证据） |

---

## 1. 执行摘要

- 计划启动 6 个服务：**6/6 全部启动并注册成功**（过程中暴露 3 个环境阻塞 + 1 个健壮性缺陷，见 §5）。
- 功能/安全用例共执行 **46 条**（不含 2 条测试脚本伪影重试）：**43 条通过，1 条失败（BUG-01），2 条通过但带保留观察（OBS-01/02）**；负面用例（防枚举、未授权、伪造令牌、限流、重放攻击）**全部符合预期**。
- 测试全程服务日志 **零 ERROR**（除首次启动失败案例本身）。
- 测试数据已写入本地 `stellarloft` 库（`smoke_` 前缀账号与 `[SMOKE]` 标记内容，明细见附录 C），未清理。

### 通过的核心链路
注册 → 登录（JWT/双令牌）→ 个人资料 → 发帖（含中文/Markdown/标签）→ 评论与楼中楼 → 点赞/收藏 → 提问/回答/采纳 → 全局搜索（高亮+计数）→ 推荐流 → 私信 → 举报 → 公告 → 排行榜/徽章 → 图片上传与静态回读 → 登出吊销 → 登录限流（5 次/1min 精确生效）→ 防账号枚举（统一错误码 + 时延抹平）→ 邮件 FILE 投递。

### 未覆盖（超冒烟范围）
2FA 注册/验证流程、GitHub OAuth（默认关闭）、密码重置邮件流、通知摘要生成调度（定时任务）、后台审核/治理闭环（无管理员账号）、Sentinel 网关流控、退订/抑制名单、账号会话管理与数据导出/注销、敏感词过滤。

---

## 2. 环境预检结果

| 检查项 | 结果 |
|---|---|
| Java 运行时（jar 目标 17） | ✅ Java 24.0.1 可运行 |
| 云 MySQL 175.24.132.52:3306 | ⚠️ TCP 可达，**认证被拒**（ENV-01） |
| 云 Redis 175.24.132.52:6379 | ⚠️ TCP 可达，**密码被拒**（ENV-03） |
| 云 Nacos 175.24.132.52:8848 | ⚠️ TCP 可达，**注册 403 user not found**（ENV-02） |
| 本机端口 8080/8090–8094 | ✅ 空闲 |
| 邮件 FILE 落盘 | ✅ `./mail-outbox`，投递周期 30s |

按用户要求优先使用云中间件（`SPRING_PROFILES_ACTIVE=dev,cloud`），但 **`application-cloud.yml` 中三件套凭据全部被服务端拒绝**，遂按依赖逐级回退：数据库→本地 MySQL（dev 内置默认值）；注册中心→本地 Nacos standalone（auth off）；Redis→项目内置 `STELLAR_REDIS_ENABLED=false` 进程内降级。**该回退仅动环境变量与本地 Nacos 启动方式，未修改任何项目文件。**

---

## 3. 逐模块测试结果

> 完整请求/响应证据见 [smoke-test-2026-11-21/cases.md](smoke-test-2026-11-21/cases.md)。

| 模块 | 用例 | 通过 | 失败/观察 | 结果 |
|---|---|---|---|---|
| 基础连通 | 服务探活、网关路由矩阵、静态资源回读 | 3 | — | ✅ |
| 身份 identity | 注册/登录/资料/刷新/轮换重放/防枚举/未授权/伪造 token/登出吊销/关注/排行/徽章 | 17 | I8c → OBS-01 | ✅ |
| 内容 content | 板块/发帖(中英文)/详情浏览计数/评论/楼中楼/点赞(含自赞拦截)/收藏/问答采纳/搜索/推荐/标签/上传 | 18 | — | ✅ |
| 通知 notification | 私信会话/消息/未读/偏好/摘要设置/已读 | 8 | N2 → **BUG-01**；N1c-alt → OBS-02 | ⚠️ |
| 治理 governance | 公告/举报/后台权限 403 | 3 | — | ✅ |
| 邮件 mail | 测试邮件入队/30s 周期落盘/.eml 内容/偏好 | 4 | — | ✅ |
| 网关安全 | 登录限流精确 5 次/1min（429 code 30002） | 1 | X2 未覆盖 | ✅ |

亮点（超出"能跑通"的行为验证）：
- 刷新令牌**单次轮换**：旧 refreshToken 重放返回 401；
- 防账号枚举：错误密码与不存在账号返回**完全一致**的错误码/文案，且响应时延接近（87ms/97ms）；
- 登录限流：第 1–5 次 401，第 6 次起 429，与配置的 IP×账号 5 次/1min **精确吻合**；
- 业务规则：禁止给自己帖子点赞；
- 网关路由优先级：`/api/users/me/favorites` 正确路由到 content 而非 identity；
- 中文内容：UTF-8 标题/正文/摘要/标签/搜索高亮全链路正常。

---

## 4. 缺陷与环境问题清单（均未修改，仅记录）

### BUG-01 互动事件不产生任何用户通知（P1 · 功能）
- **现象**：B 对 A 的帖子执行了评论、点赞、收藏，并回答/被采纳了 A 的提问、被关注——A 的通知列表始终为空（`GET /api/notifications` → `list:[], total:0, unreadCount:0`）。
- **定位**：通知类型常量（COMMENT_POST/LIKE_POST/FAVORITE_POST/ANSWER_QUESTION/ACCEPT_ANSWER/FOLLOW_USER 等）与用户偏好开关（默认全开）均已存在，但全后端检索不到任何服务在上述事件后写入通知——唯一写入点是摘要 digest（定时）与治理场景。content-service 源码中无任何 Notification 引用，也无跨服务调用 notification 的内部端点。
- **影响**：通知中心形同虚设，社区互动回访链路缺失。
- **建议**：接通 content/identity → notification 的事件生产链路（Feign internal 端点或共享表直写），修复后专项复测 N2。

### BUG-02 Redis 不可达时 notification-service 独自启动失败（P2 · 健壮性）
- **现象**：Redis 指向云（密码被拒）时，notification 启动即崩溃：`Failed to start bean 'ssePushListenerContainer'` ← `RedisConnectionFailureException: WRONGPASS`；同配置下其余 5 个服务均能正常启动。
- **分析**：README 宣称 Redis「可降级为进程内实现」，但降级仅在显式 `stellar.redis.enabled=false` 时生效；`enabled=true` 而 Redis 不可达时无自动降级，且只有 notification 被拖死（其余服务容忍故障直到运行时用到 Redis），降级行为不一致。
- **建议**：SSE 监听容器启动失败改为延迟重试/告警，或与全局降级开关联动。

### ENV-01/02/03 `application-cloud.yml` 三件套凭据全部失效（P1 · 环境）
| 问题 | 证据 | 影响 |
|---|---|---|
| 云 MySQL 拒绝 root@本机公网 IP | `Access denied for user 'root'@'183.216.4.40' (using password: YES)`（Error 1045） | Flyway 无法连接，content-service 启动失败 |
| 云 Nacos 拒绝 nacos 用户 | 注册返回 `ErrCode:403, ErrMsg:user not found!`；其 `/nacos/v3/auth/user/login` 端点 404（版本不匹配） | 所有服务注册失败，网关 `lb://` 全部 503 |
| 云 Redis 密码被拒 | `WRONGPASS invalid username-password pair or user is disabled` | 限流共享/JWT 即时吊销/SSE 广播不可用 |

- **分析**：凭据与服务端现状不一致（可能已轮换），或服务端 ACL 未放开本机出口 IP；本地旧 Nacos（今日 15:00–15:21 的 derby/access 日志）也曾出现 login 持续 500，说明该问题今天已实际发生过。
- **建议**：核对 175.24.132.52 上 MySQL 账号 ACL、Nacos 用户与版本、Redis 密码后同步 `application-cloud.yml`；**同时注意该文件已将云密码明文入库（源码可见）**，建议改走环境变量注入。

### OBS-01 进程内降级模式下登出吊销不跨服务传播（P2 · 安全相关观察）
- **现象**：登出后（identity 返回 204），同一 accessToken 访问 identity 得 401，但访问 content 的收藏接口仍 200——吊销表只存在于 identity 进程内存中。
- **性质**：`STELLAR_REDIS_ENABLED=false` 降级模式的预期局限（无共享存储），非代码缺陷；但该模式下「登出后 token 在其他服务仍可用至 30 分钟 TTL 过期」值得在文档中明示。

### OBS-02 私信接口读/写风格不一致（P3 · API 设计）
- `GET /api/conversations/{id}/messages` 返回 405——该路径实际是 **POST 发送消息**；读取历史走 `GET /api/conversations/{id}`（响应含 messages）。读操作用 POST 与会话列表的 GET 风格不一致，易误用（本次冒烟即先踩中 405）。

### OBS-03 「先审后发」公告与实际行为不符（P3 · 文档/功能一致性，待核实）
- 置顶公告（2026-11-10）宣称「新注册用户的内容会先进入审核队列」，但本次新注册账号（smoke_tester_a/b）发帖/提问均**直接 PUBLISHED**。可能该功能开关当前关闭，或公告过期，建议核实。

### 测试脚本伪影（非项目缺陷）
- Git Bash 控制台 GBK 编码导致 `curl -d '中文JSON'` 产生 400「请求体格式错误」；改用 UTF-8 文件体后中文全链路正常（用例 C2c）。服务端行为正确。

---

## 5. 遗留风险与建议（仅建议，未实施）

1. **通知链路**（BUG-01）建议优先修复，并补充端到端集成测试覆盖「互动 → 通知」。
2. **cloud profile 可用性**（ENV-01/02/03）：先在服务器侧核对账号/ACL/版本，再决定是否恢复 `application-cloud.yml` 中的默认值；凭据管理建议走环境变量/配置中心，避免明文入库。
3. **降级语义统一**（BUG-02/OBS-01）：明确 `stellar.redis.enabled` 三态语义（共享/降级/自动降级），并在降级模式下明确吊销传播的边界。
4. **API 一致性**（OBS-02）：私信读取接口回归 GET 语义，或补充明确的 API 文档说明。
5. **可复现构建**：工程无 Maven wrapper（mvnw），建议补充以固定构建工具链版本。
6. **复测建议**：云中间件凭据修复后，用同一套用例在 `dev,cloud` 配置下复测（重点：N2 通知、I8c 吊销传播、Sentinel 流控）。

---

## 附录 A：服务启动方式（实际生效）

```bash
# 本地 Nacos（standalone、auth off）
java -Xms512m -Xmx512m -Dnacos.standalone=true -Dnacos.home="D:/nacos" \
  -jar "D:/nacos/target/nacos-server.jar" --spring.config.additional-location=file:D:/nacos/conf/

# 5 个业务服务（示例 content，其余同构，工作目录均为 smoke-test-2026-11-21/）
SPRING_PROFILES_ACTIVE=dev,cloud \
NACOS_ADDR=127.0.0.1:8848 NACOS_USERNAME= NACOS_PASSWORD= \
STELLAR_REDIS_ENABLED=false \
STELLAR_DB_URL="jdbc:mysql://127.0.0.1:3306/stellarloft?useUnicode=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true&createDatabaseIfNotExist=true" \
STELLAR_DB_USERNAME=root STELLAR_DB_PASSWORD=123456 \
java -jar backend/services/content-service/target/content-service-0.2.0-SNAPSHOT-exec.jar

# gateway 同上（无 DB/Redis 参数），jar 为 backend/gateway/target/gateway-0.2.0-SNAPSHOT.jar
```

## 附录 B：测试产物
- 运行日志：`smoke-test-2026-11-21/logs/{content,identity,mail,notification,governance,gateway,nacos}.log`
- 用例明细：[smoke-test-2026-11-21/cases.md](smoke-test-2026-11-21/cases.md)
- OpenAPI 快照：`smoke-test-2026-11-21/{identity,content,notif,gov,mail}-openapi.json`
- 上传落盘：`smoke-test-2026-11-21/uploads/`；邮件落盘：`smoke-test-2026-11-21/mail-outbox/`

## 附录 C：测试账号与遗留数据（本地 stellarloft 库，保留未清理）
| 账号 | ID | 说明 |
|---|---|---|
| smoke_tester_a | 2124130870995992577 | 发帖/提问/评论回复/点赞/关注方 |
| smoke_tester_b | 2124131160503631874 | 评论/点赞/收藏/回答/举报/私信方 |

遗留数据：帖子 2（标题含 `[SMOKE]`）、问题 1 + 回答 1（已采纳）、评论 2（含 1 条楼中楼）、举报 1（PENDING）、会话 1 + 私信 1、关注关系 1、标签 `smoke-test`、上传图片 1、已投递测试邮件 1。

---
*报告生成：ZCode 自动化冒烟 · 2026-11-21。测试过程未修改任何项目文件；发现的所有问题均如实记录如上。*
