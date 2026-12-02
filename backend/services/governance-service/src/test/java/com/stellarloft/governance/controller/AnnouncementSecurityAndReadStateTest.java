package com.stellarloft.governance.controller;

import com.stellarloft.governance.StellarGovernanceApplication;
import com.stellarloft.security.JwtTokenProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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
 * 公告安全排序红线与已读接口的<b>真实过滤链</b>集成测试（MockMvc + 全量 SecurityFilterChain）：
 * 弹窗拉取与已读 / 确认必须登录（SecurityConfig 中排在公告 permitAll 之前，防游客绕过），
 * 列表对游客仍公开；登录态下空表的行为回落为业务码 20004。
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
class AnnouncementSecurityAndReadStateTest {

    @DynamicPropertySource
    static void datasourceUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:ann_security_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    }

    private static final long USER_ID = 42L;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @BeforeEach
    void createSchema() {
        // 与 V6 + V50 合并后的最小同名列集（本测试只验证过滤链与业务码，不验证迁移语法——后者在 AnnouncementSqlTest）
        jdbc.execute("DROP TABLE IF EXISTS t_announcement_read");
        jdbc.execute("DROP TABLE IF EXISTS t_announcement");
        jdbc.execute("CREATE TABLE t_announcement ("
                + "id BIGINT NOT NULL PRIMARY KEY,"
                + "title VARCHAR(120) NOT NULL,"
                + "summary VARCHAR(300) NOT NULL DEFAULT '',"
                + "content_md MEDIUMTEXT NOT NULL,"
                + "level VARCHAR(16) NOT NULL DEFAULT 'NORMAL',"
                + "status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',"
                + "is_pinned TINYINT NOT NULL DEFAULT 0,"
                + "scheduled_publish_at DATETIME NULL,"
                + "force_popup TINYINT NOT NULL DEFAULT 0,"
                + "popup_expires_at DATETIME NULL,"
                + "published_at DATETIME NULL,"
                + "created_by BIGINT NOT NULL,"
                + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "deleted TINYINT NOT NULL DEFAULT 0)");
        jdbc.execute("CREATE TABLE t_announcement_read ("
                + "id BIGINT NOT NULL PRIMARY KEY,"
                + "announcement_id BIGINT NOT NULL,"
                + "user_id BIGINT NOT NULL,"
                + "read_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "acknowledged_at DATETIME NULL,"
                + "CONSTRAINT uk_ann_user UNIQUE (announcement_id, user_id))");
    }

    private String userToken() {
        return jwtTokenProvider.createAccessToken(USER_ID, "USER");
    }

    @Test
    void guestPendingPopupsIsRejectedByAuthEntryPoint() throws Exception {
        mockMvc.perform(get("/api/announcements/pending-popups"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003))
                .andExpect(jsonPath("$.message").value("登录态无效或已过期"));
    }

    @Test
    void guestMarkReadIsRejectedBeforeTouchingService() throws Exception {
        mockMvc.perform(post("/api/announcements/1/read"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
    }

    @Test
    void guestAcknowledgeIsRejectedBeforeTouchingService() throws Exception {
        mockMvc.perform(post("/api/announcements/1/acknowledge"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
    }

    @Test
    void guestListRemainsPublicAndReturnsEmptyPageResult() throws Exception {
        mockMvc.perform(get("/api/announcements"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.list").isEmpty())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void userPendingPopupsReturnsEmptyListForEmptyTable() throws Exception {
        mockMvc.perform(get("/api/announcements/pending-popups").header("Authorization", "Bearer " + userToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data").isEmpty());
    }

    @Test
    void userMarkReadUnknownAnnouncementFallsToNotFound() throws Exception {
        mockMvc.perform(post("/api/announcements/999/read").header("Authorization", "Bearer " + userToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(20004))
                .andExpect(jsonPath("$.message").value("公告不存在"));
    }

    @Test
    void userAcknowledgeUnknownAnnouncementFallsToNotFound() throws Exception {
        mockMvc.perform(post("/api/announcements/999/acknowledge").header("Authorization", "Bearer " + userToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(20004));
    }
}
