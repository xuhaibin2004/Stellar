package com.stellarloft.content.vo;

import com.stellarloft.content.entity.Post;

/**
 * 帖子状态常量（契约层）。
 *
 * <p>取值与 {@code Post.STATUS_*} 逐字一致；实体字段保留同名常量并委托到本类，
 * 供同候选内不持有实体的模块（如 recommendation 只判断「是否已发布」）使用。
 */
public final class PostStatus {

    public static final String DRAFT = "DRAFT";
    public static final String PUBLISHED = "PUBLISHED";
    public static final String PENDING = "PENDING";
    public static final String REJECTED = "REJECTED";
    public static final String HIDDEN = "HIDDEN";
    public static final String DELETED = "DELETED";

    private PostStatus() {
    }
}
