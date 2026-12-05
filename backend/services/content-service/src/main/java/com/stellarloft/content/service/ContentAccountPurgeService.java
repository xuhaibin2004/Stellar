package com.stellarloft.content.service;

import com.stellarloft.common.storage.FileStorage;
import com.stellarloft.content.map.AccountPurgeMapper;
import com.stellarloft.content.map.AnswerVoteRow;
import com.stellarloft.content.map.PostInteractionRow;
import com.stellarloft.content.map.QuestionAnswerRow;
import com.stellarloft.content.map.UserAnswerRow;
import com.stellarloft.content.map.UserUploadMapper;
import com.stellarloft.identity.api.AnswerCountDelta;
import com.stellarloft.identity.api.AnswerInteractionRevocation;
import com.stellarloft.identity.api.ContentPurgeResult;
import com.stellarloft.identity.api.PostInteractionRevocation;
import com.stellarloft.identity.api.ReputationAdjustment;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 账号注销时由 content-service 执行的全量内容清理。
 *
 * <p>删除顺序固定为「逻辑删除内容 → 物理删除关联 → 清空采纳 → 重算计数」，
 * 避免手写 delta 在并发/历史数据下漂移；跨域计数与声望修正以返回值交给 identity 回写。
 *
 * <p>标签关注（V52）：关注行属于「物理删除关联」，{@code t_tag.follower_count} 属于「重算计数」。
 * 重算范围必须在删除关注行<b>之前</b>采集，漏掉这一步会让关注数永久虚高。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ContentAccountPurgeService {

    private static final int BATCH_SIZE = 500;
    private static final Pattern UPLOAD_PATH = Pattern.compile("/uploads/posts/[A-Za-z0-9/_.-]+");

    private final AccountPurgeMapper purgeMapper;
    private final UserUploadMapper userUploadMapper;
    private final FileStorage fileStorage;

    @Transactional
    public ContentPurgeResult purge(Long userId) {
        if (userId == null) {
            throw new IllegalArgumentException("userId 不能为空");
        }

        List<Long> postIds = distinct(purgeMapper.selectPostIdsByAuthor(userId));
        List<Long> questionIds = distinct(purgeMapper.selectQuestionIdsByAuthor(userId));

        Set<Long> answerIds = new LinkedHashSet<>();
        answerIds.addAll(purgeMapper.selectAnswerIdsByAuthor(userId));
        if (!questionIds.isEmpty()) {
            answerIds.addAll(queryBatches(questionIds, purgeMapper::selectAnswerIdsByQuestionIds));
        }
        List<Long> finalAnswerIds = new ArrayList<>(answerIds);

        Set<Long> postCommentIds = new LinkedHashSet<>(purgeMapper.selectPostCommentTreeByAuthor(userId));
        if (!postIds.isEmpty()) {
            postCommentIds.addAll(queryBatches(postIds, purgeMapper::selectPostCommentIdsByPostIds));
        }
        List<Long> finalPostCommentIds = new ArrayList<>(postCommentIds);

        Set<Long> answerCommentIds = new LinkedHashSet<>(purgeMapper.selectAnswerCommentTreeByAuthor(userId));
        if (!finalAnswerIds.isEmpty()) {
            answerCommentIds.addAll(queryBatches(finalAnswerIds, purgeMapper::selectAnswerCommentIdsByAnswerIds));
        }
        List<Long> finalAnswerCommentIds = new ArrayList<>(answerCommentIds);

        Set<Long> questionCommentIds = new LinkedHashSet<>(purgeMapper.selectQuestionCommentTreeByAuthor(userId));
        if (!questionIds.isEmpty()) {
            questionCommentIds.addAll(queryBatches(questionIds, purgeMapper::selectQuestionCommentIdsByQuestionIds));
        }
        List<Long> finalQuestionCommentIds = new ArrayList<>(questionCommentIds);

        List<Long> affectedPostIds = distinct(purgeMapper.selectAffectedPostIds(userId));
        List<Long> affectedQuestionIds = distinct(purgeMapper.selectAffectedQuestionIds(userId));
        List<Long> affectedAnswerIds = distinct(purgeMapper.selectAffectedAnswerIds(userId));
        // 标签关注（V52）：关注行删除后 follower_count 必须 COUNT 重算，否则关注数永久虚高。
        // 必须在 deleteTagFollowsByUser 之前取，否则拿不到重算范围。
        List<Long> followedTagIds = distinct(purgeMapper.selectFollowedTagIdsByUser(userId));
        List<Long> votedPostCommentIds = distinct(purgeMapper.selectPostCommentIdsVotedByUser(userId));
        List<Long> votedAnswerCommentIds = distinct(purgeMapper.selectAnswerCommentIdsVotedByUser(userId));
        List<Long> votedQuestionCommentIds = distinct(purgeMapper.selectQuestionCommentIdsVotedByUser(userId));

        Set<Long> boardIdSet = new LinkedHashSet<>();
        Set<Long> tagIdSet = new LinkedHashSet<>();
        if (!postIds.isEmpty()) {
            boardIdSet.addAll(queryBatches(postIds, purgeMapper::selectBoardIdsByPostIds));
            tagIdSet.addAll(queryBatches(postIds, purgeMapper::selectTagIdsByPostIds));
        }
        if (!questionIds.isEmpty()) {
            boardIdSet.addAll(queryBatches(questionIds, purgeMapper::selectBoardIdsByQuestionIds));
            tagIdSet.addAll(queryBatches(questionIds, purgeMapper::selectTagIdsByQuestionIds));
        }
        List<Long> boardIds = new ArrayList<>(boardIdSet);
        List<Long> tagIds = new ArrayList<>(tagIdSet);

        List<PostInteractionRevocation> postRevocations = buildPostRevocations(userId);
        List<AnswerInteractionRevocation> answerRevocations = buildAnswerRevocations(userId);
        List<AnswerCountDelta> answerCountDeltas = new ArrayList<>();
        List<AnswerCountDelta> acceptedAnswerCountDeltas = new ArrayList<>();
        List<ReputationAdjustment> reputationAdjustments = new ArrayList<>();
        collectAnswerAdjustments(userId, questionIds, answerCountDeltas, acceptedAnswerCountDeltas,
                answerRevocations, reputationAdjustments);
        answerRevocations = mergeAnswerRevocations(answerRevocations);
        collectUserAnswerAdjustments(userId, reputationAdjustments);
        List<String> uploadPaths = collectUploadPaths(userId);

        forEachBatch(finalPostCommentIds, purgeMapper::logicalDeletePostComments);
        forEachBatch(finalAnswerCommentIds, purgeMapper::logicalDeleteAnswerComments);
        forEachBatch(finalQuestionCommentIds, purgeMapper::logicalDeleteQuestionComments);
        forEachBatch(finalAnswerIds, purgeMapper::logicalDeleteAnswers);
        forEachBatch(questionIds, purgeMapper::logicalDeleteQuestions);
        forEachBatch(postIds, purgeMapper::logicalDeletePosts);

        forEachBatch(postIds, purgeMapper::deletePostTags);
        forEachBatch(questionIds, purgeMapper::deleteQuestionTags);
        purgeMapper.deleteTagFollowsByUser(userId);
        purgeMapper.deletePostLikesByUser(userId);
        purgeMapper.deletePostFavoritesByUser(userId);
        purgeMapper.deleteAnswerVotesByUser(userId);
        purgeMapper.deleteCommentVotesByUser(userId);
        purgeMapper.deleteAnswerCommentVotesByUser(userId);
        purgeMapper.deleteQuestionCommentVotesByUser(userId);
        forEachBatch(postIds, purgeMapper::deletePostLikesByPostIds);
        forEachBatch(postIds, purgeMapper::deletePostFavoritesByPostIds);
        forEachBatch(postIds, purgeMapper::deletePostViewsByPostIds);
        purgeMapper.deletePostViewsByViewer("u:" + userId);
        forEachBatch(questionIds, purgeMapper::deleteQuestionViewsByQuestionIds);
        purgeMapper.deleteQuestionViewsByViewer("u:" + userId);
        forEachBatch(finalAnswerIds, purgeMapper::deleteAnswerVotesByAnswerIds);
        forEachBatch(finalPostCommentIds, purgeMapper::deleteCommentVotesByCommentIds);
        forEachBatch(finalAnswerCommentIds, purgeMapper::deleteAnswerCommentVotesByCommentIds);
        forEachBatch(finalQuestionCommentIds, purgeMapper::deleteQuestionCommentVotesByCommentIds);

        forEachBatch(finalAnswerIds, purgeMapper::clearAcceptedAnswers);
        forEachBatch(affectedPostIds, purgeMapper::recomputePostCounters);
        forEachBatch(affectedAnswerIds, purgeMapper::recomputeAnswerCounters);
        forEachBatch(affectedQuestionIds, purgeMapper::recomputeQuestionCounters);
        forEachBatch(boardIds, purgeMapper::recomputeBoardCounters);
        forEachBatch(tagIds, purgeMapper::recomputeTagCounters);
        forEachBatch(followedTagIds, purgeMapper::recomputeTagFollowerCounts);
        forEachBatch(votedPostCommentIds, purgeMapper::recomputePostCommentVotes);
        forEachBatch(votedAnswerCommentIds, purgeMapper::recomputeAnswerCommentVotes);
        forEachBatch(votedQuestionCommentIds, purgeMapper::recomputeQuestionCommentVotes);

        userUploadMapper.deleteByUser(userId, "content");

        log.info("账号内容清理完成: userId={}, posts={}, questions={}, answers={}, comments={}, uploads={}, "
                        + "followedTags={}",
                userId, postIds.size(), questionIds.size(), finalAnswerIds.size(),
                finalPostCommentIds.size() + finalAnswerCommentIds.size() + finalQuestionCommentIds.size(),
                uploadPaths.size(), followedTagIds.size());
        return new ContentPurgeResult(postIds.size(), questionIds.size(), finalAnswerIds.size(),
                finalPostCommentIds.size() + finalAnswerCommentIds.size() + finalQuestionCommentIds.size(),
                postRevocations, answerRevocations, answerCountDeltas, reputationAdjustments, uploadPaths,
                acceptedAnswerCountDeltas);
    }

    /** DB 事务提交后由控制器调用；文件失败只记日志。 */
    public void deleteUploadFiles(List<String> paths) {
        if (paths == null) {
            return;
        }
        for (String path : paths) {
            try {
                fileStorage.delete(path);
            } catch (Exception e) {
                log.warn("注销附件删除失败: path={}, err={}", path, e.getClass().getSimpleName());
            }
        }
    }

    private List<PostInteractionRevocation> buildPostRevocations(Long userId) {
        Map<Long, PostAggregate> aggregates = new LinkedHashMap<>();
        for (PostInteractionRow row : purgeMapper.selectLikesByUser(userId)) {
            aggregates.computeIfAbsent(row.getPostId(), id -> new PostAggregate(row.getAuthorId()))
                    .likeCount += row.getCnt() == null ? 0 : row.getCnt();
        }
        for (PostInteractionRow row : purgeMapper.selectFavoritesByUser(userId)) {
            aggregates.computeIfAbsent(row.getPostId(), id -> new PostAggregate(row.getAuthorId()))
                    .favoriteCount += row.getCnt() == null ? 0 : row.getCnt();
        }
        return aggregates.entrySet().stream()
                .filter(e -> !userId.equals(e.getValue().authorId))
                .map(e -> new PostInteractionRevocation(e.getValue().authorId, e.getKey(),
                        e.getValue().likeCount, e.getValue().favoriteCount))
                .toList();
    }

    private List<AnswerInteractionRevocation> buildAnswerRevocations(Long userId) {
        List<AnswerInteractionRevocation> revocations = new ArrayList<>();
        for (AnswerVoteRow row : purgeMapper.selectAnswerUpvotesByUser(userId)) {
            if (row.getAuthorId() != null && !userId.equals(row.getAuthorId())) {
                revocations.add(new AnswerInteractionRevocation(row.getAuthorId(), row.getAnswerId(),
                        row.getCnt() == null ? 0 : row.getCnt()));
            }
        }
        return revocations;
    }

    private void collectAnswerAdjustments(Long userId, List<Long> questionIds,
                                          List<AnswerCountDelta> answerCountDeltas,
                                          List<AnswerCountDelta> acceptedAnswerCountDeltas,
                                          List<AnswerInteractionRevocation> answerRevocations,
                                          List<ReputationAdjustment> reputationAdjustments) {
        if (questionIds.isEmpty()) {
            return;
        }
        Map<Long, Integer> countsByAuthor = new LinkedHashMap<>();
        Map<Long, Integer> acceptedCountsByAuthor = new LinkedHashMap<>();
        for (QuestionAnswerRow row : queryBatches(questionIds, purgeMapper::selectAnswersByQuestionIds)) {
            boolean counted = "PUBLISHED".equals(row.getStatus()) || "HIDDEN".equals(row.getStatus());
            boolean published = "PUBLISHED".equals(row.getStatus());
            if (!userId.equals(row.getAuthorId())) {
                if (counted) {
                    countsByAuthor.merge(row.getAuthorId(), -1, Integer::sum);
                }
                if (published && row.getUpvoteCount() != null && row.getUpvoteCount() > 0) {
                    answerRevocations.add(new AnswerInteractionRevocation(
                            row.getAuthorId(), row.getId(), row.getUpvoteCount()));
                }
                if (row.getIsAccepted() != null && row.getIsAccepted() == 1) {
                    reputationAdjustments.add(new ReputationAdjustment(
                            row.getAuthorId(), "ANSWER_ACCEPT_CANCELED", "ANSWER", row.getId()));
                    // 采纳榜解耦：他人被采纳的回答随问题级联删除 → 该作者被采纳数 -1
                    acceptedCountsByAuthor.merge(row.getAuthorId(), -1, Integer::sum);
                }
            }
        }
        countsByAuthor.forEach((authorId, delta) -> answerCountDeltas.add(new AnswerCountDelta(authorId, delta)));
        acceptedCountsByAuthor.forEach(
                (authorId, delta) -> acceptedAnswerCountDeltas.add(new AnswerCountDelta(authorId, delta)));
    }

    private void collectUserAnswerAdjustments(Long userId, List<ReputationAdjustment> reputationAdjustments) {
        for (UserAnswerRow row : purgeMapper.selectUserAnswers(userId)) {
            if ("PUBLISHED".equals(row.getStatus())
                    && row.getQuestionAuthorId() != null
                    && !userId.equals(row.getQuestionAuthorId())) {
                reputationAdjustments.add(new ReputationAdjustment(
                        row.getQuestionAuthorId(), "QUESTION_ANSWER_RETRACTED", "ANSWER", row.getId()));
            }
        }
    }

    /**
     * 同一条回答可能同时出现在「本人赞同过的回答」与「本人问题下被级联删除的回答」：
     * 两处都以该回答的总赞同数结算，必须按 answerId 取最大值去重，避免重复扣声望。
     */
    private static List<AnswerInteractionRevocation> mergeAnswerRevocations(
            List<AnswerInteractionRevocation> raw) {
        Map<Long, AnswerInteractionRevocation> merged = new LinkedHashMap<>();
        for (AnswerInteractionRevocation row : raw) {
            merged.merge(row.answerId(), row, (left, right) ->
                    new AnswerInteractionRevocation(left.authorId(), left.answerId(),
                            Math.max(left.upvoteCount(), right.upvoteCount())));
        }
        return new ArrayList<>(merged.values());
    }

    private List<String> collectUploadPaths(Long userId) {
        Set<String> paths = new LinkedHashSet<>(userUploadMapper.findPaths(userId, "content"));
        for (String content : purgeMapper.selectPostContentByAuthor(userId)) {
            if (content == null) {
                continue;
            }
            Matcher matcher = UPLOAD_PATH.matcher(content);
            while (matcher.find()) {
                paths.add(matcher.group());
            }
        }
        return new ArrayList<>(paths);
    }

    private static List<Long> distinct(List<Long> ids) {
        return ids == null ? List.of() : new ArrayList<>(new LinkedHashSet<>(ids));
    }

    private static <T> void forEachBatch(List<T> values, java.util.function.Consumer<List<T>> consumer) {
        if (values == null || values.isEmpty()) {
            return;
        }
        for (int i = 0; i < values.size(); i += BATCH_SIZE) {
            consumer.accept(values.subList(i, Math.min(i + BATCH_SIZE, values.size())));
        }
    }

    private static <T, R> List<R> queryBatches(List<T> values, Function<List<T>, List<R>> query) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        List<R> result = new ArrayList<>();
        for (int i = 0; i < values.size(); i += BATCH_SIZE) {
            result.addAll(query.apply(values.subList(i, Math.min(i + BATCH_SIZE, values.size()))));
        }
        return result;
    }

    private static final class PostAggregate {
        private final Long authorId;
        private int likeCount;
        private int favoriteCount;

        private PostAggregate(Long authorId) {
            this.authorId = authorId;
        }
    }
}
