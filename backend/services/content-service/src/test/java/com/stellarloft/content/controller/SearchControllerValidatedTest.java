package com.stellarloft.content.controller;

import com.stellarloft.common.exception.GlobalExceptionHandler;
import com.stellarloft.content.service.SearchService;
import com.stellarloft.security.AuthPrincipal;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import org.junit.jupiter.api.Test;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 搜索接口参数契约回归。
 *
 * <p>standalone MockMvc 不触发方法级 Bean Validation（需要完整 Spring 上下文的
 * MethodValidationPostProcessor），所以 sort 白名单 / {@code @Positive} 约束用反射锁定注解契约；
 * 日期解析失败（MethodArgumentTypeMismatchException）在 standalone 下即可实测。
 */
class SearchControllerValidatedTest {

    private final SearchService searchService = mock(SearchService.class);
    private final MockMvc mockMvc = MockMvcBuilders.standaloneSetup(new SearchController(searchService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void malformedDateIsRejectedAsTypeMismatch() throws Exception {
        // from=abc 解析失败由 MethodArgumentTypeMismatchException 处理器兜成 400/10001
        mockMvc.perform(get("/api/search/post")
                        .param("q", "spring")
                        .param("from", "not-a-date"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value(10001));
    }

    @Test
    void wellFormedFiltersWithAcceptableSortReachTheController() throws Exception {
        // 合法参数组合不被拦：service 打桩返回 null，控制器薄层 200（绑定与转发成功）
        mockMvc.perform(get("/api/search/post")
                        .param("q", "spring")
                        .param("boardId", "1")
                        .param("from", "2026-11-01")
                        .param("to", "2026-11-30")
                        .param("solved", "true")
                        .param("sort", "hot"))
                .andExpect(status().isOk());
    }

    @Test
    void filterParamConstraintsAreDeclaredOnController() {
        // sort 白名单正则、过滤 ID 的 @Positive、from/to 的 @DateTimeFormat(iso=DATE)
        Method search = searchMethod();
        Annotation[][] params = search.getParameterAnnotations();

        Pattern sortPattern = (Pattern) param(params, 4, Pattern.class);
        assertThat(sortPattern).as("sort 参数必须有 @Pattern 白名单").isNotNull();
        assertThat(sortPattern.regexp()).isEqualTo("relevance|latest|hot|likes");
        for (int idIndex : new int[]{5, 6, 7}) {
            assertThat(param(params, idIndex, Positive.class))
                    .as("第 %d 个参数（boardId/tagId/authorId）必须有 @Positive", idIndex).isNotNull();
        }
        for (int dateIndex : new int[]{8, 9}) {
            DateTimeFormat format = (DateTimeFormat) param(params, dateIndex, DateTimeFormat.class);
            assertThat(format).as("from/to 必须有 @DateTimeFormat(iso=DATE)").isNotNull();
            assertThat(format.iso()).isEqualTo(DateTimeFormat.ISO.DATE);
        }

        // 概览：同样声明过滤约束，且没有 sort 参数
        Method overview = overviewMethod();
        Annotation[][] overviewParams = overview.getParameterAnnotations();
        for (int idIndex : new int[]{2, 3, 4}) {
            assertThat(param(overviewParams, idIndex, Positive.class))
                    .as("概览第 %d 个过滤 ID 参数必须有 @Positive", idIndex).isNotNull();
        }
        assertThat(param(overviewParams, 6, DateTimeFormat.class)).isNotNull();
        // 概览无 sort：q + limit + 6 个过滤参数 + principal，共 9 参
        assertThat(overview.getParameterCount()).isEqualTo(9);
    }

    private static Method searchMethod() {
        try {
            return SearchController.class.getMethod("search", String.class, String.class,
                    int.class, int.class, String.class, Long.class, Long.class, Long.class,
                    LocalDate.class, LocalDate.class, Boolean.class, AuthPrincipal.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Method overviewMethod() {
        try {
            return SearchController.class.getMethod("overview", String.class, int.class,
                    Long.class, Long.class, Long.class, LocalDate.class, LocalDate.class,
                    Boolean.class, AuthPrincipal.class);
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Annotation param(Annotation[][] annotations, int index, Class<?> type) {
        for (Annotation annotation : annotations[index]) {
            if (type.isInstance(annotation)) {
                return annotation;
            }
        }
        return null;
    }
}
