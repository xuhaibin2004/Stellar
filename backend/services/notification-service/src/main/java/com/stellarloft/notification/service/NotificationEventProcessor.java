package com.stellarloft.notification.service;

import com.stellarloft.common.outbox.AfterCommitExecutor;
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.AnswerCommentCreatedEvent;
import com.stellarloft.content.event.AnswerCommentVotedEvent;
import com.stellarloft.content.event.AnswerCreatedEvent;
import com.stellarloft.content.event.AnswerVotedEvent;
import com.stellarloft.content.event.CommentCreatedEvent;
import com.stellarloft.content.event.CommentVotedEvent;
import com.stellarloft.content.event.MentionEvent;
import com.stellarloft.content.event.PostFavoritedEvent;
import com.stellarloft.content.event.PostLikedEvent;
import com.stellarloft.content.event.QuestionCommentCreatedEvent;
import com.stellarloft.content.event.QuestionCommentVotedEvent;
import com.stellarloft.governance.event.AccountPunishedEvent;
import com.stellarloft.governance.event.AnnouncementPopupEvent;
import com.stellarloft.governance.event.AppealResolvedEvent;
import com.stellarloft.governance.event.ContentModeratedEvent;
import com.stellarloft.governance.event.ContentReviewedEvent;
import com.stellarloft.governance.event.ReportResolvedEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;
import com.stellarloft.mail.api.AccountNoticeMailRequest;
import com.stellarloft.mail.api.MailCategoryRef;
import com.stellarloft.mail.api.MailTriggerDto;
import com.stellarloft.notification.api.AppealTypeRef;
import com.stellarloft.notification.api.NotificationEventTypes;
import com.stellarloft.notification.client.NotificationMailClient;
import com.stellarloft.notification.map.NotificationEmailMapper;
import com.stellarloft.notification.vo.NotificationResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

/**
 * 跨服务通知事件的同步幂等处理器。
 *
 * <p>由内部端点调用：DB 写入在调用方事务内完成，邮件入队与 SSE 推送经
 * {@link AfterCommitExecutor} 移到提交后；任一步失败向上抛出，Outbox 会重试，
 * 消费端 Inbox 保证同一 event_id 只处理一次。
 */
@Slf4j
@Component
public class NotificationEventProcessor {

    private final NotificationService notificationService;
    private final NotificationStreamService notificationStreamService;
    private final NotificationMailClient notificationMailClient;
    /** 时间源：生产 Asia/Shanghai（与治理侧 Clock 口径一致，弹窗过期判定不受容器默认时区影响），测试注入固定时钟 */
    private final Clock clock;

    @Autowired
    public NotificationEventProcessor(NotificationService notificationService,
                                      NotificationStreamService notificationStreamService,
                                      NotificationMailClient notificationMailClient) {
        this(notificationService, notificationStreamService, notificationMailClient,
                Clock.system(ZoneId.of("Asia/Shanghai")));
    }

    NotificationEventProcessor(NotificationService notificationService,
                               NotificationStreamService notificationStreamService,
                               NotificationMailClient notificationMailClient,
                               Clock clock) {
        this.notificationService = notificationService;
        this.notificationStreamService = notificationStreamService;
        this.notificationMailClient = notificationMailClient;
        this.clock = clock;
    }

