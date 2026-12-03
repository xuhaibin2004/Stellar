package com.stellarloft.notification.service;

import com.stellarloft.content.event.CommentCreatedEvent;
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
import com.stellarloft.content.event.AnswerAcceptedEvent;
import com.stellarloft.content.event.AnswerCreatedEvent;
import com.stellarloft.content.event.AnswerVotedEvent;
import com.stellarloft.content.event.AnswerCommentCreatedEvent;
import com.stellarloft.content.event.AnswerCommentVotedEvent;
import com.stellarloft.content.event.QuestionCommentCreatedEvent;
import com.stellarloft.content.event.QuestionCommentVotedEvent;
import com.stellarloft.content.event.CommentVotedEvent;
import com.stellarloft.identity.event.AccountPunishmentLiftedEvent;
import com.stellarloft.identity.event.BadgeAwardedEvent;
import com.stellarloft.identity.event.UserBlockedEvent;
import com.stellarloft.identity.event.UserFollowedEvent;

import java.util.List;

/**
 * 通知服务：事件驱动的通知落库 + 查询 + 已读。
 *
 * <p>各 onXxx 方法由异步监听器调用：接收者为空或「自己触发自己」时返回 null（不产生通知）。
 * 去重口径：
 * <ul>
 *   <li>点赞 / 收藏：同一人对同一帖只通知一次</li>
 *   <li>评论 / 回复 / 回答：不去重（每条都通知）</li>
 *   <li>回答评论 / 回复：不去重（每条都通知）</li>
 *   <li>问题评论 / 回复：不去重（每条都通知）</li>
 *   <li>采纳：同一提问者对同一回答只通知一次</li>
 *   <li>关注：同一人对同一被关注者只通知一次（取关再关注不重复）</li>
 * </ul>
 */
public interface NotificationService {

    /** 帖子被评论 / 评论被回复 */
    NotificationResponse onCommentCreated(CommentCreatedEvent event);

    /** 回答被评论 / 回答评论被回复（每条都通知，不去重，第十八轮新增） */
    NotificationResponse onAnswerCommentCreated(AnswerCommentCreatedEvent event);

    /** 问题被评论 / 问题评论被回复（每条都通知，不去重，第二十一轮新增） */
    NotificationResponse onQuestionCommentCreated(QuestionCommentCreatedEvent event);

    /** 帖子被点赞（同一人对同一帖只通知一次） */
    NotificationResponse onPostLiked(PostLikedEvent event);

    /** 帖子被收藏（同一人对同一帖只通知一次） */
    NotificationResponse onPostFavorited(PostFavoritedEvent event);

    /** 问题被回答（每条回答都通知提问者） */
    NotificationResponse onAnswerCreated(AnswerCreatedEvent event);

    /** 回答被赞同（同一人对同一回答只通知一次；取消 / 切换不撤回，第十七轮新增） */
    NotificationResponse onAnswerVoted(AnswerVotedEvent event);

    /** 回答评论被赞同（仅赞同；去重键到评论粒度；取消 / 切换不撤回，第二十二轮新增） */
    NotificationResponse onAnswerCommentVoted(AnswerCommentVotedEvent event);

    /** 问题评论被赞同（仅行状态变为赞同时调用；去重键到问题评论粒度） */
    NotificationResponse onQuestionCommentVoted(QuestionCommentVotedEvent event);

    /** 帖子评论被赞同（仅行状态变为赞同时调用；去重键到帖子评论粒度） */
    NotificationResponse onCommentVoted(CommentVotedEvent event);

    /** 回答被采纳（同一提问者对同一回答只通知一次） */
    NotificationResponse onAnswerAccepted(AnswerAcceptedEvent event);

    /** 被关注（同一人对同一被关注者只通知一次） */
    NotificationResponse onUserFollowed(UserFollowedEvent event);

    /**
     * 拉黑成功：将双方之间历史未读社交通知置为已读（保留治理 / 安全 / 徽章 / 摘要 / 系统通知）。
     *
     * @return 实际有未读社交通知被置为已读的接收者 ID 列表，供消费端刷新未读角标
     */
    List<Long> onUserBlocked(UserBlockedEvent event);

    // ===== 以下为治理域轮次新增 =====

    /**
     * 举报被处理（受理 / 驳回）→ 通知举报人。
     * <b>不去重</b>：该类型没有业务目标列，去重键会退化成「接收者+触发者+类型」，
     * 同一个版主处理同一个人的第二条举报就会被误吞。
     */
    NotificationResponse onReportResolved(ReportResolvedEvent event);

    /** 内容被处置（隐藏 / 删除 / 锁定 / 置顶 / 加精）→ 通知作者；不去重（每次处置都是独立事件） */
    NotificationResponse onContentModerated(ContentModeratedEvent event);

    /** 账号被封禁 / 禁言 → 通知本人；不去重（再次处罚应再次提醒） */
    NotificationResponse onAccountPunished(AccountPunishedEvent event);

    /**
     * 账号封禁 / 禁言被解除 → 通知本人（到期自动解除轮次新增）。
     *
     * <p>无操作者语义（{@code actorId = null}），因此<b>不得</b>走 {@code findActor}——那里对
     * null 直接抛 500，会让 Outbox 一路重试到 FAILED。每次解除都是独立事件，不去重。
     */
    NotificationResponse onAccountPunishmentLifted(AccountPunishmentLiftedEvent event);

    /**
     * 审核结果通知（审核运营轮次新增）：接收者 = 作者；无操作者语义（不带 actor）。
     * 每次审核都是独立事件，不去重。
     */
    NotificationResponse onContentReviewed(ContentReviewedEvent event);

    /**
     * 获得新徽章（激励成长轮次新增）：接收者 = 用户本人；无跳转目标（点开停在通知页）。
     * 不去重：同一徽章只授予一次，天然至多一条。
     */
    NotificationResponse onBadgeAwarded(BadgeAwardedEvent event);

    /** 有人在内容中提到了你；每个被提醒人一条，不去重 */
    NotificationResponse onMentioned(MentionEvent event, Long recipientId);

    /**
     * 申诉审理完成通知（申诉系统新增）：接收者 = 申诉人；审理人作为 actor（可能为 null）。
     *
     * <p>不去重：同一条申诉只会被审理一次（终态不可逆），天然至多一条；
     * 幂等由消费端 InboxGuard 的 (consumer, event_id) 保证。
     */
    NotificationResponse onAppealResolved(AppealResolvedEvent event);

    /**
     * 摘要生成后写一条 DIGEST 通知：创建即已读，不参与未读角标，不推送 SSE。
     * 摘要开关由 t_notification_digest_setting 控制，不走六类通知偏好。
     */
    NotificationResponse onDigestGenerated(Long userId, Long digestId, String content);

    /** 通知列表（默认全部；unreadOnly=true 只看未读），附带未读总数 */
    NotificationListResponse list(Long userId, int page, int pageSize, boolean unreadOnly);

    /** 未读总数 */
    int countUnread(Long userId);

    /** 单条标记已读（重复标记也成功）；他人的通知 id → 20004 */
    ReadResultResponse markRead(Long userId, Long notificationId);

    /** 全部标记已读 */
    ReadResultResponse markAllRead(Long userId);
}
