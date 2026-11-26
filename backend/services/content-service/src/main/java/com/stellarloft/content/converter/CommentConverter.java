package com.stellarloft.content.converter;
import com.stellarloft.common.util.TextSnippets;

import com.stellarloft.content.entity.Comment;
import com.stellarloft.content.vo.CommentRef;
import com.stellarloft.content.vo.CommentView;
import com.stellarloft.content.vo.PostAuthorResponse;

import java.util.List;

/** Comment 的 Entity ↔ VO 转换。 */
public final class CommentConverter {

    private CommentConverter() {
    }

    public static CommentRef toRef(Comment comment) {
        return new CommentRef(comment.getId(), comment.getPostId(), comment.getAuthorId(),
                summary(comment.getContent()));
    }

    public static CommentView toView(Comment comment, PostAuthorResponse author,
                                     CommentView.ReplyToUser replyToUser,
                                     int replyCount, List<CommentView> replies, String myVote) {
        int up = comment.getUpvoteCount() == null ? 0 : comment.getUpvoteCount();
        int down = comment.getDownvoteCount() == null ? 0 : comment.getDownvoteCount();
        return new CommentView(comment.getId(), comment.getContent(), author, comment.getCreatedAt(),
                replyToUser, replyCount, replies, up, down, up - down,
                myVote == null ? "NONE" : myVote);
    }

    private static String summary(String content) {
        return TextSnippets.of(content, TextSnippets.REPORT_SNIPPET_LENGTH);
    }
}
