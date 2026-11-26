package com.stellarloft.notification.service;

import com.stellarloft.notification.vo.NotificationPreferenceResponse;
import com.stellarloft.notification.dto.UpdateNotificationPreferenceRequest;

/**
 * 通知偏好：读取（不建行）/ 全量覆盖 upsert / 创建时过滤判定。
 */
public interface NotificationPreferenceService {

    /** 读取偏好；无行返回全 true，不建行 */
    NotificationPreferenceResponse get(Long userId);

    /** 全量覆盖并 upsert；返回从数据库重读后的值 */
    NotificationPreferenceResponse update(Long userId, UpdateNotificationPreferenceRequest request);

    /**
     * 该类型通知是否允许投递给该用户。
     * 治理 / 安全类与未知类型恒 true（不可关闭 / 向前兼容）；无偏好行恒 true。
     */
    boolean isEnabled(Long userId, String notificationType);
}