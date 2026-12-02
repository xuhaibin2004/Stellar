package com.stellarloft.content.service.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.stellarloft.common.cache.JsonCache;

import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.PostStatus;
import com.stellarloft.content.vo.RecommendedPostResponse;
import com.stellarloft.content.vo.RelatedPostResponse;
import com.stellarloft.content.map.RecommendationMapper;
import com.stellarloft.content.support.InterestRow;
import com.stellarloft.content.support.RecommendationPostRow;
import com.stellarloft.content.support.RecommendationSourceRow;
import com.stellarloft.content.support.RecommendationTagRow;
import com.stellarloft.content.service.RecommendationService;
import com.stellarloft.content.domain.service.FeedScore;
import com.stellarloft.content.domain.service.RelatedScore;
import com.stellarloft.content.domain.service.RecommendationInput;
import com.stellarloft.content.domain.service.RecommendationReasonType;
import com.stellarloft.content.domain.service.RecommendationScorer;
import com.stellarloft.content.client.UserFacade;
import org.springframework.beans.factory.annotation.Autowired;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 推荐服务实现：读时打分（互动 × 时间衰减 + 关注 / 兴趣信号），不落地分数、无后台任务。
 *
 * <p>推荐流每次最多 7 组查询：兴趣 2 + 拉黑 1（identity RPC）+ 关注 1 + 候选 2 + 标签 1；
 * 相关推荐最多 4 组：源帖 1 + 源标签 1 + 候选 1 + 候选标签 1。
 * 候选池 ≤300、相关候选 ≤100，标签一律按 IN 批量取（禁止逐帖查标签）。
 */
@Service
@Slf4j
public class RecommendationServiceImpl implements RecommendationService {

    /** 推荐候选窗口：只推荐近 90 天发布的帖子 */
    private static final int FEED_WINDOW_DAYS = 90;
    /** 兴趣画像窗口：近 180 天的点赞 / 收藏 */
    private static final int INTEREST_WINDOW_DAYS = 180;
    /** 相关推荐候选窗口 */
    private static final int RELATED_WINDOW_DAYS = 180;
    /** 每个候选池（最新 / 最热）各取 150 条 */
    private static final int FEED_POOL_PER_QUERY = 150;
    /** 相关推荐候选池 */
    private static final int RELATED_POOL = 100;
    /** 兴趣聚合最多读 2000 行（超出部分不参与 Top5 / Top3） */
    private static final int INTEREST_ROW_LIMIT = 2000;
    private static final int RELATED_MAX_LIMIT = 10;
    /** 兴趣画像取 Top 5 标签 */
    private static final int TOP_TAGS = 5;
    /** 兴趣画像取 Top 3 板块 */
    private static final int TOP_BOARDS = 3;
    private final RecommendationMapper recommendationMapper;
    private final UserFacade userService;
    private final JsonCache cache;

    public RecommendationServiceImpl(RecommendationMapper recommendationMapper, UserFacade userService) {
        this(recommendationMapper, userService, null);
    }

    @Autowired
    public RecommendationServiceImpl(RecommendationMapper recommendationMapper, UserFacade userService,
                                     JsonCache cache) {
        this.recommendationMapper = recommendationMapper;
        this.userService = userService;
        this.cache = cache;
    }

