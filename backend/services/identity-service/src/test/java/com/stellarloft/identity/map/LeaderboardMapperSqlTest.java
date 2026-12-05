package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Select;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 采纳榜 SQL 的 H2（{@code MODE=MySQL}）语义验证 + 反回归守卫。
 *
 * <p>核心断言：SQL 文本里<b>不得出现 {@code t_answer}</b>。采纳榜原先跨库 JOIN content 域的回答表，
 * 物理拆库后 identity 库没有这张表，一旦有人把 SQL 改回去，本测试立即失败。
 *
 * <p>执行方式与 {@code UserMapperExpirySqlTest} 一致：直接取 {@code @Select} 文本，把
 * {@code #{limit}} 换成字面量交给 H2，验证筛选 / 排序 / 上限这些真正容易写错的部分。
 */
class LeaderboardMapperSqlTest {

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:accepted_leaderboard_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE t_user (id BIGINT PRIMARY KEY, nickname VARCHAR(32), "
                    + "avatar_url VARCHAR(255), role VARCHAR(16), reputation INT, status VARCHAR(16), "
                    + "accepted_answer_count INT NOT NULL DEFAULT 0, deleted INT NOT NULL DEFAULT 0)");
            statement.execute("INSERT INTO t_user VALUES "
                    // 1：2 条被采纳 → 第 1 名
                    + "(1,'u1','/a1.png','USER',120,'ACTIVE',2,0),"
                    // 2：2 条被采纳但 id 更大 → 与 1 同分排第 2（id ASC 兜底）
                    + "(2,'u2',NULL,'MODERATOR',90,'ACTIVE',2,0),"
                    // 3：1 条被采纳 → 第 3
                    + "(3,'u3',NULL,'USER',10,'ACTIVE',1,0),"
                    // 4：被采纳但已删除 → 不出现
                    + "(4,'u4',NULL,'USER',10,'ACTIVE',5,1),"
                    // 5：被采纳但已封禁 → 不出现
                    + "(5,'u5',NULL,'USER',10,'BANNED',9,0),"
                    // 6：0 条被采纳 → 不出现（避免全站用户塞满榜单）
                    + "(6,'u6',NULL,'USER',10,'ACTIVE',0,0)");
        }
    }

    @AfterEach
    void tearDown() throws Exception {
        connection.close();
    }

    @Test
    void sqlNeverReferencesContentAnswerTable() throws Exception {
        String sql = sql();
        assertThat(sql.toLowerCase())
                .as("identity 域必须零跨库直查：采纳榜只能读本域 t_user.accepted_answer_count")
                .doesNotContain("t_answer")
                .doesNotContain(" is_accepted");
    }

    @Test
    void ordersByAcceptedCountThenIdAndFiltersDeletedAndBanned() throws Exception {
        List<Long> ids = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql().replace("#{limit}", "10"))) {
            while (rs.next()) {
                ids.add(rs.getLong("userId"));
                assertThat(rs.getInt("metric")).isGreaterThan(0);
            }
        }
        assertThat(ids).containsExactly(1L, 2L, 3L);
    }

    @Test
    void honorsLimit() throws Exception {
        List<Long> ids = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rs = statement.executeQuery(sql().replace("#{limit}", "2"))) {
            while (rs.next()) {
                ids.add(rs.getLong("userId"));
            }
        }
        assertThat(ids).containsExactly(1L, 2L);
    }

    /** 取注解原文（多行文本块用空格拼接，避免换行影响断言） */
    private static String sql() throws Exception {
        Select select = LeaderboardMapper.class.getMethod("acceptedTop", int.class).getAnnotation(Select.class);
        return String.join(" ", select.value()).replaceAll("\\s+", " ");
    }
}
