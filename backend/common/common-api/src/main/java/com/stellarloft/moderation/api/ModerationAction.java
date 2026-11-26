package com.stellarloft.moderation.api;

import java.util.List;

/**
 * 治理动作常量（写入 t_moderation_log.action）。
 *
 * <p>命名规则：{@code 目标类型_动作}，因此 targetType 可由第一个下划线前的前缀直接推出。
 * 后台日志筛选按「类别」聚合：REPORT（举报处理）/ CONTENT（内容处置）/ USER（用户处罚），
 * 也接受单个精确动作名。
 */
public final class ModerationAction {

    public static final String REPORT_RESOLVE = "REPORT_RESOLVE";

    public static final String POST_PIN = "POST_PIN";
    public static final String POST_UNPIN = "POST_UNPIN";
    public static final String POST_FEATURE = "POST_FEATURE";
    public static final String POST_UNFEATURE = "POST_UNFEATURE";
    public static final String POST_HIDE = "POST_HIDE";
    public static final String POST_UNHIDE = "POST_UNHIDE";
    public static final String POST_LOCK = "POST_LOCK";
    public static final String POST_UNLOCK = "POST_UNLOCK";
    public static final String POST_DELETE = "POST_DELETE";

    public static final String QUESTION_PIN = "QUESTION_PIN";
    public static final String QUESTION_UNPIN = "QUESTION_UNPIN";
    public static final String QUESTION_FEATURE = "QUESTION_FEATURE";
    public static final String QUESTION_UNFEATURE = "QUESTION_UNFEATURE";
    public static final String QUESTION_HIDE = "QUESTION_HIDE";
    public static final String QUESTION_UNHIDE = "QUESTION_UNHIDE";
    public static final String QUESTION_LOCK = "QUESTION_LOCK";
    public static final String QUESTION_UNLOCK = "QUESTION_UNLOCK";
    public static final String QUESTION_DELETE = "QUESTION_DELETE";

    public static final String ANSWER_HIDE = "ANSWER_HIDE";
    public static final String ANSWER_UNHIDE = "ANSWER_UNHIDE";
    public static final String ANSWER_DELETE = "ANSWER_DELETE";

    public static final String COMMENT_DELETE = "COMMENT_DELETE";

    /** 第十八轮新增：管理员删除回答评论（与作者删除同口径：级联删回复 + 扣减计数） */
    public static final String ANSWER_COMMENT_DELETE = "ANSWER_COMMENT_DELETE";

    /** 第二十一轮新增：管理员删除问题评论（与作者删除同口径：级联删回复 + 扣减计数） */
    public static final String QUESTION_COMMENT_DELETE = "QUESTION_COMMENT_DELETE";

    public static final String USER_BAN = "USER_BAN";
    public static final String USER_UNBAN = "USER_UNBAN";
    public static final String USER_MUTE = "USER_MUTE";
    public static final String USER_UNMUTE = "USER_UNMUTE";

    /**
     * 到期自动解封 / 自动解禁：由 identity 的 {@code UserPunishmentExpiryJob} 写入。
     *
     * <p>与 {@link #USER_UNBAN} / {@link #USER_UNMUTE} 分开命名，是为了让后台能区分
     * 「管理员手动解除」与「系统按到期时间自动解除」——两者的责任归属完全不同。
     * 操作人固定为系统约定 ID {@code 0}（见 {@code ModerationLogConverter}）。
     */
    public static final String USER_AUTO_UNBAN = "USER_AUTO_UNBAN";
    public static final String USER_AUTO_UNMUTE = "USER_AUTO_UNMUTE";

    // ===== 管理员账号安全轮次新增：账号安全管理动作（target_type=USER） =====
    public static final String USER_2FA_RESET = "USER_2FA_RESET";
    public static final String USER_FORCE_LOGOUT = "USER_FORCE_LOGOUT";
    public static final String USER_2FA_REQUIRED = "USER_2FA_REQUIRED";
    public static final String USER_2FA_UNREQUIRED = "USER_2FA_UNREQUIRED";

    // ===== 审核运营轮次新增：先审后发 =====
    public static final String POST_APPROVE = "POST_APPROVE";
    public static final String POST_REJECT = "POST_REJECT";
    public static final String QUESTION_APPROVE = "QUESTION_APPROVE";
    public static final String QUESTION_REJECT = "QUESTION_REJECT";
    public static final String ANSWER_APPROVE = "ANSWER_APPROVE";
    public static final String ANSWER_REJECT = "ANSWER_REJECT";

    // ===== 审核运营轮次新增：公告 =====
    public static final String ANNOUNCEMENT_CREATE = "ANNOUNCEMENT_CREATE";
    public static final String ANNOUNCEMENT_UPDATE = "ANNOUNCEMENT_UPDATE";
    public static final String ANNOUNCEMENT_PUBLISH = "ANNOUNCEMENT_PUBLISH";
    public static final String ANNOUNCEMENT_ARCHIVE = "ANNOUNCEMENT_ARCHIVE";
    public static final String ANNOUNCEMENT_DELETE = "ANNOUNCEMENT_DELETE";

    // ===== 审核运营轮次新增：板块 / 标签管理 =====
    public static final String BOARD_CREATE = "BOARD_CREATE";
    public static final String BOARD_UPDATE = "BOARD_UPDATE";
    public static final String BOARD_ACTIVATE = "BOARD_ACTIVATE";
    public static final String BOARD_DEACTIVATE = "BOARD_DEACTIVATE";
    public static final String TAG_RENAME = "TAG_RENAME";
    public static final String TAG_MERGE = "TAG_MERGE";
    public static final String TAG_DELETE = "TAG_DELETE";

