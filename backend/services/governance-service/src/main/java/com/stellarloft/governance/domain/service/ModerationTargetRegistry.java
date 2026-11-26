package com.stellarloft.governance.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 处置目标处理器注册表：唯一 fail-fast 校验点。
 * 启动期确保 {@link ReportTargetType#ALL} 八个目标类型全部已注册且无重复，否则直接启动失败。
 */
@Component
public class ModerationTargetRegistry {

    private final Map<String, ModerationTargetHandler> handlers;

    public ModerationTargetRegistry(List<ModerationTargetHandler> handlerList) {
        Map<String, ModerationTargetHandler> map = new HashMap<>();
        for (ModerationTargetHandler handler : handlerList) {
            if (map.put(handler.targetType(), handler) != null) {
                throw new IllegalStateException("处置处理器重复注册: " + handler.targetType());
            }
        }
        List<String> missing = ReportTargetType.ALL.stream()
                .filter(type -> !map.containsKey(type))
                .toList();
        if (!missing.isEmpty()) {
            throw new IllegalStateException("处置处理器缺失目标类型: " + missing);
        }
        this.handlers = Map.copyOf(map);
    }

    /** 按目标类型获取处理器；未知类型返回 400/10001 */
    public ModerationTargetHandler of(String targetType) {
        ModerationTargetHandler handler = targetType == null ? null : handlers.get(targetType);
        if (handler == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "举报目标类型不合法");
        }
        return handler;
    }
}