package com.stellarloft.content.service.impl;

import com.stellarloft.content.domain.service.MentionParser;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.content.service.MentionService;
import com.stellarloft.content.client.UserFacade;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

/**
 * @ 提醒统一编排：解析 → 查活跃用户 → 排除自己与主接收者 → 双向拉黑预筛 → 发布事件。
 *
 * <p>只依赖 UserFacade 与 Spring 事件，不依赖任何内容模块、也不依赖 notification。
 * 解析 / 查人 / 发事件任一环节抛 RuntimeException 都吞掉并只记录定位信息，
 * 保证「内容创建、发布、审核通过不因提醒失败而回滚」。日志不含正文、标题与用户名列表。
 *
 * <p>这里的拉黑查询用 fail-open 的 {@code findBlockedPairs}：提醒是旁路增强，
 * identity 抖动时宁可多发一条提醒，也不能让正文发布失败（下游 {@code persist} 仍会兜底拦截）。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MentionServiceImpl implements MentionService {

    private final UserFacade userService;
    private final ApplicationEventPublisher eventPublisher;

    @Override
    public void onPostPublished(Long postId, Long authorId, String title, String contentMarkdown) {
        dispatch(authorId, MentionEvent.TARGET_POST, postId, null, null, null,
                title, contentMarkdown, true, null);
    }

    @Override
    public void onQuestionPublished(Long questionId, Long authorId, String title, String contentMarkdown) {
        dispatch(authorId, MentionEvent.TARGET_QUESTION, null, questionId, null, null,
                title, contentMarkdown, true, null);
    }

    @Override
    public void onAnswerPublished(Long questionId, Long answerId, Long authorId,
                                  String questionTitle, String contentMarkdown, Long excludeUserId) {
        dispatch(authorId, MentionEvent.TARGET_ANSWER, null, questionId, answerId, null,
                questionTitle, contentMarkdown, true, excludeUserId);
    }

    @Override
    public void onCommentCreated(Long postId, Long commentId, Long authorId,
                                 String postTitle, String content, Long primaryRecipientId) {
        dispatch(authorId, MentionEvent.TARGET_COMMENT, postId, null, null, commentId,
                postTitle, content, false, primaryRecipientId);
    }

    @Override
    public void onAnswerCommentCreated(Long questionId, Long answerId, Long answerCommentId, Long authorId,
                                       String questionTitle, String content, Long primaryRecipientId) {
        dispatch(authorId, MentionEvent.TARGET_ANSWER_COMMENT, null, questionId, answerId, null,
                answerCommentId, questionTitle, content, false, primaryRecipientId);
    }

    @Override
    public void onQuestionCommentCreated(Long questionId, Long questionCommentId, Long authorId,
                                         String questionTitle, String content, Long primaryRecipientId) {
        dispatch(authorId, MentionEvent.TARGET_QUESTION_COMMENT, null, questionId, null, null, null,
                questionCommentId, questionTitle, content, false, primaryRecipientId);
    }

    /**
     * 六类内容共用的唯一 dispatch（第二十一轮）：问题评论再多一列 questionCommentId。
     * markdown=true 走 Markdown 屏蔽，false 走纯文本。
     */
    private void dispatch(Long actorId, String targetType, Long postId, Long questionId,
                          Long answerId, Long commentId, Long answerCommentId, String title,
                          String text, boolean markdown, Long excludeUserId) {
        dispatch(actorId, targetType, postId, questionId, answerId, commentId, answerCommentId, null,
                title, text, markdown, excludeUserId);
    }

    private void dispatch(Long actorId, String targetType, Long postId, Long questionId,
                          Long answerId, Long commentId, Long answerCommentId, Long questionCommentId,
                          String title, String text, boolean markdown, Long excludeUserId) {
        try {
            List<String> usernames = markdown
                    ? MentionParser.extractMarkdown(text)
                    : MentionParser.extractPlainText(text);
            if (usernames.isEmpty()) {
                return;
            }
            Map<String, Long> idByUsername = userService.findActiveUserIdsByUsernames(usernames);
            List<Long> recipients = usernames.stream()
                    .map(idByUsername::get)
                    .filter(Objects::nonNull)
                    .filter(id -> !id.equals(actorId))
                    .filter(id -> excludeUserId == null || !id.equals(excludeUserId))
                    .distinct()
                    .toList();
            if (recipients.isEmpty()) {
                return;
            }
            Set<BlockPair> blockedPairs = Set.of();
            try {
                // 双向提交：只查 (recipient -> actor) 会漏掉「作者自己拉黑了 @ 对象」，
                // 那种情况仍会写入 Outbox 并跨服务 RPC 到 notification 才被丢弃（浪费 RPC 与事件行）
                blockedPairs = userService.findBlockedPairs(recipients.stream()
                        .flatMap(recipientId -> Stream.of(
                                new BlockPair(recipientId, actorId),
                                new BlockPair(actorId, recipientId)))
                        .toList());
            } catch (RuntimeException e) {
                log.warn("提醒拉黑预筛降级: targetType={}, actorId={}", targetType, actorId, e);
            }
            Set<BlockPair> blocks = blockedPairs == null ? Set.of() : blockedPairs;
            List<Long> visibleRecipients = recipients.stream()
                    .filter(recipientId -> {
                        boolean recipientBlocksActor = blocks.contains(new BlockPair(recipientId, actorId));
                        boolean actorBlocksRecipient = blocks.contains(new BlockPair(actorId, recipientId));
                        if (recipientBlocksActor || actorBlocksRecipient) {
                            BlockMetrics.recordIntercepted("content", "mention",
                                    recipientBlocksActor, actorBlocksRecipient);
                            return false;
                        }
                        return true;
                    })
                    .toList();
            if (visibleRecipients.isEmpty()) {
                return;
            }
            // 在内容事务内发布；监听器 AFTER_COMMIT，业务回滚不会产生幽灵提醒
            eventPublisher.publishEvent(new MentionEvent(actorId, targetType, postId, questionId,
                    answerId, commentId, answerCommentId, questionCommentId, title, List.copyOf(visibleRecipients)));
        } catch (RuntimeException e) {
            // 提醒失败不能影响内容创建/发布：只记定位信息，不记正文与用户名列表
            log.warn("提醒解析/查人失败: targetType={}, actorId={}", targetType, actorId, e);
        }
    }

    /** 四类既有内容的旧入口：委托新签名并传 answerCommentId = null，既有调用点零改动 */
    private void dispatch(Long actorId, String targetType, Long postId, Long questionId,
                          Long answerId, Long commentId, String title,
                          String text, boolean markdown, Long excludeUserId) {
        dispatch(actorId, targetType, postId, questionId, answerId, commentId, null,
                title, text, markdown, excludeUserId);
    }
}
