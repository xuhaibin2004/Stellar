package com.stellarloft.moderation.api;

import java.util.List;
import java.util.Locale;

/**
 * 动态敏感词词库的跨服务常量（零框架依赖）。
 *
 * <p><b>为什么这些字面值必须集中在这里</b>：词条的分类与匹配模式同时出现在三处——
 * 治理服务的入库校验、消费端快照反序列化、后台列表筛选。三处各写一份字符串，
 * 迟早会出现 {@code "Whole_Word"} 这种既不算合法值又没被拒绝的脏数据。
 *
 * <p><b>与 common-core 的关系</b>：{@code common-api} 不能依赖 {@code common-core}
 * 的 {@code MatchMode} 枚举（契约层要保持只有 JDK 依赖），因此这里用字符串常量，
 * 字面值与 {@code MatchMode#name()} 必须逐字一致。两侧各有一条测试盯着这个约定
 * （{@code SensitiveWordConstantsTest} 与 {@code MatchMode} 的用例）。
 */
public final class SensitiveWordConstants {

    /**
     * Redis Pub/Sub 频道：词库变更后只广播版本号信号。
     *
     * <p>频道里<b>绝不携带词条</b>——Redis 的订阅者、慢查询日志、监控探针都能看到消息体，
     * 而「敏感词不外泄」是硬红线。消费端收到信号后自己回源拉快照。
     */
    public static final String REDIS_SYNC_CHANNEL = "stellar:sensitive-words:reload";

    // ===== 内部快照端点（阶段四：三个消费端 Feign 与服务端映射共用一份字面值） =====

    /**
     * 词库快照内部 RPC 的路径前缀。
     *
     * <p><b>为什么放进契约模块</b>：这条路径同时出现在四处——治理服务的
     * {@code @RequestMapping}、以及 {@code content} / {@code notification} / {@code identity}
     * 三个 {@code @FeignClient} 的 {@code path}。各写一份字符串时，任何一次改名都只会在
     * <b>联调时</b>暴露成 404，而单模块测试永远是绿的。集中成常量后，服务端映射与三个客户端
     * 由编译器绑定。
     *
     * <p>注意：只抽「路径前缀」与「查询参数名」，不抽 {@code @FeignClient(name=...)} 的
     * 服务名——那是各服务注册中心里的名字，属于部署事实而非代码契约。
     */
    public static final String SNAPSHOT_PATH = "/internal/sensitive-words";

    /** 快照查询参数名：调用方本地版本号，{@code -1} 表示强制要全量 */
    public static final String SNAPSHOT_AFTER_VERSION_PARAM = "afterVersion";

    // ===== 分类（t_sensitive_word.category，VARCHAR(24)） =====

    public static final String CATEGORY_ABUSE = "ABUSE";
    public static final String CATEGORY_PORNOGRAPHY = "PORNOGRAPHY";
    public static final String CATEGORY_ILLEGAL = "ILLEGAL";
    public static final String CATEGORY_ADVERTISEMENT = "ADVERTISEMENT";
    public static final String CATEGORY_SPAM = "SPAM";
    public static final String CATEGORY_OTHER = "OTHER";

    /** 分类全集（后台筛选的 {@code ALL} 由调用方单独处理，不在此列） */
    public static final List<String> CATEGORIES = List.of(
            CATEGORY_ABUSE, CATEGORY_PORNOGRAPHY, CATEGORY_ILLEGAL,
            CATEGORY_ADVERTISEMENT, CATEGORY_SPAM, CATEGORY_OTHER);

    // ===== 匹配模式（t_sensitive_word.match_mode，VARCHAR(16)） =====

    /** 子串包含（默认，从严） */
    public static final String MATCH_MODE_CONTAINS = "CONTAINS";

    /** ASCII 整词边界匹配（短英文违禁词专用，防误杀 Java / Class 等技术词） */
    public static final String MATCH_MODE_WHOLE_WORD = "WHOLE_WORD";

    public static final List<String> MATCH_MODES = List.of(MATCH_MODE_CONTAINS, MATCH_MODE_WHOLE_WORD);

    // ===== 输入长度与批量上限（与 DDL / 接口契约一一对应） =====

    /** 词条列宽：{@code t_sensitive_word.word} / {@code normalized_word} 均为 VARCHAR(64) */
    public static final int MAX_WORD_LENGTH = 64;

    /** 备注列宽：{@code t_sensitive_word.remark} 为 VARCHAR(200) */
    public static final int MAX_REMARK_LENGTH = 200;

    /** 单次批量导入的词条数上限 */
    public static final int MAX_BATCH_IMPORT = 500;

    /** 单次批量启停的 ID 数上限 */
    public static final int MAX_BATCH_STATUS = 200;

    private SensitiveWordConstants() {
    }

    /** 分类是否合法（大小写不敏感，入库前应先经 {@link #canonicalCategory(String)} 归一） */
    public static boolean isValidCategory(String value) {
        return canonicalCategory(value) != null;
    }

    /** 匹配模式是否合法（大小写不敏感） */
    public static boolean isValidMatchMode(String value) {
        return canonicalMatchMode(value) != null;
    }

    /**
     * 归一化分类：{@code trim} + 大写，非法值返回 {@code null}。
     *
     * <p>入库必须写归一化后的值：列是 {@code VARCHAR(24)} 且查询按 {@code = 'ABUSE'} 匹配，
     * 存进 {@code 'abuse'} 的行在后台分类筛选里会凭空消失。
     */
    public static String canonicalCategory(String value) {
        return canonical(value, CATEGORIES);
    }

    /** 归一化匹配模式：{@code trim} + 大写，非法值返回 {@code null} */
    public static String canonicalMatchMode(String value) {
        return canonical(value, MATCH_MODES);
    }

    private static String canonical(String value, List<String> allowed) {
        if (value == null) {
            return null;
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        return allowed.contains(normalized) ? normalized : null;
    }
}
