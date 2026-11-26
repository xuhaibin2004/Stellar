package com.stellarloft.content.support.view;

import java.time.LocalDate;

/**
 * 待落库的按日浏览行。
 *
 * @param viewDate 服务器时区自然日
 * @param contentId 帖子 / 问题 ID
 * @param viewerKey {@code u:{userId}} 或 {@code g:{sha256(ip)}}
 */
public record ViewDailyRow(LocalDate viewDate, long contentId, String viewerKey) {
}
