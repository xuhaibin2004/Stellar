package com.stellarloft.governance.domain.service;

import com.stellarloft.moderation.api.ModerationAction;
import com.stellarloft.moderation.api.ReportTargetType;

import java.util.List;

/**
 * 申诉类型（t_appeal.appeal_type）与它的四张白名单表。
 *
 * <p>用常量 + 静态方法而不是 enum：库里存字符串，Controller 层白名单校验要给出中文错误信息，
 * enum 反序列化失败会被兜底成「请求体格式错误」。
 *
 * <p>四张表的权威来源是规格书 §1.2 的「申诉类型 × 目标类型」矩阵，逐行对齐：
 * <table border="1">
 *   <caption>类型矩阵</caption>
 *   <tr><th>appealType</th><th>允许 targetType</th><th>原始态</th><th>仅 ADMIN</th><th>originActions</th></tr>
 *   <tr><td>USER_BAN</td><td>USER</td><td>BANNED</td><td>是</td><td>USER_BAN</td></tr>
 *   <tr><td>USER_MUTE</td><td>USER</td><td>MUTED（mutedUntil &gt; now）</td><td>否</td><td>USER_MUTE</td></tr>
 *   <tr><td>CONTENT_HIDE</td><td>POST/QUESTION/ANSWER</td><td>HIDDEN</td><td>否</td><td>TYPE_HIDE</td></tr>
 *   <tr><td>CONTENT_REJECT</td><td>POST/QUESTION/ANSWER</td><td>REJECTED</td><td>否</td><td>TYPE_REJECT</td></tr>
 *   <tr><td>CONTENT_DELETE</td><td>POST/QUESTION/ANSWER/COMMENT/ANSWER_COMMENT/QUESTION_COMMENT</td>
 *       <td>无（已删）</td><td>否</td><td>TYPE_DELETE</td></tr>
 * </table>
 */
public final class AppealType {

    /** 账号封禁申诉：唯一允许无登录态提交、且仅 ADMIN 可审理的类型 */
    public static final String USER_BAN = "USER_BAN";

    /** 账号禁言申诉：登录态提交，需要 mutedUntil &gt; now */
    public static final String USER_MUTE = "USER_MUTE";

    /** 内容被隐藏申诉：需要 adminRef.status == HIDDEN */
    public static final String CONTENT_HIDE = "CONTENT_HIDE";

    /** 内容被驳回（先审后发）申诉：需要 adminRef.status == REJECTED */
    public static final String CONTENT_REJECT = "CONTENT_REJECT";

    /** 内容被删除申诉：逻辑删除后不可读，靠治理删除日志强校验归属 */
    public static final String CONTENT_DELETE = "CONTENT_DELETE";

    public static final List<String> ALL = List.of(USER_BAN, USER_MUTE, CONTENT_HIDE, CONTENT_REJECT,
            CONTENT_DELETE);

    /** 内容类申诉允许的目标类型（隐藏 / 驳回共用） */
    private static final List<String> REVIEWABLE_CONTENT_TYPES = List.of(ReportTargetType.POST,
            ReportTargetType.QUESTION, ReportTargetType.ANSWER);

    /** 删除类申诉允许的目标类型（多出三类评论） */
    private static final List<String> DELETABLE_CONTENT_TYPES = List.of(ReportTargetType.POST,
            ReportTargetType.QUESTION, ReportTargetType.ANSWER, ReportTargetType.COMMENT,
            ReportTargetType.ANSWER_COMMENT, ReportTargetType.QUESTION_COMMENT);

    private AppealType() {
    }

    public static boolean isValid(String value) {
        // List.of(...) 是不可变集合，contains(null) 会抛 NPE，必须先行判空
        return value != null && ALL.contains(value);
    }

    /**
     * 该申诉类型允许的目标类型白名单；未知类型返回空 List（调用方按「不合法」处理）。
     *
     * <p>注意 {@code USER_BAN} 与 {@code USER_MUTE} 都只允许 {@code USER}：账号类申诉的
     * {@code target_id} 固定等于 {@code applicant_id}。
     */
    public static List<String> targetTypesOf(String appealType) {
        if (appealType == null) {
            return List.of();
        }
        return switch (appealType) {
            case USER_BAN, USER_MUTE -> List.of(ReportTargetType.USER);
            case CONTENT_HIDE, CONTENT_REJECT -> REVIEWABLE_CONTENT_TYPES;
            case CONTENT_DELETE -> DELETABLE_CONTENT_TYPES;
            default -> List.of();
        };
    }

    /** 目标类型是否属于该申诉类型的白名单 */
    public static boolean allowsTargetType(String appealType, String targetType) {
        return targetType != null && targetTypesOf(appealType).contains(targetType);
    }

    /** 仅 ADMIN 可审理的类型：封禁涉及账号生死，版主无权解封 */
    public static boolean adminOnly(String appealType) {
        return USER_BAN.equals(appealType);
    }

    /**
     * 该申诉类型 + 目标类型对应的「原治理动作」集合，用于查 {@code t_moderation_log} 取 origin 快照，
     * 以及 {@code CONTENT_DELETE} 的归属强校验。
     *
     * <p>动作名遵循 {@code 目标类型_动作} 命名规则（见 {@link ModerationAction}），
     * 因此 {@code POST} + {@code CONTENT_HIDE} 直接拼出 {@code POST_HIDE}。
     * 未知组合返回空 List（{@code IN (...)} 为空会让 SQL 语法错误，调用方必须先判空）。
     */
    public static List<String> originActionsOf(String appealType, String targetType) {
        if (!allowsTargetType(appealType, targetType)) {
            return List.of();
        }
        return switch (appealType) {
            case USER_BAN -> List.of(ModerationAction.USER_BAN);
            case USER_MUTE -> List.of(ModerationAction.USER_MUTE);
            case CONTENT_HIDE -> List.of(targetType + "_HIDE");
            case CONTENT_REJECT -> List.of(targetType + "_REJECT");
            case CONTENT_DELETE -> List.of(targetType + "_DELETE");
            default -> List.of();
        };
    }

    /**
     * 内容类申诉要求目标当前处于的「原始治理态」；账号类与删除类返回 {@code null}
     * （账号态由 {@code punishmentStatus} 判定，删除类目标已不可读）。
     */
    public static String requiredTargetStatus(String appealType) {
        if (CONTENT_HIDE.equals(appealType)) {
            return "HIDDEN";
        }
        if (CONTENT_REJECT.equals(appealType)) {
            return "REJECTED";
        }
        return null;
    }

    /** 账号类申诉（target_type=USER）——快照与 origin 解析走另一条分支 */
    public static boolean isAccountType(String appealType) {
        return USER_BAN.equals(appealType) || USER_MUTE.equals(appealType);
    }

    /** 中文展示名（通知文案 / 审计 detail 用） */
    public static String labelOf(String appealType) {
        if (appealType == null) {
            return "未知";
        }
        return switch (appealType) {
            case USER_BAN -> "账号封禁";
            case USER_MUTE -> "账号禁言";
            case CONTENT_HIDE -> "内容隐藏";
            case CONTENT_REJECT -> "内容驳回";
            case CONTENT_DELETE -> "内容删除";
            default -> "未知";
        };
    }
}
