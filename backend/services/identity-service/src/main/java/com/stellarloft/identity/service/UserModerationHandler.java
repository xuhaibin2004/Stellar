package com.stellarloft.identity.service;

import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import com.stellarloft.identity.api.UserFacade;
import com.stellarloft.identity.api.UserRef;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 用户举报快照 SPI 实现（归属 user）；用户不支持内容类 adminRef / 标志 / 删除 / 审核。
 */
@Component
@RequiredArgsConstructor
public class UserModerationHandler implements ModerationTargetHandler {

    private final UserFacade userFacade;

    @Override
    public String targetType() {
        return ReportTargetType.USER;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        UserRef ref = userFacade.reportRef(targetId);
        return new TargetSnapshot(ref.id(), ref.nickname(), null);
    }
}