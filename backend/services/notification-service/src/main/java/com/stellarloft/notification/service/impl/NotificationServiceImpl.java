package com.stellarloft.notification.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.CommentVotedEvent;
import com.stellarloft.common.api.BizException;
import com.stellarloft.common.api.ErrorCode;
import com.stellarloft.common.metrics.BlockMetrics;
import com.stellarloft.content.event.PostFavoritedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.notification.vo.NotificationListResponse;
import com.stellarloft.notification.vo.NotificationResponse;
import com.stellarloft.notification.vo.ReadResultResponse;
import com.stellarloft.notification.converter.ConversationConverter;
import com.stellarloft.notification.converter.NotificationConverter;
import com.stellarloft.notification.entity.Notification;
import com.stellarloft.notification.map.NotificationMapper;
import com.stellarloft.notification.service.NotificationPreferenceService;
import com.stellarloft.notification.service.NotificationService;
import com.stellarloft.content.event.AnswerCommentCreatedEvent;
import com.stellarloft.content.event.AnswerCommentVotedEvent;
import com.stellarloft.content.event.QuestionCommentCreatedEvent;
import com.stellarloft.content.event.QuestionCommentVotedEvent;
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.AnswerCreatedEvent;
import com.stellarloft.content.event.AnswerVotedEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.api.BlockPair;
import com.stellarloft.identity.api.UserBrief;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.notification.client.BlockFeignFacade;
import com.stellarloft.notification.client.UserFacade;
import com.stellarloft.notification.api.AppealTypeRef;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 通知服务实现。
 *
 * <p>越权防护：读与写都带 recipient_id 过滤；拿别人的通知 id 调已读会得到 20004，
 * 与「不存在」无法区分，不泄漏存在性。
 *
 * <p>N+1 防护：列表的 actor 昵称/头像用一次 findBriefs 批量取。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class NotificationServiceImpl implements NotificationService {

    /** 文案快照列宽（t_notification.content VARCHAR(255)），按 code point 计 */
    private static final int MAX_CONTENT_CODE_POINTS = 255;

    /** 处罚通知里的到期时间格式 */
    private static final DateTimeFormatter PUNISH_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /**
     * 拉黑豁免的通知类型：治理 / 安全类 + 系统 / 平台颁发类（见 {@link #isExemptFromBlock}）。
     *
     * <ul>
     *   <li><b>治理 / 安全</b>：{@code REPORT_RESULT} / {@code CONTENT_MODERATED} /
     *       {@code CONTENT_REVIEWED} / {@code ACCOUNT_PUNISHED} / {@code ACCOUNT_UNBANNED} /
     *       {@code ACCOUNT_UNMUTED}。这几类的 {@code actorId} 可能是版主 / 管理员，
     *       必须豁免，否则用户拉黑版主就能让处罚结果「消失」。</li>
     *   <li><b>系统 / 平台颁发</b>：{@code BADGE_EARNED} / {@code DIGEST} / {@code SYSTEM}。
     *       触发者是平台而非某个用户，没有「社交骚扰」语义；{@code DIGEST} 与 {@code SYSTEM}
     *       的 {@code actorId} 恒为 null（本就不会走拉黑查询），列入是为了让名单自解释。</li>
     * </ul>
     *
     * <p><b>不要</b>把这份名单等同于 {@code NotificationPreferenceServiceImpl.categoryOf}
     * 「返回 null 即恒开启」的集合：{@code BADGE_EARNED} 在偏好里映射为 {@code SwitchKey.BADGE}，
     * 用户是可以关掉的。两处的判据不同——这里判「是否属于用户间的社交互动」，
     * 那里判「是否有独立开关」——改动任一处的类型集合时必须分别复核，不能互相推导。
     */
    private static final Set<String> BLOCK_EXEMPT_TYPES = Set.of(
            Notification.TYPE_REPORT_RESULT,
            Notification.TYPE_APPEAL_RESOLVED,
            Notification.TYPE_CONTENT_MODERATED,
            Notification.TYPE_CONTENT_REVIEWED,
            Notification.TYPE_ACCOUNT_PUNISHED,
            Notification.TYPE_ACCOUNT_UNBANNED,
            Notification.TYPE_ACCOUNT_UNMUTED,
            Notification.TYPE_BADGE_EARNED,
            Notification.TYPE_DIGEST,
            Notification.TYPE_SYSTEM);

    private final NotificationMapper notificationMapper;
    private final UserFacade userService;
    private final BlockFeignFacade blockService;
    /** @提醒轮次新增：所有通知在落库前统一按偏好过滤 */
    private final NotificationPreferenceService notificationPreferenceService;

    @Override
    @Transactional
    public NotificationResponse onCommentCreated(CommentCreatedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = event.reply()
                ? nicknameOf(actor) + " 回复了你的评论"
                : nicknameOf(actor) + " 评论了你的帖子《" + event.postTitle() + "》";
        return persist(event.recipientId(), event.actorId(),
                event.reply() ? Notification.TYPE_REPLY_COMMENT : Notification.TYPE_COMMENT_POST,
                event.postId(), event.commentId(), null, null, content, false, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onAnswerCommentCreated(AnswerCommentCreatedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        // 顶级评论带问题标题（回答本身没有标题）；回复只是「回复了你的回答评论」
        String content = event.reply()
                ? nicknameOf(actor) + " 回复了你的回答评论"
                : nicknameOf(actor) + " 评论了你在《" + event.questionTitle() + "》下的回答";
        return persist(event.recipientId(), event.actorId(),
                event.reply() ? Notification.TYPE_REPLY_ANSWER_COMMENT : Notification.TYPE_ANSWER_COMMENT,
                null, null, event.questionId(), event.answerId(), event.commentId(), content, false, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onQuestionCommentCreated(QuestionCommentCreatedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        // 顶级评论带问题标题；回复只是「回复了你的问题评论」
        String content = event.reply()
                ? nicknameOf(actor) + " 回复了你的问题评论"
                : nicknameOf(actor) + " 评论了你的问题《" + event.questionTitle() + "》";
        return persist(event.recipientId(), event.actorId(),
                event.reply() ? Notification.TYPE_REPLY_QUESTION_COMMENT : Notification.TYPE_COMMENT_QUESTION,
                null, null, event.questionId(), null, null, event.commentId(), content, false, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onPostLiked(PostLikedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 赞了你的帖子《" + event.postTitle() + "》";
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_LIKE_POST,
                event.postId(), null, null, null, content, true, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onPostFavorited(PostFavoritedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 收藏了你的帖子《" + event.postTitle() + "》";
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_FAVORITE_POST,
                event.postId(), null, null, null, content, true, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onAnswerCreated(AnswerCreatedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 回答了你的问题《" + event.questionTitle() + "》";
        // 每条回答都通知：不去重
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_ANSWER_QUESTION,
                null, null, event.questionId(), event.answerId(), content, false, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onAnswerVoted(AnswerVotedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 赞了你在《" + event.questionTitle() + "》下的回答";
        // 同一人对同一回答只通知一次：去重键 = 接收者 + 触发者 + 类型 + 问题 + 回答；取消 / 切换不撤回
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_VOTE_ANSWER,
                null, null, event.questionId(), event.answerId(), content, true, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onAnswerCommentVoted(AnswerCommentVotedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 赞了你在《" + event.questionTitle() + "》下的回答评论";
        // 去重键到评论粒度：同一人对同一回答下不同评论分开通知；对同一评论重复赞 / 切换再赞只通知一次
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_VOTE_ANSWER_COMMENT,
                null, null, event.questionId(), event.answerId(), event.commentId(), content, true, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onQuestionCommentVoted(QuestionCommentVotedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 赞了你在《" + event.questionTitle() + "》下的问题评论";
        // 去重键到问题评论粒度（9 列 eqOrNull 含 questionCommentId）：同一人对同一评论重复赞只通知一次；
        // 取消 / 切换不撤回已落库通知
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_VOTE_QUESTION_COMMENT,
                null, null, event.questionId(), null, null, event.commentId(), content, true, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onCommentVoted(CommentVotedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 赞了你在《" + event.postTitle() + "》下的评论";
        // 去重键到帖子评论粒度（9 列 eqOrNull 含 commentId）：同一人对同一评论重复赞只通知一次
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_VOTE_POST_COMMENT,
                event.postId(), event.commentId(), null, null, null, null, content, true, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onAnswerAccepted(AnswerAcceptedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = nicknameOf(actor) + " 采纳了你的回答";
        // 采纳通知按「接收者 + 触发者 + 类型 + 问题 + 回答」去重
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_ACCEPT_ANSWER,
                null, null, event.questionId(), event.answerId(), content, true, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onUserFollowed(UserFollowedEvent event) {
        if (skip(event.followeeId(), event.followerId())) {
            return null;
        }
        UserBrief actor = findActor(event.followerId());
        String content = nicknameOf(actor) + " 关注了你";
        // 关注通知没有业务目标：去重键退化为 (接收者, 触发者, 类型)，取关再关注不重复通知
        return persist(event.followeeId(), event.followerId(), Notification.TYPE_FOLLOW_USER,
                null, null, null, null, content, true, actor);
    }

    @Override
    @Transactional
    public List<Long> onUserBlocked(UserBlockedEvent event) {
        if (event == null || event.blockerId() == null || event.blockedId() == null
                || event.blockerId().equals(event.blockedId())) {
            return List.of();
        }
        Long blockerId = event.blockerId();
        Long blockedId = event.blockedId();
        List<Notification> rows = notificationMapper.selectList(new LambdaQueryWrapper<Notification>()
                .select(Notification::getRecipientId)
                .eq(Notification::getIsRead, 0)
                .notIn(Notification::getType, BLOCK_EXEMPT_TYPES)
                .and(w -> w.nested(a -> a.eq(Notification::getRecipientId, blockerId)
                                .eq(Notification::getActorId, blockedId))
                        .or(b -> b.eq(Notification::getRecipientId, blockedId)
                                .eq(Notification::getActorId, blockerId))));
        if (rows == null || rows.isEmpty()) {
            return List.of();
        }
        List<Long> recipientIds = rows.stream()
                .map(Notification::getRecipientId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (recipientIds.isEmpty()) {
            return List.of();
        }
        int updated = notificationMapper.update(null, new LambdaUpdateWrapper<Notification>()
                .eq(Notification::getIsRead, 0)
                .notIn(Notification::getType, BLOCK_EXEMPT_TYPES)
                .and(w -> w.nested(a -> a.eq(Notification::getRecipientId, blockerId)
                                .eq(Notification::getActorId, blockedId))
                        .or(b -> b.eq(Notification::getRecipientId, blockedId)
                                .eq(Notification::getActorId, blockerId)))
                .set(Notification::getIsRead, 1)
                .set(Notification::getReadAt, LocalDateTime.now()));
        return updated == 0 ? List.of() : recipientIds;
    }

    @Override
    @Transactional
    public NotificationResponse onReportResolved(ReportResolvedEvent event) {
        if (skip(event.reporterId(), event.handlerId())) {
            return null;
        }
        UserBrief actor = findActor(event.handlerId());
        String content = event.accepted() ? "你的举报已受理" : "你的举报未通过审核";
        // 无业务目标列：不去重（否则同一版主处理同一人的第二条举报会被误吞），前端跳「我的举报」
        return persist(event.reporterId(), event.handlerId(), Notification.TYPE_REPORT_RESULT,
                null, null, null, null, content, false, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onContentModerated(ContentModeratedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = moderatedContent(event);
        // 每次处置都是独立事件（隐藏→恢复→隐藏应各通知一次），不去重
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_CONTENT_MODERATED,
                event.postId(), event.commentId(), event.questionId(), event.answerId(),
                event.answerCommentId(), event.questionCommentId(), content, false, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onContentReviewed(ContentReviewedEvent event) {
        if (event.authorId() == null) {
            return null;
        }
        String content = reviewedContent(event);
        // 每次审核都是独立事件（驳回后重提再通过应再次通知），不去重；
        // 审核人不入通知（作者只关心结果），actor 为空与 SYSTEM 同口径
        return persist(event.authorId(), null, Notification.TYPE_CONTENT_REVIEWED,
                event.postId(), null, event.questionId(), event.answerId(), content, false, null);
    }

    /** 审核结果文案：通过 / 未通过（带原因）；标题可能很长，persist 内统一按 code point 截断 */
    private String reviewedContent(ContentReviewedEvent event) {
        String kind = switch (event.targetType() == null ? "" : event.targetType()) {
            case "POST" -> "帖子";
            case "QUESTION" -> "问题";
            case "ANSWER" -> "回答";
            default -> "内容";
        };
        if (event.approved()) {
            return "你的" + kind + "《" + event.title() + "》已通过审核";
        }
        return "你的" + kind + "《" + event.title() + "》未通过审核，原因：" + (event.note() == null ? "" : event.note());
    }

    @Override
    @Transactional
    public NotificationResponse onBadgeAwarded(BadgeAwardedEvent event) {
        if (event.userId() == null) {
            return null;
        }
        // 无跳转目标（通知表没有 userId 列，本轮不加列），点开停在通知页即可；不去重（徽章只授予一次）
        String content = "你获得了新徽章「" + (event.badgeName() == null ? "" : event.badgeName()) + "」";
        return persist(event.userId(), null, Notification.TYPE_BADGE_EARNED,
                null, null, null, null, content, false, null);
    }

    @Override
    @Transactional
    public NotificationResponse onMentioned(MentionEvent event, Long recipientId) {
        // 双保险：解析器已排除 actor 与主接收者，这里再挡一次空接收者 / 自提醒
        if (skip(recipientId, event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = mentionContent(event, nicknameOf(actor));
        // MENTION 不去重：同一条内容里同一人已被解析器去重；不同内容各提醒一次
        return persist(recipientId, event.actorId(), Notification.TYPE_MENTION,
                event.postId(), event.commentId(), event.questionId(), event.answerId(),
                event.answerCommentId(), event.questionCommentId(), content, false, actor);
    }

    /** @提醒文案与目标列：POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT；标题为空时退化为不带书名号的短文案 */
    private static String mentionContent(MentionEvent event, String nickname) {
        String title = event.title() == null || event.title().isBlank() ? null : event.title();
        String kind = switch (event.targetType() == null ? "" : event.targetType()) {
            case MentionEvent.TARGET_POST -> "帖子";
            case MentionEvent.TARGET_QUESTION -> "问题";
            case MentionEvent.TARGET_ANSWER -> "问题";
            case MentionEvent.TARGET_COMMENT -> "帖子";
            case MentionEvent.TARGET_ANSWER_COMMENT -> "问题";
            case MentionEvent.TARGET_QUESTION_COMMENT -> "问题";
            default -> "内容";
        };
        String subject = title == null ? kind : kind + "《" + title + "》";
        String suffix = switch (event.targetType() == null ? "" : event.targetType()) {
            case MentionEvent.TARGET_ANSWER -> "的回答中提到了你";
            case MentionEvent.TARGET_COMMENT -> "的评论中提到了你";
            case MentionEvent.TARGET_ANSWER_COMMENT -> "的回答评论中提到了你";
            case MentionEvent.TARGET_QUESTION_COMMENT -> "的问题评论中提到了你";
            default -> "中提到了你";
        };
        return nickname + " 在" + subject + suffix;
    }

    @Override
    @Transactional
    public NotificationResponse onAccountPunished(AccountPunishedEvent event) {
        if (skip(event.recipientId(), event.actorId())) {
            return null;
        }
        UserBrief actor = findActor(event.actorId());
        String content = punishedContent(event);
        // 无业务目标列；再次处罚应再次提醒，不去重
        return persist(event.recipientId(), event.actorId(), Notification.TYPE_ACCOUNT_PUNISHED,
                null, null, null, null, content, false, actor);
    }

    @Override
    @Transactional
    public NotificationResponse onAccountPunishmentLifted(AccountPunishmentLiftedEvent event) {
        if (event == null || event.recipientId() == null) {
            return null;
        }
        // 刻意不调 findActor：解除是系统行为，actorId 为 null，而 findActor(null) 会抛 500，
        // 让 Outbox 一路重试到 FAILED 告警。与 onContentReviewed / onBadgeAwarded 同口径。
        String type = event.unban()
                ? Notification.TYPE_ACCOUNT_UNBANNED
                : Notification.TYPE_ACCOUNT_UNMUTED;
        // 不去重：多次封禁 / 禁言各自到期都应各通知一次；幂等由消费端 InboxGuard 的
        // (consumer, event_id) 保证，而不是靠去重键
        return persist(event.recipientId(), null, type,
                null, null, null, null, liftedContent(event), false, null);
    }

    @Override
    public NotificationListResponse list(Long userId, int page, int pageSize, boolean unreadOnly) {
        LambdaQueryWrapper<Notification> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Notification::getRecipientId, userId);
        if (unreadOnly) {
            wrapper.eq(Notification::getIsRead, 0);
        }
        wrapper.orderByDesc(Notification::getCreatedAt).orderByDesc(Notification::getId);
        Page<Notification> result = notificationMapper.selectPage(new Page<>(page, pageSize), wrapper);

        // 一次批量取触发者摘要（禁止 N+1）
        List<Long> actorIds = result.getRecords().stream()
                .map(Notification::getActorId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        Map<Long, UserBrief> actors = userService.findBriefs(actorIds);

        List<NotificationResponse> items = result.getRecords().stream()
                .map(row -> toResponse(row, row.getActorId() == null ? null : actors.get(row.getActorId())))
                .toList();
        return new NotificationListResponse(items, (int) result.getTotal(), (int) result.getCurrent(),
                (int) result.getSize(), countUnread(userId));
    }

    @Override
    public int countUnread(Long userId) {
        // selectCount 返回 Long：先拆箱再窄化（对包装类型直接 (int) 强转不是合法转换）
        return notificationMapper.selectCount(new LambdaQueryWrapper<Notification>()
                .eq(Notification::getRecipientId, userId)
                .eq(Notification::getIsRead, 0)).intValue();
    }

    @Override
    @Transactional
    public ReadResultResponse markRead(Long userId, Long notificationId) {
        Notification notification = Optional.ofNullable(notificationMapper.selectById(notificationId))
                // 不是自己的通知 → 与不存在同样处理（404，不泄漏存在性）
                .filter(row -> row.getRecipientId().equals(userId))
                .orElseThrow(() -> new BizException(ErrorCode.NOT_FOUND, "通知不存在"));

        if (notification.getIsRead() == null || notification.getIsRead() == 0) {
            notificationMapper.update(null, new LambdaUpdateWrapper<Notification>()
                    .eq(Notification::getId, notificationId)
                    .eq(Notification::getRecipientId, userId)
                    .set(Notification::getIsRead, 1)
                    .set(Notification::getReadAt, LocalDateTime.now()));
        }
        return ConversationConverter.toReadResult(countUnread(userId));
    }

    @Override
    @Transactional
    public ReadResultResponse markAllRead(Long userId) {
        notificationMapper.update(null, new LambdaUpdateWrapper<Notification>()
                .eq(Notification::getRecipientId, userId)
                .eq(Notification::getIsRead, 0)
                .set(Notification::getIsRead, 1)
                .set(Notification::getReadAt, LocalDateTime.now()));
        return ConversationConverter.toReadResult(countUnread(userId));
    }

    @Override
    @Transactional
    public NotificationResponse onAppealResolved(AppealResolvedEvent event) {
        if (event == null || event.recipientId() == null) {
            return null;
        }
        if (skip(event.recipientId(), event.operatorId())) {
            return null;
        }
        // 审理人可能为空（历史数据 / 系统自动审理）：findActor(null) 会抛 500，让 Outbox 一路重试到 FAILED
        UserBrief actor = event.operatorId() == null ? null : findActor(event.operatorId());
        String content = appealResolvedContent(event);
        // 无业务目标列（跳转固定 /appeals/mine）；一条申诉只会被审理一次，不去重
        return persist(event.recipientId(), event.operatorId(), Notification.TYPE_APPEAL_RESOLVED,
                null, null, null, null, null, null, content, false, actor);
    }

    /**
     * 申诉结果文案：通过按「联动恢复结果」分三档，驳回带原因。
     *
     * <p>恢复结果取值与 governance 侧 {@code RestorationStatus} 逐字一致；notification 不能依赖
     * 服务模块内的常量类，因此这里用字面量并集中在本方法，改动时两边一起改。
     */
    private static String appealResolvedContent(AppealResolvedEvent event) {
        String label = AppealTypeRef.labelOf(event.appealType());
        if (!event.approved()) {
            String note = event.handleNote() == null || event.handleNote().isBlank()
                    ? ""
                    : "：" + event.handleNote();
            return "你的「" + label + "」申诉未通过" + note;
        }
        String restoration = event.restorationStatus();
        if ("RESTORED".equals(restoration)) {
            return "你的「" + label + "」申诉已通过，相关内容/账号状态已恢复";
        }
        if ("ALREADY_RESTORED".equals(restoration)) {
            return "你的「" + label + "」申诉已通过，状态此前已恢复";
        }
        if ("MANUAL_REQUIRED".equals(restoration)) {
            return "你的「" + label + "」申诉已通过复核，原内容不做自动恢复，你可以重新发布";
        }
        return "你的「" + label + "」申诉已通过";
    }

    @Override
    @Transactional
    public NotificationResponse onDigestGenerated(Long userId, Long digestId, String content) {
        if (userId == null || digestId == null) {
            return null;
        }
        Notification notification = new Notification();
        notification.setRecipientId(userId);
        notification.setActorId(null);
        notification.setType(Notification.TYPE_DIGEST);
        notification.setDigestId(digestId);
        notification.setContent(snapshot(content));
        notification.setIsRead(1);
        notification.setReadAt(LocalDateTime.now());
        notificationMapper.insert(notification);

        Notification saved = notificationMapper.selectById(notification.getId());
        log.info("摘要通知生成: notificationId={}, digestId={}, recipientId={}",
                saved.getId(), digestId, userId);
        return toResponse(saved, null);
    }

    // ===== 内部辅助 =====

    /** 接收者为空，或触发者就是接收者（自己给自己不通知） */
    private boolean skip(Long recipientId, Long actorId) {
        return recipientId == null || recipientId.equals(actorId);
    }

    /**
     * 拉黑豁免判断：治理 / 安全 / 系统类通知不参与用户私人拉黑过滤。
     *
     * <p>为什么必须豁免：{@code onReportResolved} / {@code onContentModerated} / {@code onAccountPunished}
     * 把版主 / 管理员作为非空 {@code actorId} 传进 {@link #persist}。若用户预先拉黑了某位版主
     * （或版主拉黑了该用户），其举报结果、删帖处置与封禁通知会被直接丢弃，
     * 连带 {@code MailCategoryRef.SECURITY} 邮件一起丢失——等于用户能靠拉黑让处罚结果「消失」。
     *
     * <p>名单见 {@link #BLOCK_EXEMPT_TYPES}：治理 / 安全类 + 系统 / 平台颁发类。
     * 它与通知偏好开关（{@code NotificationPreferenceServiceImpl.categoryOf}）不是同一个集合
     * （例如 {@code BADGE_EARNED} 可被用户关闭却仍豁免拉黑），不要合并或互相推导。
     */
    private static boolean isExemptFromBlock(String type) {
        return BLOCK_EXEMPT_TYPES.contains(type);
    }

    private UserBrief findActor(Long actorId) {
        if (actorId == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "通知作者缺失，请稍后重试");
        }
        UserBrief actor = userService.requireBriefs(List.of(actorId)).get(actorId);
        if (actor == null) {
            throw new BizException(ErrorCode.INTERNAL_ERROR, "通知作者不存在，请稍后重试");
        }
        return actor;
    }

    private String nicknameOf(UserBrief actor) {
        return actor.nickname() == null || actor.nickname().isBlank() ? actor.username() : actor.nickname();
    }

    /**
     * 落库并返回视图（第二十一轮：多一列 questionCommentId）。
     *
     * <p>两道前置过滤，顺序不可交换：先按用户偏好（关闭即不写行、不推送），再按拉黑关系。
     * 拉黑过滤只作用于社交互动通知——治理 / 安全类由 {@link #isExemptFromBlock} 豁免。
     *
     * @param dedupe true 时先按去重键查重，已存在则不新建（返回 null）。
     *               去重键由「接收者 + 触发者 + 类型 + 三个业务目标（post / question / answer）」组成，
     *               为 null 的目标列用 IS NULL 参与比较——否则 {@code post_id = null} 永远不成立，
     *               关注通知（三个目标全空）就会完全失去去重效果。
     */
    private NotificationResponse persist(Long recipientId, Long actorId, String type, Long postId,
                                         Long commentId, Long questionId, Long answerId, Long answerCommentId,
                                         Long questionCommentId, String content, boolean dedupe, UserBrief actor) {
        // @提醒轮次：偏好在「创建时」过滤，统一在此生效（不必在 14 个 onXxx 里各写一遍）。
        // 关闭即不写行、不推送；重新打开不回填；治理/安全类在 isEnabled 里恒 true。
        if (!notificationPreferenceService.isEnabled(recipientId, type)) {
            log.debug("通知被偏好过滤: type={}, recipientId={}", type, recipientId);
            return null;
        }
        if (actorId != null && !isExemptFromBlock(type)) {
            // 任一方向拉黑都不能产生通知。两个方向必须作为同一次权威查询提交，
            // 避免只查 recipient -> actor 而漏掉 actor -> recipient；RPC 异常继续上抛以回滚落库。
            BlockPair recipientBlocksActor = new BlockPair(recipientId, actorId);
            BlockPair actorBlocksRecipient = new BlockPair(actorId, recipientId);
            Set<BlockPair> blocked = blockService.findBlockedPairs(
                    List.of(recipientBlocksActor, actorBlocksRecipient));
            boolean recipientBlocked = blocked.contains(recipientBlocksActor);
            boolean actorBlocked = blocked.contains(actorBlocksRecipient);
            if (recipientBlocked || actorBlocked) {
                BlockMetrics.recordIntercepted("notification", "notification_persist",
                        recipientBlocked, actorBlocked);
                log.debug("通知被拉黑过滤: type={}, recipientId={}, actorId={}", type, recipientId, actorId);
                return null;
            }
        }
        String dedupeKey = null;
        if (dedupe) {
            boolean duplicate = existsSameNotification(recipientId, actorId, type, postId, commentId, questionId,
                    answerId, answerCommentId, questionCommentId);
            if (duplicate) {
                return null;
            }
            dedupeKey = buildDedupeKey(recipientId, actorId, type, postId, commentId, questionId,
                    answerId, answerCommentId, questionCommentId);
        }
        Notification notification = new Notification();
        notification.setRecipientId(recipientId);
        notification.setActorId(actorId);
        notification.setType(type);
        notification.setPostId(postId);
        notification.setCommentId(commentId);
        notification.setQuestionId(questionId);
        notification.setAnswerId(answerId);
        notification.setAnswerCommentId(answerCommentId);
        notification.setQuestionCommentId(questionCommentId);
        notification.setDedupeKey(dedupeKey);
        notification.setContent(snapshot(content));
        notification.setIsRead(0);
        try {
            notificationMapper.insert(notification);
        } catch (DuplicateKeyException e) {
            // 并发下两次预检均未命中时，由 t_notification.uk_notification_dedupe 唯一索引兜底幂等
            log.debug("并发重复通知被唯一索引拦截: dedupeKey={}", dedupeKey);
            return null;
        }

        // 重新读取以拿到数据库维护的 created_at
        Notification saved = notificationMapper.selectById(notification.getId());
        log.info("通知生成: notificationId={}, type={}, recipientId={}", saved.getId(), type, recipientId);
        return toResponse(saved, actor);
    }

    /** 旧 11 参签名：委托新签名并传 questionCommentId = null，既有调用方零改动 */
    private NotificationResponse persist(Long recipientId, Long actorId, String type, Long postId,
                                         Long commentId, Long questionId, Long answerId, Long answerCommentId,
                                         String content, boolean dedupe, UserBrief actor) {
        return persist(recipientId, actorId, type, postId, commentId, questionId, answerId, answerCommentId,
                null, content, dedupe, actor);
    }

    /** 旧 10 参签名：委托新签名并传 answerCommentId = null，既有 12 个 onXxx 调用零改动 */
    private NotificationResponse persist(Long recipientId, Long actorId, String type, Long postId,
                                         Long commentId, Long questionId, Long answerId, String content,
                                         boolean dedupe, UserBrief actor) {
        return persist(recipientId, actorId, type, postId, commentId, questionId, answerId, null,
                content, dedupe, actor);
    }

    /**
     * 去重键比较（9 列全目标，第二十三轮）：两个新投票类型用；可空列一律 IS NULL 参与比较。
     * 既有 dedupe=true 调用方 commentId / questionCommentId 恒 null，按 type 精确过滤后去重结果不变。
     */
    private boolean existsSameNotification(Long recipientId, Long actorId, String type, Long postId, Long commentId,
                                           Long questionId, Long answerId, Long answerCommentId,
                                           Long questionCommentId) {
        LambdaQueryWrapper<Notification> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(Notification::getRecipientId, recipientId)
                .eq(Notification::getActorId, actorId)
                .eq(Notification::getType, type);
        eqOrNull(wrapper, Notification::getPostId, postId);
        eqOrNull(wrapper, Notification::getCommentId, commentId);
        eqOrNull(wrapper, Notification::getQuestionId, questionId);
        eqOrNull(wrapper, Notification::getAnswerId, answerId);
        eqOrNull(wrapper, Notification::getAnswerCommentId, answerCommentId);
        eqOrNull(wrapper, Notification::getQuestionCommentId, questionCommentId);
        return notificationMapper.selectCount(wrapper) > 0;
    }

    private static String buildDedupeKey(Long recipientId, Long actorId, String type, Long postId,
                                         Long commentId, Long questionId, Long answerId,
                                         Long answerCommentId, Long questionCommentId) {
        return recipientId
                + ":" + (actorId == null ? "-" : actorId)
                + ":" + type
                + ":" + (postId == null ? "-" : postId)
                + ":" + (commentId == null ? "-" : commentId)
                + ":" + (questionId == null ? "-" : questionId)
                + ":" + (answerId == null ? "-" : answerId)
                + ":" + (answerCommentId == null ? "-" : answerCommentId)
                + ":" + (questionCommentId == null ? "-" : questionCommentId);
    }

    private static <C> void eqOrNull(LambdaQueryWrapper<Notification> wrapper,
                                     SFunction<Notification, C> column, C value) {
        if (value == null) {
            wrapper.isNull(column);
        } else {
            wrapper.eq(column, value);
        }
    }

    /** 处置文案：帖子/问题带标题快照，回答/评论/回答评论没有标题 */
    private static String moderatedContent(ContentModeratedEvent event) {
        String noun = switch (event.targetType()) {
            case "POST" -> "帖子";
            case "QUESTION" -> "问题";
            case "ANSWER" -> "回答";
            case "COMMENT" -> "评论";
            case "ANSWER_COMMENT" -> "回答评论";
            case "QUESTION_COMMENT" -> "问题评论";
            default -> "内容";
        };
        boolean hasTitle = ("POST".equals(event.targetType()) || "QUESTION".equals(event.targetType()))
                && event.title() != null && !event.title().isBlank();
        String subject = hasTitle ? "你的" + noun + "《" + event.title() + "》" : "你的" + noun;
        return subject + "已被" + event.verb();
    }

    /** 处罚文案：含期限与原因（永久封禁不带时间） */
    private static String punishedContent(AccountPunishedEvent event) {
        String reason = event.reason() == null || event.reason().isBlank() ? "" : "，原因：" + event.reason();
        if (event.banned()) {
            return event.until() == null
                    ? "你的账号已被永久封禁" + reason
                    : "你的账号已被封禁至 " + event.until().format(PUNISH_TIME_FORMAT) + reason;
        }
        return "你已被禁言至 " + (event.until() == null ? "后续通知" : event.until().format(PUNISH_TIME_FORMAT)) + reason;
    }

    /** 解除文案：区分「到期自动解除」与「管理员手动解除」；自动解除带到期时间（缺时间则省略该子句） */
    private static String liftedContent(AccountPunishmentLiftedEvent event) {
        String at = event.liftedAt() == null ? null : event.liftedAt().format(PUNISH_TIME_FORMAT);
        if (event.unban()) {
            if (!event.automatic()) {
                return "你的账号已被解除封禁，现已恢复正常使用";
            }
            return at == null
                    ? "你的账号封禁已到期，现已恢复正常使用"
                    : "你的账号封禁已于 " + at + " 到期，现已恢复正常使用";
        }
        if (!event.automatic()) {
            return "你的账号已被解除禁言，现已恢复发言权限";
        }
        return at == null
                ? "你的账号禁言已到期，现已恢复发言权限"
                : "你的账号禁言已于 " + at + " 到期，现已恢复发言权限";
    }

    /**
     * 文案快照截断到列宽（t_notification.content VARCHAR(255)）。
     * 处罚原因可达 255 字，加上前缀会超宽；按 code point 截断避免切碎 emoji。
     */
    private static String snapshot(String content) {
        if (content == null) {
            return "";
        }
        int[] codePoints = content.codePoints().toArray();
        if (codePoints.length <= MAX_CONTENT_CODE_POINTS) {
            return content;
        }
        return new String(codePoints, 0, MAX_CONTENT_CODE_POINTS - 1) + "…";
    }

    private NotificationResponse toResponse(Notification row, UserBrief actor) {
        return NotificationConverter.toResponse(row, actor);
    }
}
