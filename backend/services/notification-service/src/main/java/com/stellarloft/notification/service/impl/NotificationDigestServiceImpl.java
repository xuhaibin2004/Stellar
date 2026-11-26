package com.stellarloft.notification.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.web.PageResults;
import com.stellarloft.notification.vo.GenerateDigestResponse;
import com.stellarloft.notification.vo.NotificationDigestDetailResponse;
import com.stellarloft.notification.vo.NotificationDigestItemResponse;
import com.stellarloft.notification.vo.NotificationDigestSettingResponse;
import com.stellarloft.notification.vo.NotificationDigestSummaryResponse;
import com.stellarloft.notification.dto.UpdateNotificationDigestSettingRequest;
import com.stellarloft.notification.entity.NotificationDigest;
import com.stellarloft.notification.entity.NotificationDigestItem;
import com.stellarloft.notification.entity.NotificationDigestSetting;
import com.stellarloft.notification.event.DigestGeneratedEvent;
import com.stellarloft.notification.map.NotificationDigestItemMapper;
import com.stellarloft.notification.map.NotificationDigestMapper;
import com.stellarloft.notification.map.NotificationDigestSettingMapper;
import com.stellarloft.notification.support.DigestGroupRow;
import com.stellarloft.notification.service.NotificationDigestService;
import com.stellarloft.notification.domain.service.DigestAggregator;
import com.stellarloft.notification.domain.service.DigestContentBuilder;
import com.stellarloft.notification.converter.NotificationDigestConverter;
import com.stellarloft.notification.domain.service.DigestFrequency;
import com.stellarloft.notification.domain.service.DigestGroup;
import com.stellarloft.notification.domain.service.DigestGroupKey;
import com.stellarloft.notification.domain.service.DigestWindow;
import com.stellarloft.notification.vo.NotificationResponse;
import com.stellarloft.notification.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationDigestServiceImpl implements NotificationDigestService {

    private final NotificationDigestSettingMapper settingMapper;
    private final NotificationDigestMapper digestMapper;
    private final NotificationDigestItemMapper itemMapper;
    private final NotificationService notificationService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public NotificationDigestSettingResponse getSetting(Long userId) {
        NotificationDigestSetting row = findSetting(userId);
        return row == null ? defaults() : toSettingResponse(row);
    }

    @Override
    @Transactional
    public NotificationDigestSettingResponse updateSetting(Long userId,
                                                           UpdateNotificationDigestSettingRequest request) {
        NotificationDigestSetting existing = findSetting(userId);
        if (existing == null) {
            NotificationDigestSetting fresh = new NotificationDigestSetting();
            fresh.setUserId(userId);
            apply(fresh, request);
            try {
                settingMapper.insert(fresh);
            } catch (DuplicateKeyException e) {
                // 并发首次 PUT 撞 uk_user：条件 UPDATE 是当前读，能看到并发已提交的行
                applyUpdate(userId, request);
            }
        } else {
            applyUpdate(userId, request);
        }
        return getSetting(userId);
    }

    @Override
    public PageResult<NotificationDigestSummaryResponse> listDigests(Long userId, int page, int pageSize) {
        Page<NotificationDigest> result = digestMapper.selectPage(new Page<>(page, pageSize),
                Wrappers.<NotificationDigest>lambdaQuery()
                        .eq(NotificationDigest::getUserId, userId)
                        .orderByDesc(NotificationDigest::getPeriodEnd)
                        .orderByDesc(NotificationDigest::getId));
        return PageResults.from(result.convert(this::toSummary));
    }

    @Override
    public NotificationDigestDetailResponse getDigest(Long userId, Long digestId) {
        NotificationDigest digest = Optional.ofNullable(digestMapper.selectById(digestId))
                // 不是自己的摘要 → 与不存在同样处理（404，不泄漏存在性）
                .filter(row -> row.getUserId().equals(userId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "摘要不存在"));
        return toDetail(digest);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public GenerateDigestResponse generateNow(Long userId, LocalDateTime now) {
        NotificationDigestSetting setting = findSetting(userId);
        DigestFrequency frequency = setting == null
                ? DigestFrequency.DAILY
                : DigestFrequency.parse(setting.getFrequency());
        return generateInternal(userId, frequency, now, false);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public boolean generateScheduled(Long userId, LocalDateTime now) {
        NotificationDigestSetting setting = findSetting(userId);
        if (setting == null || !enabled(setting)) {
            return false;
        }
        DigestFrequency frequency = DigestFrequency.parse(setting.getFrequency());
        if (setting.getDeliveryHour() == null || setting.getDeliveryHour() != now.getHour()) {
            return false;
        }
        if (frequency == DigestFrequency.WEEKLY
                && !Objects.equals(setting.getDeliveryDayOfWeek(), now.getDayOfWeek().getValue())) {
            return false;
        }
        LocalDateTime slotStart = now.truncatedTo(ChronoUnit.HOURS);
        // 条件抢占：0 行 = 另一个实例已经处理过本小时
        if (settingMapper.claim(userId, now, slotStart) == 0) {
            return false;
        }
        return generateInternal(userId, frequency, now, true).created();
    }

    // ===== 内部 =====

    private GenerateDigestResponse generateInternal(Long userId, DigestFrequency frequency,
                                                   LocalDateTime now, boolean deliverEmail) {
        LocalDateTime periodEnd = now.truncatedTo(ChronoUnit.HOURS);
        NotificationDigest existing = digestMapper.selectOne(Wrappers.<NotificationDigest>lambdaQuery()
                .eq(NotificationDigest::getUserId, userId)
                .eq(NotificationDigest::getPeriodEnd, periodEnd));
        if (existing != null) {
            return new GenerateDigestResponse(false, toDetail(existing));
        }

        DigestWindow nominal = DigestWindow.nominal(frequency, now);
        NotificationDigest latest = digestMapper.findLatestByUser(userId);
        LocalDateTime periodStart = nominal.start();
        if (latest != null && latest.getPeriodEnd().isAfter(periodStart)) {
            periodStart = latest.getPeriodEnd();
        }
        if (!periodStart.isBefore(periodEnd)) {
            // 本小时已有一份（或时钟回拨），没有可统计的窗口
            return new GenerateDigestResponse(false, null);
        }

        List<DigestGroupRow> rows = digestMapper.aggregateGroups(userId, periodStart, periodEnd);
        List<DigestGroup> groups = DigestAggregator.merge(rows);
        if (groups.isEmpty()) {
            return new GenerateDigestResponse(false, null);
        }

        int notificationCount = groups.stream().mapToInt(DigestGroup::itemCount).sum();
        int actorCount = Math.toIntExact(digestMapper.countActors(userId, periodStart, periodEnd));

        NotificationDigest digest = new NotificationDigest();
        digest.setUserId(userId);
        digest.setFrequency(frequency.name());
        digest.setPeriodStart(periodStart);
        digest.setPeriodEnd(periodEnd);
        digest.setNotificationCount(notificationCount);
        digest.setActorCount(actorCount);
        digest.setGroupCount(groups.size());
        try {
            digestMapper.insert(digest);
        } catch (DuplicateKeyException e) {
            // 并发撞 uk_user_period：READ_COMMITTED 下的 FOR UPDATE 当前读能看到赢家写入的明细
            NotificationDigest winner = digestMapper.lockByUserAndPeriodEnd(userId, periodEnd);
            if (winner == null) {
                throw e;
            }
            return new GenerateDigestResponse(false, toDetail(winner));
        }

        for (DigestGroup group : groups) {
            NotificationDigestItem item = new NotificationDigestItem();
            item.setDigestId(digest.getId());
            item.setGroupKey(group.groupKey().name());
            item.setItemCount(group.itemCount());
            item.setActorId(group.actorId());
            item.setSampleContent(group.sampleContent());
            item.setPostId(group.postId());
            item.setCommentId(group.commentId());
            item.setQuestionId(group.questionId());
            item.setAnswerId(group.answerId());
            item.setAnswerCommentId(group.answerCommentId());
            item.setQuestionCommentId(group.questionCommentId());
            item.setLatestAt(group.latestAt());
            itemMapper.insert(item);
        }

        NotificationDigest saved = digestMapper.selectById(digest.getId());
        NotificationResponse notification = notificationService.onDigestGenerated(userId, saved.getId(),
                DigestContentBuilder.build(frequency, groups, notificationCount));
        if (notification == null) {
            log.warn("摘要通知未生成: digestId={}, userId={}", saved.getId(), userId);
        }
        if (deliverEmail) {
            eventPublisher.publishEvent(new DigestGeneratedEvent(
                    userId,
                    saved.getId(),
                    notification == null ? null : notification.id(),
                    frequency,
                    periodStart,
                    periodEnd,
                    notificationCount,
                    actorCount,
                    groups.size(),
                    groups));
        }
        log.info("通知摘要生成: digestId={}, userId={}, notifications={}, groups={}",
                saved.getId(), userId, notificationCount, groups.size());
        return new GenerateDigestResponse(true, toDetail(saved));
    }

    private NotificationDigestSetting findSetting(Long userId) {
        if (userId == null) {
            return null;
        }
        return settingMapper.selectOne(Wrappers.<NotificationDigestSetting>lambdaQuery()
                .eq(NotificationDigestSetting::getUserId, userId));
    }

    private static void apply(NotificationDigestSetting row, UpdateNotificationDigestSettingRequest request) {
        row.setEnabled(bit(request.enabled()));
        row.setFrequency(DigestFrequency.parse(request.frequency()).name());
        row.setDeliveryHour(request.deliveryHour());
        row.setDeliveryDayOfWeek(request.deliveryDayOfWeek());
    }

    private void applyUpdate(Long userId, UpdateNotificationDigestSettingRequest request) {
        // 用条件 UPDATE 而不是 updateById：所有字段都显式 set，不依赖「非 null 才更新」的默认行为
        settingMapper.update(null, Wrappers.<NotificationDigestSetting>lambdaUpdate()
                .eq(NotificationDigestSetting::getUserId, userId)
                .set(NotificationDigestSetting::getEnabled, bit(request.enabled()))
                .set(NotificationDigestSetting::getFrequency, DigestFrequency.parse(request.frequency()).name())
                .set(NotificationDigestSetting::getDeliveryHour, request.deliveryHour())
                .set(NotificationDigestSetting::getDeliveryDayOfWeek, request.deliveryDayOfWeek()));
    }

    private static int bit(Boolean value) {
        return Boolean.TRUE.equals(value) ? 1 : 0;
    }

    private static boolean enabled(NotificationDigestSetting row) {
        return row.getEnabled() != null && row.getEnabled() == 1;
    }

    private static NotificationDigestSettingResponse defaults() {
        return NotificationDigestConverter.defaults();
    }

    private static NotificationDigestSettingResponse toSettingResponse(NotificationDigestSetting row) {
        return NotificationDigestConverter.toSettingResponse(row);
    }

    private NotificationDigestSummaryResponse toSummary(NotificationDigest digest) {
        return NotificationDigestConverter.toSummary(digest);
    }

    private NotificationDigestDetailResponse toDetail(NotificationDigest digest) {
        List<NotificationDigestItem> items = itemMapper.selectList(
                Wrappers.<NotificationDigestItem>lambdaQuery()
                        .eq(NotificationDigestItem::getDigestId, digest.getId()));
        // 与文案口径一致：数量降序，同数量按分组 ordinal 升序；不依赖 SQL 的字符串排序
        items.sort(Comparator.comparingInt((NotificationDigestItem item) ->
                        item.getItemCount() == null ? 0 : item.getItemCount()).reversed()
                .thenComparingInt(item -> DigestGroupKey.parse(item.getGroupKey()).ordinal()));
        List<NotificationDigestItemResponse> responses = items.stream().map(this::toItem).toList();
        return NotificationDigestConverter.toDetail(digest, responses);
    }

    private NotificationDigestItemResponse toItem(NotificationDigestItem item) {
        return NotificationDigestConverter.toItem(item);
    }
}