package com.stellarloft.content.vo;

import com.stellarloft.content.vo.PostAuthorResponse;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 问题评论视图（镜像 AnswerCommentView）。
 *
 * <p>顶级评论：replyCount = 全部未删除回复数，replies = 前 3 条；
 * 回复项：replyCount = 0，replies = []，replyToUser 非空。
 * author 复用内容域的公开摘要结构（qa 既有视图已用），不重复造作者 DTO。
 */
@Schema(description = "问题评论")
public record QuestionCommentView(

        @Schema(description = "评论 ID（字符串形式）")
        Long id,

        @Schema(description = "纯文本内容")
        String content,

        @Schema(description = "作者摘要；作者已注销时仅 id 有值", nullable = true)
        PostAuthorResponse author,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "被回复者摘要；仅回复有值", nullable = true)
        ReplyToUser replyToUser,

        @Schema(description = "该顶级评论下的回复总数；回复项恒 0")
        int replyCount,

        @Schema(description = "前 3 条回复；回复项恒为空数组")
        List<QuestionCommentView> replies,

        @Schema(description = "赞同数（第二十三轮新增）")
        int upvoteCount,

        @Schema(description = "反对数（第二十三轮新增）")
        int downvoteCount,

        @Schema(description = "得分 = 赞同 − 反对（第二十三轮新增）")
        int score,

        @Schema(description = "当前查看者投票方向：UP / DOWN / NONE（游客恒 NONE，第二十三轮新增）")
        String myVote
) {

    /**
     * 7 参兼容构造：第二十三轮前的调用方（含既有测试与创建视图无投票场景）没有投票字段，
     * 计数缺省 0、myVote 缺省 NONE。
     */
    public QuestionCommentView(Long id, String content, PostAuthorResponse author, LocalDateTime createdAt,
                               ReplyToUser replyToUser, int replyCount, List<QuestionCommentView> replies) {
        this(id, content, author, createdAt, replyToUser, replyCount, replies, 0, 0, 0, "NONE");
    }

    /** 被回复者摘要：只需要展示用的最小字段 */
    @Schema(description = "被回复者摘要")
    public record ReplyToUser(

            @Schema(description = "用户 ID（字符串形式）")
            Long id,

            @Schema(description = "昵称", nullable = true)
            String nickname
    ) {
    }
}