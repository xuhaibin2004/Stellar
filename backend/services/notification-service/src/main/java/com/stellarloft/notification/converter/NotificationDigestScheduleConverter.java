package com.stellarloft.notification.converter;

import com.stellarloft.notification.entity.NotificationDigestSchedule;
import com.stellarloft.notification.map.NotificationDigestScheduleRow;

/** 摘要调度 DB Row 到实体的唯一转换入口，并校验持久化状态枚举。 */
public final class NotificationDigestScheduleConverter {

    private NotificationDigestScheduleConverter() {
    }

    public static NotificationDigestSchedule toEntity(NotificationDigestScheduleRow row) {
        if (row == null) {
            return null;
        }
        NotificationDigestSchedule schedule = new NotificationDigestSchedule();
        schedule.setId(row.id());
        schedule.setPeriod(row.period());
        schedule.setLastUserId(row.lastUserId());
        schedule.setStatus(Status.fromDatabase(row.status()).name());
        schedule.setLeaseOwner(row.leaseOwner());
        schedule.setLeaseUntil(row.leaseUntil());
        schedule.setUpdatedAt(row.updatedAt());
        return schedule;
    }

    /** 数据库只接受这三种状态；未知值必须显式失败，不能静默按 IDLE 继续调度。 */
    public enum Status {
        IDLE,
        RUNNING,
        DONE;

        public static Status fromDatabase(String value) {
            if (value == null || value.isBlank()) {
                return IDLE;
            }
            try {
                return valueOf(value.trim().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("未知的通知摘要调度状态");
            }
        }
    }
}