    @Transactional
    public void process(String type, Object event) {
        switch (type) {
            case "COMMENT_CREATED" -> {
                CommentCreatedEvent e = (CommentCreatedEvent) event;
                push(e.recipientId(), notificationService.onCommentCreated(e));
            }
            case "POST_LIKED" -> {
                PostLikedEvent e = (PostLikedEvent) event;
                push(e.recipientId(), notificationService.onPostLiked(e));
            }
            case "POST_FAVORITED" -> {
                PostFavoritedEvent e = (PostFavoritedEvent) event;
                push(e.recipientId(), notificationService.onPostFavorited(e));
            }
            case "ANSWER_CREATED" -> {
                AnswerCreatedEvent e = (AnswerCreatedEvent) event;
                push(e.recipientId(), notificationService.onAnswerCreated(e));
            }
            case "ANSWER_ACCEPTED" -> {
                AnswerAcceptedEvent e = (AnswerAcceptedEvent) event;
                push(e.recipientId(), notificationService.onAnswerAccepted(e));
            }
            case "COMMENT_VOTED" -> {
                CommentVotedEvent e = (CommentVotedEvent) event;
                push(e.recipientId(), notificationService.onCommentVoted(e));
            }
            case "ANSWER_VOTED" -> {
                AnswerVotedEvent e = (AnswerVotedEvent) event;
                push(e.recipientId(), notificationService.onAnswerVoted(e));
            }
            case "ANSWER_COMMENT_CREATED" -> {
                AnswerCommentCreatedEvent e = (AnswerCommentCreatedEvent) event;
                push(e.recipientId(), notificationService.onAnswerCommentCreated(e));
            }
            case "ANSWER_COMMENT_VOTED" -> {
                AnswerCommentVotedEvent e = (AnswerCommentVotedEvent) event;
                push(e.recipientId(), notificationService.onAnswerCommentVoted(e));
            }
            case "QUESTION_COMMENT_CREATED" -> {
                QuestionCommentCreatedEvent e = (QuestionCommentCreatedEvent) event;
                push(e.recipientId(), notificationService.onQuestionCommentCreated(e));
            }
            case "QUESTION_COMMENT_VOTED" -> {
                QuestionCommentVotedEvent e = (QuestionCommentVotedEvent) event;
                push(e.recipientId(), notificationService.onQuestionCommentVoted(e));
            }
            case "USER_FOLLOWED" -> {
                UserFollowedEvent e = (UserFollowedEvent) event;
                push(e.followeeId(), notificationService.onUserFollowed(e));
            }
            case "BADGE_AWARDED" -> {
                BadgeAwardedEvent e = (BadgeAwardedEvent) event;
                push(e.userId(), notificationService.onBadgeAwarded(e));
            }
            case "CONTENT_REVIEWED" -> {
                ContentReviewedEvent e = (ContentReviewedEvent) event;
                push(e.authorId(), notificationService.onContentReviewed(e));
            }
            case "CONTENT_MODERATED" -> {
                ContentModeratedEvent e = (ContentModeratedEvent) event;
                push(e.recipientId(), notificationService.onContentModerated(e));
            }
            case "REPORT_RESOLVED" -> {
                ReportResolvedEvent e = (ReportResolvedEvent) event;
                push(e.reporterId(), notificationService.onReportResolved(e));
            }
            case NotificationEventTypes.APPEAL_RESOLVED -> processAppealResolved((AppealResolvedEvent) event);
            case "ACCOUNT_PUNISHED" -> {
                AccountPunishedEvent e = (AccountPunishedEvent) event;
                push(e.recipientId(), notificationService.onAccountPunished(e));
            }
            // 到期自动解封 / 解禁：走 push 时会经 NotificationEmailMapper.categoryOf 返回 null，
            // 因此只发站内信 + SSE，不重复发邮件（解封的邮件由 identity 走账号安全通道单独发）
            case "ACCOUNT_UNBANNED", "ACCOUNT_UNMUTED" -> {
                AccountPunishmentLiftedEvent e = (AccountPunishmentLiftedEvent) event;
                push(e.recipientId(), notificationService.onAccountPunishmentLifted(e));
            }
            case NotificationEventTypes.USER_BLOCKED -> processUserBlocked((UserBlockedEvent) event);
            case NotificationEventTypes.ANNOUNCEMENT_POPUP -> processAnnouncementPopup((AnnouncementPopupEvent) event);
            case "MENTION" -> processMention((MentionEvent) event);
            default -> throw new IllegalArgumentException("未知通知事件类型: " + type);
        }
    }

    private void processMention(MentionEvent event) {
        for (Long recipientId : event.mentionedUserIds()) {
            NotificationResponse created = notificationService.onMentioned(event, recipientId);
            push(recipientId, created, MailCategoryRef.MENTION);
        }
    }

    private void processUserBlocked(UserBlockedEvent event) {
        List<Long> recipientIds = notificationService.onUserBlocked(event);
        if (recipientIds == null) {
            return;
        }
        for (Long recipientId : recipientIds) {
            if (recipientId == null) {
                continue;
            }
            AfterCommitExecutor.run("notification-sse-unread", () ->
                    notificationStreamService.push(recipientId, "unread",
                            Map.of("count", notificationService.countUnread(recipientId))));
        }
    }

