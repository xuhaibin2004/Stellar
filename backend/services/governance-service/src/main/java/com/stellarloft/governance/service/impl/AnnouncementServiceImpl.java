package com.stellarloft.governance.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.governance.converter.AnnouncementConverter;
import com.stellarloft.governance.vo.AdminAnnouncementItem;
import com.stellarloft.governance.service.AnnouncementDetail;
import com.stellarloft.governance.vo.AnnouncementListItem;
import com.stellarloft.governance.dto.AnnouncementSaveRequest;
import com.stellarloft.governance.entity.Announcement;
import com.stellarloft.governance.map.AnnouncementMapper;
import com.stellarloft.governance.service.AnnouncementService;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.common.util.MarkdownSummary;
import com.stellarloft.governance.service.ModerationLogService;
import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.governance.client.UserFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 公告服务实现。
 *
 * <p>约定（写进 README 已知取舍）：公告是管理员内容，不过敏感词；不发站内通知；
 * 审计与动作同事务（本模块依赖 moderation 的 ModerationLogService 是合法方向）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class AnnouncementServiceImpl implements AnnouncementService {

    /** 标题下限（上限 120 由 DTO @Size 保证） */
    public static final int TITLE_MIN = 2;

    /** level 合法值 */
    private static final Set<String> LEVELS = Set.of(Announcement.LEVEL_NORMAL, Announcement.LEVEL_IMPORTANT);

    /** 后台状态筛选的合法值 */
    private static final Set<String> ADMIN_STATUSES = Set.of(
            Announcement.STATUS_DRAFT, Announcement.STATUS_PUBLISHED, Announcement.STATUS_ARCHIVED);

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
    private final ModerationLogService moderationLogService;
    private final UserFacade userService;
    private final JsonCache cache;

    // ===== 公开 =====

    @Override
    public PageResult<AnnouncementListItem> pagePublished(int page, int pageSize) {
        String cacheKey = cache.versionedKey(CACHE_NS_PAGE, page + ":" + pageSize);
        return cache.get(cacheKey, new TypeReference<PageResult<AnnouncementListItem>>() {
                })
                .orElseGet(() -> {
                    PageResult<AnnouncementListItem> result = loadPage(page, pageSize);
                    // 空页不缓存，避免运营刚发布第一条公告时游客两分钟看不到
                    if (!result.list().isEmpty()) {
                        cache.put(cacheKey, result, CACHE_TTL_PAGE);
                    }
                    return result;
                });
    }

    private PageResult<AnnouncementListItem> loadPage(int page, int pageSize) {
        Page<Announcement> result = announcementMapper.selectPage(new Page<>(page, pageSize),
                publishedOrder());
        return new PageResult<>(toListItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public List<AnnouncementListItem> latest(int limit) {
        // 上限 5（首页横幅只取第一条，列表页有分页接口）
        int capped = Math.min(limit, 5);
        String cacheKey = cache.versionedKey(CACHE_NS_LATEST, String.valueOf(capped));
        return cache.get(cacheKey, new TypeReference<List<AnnouncementListItem>>() {
                })
                .orElseGet(() -> {
                    List<AnnouncementListItem> items = loadLatest(capped);
                    if (!items.isEmpty()) {
                        cache.put(cacheKey, items, CACHE_TTL_LATEST);
                    }
                    return items;
                });
    }

    private List<AnnouncementListItem> loadLatest(int cappedLimit) {
        return toListItems(announcementMapper.selectList(publishedOrder().last("LIMIT " + cappedLimit)));
    }

    @Override
    public AnnouncementDetail getPublished(Long id) {
        Announcement announcement = requireRow(id);
        if (!Announcement.STATUS_PUBLISHED.equals(announcement.getStatus())) {
            // 草稿 / 归档对游客按不存在处理
            throw new BizException(ErrorCode.NOT_FOUND, "公告不存在");
        }
        return AnnouncementConverter.toDetail(announcement);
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
        // 全量覆盖不改状态：PUBLISHED 编辑保留原 published_at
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
            // 幂等：重复发布不改时间
            return AnnouncementConverter.toAdminItem(announcement);
        }
        announcement.setStatus(Announcement.STATUS_PUBLISHED);
        announcement.setPublishedAt(LocalDateTime.now());
        announcementMapper.updateById(announcement);
        moderationLogService.record(operatorId, ModerationAction.ANNOUNCEMENT_PUBLISH,
                "ANNOUNCEMENT", id, announcement.getTitle());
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

    /** 校验并应用保存请求：title 2-120、contentMd 非空 ≤20000、level 枚举；summary 由 Markdown 生成 */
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
