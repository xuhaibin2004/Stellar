package com.stellarloft.identity.api;

import com.stellarloft.content.api.QuotaType;

/**
 * 声望等级（L1–L6）。
 *
 * <p>放置位置：等级与「每日创作配额上限」是 identity 的领域数据，故在 {@code user.api} 作为契约暴露；
 * 配额判定 {@code content.quota.QuotaPolicy} 与各内容模块只依赖本类型与 {@link QuotaType}，
 * 不再依赖 user 的内部实现。
 *
 * <p>等级<b>不落库</b>：由 {@link #of(int)} 按当前声望在读取时计算，避免冗余列漂移。
 * 等级只影响「每日创作配额」（发帖 / 提问 / 回答 / 评论），不影响阅读、互动、上传。
 */
public enum ReputationLevel {

    L1(1, "初来乍到", 0, 3, 3, 5, 20),
    L2(2, "见习成员", 50, 5, 5, 10, 40),
    L3(3, "正式成员", 200, 10, 10, 20, 60),
    L4(4, "资深成员", 500, 15, 15, 30, 80),
    L5(5, "技术专家", 1200, 20, 20, 40, 100),
    L6(6, "社区元老", 3000, 30, 30, 60, 150);

    private final int level;
    private final String name;
    private final int minReputation;
    private final int dailyPosts;
    private final int dailyQuestions;
    private final int dailyAnswers;
    private final int dailyComments;

    ReputationLevel(int level, String name, int minReputation,
                    int dailyPosts, int dailyQuestions, int dailyAnswers, int dailyComments) {
        this.level = level;
        this.name = name;
        this.minReputation = minReputation;
        this.dailyPosts = dailyPosts;
        this.dailyQuestions = dailyQuestions;
        this.dailyAnswers = dailyAnswers;
        this.dailyComments = dailyComments;
    }

    public int level() {
        return level;
    }

    /** 等级展示名（如「正式成员」）。不能叫 name()：Enum.name() 是 final */
    public String label() {
        return name;
    }

    /** 本档最低声望门槛 */
    public int minReputation() {
        return minReputation;
    }

    /**
     * 下一档门槛；最高档（L6）返回 {@code null}（前端显示「已达最高等级」、进度条满格）。
     */
    public Integer nextMinReputation() {
        if (this == L6) {
            return null;
        }
        return values()[ordinal() + 1].minReputation;
    }

    /** 本等级对某类创作的每日上限 */
    public int limitOf(QuotaType type) {
        return switch (type) {
            case POST -> dailyPosts;
            case QUESTION -> dailyQuestions;
            case ANSWER -> dailyAnswers;
            case COMMENT -> dailyComments;
        };
    }

    /**
     * 取「minReputation &lt;= reputation」的最高档；负声望按 0 处理（恒为 L1，理论上不会出现负值）。
     */
    public static ReputationLevel of(int reputation) {
        int safe = Math.max(reputation, 0);
        ReputationLevel result = L1;
        for (ReputationLevel level : values()) {
            if (level.minReputation <= safe) {
                result = level;
            } else {
                break;
            }
        }
        return result;
    }
}
