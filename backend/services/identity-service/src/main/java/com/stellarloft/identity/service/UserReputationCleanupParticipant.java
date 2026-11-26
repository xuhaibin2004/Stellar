package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.entity.ReputationLog;
import com.stellarloft.identity.entity.UserBadge;
import com.stellarloft.identity.map.ReputationLogMapper;
import com.stellarloft.identity.map.UserBadgeMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 注销参与者（order=95）：删除声望账本与用户徽章。 */
@Component
@RequiredArgsConstructor
public class UserReputationCleanupParticipant implements UserDeletionParticipant {

    private final ReputationLogMapper reputationLogMapper;
    private final UserBadgeMapper userBadgeMapper;

    @Override
    public int order() {
        return 95;
    }

    @Override
    public String name() {
        return "user-reputation-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        reputationLogMapper.delete(new LambdaQueryWrapper<ReputationLog>()
                .eq(ReputationLog::getUserId, userId));
        userBadgeMapper.delete(new LambdaQueryWrapper<UserBadge>()
                .eq(UserBadge::getUserId, userId));
    }
}
