package com.stellarloft.governance.controller;

import com.stellarloft.governance.StellarGovernanceApplication;
import com.stellarloft.security.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 申诉接口的<b>真实过滤链</b>集成测试（MockMvc + 全量 SecurityFilterChain）。
 *
 * <p>红线：封禁申诉入口与进度查询必须匿名可达（被封禁用户拿不到 JWT），
 * 而 {@code /api/appeals/**} 其余端点必须登录、{@code /api/admin/appeals/**} 必须 MODERATOR/ADMIN。
 * 顺序写反（把 permitAll 放在 authenticated 之后）时本类会立刻失败。
 *
 * <p>匿名端点用「空请求体 → 400 校验失败」来证明「请求已通过安全链、进到了 Controller」——
 * 直接断言 200 会真的去调 identity 的凭证核验，切片测试里没有那个服务。
 */
@SpringBootTest(
        classes = StellarGovernanceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
@AutoConfigureMockMvc(addFilters = true)
class AppealControllerSecurityTest {

    @DynamicPropertySource
    static void datasourceUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:appeal_security_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    }

    private static final long USER_ID = 42L;
    private static final long OTHER_USER_ID = 999L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @BeforeEach
    void createSchema() {
        jdbc.execute("DROP TABLE IF EXISTS t_appeal");
        // V55 的最小同名列集（本测试只验证过滤链与 404 语义，迁移语法由 AppealMapperTest 验证）
        jdbc.execute("CREATE TABLE t_appeal ("
                + "id BIGINT NOT NULL PRIMARY KEY,"
                + "applicant_id BIGINT NOT NULL,"
                + "appeal_type VARCHAR(24) NOT NULL,"
                + "target_type VARCHAR(16) NOT NULL,"
                + "target_id BIGINT NOT NULL,"
                + "context_id BIGINT NULL,"
                + "target_title VARCHAR(200) NULL,"
                + "origin_log_id BIGINT NULL,"
                + "origin_operator_id BIGINT NULL,"
                + "origin_reason VARCHAR(255) NULL,"
                + "reason VARCHAR(1000) NOT NULL,"
                + "evidence_urls TEXT NULL,"
                + "status VARCHAR(16) NOT NULL DEFAULT 'PENDING',"
                + "pending_guard BIGINT NULL,"
                + "handled_by BIGINT NULL,"
                + "handled_at DATETIME NULL,"
                + "handle_note VARCHAR(255) NULL,"
                + "restoration_status VARCHAR(24) NULL,"
                + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "CONSTRAINT uk_appeal_active_guard UNIQUE "
                + "(applicant_id, appeal_type, target_type, target_id, pending_guard))");
    }

    private String token(long userId, String role) {
        return jwtTokenProvider.createAccessToken(userId, role);
    }

    /** ① 封禁申诉入口匿名可达：安全链放行，请求体校验失败（400/10001）而不是 401 */
    @Test
    void banAppealEntryIsReachableAnonymously() throws Exception {
        mockMvc.perform(post("/api/appeals/ban")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    /** ① 封禁申诉进度查询匿名可达 */
    @Test
    void banAppealStatusIsReachableAnonymously() throws Exception {
        mockMvc.perform(post("/api/appeals/ban/status")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    /** ② 登录态提交入口未登录 → 401 */
    @Test
    void createAppealRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/appeals")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
    }

    /** ② 我的申诉未登录 → 401 */
    @Test
    void myAppealsRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/appeals/mine"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
    }

    /** ③ 后台申诉队列：普通用户 403 */
    @Test
    void adminAppealsRejectsPlainUser() throws Exception {
        mockMvc.perform(get("/api/admin/appeals")
                        .header("Authorization", "Bearer " + token(USER_ID, "USER")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(10004));
    }

    /** ③ 后台申诉角标：MODERATOR 放行（真实走到 Service，返回 0 计数） */
    @Test
    void adminAppealCountsAllowsModerator() throws Exception {
        mockMvc.perform(get("/api/admin/appeals/counts")
                        .header("Authorization", "Bearer " + token(USER_ID, "MODERATOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0));
    }

    /** ④ 详情非本人 → 404（不区分「不存在」与「不是你的」，防 ID 遍历） */
    @Test
    void appealDetailOfAnotherUserIsNotFound() throws Exception {
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                + "status, pending_guard) VALUES (1, ?, 'CONTENT_HIDE', 'POST', 777, "
                + "'这是足够长的申诉理由文字', 'PENDING', 1)", OTHER_USER_ID);

        mockMvc.perform(get("/api/appeals/1")
                        .header("Authorization", "Bearer " + token(USER_ID, "USER")))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(20004));
    }

    /** ④ 本人详情 → 200 */
    @Test
    void ownAppealDetailIsReturned() throws Exception {
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                + "status, pending_guard) VALUES (2, ?, 'CONTENT_HIDE', 'POST', 777, "
                + "'这是足够长的申诉理由文字', 'PENDING', 1)", USER_ID);

        mockMvc.perform(get("/api/appeals/2")
                        .header("Authorization", "Bearer " + token(USER_ID, "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.status").value("PENDING"))
                .andExpect(jsonPath("$.data.appealType").value("CONTENT_HIDE"))
                // 全局 Jackson 配置把 Long 序列化为字符串（雪花 ID 超 JS 安全整数范围）：
                // id 必须是字符串 "2" 而不是数字 2
                .andExpect(jsonPath("$.data.id").value("2"))
                .andExpect(jsonPath("$.data.id").isString());
    }

    /** ⑤ 登录态提交申诉：请求体校验失败 → 400/10001（已通过安全链，Controller 层参数校验拦截） */
    @Test
    void createAppealRejectsEmptyBodyWithValidationError() throws Exception {
        mockMvc.perform(post("/api/appeals")
                        .header("Authorization", "Bearer " + token(USER_ID, "USER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    /** ⑤ 撤回申诉：非法 ID（非正数）在到达 Service 之前被 @Positive 拦成 400 */
    @Test
    void withdrawRejectsNonPositiveId() throws Exception {
        mockMvc.perform(post("/api/appeals/0/withdraw")
                        .header("Authorization", "Bearer " + token(USER_ID, "USER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));

        mockMvc.perform(post("/api/appeals/-1/withdraw")
                        .header("Authorization", "Bearer " + token(USER_ID, "USER")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    /** ⑤ 后台审理申诉：MODERATOR 放行安全链后，请求体校验失败（decision 必填）仍是 400/10001 */
    @Test
    void adminResolveRejectsEmptyBodyWithValidationError() throws Exception {
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                + "status, pending_guard) VALUES (3, ?, 'CONTENT_HIDE', 'POST', 777, "
                + "'这是足够长的申诉理由文字', 'PENDING', 1)", OTHER_USER_ID);

        mockMvc.perform(post("/api/admin/appeals/3/resolve")
                        .header("Authorization", "Bearer " + token(USER_ID, "MODERATOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    /** ⑤ 后台审理申诉：非法 ID（非正数）同样在 Controller 层被拦，不会落到 Service */
    @Test
    void adminResolveRejectsNonPositiveId() throws Exception {
        mockMvc.perform(post("/api/admin/appeals/0/resolve")
                        .header("Authorization", "Bearer " + token(USER_ID, "MODERATOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    /**
     * ⑥ 查询参数大小写归一化（我的申诉）：前端传 {@code status=pending} / {@code appealType=content_hide}
     * 也必须命中，不能被误判成非法枚举（与 {@code AdminLogQuery.of} 同口径）。
     */
    @Test
    void myAppealsAcceptsLowercaseFilters() throws Exception {
        jdbc.update("INSERT INTO t_appeal (id, applicant_id, appeal_type, target_type, target_id, reason, "
                + "status, pending_guard) VALUES (4, ?, 'CONTENT_HIDE', 'POST', 777, "
                + "'这是足够长的申诉理由文字', 'PENDING', 1)", USER_ID);

        mockMvc.perform(get("/api/appeals/mine")
                        .param("status", "pending")
                        .param("appealType", "content_hide")
                        .header("Authorization", "Bearer " + token(USER_ID, "USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.list[0].status").value("PENDING"))
                .andExpect(jsonPath("$.data.list[0].appealType").value("CONTENT_HIDE"));
    }

    /**
     * ⑥ 查询参数大小写归一化（后台队列）：{@code status / appealType / targetType} 全小写也必须放行。
     */
    @Test
    void adminAppealListAcceptsLowercaseFilters() throws Exception {
        mockMvc.perform(get("/api/admin/appeals")
                        .param("status", "pending")
                        .param("appealType", "content_hide")
                        .param("targetType", "post")
                        .header("Authorization", "Bearer " + token(USER_ID, "MODERATOR")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.total").value(0));
    }
}
