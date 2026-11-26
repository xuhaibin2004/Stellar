package com.stellarloft.content.domain.service;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.content.api.QuotaType;
import com.stellarloft.identity.api.ReputationLevel;

/**
 * 每日创作配额文案（纯函数）。
 *
 * <p>实际占位由 {@code ContentQuotaService} 在数据库事务内完成；本类只负责
 * 生成统一超限异常。文案含当前等级与上限，前端拦截器会直接 toast。
 *
 * <p>静态方法便于单测；不含任何状态与依赖。
 */
public final class QuotaPolicy {

    private QuotaPolicy() {
    }

    /** 配额占位失败时统一生成 429 文案。 */
    public static BizException exceeded(ReputationLevel level, QuotaType type) {
        int limit = level.limitOf(type);
        return new BizException(ErrorCode.TOO_MANY_REQUESTS,
                "今日" + type.noun() + "已达上限（Lv." + level.level() + " 每日 " + limit + " "
                        + type.unit() + "），明天再来或提升等级");
    }
}
