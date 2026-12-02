package com.stellarloft.identity.map;

import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 注销匿名化 SQL 的字段收口契约。
 *
 * <p>为什么用注解反射而不是连库：这条 UPDATE 是原生 SQL，脱敏字段一旦漏写不会报错，
 * 只会留下「已注销但仍 ACTIVE / 仍是 ADMIN / 仍在冻结期」的脏行——必须把字段清单钉在测试里。
 */
class UserMapperAnonymizeSqlTest {

    private static String anonymizeSql() throws NoSuchMethodException {
        Method method = UserMapper.class.getMethod("anonymizeForDeletion", Long.class);
        Update update = method.getAnnotation(Update.class);
        assertThat(update).as("anonymizeForDeletion 必须仍是 @Update 原生 SQL").isNotNull();
        return String.join(" ", update.value()).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ");
    }

    @Test
    void resetsPrivilegeStatusAndVerificationTraces() throws Exception {
        String sql = anonymizeSql();

        // 高权限角色 / 活跃状态 / 邮箱认证时间 / 注销冻结标记都必须复位，
        // 否则脱敏行会残留一个可被误用的高权限账号，或让下游误判「仍在注销冻结期」
        assertThat(sql).contains("role = 'user'");
        assertThat(sql).contains("status = 'disabled'");
        assertThat(sql).contains("email_verified_at = null");
        assertThat(sql).contains("deletion_frozen_at = null");
    }

    @Test
    void stillClearsAllPiiAndReleasesUniqueKeys() throws Exception {
        String sql = anonymizeSql();

        assertThat(sql).contains("email = null");
        assertThat(sql).contains("phone = null");
        assertThat(sql).contains("avatar_url = null");
        assertThat(sql).contains("bio = null");
        assertThat(sql).contains("password_hash = ''");
        assertThat(sql).contains("username = concat('deleted_', #{userid})");
        assertThat(sql).contains("totp_secret = null");
        assertThat(sql).contains("totp_required = 0");
    }

    @Test
    void onlyTouchesLiveRows() throws Exception {
        String sql = anonymizeSql();

        // 原生 UPDATE 不带 @TableLogic，必须显式限定存活行，避免重复注销覆盖已删除数据
        assertThat(sql).contains("where id = #{userid} and deleted = 0");
    }
}
