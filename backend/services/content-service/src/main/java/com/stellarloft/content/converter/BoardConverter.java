package com.stellarloft.content.converter;

import com.stellarloft.content.entity.Board;
import com.stellarloft.content.vo.BoardRef;
import com.stellarloft.content.vo.BoardResponse;
import com.stellarloft.content.vo.PostListItemResponse;

/** Board 的 Entity ↔ VO 转换。 */
public final class BoardConverter {

    private BoardConverter() {
    }

    public static BoardRef toRef(Board board) {
        return new BoardRef(board.getId(), board.getSlug(), board.getName(), board.getIsActive());
    }

    public static PostListItemResponse.BoardBrief toBrief(Board board) {
        return new PostListItemResponse.BoardBrief(board.getId(), board.getSlug(), board.getName());
    }

    public static BoardResponse toResponse(Board board) {
        return new BoardResponse(board.getId(), board.getSlug(), board.getName(), board.getDescription(),
                board.getSortOrder(), board.getPostCount(), board.getQuestionCount(),
                board.getIsActive() != null && board.getIsActive() == 1);
    }
}
