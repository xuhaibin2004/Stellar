package com.stellarloft.identity.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 用户搜索请求体的 JSON 契约回归（垂直拆分 Phase 3 P1-5）。
 *
 * <p>这个测试守的是「为什么必须 POST JSON 而不是 GET Query」：
 * <ul>
 *   <li>{@code patterns} 里的逗号是 LIKE 模式的一部分（用户搜的就是 {@code a,b}），
 *       GET 的 {@code @RequestParam List<String>} 会被 Spring MVC 按逗号拆成两个模式，
 *       静默改写搜索语义；</li>
 *   <li>{@code excludeUserIds} 可达上千个雪花 ID，GET 序列化后约 35KB，
 *       超过 Tomcat 默认 8KB 请求头上限直接 400/431。</li>
 * </ul>
 */
class UserSearchQueryJsonTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("JSON 数组里的逗号不被拆分：\"%a,b%\" 仍是一个 LIKE 模式")
    void commaInsidePatternIsNotSplit() throws Exception {
        String json = """
                {"patterns":["%a,b%","%c%"],"q":"a,b c","sort":"relevance","offset":0,"limit":20}
                """;

        UserSearchQuery query = objectMapper.readValue(json, UserSearchQuery.class);

        assertThat(query.patterns()).containsExactly("%a,b%", "%c%");
        assertThat(query.q()).isEqualTo("a,b c");
    }

    @Test
    @DisplayName("上千个 excludeUserIds 走 Body 不受请求头上限约束")
    void largeExcludeListSurvivesSerialization() throws Exception {
        StringBuilder json = new StringBuilder("{\"patterns\":[\"%x%\"],\"excludeUserIds\":[");
        for (int i = 0; i < 1000; i++) {
            if (i > 0) {
                json.append(',');
            }
            json.append(9000000000000000000L + i);
        }
        json.append("]}");

        UserSearchQuery query = objectMapper.readValue(json.toString(), UserSearchQuery.class);

        assertThat(query.excludeUserIds()).hasSize(1000);
    }

    @Test
    @DisplayName("缺省字段归一：null 集合转空列表、空 sort 转 relevance")
    void nullsAreNormalized() throws Exception {
        UserSearchQuery query = objectMapper.readValue(
                "{\"patterns\":null,\"excludeUserIds\":null,\"sort\":null}", UserSearchQuery.class);

        assertThat(query.patterns()).isEmpty();
        assertThat(query.excludeUserIds()).isEmpty();
        assertThat(query.sort()).isEqualTo("relevance");
    }

    @Test
    @DisplayName("联想请求体同样保留含逗号的单个 pattern")
    void suggestPatternIsNotSplit() throws Exception {
        UserSuggestQuery query = objectMapper.readValue(
                "{\"pattern\":\"%a,b%\",\"limit\":3,\"excludeUserIds\":[1,2]}", UserSuggestQuery.class);

        assertThat(query.pattern()).isEqualTo("%a,b%");
        assertThat(query.excludeUserIds()).containsExactly(1L, 2L);
    }
}
