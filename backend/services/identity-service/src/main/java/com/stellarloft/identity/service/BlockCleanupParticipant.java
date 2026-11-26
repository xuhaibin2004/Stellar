package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.map.UserBlockMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 注销参与者（order=60）：双向删除拉黑关系。
 */
@Component
@RequiredArgsConstructor
public class BlockCleanupParticipant implements UserDeletionParticipant {

    private final UserBlockMapper userBlockMapper;

    @Override
    public int order() {
        return 60;
    }

    @Override
    public String name() {
        return "block-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        userBlockMapper.delete(new LambdaQueryWrapper<UserBlock>()
                .eq(UserBlock::getBlockerId, userId)
                .or()
                .eq(UserBlock::getBlockedId, userId));
    }
}