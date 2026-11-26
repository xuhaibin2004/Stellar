package com.stellarloft.notification.service;

import com.stellarloft.notification.vo.MessageRef;
import com.stellarloft.moderation.api.ModerationTargetHandler;
import com.stellarloft.moderation.api.ReportTargetType;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 私信处置与举报快照 SPI 实现（归属 message）。
 * snapshot 返回原文，80 字截断留在 moderation 侧的 ReportServiceImpl。
 */
@Component
@RequiredArgsConstructor
public class MessageModerationHandler implements ModerationTargetHandler {

    private final MessageService messageService;

    @Override
    public String targetType() {
        return ReportTargetType.MESSAGE;
    }

    @Override
    public TargetSnapshot snapshot(Long targetId, Long reporterId) {
        MessageRef ref = messageService.reportRef(targetId, reporterId);
        return new TargetSnapshot(ref.senderId(), ref.excerpt(), ref.conversationId());
    }

    @Override
    public AdminTargetRef adminRef(Long targetId) {
        MessageRef ref = messageService.adminRef(targetId);
        return new AdminTargetRef(ref.id(), ref.senderId(), null, ref.status(),
                null, null, null,
                new TargetParents(null, null, null, null, null, null));
    }

    @Override
    public void delete(Long targetId) {
        messageService.adminDelete(targetId);
    }
}
