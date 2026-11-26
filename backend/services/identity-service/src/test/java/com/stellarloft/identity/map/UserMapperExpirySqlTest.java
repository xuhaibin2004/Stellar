package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Select;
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
 * 到期扫表 SQL 的 H2（{@code MODE=MySQL}）语义验证。
 *
 * <p>为什么不启 MyBatis 会话：{@code UserMapper} 继承 {@code BaseMapper}，用原生 MyBatis
 * {@code addMapper} 装配会走不到 MyBatis-Plus 的注入器。这里直接取 {@code @Select} 的 SQL 文本，
 * 把 {@code #{...}} 换成字面量后交给 H2 执行——验证的是「筛选条件 / 游标 / 排序 / 上限」这些
 * 真正会写错的部分，参数绑定由 MyBatis 保证。
 */
class UserMapperExpirySqlTest {

    /** 与 job 传入的 now 保持一致：H2 侧用同一时刻做字面量比较 */
    private static final String NOW = "TIMESTAMP '2026-11-26 12:00:00'";

    private Connection connection;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection(
                "jdbc:h2:mem:expiry_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1");
        try (Statement statement = connection.createStatement()) {
            statement.execute("CREATE TABLE t_user (id BIGINT PRIMARY KEY, status VARCHAR(16), "
                    + "banned_until TIMESTAMP NULL, muted_until TIMESTAMP NULL, deleted INT NOT NULL DEFAULT 0)");
            // --- 封禁矩阵 ---
            statement.execute("INSERT INTO t_user VALUES "
                    // 1 正常账号
                    + "(1,'ACTIVE',NULL,NULL,0),"
                    // 2 限期封禁且已到期 → 应被扫出
                    + "(2,'BANNED',TIMESTAMP '2026-11-25 12:00:00',NULL,0),"
                    // 3 限期封禁未到期 → 不应扫出
                    + "(3,'BANNED',TIMESTAMP '2026-11-27 12:00:00',NULL,0),"
                    // 4 永久封禁 → 不应扫出
                    + "(4,'BANNED',NULL,NULL,0),"
                    // 5 已注销的到期封禁 → 不应扫出
                    + "(5,'BANNED',TIMESTAMP '2026-11-25 12:00:00',NULL,1),"
                    // 6 恰好到期（边界 <=）→ 应被扫出
                    + "(6,'BANNED',TIMESTAMP '2026-11-26 12:00:00',NULL,0),"
                    // 7 停用账号即使 banned_until 过期也不应被扫出
                    + "(7,'DISABLED',TIMESTAMP '2026-11-25 12:00:00',NULL,0),"
                    // --- 禁言矩阵 ---
                    // 11 正常账号 + 已到期禁言 → 应被扫出
                    + "(11,'ACTIVE',NULL,TIMESTAMP '2026-11-25 12:00:00',0),"
                    // 12 禁言未到期 → 不应扫出
                    + "(12,'ACTIVE',NULL,TIMESTAMP '2026-11-27 12:00:00',0),"
                    // 13 未禁言 → 不应扫出
                    + "(13,'ACTIVE',NULL,NULL,0),"
                    // 14 封禁中的账号即使有到期 muted_until（历史脏数据）也不应被禁言清扫碰
                    + "(14,'BANNED',NULL,TIMESTAMP '2026-11-25 12:00:00',0),"
                    // 15 已注销的到期禁言 → 不应扫出
                    + "(15,'ACTIVE',NULL,TIMESTAMP '2026-11-25 12:00:00',1),"
                    // 16 恰好到期 → 应被扫出
                    + "(16,'ACTIVE',NULL,TIMESTAMP '2026-11-26 12:00:00',0),"
                    // 17 停用账号即使禁言过期也不应被扫出
                    + "(17,'DISABLED',NULL,TIMESTAMP '2026-11-25 12:00:00',0)");
        }
    }

    @Test
    void expiredBanQueryOnlyReturnsLiveTemporaryBansThatHavePassed() throws Exception {
        String sql = banSql();

        assertThat(ids(sql, 0L, 100)).containsExactly(2L, 6L);
        // 游标推进：只看 id 大于上一批末位的行，避免从头重复扫
        assertThat(ids(sql, 2L, 100)).containsExactly(6L);
        assertThat(ids(sql, 6L, 100)).isEmpty();
        // 单批上限生效
        assertThat(ids(sql, 0L, 1)).containsExactly(2L);
    }

    @Test
    void expiredMuteQueryExcludesBannedDisabledAndDeletedAccounts() throws Exception {
        String sql = muteSql();

        assertThat(ids(sql, 0L, 100)).containsExactly(11L, 16L);
        assertThat(ids(sql, 11L, 100)).containsExactly(16L);
        assertThat(ids(sql, 0L, 1)).containsExactly(11L);
    }

    private List<Long> ids(String sql, long afterId, int limit) throws Exception {
        String literal = sql
                .replace("#{now}", NOW)
                .replace("#{afterId}", Long.toString(afterId))
                .replace("#{limit}", Integer.toString(limit));
        List<Long> result = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(literal)) {
            while (rows.next()) {
                result.add(rows.getLong(1));
            }
        }
        return result;
    }

    private static String banSql() {
        return sqlOf("selectExpiredBanIds");
    }

    private static String muteSql() {
        return sqlOf("selectExpiredMuteIds");
    }

    private static String sqlOf(String methodName) {
        try {
            Select select = UserMapper.class
                    .getDeclaredMethod(methodName, java.time.LocalDateTime.class, long.class, int.class)
                    .getAnnotation(Select.class);
            assertThat(select).as(methodName + " 必须标注 @Select").isNotNull();
            return String.join(" ", select.value());
        } catch (NoSuchMethodException e) {
            throw new AssertionError("UserMapper 缺少方法: " + methodName, e);
        }
    }
}
