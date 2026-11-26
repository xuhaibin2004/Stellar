# StellarLoft 缺陷修复回归复测 — 用例执行记录

- 复测日期：2026-11-21（22:23–22:32）
- 被测构建：修复后重新 `mvn -B verify` 构建的 jar（构建 400 用例全绿，见下）
- 复测拓扑：本机 6 服务 + **全云中间件**（MySQL 175.24.132.52:3306/stellarloft 全新库、Redis 175.24.132.52:6379、Nacos 175.24.132.52:8848），凭据经环境变量 `MiddlewarePassword` 注入，源码无明文密码
- 复测账号：smoke_tester_r2a（id 2124147685725904897）/ smoke_tester_r2b（id 2124147687034527745），数据保留未清理

## 0. 修复实施与构建验证

| 项 | 状态 |
|---|---|
| F1 通知链路（信封转发 + internal 端点 + 三方转发器） | ✅ 已实现 |
| F1 附带：identity 本地/ common-api 重复事件类归一（删除 2 个本地副本） | ✅ 已实现 |
| F2 SSE 广播容错（publisher 本机直投回退 + ResilientSseBroadcastManager 弹性托管） | ✅ 已实现 |
| F3 密码出库（6 个 application-cloud.yml 改引 `${MiddlewarePassword}` 嵌套默认值 + README） | ✅ 已实现 |
| F4 README 降级模式限制说明 | ✅ 已实现 |
| F5 `GET /api/conversations/{id}/messages` 读别名 | ✅ 已实现 |
| F6 公告文案修正（本地库 t_announcement id=2119860075104894978，UPDATE 1 行） | ✅ 已实现 |
| F7 Maven Wrapper（mvnw 3.9.11 + .mvn/wrapper） | ✅ 已生成 |
| 单元测试新增：转发器×3（2/4/2 用例）+ 分发器（4）+ publisher 回退（2） | ✅ 14 个新用例 |
| `mvn -B verify` 全量构建 | ✅ **BUILD SUCCESS，400 用例 / 0 失败 / 0 错误**（原 386 + 新 14） |
| 全仓（含 target）明文密码残留扫描 | ✅ 无残留 |

## 1. 云环境接入验证（ENV-01/02/03 修复验证）

| # | 验证点 | 结果 |
|---|---|---|
| E1 | 云 MySQL 认证（JDBC 探测，MySQL 8.4.10） | ✅ Access denied 消失 |
| E2 | Flyway V1–V27 迁移全新云端库 stellarloft（含板块种子） | ✅ 迁移成功 |
| E3 | 云 Nacos 注册（原 403 user not found） | ✅ register finished |
| E4 | 云 Redis 连接（原 WRONGPASS；RedisStartupCheck） | ✅ `Redis 已连接: 175.24.132.52:6379/db0` |
| E5 | 6 服务 + 网关全部启动并注册（content 48.8s / gateway 7.7s） | ✅ 6/6 |
| E6 | 网关路由探活 /api/boards → 200 | ✅ |

## 2. BUG-02 专项验证

| # | 场景 | 结果 |
|---|---|---|
| B1 | `STELLAR_REDIS_ENABLED=true` + 故意不可达 Redis（127.0.0.1:6399）启动 notification | ✅ **正常启动并注册**（10.3s，修复前同样配置直接崩溃） |
| B2 | 启动日志出现降级说明 | ✅ `Redis 不可用...限流 / JWT 吊销 / SSE 广播将逐次降级为单机实现` |

## 3. BUG-01 核心验证（通知链路端到端）

| # | 动作 | A/B 收到的通知（type / actor / 文案） |
|---|---|---|
| N1 | B 评论 A 的帖子 | ✅ A：COMMENT_POST / smoke_tester_r2b / 「评论了你的帖子《[SMOKE-R2] 冒烟复测中文帖子》」 |
| N2 | B 点赞 A 的帖子 | ✅ A：LIKE_POST |
| N3 | B 收藏 A 的帖子 | ✅ A：FAVORITE_POST |
| N4 | A 回答 B 的提问 | ✅ B：ANSWER_QUESTION |
| N5 | B 采纳 A 的回答 | ✅ A：ACCEPT_ANSWER |
| N6 | A 关注 B | ✅ B：FOLLOW_USER / 「smoke_tester_r2a 关注了你」 |
| N7 | 联动徽章 | ✅ A 收到 3 条 BADGE_EARNED、B 收到 1 条 BADGE_EARNED（徽章链路同步打通） |
| N8 | 去重/偏好/自触发抑制 | ✅ 沿用既有 persist 语义（点赞等去重型通知由单测覆盖） |

A 通知列表：total=7, unread=7（评论/点赞/收藏/采纳 + 3 徽章）；B 通知列表：total=3（关注/回答/徽章）。**通知链路从「零通知」修复为全类型可达。**

## 4. 全量回归（修复无回归破坏）

| 模块 | 用例 | 结果 |
|---|---|---|
| 身份 | 注册×2 / 登录 / 关注 | ✅ |
| 内容 | 板块 / 中文发帖 / 详情浏览 / 评论 / 点赞 / 收藏 / 提问回答采纳 / 搜索（高亮）/ 推荐流 / 标签 / 上传 PNG+静态回读 | ✅ |
| 私信 | B→A 私信 201 / 会话列表 / 未读数=2 | ✅ |
| 治理 | 公告列表（云端全新库为空列表 200，符合预期）/ 举报 201 PENDING / 后台 403 | ✅ |
| 邮件 | /api/emails/test 入队 + 30s 周期后 .eml 落盘 | ✅ |
| 负面 | 错误密码 401 code10002（T 358ms）/ 不存在用户同码同文案（T 288ms，防枚举保持）/ 无 token 401 / 伪造 token 401 | ✅ |
| 限流 | IP×账号 5 次/1min：本会话已消耗 1 次配额，累计第 5 次 429 code30002 | ✅ 精确生效 |

## 5. OBS-01 / OBS-02 修复验证

| # | 验证点 | 结果 |
|---|---|---|
| O1a | 登出前 content 收藏接口 200 | ✅ |
| O1b | 登出 204 → 同 token 访问 identity 401 | ✅ |
| O1c | 同 token 访问 content（共享 Redis 吊销） | ✅ **401**（冒烟时 OBS-01 为 200，Redis 模式下跨服务吊销传播生效） |
| O2 | `GET /api/conversations/{id}/messages`（新增） | ✅ 200，返回会话 + 消息 |
| O2b | `POST /api/conversations/{id}/messages`（发送） | ✅ 201 保留 |

## 6. 复测期日志

6 个服务日志全程 **零 ERROR**（除 BUG-02 专项实例的预期 WARN 降级说明）。

## 7. 遗留说明

- 云端 stellarloft 为全新库（首次 Flyway 迁移建库），无历史社区数据；公告列表为空（旧公告仅存于本地库，其文案已在本地库修正）。
- 复测数据（r2 账号、帖子、举报、私信、通知等）写入云端库并保留，标题/内容均带 [SMOKE-R2] 或 smoke r2 标记。
- SSE 推送（GET /api/notifications/stream）为长连接接口，冒烟未做自动化断言；其广播链路由 F2 的回退/弹性逻辑与既有单测覆盖。
