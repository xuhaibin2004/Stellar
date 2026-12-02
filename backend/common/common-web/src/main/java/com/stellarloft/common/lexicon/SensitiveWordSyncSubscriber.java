package com.stellarloft.common.lexicon;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stellarloft.moderation.api.SensitiveWordSyncSignal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;

import java.nio.charset.StandardCharsets;

/**
 * 订阅 {@code stellar:sensitive-words:reload}，把版本号信号交给协调器。
 *
 * <p><b>容错纪律</b>：解析失败只记 {@code debug} 并返回。Redis 的订阅回调跑在容器自己的线程上，
 * 一条坏消息（别的系统误发、版本不兼容、被截断的载荷）若抛异常，会打断整条订阅链路，
 * 让本实例从此收不到任何热更新——这正是「一个坏帧搞挂全站同步」的经典事故。
 *
 * <p>过不过滤旧版本由 {@link SensitiveWordSyncCoordinator#onSignal} 负责（它拿得到本地版本号），
 * 本类不做业务判断，只做「解析 + 转发」。
 */
@Slf4j
@RequiredArgsConstructor
public class SensitiveWordSyncSubscriber implements MessageListener {

    private final ObjectMapper objectMapper;
    private final SensitiveWordSyncCoordinator coordinator;

    @Override
    public void onMessage(Message message, byte[] pattern) {
        if (message == null || message.getBody() == null) {
            return;
        }
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            SensitiveWordSyncSignal signal = objectMapper.readValue(body, SensitiveWordSyncSignal.class);
            if (signal == null) {
                return;
            }
            coordinator.onSignal(signal.version(), signal.reason());
        } catch (Exception e) {
            // 只打消息长度与异常摘要，绝不打印载荷正文（虽然载荷里没有词条，也不该养成打印的习惯）
            log.debug("词库广播消息解析失败，已忽略: len={}, error={}", body.length(), e.getMessage());
        }
    }
}
