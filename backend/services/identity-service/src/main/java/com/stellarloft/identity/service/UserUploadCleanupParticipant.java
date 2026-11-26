package com.stellarloft.identity.service;

import com.stellarloft.common.storage.FileStorage;
import com.stellarloft.identity.api.UserDeletionParticipant;
import com.stellarloft.identity.entity.User;
import com.stellarloft.identity.map.UserMapper;
import com.stellarloft.identity.map.UserUploadMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.List;

/** 注销参与者（order=96）：删除头像与 identity 侧上传登记（必须在匿名化前执行）。 */
@Slf4j
@Component
@RequiredArgsConstructor
public class UserUploadCleanupParticipant implements UserDeletionParticipant {

    private final UserMapper userMapper;
    private final UserUploadMapper userUploadMapper;
    private final FileStorage fileStorage;

    @Override
    public int order() {
        return 96;
    }

    @Override
    public String name() {
        return "user-upload-cleanup";
    }

    @Override
    public void deleteUserData(Long userId) {
        User user = userMapper.selectById(userId);
        List<String> paths = new ArrayList<>();
        if (user != null && user.getAvatarUrl() != null) {
            paths.add(user.getAvatarUrl());
        }
        paths.addAll(userUploadMapper.findPaths(userId, "identity"));
        userUploadMapper.deleteByUser(userId, "identity");
        // DB 行随事务提交/回滚；文件删除只在提交后执行，避免回滚后头像指向已删文件
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    paths.forEach(UserUploadCleanupParticipant.this::deleteQuietly);
                }
            });
        } else {
            paths.forEach(this::deleteQuietly);
        }
    }

    private void deleteQuietly(String path) {
        try {
            fileStorage.delete(path);
        } catch (Exception e) {
            log.warn("头像/上传文件删除失败: path={}, err={}", path, e.getClass().getSimpleName());
        }
    }
}
