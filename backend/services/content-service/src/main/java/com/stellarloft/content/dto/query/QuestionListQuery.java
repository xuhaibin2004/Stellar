package com.stellarloft.content.dto.query;

/**
 * 问题列表查询参数（Controller 组装后传给 Service）。
 *
 * <p>问题列表的过滤维度比帖子多（回答状态、解决状态、关注流），
 * 用 record 承载比 10 个位置参数更不容易传错；它不是对外 DTO，不出现在 Swagger 请求体里。
 *
 * @param answered  true 只看有回答、false 只看未回答、null 不筛选
 * @param solved    true 只看已解决、false 只看未解决、null 不筛选
 * @param following true 只看关注的人（需登录，viewerId 必须非空）
 * @param viewerId  当前登录用户 ID（游客为 null）
 */
public record QuestionListQuery(
        int page,
        int pageSize,
        Long boardId,
        Long tagId,
        Long authorId,
        String keyword,
        String sort,
        Boolean answered,
        Boolean solved,
        boolean following,
        Long viewerId
) {
}