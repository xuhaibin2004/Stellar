package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.content.service.PostInteractionCounts;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.vo.FavoriteToggleResponse;
import com.stellarloft.content.vo.InteractionStateResponse;
import com.stellarloft.content.vo.LikeToggleResponse;
import com.stellarloft.content.entity.PostFavorite;
import com.stellarloft.content.entity.PostLike;
import com.stellarloft.content.event.PostFavoritedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.content.map.FavoritePostQueryMapper;
import com.stellarloft.content.map.PostFavoriteMapper;
import com.stellarloft.content.map.PostLikeMapper;
import com.stellarloft.content.service.InteractionService;
import com.stellarloft.content.support.ContentBlockGuard;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;

import java.util.List;

/**
 * 互动服务实现。
 *
 * <p>幂等由数据库唯一键兜底：直接尝试插入，撞键按「已存在」处理，绝不重复计数。
 * 插入前不做 SELECT，避免 RR 快照导致撞键后的计数回读陈旧。
 * 计数调整与记录插入/删除在同一事务内；计数 SQL 带 GREATEST(...,0)，不会出现负数。
 */
@Slf4j
@Service
public class InteractionServiceImpl implements InteractionService {

    private final PostLikeMapper postLikeMapper;
    private final PostFavoriteMapper postFavoriteMapper;
    private final FavoritePostQueryMapper favoritePostQueryMapper;
    private final PostService postService;
    private final UserFacade userService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    /** 拉黑扩域（P0）：点赞 / 收藏前的双向拦截，fail-closed */
    private final ContentBlockGuard contentBlockGuard;

