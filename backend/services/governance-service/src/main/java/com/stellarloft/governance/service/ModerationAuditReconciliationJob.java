package com.stellarloft.governance.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.stellarloft.governance.entity.ModerationLog;
import com.stellarloft.governance.map.ModerationLogMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.dao.DataAccessException;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 审计对账：远端结果未知的滞留 PENDING 行标记 UNKNOWN，避免长期占用与误读。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class ModerationAuditReconciliationJob {

    private static final int STALE_MINUTES = 5;
    private static final int BATCH = 100;

    private final ModerationLogMapper moderationLogMapper;
    private final ModerationLogService moderationLogService;

    @Scheduled(fixedDelay = 300_000)
    public void reconcile() {
        List<ModerationLog> stale;
        try {
            stale = moderationLogMapper.selectList(
                    new LambdaQueryWrapper<ModerationLog>()
                            .eq(ModerationLog::getStatus, "PENDING")
                            .lt(ModerationLog::getCreatedAt, LocalDateTime.now().minusMinutes(STALE_MINUTES))
                            .orderByAsc(ModerationLog::getId)
                            .last("LIMIT " + BATCH));
        } catch (DataAccessException e) {
            log.warn("审计对账跳过：{}", e.getMessage());
            return;
        }
        for (ModerationLog row : stale) {
            moderationLogService.markUnknown(row.getId(),
                    "远端动作结果未知（超过 " + STALE_MINUTES + " 分钟未完成），需人工核对");
            log.error("治理审计滞留 PENDING 已标记 UNKNOWN: id={}, action={}, target={}:{}",
                    row.getId(), row.getAction(), row.getTargetType(), row.getTargetId());
        }
    }
}