    @Override
    public PageResult<RecommendedPostResponse> recommendedPosts(Long viewerId, int page, int pageSize) {
        if (viewerId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        String key = cache == null ? null : cache.versionedKey("rec:feed", String.valueOf(viewerId));
        List<RecommendedPostResponse> cached = cache == null ? null : cache.get(key,
                new TypeReference<List<RecommendedPostResponse>>() { }).orElse(null);
        boolean cacheHit = cached != null;
        if (!cacheHit) {
            cached = computeRecommendedPosts(viewerId);
            if (cache != null) {
                cache.put(key, cached, Duration.ofMinutes(2));
            }
        }
        List<RecommendedPostResponse> visible = cached;
        if (cacheHit) {
            Set<Long> blocked = new HashSet<>(userService.listBlockedRelationIds(viewerId));
            visible = cached.stream()
                    .filter(item -> item.post().author() == null || !blocked.contains(item.post().author().id()))
                    .toList();
        }
        return pageOf(visible, page, pageSize);
    }

    private List<RecommendedPostResponse> computeRecommendedPosts(Long viewerId) {
        long start = System.currentTimeMillis();
        LocalDateTime now = LocalDateTime.now();

        InterestProfile interest = loadInterest(viewerId, now.minusDays(INTEREST_WINDOW_DAYS));
        Set<Long> followees = new HashSet<>(userService.listFolloweeIds(viewerId));
        List<Long> blockedIds = userService.listBlockedRelationIds(viewerId);

        // 最新池 + 热池，按 ID 去重（先到先得：最新池优先保留）
        LinkedHashMap<Long, RecommendationPostRow> pool = new LinkedHashMap<>();
        for (boolean hot : new boolean[]{false, true}) {
            for (RecommendationPostRow row : recommendationMapper.findFeedCandidates(
                    viewerId, now.minusDays(FEED_WINDOW_DAYS), blockedIds, hot, FEED_POOL_PER_QUERY)) {
                pool.putIfAbsent(row.getId(), row);
            }
        }
        if (pool.isEmpty()) {
            return List.of();
        }

        Map<Long, List<RecommendationTagRow>> tagsByPost = loadTags(pool.keySet());

        List<Scored> scored = new ArrayList<>(pool.size());
        for (RecommendationPostRow row : pool.values()) {
            scored.add(score(row, tagsByPost.getOrDefault(row.getId(), List.of()),
                    interest, followees, now));
        }
        scored.sort(Comparator
                .comparingDouble((Scored s) -> s.feedScore().score()).reversed()
                .thenComparing(s -> publishedKey(s.row()), Comparator.reverseOrder())
                .thenComparing(s -> s.row().getId(), Comparator.reverseOrder()));

        // 缓存完整候选池；分页由调用方在结果内切片，翻页不再重算
        List<RecommendedPostResponse> list = scored.stream().map(this::toRecommended).toList();
        log.debug("推荐流完成: viewerId={}, total={}, pool={}, elapsedMs={}",
                viewerId, list.size(), pool.size(), System.currentTimeMillis() - start);
        return list;
    }

    @Override
    public List<RelatedPostResponse> relatedPosts(Long postId, int limit, Long viewerId) {
        int capped = Math.min(Math.max(limit, 1), RELATED_MAX_LIMIT);
        String key = cache == null ? null : cache.versionedKey("rec:related", postId.toString());
        RecommendationSourceRow source = recommendationMapper.findSourcePost(postId);
        if (source == null || !PostStatus.PUBLISHED.equals(source.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        List<RelatedPostResponse> candidates = cache == null ? null : cache.get(key,
                new TypeReference<List<RelatedPostResponse>>() { }).orElse(null);
        if (candidates == null) {
            candidates = computeRelatedPosts(postId, source);
            if (cache != null) {
                cache.put(key, candidates, Duration.ofMinutes(10));
            }
        }
        Set<Long> blocked = viewerId == null ? Set.of()
                : new HashSet<>(userService.listBlockedRelationIds(viewerId));
        return candidates.stream()
                .filter(item -> item.post().author() == null || !blocked.contains(item.post().author().id()))
                .limit(capped)
                .toList();
    }

    private List<RelatedPostResponse> computeRelatedPosts(Long postId, RecommendationSourceRow source) {
        LocalDateTime now = LocalDateTime.now();
        List<Long> sourceTagIds = recommendationMapper.findTagIdsByPostId(postId);
        List<RecommendationPostRow> candidates = recommendationMapper.findRelatedCandidates(
                postId, source.getBoardId(), sourceTagIds, now.minusDays(RELATED_WINDOW_DAYS),
                List.of(), RELATED_POOL);
        if (candidates.isEmpty()) {
            return List.of();
        }

        Map<Long, List<RecommendationTagRow>> tagsByPost = loadTags(
                candidates.stream().map(RecommendationPostRow::getId).collect(Collectors.toSet()));
        Set<Long> sourceTags = new HashSet<>(sourceTagIds);

        List<RelatedScored> scored = new ArrayList<>(candidates.size());
        for (RecommendationPostRow row : candidates) {
            RecommendationInput input = toInput(row, tagsByPost.getOrDefault(row.getId(), List.of()));
            RelatedScore score = RecommendationScorer.relatedScore(
                    input, sourceTags, source.getBoardId(), now);
            scored.add(new RelatedScored(row, score, tagsByPost.getOrDefault(row.getId(), List.of())));
        }
        scored.sort(Comparator
                .comparingDouble((RelatedScored s) -> s.score().score()).reversed()
                .thenComparing(s -> publishedKey(s.row()), Comparator.reverseOrder())
                .thenComparing(s -> s.row().getId(), Comparator.reverseOrder()));

        List<RelatedPostResponse> list = scored.stream()
                .map(this::toRelated)
                .toList();
        log.debug("相关推荐完成: postId={}, count={}", postId, list.size());
        return list;
    }

    private static PageResult<RecommendedPostResponse> pageOf(List<RecommendedPostResponse> all,
                                                               int page, int pageSize) {
        int total = all.size();
        long offset = (long) (page - 1) * pageSize;
        if (offset >= total) {
            return new PageResult<>(List.of(), total, page, pageSize);
        }
        int from = (int) offset;
        int to = Math.min(from + pageSize, total);
        return new PageResult<>(List.copyOf(all.subList(from, to)), total, page, pageSize);
    }

    /** 兴趣画像：板块与标签两条查询分别聚合（多标签帖不能把同一板块重复计权重）。 */
    private InterestProfile loadInterest(Long viewerId, LocalDateTime since) {
        Map<Long, Integer> boards = new HashMap<>();
        Map<Long, Integer> tags = new HashMap<>();
        for (InterestRow row : recommendationMapper.findBoardInterestRows(viewerId, since, INTEREST_ROW_LIMIT)) {
            mergeWeight(boards, row.getBoardId(), row.getWeight());
        }
        for (InterestRow row : recommendationMapper.findTagInterestRows(viewerId, since, INTEREST_ROW_LIMIT)) {
            mergeWeight(tags, row.getTagId(), row.getWeight());
        }
        return new InterestProfile(topWeights(boards, TOP_BOARDS), topWeights(tags, TOP_TAGS));
    }

    private static void mergeWeight(Map<Long, Integer> target, Long key, Long rawWeight) {
        if (key == null || rawWeight == null) {
            return;
        }
        int weight = (int) Math.min(rawWeight, 1000);
        if (weight > 0) {
            target.merge(key, weight, Integer::sum);
        }
    }

    /** 取权重最高的前 limit 个（权重降序，ID 升序——确定性）。 */
    private Map<Long, Integer> topWeights(Map<Long, Integer> weights, int limit) {
        return weights.entrySet().stream()
                .sorted(Map.Entry.<Long, Integer>comparingByValue().reversed()
                        .thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue,
                        (a, b) -> a, LinkedHashMap::new));
    }

    private Scored score(RecommendationPostRow row, List<RecommendationTagRow> tags,
                         InterestProfile interest, Set<Long> followees, LocalDateTime now) {
        RecommendationInput input = toInput(row, tags);
        FeedScore score = RecommendationScorer.feedScore(
                input, followees, interest.tagWeights(), interest.boardWeights(), now);
        return new Scored(row, score, tags);
    }

    private RecommendationInput toInput(RecommendationPostRow row, List<RecommendationTagRow> tags) {
        Set<Long> tagIds = tags.stream()
                .map(RecommendationTagRow::getTagId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new RecommendationInput(
                row.getAuthorId(), row.getBoardId(), tagIds,
                nvl(row.getViewCount()), nvl(row.getLikeCount()),
                nvl(row.getFavoriteCount()), nvl(row.getCommentCount()),
                isOne(row.getIsFeatured()), row.getPublishedAt());
    }

    /** 批量取候选帖标签并按 postId 分组（组内保持 pt.id 顺序）。 */
    private Map<Long, List<RecommendationTagRow>> loadTags(Set<Long> postIds) {
        if (postIds.isEmpty()) {
            return Map.of();
        }
        return recommendationMapper.findTagsByPostIds(List.copyOf(postIds)).stream()
                .collect(Collectors.groupingBy(RecommendationTagRow::getPostId));
    }

    /** 候选 SQL 已保证 published_at 非空；null 兜底按「最早」处理（排序确定性）。 */
    private static LocalDateTime publishedKey(RecommendationPostRow row) {
        return row.getPublishedAt() == null ? LocalDateTime.MIN : row.getPublishedAt();
    }

    private static int nvl(Integer value) {
        return value == null ? 0 : value;
    }

    private static boolean isOne(Integer value) {
        return value != null && value == 1;
    }

    private RecommendedPostResponse toRecommended(Scored scored) {
        return new RecommendedPostResponse(toListItem(scored.row(), scored.tags()),
                scored.feedScore().reasonType().name(), feedReasonText(scored));
    }

    private RelatedPostResponse toRelated(RelatedScored scored) {
        return new RelatedPostResponse(toListItem(scored.row(), scored.tags()),
                scored.score().reasonType().name(), relatedReasonText(scored));
    }

    private String feedReasonText(Scored scored) {
        RecommendationPostRow row = scored.row();
        return switch (scored.feedScore().reasonType()) {
            case FOLLOWING -> row.getAuthorNickname() == null
                    ? "你关注的人发布了这篇"
                    : "你关注的「" + row.getAuthorNickname() + "」发布了这篇";
            case INTEREST_TAG -> {
                String tagName = tagName(scored.tags(), scored.feedScore().reasonTagId());
                yield tagName == null ? "近期热门" : "因为你常看「" + tagName + "」";
            }
            case INTEREST_BOARD -> row.getBoardName() == null
                    ? "近期热门"
                    : "「" + row.getBoardName() + "」板块的近期内容";
            case FEATURED -> "近期精选";
            default -> "近期热门";
        };
    }

    private String relatedReasonText(RelatedScored scored) {
        RecommendationPostRow row = scored.row();
        return switch (scored.score().reasonType()) {
            case SAME_TAG -> {
                String tagName = tagName(scored.tags(), scored.score().reasonTagId());
                yield tagName == null ? "近期热门" : "同标签「" + tagName + "」";
            }
            case SAME_BOARD -> row.getBoardName() == null
                    ? "近期热门"
                    : "同板块「" + row.getBoardName() + "」";
            default -> "近期热门";
        };
    }

    private String tagName(List<RecommendationTagRow> tags, Long tagId) {
        if (tagId == null) {
            return null;
        }
        for (RecommendationTagRow tag : tags) {
            if (tagId.equals(tag.getTagId())) {
                return tag.getTagName();
            }
        }
        return null;
    }

    /**
     * 映射为既有帖子列表 DTO。构造器参数顺序必须与 record 定义完全一致：
     * id / title / summary / status / board / tags / author / viewCount / likeCount /
     * commentCount / favoriteCount / isPinned / isFeatured / publishedAt / createdAt / isLocked。
     */
    private PostListItemResponse toListItem(RecommendationPostRow row, List<RecommendationTagRow> tags) {
        PostListItemResponse.BoardBrief board = row.getBoardId() == null ? null
                : new PostListItemResponse.BoardBrief(row.getBoardId(), row.getBoardSlug(), row.getBoardName());
        List<PostListItemResponse.TagBrief> tagBriefs = tags.stream()
                .map(tag -> new PostListItemResponse.TagBrief(tag.getTagId(), tag.getTagName()))
                .toList();
        PostAuthorResponse author = row.getAuthorId() == null ? null
                : new PostAuthorResponse(row.getAuthorId(), row.getAuthorUsername(), row.getAuthorNickname(),
                row.getAuthorAvatarUrl(), row.getAuthorRole());
        return new PostListItemResponse(
                row.getId(), row.getTitle(), row.getSummary(), PostStatus.PUBLISHED,
                board, tagBriefs, author,
                nvl(row.getViewCount()), nvl(row.getLikeCount()), nvl(row.getCommentCount()),
                nvl(row.getFavoriteCount()),
                isOne(row.getIsPinned()), isOne(row.getIsFeatured()),
                row.getPublishedAt(), row.getCreatedAt(), isOne(row.getIsLocked()));
    }

    /** 推荐流单条打分结果（行 + 分数 + 标签）。 */
    private record Scored(RecommendationPostRow row, FeedScore feedScore,
                          List<RecommendationTagRow> tags) {
    }

    /** 相关推荐单条打分结果。 */
    private record RelatedScored(RecommendationPostRow row, RelatedScore score,
                                 List<RecommendationTagRow> tags) {
    }

    /** 兴趣画像（已截断到 Top 3 板块 / Top 5 标签）。 */
    private record InterestProfile(Map<Long, Integer> boardWeights,
                                   Map<Long, Integer> tagWeights) {
    }
}
