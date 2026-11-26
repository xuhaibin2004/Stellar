package com.stellarloft.content.map;

import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;

/**
 * 内容作者可见性条件。
 *
 * <p>两套常量必须区分清楚，混用会直接抛 SQL 语法/列不存在错误：
 * <ul>
 *   <li>{@link #ACTIVE_AUTHOR}：不带表别名，用于 FROM 里没有别名的单表查询
 *       （{@code PostMapper}/{@code QuestionMapper#selectVisibleById}）与 Wrapper 条件；</li>
 *   <li>{@link #POST_AUTHOR}/{@link #QUESTION_AUTHOR}/{@link #ANSWER_AUTHOR}：带 {@code p}/{@code qn}/{@code a}
 *       别名，只能用于 FROM 里确实声明了该别名的联表查询（{@code AnswerMapper#selectVisibleById}）。</li>
 * </ul>
 *
 * <p>注意：{@code @Select} 注解值必须是编译期常量，所以这里只能是常量字段，不能是方法调用。
 */
public final class ContentVisibility {

    public static final String RESTRICTED_AUTHOR_STATUSES = "'BANNED','DISABLED'";

    /** 作者未被封禁/停用（无表别名） */
    public static final String ACTIVE_AUTHOR = "NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = author_id "
            + "AND u.status IN (" + RESTRICTED_AUTHOR_STATUSES + "))";

    /** 带表别名的版本：仅用于 FROM 里确实声明了 {@code p} / {@code qn} / {@code a} 别名的联表查询 */
    public static final String POST_AUTHOR = "NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = p.author_id "
            + "AND u.status IN (" + RESTRICTED_AUTHOR_STATUSES + "))";
    public static final String QUESTION_AUTHOR = "NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = qn.author_id "
            + "AND u.status IN (" + RESTRICTED_AUTHOR_STATUSES + "))";
    public static final String ANSWER_AUTHOR = "NOT EXISTS (SELECT 1 FROM t_user u WHERE u.id = a.author_id "
            + "AND u.status IN (" + RESTRICTED_AUTHOR_STATUSES + "))";

    private ContentVisibility() {
    }

    public static String postAuthor() {
        return ACTIVE_AUTHOR;
    }

    public static String questionAuthor() {
        return ACTIVE_AUTHOR;
    }

    /**
     * 把「作者未被封禁」条件应用到评论查询。
     *
     * <p>与帖子/问题/回答详情同口径：他人看不到被封禁作者的评论，作者本人仍能看到自己的
     * （避免本人视角里评论凭空消失）。{@code viewerId} 为空（游客）时只保留前者。
     */
    public static <T, R, E extends AbstractWrapper<T, R, E>> void applyCommentAuthorVisible(
            AbstractWrapper<T, R, E> wrapper, Long viewerId) {
        if (viewerId == null) {
            wrapper.apply(ACTIVE_AUTHOR);
            return;
        }
        wrapper.apply("(" + ACTIVE_AUTHOR + " OR author_id = {0})", viewerId);
    }
}