    /**
     * 申诉审理完成：始终写 {@code t_notification} + SSE；邮件按类型分流。
     *
     * <p><b>USER_BAN 不发 I3 通知邮件</b>：被封禁用户看不了站内信，而 {@code SECURITY} 通知邮件
     * 仍受「邮件总开关」约束（{@code EmailPreferenceServiceImpl#isEnabled}），关过总开关的用户
     * 永远收不到申诉结果。改走 I2 事务性通道（{@code transactional=1}，完全绕过偏好）。
     *
     * <p>其余类型走 I3 {@code SECURITY} 分类（该类已豁免小时限流与免打扰）。
     */
    private void processAppealResolved(AppealResolvedEvent event) {
        NotificationResponse created = notificationService.onAppealResolved(event);
        if (created == null) {
            return;
        }
        if (AppealTypeRef.isBanAppeal(event.appealType())) {
            // 显式传 null 类别 = 不发 I3，避免与下面的 I2 事务性邮件双发
            push(event.recipientId(), created, null);
            AfterCommitExecutor.run("notification-appeal-notice",
                    () -> sendBanAppealResultNotice(event));
        } else {
            push(event.recipientId(), created, MailCategoryRef.SECURITY);
        }
    }

    /**
     * 封禁申诉结果安全邮件（I2）：事务性通道，绕过邮件偏好与退订。
     *
     * <p>失败只记 WARN：申诉终态已落库，邮件是补充通道，不能因为邮件服务抖动让 Outbox 重试
     * 整条事件（重试会重复写站内信）。
     *
     * <p><b>第 3、4 参（toEmail / newEmail）刻意传 null</b>：{@code AppealResolvedEvent} /
     * {@code UserBrief} 本身不携带邮箱字段，这里没有收件地址可传。下游
     * {@code AccountMailServiceImpl.insert()} 会按 {@code userId} 反查
     * {@code MailUserDirectoryMapper}（{@code t_user.email}）兜底取得真实邮箱，只有目录里也确实
     * 没邮箱（手机号 / 第三方登录账号）才会 {@code SKIPPED(EMPTY_EMAIL)}。不要误以为这是遗漏而
     * 去改事件契约补邮箱字段——兜底查询已覆盖这条路径。
     */
    private void sendBanAppealResultNotice(AppealResolvedEvent event) {
        try {
            notificationMailClient.sendAccountNotice(new AccountNoticeMailRequest(
                    AccountNoticeMailRequest.NOTICE_TYPE_APPEAL_RESOLVED,
                    event.recipientId(), null, null, LocalDateTime.now(clock),
                    "APPEAL:" + event.appealId(), event.approved(), event.handleNote()));
        } catch (Exception e) {
            log.warn("封禁申诉结果邮件入队失败: appealId={}, recipientId={}",
                    event.appealId(), event.recipientId(), e);
        }
    }

    /** 全站公告弹窗：绝不写 t_notification / 邮件，仅经 SSE 广播唤醒在线用户（离线由 pending-popups 兜底） */
    private void processAnnouncementPopup(AnnouncementPopupEvent event) {        if (event.popupExpiresAt() != null && !event.popupExpiresAt().isAfter(LocalDateTime.now(clock))) {
            log.info("公告弹窗已过截止时间，跳过广播: announcementId={}", event.announcementId());
            return;
        }
        AfterCommitExecutor.run("notification-sse-announcement", () ->
                notificationStreamService.broadcast("announcement_popup", event));
    }

    private void push(Long recipientId, NotificationResponse created) {
        if (created == null) {
            return;
        }
        push(recipientId, created, NotificationEmailMapper.categoryOf(created.type()));
    }

    private void push(Long recipientId, NotificationResponse created, MailCategoryRef category) {
        if (created == null || recipientId == null) {
            return;
        }
        if (category != null) {
            AfterCommitExecutor.run("notification-email", () -> enqueueEmail(recipientId, created, category));
        }
        AfterCommitExecutor.run("notification-sse", () ->
                notificationStreamService.push(recipientId, created,
                        notificationService.countUnread(recipientId)));
    }

    private void enqueueEmail(Long recipientId, NotificationResponse created, MailCategoryRef category) {
        try {
            notificationMailClient.enqueue(new MailTriggerDto(recipientId, category, created.id(),
                    created.content(), NotificationEmailMapper.linkPathOf(created)));
        } catch (Exception e) {
            log.warn("邮件入队失败: notificationId={}, recipientId={}", created.id(), recipientId, e);
        }
    }
}
