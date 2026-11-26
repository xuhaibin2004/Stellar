# StellarLoft 缺陷修复回归复测报告（v2）

| 项 | 内容 |
|---|---|
| 前置报告 | [smoke-test-report-2026-11-21.md](smoke-test-report-2026-11-21.md)（冒烟发现 BUG-01/02、ENV-01/02/03、OBS-01/02/03） |
| 复测日期 | 2026-11-21 22:23 – 22:32 |
| 修复内容 | 冒烟发现的全部缺陷与环境问题（详见 §1），共 7 项修复 + 1 项附带清理 |
| 被测构建 | 修复后 `mvn -B verify`：**BUILD SUCCESS，400 用例 / 0 失败 / 0 错误**（原 386 + 新增 14） |
| 复测拓扑 | 本机 6 服务 + **全云中间件**（MySQL/Redis/Nacos @ 175.24.132.52，凭据经环境变量 `MiddlewarePassword` 注入） |
| 结论 | **复测通过**：7 项修复全部验证有效，46+ 回归用例零回归，6 服务日志零 ERROR |
| 明细记录 | [smoke-test-2026-11-21/retest-cases.md](smoke-test-2026-11-21/retest-cases.md) |

---

## 1. 修复清单与验证结果

| 编号 | 修复内容 | 实现方式 | 复测验证 |
|---|---|---|---|
| **BUG-01**（P1 互动零通知） | 打通事件 → 通知链路 | 信封转发模式：common-api 新增 `NotificationEventEnvelope`/`NotificationEventTypes`（18 类事件映射）；notification 新增 `POST /internal/notification-events`（`InternalNotificationEventController`，事务内重发布，复用既有 18 个监听器/偏好/去重/邮件/SSE 全链路）；content（12 类事件）/ identity（关注+徽章）/ governance（审核/处置/举报/处罚）各自新增 `@Async + AFTER_COMMIT` 转发器 + Feign 客户端（fail-open，模仿 `AccountMailClient` 样板） | ✅ **A 收到 7 条通知**（评论/点赞/收藏/采纳 + 3 徽章联动）、B 收到 3 条（关注/回答/徽章），actor 与中文文案快照全部正确 |
| **BUG-02**（P2 Redis 故障拖垮 notification） | SSE 广播容错 | `RedisSsePushPublisher.publish` 失败 → 节流 WARN + 回退本机直投；订阅容器改由 `ResilientSseBroadcastManager`（SmartLifecycle）弹性托管：启动失败不抛出、30s 周期重试、恢复后自动接管 | ✅ Redis 不可达配置下 notification **正常启动注册**（修复前直接崩溃），日志出现预期降级说明 |
| **ENV-01/02/03**（P1 云凭据失效） | 密码出库 | 6 个 `application-cloud.yml` 默认值 `${STELLAR_DB_PASSWORD:@Xu…}` → `${STELLAR_DB_PASSWORD:${MiddlewarePassword:}}`（Redis/Nacos 同理，gateway 4 处）；README 明文移除；全仓（含 target）扫描无残留 | ✅ 以 `MiddlewarePassword` 环境变量：云 MySQL 认证通过 + Flyway V1–V27 迁移全新库成功、云 Nacos 注册成功（原 403 user not found 消失）、云 Redis 连接成功（原 WRONGPASS 消失） |
| **OBS-01**（P2 降级模式吊销不跨服务） | 文档明示 + Redis 模式恢复 | README「Redis 的用途与降级」新增降级模式已知限制（吊销不跨服务传播、限流/计数单机化）；本次复测 Redis 为共享模式 | ✅ 登出后同 token：identity 401 **且 content 401**（冒烟时为 200）——共享吊销传播生效 |
| **OBS-02**（P3 私信读接口 405 困惑） | 补 GET 别名 | `ConversationController` 新增 `GET /api/conversations/{id}/messages`（与会话详情同参同返回）；POST 发送保留 | ✅ GET 200（含消息）、POST 201 正常 |
| **OBS-03**（P3 公告与行为不符） | 修正公告文案（数据修正） | 本地库 `t_announcement` id=2119860075104894978 的 summary/content_md 更正为「功能已具备、默认关闭（`STELLAR_REVIEW_ENABLED=true` 可启用）、当前即时发布」（UPDATE 1 行，未改任何代码行为） | ✅ 本地库已更新；云端为全新库无旧公告 |
| **建议项：mvnw** | Maven Wrapper | `mvn -N wrapper:wrapper`（3.9.11），README 构建节补充用法 | ✅ mvnw/mvnw.cmd/.mvn 已生成 |
| 附带清理 | identity 事件类归一 | 删除 identity 内与 common-api **同 FQCN 重复**的 `UserFollowedEvent`/`BadgeAwardedEvent` 本地副本（类路径遮蔽隐患），`FollowServiceImpl`/`BadgeServiceImpl` 导入自动解析到 common-api | ✅ 构建通过，行为不变 |

