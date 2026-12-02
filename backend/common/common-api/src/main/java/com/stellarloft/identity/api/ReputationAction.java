package com.stellarloft.identity.api;

/**
 * 声望动作（名义值 + 明细文案 + 默认目标类型）。
 *
 * <p>名义 delta 是「未受 0 下限截断前」的变更值；实际写入账本的是
 * {@code UserService.adjustReputation} 按 0 下限截断后的实际值（applied）。
 * {@link #POST_INTERACTIONS_REVOKED} 的名义值为 0——它的实际值由调用方按
 * {@code -(2 × like_count + 3 × favorite_count)} 计算后传入。
 *
 * <p>默认目标类型：{@code POST_*} → POST；{@code QUESTION_ANSWERED / QUESTION_ANSWER_RETRACTED / ANSWER_*} → ANSWER；
 * {@code CONTENT_*} 由调用方传 POST / QUESTION / ANSWER；{@code POST_INTERACTIONS_REVOKED} → POST；
 * {@code ADMIN_ADJUST} → USER（管理员人工调分，实际 delta 由调用方显式传入）。
 */
public enum ReputationAction {

    POST_LIKED(2, "帖子被点赞", "POST"),
    POST_LIKE_CANCELED(-2, "取消点赞", "POST"),
    POST_FAVORITED(3, "帖子被收藏", "POST"),
    POST_FAVORITE_CANCELED(-3, "取消收藏", "POST"),
    QUESTION_ANSWERED(1, "问题被回答", "ANSWER"),
    QUESTION_ANSWER_RETRACTED(-1, "回答撤下", "ANSWER"),
    ANSWER_ACCEPTED(15, "回答被采纳", "ANSWER"),
    ANSWER_ACCEPT_CANCELED(-15, "采纳被取消", "ANSWER"),
    ANSWER_UPVOTED(2, "回答被赞同", "ANSWER"),
    ANSWER_UPVOTE_CANCELED(-2, "取消赞同回答", "ANSWER"),
    ANSWER_INTERACTIONS_REVOKED(0, "回答互动失效", "ANSWER"),
    CONTENT_HIDDEN(-5, "内容被隐藏", null),
    CONTENT_RESTORED(5, "内容被恢复", null),
    CONTENT_DELETED(-5, "内容被删除", null),
    POST_INTERACTIONS_REVOKED(0, "帖子互动失效", "POST"),
    /**
     * 管理员人工调分：名义值为 0 表示「实际值由调用方显式传入」——与
     * {@link #POST_INTERACTIONS_REVOKED} 同语义，不走 {@code nominalDelta()} 通道，
     * 而由 {@code UserServiceImpl.adjustReputationByAdmin} 按请求 delta 与 0 下限截断计算。
     * 操作人 {@code operator_id} 与 {@code reason} 只写入 {@code t_reputation_log}（仅后台审计可见），
     * 公开明细接口严禁返回操作人。
     */
    ADMIN_ADJUST(0, "管理员调整声望", "USER");

    private final int nominalDelta;
    private final String label;
    private final String defaultTargetType;

    ReputationAction(int nominalDelta, String label, String defaultTargetType) {
        this.nominalDelta = nominalDelta;
        this.label = label;
        this.defaultTargetType = defaultTargetType;
    }

    /** 名义变更值（{@link #POST_INTERACTIONS_REVOKED} 为 0，实际值由调用方计算） */
    public int nominalDelta() {
        return nominalDelta;
    }

    /** 明细页直接展示的中文文案 */
    public String label() {
        return label;
    }

    /** 默认目标类型；CONTENT_* 为 {@code null}（由调用方传入） */
    public String defaultTargetType() {
        return defaultTargetType;
    }

    /** 按枚举名取明细文案；未知动作（历史数据）原样返回枚举名，不抛错 */
    public static String labelOf(String action) {
        try {
            return ReputationAction.valueOf(action).label();
        } catch (IllegalArgumentException e) {
            return action;
        }
    }
}
