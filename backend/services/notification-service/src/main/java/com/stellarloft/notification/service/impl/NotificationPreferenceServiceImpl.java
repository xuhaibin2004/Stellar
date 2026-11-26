package com.stellarloft.notification.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.vo.NotificationPreferenceResponse;
import com.stellarloft.notification.dto.UpdateNotificationPreferenceRequest;
import com.stellarloft.notification.converter.NotificationPreferenceConverter;
import com.stellarloft.notification.entity.NotificationPreference;
import com.stellarloft.notification.map.NotificationPreferenceMapper;
import com.stellarloft.notification.service.NotificationPreferenceService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 通知偏好实现。
 *
 * <p>「无行 = 全开」贯穿三处：GET、isEnabled、update 的首次写入。
 * 偏好只在通知<b>创建时</b>过滤（{@code NotificationServiceImpl.persist} 第一行），
 * 因此关闭期间不落库、重新打开不补发，历史通知原样保留。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationPreferenceServiceImpl implements NotificationPreferenceService {

    private final NotificationPreferenceMapper preferenceMapper;

    @Override
    public NotificationPreferenceResponse get(Long userId) {
        NotificationPreference row = find(userId);
        return row == null ? allEnabled() : toResponse(row);
    }

    @Override
    @Transactional
    public NotificationPreferenceResponse update(Long userId, UpdateNotificationPreferenceRequest request) {
        NotificationPreference existing = find(userId);
        if (existing == null) {
            NotificationPreference fresh = new NotificationPreference();
            fresh.setUserId(userId);
            apply(fresh, request);
            try {
                preferenceMapper.insert(fresh);
            } catch (DuplicateKeyException e) {
                // 并发首次 PUT 撞 uk_user：重查再更新；重查仍不可见时用条件 UPDATE 兜底
                // （UPDATE 是当前读，能看到并发已提交的行）
                handleConcurrentInsert(userId, request);
            }
        } else {
            apply(existing, request);
            preferenceMapper.updateById(existing);
        }
        // 从数据库重读，确保返回值与实际落库一致
        return get(userId);
    }

    @Override
    public boolean isEnabled(Long userId, String notificationType) {
        SwitchKey key = categoryOf(notificationType);
        if (key == null) {
            // 治理 / 安全类（REPORT_RESULT / CONTENT_MODERATED / ACCOUNT_PUNISHED /
            // CONTENT_REVIEWED / SYSTEM）与未知类型恒 true
            return true;
        }
        NotificationPreference row = find(userId);
        if (row == null) {
            return true;
        }
        return switch (key) {
            case MENTION -> enabled(row.getMentionEnabled());
            case COMMENT -> enabled(row.getCommentEnabled());
            case INTERACTION -> enabled(row.getInteractionEnabled());
            case FOLLOW -> enabled(row.getFollowEnabled());
            case QA -> enabled(row.getQaEnabled());
            case BADGE -> enabled(row.getBadgeEnabled());
        };
    }

    // ===== 内部辅助 =====

    /** 通知类型 → 六个开关之一；治理 / 安全 / 未知类型返回 null（恒 true）。只用常量，禁止字面量漂移 */
    private static SwitchKey categoryOf(String type) {
        if (type == null) {
            return null;
        }
        return switch (type) {
            case Notification.TYPE_MENTION -> SwitchKey.MENTION;
            case Notification.TYPE_COMMENT_POST, Notification.TYPE_REPLY_COMMENT,
                 Notification.TYPE_ANSWER_COMMENT, Notification.TYPE_REPLY_ANSWER_COMMENT,
                 Notification.TYPE_COMMENT_QUESTION, Notification.TYPE_REPLY_QUESTION_COMMENT ->
                SwitchKey.COMMENT;
            case Notification.TYPE_LIKE_POST, Notification.TYPE_FAVORITE_POST -> SwitchKey.INTERACTION;
            case Notification.TYPE_VOTE_ANSWER, Notification.TYPE_VOTE_ANSWER_COMMENT,
                 Notification.TYPE_VOTE_QUESTION_COMMENT, Notification.TYPE_VOTE_POST_COMMENT -> SwitchKey.INTERACTION;
            case Notification.TYPE_FOLLOW_USER -> SwitchKey.FOLLOW;
            case Notification.TYPE_ANSWER_QUESTION, Notification.TYPE_ACCEPT_ANSWER -> SwitchKey.QA;
            case Notification.TYPE_BADGE_EARNED -> SwitchKey.BADGE;
            default -> null;
        };
    }

    private enum SwitchKey {
        MENTION, COMMENT, INTERACTION, FOLLOW, QA, BADGE
    }

    private void handleConcurrentInsert(Long userId, UpdateNotificationPreferenceRequest request) {
        NotificationPreference winner = find(userId);
        if (winner != null) {
            apply(winner, request);
            preferenceMapper.updateById(winner);
            return;
        }
        preferenceMapper.update(null, new LambdaUpdateWrapper<NotificationPreference>()
                .eq(NotificationPreference::getUserId, userId)
                .set(NotificationPreference::getMentionEnabled, NotificationPreferenceConverter.toFlag(request.mentionEnabled()))
                .set(NotificationPreference::getCommentEnabled, NotificationPreferenceConverter.toFlag(request.commentEnabled()))
                .set(NotificationPreference::getInteractionEnabled, NotificationPreferenceConverter.toFlag(request.interactionEnabled()))
                .set(NotificationPreference::getFollowEnabled, NotificationPreferenceConverter.toFlag(request.followEnabled()))
                .set(NotificationPreference::getQaEnabled, NotificationPreferenceConverter.toFlag(request.qaEnabled()))
                .set(NotificationPreference::getBadgeEnabled, NotificationPreferenceConverter.toFlag(request.badgeEnabled())));
        log.debug("通知偏好并发首次写入由条件更新兜底: userId={}", userId);
    }

    private NotificationPreference find(Long userId) {
        if (userId == null) {
            return null;
        }
        return preferenceMapper.selectOne(new LambdaQueryWrapper<NotificationPreference>()
                .eq(NotificationPreference::getUserId, userId));
    }

    private static void apply(NotificationPreference row, UpdateNotificationPreferenceRequest request) {
        row.setMentionEnabled(NotificationPreferenceConverter.toFlag(request.mentionEnabled()));
        row.setCommentEnabled(NotificationPreferenceConverter.toFlag(request.commentEnabled()));
        row.setInteractionEnabled(NotificationPreferenceConverter.toFlag(request.interactionEnabled()));
        row.setFollowEnabled(NotificationPreferenceConverter.toFlag(request.followEnabled()));
        row.setQaEnabled(NotificationPreferenceConverter.toFlag(request.qaEnabled()));
        row.setBadgeEnabled(NotificationPreferenceConverter.toFlag(request.badgeEnabled()));
    }

    private static boolean enabled(Integer value) {
        // NULL 视为开启（列有 DEFAULT 1，正常数据不会发生；防御式处理）
        return value == null || value == 1;
    }

    private static NotificationPreferenceResponse allEnabled() {
        return NotificationPreferenceConverter.allEnabled();
    }

    private static NotificationPreferenceResponse toResponse(NotificationPreference row) {
        return NotificationPreferenceConverter.toResponse(row);
    }
}