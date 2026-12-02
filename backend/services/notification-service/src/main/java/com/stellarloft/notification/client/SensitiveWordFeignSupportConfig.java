package com.stellarloft.notification.client;

import feign.Logger;
import feign.Request;
import feign.RequestInterceptor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.util.StringUtils;

import java.util.concurrent.TimeUnit;

/**
 * 词库快照 Feign 专属子上下文：内部令牌 + <b>短超时</b>。
 *
 * <p><b>为什么不复用 {@link UserFeignSupportConfig}</b>：那个类刻意不配超时，用的是 Feign 默认值
 * （连接 10s / 读 60s）。而词库同步的对账周期是 {@code stellar.moderation.sensitive-lexicon.sync-interval-ms}
 * （默认 30s）——一次卡住的读请求会让本实例的词库收敛停滞整整两轮，与「Redis 不可用时 ≤30s 收敛」
 * 的承诺直接冲突。
 *
 * <p><b>10 秒读超时的依据</b>：快照端点在「版本未变」时只读单行版本表就返回（O(1)），
 * 真正全量时最多 5000 条启用词条（约 200KB JSON）。10 秒对这两条路径都是宽松上界，
 * 同时严格小于 30 秒对账周期，保证「一次超时不会拖过下一轮」。
 *
 * <p><b>刻意不加 {@code @Configuration}</b>：与 {@link UserFeignSupportConfig} 同理，
 * 它只应被 Feign 的 child context 加载；一旦被组件扫描进主上下文，这个拦截器就会作用到
 * 本服务所有 Feign 客户端上（包括拉黑校验与邮件入队）。
 */
public class SensitiveWordFeignSupportConfig {

    static final String INTERNAL_TOKEN_HEADER = "X-Internal-Token";

    @Bean
    public RequestInterceptor sensitiveWordInternalTokenRequestInterceptor(
            @Value("${stellar.internal.token:}") String token) {
        return template -> {
            if (StringUtils.hasText(token)) {
                template.header(INTERNAL_TOKEN_HEADER, token);
            }
        };
    }

    /**
     * 日志级别固定 {@code NONE}：快照响应体里有<b>归一化后的词条明文</b>。
     * Feign 的 {@code FULL} 级别会把响应体整段打进 DEBUG 日志——那等于把整张敏感词表写进磁盘。
     */
    @Bean
    public Logger.Level sensitiveWordFeignLoggerLevel() {
        return Logger.Level.NONE;
    }

    @Bean
    public Request.Options sensitiveWordFeignOptions() {
        return new Request.Options(2, TimeUnit.SECONDS, 10, TimeUnit.SECONDS, true);
    }
}
