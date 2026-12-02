package com.stellarloft.common.config;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 全局 Jackson 序列化约定验证：
 * Long → 字符串（雪花 ID 安全）；LocalDateTime → ISO-8601 带时区偏移。
 */
class JacksonConfigTest {

    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        JacksonConfig config = new JacksonConfig();
        Jackson2ObjectMapperBuilder builder = new Jackson2ObjectMapperBuilder();
        config.stellarJacksonCustomizer().customize(builder);
        objectMapper = builder.build();
    }

    @Test
    @DisplayName("Long 序列化为字符串")
    void longSerializedAsString() throws Exception {
        JsonNode node = objectMapper.readTree(objectMapper.writeValueAsString(java.util.Map.of("id", 194857293847L)));
        assertThat(node.get("id").isTextual()).isTrue();
        assertThat(node.get("id").asText()).isEqualTo("194857293847");
    }

    @Test
    @DisplayName("LocalDateTime 序列化为带 +08:00 偏移的 ISO-8601")
    void localDateTimeSerializedWithOffset() throws Exception {
        String json = objectMapper.writeValueAsString(java.util.Map.of("createdAt", LocalDateTime.of(2026, 11, 8, 12, 0, 0)));
        JsonNode node = objectMapper.readTree(json);
        assertThat(node.get("createdAt").asText()).isEqualTo("2026-11-08T12:00:00+08:00");
    }

    @Test
    @DisplayName("LocalDateTime 反序列化兼容带偏移与不带偏移两种输入")
    void localDateTimeDeserialization() throws Exception {
        LocalDateTime withOffset = objectMapper.readValue("\"2026-11-08T12:00:00+08:00\"", LocalDateTime.class);
        LocalDateTime withoutOffset = objectMapper.readValue("\"2026-11-08T12:00:00\"", LocalDateTime.class);
        assertThat(withOffset).isEqualTo(LocalDateTime.of(2026, 11, 8, 12, 0, 0));
        assertThat(withoutOffset).isEqualTo(LocalDateTime.of(2026, 11, 8, 12, 0, 0));
    }

    @Test
    @DisplayName("UTC 输入按 Asia/Shanghai 换算，而不是丢弃偏移")
    void utcInputIsConvertedToShanghai() throws Exception {
        LocalDateTime utc = objectMapper.readValue("\"2026-12-01T00:00:00Z\"", LocalDateTime.class);

        assertThat(utc).isEqualTo(LocalDateTime.of(2026, 12, 1, 8, 0, 0));
    }

    @Test
    @DisplayName("非 +08:00 偏移按 Asia/Shanghai 换算")
    void nonShanghaiOffsetIsConverted() throws Exception {
        LocalDateTime tokyo = objectMapper.readValue("\"2026-12-01T09:00:00+09:00\"", LocalDateTime.class);

        assertThat(tokyo).isEqualTo(LocalDateTime.of(2026, 12, 1, 8, 0, 0));
    }

    @Test
    @DisplayName("空白输入返回 null")
    void blankInputDeserializesToNull() throws Exception {
        assertThat(objectMapper.readValue("\"\"", LocalDateTime.class)).isNull();
        assertThat(objectMapper.readValue("\"   \"", LocalDateTime.class)).isNull();
    }
}