## 2. 回归复测结果（修复未破坏既有功能）

- **身份/内容/私信/治理/邮件全链路**：注册登录、中文发帖、评论、点赞、收藏、提问/回答/采纳、搜索（高亮+计数）、推荐流、标签、上传 PNG + 静态回读、私信收发与未读、举报、后台权限 403、邮件 FILE 落盘 —— **全部通过**
- **安全语义保持**：防枚举（错误密码 vs 不存在账号同码同文案 10002，时延 358/288ms）、无 token/伪造 token 401、登录限流 IP×账号 5 次/1min 精确触发 429 code30002 —— **全部通过**
- **新单元测试**：三方转发器（信封映射 + fail-open）、notification 分发器（反序列化重发布 + 未知类型/非法载荷不抛）、publisher 本机回退 —— 14 个用例随构建全绿
- **日志**：复测全程 6 服务零 ERROR
- 用例统计：复测执行 **30 组（46+ 断言点）全部通过**，0 失败

## 3. 遗留事项（不阻塞，建议后续跟进）

1. **云端库为全新库**：无历史社区数据，公告列表为空；若需将本地开发数据迁至云端，另行导数（本次未做）。
2. **通知历史数据**：本地库中冒烟时代产生的互动没有补发通知（修复只对增量事件生效），符合预期。
3. **`MiddlewarePassword` 部署语义**：云上部署机需注入该用户级环境变量（或用 `STELLAR_DB_PASSWORD`/`REDIS_PASSWORD`/`NACOS_PASSWORD` 分别覆盖）；README 已注明。
4. **SSE 推送自动化断言**：`GET /api/notifications/stream` 为长连接，本次未做自动化验证；其容错路径已由 F2 修复与单元测试覆盖。
5. **测试数据**：复测数据（r2 账号、[SMOKE-R2] 内容、举报、私信、通知）保留在云端库备查，未清理。

## 4. 产物

- 修复代码：common-api 2 个新类；notification/internal 端点 + 弹性广播管理器；content/identity/governance 各 1 组转发器（client/listener/config）；5 个新测试类（14 用例）
- 修改：`SseBroadcastConfiguration`、`RedisSsePushPublisher`、`ConversationController`、6 个 `application-cloud.yml`、`backend/README.md`、identity 删除 2 个重复事件类
- 构建：`mvn -B verify` BUILD SUCCESS（400 用例全绿）；日志 `smoke-test-2026-11-21/build-retest.log`
- 复测明细：[smoke-test-2026-11-21/retest-cases.md](smoke-test-2026-11-21/retest-cases.md)
- 服务运行日志：`smoke-test-2026-11-21/logs/*.log`

---
*复测执行：ZCode · 2026-11-21。修复过程中所有云凭据仅经环境变量注入，未出现在任何代码、日志或报告中。*
