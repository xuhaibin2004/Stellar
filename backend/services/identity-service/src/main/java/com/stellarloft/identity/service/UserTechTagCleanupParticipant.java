package com.stellarloft.identity.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.entity.UserTechTag;
import com.stellarloft.identity.map.UserTechTagMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 注销参与者（order=90）：删除用户技术栈标签关联行。
 */
@Component
@RequiredArgsConstructor
public class UserTechTagCleanupParticipant implements UserDeletionParticipant {

    private final UserTechTagMapper userTechTagMapper;

    @Override
    public int order() {
        return 90;
    }

    @Override
    public String name() {
        return "user-tech-tag-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        userTechTagMapper.delete(new LambdaQueryWrapper<UserTechTag>()
                .eq(UserTechTag::getUserId, userId));
    }
}