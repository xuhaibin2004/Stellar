package com.stellarloft.notification.service;

import com.stellarloft.common.api.PageResult;
import com.stellarloft.notification.vo.GenerateDigestResponse;
import com.stellarloft.notification.vo.NotificationDigestDetailResponse;
import com.stellarloft.notification.vo.NotificationDigestSettingResponse;
import com.stellarloft.notification.vo.NotificationDigestSummaryResponse;
import com.stellarloft.notification.dto.UpdateNotificationDigestSettingRequest;

import java.time.LocalDateTime;

public interface NotificationDigestService {

    /** 无设置行时返回默认值（enabled=false / DAILY / 9 / 1），不写库 */
    NotificationDigestSettingResponse getSetting(Long userId);

    /** 全量覆盖 upsert；并发首次写入撞 uk_user 时退化为条件 UPDATE */
    NotificationDigestSettingResponse updateSetting(Long userId, UpdateNotificationDigestSettingRequest request);

    PageResult<NotificationDigestSummaryResponse> listDigests(Long userId, int page, int pageSize);

    /** 他人的摘要与不存在同为 404/20004，不泄漏存在性 */
    NotificationDigestDetailResponse getDigest(Long userId, Long digestId);

    /** 手动生成：忽略 enabled；同一小时已有摘要时返回该摘要且 created=false */
    GenerateDigestResponse generateNow(Long userId, LocalDateTime now);

    /**
     * 定时生成：只处理「开启 + 小时 / 星期匹配 + 本小时未生成」的用户。
     *
     * @return 本次是否新建了摘要（空窗口 / 已存在 / 抢占失败都返回 false）
     */
    boolean generateScheduled(Long userId, LocalDateTime now);
}