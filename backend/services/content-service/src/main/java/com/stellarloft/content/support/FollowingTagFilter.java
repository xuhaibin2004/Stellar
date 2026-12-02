package com.stellarloft.content.support;

/**
 * 「只看我关注的标签」过滤条件的 SQL 片段生成器（标签关注轮次 V52 新增）。
 *
 * <p>帖子列表与问题列表共用同一套语义，所以抽到一处，避免两处 {@code EXISTS} 写法漂移：
 * <pre>
 * EXISTS (SELECT 1 FROM t_post_tag ft WHERE ft.post_id = t_post.id AND ft.tag_id IN ({0},{1},...))
 * </pre>
 *
 * <p><b>安全边界（必须遵守）</b>：
 * <ul>
 *   <li>{@code relationTable} / {@code foreignKeyColumn} / {@code contentTable} 只能是本类的调用方写死的
 *       编译期常量，<b>绝不接受任何用户输入</b>——它们走的是 SQL 文本拼接；</li>
 *   <li>标签 ID 一个都不拼进 SQL，全部交给 MyBatis-Plus 的 {@code {0}} / {@code {1}} 占位符，
 *       最终以 {@code ?} 预编译参数绑定。所以这里只生成「有几个占位符」，不生成值。</li>
 * </ul>
 *
 * <p>为什么不直接把 ID 拼进 {@code IN}：关注上限虽然是 100，但拼字符串会绕过预编译，
 * 且与项目里「禁止 {@code ${}} 拼接」的既有约定冲突（{@code SearchMapper} 系列测试就在守这条）。
 */
public final class FollowingTagFilter {

    private FollowingTagFilter() {
    }

    /**
     * 生成 {@code {0},{1},...} 形式的占位符序列。
     *
     * @param count 标签数量，必须为正（0 个标签的场景由调用方提前返回空页，不该走到这里）
     */
    public static String placeholders(int count) {
        if (count <= 0) {
            throw new IllegalArgumentException("占位符数量必须为正数");
        }
        StringBuilder sql = new StringBuilder(count * 4);
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                sql.append(',');
            }
            sql.append('{').append(i).append('}');
        }
        return sql.toString();
    }

    /**
     * 组装「内容关联了任一给定标签」的 {@code EXISTS} 条件。
     *
     * @param relationTable     关联表名（编译期常量，如 {@code t_post_tag}）
     * @param foreignKeyColumn  关联表里指向内容的列（编译期常量，如 {@code post_id}）
     * @param contentTable      内容表名（编译期常量，如 {@code t_post}；用于引用 {@code <table>.id}）
     * @param tagCount          标签数量（决定生成几个占位符）
     */
    public static String exists(String relationTable, String foreignKeyColumn, String contentTable, int tagCount) {
        return "EXISTS (SELECT 1 FROM " + relationTable + " ft WHERE ft." + foreignKeyColumn + " = "
                + contentTable + ".id AND ft.tag_id IN (" + placeholders(tagCount) + "))";
    }
}
