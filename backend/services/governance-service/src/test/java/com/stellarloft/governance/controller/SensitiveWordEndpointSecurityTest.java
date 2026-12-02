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

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 词库后台与内部快照的<b>真实过滤链</b>集成测试（MockMvc + 全量 SecurityFilterChain）。
 *
 * <p>覆盖两条互不相干的鉴权路径：
 * <ul>
 *   <li>{@code /api/admin/sensitive-words/**}：用户 JWT + 类级 {@code hasRole('ADMIN')}——
 *       游客 401、版主 403、管理员 200。词库决定「什么算违规」，版主不该能改。</li>
 *   <li>{@code /internal/sensitive-words/snapshot}：{@code X-Internal-Token} fail-closed——
 *       无令牌与错令牌都 401，正确令牌才放行；且该路径不被网关公开路由匹配（另有网关用例守着）。</li>
 * </ul>
 *
 * <p><b>为什么关掉 {@code sensitive-lexicon}</b>：本用例在 {@code @BeforeEach} 里反复
 * DROP/CREATE 表，若同步引擎的后台线程同时在跑，会与建表语句抢锁造成偶发失败。
 * 关掉后还顺带验证了「引擎关闭时后台接口照常可用」这一降级形态。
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
                "stellar.moderation.sensitive-lexicon.enabled=false",
                "stellar.internal.token=" + SensitiveWordEndpointSecurityTest.INTERNAL_TOKEN,
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
@AutoConfigureMockMvc(addFilters = true)
class SensitiveWordEndpointSecurityTest {

    static final String INTERNAL_TOKEN = "test-internal-token";

    private static final long USER_ID = 42L;

    @DynamicPropertySource
    static void datasourceUrl(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> "jdbc:h2:mem:sensitive_word_security_" + UUID.randomUUID()
                + ";MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @BeforeEach
    void createSchema() {
        jdbc.execute("DROP TABLE IF EXISTS t_sensitive_word");
        jdbc.execute("DROP TABLE IF EXISTS t_sensitive_word_meta");
        jdbc.execute("DROP TABLE IF EXISTS t_moderation_log");
        // 列集与 V53 对齐（本用例只验证过滤链与响应契约，DDL 语法回归在 SensitiveWordSqlTest）
        jdbc.execute("CREATE TABLE t_sensitive_word ("
                + "id BIGINT NOT NULL PRIMARY KEY,"
                + "word VARCHAR(64) NOT NULL,"
                + "normalized_word VARCHAR(64) NOT NULL,"
                + "category VARCHAR(24) NOT NULL DEFAULT 'OTHER',"
                + "match_mode VARCHAR(16) NOT NULL DEFAULT 'CONTAINS',"
                + "is_active TINYINT NOT NULL DEFAULT 1,"
                + "source VARCHAR(16) NOT NULL DEFAULT 'MANUAL',"
                + "remark VARCHAR(200) NULL,"
                + "created_by BIGINT NOT NULL,"
                + "updated_by BIGINT NOT NULL,"
                + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,"
                + "CONSTRAINT uk_sensitive_word_norm UNIQUE (normalized_word))");
        jdbc.execute("CREATE TABLE t_sensitive_word_meta ("
                + "id TINYINT NOT NULL PRIMARY KEY,"
                + "version BIGINT NOT NULL DEFAULT 1,"
                + "updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)");
        jdbc.execute("INSERT INTO t_sensitive_word_meta (id, version) VALUES (1, 1)");
        jdbc.execute("CREATE TABLE t_moderation_log ("
                + "id BIGINT NOT NULL PRIMARY KEY,"
                + "operator_id BIGINT NOT NULL,"
                + "action VARCHAR(32) NOT NULL,"
                + "target_type VARCHAR(16) NOT NULL,"
                + "target_id BIGINT NOT NULL,"
                + "detail VARCHAR(500) NULL,"
                + "status VARCHAR(16) NOT NULL DEFAULT 'SUCCESS',"
                + "error VARCHAR(255) NULL,"
                + "created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP)");
    }

    // ===== 后台端点鉴权 =====

    @Test
    void guestCannotReadTheLexicon() throws Exception {
        mockMvc.perform(get("/api/admin/sensitive-words"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
    }

    @Test
    void guestCannotWriteTheLexicon() throws Exception {
        mockMvc.perform(post("/api/admin/sensitive-words")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"word\":\"alpha\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
        assertThat(countRows("t_sensitive_word")).isZero();
    }

    @Test
    void moderatorIsForbiddenEvenThoughAdminPrefixAllowsModerators() throws Exception {
        // SecurityConfig 的 /api/admin/** 放行 MODERATOR，方法级 hasRole('ADMIN') 必须再收紧一层
        mockMvc.perform(get("/api/admin/sensitive-words")
                        .header("Authorization", "Bearer " + token("MODERATOR")))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(10004));
    }

    @Test
    void adminCanListAndSeesAnEmptyPage() throws Exception {
        mockMvc.perform(get("/api/admin/sensitive-words")
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.list").isEmpty())
                .andExpect(jsonPath("$.data.total").value(0));
    }

    @Test
    void adminCreateReturns201AndWritesAnAuditRowWithoutTheWord() throws Exception {
        String word = "极端违规样本ABC";
        mockMvc.perform(post("/api/admin/sensitive-words")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"word\":\"" + word + "\",\"category\":\"ABUSE\",\"remark\":\"工单#42\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.word").value(word))
                .andExpect(jsonPath("$.data.normalizedWord").value(word.toLowerCase()))
                .andExpect(jsonPath("$.data.active").value(true));

        assertThat(countRows("t_sensitive_word")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT version FROM t_sensitive_word_meta WHERE id = 1", Long.class))
                .isEqualTo(2L);

        String detail = jdbc.queryForObject(
                "SELECT detail FROM t_moderation_log WHERE action = 'SENSITIVE_WORD_CREATE'", String.class);
        assertThat(detail).doesNotContain(word).doesNotContain("极端违规");
        assertThat(detail).contains("wordLen=" + word.length()).contains("category=ABUSE");
    }

    @Test
    void duplicateWordIsRejectedAsConflictWithoutEchoingTheWord() throws Exception {
        mockMvc.perform(post("/api/admin/sensitive-words")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"word\":\"Free\"}"))
                .andExpect(status().isCreated());

        String body = mockMvc.perform(post("/api/admin/sensitive-words")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"word\":\"ＦＲＥＥ\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value(20007))
                .andReturn().getResponse().getContentAsString();

        // 错误文案不得回显词条：这是「敏感词绝不外泄」在错误响应上的落地
        assertThat(body).doesNotContain("ＦＲＥＥ");
        assertThat(countRows("t_sensitive_word")).isEqualTo(1);
    }

    @Test
    void blankWordIsRejectedAsValidationFailure() throws Exception {
        mockMvc.perform(post("/api/admin/sensitive-words")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"word\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    void statusLiteralSegmentIsNotSwallowedByTheIdPathVariable() throws Exception {
        // /status 与 /{id} 都能匹配这条 URL。Spring 6 的 PathPattern 让字面量优先，
        // 因此这里必须返回巡检载荷而不是「id=status 转不成 Long」的 400。
        jdbc.update("UPDATE t_sensitive_word_meta SET version = 8 WHERE id = 1");
        seedWord(1L, "Free", "free", "ADVERTISEMENT", "CONTAINS", 1);
        seedWord(2L, "赌博", "赌博", "ILLEGAL", "CONTAINS", 0);

        mockMvc.perform(get("/api/admin/sensitive-words/status")
                        .header("Authorization", "Bearer " + token("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.dbVersion").value("8"))
                .andExpect(jsonPath("$.data.activeCount").value(1))
                .andExpect(jsonPath("$.data.inactiveCount").value(1));
    }

    @Test
    void dryRunReturnsVerdictWithoutEchoingTheSample() throws Exception {
        seedWord(1L, "赌博", "赌博", "ILLEGAL", "CONTAINS", 1);

        mockMvc.perform(post("/api/admin/sensitive-words/test")
                        .header("Authorization", "Bearer " + token("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"我要赌博一下\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hit").value(true))
                // 只回答命中分类，绝不回显样本或命中词
                .andExpect(jsonPath("$.data.matchedCategories[0]").value("ILLEGAL"))
                .andExpect(jsonPath("$.data.text").doesNotExist());
    }

    @Test
    void moderatorCannotRunADryRunEither() throws Exception {
        mockMvc.perform(post("/api/admin/sensitive-words/test")
                        .header("Authorization", "Bearer " + token("MODERATOR"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\":\"样本\"}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(10004));
    }

    // ===== 内部快照鉴权与契约 =====

    @Test
    void snapshotWithoutTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/internal/sensitive-words/snapshot"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
    }

    @Test
    void snapshotWithWrongTokenIsUnauthorized() throws Exception {
        mockMvc.perform(get("/internal/sensitive-words/snapshot")
                        .header("X-Internal-Token", "not-the-token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.code").value(10003));
    }

    @Test
    void snapshotReturnsUnchangedWhenAfterVersionIsCurrent() throws Exception {
        seedWord(1L, "Free", "free", "ADVERTISEMENT", "CONTAINS", 1);
        seedWord(2L, "赌博", "赌博", "ILLEGAL", "CONTAINS", 0);
        jdbc.update("UPDATE t_sensitive_word_meta SET version = 5 WHERE id = 1");

        mockMvc.perform(get("/internal/sensitive-words/snapshot")
                        .param("afterVersion", "5")
                        .header("X-Internal-Token", INTERNAL_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(0))
                .andExpect(jsonPath("$.data.changed").value(false))
                .andExpect(jsonPath("$.data.version").value("5"))
                .andExpect(jsonPath("$.data.words").isEmpty());
    }

    @Test
    void snapshotReturnsOnlyActiveRulesForAStaleVersion() throws Exception {
        seedWord(1L, "Free", "free", "ADVERTISEMENT", "CONTAINS", 1);
        seedWord(2L, "赌博", "赌博", "ILLEGAL", "CONTAINS", 0);
        seedWord(3L, "av", "av", "PORNOGRAPHY", "WHOLE_WORD", 1);
        jdbc.update("UPDATE t_sensitive_word_meta SET version = 5 WHERE id = 1");

        mockMvc.perform(get("/internal/sensitive-words/snapshot")
                        .param("afterVersion", "4")
                        .header("X-Internal-Token", INTERNAL_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.words.length()").value(2))
                // 载荷只带最小字段：原文 / 分类 / 备注 / 操作人一律不下发
                .andExpect(jsonPath("$.data.words[0].normalizedWord").value("free"))
                .andExpect(jsonPath("$.data.words[0].matchMode").value("CONTAINS"))
                .andExpect(jsonPath("$.data.words[1].normalizedWord").value("av"))
                .andExpect(jsonPath("$.data.words[1].matchMode").value("WHOLE_WORD"))
                .andExpect(jsonPath("$.data.words[0].word").doesNotExist())
                .andExpect(jsonPath("$.data.words[0].category").doesNotExist())
                .andExpect(jsonPath("$.data.words[0].remark").doesNotExist());
    }

    @Test
    void snapshotDefaultsToAFullPullWhenAfterVersionIsOmitted() throws Exception {
        seedWord(1L, "Free", "free", "ADVERTISEMENT", "CONTAINS", 1);

        mockMvc.perform(get("/internal/sensitive-words/snapshot")
                        .header("X-Internal-Token", INTERNAL_TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.changed").value(true))
                .andExpect(jsonPath("$.data.words.length()").value(1));
    }

    // ===== 夹具 =====

    private String token(String role) {
        return jwtTokenProvider.createAccessToken(USER_ID, role);
    }

    private void seedWord(long id, String word, String normalized, String category,
                          String matchMode, int active) {
        jdbc.update("INSERT INTO t_sensitive_word (id, word, normalized_word, category, match_mode, "
                        + "is_active, source, created_by, updated_by) VALUES (?, ?, ?, ?, ?, ?, 'MANUAL', 9, 9)",
                id, word, normalized, category, matchMode, active);
    }

    private int countRows(String table) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
        return count == null ? 0 : count;
    }
}
