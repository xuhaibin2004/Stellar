# StellarLoft 冒烟测试 — 用例执行记录

- 测试日期：2026-11-21（21:05–21:30）
- 被测版本：stellarloft-backend 0.2.0-SNAPSHOT（target 下 2026-11-21 15:22–15:24 构建的 exec jar）
- 测试方式：API 级黑盒冒烟，经网关 `http://127.0.0.1:8080`（curl）
- 原则：问题只记录不修改
- 中间件实际拓扑（因云凭据失效回退，见 ENV-01~03）：本地 MySQL 127.0.0.1:3306/stellarloft + 本地 Nacos 127.0.0.1:8848（standalone、auth off）+ 进程内缓存（STELLAR_REDIS_ENABLED=false）

## Phase 0 环境预检

| # | 检查项 | 结果 |
|---|---|---|
| P0-1 | Java 版本 | ✅ Java 24.0.1（jar 目标 17，可运行） |
| P0-2 | 云 MySQL 175.24.132.52:3306 TCP | ✅ 可达（但认证被拒，见 ENV-01） |
| P0-3 | 云 Redis 175.24.132.52:6379 TCP | ✅ 可达（但密码被拒，见 ENV-03） |
| P0-4 | 云 Nacos 175.24.132.52:8848 TCP | ✅ 可达（但注册 403，见 ENV-02） |
| P0-5 | 本机端口 8080/8090–8094 | ✅ 全部空闲 |
| P0-6 | 邮件 FILE 落盘目录 | ✅ `./mail-outbox`（cwd 相对），投递间隔 30s |

## 环境问题登记（ENV）

### ENV-01 云 MySQL 认证被拒（P1，环境）
- 现象：content-service 以 `dev,cloud` 启动时 Flyway 失败
- 错误：`Access denied for user 'root'@'183.216.4.40' (using password: YES)`（MySQL 1045）
- 处置：数据库回退本地 MySQL（dev 内置默认值，`createDatabaseIfNotExist=true`）

### ENV-02 云 Nacos 注册 403（P1，环境）
- 现象：服务启动到 Nacos 注册阶段失败
- 错误：`ErrCode:403, ErrMsg:user not found!`（serverAddr=175.24.132.52:8848, username=nacos）
- 佐证：`POST /nacos/v3/auth/user/login` 在云 Nacos 上返回 404（版本/端点不匹配），本地旧 Nacos（今日 15:00–15:21）该端点持续 500
- 处置：启动本地 Nacos standalone（`D:\nacos`，auth disabled），`NACOS_ADDR=127.0.0.1:8848`
- 备注：手动 `java -jar` 启动须加 `--spring.config.additional-location=file:D:/nacos/conf/`，否则报 `errCode:50002 Empty identity`（启动方式问题，非项目缺陷）

### ENV-03 云 Redis 密码被拒（P1，环境）
- 现象：notification-service 启动时 SSE 监听容器连 Redis 失败（见 BUG-02）
- 错误：`WRONGPASS invalid username-password pair or user is disabled`（175.24.132.52:6379）
- 处置：全部服务 `STELLAR_REDIS_ENABLED=false`，走项目内置进程内降级实现

### BUG-02 notification-service 在 Redis 不可达时启动失败（P2，代码/健壮性）
- 现象：`dev,cloud`（Redis 指向云）下 notification 启动即崩溃，其余 5 服务均能启动
- 栈顶：`Failed to start bean 'ssePushListenerContainer'` → `RedisConnectionFailureException` → `WRONGPASS`
- 分析：SSE 广播依赖 Redis pub/sub，启动期硬失败；而 README 宣称 Redis 可降级——降级仅在显式 `stellar.redis.enabled=false` 时生效，Redis 不可达时无自动降级，且仅 notification 一个服务被拖死，行为不一致
- 处置：以 `STELLAR_REDIS_ENABLED=false` 重启后正常（未修改代码）

## Phase 1 服务启动记录（最终状态）

