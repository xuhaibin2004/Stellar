package com.stellarloft.notification.entity;

import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Getter;
import lombok.Setter;

import java.time.LocalDateTime;

/**
 * 站内通知（t_notification）。
 *
 * <p>content 是服务端生成的文案快照（含触发者昵称与帖子标题），
 * 之后改名/改标题不回溯更新——通知代表「当时发生了什么」，不随内容漂移。
 */
@Getter
@Setter
@TableName("t_notification")
public class Notification {

    public static final String TYPE_COMMENT_POST = "COMMENT_POST";
    public static final String TYPE_REPLY_COMMENT = "REPLY_COMMENT";
    public static final String TYPE_LIKE_POST = "LIKE_POST";
    public static final String TYPE_FAVORITE_POST = "FAVORITE_POST";

    /** 问答域轮次启用：有人回答了你的问题 */
    public static final String TYPE_ANSWER_QUESTION = "ANSWER_QUESTION";

    /** 问答域轮次启用：你的回答被采纳 */
    public static final String TYPE_ACCEPT_ANSWER = "ACCEPT_ANSWER";

    /** 关注域轮次启用：有人关注了你 */
    public static final String TYPE_FOLLOW_USER = "FOLLOW_USER";

    /** 治理域轮次启用：你的举报已受理 / 未通过审核（无跳转目标，前端跳「我的举报」） */
    public static final String TYPE_REPORT_RESULT = "REPORT_RESULT";

    /** 治理域轮次启用：你的内容被隐藏 / 删除 / 锁定 / 置顶 / 加精 */
    public static final String TYPE_CONTENT_MODERATED = "CONTENT_MODERATED";

    /** 治理域轮次启用：你的账号被封禁 / 禁言（无跳转目标） */
    public static final String TYPE_ACCOUNT_PUNISHED = "ACCOUNT_PUNISHED";

    /** 到期自动解封 / 解禁：封禁或禁言到期后由 identity 的定时任务发布（无跳转目标） */
    public static final String TYPE_ACCOUNT_UNBANNED = "ACCOUNT_UNBANNED";
    public static final String TYPE_ACCOUNT_UNMUTED = "ACCOUNT_UNMUTED";

    /** 审核运营轮次新增：先审后发的通过 / 驳回结果（16 字符，列宽足够） */
    public static final String TYPE_CONTENT_REVIEWED = "CONTENT_REVIEWED";

    /** 激励成长轮次新增：获得新徽章（无跳转目标——通知表没有 userId 列，本轮不加列） */
    public static final String TYPE_BADGE_EARNED = "BADGE_EARNED";

    /** @提醒轮次新增：有人在内容中提到了你 */
    public static final String TYPE_MENTION = "MENTION";

    /** 第十七轮新增：回答被赞同（反对不通知） */
    public static final String TYPE_VOTE_ANSWER = "VOTE_ANSWER";

    /** 第二十二轮新增：回答评论被赞同（反对不通知） */
    public static final String TYPE_VOTE_ANSWER_COMMENT = "VOTE_ANSWER_COMMENT";

    /** 第二十三轮新增：问题评论被赞同（反对不通知） */
    public static final String TYPE_VOTE_QUESTION_COMMENT = "VOTE_QUESTION_COMMENT";

    /** 第二十三轮新增：帖子评论被赞同（反对不通知） */
    public static final String TYPE_VOTE_POST_COMMENT = "VOTE_POST_COMMENT";

    /** 第十八轮新增：有人评论了你的回答 */
    public static final String TYPE_ANSWER_COMMENT = "ANSWER_COMMENT";

    /** 第十八轮新增：有人回复了你的回答评论 */
    public static final String TYPE_REPLY_ANSWER_COMMENT = "REPLY_ANSWER_COMMENT";

    /** 第二十一轮新增：有人评论了你的问题 */
    public static final String TYPE_COMMENT_QUESTION = "COMMENT_QUESTION";

    /** 第二十一轮新增：有人回复了你的问题评论 */
    public static final String TYPE_REPLY_QUESTION_COMMENT = "REPLY_QUESTION_COMMENT";

    /** 通知摘要轮次新增：每日 / 每周站内摘要（创建即已读，不参与未读角标） */
    public static final String TYPE_DIGEST = "DIGEST";

    /** 系统通知（本轮无入口，仅保留类型） */
    public static final String TYPE_SYSTEM = "SYSTEM";

    /**
     * 申诉系统新增：申诉审理完成（通过 / 驳回）。
     *
     * <p>15 字符 ≤ {@code VARCHAR(24)} 列宽。与 {@code REPORT_RESULT} 同性质：
     * 属于治理 / 安全类，必须列入 {@code BLOCK_EXEMPT_TYPES}（用户拉黑版主后仍要收到申诉结果）。
     */
    public static final String TYPE_APPEAL_RESOLVED = "APPEAL_RESOLVED";

    @TableId
    private Long id;

    /** 接收者 */
    private Long recipientId;

    /** 触发者；系统通知为 null */
    private Long actorId;

    /** 通知类型：见上方常量 */
    private String type;

    /** 跳转用帖子 ID */
    private Long postId;

    /** 跳转定位用评论 ID（评论 / 回复通知） */
    private Long commentId;

    /** 跳转用问题 ID（问答通知） */
    private Long questionId;

    /** 跳转定位用回答 ID（回答 / 采纳通知） */
    private Long answerId;

    /** 跳转定位用回答评论 ID（回答评论 / 回复通知，第十八轮新增） */
    private Long answerCommentId;

    /** 跳转定位用问题评论 ID（问题评论 / 回复通知，第二十一轮新增） */
    private Long questionCommentId;

    /** 摘要通知关联的摘要 ID（仅 DIGEST 类型；其他类型为 null） */
    private Long digestId;

    /** 幂等去重键：仅 dedupe=true 的通知生成，其余 NULL（利用唯一索引允许多 NULL 的语义实现条件去重） */
    private String dedupeKey;

    /** 文案快照，如「星野 评论了你的帖子《…》」 */
    private String content;

    /** 是否已读：0 否 / 1 是 */
    private Integer isRead;

    private LocalDateTime readAt;

    private LocalDateTime createdAt;
}