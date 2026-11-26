package com.stellarloft.content.domain.vo;

/**
 * 投票方向。
 *
 * <p>取代改造前散落在 5 个 App 类里的 {@code VOTE_UP} / {@code VOTE_DOWN} / {@code VOTE_NONE}
 * 字符串常量——它们字面值相同却互不引用，改一处口径要满仓库搜字符串。
 *
 * <p>{@link #NONE} 表示「没有票」，是撤票后的状态，不是数据库里的值：
 * {@code t_answer_vote} 只有 1 / -1，无票即无行（物理删除，无逻辑删除列）。
 */
public enum VoteDirection {

    /** 赞同 */
    UP,

    /** 反对 */
    DOWN,

    /** 无票（撤票后的状态） */
    NONE;

    /**
     * 对外序列化口径：{@code UP} / {@code DOWN} / {@code NONE}。
     *
     * <p>单独给出方法而不是直接 {@code name()}：这三个字符串是前端契约，
     * 枚举常量可以重命名，线上字段不行。改这里等于改 API，必须有测试拦。
     */
    public String wireValue() {
        return name();
    }
}