| 服务 | 端口 | 启动 | Nacos 注册 | 备注 |
|---|---|---|---|---|
| content | 8090 | ✅ 21:18 | ✅ | Flyway 校验 27 个迁移，schema v27 |
| identity | 8094 | ✅ 21:18 | ✅ | |
| mail | 8091 | ✅ 21:18 | ✅ | 23.1s 启动 |
| notification | 8092 | ✅ 21:18 | ✅ | 首次启动失败（BUG-02），降级模式重启后正常 |
| governance | 8093 | ✅ 21:18 | ✅ | |
| gateway | 8080 | ✅ 21:19 | — | Netty + Sentinel 就绪 |

## Phase 2 用例明细（均经网关 8080）

### 基础连通
| # | 用例 | 结果 |
|---|---|---|
| B1 | 5 个服务 `/v3/api-docs` 直连探活 | ✅ 全部 200 |
| B2 | 网关路由矩阵：/api/boards→content、/api/users/me→identity、/api/notifications→notification、/api/announcements→governance、/api/emails/preferences→mail | ✅ 全部 200 |
| B3 | 网关静态路由 /uploads/** 回读上传文件 | ✅ 200 image/png |

### 身份 identity
| # | 用例 | 结果 |
|---|---|---|
| I1 | 注册 smoke_tester_a | ✅ 201，返回雪花 ID |
| I2 | 登录（accessToken 30min + refreshToken） | ✅ 200 |
| I3 | GET /api/users/me（JWT 生效，资料完整） | ✅ 200 |
| I4 | 刷新令牌 | ✅ 200，轮换出新令牌对 |
| I4b | 旧 refreshToken 重放 | ✅ 正确拒绝（code 10003，401）——单次轮换生效 |
| I5a | 错误密码登录 | ✅ 401 code 10002「账号或密码错误」 |
| I5b | 不存在的用户登录 | ✅ 与 I5a 完全一致的错误码/文案（防枚举 ✅），耗时 87/97ms 接近（哑 BCrypt 抹平时延 ✅） |
| I6 | 无 token 访问受保护接口 | ✅ 401 code 10003 |
| I7 | 伪造签名 token | ✅ 401 code 10003 |
| I8a | POST /api/auth/logout 不带 body | ✅ 400（契约要求 refreshToken） |
| I8a2 | 带 refreshToken 登出 | ✅ 204 |
| I8b | 已吊销 accessToken 访问 identity | ✅ 401 |
| I8c | 已吊销 accessToken 访问 content（收藏接口） | ⚠️ 200 —— OBS-01（降级模式吊销不跨服务传播） |
| I8d | 已登出 refreshToken 重放 | ✅ 401 code 10003 |
| I9a | A 关注 B | ✅ 200 followerCount=1 |
| I9b | B 粉丝列表 | ✅ 200 |
| I9c | 排行榜（声望） | ✅ 200 |
| I9d | 徽章定义列表 | ✅ 200 |

### 内容 content
| # | 用例 | 结果 |
|---|---|---|
| C1 | 板块列表 | ✅ 200（5 个板块，含既有数据） |
| C2a | 中文标题/正文发帖（curl -d 内联） | ❌ 400「请求体格式错误」——测试脚本伪影（Windows 控制台 GBK 编码），见 N-1 |
| C2b | UTF-8 文件体中文发帖（printf 转义误用产生真实换行） | ❌ 400——测试脚本伪影（JSON 非法），见 N-1 |
| C2c | python 生成 UTF-8 JSON 发帖 | ✅ 201，中文标题/正文/摘要/标签全部正确 |
| C2d | ASCII 英文发帖（publish=true） | ✅ 201 直接 PUBLISHED，标签自动创建 |
| C3 | 帖子详情+浏览计数 | ✅ 200，viewCount=1 |
| C4 | B 评论 A 帖子 | ✅ 201 |
| C4b/c | 楼中楼（parentId）+ 楼中楼列表 | ✅ 201/200，replyToUser 正确 |
| C5a | 评论点赞（upvote） | ✅ 200 myVote=UP score=1 |
| C5b | 帖子点赞 | ✅ 200 likeCount=1 |
| C5c | A 给自己帖子点赞 | ✅ 400「不能给自己的帖子点赞」（业务规则 ✅） |
| C6a | B 收藏 A 帖子 | ✅ 200 favoriteCount=1 |
| C6b | B 收藏列表（网关 favorites 专用路由） | ✅ 200（路由优先级验证 ✅） |
| C7a | A 提问（board 2） | ✅ 201 |
| C7b | B 回答 | ✅ 201 |
| C7c | A 采纳 B 回答 | ✅ 200 |
| C8 | 全局搜索 q=smoke | ✅ 200（计数+标题/摘要高亮） |
| C9 | 推荐流 | ✅ 200 |
| C10 | 标签列表 | ✅ 200 |
| C11 | 上传 1×1 PNG | ✅ 200，返回 /uploads/...，静态回读 200 |

### 通知 notification
| # | 用例 | 结果 |
|---|---|---|
| N1a | B→A 发起私信 | ✅ 201，返回会话+消息 |
| N1b | A 会话列表（未读 1、对方资料、预览） | ✅ 200 |
| N1c | 读历史消息走 GET /api/conversations/{id} | ✅ 200 含 messages |
| N1c-alt | GET /api/conversations/{id}/messages | ❌ 405（该端点仅 POST=发送消息）——见 OBS-02 |
| N1d | 未读消息数 | ✅ 200 count=1 |
| N2 | A 的通知列表（B 已评论/点赞/收藏/回答/采纳） | ❌ **空列表 total=0** —— BUG-01 |
| N3a | 通知偏好查询 | ✅ 200（comment/interaction/qa 等开关默认 true，更凸显 BUG-01） |
| N3b | 摘要订阅设置 | ✅ 200 |
| N3c | 全部已读 | ✅ 200 |
| N3d | 未读通知数 | ✅ 200 |

### 治理 governance
| # | 用例 | 结果 |
|---|---|---|
| G1 | 公告列表 | ✅ 200（置顶 IMPORTANT 公告） |
| G2 | B 举报 A 帖子 | ✅ 201 PENDING |
| G3 | 普通用户访问 /api/admin/reports | ✅ 403 code 10004「无权限」 |

### 邮件 mail
| # | 用例 | 结果 |
|---|---|---|
| M1a | POST /api/emails/test | ✅ 200 queued=true，入队日志 outboxId |
| M1b | 30s 投递周期后 outbox 落盘 | ✅ .eml 写入，日志 sent=1 failed=0（初次 2s 检查为空系周期未到） |
| M1c | .eml 内容完整性 | ✅ 收件人/UTF-8 主题/MIME 结构正常 |
| M2 | 邮件偏好查询 | ✅ 200（digestEnabled 默认 true、免打扰 22:00-08:00） |

### 网关/安全
| # | 用例 | 结果 |
|---|---|---|
| X1 | 登录限流：连续 7 次错误密码 | ✅ 第 1–5 次 401，第 6–7 次 429 code 30002（IP×账号 5 次/1min 精确生效） |
| X2 | Sentinel/网关流控 | 未触发（按计划避免误触发，未覆盖） |

## 测试脚本伪影备注（非项目缺陷）
- N-1：Git Bash 下 `curl -d '中文JSON'` 受控制台编码影响、`printf` 转义层级误用会产生非法 JSON，服务端正确返回 400；改用 UTF-8 文件体后中文内容一切正常。冒烟中以 C2c 为准。

## 测试账号（写入本地 stellarloft 库，保留未清理）
| 账号 | ID | 密码 | 说明 |
|---|---|---|---|
| smoke_tester_a | 2124130870995992577 | SmokeTest123 | 发帖/提问/评论回复/点赞/关注方 |
| smoke_tester_b | 2124131160503631874 | SmokeTest123 | 评论/点赞/收藏/回答/举报/私信方 |

遗留测试数据：2 个账号、2 帖（1 英文 1 中文，标题 [SMOKE]）、1 问题+1 回答（已采纳）、2 评论（1 楼中楼）、1 举报（PENDING）、1 会话+1 私信、1 条关注关系、1 个已投递测试邮件、1 张上传图片、1 个标签 smoke-test。
