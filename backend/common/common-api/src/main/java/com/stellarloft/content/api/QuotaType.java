package com.stellarloft.content.api;

/**
 * 受每日创作配额约束的内容类型（发帖 / 提问 / 回答 / 评论）。
 *
 * <p>配额只限制这四类创作，不影响阅读、点赞收藏、上传。名词与量词用于配额超限文案。
 */
public enum QuotaType {

    POST("发帖", "篇"),
    QUESTION("提问", "次"),
    ANSWER("回答", "个"),
    COMMENT("评论", "条");

    private final String noun;
    private final String unit;

    QuotaType(String noun, String unit) {
        this.noun = noun;
        this.unit = unit;
    }

    /** 文案里的动作名词，如「发帖」 */
    public String noun() {
        return noun;
    }

    /** 文案里的量词，如「篇」 */
    public String unit() {
        return unit;
    }
}
