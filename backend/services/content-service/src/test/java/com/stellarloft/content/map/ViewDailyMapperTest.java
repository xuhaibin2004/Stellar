package com.stellarloft.content.map;

import com.stellarloft.content.StellarLoftApplication;
import com.stellarloft.content.entity.PostViewDaily;
import com.stellarloft.content.entity.QuestionViewDaily;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 浏览日表批量落库 SQL 冒烟：验证 INSERT IGNORE 与唯一键幂等。
 */
@SpringBootTest(
        classes = StellarLoftApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.MOCK,
        properties = {
                "spring.profiles.active=dev",
                "spring.cloud.nacos.discovery.enabled=false",
                "stellar.redis.enabled=false",
                "spring.flyway.enabled=false",
                "spring.task.scheduling.enabled=false",
                // 冒烟环境没有 governance 服务：保留一次必然失败的启动首拉（证明 Feign Supplier 已接线），
                // 但关掉退避重试与周期对账，避免测试日志刷屏与不确定时序
                "stellar.moderation.sensitive-lexicon.sync-enabled=false",
                "stellar.moderation.sensitive-lexicon.startup-retries=false",
                "spring.datasource.url=jdbc:h2:mem:view_daily_mapper;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
                "spring.datasource.driver-class-name=org.h2.Driver",
                "spring.datasource.username=sa",
                "spring.datasource.password="
        }
)
class ViewDailyMapperTest {

    private static final LocalDate DATE = LocalDate.of(2026, 11, 25);

    @Autowired
    private PostViewMapper postViewMapper;

    @Autowired
    private QuestionViewMapper questionViewMapper;

    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void resetSchema() {
        jdbc.execute("DROP TABLE IF EXISTS t_post_view_daily");
        jdbc.execute("DROP TABLE IF EXISTS t_question_view_daily");
        jdbc.execute("CREATE TABLE t_post_view_daily (id BIGINT PRIMARY KEY, post_id BIGINT NOT NULL,"
                + " viewer_key VARCHAR(80) NOT NULL, view_date DATE NOT NULL, created_at DATETIME NOT NULL,"
                + " UNIQUE (post_id, viewer_key, view_date))");
        jdbc.execute("CREATE TABLE t_question_view_daily (id BIGINT PRIMARY KEY, question_id BIGINT NOT NULL,"
                + " viewer_key VARCHAR(80) NOT NULL, view_date DATE NOT NULL, created_at DATETIME NOT NULL,"
                + " UNIQUE (question_id, viewer_key, view_date))");
    }

    @Test
    void postRowsAreIdempotentByUniqueKey() {
        List<PostViewDaily> rows = List.of(postRow(1L), postRow(2L));

        assertThat(postViewMapper.insertIgnoreBatch(rows)).isEqualTo(1);
        assertThat(postViewMapper.insertIgnoreBatch(rows)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_post_view_daily", Integer.class)).isEqualTo(1);
    }

    @Test
    void questionRowsAreIdempotentByUniqueKey() {
        List<QuestionViewDaily> rows = List.of(questionRow(1L), questionRow(2L));

        assertThat(questionViewMapper.insertIgnoreBatch(rows)).isEqualTo(1);
        assertThat(questionViewMapper.insertIgnoreBatch(rows)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM t_question_view_daily", Integer.class)).isEqualTo(1);
    }

    private static PostViewDaily postRow(long id) {
        PostViewDaily row = new PostViewDaily();
        row.setId(id);
        row.setPostId(7L);
        row.setViewerKey("u:1");
        row.setViewDate(DATE);
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }

    private static QuestionViewDaily questionRow(long id) {
        QuestionViewDaily row = new QuestionViewDaily();
        row.setId(id);
        row.setQuestionId(9L);
        row.setViewerKey("u:1");
        row.setViewDate(DATE);
        row.setCreatedAt(LocalDateTime.now());
        return row;
    }
}
