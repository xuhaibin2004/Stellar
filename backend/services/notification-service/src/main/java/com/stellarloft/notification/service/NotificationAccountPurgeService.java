package com.stellarloft.notification.service;

import com.stellarloft.identity.api.UserDeletionParticipant;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;

/** 通知域账号注销清理：按 order 依次执行私信与通知清理器。 */
@Slf4j
@Service
public class NotificationAccountPurgeService {

    private final List<UserDeletionParticipant> participants;

    public NotificationAccountPurgeService(List<UserDeletionParticipant> participants) {
        this.participants = participants.stream()
                .sorted(Comparator.comparingInt(UserDeletionParticipant::order))
                .toList();
    }

    @Transactional
    public void purge(Long userId) {
        for (UserDeletionParticipant participant : participants) {
            participant.deleteUserData(userId);
        }
        log.info("通知域账号清理完成: userId={}, participants={}", userId, participants.size());
    }
}
