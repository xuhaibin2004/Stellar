package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.cache.BlockCache;
import com.stellarloft.identity.entity.UserBlock;
import com.stellarloft.identity.map.UserBlockMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 注销参与者（order=60）：双向删除拉黑关系。
 */
@Component
@RequiredArgsConstructor
public class BlockCleanupParticipant implements UserDeletionParticipant {

    private final UserBlockMapper userBlockMapper;
    private final BlockCache blockCache;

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
        // 删除前先查出受影响的双方：注销后这些缓存键对应的关系已不存在，必须主动驱逐
        List<UserBlock> affected = userBlockMapper.selectList(new LambdaQueryWrapper<UserBlock>()
                .select(UserBlock::getBlockerId, UserBlock::getBlockedId)
                .and(w -> w.eq(UserBlock::getBlockerId, userId)
                        .or()
                        .eq(UserBlock::getBlockedId, userId)));
        Set<Long> affectedUserIds = new LinkedHashSet<>();
        for (UserBlock row : affected) {
            if (row.getBlockerId() != null) {
                affectedUserIds.add(row.getBlockerId());
            }
            if (row.getBlockedId() != null) {
                affectedUserIds.add(row.getBlockedId());
            }
        }
        userBlockMapper.delete(new LambdaQueryWrapper<UserBlock>()
                .eq(UserBlock::getBlockerId, userId)
                .or()
                .eq(UserBlock::getBlockedId, userId));
        blockCache.evictUsersAfterCommit(affectedUserIds);
    }
}
