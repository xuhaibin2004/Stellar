package com.stellarloft.common.config;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import org.springframework.boot.autoconfigure.jackson.Jackson2ObjectMapperBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * 全局 Jackson 配置：
 * 1. Long（含基本型 long）统一序列化为字符串 —— 雪花 ID 超过 JS 安全整数范围，前端类型里 ID 用 string；
 * 2. LocalDateTime 统一输出为 ISO-8601 带时区偏移（按 Asia/Shanghai），如 2026-11-08T12:00:00+08:00；
 *    反序列化兼容带偏移与不带偏移两种输入。
 */
@Configuration
public class JacksonConfig {

    /** 与数据库/运行时时区约定一致 */
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");

    @Bean
    public Jackson2ObjectMapperBuilderCustomizer stellarJacksonCustomizer() {
        return builder -> builder
                .serializerByType(Long.class, ToStringSerializer.instance)
                .serializerByType(Long.TYPE, ToStringSerializer.instance)
                .serializerByType(LocalDateTime.class, new LocalDateTimeSerializer())
                .deserializerByType(LocalDateTime.class, new LocalDateTimeDeserializer());
    }

    /** LocalDateTime → ISO-8601 带偏移字符串 */
    static class LocalDateTimeSerializer extends JsonSerializer<LocalDateTime> {

        @Override
        public void serialize(LocalDateTime value, JsonGenerator gen, SerializerProvider serializers) throws IOException {
            gen.writeString(value.atZone(ZONE).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME));
        }
    }

    /** ISO-8601 带偏移或不带偏移字符串 → LocalDateTime */
    static class LocalDateTimeDeserializer extends JsonDeserializer<LocalDateTime> {

        @Override
        public LocalDateTime deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            String text = p.getText();
            if (text == null || text.isBlank()) {
                return null;
            }
            try {
                // 必须换算到 ZONE 再取 LocalDateTime：toLocalDateTime() 会原样丢弃偏移，
                // 传 "2026-12-01T00:00:00Z" 会得到 00:00 而不是北京时间的 08:00。
                return OffsetDateTime.parse(text).atZoneSameInstant(ZONE).toLocalDateTime();
            } catch (DateTimeParseException ignored) {
                // 兼容不带偏移的输入（如 "2026-11-08T12:00:00"）
                return LocalDateTime.parse(text);
            }
        }
    }
}
