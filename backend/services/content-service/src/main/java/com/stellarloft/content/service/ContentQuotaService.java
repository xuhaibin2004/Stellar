package com.stellarloft.content.service;

import com.stellarloft.content.api.QuotaType;
import com.stellarloft.content.domain.service.QuotaPolicy;
import com.stellarloft.content.map.ContentQuotaMapper;
import com.stellarloft.identity.api.ReputationLevel;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * 每日创作配额占位：数据库条件更新 + 唯一键兜底，保证多实例并发不超限。
 *
 * <p>必须在内容写事务内调用；内容插入失败时事务回滚会一并撤销配额占位。
 */
@Service
public class ContentQuotaService {

    static final ZoneId QUOTA_ZONE = ZoneId.of("Asia/Shanghai");
    private final ContentQuotaMapper quotaMapper;
    private final Clock clock;

    @Autowired
    public ContentQuotaService(ContentQuotaMapper quotaMapper) {
        this(quotaMapper, Clock.system(QUOTA_ZONE));
    }

    /** 单测注入固定时钟 */
    ContentQuotaService(ContentQuotaMapper quotaMapper, Clock clock) {
        this.quotaMapper = quotaMapper;
        this.clock = clock.withZone(QUOTA_ZONE);
    }

    public void checkAvailable(Long userId, ReputationLevel level, QuotaType type) {
        int limit = level.limitOf(type);
        if (limit <= 0 || quotaMapper.isExhausted(userId, LocalDate.now(clock), type.name(), limit)) {
            throw QuotaPolicy.exceeded(level, type);
        }
    }

    @Transactional
    public void reserve(Long userId, ReputationLevel level, QuotaType type) {
        int limit = level.limitOf(type);
        if (limit <= 0) {
            throw QuotaPolicy.exceeded(level, type);
        }
        LocalDate quotaDate = LocalDate.now(clock);
        if (quotaMapper.incrementIfBelow(userId, quotaDate, type.name(), limit) == 1) {
            return;
        }
        try {
            if (quotaMapper.insertInitial(userId, quotaDate, type.name()) == 1) {
                return;
            }
        } catch (DuplicateKeyException ignored) {
            // 并发首次占位：另一个事务已插入，重试条件更新
        }
        if (quotaMapper.incrementIfBelow(userId, quotaDate, type.name(), limit) != 1) {
            throw QuotaPolicy.exceeded(level, type);
        }
    }
}
