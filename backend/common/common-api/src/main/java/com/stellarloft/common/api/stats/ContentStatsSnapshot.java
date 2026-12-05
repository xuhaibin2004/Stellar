package com.stellarloft.common.api.stats;

import java.util.List;

/**
 * content 域统计快照（{@code GET /internal/statistics/content}）。
 *
 * <p>只读、无 PII：全部是计数，由治理域运营看板消费，
 * 替代其直查 {@code t_post} / {@code t_question} / {@code t_answer} / 三类评论 /
 * 两张浏览日表 / 四类投票 / 点赞 / 收藏（共 14 张外部表）。
 *
 * <p>趋势字段在调用方未传 {@code from} 时为空列表（不是 null），表示「本次不需要趋势」。
 *
 * @param totals     内容存量
 * @param qa         问答质量
 * @param engagement 互动
 * @param trend      按日趋势
 */
public record ContentStatsSnapshot(Totals totals, Qa qa, Engagement engagement, Trend trend) {

    /**
     * 内容存量。
     *
     * @param posts          已发布帖子数（{@code deleted = 0 AND status = 'PUBLISHED'}）
     * @param questions      已发布问题数
     * @param answers        已发布回答数
     * @param comments       三类评论之和（仅计父内容可见的行，与看板口径一致）
     * @param pendingReviews 待审数（帖子 + 问题 + 回答）
     */
    public record Totals(int posts, int questions, int answers, int comments, int pendingReviews) {
    }

    /**
     * 问答质量。
     *
     * @param total                 已发布问题数
     * @param answered              有回答的问题数
     * @param solved                已采纳的问题数
     * @param answerTotal           回答总数（用于平均每问回答数）
     * @param avgFirstAnswerMinutes 平均首答分钟；无已回答问题时为 {@code null}（null 语义贯通到前端「—」）
     */
    public record Qa(int total, int answered, int solved, int answerTotal, Integer avgFirstAnswerMinutes) {
    }

    /**
     * 互动全量与近 7 天。
     *
     * <p>投票四类 + 点赞 + 收藏的全量计数均排除父内容已删除 / 未发布的孤儿行；
     * {@code *Last7d} 按行为发生时间（{@code created_at}）过滤。
     *
     * @param answerVotes          回答投票
     * @param questionCommentVotes 问题评论投票
     * @param postCommentVotes     帖子评论投票
     * @param answerCommentVotes   回答评论投票
     * @param votesLast7d          近 7 天四类投票合计
     * @param likes                点赞全量
     * @param likesLast7d          近 7 天点赞
     * @param favorites            收藏全量
     * @param favoritesLast7d      近 7 天收藏
     */
    public record Engagement(int answerVotes, int questionCommentVotes, int postCommentVotes,
                             int answerCommentVotes, int votesLast7d,
                             int likes, int likesLast7d, int favorites, int favoritesLast7d) {
    }

    /**
     * 按日趋势（{@code from} 缺省时全部为空列表）。
     *
     * <p>口径与看板一致：帖子按 {@code published_at} 计，问题 / 回答按 {@code created_at} 计，
     * 浏览者含游客、活跃用户只算 {@code u:} 前缀。
     *
     * @param posts       每日新增帖子
     * @param questions   每日新增问题
     * @param answers     每日新增回答
     * @param comments    每日新增评论（三类合并）
     * @param visitors    每日浏览者（去重，含游客）
     * @param activeUsers 每日登录活跃用户（去重）
     * @param votes       每日投票（四类合并）
     */
    public record Trend(List<DailyCount> posts, List<DailyCount> questions, List<DailyCount> answers,
                        List<DailyCount> comments, List<DailyCount> visitors, List<DailyCount> activeUsers,
                        List<DailyCount> votes) {
    }
}
