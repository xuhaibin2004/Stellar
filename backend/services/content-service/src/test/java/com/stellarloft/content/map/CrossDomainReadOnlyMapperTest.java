package com.stellarloft.content.map;

import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 过渡期共库边界：搜索 / 推荐允许只读联表用户域，但不得写入。
 */
class CrossDomainReadOnlyMapperTest {

    @Test
    void searchMapperIsReadOnly() {
        assertReadOnly(SearchMapper.class);
    }

    @Test
    void recommendationMapperIsReadOnly() {
        assertReadOnly(RecommendationMapper.class);
    }

    private static void assertReadOnly(Class<?> mapperType) {
        for (Method method : mapperType.getDeclaredMethods()) {
            if (method.isDefault() || method.isSynthetic()) {
                continue;
            }
            assertThat(method.isAnnotationPresent(Select.class))
                    .as("%s.%s 必须使用 @Select", mapperType.getSimpleName(), method.getName())
                    .isTrue();
            assertThat(method.isAnnotationPresent(Insert.class)
                    || method.isAnnotationPresent(Update.class)
                    || method.isAnnotationPresent(Delete.class))
                    .as("%s.%s 不得包含写语句", mapperType.getSimpleName(), method.getName())
                    .isFalse();
            String sql = String.join("\n", method.getAnnotation(Select.class).value())
                    .toUpperCase(Locale.ROOT);
            assertThat(sql)
                    .as("%s.%s 的 SQL 不得包含写语句", mapperType.getSimpleName(), method.getName())
                    .doesNotContain("INSERT ", "UPDATE ", "DELETE ", "ALTER ", "DROP ", "TRUNCATE ");
        }
    }
}
