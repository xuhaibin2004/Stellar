package com.stellarloft.moderation.api;

import java.util.List;

/**
 * 举报目标类型（八类）。用常量 + 校验而不是 enum：
 * 库里存字符串，DTO 校验要给出中文错误信息，enum 反序列化失败会被兜底成「请求体格式错误」。
 * 列宽 VARCHAR(16)：最长的 QUESTION_COMMENT 恰 16 字符（等于上限，不越界）。
 */
public final class ReportTargetType {

    public static final String POST = "POST";
    public static final String COMMENT = "COMMENT";
    public static final String QUESTION = "QUESTION";
    public static final String ANSWER = "ANSWER";
    public static final String USER = "USER";

    /** 私信轮次新增：只有会话双方能举报，且不能举报自己发的消息 */
    public static final String MESSAGE = "MESSAGE";

    /** 第十八轮新增：回答评论（两级评论都按一条独立目标举报） */
    public static final String ANSWER_COMMENT = "ANSWER_COMMENT";

    /** 第二十一轮新增：问题评论（宿主即问题本身，context_id 存问题 ID） */
    public static final String QUESTION_COMMENT = "QUESTION_COMMENT";

    public static final List<String> ALL = List.of(POST, COMMENT, QUESTION, ANSWER, USER, MESSAGE,
            ANSWER_COMMENT, QUESTION_COMMENT);

    private ReportTargetType() {
    }

    public static boolean isValid(String value) {
        // List.of(...) 是不可变集合，contains(null) 会抛 NPE，必须先行判空
        if (value == null) {
            return false;
        }
        return ALL.contains(value);
    }
}