    public InteractionServiceImpl(PostLikeMapper postLikeMapper, PostFavoriteMapper postFavoriteMapper,
                                  FavoritePostQueryMapper favoritePostQueryMapper, PostService postService,
                                  UserFacade userService, ApplicationEventPublisher eventPublisher,
                                  PlatformTransactionManager transactionManager, ContentBlockGuard contentBlockGuard) {
        this.postLikeMapper = postLikeMapper;
        this.postFavoriteMapper = postFavoriteMapper;
        this.favoritePostQueryMapper = favoritePostQueryMapper;
        this.postService = postService;
        this.userService = userService;
        this.eventPublisher = eventPublisher;
        this.contentBlockGuard = contentBlockGuard;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.transactionTemplate.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Override
    public LikeToggleResponse like(Long postId, Long userId) {
        // 草稿/已删帖 → 20004（互动只允许触达公开内容）；远端用户守卫留在事务外（PERF-01）
        PostRef post = postService.requirePublishedRef(postId);
        userService.requireActiveUser(userId);
        // 自赞禁止：既堵自刷声望，也修掉 like_received_count 可自增的旧口径（激励成长轮次行为变更）
        if (post.authorId().equals(userId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能给自己的帖子点赞");
        }
        // 拉黑守卫：事务外。unlike 刻意不拦——撤回历史点赞必须始终可用
        contentBlockGuard.assertNotBlocked(userId, post.authorId());

        return transactionTemplate.execute(status -> {
            if (insertLikeIfAbsent(postId, userId)) {
                postService.adjustLikeCount(postId, 1);
                eventPublisher.publishEvent(new PostLikedEvent(postId, post.title(), post.authorId(), userId));
                eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                        new UserInteractionSyncEvent.AdjustLikeReceivedCount(post.authorId(), 1),
                        new UserInteractionSyncEvent.AdjustReputation(
                                post.authorId(), ReputationAction.POST_LIKED, "POST", postId)
                )));
                log.info("帖子点赞: postId={}, userId={}", postId, userId);
            }
            return new LikeToggleResponse(true, countLike(postId));
        });
    }

    @Override
    public LikeToggleResponse unlike(Long postId, Long userId) {
        PostRef post = postService.requirePublishedRef(postId);
        userService.requireActiveUser(userId);
        // unlike 不做自赞限制：历史自赞数据允许取消

        return transactionTemplate.execute(status -> {
            int deleted = postLikeMapper.delete(likeWrapper(postId, userId));
            if (deleted > 0) {
                postService.adjustLikeCount(postId, -1);
                // 取消点赞回滚获赞数与声望，在提交后异步同步；不删除历史通知
                eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                        new UserInteractionSyncEvent.AdjustLikeReceivedCount(post.authorId(), -1),
                        new UserInteractionSyncEvent.AdjustReputation(
                                post.authorId(), ReputationAction.POST_LIKE_CANCELED, "POST", postId)
                )));
                log.info("取消点赞: postId={}, userId={}", postId, userId);
            }
            return new LikeToggleResponse(false, countLike(postId));
        });
    }

    @Override
    public FavoriteToggleResponse favorite(Long postId, Long userId) {
        PostRef post = postService.requirePublishedRef(postId);
        userService.requireActiveUser(userId);
        // 自藏禁止：与自赞同一口径（激励成长轮次行为变更）
        if (post.authorId().equals(userId)) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "不能给自己的帖子收藏");
        }
        // 拉黑守卫：事务外。unfavorite 刻意不拦——撤回历史收藏必须始终可用
        contentBlockGuard.assertNotBlocked(userId, post.authorId());

        return transactionTemplate.execute(status -> {
            if (insertFavoriteIfAbsent(postId, userId)) {
                postService.adjustFavoriteCount(postId, 1);
                eventPublisher.publishEvent(new PostFavoritedEvent(postId, post.title(), post.authorId(), userId));
                eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                        new UserInteractionSyncEvent.AdjustReputation(
                                post.authorId(), ReputationAction.POST_FAVORITED, "POST", postId)
                )));
                log.info("帖子收藏: postId={}, userId={}", postId, userId);
            }
            return new FavoriteToggleResponse(true, countFavorite(postId));
        });
    }

    @Override
    public FavoriteToggleResponse unfavorite(Long postId, Long userId) {
        PostRef post = postService.requirePublishedRef(postId);
        userService.requireActiveUser(userId);
        // unfavorite 不做自藏限制：历史自藏数据允许取消

        return transactionTemplate.execute(status -> {
            int deleted = postFavoriteMapper.delete(favoriteWrapper(postId, userId));
            if (deleted > 0) {
                postService.adjustFavoriteCount(postId, -1);
                eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                        new UserInteractionSyncEvent.AdjustReputation(
                                post.authorId(), ReputationAction.POST_FAVORITE_CANCELED, "POST", postId)
                )));
                log.info("取消收藏: postId={}, userId={}", postId, userId);
            }
            return new FavoriteToggleResponse(false, countFavorite(postId));
        });
    }

    @Override
    public InteractionStateResponse state(Long postId, Long userId) {
        PostInteractionCounts counts = postService.getInteractionCounts(postId);
        // 游客（userId=null）不需要查关系表，两个布尔恒 false
        boolean liked = userId != null && postLikeMapper.selectCount(likeWrapper(postId, userId)) > 0;
        boolean favorited = userId != null && postFavoriteMapper.selectCount(favoriteWrapper(postId, userId)) > 0;
        return new InteractionStateResponse(liked, favorited, counts.likeCount(), counts.favoriteCount());
    }

    @Override
    public PageResult<PostListItemResponse> pageMyFavorites(Long userId, int page, int pageSize) {
        userService.requireActiveUser(userId);
        List<Long> blockedIds = userService.listBlockedRelationIds(userId);
        // 只读联表 SQL 内完成分页与总数（收藏关系在 interaction，帖子字段仍由 content 组装）
        IPage<Long> idPage = favoritePostQueryMapper.selectFavoritePostIds(
                new Page<>(page, pageSize), userId, blockedIds);
        List<PostListItemResponse> items = postService.listItemsByIds(idPage.getRecords());
        return new PageResult<>(items, (int) idPage.getTotal(), (int) idPage.getCurrent(), (int) idPage.getSize());
    }

    // ===== 内部辅助 =====

    /**
     * 直接插入，唯一键冲突即视为已存在。
     *
     * <p>不能在插入前先 select：RR 下这次查询会建立旧快照，撞键后的计数回读会返回陈旧值。
     */
    private boolean insertLikeIfAbsent(Long postId, Long userId) {
        PostLike row = new PostLike();
        row.setPostId(postId);
        row.setUserId(userId);
        try {
            postLikeMapper.insert(row);
            return true;
        } catch (DuplicateKeyException e) {
            // 并发双请求：另一个请求已插入，本次不重复计数
            log.debug("点赞并发冲突，按已存在处理: postId={}, userId={}", postId, userId);
            return false;
        }
    }

    private boolean insertFavoriteIfAbsent(Long postId, Long userId) {
        PostFavorite row = new PostFavorite();
        row.setPostId(postId);
        row.setUserId(userId);
        try {
            postFavoriteMapper.insert(row);
            return true;
        } catch (DuplicateKeyException e) {
            log.debug("收藏并发冲突，按已存在处理: postId={}, userId={}", postId, userId);
            return false;
        }
    }

    private LambdaQueryWrapper<PostLike> likeWrapper(Long postId, Long userId) {
        return new LambdaQueryWrapper<PostLike>()
                .eq(PostLike::getPostId, postId)
                .eq(PostLike::getUserId, userId);
    }

    private LambdaQueryWrapper<PostFavorite> favoriteWrapper(Long postId, Long userId) {
        return new LambdaQueryWrapper<PostFavorite>()
                .eq(PostFavorite::getPostId, postId)
                .eq(PostFavorite::getUserId, userId);
    }

    private int countLike(Long postId) {
        return postService.getInteractionCounts(postId).likeCount();
    }

    private int countFavorite(Long postId) {
        return postService.getInteractionCounts(postId).favoriteCount();
    }
}
