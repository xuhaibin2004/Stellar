package com.stellarloft.mail.map;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 过渡期共库边界：邮件服务对 t_user 的目录查询必须只读。
 */
class MailUserDirectoryMapperBoundaryTest {

    @Test
    void directoryMapperIsReadOnly() {
        for (Method method : MailUserDirectoryMapper.class.getDeclaredMethods()) {
            if (method.isDefault() || method.isSynthetic()) {
                continue;
            }
            assertThat(method.isAnnotationPresent(Select.class))
                    .as("%s 必须使用 @Select", method.getName())
                    .isTrue();
            assertThat(method.isAnnotationPresent(Insert.class)
                    || method.isAnnotationPresent(Update.class)
                    || method.isAnnotationPresent(Delete.class))
                    .as("%s 不得包含写语句", method.getName())
                    .isFalse();
            String sql = String.join("\n", method.getAnnotation(Select.class).value())
                    .toUpperCase(Locale.ROOT);
            assertThat(sql)
                    .as("%s 的 SQL 不得包含写语句", method.getName())
                    .doesNotContain("INSERT ", "UPDATE ", "DELETE ", "ALTER ", "DROP ", "TRUNCATE ");
        }
    }
}
