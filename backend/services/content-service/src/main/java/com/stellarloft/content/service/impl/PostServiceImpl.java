package com.stellarloft.content.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.api.PageResult;
import com.stellarloft.content.api.QuotaType;
import com.stellarloft.identity.api.ReputationAction;
import com.stellarloft.content.domain.service.ReviewPolicy;
import com.stellarloft.content.domain.service.SensitiveContentGuard;
import com.stellarloft.content.converter.PostConverter;
import com.stellarloft.content.vo.PostAdminRef;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.dto.PostCreateRequest;
import com.stellarloft.content.vo.PostDetailResponse;
import com.stellarloft.content.service.PostInteractionCounts;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.PostRef;
import com.stellarloft.content.vo.PostReviewItem;
import com.stellarloft.content.dto.PostUpdateRequest;
import com.stellarloft.content.entity.Board;
import com.stellarloft.content.entity.Post;
import com.stellarloft.content.entity.PostTag;
import com.stellarloft.content.entity.Tag;
import com.stellarloft.content.map.ContentVisibility;
import com.stellarloft.content.map.PostMapper;
import com.stellarloft.content.map.PostTagMapper;
import com.stellarloft.content.support.FollowingTagFilter;
import com.stellarloft.content.support.RecommendationCacheInvalidator.PostChanged;
import com.stellarloft.content.service.ContentCascadeDeleteService;
import com.stellarloft.content.service.BoardService;
import com.stellarloft.content.service.PostService;
import com.stellarloft.content.service.PostViewService;
import com.stellarloft.content.service.TagFollowService;
import com.stellarloft.content.service.TagService;
import com.stellarloft.common.util.MarkdownSummary;
import com.stellarloft.common.util.SqlLikeSupport;
import com.stellarloft.content.domain.service.TagNames;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.service.ContentQuotaService;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.content.client.UserFacade;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 帖子服务实现（写路径）。
 * 关键约束：
 * - 越权：编辑/发布/删除必须 author_id == 当前用户；他人草稿一律 404（不泄漏存在性）
 * - 计数一致性：发布/删除/板块变更/标签变更与计数调整在同一 @Transactional；计数用原子 SQL
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class PostServiceImpl implements PostService {

    /** 帖子标签上限 */
    public static final int MAX_TAGS = 5;

    /** 正文长度上限 */
    public static final int MAX_CONTENT_LENGTH = 100_000;

    /** 发布标题下限（上限 120 由 DTO @Size 保证，这里独立校验保持 Service 健壮） */
    public static final int PUBLISH_TITLE_MIN = 5;

    /** 发布标题上限 */
    public static final int PUBLISH_TITLE_MAX = 120;

    /** 驳回原因长度上限（review_note 列宽 VARCHAR(255)） */
    public static final int MAX_REVIEW_NOTE = 255;

    private final PostMapper postMapper;
    private final PostTagMapper postTagMapper;
    private final BoardService boardService;
    private final TagService tagService;
    /** @标签关注轮次（V52）：只看我关注标签的帖子列表用，只读调用 */
    private final TagFollowService tagFollowService;
    private final UserFacade userService;
    private final PostViewService postViewService;
    private final SensitiveContentGuard sensitiveWordChecker;
    private final ReviewPolicy reviewPolicy;
    /** @提醒轮次：只在「首次公开可见」的分支调用，编辑已发布内容不重新提醒 */
    private final MentionService mentionService;
    private final ApplicationEventPublisher eventPublisher;
    private final TransactionTemplate transactionTemplate;
    private final ContentQuotaService contentQuotaService;
    private final ContentCascadeDeleteService cascadeDeleteService;

    @Override
    public PostDetailResponse create(Long authorId, PostCreateRequest request) {
        // 跨服务用户校验、每日配额等级与先审后发判定全在事务外完成（PERF-01）
        userService.requireActiveUser(authorId);
        userService.assertCanCreateContent(authorId);
        // 每日创作配额：草稿也计（按提交次数），publish/update 不再重复检查
        var level = userService.levelOf(authorId);
        sensitiveWordChecker.assertClean(request.title(), request.contentMarkdown());
        Board board = boardService.requireActiveById(request.boardId());
        List<String> tagNames = normalizeTagNames(request.tagNames());

        boolean publish = request.publish();
        // 先审后发判定：只在「要发布」时评估（草稿无所谓）；命中则 PENDING 且不写 published_at、不动计数
        boolean review = false;
        if (publish) {
            validateForPublish(request.title(), request.contentMarkdown(), tagNames);
            review = reviewPolicy.requiresReview(userService.authorSnapshot(authorId));
        }
        final boolean needReview = review;

        record CreatedPost(Post saved, List<Tag> tags) {
        }

        CreatedPost created = transactionTemplate.execute(status -> {
            boardService.requireByIdForUpdate(request.boardId()).requireActive();
            if (publish) {
                userService.requireActiveUser(authorId);
            }
            contentQuotaService.reserve(authorId, level, QuotaType.POST);
            Post post = new Post();
            post.setAuthorId(authorId);
            post.setBoardId(board.getId());
            post.setTitle(trimToEmpty(request.title()));
            post.setContentMd(request.contentMarkdown() == null ? "" : request.contentMarkdown());
            post.setSummary(MarkdownSummary.of(post.getContentMd()));
            post.setStatus(publish ? (needReview ? Post.STATUS_PENDING : Post.STATUS_PUBLISHED) : Post.STATUS_DRAFT);
            post.setViewCount(0);
            post.setCommentCount(0);
            post.setLikeCount(0);
            post.setFavoriteCount(0);
            post.setHotScore(0);
            post.setIsPinned(0);
            post.setIsFeatured(0);
            post.setIsLocked(0);
            if (publish && !needReview) {
                post.setPublishedAt(LocalDateTime.now());
            }
            postMapper.insert(post);

            List<Tag> tags = saveTags(post.getId(), tagNames, Set.of());
            if (publish && !needReview) {
                adjustCountsOnPublish(authorId, board.getId(), tags, 1);
            }
            logDecision("帖子创建", post.getId(), authorId, post.getStatus(), needReview);
            return new CreatedPost(requirePostRow(post.getId()), tags);
        });

        if (publish && !needReview) {
            // @提醒查人在事务提交后执行，避免占库连接等 Feign
            mentionService.onPostPublished(created.saved().getId(), authorId,
                    created.saved().getTitle(), created.saved().getContentMd());
        }
        return toDetail(created.saved(), created.tags());
    }

    @Override
    public PostDetailResponse update(Long postId, Long operatorId, PostUpdateRequest request) {
        userService.requireActiveUser(operatorId);
        userService.assertCanCreateContent(operatorId);
        sensitiveWordChecker.assertClean(request.title(), request.contentMarkdown());
        Post pre = requireOwnedPost(postId, operatorId);
        // 审核中不可编辑：防止「审核看到的是 A、通过后变成 B」；作者只能删除撤回或等驳回
        if (Post.STATUS_PENDING.equals(pre.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容审核中，暂不可编辑");
        }
        List<String> tagNames = normalizeTagNames(request.tagNames());
        boolean prePublished = Post.STATUS_PUBLISHED.equals(pre.getStatus());
        boolean toPublish = request.publish();
        if (prePublished || toPublish) {
            validateForPublish(request.title(), request.contentMarkdown(), tagNames);
        }
        boolean preReview = !prePublished && toPublish
                && reviewPolicy.requiresReview(userService.authorSnapshot(operatorId));

        record UpdatedPost(Post saved, List<Tag> tags, boolean newlyPublished) {
        }

        UpdatedPost updated = transactionTemplate.execute(status -> {
            Map<Long, Board> boards = lockBoards(pre.getBoardId(), request.boardId());
            Post post = requireOwnedPostForUpdate(postId, operatorId);
            if (Post.STATUS_PENDING.equals(post.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容审核中，暂不可编辑");
            }
            if (!boards.containsKey(post.getBoardId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
            }
            boolean wasPublished = Post.STATUS_PUBLISHED.equals(post.getStatus());
            boolean wasRejected = Post.STATUS_REJECTED.equals(post.getStatus());
            Long oldBoardId = post.getBoardId();
            Board board = boards.get(request.boardId());
            if (wasRejected || (!wasPublished && toPublish) || !oldBoardId.equals(board.getId())) {
                board.requireActive();
            }
            if (wasRejected || (!wasPublished && toPublish)) {
                userService.requireActiveUser(operatorId);
            }

            if (wasPublished || toPublish) {
                validateForPublish(request.title(), request.contentMarkdown(), tagNames);
            }
            boolean review = !wasPublished && toPublish && preReview;

            List<Tag> oldTags = wasPublished ? loadTags(postId) : List.of();

            post.setBoardId(board.getId());
            post.setTitle(trimToEmpty(request.title()));
            post.setContentMd(request.contentMarkdown() == null ? "" : request.contentMarkdown());
            post.setSummary(MarkdownSummary.of(post.getContentMd()));
            if (!wasPublished && toPublish) {
                if (review) {
                    post.setStatus(Post.STATUS_PENDING);
                } else {
                    post.setStatus(Post.STATUS_PUBLISHED);
                    post.setPublishedAt(LocalDateTime.now());
                }
                post.setReviewNote(null);
            } else if (wasRejected) {
                post.setStatus(Post.STATUS_DRAFT);
                post.setReviewNote(null);
            } else if (wasPublished) {
                post.setLastEditedAt(LocalDateTime.now());
            }
            postMapper.updateById(post);
            if (wasRejected) {
                postMapper.update(null, new LambdaUpdateWrapper<Post>()
                        .eq(Post::getId, postId)
                        .set(Post::getReviewNote, null)
                        .set(Post::getReviewedAt, null));
            }

            // 编辑场景的保留集合：该帖子当前已关联的标签 ID（含已停用）。必须在 replaceTags 删除之前取，
            // 否则先删后插会让「原本就有」的信息丢失，停用标签会被误判成新选标签。
            // 但「驳回重提 / 草稿发布」是一次新的发布动作，必须按新内容强校验（与上面的 board.requireActive() 同口径）：
            // 否则可以先把标签挂到草稿上，等管理员停用该标签后再发布，绕过 I4（停用标签不能被新内容使用）。
            Set<Long> retainableTagIds;
            if (wasRejected || (!wasPublished && toPublish)) {
                retainableTagIds = Set.of();
            } else if (wasPublished) {
                retainableTagIds = oldTags.stream().map(Tag::getId).collect(Collectors.toSet());
            } else {
                // 草稿保存（不发布）/ 隐藏内容编辑：允许保留原有的已停用标签
                retainableTagIds = currentTagIds(postId);
            }

            List<Tag> newTags = replaceTags(postId, tagNames, retainableTagIds);
            boolean newlyPublished = false;
            if (wasPublished) {
                if (!oldBoardId.equals(board.getId())) {
                    boardService.adjustPostCount(oldBoardId, -1);
                    boardService.adjustPostCount(board.getId(), 1);
                }
                adjustTagCountDiff(oldTags, newTags);
                eventPublisher.publishEvent(new PostChanged(postId));
            } else if (toPublish && !review) {
                adjustCountsOnPublish(operatorId, board.getId(), newTags, 1);
                newlyPublished = true;
            }
            logDecision("帖子更新", postId, operatorId, post.getStatus(), review);
            return new UpdatedPost(requirePostRow(postId), newTags, newlyPublished);
        });

        if (updated.newlyPublished()) {
            mentionService.onPostPublished(postId, operatorId,
                    updated.saved().getTitle(), updated.saved().getContentMd());
        }
        return toDetail(updated.saved(), updated.tags());
    }

    @Override
    public PostDetailResponse publish(Long postId, Long operatorId) {
        userService.requireActiveUser(operatorId);
        userService.assertCanCreateContent(operatorId);
        Post pre = requireOwnedPost(postId, operatorId);
        if (!Post.STATUS_DRAFT.equals(pre.getStatus()) && !Post.STATUS_REJECTED.equals(pre.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED);
        }
        sensitiveWordChecker.assertClean(pre.getTitle(), pre.getContentMd());
        boardService.requireActiveById(pre.getBoardId());
        List<String> preTags = normalizeTagNames(loadTags(postId).stream().map(Tag::getName).toList());
        validateForPublish(pre.getTitle(), pre.getContentMd(), preTags);
        boolean review = reviewPolicy.requiresReview(userService.authorSnapshot(operatorId));

        record PublishedPost(Post saved, List<Tag> tags) {
        }

        PublishedPost published = transactionTemplate.execute(status -> {
            Board board = boardService.requireByIdForUpdate(pre.getBoardId());
            Post post = requireOwnedPostForUpdate(postId, operatorId);
            if (!Post.STATUS_DRAFT.equals(post.getStatus()) && !Post.STATUS_REJECTED.equals(post.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED);
            }
            if (!board.getId().equals(post.getBoardId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
            }
            board.requireActive();
            userService.requireActiveUser(operatorId);
            sensitiveWordChecker.assertClean(post.getTitle(), post.getContentMd());
            List<String> tagNames = normalizeTagNames(loadTags(postId).stream().map(Tag::getName).toList());
            validateForPublish(post.getTitle(), post.getContentMd(), tagNames);

            if (review) {
                post.setStatus(Post.STATUS_PENDING);
            } else {
                post.setStatus(Post.STATUS_PUBLISHED);
                post.setPublishedAt(LocalDateTime.now());
            }
            post.setReviewNote(null);
            postMapper.updateById(post);
            postMapper.update(null, new LambdaUpdateWrapper<Post>()
                    .eq(Post::getId, postId)
                    .set(Post::getReviewNote, null)
                    .set(Post::getReviewedAt, null));

            List<Tag> tags = tagService.findOrCreateByNames(tagNames, Set.of());
            if (!review) {
                adjustCountsOnPublish(operatorId, board.getId(), tags, 1);
            }
            logDecision("帖子发布", postId, operatorId, post.getStatus(), review);
            return new PublishedPost(requirePostRow(postId), tags);
        });

        if (!review) {
            mentionService.onPostPublished(postId, operatorId,
                    published.saved().getTitle(), published.saved().getContentMd());
        }
        return toDetail(published.saved(), published.tags());
    }

    @Override
    public void delete(Long postId, Long operatorId) {
        userService.requireActiveUser(operatorId);
        Post pre = requireOwnedPost(postId, operatorId);
        transactionTemplate.executeWithoutResult(status -> {
            boardService.requireByIdForUpdate(pre.getBoardId());
            Post post = requireOwnedPostForUpdate(postId, operatorId);
            assertBoardUnchanged(pre.getBoardId(), post.getBoardId());
            boolean wasPublished = Post.STATUS_PUBLISHED.equals(post.getStatus());
            if (wasPublished) {
                boardService.adjustPostCount(post.getBoardId(), -1);
                for (Tag tag : loadTags(postId)) {
                    tagService.adjustPostCount(tag.getId(), -1);
                }
                eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                        new UserInteractionSyncEvent.AdjustPostCount(operatorId, -1),
                        new UserInteractionSyncEvent.RevokePostInteractions(
                                operatorId, postId, nvl(post.getLikeCount()), nvl(post.getFavoriteCount())))));
            }
            cascadeDeleteService.deletePost(postId);
            log.info("帖子删除: postId={}, operatorId={}, wasPublished={}", postId, operatorId, wasPublished);
        });
    }

    // ===== 读路径 =====

    @Override
    public PageResult<PostListItemResponse> pagePublished(int page, int pageSize, Long boardId, Long tagId,
                                                          Long authorId, String keyword, String sort) {
        return pagePublished(page, pageSize, boardId, tagId, authorId, keyword, sort, false, false, null);
    }

    @Override
    public PageResult<PostListItemResponse> pagePublished(int page, int pageSize, Long boardId, Long tagId,
                                                          Long authorId, String keyword, String sort,
                                                          boolean following, Long viewerId) {
        // 旧签名：不含关注标签流（互动域 / 关注流轮次的调用方保持不变）
        return pagePublished(page, pageSize, boardId, tagId, authorId, keyword, sort, following, false, viewerId);
    }

    @Override
    public PageResult<PostListItemResponse> pagePublished(int page, int pageSize, Long boardId, Long tagId,
                                                          Long authorId, String keyword, String sort,
                                                          boolean following, boolean followingTags, Long viewerId) {
        // 两种「只看关注」互斥：叠加后结果既受作者又受标签约束，语义无法解释，也让前端无从回显
        if (following && followingTags) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "following 与 followingTags 不能同时为 true");
        }
        // 关注流 / 关注标签流：查询参数 Security 拦不住，必须在这里显式要求登录
        if (following && viewerId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        if (followingTags && viewerId == null) {
            throw new BizException(ErrorCode.UNAUTHORIZED);
        }
        List<Long> followeeIds = null;
        // 关注标签流：先取「我关注的启用标签」，为空直接空页（不查库，也不报错）
        List<Long> followedTagIds = null;
        if (followingTags) {
            followedTagIds = tagFollowService.followingActiveTagIds(viewerId);
            if (followedTagIds.isEmpty()) {
                return new PageResult<>(List.of(), 0, page, pageSize);
            }
        }
        List<Long> blockedIds = viewerId == null ? List.of() : userService.listBlockedRelationIds(viewerId);
        // 指定作者与查看者互黑：公开列表直接空页，避免通过 authorId 探测对方作品
        if (!following && authorId != null && blockedIds.contains(authorId)) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }
        if (following) {
            followeeIds = userService.listFolloweeIds(viewerId);
            if (followeeIds.isEmpty()) {
                // 没关注任何人 → 空页（不查库，也不报错）
                return new PageResult<>(List.of(), 0, page, pageSize);
            }
        }

        // tagId 过滤：改用参数绑定的 EXISTS 子查询（热标签关联行可能上万，不再把全量 ID 拉进内存再 IN）；
        // 标签不存在 → 20004；EXISTS 天然返回空集，无需提前短路
        if (tagId != null) {
            tagService.requireById(tagId);
        }

        // 关键词：剥离 % _ \ 后为空（如输入 "%"）→ 直接返回空页，避免 LIKE '%%' 放大结果
        boolean keywordProvided = StringUtils.hasText(keyword);
        String strippedKeyword = keywordProvided ? SqlLikeSupport.stripWildcards(keyword) : "";
        if (keywordProvided && strippedKeyword.isEmpty()) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }

        LambdaQueryWrapper<Post> wrapper = new LambdaQueryWrapper<>();
        // 列表排除正文大字段 content_md
        wrapper.select(Post.class, info -> !"content_md".equals(info.getColumn()));
        // 公开列表只查已发布（逻辑删除由 MyBatis-Plus 自动附加 deleted=0）
        wrapper.eq(Post::getStatus, Post.STATUS_PUBLISHED);
        applyPublicAuthorVisibility(wrapper, viewerId);
        if (!blockedIds.isEmpty()) {
            // 关注流也兜底排除残留脏关注：拉黑时已解互关，但历史数据可能尚未清洗
            wrapper.notIn(Post::getAuthorId, blockedIds);
        }
        if (boardId != null) {
            wrapper.eq(Post::getBoardId, boardId);
        }
        if (followeeIds != null) {
            // 关注流优先：authorId 与之互斥，避免「既看关注的人又看指定作者」的语义歧义
            wrapper.in(Post::getAuthorId, followeeIds);
        } else if (authorId != null) {
            wrapper.eq(Post::getAuthorId, authorId);
        }
        if (tagId != null) {
            wrapper.apply("EXISTS (SELECT 1 FROM t_post_tag pt WHERE pt.post_id = t_post.id AND pt.tag_id = {0})",
                    tagId);
        }
        if (followedTagIds != null) {
            // 关注标签流：标签 ID 全部走 {0}..{n} 预编译参数，表名 / 列名是本类写死的常量
            wrapper.apply(FollowingTagFilter.exists("t_post_tag", "post_id", "t_post", followedTagIds.size()),
                    followedTagIds.toArray());
        }
        if (!strippedKeyword.isEmpty()) {
            // 无通配符残留，like 的 % 仅由 MP 包装，词面按字面量匹配
            wrapper.and(w -> w.like(Post::getTitle, strippedKeyword).or().like(Post::getContentMd, strippedKeyword));
        }
        // 排序：latest → is_pinned DESC, published_at DESC, id DESC；
        //      hot → is_pinned DESC, hot_score DESC（浏览1/赞5/藏10/评15 的加权分）, published_at DESC, id DESC
        wrapper.orderByDesc(Post::getIsPinned);
        if ("hot".equalsIgnoreCase(sort)) {
            wrapper.orderByDesc(Post::getHotScore);
        }
        wrapper.orderByDesc(Post::getPublishedAt).orderByDesc(Post::getId);

        Page<Post> result = postMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(assembleListItems(result.getRecords()), (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PageResult<PostListItemResponse> pageMine(Long operatorId, String status, int page, int pageSize) {
        LambdaQueryWrapper<Post> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Post.class, info -> !"content_md".equals(info.getColumn()));
        wrapper.eq(Post::getAuthorId, operatorId);
        // 隐藏内容对作者也不可见（与详情口径一致），因此「我的帖子」同样排除 HIDDEN
        wrapper.ne(Post::getStatus, Post.STATUS_HIDDEN);
        if (Post.STATUS_DRAFT.equals(status) || Post.STATUS_PUBLISHED.equals(status)
                || Post.STATUS_PENDING.equals(status) || Post.STATUS_REJECTED.equals(status)) {
            wrapper.eq(Post::getStatus, status);
        }
        // ALL 或未知值不过滤状态：包含草稿/待审/未通过，但不含隐藏
        wrapper.orderByDesc(Post::getUpdatedAt).orderByDesc(Post::getId);
        Page<Post> result = postMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(assembleListItems(result.getRecords()), (int) result.getTotal(), (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public PostDetailResponse getDetail(Long postId, Long viewerId, String clientIp) {
        Post post = Optional.ofNullable(postMapper.selectVisibleById(postId, viewerId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "帖子不存在"));
        boolean owner = viewerId != null && post.getAuthorId().equals(viewerId);
        if (Post.STATUS_PUBLISHED.equals(post.getStatus())) {
            if (viewerId != null && !owner
                    && userService.listBlockedRelationIds(viewerId).contains(post.getAuthorId())) {
                throw new BizException(ErrorCode.NOT_FOUND, "帖子不存在");
            }
            // 浏览计数按「帖子 + 查看者 + 自然日」去重：只有当天首次浏览才 +1
            boolean counted = postViewService.recordView(postId, viewerId, clientIp);
            if (counted) {
                post.setViewCount(post.getViewCount() + 1);
            }
        } else if (Post.STATUS_HIDDEN.equals(post.getStatus()) || !owner) {
            // 草稿 / 待审 / 未通过仅作者可见（审核横幅）；HIDDEN 对所有人（含作者）按不存在处理，
            // 否则作者可经 update(publish=true) 把被隐藏的内容翻回公开，绕过治理
            throw new BizException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        return toDetail(post, loadTags(postId));
    }

    // ===== 互动域扩展 =====

    @Override
    public PostRef requirePublishedRef(Long postId) {
        Post post = requirePublishedPost(postId);
        return toRef(post);
    }

    @Override
    public PostRef reportRef(Long postId) {
        // 举报只允许触达公开内容：草稿 / 隐藏 / 已删一律按不存在处理
        return requirePublishedRef(postId);
    }

    @Override
    public PostRef requireCommentableRef(Long postId) {
        Post post = requirePublishedPost(postId);
        if (isLocked(post)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "帖子已锁定，暂不能评论");
        }
        return toRef(post);
    }

    @Override
    public PostAdminRef adminRef(Long postId) {
        Post post = requirePostRow(postId);
        return new PostAdminRef(post.getId(), post.getAuthorId(), post.getTitle(), post.getStatus(),
                isPinned(post), isFeatured(post), isLocked(post));
    }

    @Override
    public PageResult<PostListItemResponse> adminPage(String status, String keyword, int page, int pageSize) {
        LambdaQueryWrapper<Post> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Post.class, info -> !"content_md".equals(info.getColumn()));
        if (Post.STATUS_PUBLISHED.equals(status) || Post.STATUS_DRAFT.equals(status)
                || Post.STATUS_PENDING.equals(status) || Post.STATUS_REJECTED.equals(status)
                || Post.STATUS_HIDDEN.equals(status)) {
            wrapper.eq(Post::getStatus, status);
        }
        // ALL 或未知值不过滤：后台需要看到隐藏/草稿/待审/未通过
        boolean keywordProvided = StringUtils.hasText(keyword);
        String stripped = keywordProvided ? SqlLikeSupport.stripWildcards(keyword) : "";
        if (keywordProvided && stripped.isEmpty()) {
            return new PageResult<>(List.of(), 0, page, pageSize);
        }
        if (!stripped.isEmpty()) {
            wrapper.and(w -> w.like(Post::getTitle, stripped).or().like(Post::getContentMd, stripped));
        }
        wrapper.orderByDesc(Post::getCreatedAt).orderByDesc(Post::getId);
        Page<Post> result = postMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(assembleListItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    @Transactional
    public void setPinned(Long postId, boolean pinned) {
        requireModeratablePostForUpdate(postId);
        postMapper.update(null, new LambdaUpdateWrapper<Post>()
                .eq(Post::getId, postId)
                .set(Post::getIsPinned, pinned ? 1 : 0));
        log.info("帖子置顶变更: postId={}, pinned={}", postId, pinned);
    }

    @Override
    @Transactional
    public void setFeatured(Long postId, boolean featured) {
        requireModeratablePostForUpdate(postId);
        postMapper.update(null, new LambdaUpdateWrapper<Post>()
                .eq(Post::getId, postId)
                .set(Post::getIsFeatured, featured ? 1 : 0));
        log.info("帖子加精变更: postId={}, featured={}", postId, featured);
    }

    @Override
    @Transactional
    public void setHidden(Long postId, boolean hidden) {
        Post pre = requirePostRow(postId);
        Board board = boardService.requireByIdForUpdate(pre.getBoardId());
        Post post = requirePostForUpdate(postId);
        assertBoardUnchanged(pre.getBoardId(), post.getBoardId());
        // 只允许 PUBLISHED ↔ HIDDEN：草稿不能被隐藏，也不能被「恢复」成公开
        if (hidden && !Post.STATUS_PUBLISHED.equals(post.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有已发布帖子可以隐藏");
        }
        if (!hidden && !Post.STATUS_HIDDEN.equals(post.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有已隐藏帖子可以恢复");
        }
        if (!hidden) {
            board.requireActive();
            userService.requireActiveUser(post.getAuthorId());
        }
        postMapper.update(null, new LambdaUpdateWrapper<Post>()
                .eq(Post::getId, postId)
                .set(Post::getStatus, hidden ? Post.STATUS_HIDDEN : Post.STATUS_PUBLISHED));
        // 声望：隐藏 -5 / 恢复 +5，提交后异步同步
        eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                new UserInteractionSyncEvent.AdjustReputation(
                        post.getAuthorId(),
                        hidden ? ReputationAction.CONTENT_HIDDEN : ReputationAction.CONTENT_RESTORED,
                        "POST", postId))));
        // 隐藏只改可见性，不动任何计数与热度
        log.info("帖子隐藏变更: postId={}, hidden={}", postId, hidden);
    }

    @Override
    @Transactional
    public void setLocked(Long postId, boolean locked) {
        requireModeratablePostForUpdate(postId);
        postMapper.update(null, new LambdaUpdateWrapper<Post>()
                .eq(Post::getId, postId)
                .set(Post::getIsLocked, locked ? 1 : 0));
        log.info("帖子锁定变更: postId={}, locked={}", postId, locked);
    }

    @Override
    @Transactional
    public void moderateDelete(Long postId) {
        Post pre = requirePostRow(postId);
        boardService.requireByIdForUpdate(pre.getBoardId());
        Post post = requirePostForUpdate(postId);
        assertBoardUnchanged(pre.getBoardId(), post.getBoardId());
        boolean wasPublic = Post.STATUS_PUBLISHED.equals(post.getStatus())
                || Post.STATUS_HIDDEN.equals(post.getStatus());
        List<UserInteractionSyncEvent.Command> syncCommands = new ArrayList<>();
        if (wasPublic) {
            syncCommands.add(new UserInteractionSyncEvent.AdjustPostCount(post.getAuthorId(), -1));
            boardService.adjustPostCount(post.getBoardId(), -1);
            for (Tag tag : loadTags(postId)) {
                tagService.adjustPostCount(tag.getId(), -1);
            }
            syncCommands.add(new UserInteractionSyncEvent.RevokePostInteractions(
                    post.getAuthorId(), postId, nvl(post.getLikeCount()), nvl(post.getFavoriteCount())));
        }
        if (Post.STATUS_PUBLISHED.equals(post.getStatus())) {
            syncCommands.add(new UserInteractionSyncEvent.AdjustReputation(
                    post.getAuthorId(), ReputationAction.CONTENT_DELETED, "POST", postId));
        }
        if (!syncCommands.isEmpty()) {
            eventPublisher.publishEvent(new UserInteractionSyncEvent(syncCommands));
        }
        cascadeDeleteService.deletePost(postId);
        log.info("帖子管理员删除: postId={}, status={}", postId, post.getStatus());
    }

    // ===== 审核运营轮次新增：待审队列与通过/驳回 =====

    @Override
    public PageResult<PostReviewItem> reviewPage(int page, int pageSize) {
        LambdaQueryWrapper<Post> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Post.class, info -> !"content_md".equals(info.getColumn()));
        wrapper.eq(Post::getStatus, Post.STATUS_PENDING);
        // 待审队列：先提交先审
        wrapper.orderByAsc(Post::getCreatedAt).orderByAsc(Post::getId);
        Page<Post> result = postMapper.selectPage(new Page<>(page, pageSize), wrapper);
        return new PageResult<>(toReviewItems(result.getRecords()), (int) result.getTotal(),
                (int) result.getCurrent(), (int) result.getSize());
    }

    @Override
    public int countPendingReview() {
        Long count = postMapper.selectCount(new LambdaQueryWrapper<Post>()
                .eq(Post::getStatus, Post.STATUS_PENDING));
        return Math.toIntExact(count == null ? 0 : count);
    }

    @Override
    public void approveReview(Long postId) {
        Post pre = requirePostRow(postId);
        Post approved = transactionTemplate.execute(status -> {
            Board board = boardService.requireByIdForUpdate(pre.getBoardId());
            Post post = requirePostForUpdate(postId);
            // 幂等防线：仅 PENDING 可通过，重复调用 → 20005，绝不重复加计数
            if (!Post.STATUS_PENDING.equals(post.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有待审核帖子可以通过审核");
            }
            if (!board.getId().equals(post.getBoardId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
            }
            board.requireActive();
            userService.requireActiveUser(post.getAuthorId());
            LocalDateTime now = LocalDateTime.now();
            postMapper.update(null, new LambdaUpdateWrapper<Post>()
                    .eq(Post::getId, postId)
                    .set(Post::getStatus, Post.STATUS_PUBLISHED)
                    .set(Post::getPublishedAt, now)
                    .set(Post::getReviewedAt, now)
                    .set(Post::getReviewNote, null));
            // PENDING 期间从未计过数：通过时一次性 +1（板块/标签同事务，作者计数提交后异步同步）
            adjustCountsOnPublish(post.getAuthorId(), post.getBoardId(), loadTags(postId), 1);
            log.info("帖子审核通过: postId={}, authorId={}", postId, post.getAuthorId());
            return post;
        });

        mentionService.onPostPublished(postId, approved.getAuthorId(),
                approved.getTitle(), approved.getContentMd());
    }

    @Override
    @Transactional
    public void rejectReview(Long postId, String note) {
        String trimmed = note == null ? "" : note.trim();
        if (trimmed.isEmpty() || trimmed.length() > MAX_REVIEW_NOTE) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "请填写驳回原因（1-255 字）");
        }
        Post pre = requirePostRow(postId);
        boardService.requireByIdForUpdate(pre.getBoardId());
        Post post = requirePostForUpdate(postId);
        assertBoardUnchanged(pre.getBoardId(), post.getBoardId());
        if (!Post.STATUS_PENDING.equals(post.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "只有待审核帖子可以驳回");
        }
        post.setStatus(Post.STATUS_REJECTED);
        post.setReviewNote(trimmed);
        post.setReviewedAt(LocalDateTime.now());
        // 驳回不动任何计数（PENDING 期间从未计入）
        postMapper.updateById(post);
        log.info("帖子审核驳回: postId={}, authorId={}", postId, post.getAuthorId());
    }

    @Override
    public com.stellarloft.content.vo.AppealRestoreOutcome approveRejectedFromAppeal(Long postId) {
        Post pre = requirePostRow(postId);
        record RestoreOutcome(Post post, com.stellarloft.content.vo.AppealRestoreOutcome outcome) {
        }
        RestoreOutcome result = transactionTemplate.execute(status -> {
            Board board = boardService.requireByIdForUpdate(pre.getBoardId());
            Post post = requirePostForUpdate(postId);
            // 幂等：已恢复发布（含被正常审核通过）直接返回 ALREADY_RESTORED，不报错、不重复计数
            if (Post.STATUS_PUBLISHED.equals(post.getStatus())) {
                return new RestoreOutcome(post, com.stellarloft.content.vo.AppealRestoreOutcome.ALREADY_RESTORED);
            }
            if (!Post.STATUS_REJECTED.equals(post.getStatus())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "仅被驳回的帖子可通过申诉恢复发布");
            }
            if (!board.getId().equals(post.getBoardId())) {
                throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
            }
            board.requireActive();
            userService.requireActiveUser(post.getAuthorId());
            LocalDateTime now = LocalDateTime.now();
            postMapper.update(null, new LambdaUpdateWrapper<Post>()
                    .eq(Post::getId, postId)
                    .set(Post::getStatus, Post.STATUS_PUBLISHED)
                    .set(Post::getPublishedAt, now)
                    .set(Post::getReviewedAt, now)
                    .set(Post::getReviewNote, null));
            // REJECTED 期间从未计过数：恢复发布时一次性 +1，口径与 approveReview 一致，但不发声望
            adjustCountsOnPublish(post.getAuthorId(), post.getBoardId(), loadTags(postId), 1);
            log.info("申诉通过恢复发布: postId={}, authorId={}", postId, post.getAuthorId());
            return new RestoreOutcome(post, com.stellarloft.content.vo.AppealRestoreOutcome.RESTORED);
        });

        if (result.outcome() == com.stellarloft.content.vo.AppealRestoreOutcome.RESTORED) {
            mentionService.onPostPublished(postId, result.post().getAuthorId(),
                    result.post().getTitle(), result.post().getContentMd());
        }
        return result.outcome();
    }

    @Override
    public PostInteractionCounts getInteractionCounts(Long postId) {
        Post post = requirePublishedPost(postId);
        return new PostInteractionCounts(post.getLikeCount(), post.getFavoriteCount());
    }

    @Override
    public void adjustCommentCount(Long postId, int delta) {
        postMapper.adjustCommentCount(postId, delta);
    }

    @Override
    public void adjustLikeCount(Long postId, int delta) {
        postMapper.adjustLikeCount(postId, delta);
    }

    @Override
    public void adjustFavoriteCount(Long postId, int delta) {
        postMapper.adjustFavoriteCount(postId, delta);
    }

    @Override
    public List<PostListItemResponse> listItemsByIds(List<Long> postIds) {
        if (postIds == null || postIds.isEmpty()) {
            return List.of();
        }
        // 去重但保留调用方给的顺序（收藏按收藏时间倒序）
        List<Long> orderedIds = postIds.stream().filter(Objects::nonNull).distinct().toList();
        if (orderedIds.isEmpty()) {
            return List.of();
        }
        LambdaQueryWrapper<Post> wrapper = new LambdaQueryWrapper<>();
        wrapper.select(Post.class, info -> !"content_md".equals(info.getColumn()));
        wrapper.in(Post::getId, orderedIds);
        // 只返回仍公开可见的帖子：收藏后转草稿/被删的帖子不出现在收藏列表
        wrapper.eq(Post::getStatus, Post.STATUS_PUBLISHED);
        applyPublicAuthorVisibility(wrapper, null);

        Map<Long, Post> byId = postMapper.selectList(wrapper).stream()
                .collect(Collectors.toMap(Post::getId, post -> post));
        List<Post> ordered = orderedIds.stream()
                .map(byId::get)
                .filter(Objects::nonNull)
                .toList();
        return assembleListItems(ordered);
    }

    // ===== 内部辅助 =====

    /** 取帖子行；不存在/已删除 → 20004 */
    private Post requirePostRow(Long postId) {
        return Optional.ofNullable(postMapper.selectById(postId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "帖子不存在"));
    }

    /** 写路径统一用锁定读取，串行化同一帖子的状态迁移与计数调整。 */
    private Post requirePostForUpdate(Long postId) {
        return Optional.ofNullable(postMapper.selectByIdForUpdate(postId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "帖子不存在"));
    }

    /**
     * 治理动作的前置状态校验：只有「曾公开」的帖子（PUBLISHED / HIDDEN）可置顶 / 加精 / 锁定。
     * 草稿没有公开过，这些标志对它无意义 → 20005。
     */
    private Post requireModeratablePost(Long postId) {
        Post post = requirePostRow(postId);
        if (Post.STATUS_DRAFT.equals(post.getStatus())) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "草稿不支持该治理操作");
        }
        return post;
    }

    private Post requireModeratablePostForUpdate(Long postId) {
        Post pre = requireModeratablePost(postId);
        boardService.requireByIdForUpdate(pre.getBoardId());
        Post locked = requirePostForUpdate(postId);
        assertBoardUnchanged(pre.getBoardId(), locked.getBoardId());
        return locked;
    }

    private static void assertBoardUnchanged(Long expectedBoardId, Long currentBoardId) {
        if (!expectedBoardId.equals(currentBoardId)) {
            throw new BizException(ErrorCode.STATE_NOT_ALLOWED, "内容状态已变化，请重试");
        }
    }

    private static PostRef toRef(Post post) {
        return PostConverter.toRef(post);
    }

    private static boolean isLocked(Post post) {
        return post.getIsLocked() != null && post.getIsLocked() == 1;
    }

    private static boolean isPinned(Post post) {
        return post.getIsPinned() != null && post.getIsPinned() == 1;
    }

    private static boolean isFeatured(Post post) {
        return post.getIsFeatured() != null && post.getIsFeatured() == 1;
    }

    /**
     * 取「公开可见」的帖子行：不存在、已删除、以及非 PUBLISHED（草稿/未来的 HIDDEN）一律 20004。
     * 互动域（评论 / 点赞 / 收藏）只允许触达这类帖子，且不泄漏草稿的存在性。
     */
    private Post requirePublishedPost(Long postId) {
        Post post = Optional.ofNullable(postMapper.selectVisibleById(postId, null))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "帖子不存在"));
        if (!Post.STATUS_PUBLISHED.equals(post.getStatus())) {
            throw new BizException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        return post;
    }

    /**
     * 取帖子并校验操作权：不存在/已删除 → 20004；
     * 他人的非公开内容（草稿/待审/未通过/隐藏）→ 20004（不泄漏存在性）；非作者的公开内容 → 10004。
     */
    private Post requireOwnedPost(Long postId, Long operatorId) {
        Post post = requirePostRow(postId);
        assertOwnedPost(post, operatorId);
        return post;
    }

    private Post requireOwnedPostForUpdate(Long postId, Long operatorId) {
        Post post = requirePostForUpdate(postId);
        assertOwnedPost(post, operatorId);
        return post;
    }

    private static void assertOwnedPost(Post post, Long operatorId) {
        boolean owner = post.getAuthorId().equals(operatorId);
        // 隐藏内容对作者也不可见；他人的草稿/待审/未通过同样按不存在处理（只有管理员能处置）
        if (Post.STATUS_HIDDEN.equals(post.getStatus())
                || (!owner && !Post.STATUS_PUBLISHED.equals(post.getStatus()))) {
            throw new BizException(ErrorCode.NOT_FOUND, "帖子不存在");
        }
        if (!owner) {
            throw new BizException(ErrorCode.FORBIDDEN, "只有作者可以操作该帖子");
        }
    }

    private static void applyPublicAuthorVisibility(LambdaQueryWrapper<Post> wrapper, Long viewerId) {
        if (viewerId == null) {
            wrapper.apply(ContentVisibility.postAuthor());
        } else {
            wrapper.apply("(" + ContentVisibility.postAuthor() + " OR author_id = {0})", viewerId);
        }
    }

    private Map<Long, Board> lockBoards(Long... boardIds) {
        Map<Long, Board> boards = new java.util.LinkedHashMap<>();
        for (Long id : java.util.Arrays.stream(boardIds).distinct().sorted().toList()) {
            boards.put(id, boardService.requireByIdForUpdate(id));
        }
        return boards;
    }

    /** 标签归一化：去空、trim、大小写不敏感去重（保留首次出现的原文与顺序）、数量与长度上限 */
    private List<String> normalizeTagNames(List<String> tagNames) {
        // 规则与问题标签共用（都在写 t_tag），实现抽到 TagNames 便于两处保持一致
        return TagNames.normalize(tagNames, MAX_TAGS);
    }

    /** 发布校验：标题 5-120、正文非空且 ≤100000、标签 1-5（板块存在性由调用方校验） */
    private void validateForPublish(String title, String contentMarkdown, List<String> tagNames) {
        String trimmed = title == null ? "" : title.trim();
        if (trimmed.length() < PUBLISH_TITLE_MIN || trimmed.length() > PUBLISH_TITLE_MAX) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "标题须为 5-120 个字符");
        }
        if (!StringUtils.hasText(contentMarkdown) || contentMarkdown.length() > MAX_CONTENT_LENGTH) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "正文不能为空且不超过 100000 个字符");
        }
        if (tagNames.isEmpty()) {
            throw new BizException(ErrorCode.VALIDATION_FAILED, "发布前请至少添加 1 个标签");
        }
    }

    /**
     * 按名称解析/创建标签并建立帖子关联（先删后插由 replaceTags 处理；此处纯插入）。
     *
     * @param retainableTagIds 编辑场景允许保留的已停用标签 ID；新建 / 发布传空集合（强校验全部启用）
     */
    private List<Tag> saveTags(Long postId, List<String> tagNames, Set<Long> retainableTagIds) {
        List<Tag> tags = tagService.findOrCreateByNames(tagNames, retainableTagIds);
        for (Tag tag : tags) {
            PostTag postTag = new PostTag();
            postTag.setPostId(postId);
            postTag.setTagId(tag.getId());
            postTagMapper.insert(postTag);
        }
        return tags;
    }

    /** 全量覆盖帖子标签：先删后插（同一事务） */
    private List<Tag> replaceTags(Long postId, List<String> tagNames, Set<Long> retainableTagIds) {
        postTagMapper.delete(new LambdaQueryWrapper<PostTag>().eq(PostTag::getPostId, postId));
        return saveTags(postId, tagNames, retainableTagIds);
    }

    /** 帖子当前已关联的标签 ID（编辑时用于「允许保留已停用标签」的判定，必须在先删后插之前取） */
    private Set<Long> currentTagIds(Long postId) {
        return postTagMapper.selectList(new LambdaQueryWrapper<PostTag>().eq(PostTag::getPostId, postId))
                .stream().map(PostTag::getTagId).collect(Collectors.toSet());
    }

    /** 按关联插入顺序加载帖子标签 */
    private List<Tag> loadTags(Long postId) {
        List<PostTag> relations = postTagMapper.selectList(new LambdaQueryWrapper<PostTag>()
                .eq(PostTag::getPostId, postId)
                .orderByAsc(PostTag::getId));
        if (relations.isEmpty()) {
            return List.of();
        }
        List<Long> tagIds = relations.stream().map(PostTag::getTagId).toList();
        Map<Long, Tag> tagMap = tagService.findByIds(tagIds);
        return relations.stream()
                .map(relation -> tagMap.get(relation.getTagId()))
                .filter(Objects::nonNull)
                .toList();
    }

    /** 发布/删除对三类计数做同向调整：板块/标签同事务，作者计数提交后异步同步 */
    private void adjustCountsOnPublish(Long authorId, Long boardId, List<Tag> tags, int delta) {
        eventPublisher.publishEvent(new UserInteractionSyncEvent(List.of(
                new UserInteractionSyncEvent.AdjustPostCount(authorId, delta))));
        boardService.adjustPostCount(boardId, delta);
        for (Tag tag : tags) {
            tagService.adjustPostCount(tag.getId(), delta);
        }
    }

    /** 标签差集计数：删除的 -1、新增的 +1（仅已发布帖子编辑时调用） */
    private void adjustTagCountDiff(List<Tag> oldTags, List<Tag> newTags) {
        Set<Long> oldIds = oldTags.stream().map(Tag::getId).collect(Collectors.toSet());
        Set<Long> newIds = newTags.stream().map(Tag::getId).collect(Collectors.toSet());
        for (Long id : oldIds) {
            if (!newIds.contains(id)) {
                tagService.adjustPostCount(id, -1);
            }
        }
        for (Long id : newIds) {
            if (!oldIds.contains(id)) {
                tagService.adjustPostCount(id, 1);
            }
        }
    }

    private static String trimToEmpty(String title) {
        return title == null ? "" : title.trim();
    }

    /** 计数列历史极端情况下为 null 时按 0 处理（追回计算用） */
    private static int nvl(Integer value) {
        return value == null ? 0 : value;
    }

    /** 审核决策日志：只打决策 / 模式 / 作者，不打印内容 */
    private void logDecision(String scene, Long postId, Long authorId, String status, boolean review) {
        log.info("{}: postId={}, authorId={}, status={}, reviewDecision={}, mode={}",
                scene, postId, authorId, status, review ? "pending" : "publish", reviewPolicy.mode());
    }

    /** 批量组装待审队列项：板块与作者各查一次（禁止 N+1） */
    private List<PostReviewItem> toReviewItems(List<Post> posts) {
        if (posts.isEmpty()) {
            return List.of();
        }
        Map<Long, Board> boards = boardService.findByIds(
                posts.stream().map(Post::getBoardId).distinct().toList());
        Map<Long, UserBrief> authors = userService.findBriefs(
                posts.stream().map(Post::getAuthorId).distinct().toList());
        return posts.stream()
                .map(post -> {
                    Board board = boards.get(post.getBoardId());
                    return new PostReviewItem(post.getId(), post.getTitle(), post.getSummary(),
                            board == null ? null : board.getName(),
                            toReviewAuthor(authors.get(post.getAuthorId())),
                            post.getCreatedAt());
                })
                .toList();
    }

    private static PostReviewItem.Author toReviewAuthor(UserBrief brief) {
        if (brief == null) {
            return new PostReviewItem.Author(null, null, null, null);
        }
        return new PostReviewItem.Author(brief.id(), brief.nickname(), brief.avatarUrl(), brief.role());
    }

    /** 组装详情响应（单帖场景；列表场景见分页组装的批量版本） */
    private PostDetailResponse toDetail(Post post, List<Tag> tags) {
        return new PostDetailResponse(
                post.getId(),
                post.getTitle(),
                post.getSummary(),
                post.getStatus(),
                toBoardBrief(boardService.findByIds(List.of(post.getBoardId())).get(post.getBoardId()), post.getBoardId()),
                tags.stream()
                        .map(tag -> new PostListItemResponse.TagBrief(tag.getId(), tag.getName()))
                        .toList(),
                toAuthorResponse(userService.findBriefs(List.of(post.getAuthorId())).get(post.getAuthorId()), post.getAuthorId()),
                post.getViewCount(),
                post.getLikeCount(),
                post.getCommentCount(),
                post.getFavoriteCount(),
                isPinned(post),
                isFeatured(post),
                post.getPublishedAt(),
                post.getCreatedAt(),
                post.getContentMd(),
                post.getUpdatedAt(),
                post.getLastEditedAt(),
                isLocked(post),
                post.getReviewNote());
    }

    /** 批量组装列表项：作者/板块/标签各查一次（禁止 N+1） */
    private List<PostListItemResponse> assembleListItems(List<Post> posts) {
        if (posts.isEmpty()) {
            return List.of();
        }
        List<Long> authorIds = posts.stream().map(Post::getAuthorId).distinct().toList();
        List<Long> boardIds = posts.stream().map(Post::getBoardId).distinct().toList();
        List<Long> postIds = posts.stream().map(Post::getId).toList();

        Map<Long, UserBrief> authors = userService.findBriefs(authorIds);
        Map<Long, Board> boards = boardService.findByIds(boardIds);
        Map<Long, List<Tag>> tagsByPost = loadTagsByPostIds(postIds);

        return posts.stream()
                .map(post -> new PostListItemResponse(
                        post.getId(),
                        post.getTitle(),
                        post.getSummary(),
                        post.getStatus(),
                        toBoardBrief(boards.get(post.getBoardId()), post.getBoardId()),
                        tagsByPost.getOrDefault(post.getId(), List.of()).stream()
                                .map(tag -> new PostListItemResponse.TagBrief(tag.getId(), tag.getName()))
                                .toList(),
                        toAuthorResponse(authors.get(post.getAuthorId()), post.getAuthorId()),
                        post.getViewCount(),
                        post.getLikeCount(),
                        post.getCommentCount(),
                        post.getFavoriteCount(),
                        isPinned(post),
                        isFeatured(post),
                        post.getPublishedAt(),
                        post.getCreatedAt(),
                        isLocked(post)))
                .toList();
    }

    /** 批量取多帖标签，按关联插入顺序分组返回 */
    private Map<Long, List<Tag>> loadTagsByPostIds(List<Long> postIds) {
        List<PostTag> relations = postTagMapper.selectList(new LambdaQueryWrapper<PostTag>()
                .in(PostTag::getPostId, postIds)
                .orderByAsc(PostTag::getId));
        if (relations.isEmpty()) {
            return Map.of();
        }
        List<Long> tagIds = relations.stream().map(PostTag::getTagId).distinct().toList();
        Map<Long, Tag> tagMap = tagService.findByIds(tagIds);
        return relations.stream()
                .filter(relation -> tagMap.containsKey(relation.getTagId()))
                .collect(Collectors.groupingBy(PostTag::getPostId,
                        // 注意不能写 tagMap::get：那会把整个 PostTag 当 key 传入
                        Collectors.mapping(relation -> tagMap.get(relation.getTagId()), Collectors.toList())));
    }

    private PostListItemResponse.BoardBrief toBoardBrief(Board board, Long fallbackId) {
        return board == null
                ? new PostListItemResponse.BoardBrief(fallbackId, null, null)
                : new PostListItemResponse.BoardBrief(board.getId(), board.getSlug(), board.getName());
    }

    private PostAuthorResponse toAuthorResponse(UserBrief brief, Long fallbackId) {
        return brief == null
                ? new PostAuthorResponse(fallbackId, null, null, null, null)
                : new PostAuthorResponse(brief.id(), brief.username(), brief.nickname(), brief.avatarUrl(), brief.role());
    }
}