    // ===== 私信轮次新增：管理员删除违规私信（软删，target_type=MESSAGE） =====
    public static final String MESSAGE_DELETE = "MESSAGE_DELETE";

    /** 内容处置类（帖子 / 问题 / 回答 / 评论；审核运营轮次起含审核通过/驳回动作；私信轮次起含 MESSAGE_DELETE） */
    public static final List<String> CONTENT_ACTIONS = List.of(
            POST_PIN, POST_UNPIN, POST_FEATURE, POST_UNFEATURE, POST_HIDE, POST_UNHIDE,
            POST_LOCK, POST_UNLOCK, POST_DELETE,
            QUESTION_PIN, QUESTION_UNPIN, QUESTION_FEATURE, QUESTION_UNFEATURE, QUESTION_HIDE,
            QUESTION_UNHIDE, QUESTION_LOCK, QUESTION_UNLOCK, QUESTION_DELETE,
            ANSWER_HIDE, ANSWER_UNHIDE, ANSWER_DELETE, COMMENT_DELETE, ANSWER_COMMENT_DELETE,
            QUESTION_COMMENT_DELETE,
            POST_APPROVE, POST_REJECT, QUESTION_APPROVE, QUESTION_REJECT, ANSWER_APPROVE, ANSWER_REJECT,
            MESSAGE_DELETE);

    /** 用户处罚 + 账号安全管理类（管理员账号安全轮次起含 USER_2FA_* / USER_FORCE_LOGOUT；到期自动解除轮次起含 USER_AUTO_*） */
    public static final List<String> USER_ACTIONS = List.of(USER_BAN, USER_UNBAN, USER_MUTE, USER_UNMUTE,
            USER_AUTO_UNBAN, USER_AUTO_UNMUTE,
            USER_2FA_RESET, USER_FORCE_LOGOUT, USER_2FA_REQUIRED, USER_2FA_UNREQUIRED);

    /** 公告管理类（仅 ADMIN） */
    public static final List<String> ANNOUNCEMENT_ACTIONS = List.of(
            ANNOUNCEMENT_CREATE, ANNOUNCEMENT_UPDATE, ANNOUNCEMENT_PUBLISH, ANNOUNCEMENT_ARCHIVE,
            ANNOUNCEMENT_DELETE);

    /** 板块 / 标签管理类（分类学运营，仅 ADMIN） */
    public static final List<String> TAXONOMY_ACTIONS = List.of(
            BOARD_CREATE, BOARD_UPDATE, BOARD_ACTIVATE, BOARD_DEACTIVATE,
            TAG_RENAME, TAG_MERGE, TAG_DELETE);

    private ModerationAction() {
    }

    /**
     * 由动作名推出目标类型（第一个下划线前的前缀）。
     *
     * <p>{@link #ANSWER_COMMENT_DELETE} 与 {@link #QUESTION_COMMENT_DELETE} 是例外：目标类型本身带下划线，
     * 按前缀推会得到 ANSWER，因此先按最长前缀匹配。
     */
    public static String targetTypeOf(String action) {
        if (action != null && action.startsWith(ReportTargetType.ANSWER_COMMENT + "_")) {
            return ReportTargetType.ANSWER_COMMENT;
        }
        if (action != null && action.startsWith(ReportTargetType.QUESTION_COMMENT + "_")) {
            return ReportTargetType.QUESTION_COMMENT;
        }
        int idx = action.indexOf('_');
        return idx > 0 ? action.substring(0, idx) : action;
    }

    public static boolean isValid(String action) {
        return REPORT_RESOLVE.equals(action) || CONTENT_ACTIONS.contains(action) || USER_ACTIONS.contains(action)
                || ANNOUNCEMENT_ACTIONS.contains(action) || TAXONOMY_ACTIONS.contains(action);
    }

    /**
     * 日志筛选：类别 → 动作集合；精确动作名 → 单元素集合；空 / ALL / 未知值 → 空集合（不过滤）。
     * 未知值先由 {@link #isValidFilter} 在 Controller 侧拦成 400/10001，这里只做映射。
     */
    public static List<String> resolveFilter(String value) {
        if (value == null || value.isBlank() || "ALL".equalsIgnoreCase(value)) {
            return List.of();
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case "REPORT" -> List.of(REPORT_RESOLVE);
            case "CONTENT" -> CONTENT_ACTIONS;
            case "USER" -> USER_ACTIONS;
            case "ANNOUNCEMENT" -> ANNOUNCEMENT_ACTIONS;
            case "TAXONOMY" -> TAXONOMY_ACTIONS;
            default -> isValid(normalized) ? List.of(normalized) : List.of();
        };
    }

    /** 筛选值是否可识别（空 / ALL / 五个类别 / 任一精确动作） */
    public static boolean isValidFilter(String value) {
        if (value == null || value.isBlank() || "ALL".equalsIgnoreCase(value)) {
            return true;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        return "REPORT".equals(normalized) || "CONTENT".equals(normalized) || "USER".equals(normalized)
                || "ANNOUNCEMENT".equals(normalized) || "TAXONOMY".equals(normalized)
                || isValid(normalized);
    }
}
