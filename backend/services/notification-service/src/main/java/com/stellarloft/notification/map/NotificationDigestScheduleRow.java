package com.stellarloft.notification.map;

import java.time.LocalDateTime;

/** 摘要调度单行的数据库投影；经 converter 校验状态后再进入领域实体。 */
public record NotificationDigestScheduleRow(Long id,
                                            LocalDateTime period,
                                            Long lastUserId,
                                            String status,
                                            String leaseOwner,
                                            LocalDateTime leaseUntil,
                                            LocalDateTime updatedAt) {
}
