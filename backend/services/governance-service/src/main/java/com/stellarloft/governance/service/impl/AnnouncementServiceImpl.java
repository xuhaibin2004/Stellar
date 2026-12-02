package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.util.MarkdownSummary;
import com.stellarloft.governance.converter.AnnouncementConverter;
import com.stellarloft.governance.converter.AnnouncementReadConverter;
import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.service.AnnouncementDetail;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.vo.AnnouncementPopupItem;
import com.stellarloft.governance.vo.AnnouncementReadStatsResponse;
import com.stellarloft.governance.dto.AnnouncementSaveRequest;
import com.stellarloft.governance.dto.AnnouncementScheduleRequest;
import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.entity.AnnouncementRead;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.governance.map.AnnouncementMapper;
import com.stellarloft.governance.map.AnnouncementReadMapper;
import com.stellarloft.governance.service.AnnouncementService;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.SystemOperator;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.governance.client.UserFacade;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 公告服务实现。
 *
 * <p>约定（写进 README 已知取舍）：公告是管理员内容，不过敏感词；
 * 审计与动作同事务（本模块依赖 moderation 的 ModerationLogService 是合法方向）。
 *
 * <p>缓存纪律：{@code ann:published} / {@code ann:latest} 只存<b>游客骨架</b>
 * （isRead / acknowledged 恒为 null）；登录用户的已读 / 确认态由
 * t_announcement_read 批量查回后在内存拼装，<b>绝不把用户态写回共享缓存</b>（防跨用户串号）。
 *
 * <p>定时发布：排期不失效公开列表缓存（SCHEDULED 从不出现在公开列表）；
 * 到点由 {@code AnnouncementPublishJob} 经 {@link #publishDueById} 的条件更新选唯一赢家，
 * 赢家在同一短事务内写 ANNOUNCEMENT_AUTO_PUBLISH 审计并广播弹窗事件。
 */
@Slf4j
@Service
public class AnnouncementServiceImpl implements AnnouncementService {

    /** 标题下限（上限 120 由 DTO @Size 保证） */
    public static final int TITLE_MIN = 2;

    /** 单次拉取的待确认弹窗上限（与 SSE 广播互补，防弹窗风暴） */
    private static final int PENDING_POPUP_LIMIT = 5;

    /** level 合法值 */
    private static final Set<String> LEVELS = Set.of(Announcement.LEVEL_NORMAL, Announcement.LEVEL_IMPORTANT);

    /** 后台状态筛选的合法值 */
    private static final Set<String> ADMIN_STATUSES = Set.of(
            Announcement.STATUS_DRAFT, Announcement.STATUS_SCHEDULED,
            Announcement.STATUS_PUBLISHED, Announcement.STATUS_ARCHIVED);

    /*
     * 公告列表缓存：公告是「极低频写、高频读」的内容，首页横幅与公告页每次刷新都要查一次。
     * 键里带 page/pageSize/limit，无法枚举，因此用命名空间版本整体失效：
     * 写事务提交后 bump 版本，旧键按 TTL 自然过期。
     */
    private static final String CACHE_NS_PAGE = "ann:published";
    private static final String CACHE_NS_LATEST = "ann:latest";
    private static final Duration CACHE_TTL_PAGE = Duration.ofMinutes(5);
    private static final Duration CACHE_TTL_LATEST = Duration.ofMinutes(5);

    private final AnnouncementMapper announcementMapper;
    private final AnnouncementReadMapper announcementReadMapper;
    private final ModerationLogService moderationLogService;
    private final UserFacade userService;
    private final JsonCache cache;
    private final ApplicationEventPublisher eventPublisher;
    private final Clock clock;

    @Autowired
    public AnnouncementServiceImpl(AnnouncementMapper announcementMapper,
                                   AnnouncementReadMapper announcementReadMapper,
                                   ModerationLogService moderationLogService,
                                   UserFacade userService,
                                   JsonCache cache,
                                   ApplicationEventPublisher eventPublisher) {
        this(announcementMapper, announcementReadMapper, moderationLogService, userService, cache, eventPublisher,
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    AnnouncementServiceImpl(AnnouncementMapper announcementMapper,
                            AnnouncementReadMapper announcementReadMapper,
                            ModerationLogService moderationLogService,
                            UserFacade userService,
                            JsonCache cache,
                            ApplicationEventPublisher eventPublisher,
                            Clock clock) {
        this.announcementMapper = announcementMapper;
        this.announcementReadMapper = announcementReadMapper;
        this.moderationLogService = moderationLogService;
        this.userService = userService;
        this.cache = cache;
        this.eventPublisher = eventPublisher;
        this.clock = clock;
    }

    // ===== 公开 =====

    @Override
    public PageResult<AnnouncementListItem> pagePublished(int page, int pageSize, Long viewerId) {
        String cacheKey = cache.versionedKey(CACHE_NS_PAGE, page + ":" + pageSize);
        PageResult<AnnouncementListItem> skeleton = cache.get(cacheKey,
                        new TypeReference<PageResult<AnnouncementListItem>>() {
                        })
                .orElseGet(() -> {
                    PageResult<AnnouncementListItem> result = loadPage(page, pageSize);
                    // 空页不缓存，避免运营刚发布第一条公告时游客两分钟看不到
                    if (!result.list().isEmpty()) {
                        cache.put(cacheKey, result, CACHE_TTL_PAGE);
                    }
                    return result;
                });
        // 游客直接返回骨架（isRead / acknowledged 恒 null）；登录用户在内存拼装已读态，
        // 合并结果只存在于本次响应，不写回缓存
        if (viewerId == null || skeleton.list().isEmpty()) {
            return skeleton;
        }
        List<AnnouncementListItem> merged = mergeReadState(skeleton.list(), viewerId);
        return new PageResult<>(merged, skeleton.total(), skeleton.page(), skeleton.pageSize());
    }

    private PageResult<AnnouncementListItem> loadPage(int page, int pageSize) {
        Page<Announcement> result = announcementMapper.selectPage(new Page<>(page, pageSize),
                publishedOrder());
        return new PageResult<>(toListItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public List<AnnouncementListItem> latest(int limit, Long viewerId) {
        // 上限 5（首页横幅只取第一条，列表页有分页接口）
        int capped = Math.min(limit, 5);
        String cacheKey = cache.versionedKey(CACHE_NS_LATEST, String.valueOf(capped));
        List<AnnouncementListItem> skeleton = cache.get(cacheKey,
                        new TypeReference<List<AnnouncementListItem>>() {
                        })
                .orElseGet(() -> {
                    List<AnnouncementListItem> items = loadLatest(capped);
                    if (!items.isEmpty()) {
                        cache.put(cacheKey, items, CACHE_TTL_LATEST);
                    }
                    return items;
                });
        if (viewerId == null || skeleton.isEmpty()) {
            return skeleton;
        }
        return mergeReadState(skeleton, viewerId);
    }

    private List<AnnouncementListItem> loadLatest(int cappedLimit) {
        return toListItems(announcementMapper.selectList(publishedOrder().last("LIMIT " + cappedLimit)));
    }

    @Override
    public AnnouncementDetail getPublished(Long id, Long viewerId) {
        Announcement announcement = requirePublished(id);
        AnnouncementDetail detail = AnnouncementConverter.toDetail(announcement);
        if (viewerId == null) {
            return detail;
        }
        AnnouncementRead read = announcementReadMapper.findByUserAndAnnouncementIds(viewerId, List.of(id))
                .stream().findFirst().orElse(null);
        return AnnouncementReadConverter.withUserState(detail, read);
    }

    // ===== 公开（需登录）=====

    @Override
    @Transactional
    public void markRead(Long userId, Long id) {
        requirePublished(id);
        AnnouncementRead read = new AnnouncementRead();
        read.setAnnouncementId(id);
        read.setUserId(userId);
        read.setReadAt(LocalDateTime.now(clock));
        try {
            announcementReadMapper.insert(read);
        } catch (DuplicateKeyException e) {
            // 已读幂等：uk_ann_user 冲突说明该用户已读过，保持首读时间不变
            log.debug("公告已读幂等跳过: announcementId={}, userId={}", id, userId);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public List<AnnouncementPopupItem> pendingPopups(Long userId) {
        return announcementMapper.selectPendingPopups(LocalDateTime.now(clock), userId, PENDING_POPUP_LIMIT)
                .stream()
                .map(AnnouncementReadConverter::toPopupItem)
                .toList();
    }

    @Override
    @Transactional
    public void acknowledge(Long userId, Long id) {
        requirePublished(id);
        // 缺已读行先补（读过的公告才能确认）；已读过则直接确认
        AnnouncementRead read = new AnnouncementRead();
        read.setAnnouncementId(id);
        read.setUserId(userId);
        read.setReadAt(LocalDateTime.now(clock));
        try {
            announcementReadMapper.insert(read);
        } catch (DuplicateKeyException e) {
            // 已读幂等：行已存在（可能尚未确认）
            log.debug("公告已读行已存在: announcementId={}, userId={}", id, userId);
        }
        // COALESCE 保留最早确认时间，重复确认不覆盖
        announcementReadMapper.acknowledge(id, userId, LocalDateTime.now(clock));
    }

    // ===== 后台 =====

    @Override
    public PageResult<AdminAnnouncementItem> adminPage(String status, int page, int pageSize) {
        LambdaQueryWrapper<Announcement> wrapper = new LambdaQueryWrapper<>();
        if (status != null && ADMIN_STATUSES.contains(status)) {
            wrapper.eq(Announcement::getStatus, status);
        }
        // ALL 或未知值不过滤
        wrapper.orderByDesc(Announcement::getCreatedAt).orderByDesc(Announcement::getId);
        Page<Announcement> result = announcementMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(toAdminItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    @Transactional
    public AdminAnnouncementItem create(Long operatorId, AnnouncementSaveRequest request) {
        Announcement announcement = new Announcement();
        applyRequest(announcement, request);
        announcement.setStatus(Announcement.STATUS_DRAFT);
        announcement.setCreatedBy(operatorId);
        announcementMapper.insert(announcement);
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_CREATE, "ANNOUNCEMENT",
                announcement.getId(), announcement.getTitle());
        invalidatePublishedAfterCommit();
        log.info("公告创建: announcementId={}, operatorId={}", announcement.getId(), operatorId);
        return AnnouncementConverter.toAdminItem(requireRow(announcement.getId()));
    }

    @Override
    @Transactional
    public AdminAnnouncementItem update(Long operatorId, Long id, AnnouncementSaveRequest request) {
        Announcement announcement = requireRow(id);
        applyRequest(announcement, request);
        // 全量覆盖不改状态：PUBLISHED 编辑保留原 published_at；排期字段由 schedule / cancelSchedule 维护
        announcementMapper.updateById(announcement);
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_UPDATE, "ANNOUNCEMENT",
                id, announcement.getTitle());
        invalidatePublishedAfterCommit();
        log.info("公告编辑: announcementId={}, operatorId={}", id, operatorId);
        return AnnouncementConverter.toAdminItem(requireRow(id));
    }

    @Override
    @Transactional
    public AdminAnnouncementItem publish(Long operatorId, Long id) {
        Announcement announcement = requireRow(id);
        if (Announcement.STATUS_PUBLISHED.equals(announcement.getStatus())) {
            // 幂等：重复发布不改时间、不重复审计与弹窗事件
            return AnnouncementConverter.toAdminItem(announcement);
        }
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setPublishedAt(LocalDateTime.now(clock));
        // SCHEDULED 提前发布必须清空排期时间：updateById 默认忽略 null 字段，显式条件更新写 NULL
        announcement.setScheduledPublishAt(null);
        announcementMapper.update(null, new LambdaUpdateWrapper<Announcement>()
                .eq(Announcement::getId, id)
                .set(Announcement::getStatus, Announcement.STATUS_PUBLISHED)
                .set(Announcement::getPublishedAt, announcement.getPublishedAt())
                .set(Announcement::getScheduledPublishAt, null));
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_PUBLISH,
                "ANNOUNCEMENT", id, announcement.getTitle());
        publishPopupEventIfNeeded(announcement);
        invalidatePublishedAfterCommit();
        log.info("公告发布: announcementId={}, operatorId={}", id, operatorId);
        return AnnouncementConverter.toAdminItem(requireRow(id));
    }

    @Override
    @Transactional
    public AdminAnnouncementItem archive(Long operatorId, Long id) {
        Announcement announcement = requireRow(id);
        if (Announcement.STATUS_ARCHIVED.equals(announcement.getStatus())) {
            // 幂等：重复归档不改时间
            return AnnouncementConverter.toAdminItem(announcement);
        }
        if (!Announcement.STATUS_PUBLISHED.equals(announcement.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有已发布公告可以归档");
        }
        announcement.setStatus(Announcement.STATUS_ARCHIVED);
        // published_at 保留（归档重发时刷新）
        announcementMapper.updateById(announcement);
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_ARCHIVE,
                "ANNOUNCEMENT", id, announcement.getTitle());
        invalidatePublishedAfterCommit();
        log.info("公告归档: announcementId={}, operatorId={}", id, operatorId);
        return AnnouncementConverter.toAdminItem(requireRow(id));
    }

    @Override
    @Transactional
    public void delete(Long operatorId, Long id) {
        Announcement announcement = requireRow(id);
        announcementMapper.deleteById(id);
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_DELETE,
                "ANNOUNCEMENT", id, announcement.getTitle());
        invalidatePublishedAfterCommit();
        log.info("公告删除: announcementId={}, operatorId={}", id, operatorId);
    }

    @Override
    @Transactional
    public AdminAnnouncementItem schedule(Long operatorId, Long id, AnnouncementScheduleRequest request) {
        LocalDateTime scheduledPublishAt = request.scheduledPublishAt();
        if (!scheduledPublishAt.isAfter(LocalDateTime.now(clock).plusSeconds(30))) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "定时发布时间需晚于当前时间 30 秒以上");
        }
        Announcement row = requireRow(id);
        if (Announcement.STATUS_PUBLISHED.equals(row.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "已发布公告不可改为定时发布");
        }
        if (row.getPopupExpiresAt() != null && row.getPopupExpiresAt().isBefore(scheduledPublishAt)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "弹窗截止时间不得早于定时发布时间");
        }
        int updated = announcementMapper.scheduleById(id, scheduledPublishAt);
        if (updated != 1) {
            // 并发抢先：另一请求刚发布 / 删除了该公告，条件更新落空
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "公告状态已变更，请刷新后重试");
        }
        Announcement updatedRow = requireRow(id);
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_SCHEDULE, "ANNOUNCEMENT",
                id, updatedRow.getTitle());
        // 不失效公开列表缓存：SCHEDULED 从不出现在 ann:published / ann:latest 的结果里，
        // 排期只影响后台视图（后台分页不走缓存），bump 版本纯属白折腾
        log.info("公告定时发布排期: announcementId={}, operatorId={}, scheduledPublishAt={}",
                id, operatorId, scheduledPublishAt);
        return AnnouncementConverter.toAdminItem(updatedRow);
    }

    @Override
    @Transactional
    public AdminAnnouncementItem cancelSchedule(Long operatorId, Long id) {
        int updated = announcementMapper.cancelScheduleById(id);
        if (updated != 1) {
            // 已到点被自动发布任务抢先（SCHEDULED → PUBLISHED）或公告不在排期中
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "公告已发布或不在排期中");
        }
        Announcement row = requireRow(id);
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_SCHEDULE_CANCEL, "ANNOUNCEMENT",
                id, row.getTitle());
        // 不失效公开列表缓存：排期中的公告从未出现在公开列表
        log.info("公告撤销定时排期: announcementId={}, operatorId={}", id, operatorId);
        return AnnouncementConverter.toAdminItem(row);
    }

    @Override
    @Transactional(readOnly = true)
    public AnnouncementReadStatsResponse readStats(Long id) {
        requireRow(id);
        return AnnouncementReadConverter.toStats(id,
                announcementReadMapper.countReadsByAnnouncement(id),
                announcementReadMapper.countAcknowledgedByAnnouncement(id));
    }

    // ===== 内部（定时任务 / 账号注销）=====

    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean publishDueById(Long id, LocalDateTime now) {
        int updated = announcementMapper.publishDueById(id, now);
        if (updated != 1) {
            // 输家：另一实例已发布该公告（多实例无锁并发的唯一赢家闸门）
            return false;
        }
        Announcement row = requireRow(id);
        moderationLogService.record(SystemOperator.ID, ModerationAction.ANNOUNCEMENT_AUTO_PUBLISH,
                "ANNOUNCEMENT", id, row.getTitle());
        publishPopupEventIfNeeded(row);
        invalidatePublishedAfterCommit();
        return true;
    }

    @Override
    @Transactional
    public void purgeUserData(Long userId) {
        // 账号注销清理：物理删除该用户的公告已读 / 弹窗确认记录（按用户删除天然幂等）
        announcementReadMapper.deleteByUserId(userId);
        log.info("账号注销清理公告已读记录: userId={}", userId);
    }

    // ===== 内部辅助 =====

    private static LambdaQueryWrapper<Announcement> publishedOrder() {
        LambdaQueryWrapper<Announcement> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Announcement::getStatus, Announcement.STATUS_PUBLISHED);
        wrapper.orderByDesc(Announcement::getIsPinned)
                .orderByDesc(Announcement::getPublishedAt)
                .orderByDesc(Announcement::getId);
        return wrapper;
    }

    private Announcement requireRow(Long id) {
        return Optional.ofNullable(announcementMapper.selectById(id))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "公告不存在"));
    }

    /** 公开读 / 已读 / 确认只对 PUBLISHED 生效：草稿 / 排期 / 归档对用户按不存在处理（20004） */
    private Announcement requirePublished(Long id) {
        Announcement announcement = requireRow(id);
        if (!Announcement.STATUS_PUBLISHED.equals(announcement.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "公告不存在");
        }
        return announcement;
    }

    /**
     * 校验并应用保存请求：title 2-120、contentMd 非空 ≤20000、level 枚举；summary 由 Markdown 生成。
     * 不触碰 status / publishedAt / scheduledPublishAt（状态只经 publish / archive / schedule 流转）。
     */
    private void applyRequest(Announcement announcement, AnnouncementSaveRequest request) {
        String title = request.title() == null ? "" : request.title().trim();
        if (title.length() < TITLE_MIN || title.length() > 120) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "标题须为 2-120 个字符");
        }
        String content = request.contentMarkdown();
        if (!StringUtils.hasText(content) || content.length() > 20000) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "正文不能为空且不超过 20000 个字符");
        }
        String level = StringUtils.hasText(request.level())
                ? request.level().trim().toUpperCase(java.util.Locale.ROOT)
                : Announcement.LEVEL_NORMAL;
        if (!LEVELS.contains(level)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "level 仅支持 NORMAL / IMPORTANT");
        }
        announcement.setTitle(title);
        announcement.setContentMd(content);
        announcement.setSummary(MarkdownSummary.of(content));
        announcement.setLevel(level);
        announcement.setIsPinned(Boolean.TRUE.equals(request.pinned()) ? 1 : 0);
        applyPopupPolicy(announcement, request);
    }

    /**
     * 强制弹窗策略：forcePopup=null → 新建落默认 0，编辑保持原值（但 level 已被降级为非 IMPORTANT 时
     * 主动复位 0，守住「force_popup=1 ⇒ level=IMPORTANT」不变量——publishPopupEventIfNeeded 只看
     * forcePopup，残留会让 NORMAL 公告也触发全站弹窗）；TRUE → 仅 IMPORTANT 可开启，落 1；FALSE → 落 0。
     * popupExpiresAt 非空 → 必须晚于当前时间，且不得早于（已有）定时发布时间；null → 保持原值
     * （updateById 的 NOT_NULL 策略写不了 null，且 force_popup=0 时该字段 inert）。
     */
    private void applyPopupPolicy(Announcement announcement, AnnouncementSaveRequest request) {
        if (request.forcePopup() == null) {
            if (announcement.getForcePopup() == null
                    || !Announcement.LEVEL_IMPORTANT.equals(announcement.getLevel())) {
                announcement.setForcePopup(0);
            }
        } else if (request.forcePopup()) {
            if (!Announcement.LEVEL_IMPORTANT.equals(announcement.getLevel())) {
                throw new BizException(ErrorCode.VALIDATION_FAILED, "仅 IMPORTANT 重要公告支持强制弹窗推送");
            }
            announcement.setForcePopup(1);
        } else {
            announcement.setForcePopup(0);
        }
        if (request.popupExpiresAt() != null) {
            validatePopupExpiresAt(announcement, request.popupExpiresAt());
            announcement.setPopupExpiresAt(request.popupExpiresAt());
        }
    }

    /** 弹窗截止时间校验：必须晚于当前时间，且不得早于定时发布时间（弹窗不能抢在发布前失效） */
    private void validatePopupExpiresAt(Announcement announcement, LocalDateTime popupExpiresAt) {
        if (!popupExpiresAt.isAfter(LocalDateTime.now(clock))) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "弹窗截止时间需晚于当前时间");
        }
        LocalDateTime scheduledPublishAt = announcement.getScheduledPublishAt();
        if (scheduledPublishAt != null && popupExpiresAt.isBefore(scheduledPublishAt)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "弹窗截止时间不得早于定时发布时间");
        }
    }

    /** 批量查已读记录后按公告 ID 分组，逐项重建 record（保持 total / page / pageSize 由调用方维护） */
    private List<AnnouncementListItem> mergeReadState(List<AnnouncementListItem> items, Long viewerId) {
        List<Long> ids = items.stream().map(AnnouncementListItem::id).distinct().toList();
        if (ids.isEmpty()) {
            return items;
        }
        Map<Long, AnnouncementRead> reads = announcementReadMapper
                .findByUserAndAnnouncementIds(viewerId, ids).stream()
                .collect(Collectors.toMap(AnnouncementRead::getAnnouncementId, Function.identity()));
        return items.stream()
                .map(item -> AnnouncementReadConverter.withUserState(item, reads.get(item.id())))
                .toList();
    }

    /**
     * forcePopup=1 且弹窗未过期的公告进入 PUBLISHED 时发全站弹窗事件
     * （手动发布、SCHEDULED 提前发布与到点自动发布共用；归档重发视为一次新发布）。
     */
    private void publishPopupEventIfNeeded(Announcement announcement) {
        if (!Integer.valueOf(1).equals(announcement.getForcePopup())) {
            return;
        }
        if (announcement.getPopupExpiresAt() != null
                && !announcement.getPopupExpiresAt().isAfter(LocalDateTime.now(clock))) {
            return;
        }
        eventPublisher.publishEvent(new AnnouncementPopupEvent(announcement.getId(), announcement.getTitle(),
                announcement.getSummary(), announcement.getContentMd(), announcement.getLevel(),
                announcement.getIsPinned() != null && announcement.getIsPinned() == 1,
                announcement.getPublishedAt(), announcement.getPopupExpiresAt()));
    }

    private List<AnnouncementListItem> toListItems(List<Announcement> announcements) {
        return announcements.stream().map(AnnouncementConverter::toListItem).toList();
    }

    private List<AdminAnnouncementItem> toAdminItems(List<Announcement> announcements) {
        if (announcements.isEmpty()) {
            return List.of();
        }
        Map<Long, UserBrief> authors = userService.findBriefs(announcements.stream()
                .map(Announcement::getCreatedBy).filter(Objects::nonNull).distinct().toList());
        return announcements.stream()
                .map(announcement -> AnnouncementConverter.toAdminItem(
                        announcement, authors.get(announcement.getCreatedBy())))
                .toList();
    }

    private void invalidatePublishedAfterCommit() {
        cache.bumpVersionAfterCommit(CACHE_NS_PAGE);
        cache.bumpVersionAfterCommit(CACHE_NS_LATEST);
    }
}
