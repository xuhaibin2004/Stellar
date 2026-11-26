package com.stellarloft.common.remote;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.moderation.api.ModerationTargetHandler;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 各领域服务暴露内部处置目标端点时的公共分派器：按 {@link ModerationTargetHandler#targetType()} 索引本地处理器。
 */
public class ModerationTargetDispatcher {

    private final Map<String, ModerationTargetHandler> handlers;

    public ModerationTargetDispatcher(List<ModerationTargetHandler> handlerList) {
        Map<String, ModerationTargetHandler> map = new HashMap<>();
        if (handlerList != null) {
            for (ModerationTargetHandler handler : handlerList) {
                if (map.put(handler.targetType(), handler) != null) {
                    throw new IllegalStateException("处置处理器重复注册: " + handler.targetType());
                }
            }
        }
        this.handlers = Map.copyOf(map);
    }

    /** 按目标类型获取本地处理器；未知或非本服务所属类型抛 10001 参数错误 */
    public ModerationTargetHandler of(String targetType) {
        ModerationTargetHandler handler = targetType == null ? null : handlers.get(targetType);
        if (handler == null) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不支持的处置目标类型: " + targetType);
        }
        return handler;
    }
}
