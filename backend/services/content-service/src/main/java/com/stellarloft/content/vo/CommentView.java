package com.stellarloft.content.vo;

import io.swagger.v3.oas.annotations.media.Schema;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 评论视图。
 *
 * <p>顶级评论带 replyCount 与前 3 条回复（createdAt 升序）；回复项的 replies 恒为空数组、
 * replyCount 恒为 0，replyToUser 用于展示「回复 @昵称」。
 */
@Schema(description = "评论")
public record CommentView(

        @Schema(description = "评论 ID（字符串形式）")
        Long id,

        @Schema(description = "纯文本内容（前端用文本插值渲染，禁止 v-html）")
        String content,

        @Schema(description = "评论作者")
        PostAuthorResponse author,

        @Schema(description = "创建时间")
        LocalDateTime createdAt,

        @Schema(description = "被回复者（仅回复有值）", nullable = true)
        ReplyToUser replyToUser,

        @Schema(description = "该评论下的回复总数（仅顶级评论有意义）")
        int replyCount,

        @Schema(description = "前 3 条回复（仅顶级评论有值，其余为空数组）")
        List<CommentView> replies,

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
    public CommentView(Long id, String content, PostAuthorResponse author, LocalDateTime createdAt,
                       ReplyToUser replyToUser, int replyCount, List<CommentView> replies) {
        this(id, content, author, createdAt, replyToUser, replyCount, replies, 0, 0, 0, "NONE");
    }

    /** 被回复者摘要：只需要昵称用于「回复 @xxx」展示 */
    @Schema(description = "被回复者摘要")
    public record ReplyToUser(

            @Schema(description = "用户 ID（字符串形式）")
            Long id,

            @Schema(description = "昵称")
            String nickname
    ) {
    }
}
