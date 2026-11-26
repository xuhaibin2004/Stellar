package com.stellarloft.content.converter;

import com.stellarloft.content.entity.Post;
import com.stellarloft.content.vo.PostAuthorResponse;
import com.stellarloft.content.vo.PostDetailResponse;
import com.stellarloft.content.vo.PostListItemResponse;
import com.stellarloft.content.vo.PostRef;

import java.util.List;

/** Post 的 Entity ↔ VO 转换。 */
public final class PostConverter {

    private PostConverter() {
    }

    public static PostRef toRef(Post post) {
        return new PostRef(post.getId(), post.getAuthorId(), post.getTitle(),
                post.getIsLocked() != null && post.getIsLocked() == 1);
    }

    public static PostListItemResponse toListItem(Post post, PostListItemResponse.BoardBrief board,
                                                  List<PostListItemResponse.TagBrief> tags,
                                                  PostAuthorResponse author) {
        return new PostListItemResponse(post.getId(), post.getTitle(), post.getSummary(), post.getStatus(),
                board, tags, author, post.getViewCount(), post.getLikeCount(), post.getCommentCount(),
                post.getFavoriteCount(), flag(post.getIsPinned()), flag(post.getIsFeatured()),
                post.getPublishedAt(), post.getCreatedAt(), flag(post.getIsLocked()));
    }

    public static PostDetailResponse toDetail(Post post, PostListItemResponse.BoardBrief board,
                                              List<PostListItemResponse.TagBrief> tags,
                                              PostAuthorResponse author) {
        return new PostDetailResponse(post.getId(), post.getTitle(), post.getSummary(), post.getStatus(),
                board, tags, author, post.getViewCount(), post.getLikeCount(), post.getCommentCount(),
                post.getFavoriteCount(), flag(post.getIsPinned()), flag(post.getIsFeatured()),
                post.getPublishedAt(), post.getCreatedAt(), post.getContentMd(),
                post.getUpdatedAt(), post.getLastEditedAt(), flag(post.getIsLocked()),
                post.getReviewNote());
    }

    private static Boolean flag(Integer value) {
        return value != null && value == 1;
    }
}
