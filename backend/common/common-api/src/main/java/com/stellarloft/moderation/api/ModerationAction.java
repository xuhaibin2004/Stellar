package com.stellarloft.moderation.api;

import java.util.List;

/**
 * 治理动作常量（写入 t_moderation_log.action）。
 *
 * <p>命名规则：{@code 目标类型_动作}，因此 targetType 可由第一个下划线前的前缀直接推出。
 * 后台日志筛选按「类别」聚合：REPORT（举报处理）/ CONTENT（内容处置）/ USER（用户处罚）/
 * ANNOUNCEMENT（公告）/ TAXONOMY（板块与标签）/ BADGE（徽章）/ LOG（日志自身）/
 * SENSITIVE_WORD（敏感词词库），也接受单个精确动作名。
 */
public final class ModerationAction {

    public static final String REPORT_RESOLVE = "REPORT_RESOLVE";

    /**
     * 同目标关联举报自动收敛（治理运营轮次新增）。
     *
     * <p>两种触发来源共用本动作：① 单条受理/驳回时顺带收敛同目标其余 PENDING 工单；
     * ② 管理员不经举报队列直接隐藏/删除内容后的联动收敛。
     * 审计行的 target_type / target_id 落「被处置的内容目标」（POST:id / COMMENT:id 等，
     * 而非 REPORT:id），便于按目标回溯该内容身上的全部举报处理历史；日志筛选仍归 REPORT 类别。
     */
    public static final String REPORT_AUTO_CONVERGE = "REPORT_AUTO_CONVERGE";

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

    // ===== 身份与激励后台闭环轮次新增：角色升降 / DISABLED 启停 / 人工调分（target_type=USER） =====
    public static final String USER_ROLE_CHANGE = "USER_ROLE_CHANGE";
    public static final String USER_DISABLE = "USER_DISABLE";
    public static final String USER_ENABLE = "USER_ENABLE";
    public static final String USER_REPUTATION_ADJUST = "USER_REPUTATION_ADJUST";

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

    // ===== 公告运营轮次新增：定时发布与到点自动发布 =====
    /** 管理员排期 / 调整定时发布时间（DRAFT / SCHEDULED / ARCHIVED → SCHEDULED） */
    public static final String ANNOUNCEMENT_SCHEDULE = "ANNOUNCEMENT_SCHEDULE";
    /** 管理员撤销排期（SCHEDULED → DRAFT 并清空定时发布时间；已到点抢先发布则 409） */
    public static final String ANNOUNCEMENT_SCHEDULE_CANCEL = "ANNOUNCEMENT_SCHEDULE_CANCEL";
    /** 定时发布任务到点自动发布（操作人 {@link SystemOperator#ID} = 0，展示为「系统自动」） */
    public static final String ANNOUNCEMENT_AUTO_PUBLISH = "ANNOUNCEMENT_AUTO_PUBLISH";

    // ===== 审核运营轮次新增：板块 / 标签管理 =====
    public static final String BOARD_CREATE = "BOARD_CREATE";
    public static final String BOARD_UPDATE = "BOARD_UPDATE";
    public static final String BOARD_ACTIVATE = "BOARD_ACTIVATE";
    public static final String BOARD_DEACTIVATE = "BOARD_DEACTIVATE";
    public static final String TAG_RENAME = "TAG_RENAME";
    public static final String TAG_MERGE = "TAG_MERGE";
    public static final String TAG_DELETE = "TAG_DELETE";

    // ===== 标签治理轮次新增：新建 / 启停 / 别名（target_type 按前缀推得 TAG，无需例外分支） =====
    public static final String TAG_CREATE = "TAG_CREATE";
    public static final String TAG_ACTIVATE = "TAG_ACTIVATE";
    public static final String TAG_DEACTIVATE = "TAG_DEACTIVATE";
    public static final String TAG_ALIAS_ADD = "TAG_ALIAS_ADD";
    public static final String TAG_ALIAS_REMOVE = "TAG_ALIAS_REMOVE";

    // ===== 私信轮次新增：管理员删除违规私信（软删，target_type=MESSAGE） =====
    public static final String MESSAGE_DELETE = "MESSAGE_DELETE";

    // ===== 治理运营轮次新增：后台日志导出取证（target_type=LOG，target_id=0） =====
    public static final String ADMIN_LOG_EXPORT = "ADMIN_LOG_EXPORT";

    // ===== 身份与激励后台闭环轮次新增：徽章后台 CRUD 与人工颁撤（target_type=BADGE / USER） =====
    public static final String BADGE_CREATE = "BADGE_CREATE";
    public static final String BADGE_UPDATE = "BADGE_UPDATE";
    public static final String BADGE_DELETE = "BADGE_DELETE";
    /** 管理员手动授予徽章（target_type=USER，target_id=获章用户） */
    public static final String BADGE_GRANT = "BADGE_GRANT";
    /** 管理员撤销误颁徽章（target_type=USER，target_id=被撤用户） */
    public static final String BADGE_REVOKE = "BADGE_REVOKE";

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

    /** 用户处罚 + 账号安全管理类（管理员账号安全轮次起含 USER_2FA_* / USER_FORCE_LOGOUT；到期自动解除轮次起含 USER_AUTO_*；身份激励后台闭环轮次起含角色升降 / DISABLED 启停 / 人工调分） */
    public static final List<String> USER_ACTIONS = List.of(USER_BAN, USER_UNBAN, USER_MUTE, USER_UNMUTE,
            USER_AUTO_UNBAN, USER_AUTO_UNMUTE,
            USER_2FA_RESET, USER_FORCE_LOGOUT, USER_2FA_REQUIRED, USER_2FA_UNREQUIRED,
            USER_ROLE_CHANGE, USER_DISABLE, USER_ENABLE, USER_REPUTATION_ADJUST);

    /** 公告管理类（仅 ADMIN；公告运营轮次起含定时排期 / 撤销 / 到点自动发布） */
    public static final List<String> ANNOUNCEMENT_ACTIONS = List.of(
            ANNOUNCEMENT_CREATE, ANNOUNCEMENT_UPDATE, ANNOUNCEMENT_PUBLISH, ANNOUNCEMENT_ARCHIVE,
            ANNOUNCEMENT_DELETE, ANNOUNCEMENT_SCHEDULE, ANNOUNCEMENT_SCHEDULE_CANCEL,
            ANNOUNCEMENT_AUTO_PUBLISH);

    /** 板块 / 标签管理类（分类学运营，仅 ADMIN；标签治理轮次起含新建 / 启停 / 别名增删） */
    public static final List<String> TAXONOMY_ACTIONS = List.of(
            BOARD_CREATE, BOARD_UPDATE, BOARD_ACTIVATE, BOARD_DEACTIVATE,
            TAG_CREATE, TAG_RENAME, TAG_MERGE, TAG_DELETE,
            TAG_ACTIVATE, TAG_DEACTIVATE, TAG_ALIAS_ADD, TAG_ALIAS_REMOVE);

    /** 后台日志自身类（导出取证等无具体业务目标的治理动作，target_type=LOG，仅 ADMIN） */
    public static final List<String> LOG_ACTIONS = List.of(ADMIN_LOG_EXPORT);

    /** 徽章运营类（定义 CRUD 的 target_type=BADGE；手颁 / 回收的 target_type=USER，仅 ADMIN） */
    public static final List<String> BADGE_ACTIONS = List.of(
            BADGE_CREATE, BADGE_UPDATE, BADGE_DELETE, BADGE_GRANT, BADGE_REVOKE);

    // ===== 动态敏感词词库轮次新增：target_type=SENSITIVE_WORD =====

    /** 管理员新增词条 */
    public static final String SENSITIVE_WORD_CREATE = "SENSITIVE_WORD_CREATE";
    /** 管理员修改词条（词面 / 分类 / 匹配模式 / 备注） */
    public static final String SENSITIVE_WORD_UPDATE = "SENSITIVE_WORD_UPDATE";
    /** 启用词条（由 0→1；幂等，已是启用态不重复记审计） */
    public static final String SENSITIVE_WORD_ACTIVATE = "SENSITIVE_WORD_ACTIVATE";
    /** 停用词条（由 1→0；停用后不参与拦截，记录保留） */
    public static final String SENSITIVE_WORD_DEACTIVATE = "SENSITIVE_WORD_DEACTIVATE";
    /** 物理删除词条（释放唯一键，同名词之后可重新录入） */
    public static final String SENSITIVE_WORD_DELETE = "SENSITIVE_WORD_DELETE";
    /** 批量导入：一次导入只记一条审计（target_id=0），detail 写 imported / skipped 计数 */
    public static final String SENSITIVE_WORD_BATCH_IMPORT = "SENSITIVE_WORD_BATCH_IMPORT";
    /** 管理员手动重载词库并广播（target_id=0） */
    public static final String SENSITIVE_WORD_RELOAD = "SENSITIVE_WORD_RELOAD";

    /**
     * 敏感词词库管理类。
     *
     * <p>与其它类别不同，本类动作的 {@code target_type} <b>不按「首个下划线前缀」推出</b>：
     * {@code SENSITIVE_WORD_CREATE} 按前缀切会得到 {@code "SENSITIVE"}。见
     * {@link #targetTypeOf(String)} 的特判分支。
     */
    public static final List<String> SENSITIVE_WORD_ACTIONS = List.of(
            SENSITIVE_WORD_CREATE, SENSITIVE_WORD_UPDATE, SENSITIVE_WORD_ACTIVATE,
            SENSITIVE_WORD_DEACTIVATE, SENSITIVE_WORD_DELETE, SENSITIVE_WORD_BATCH_IMPORT,
            SENSITIVE_WORD_RELOAD);

    // ===== 用户申诉系统新增：target_type=APPEAL，target_id=申诉单 ID =====
    public static final String APPEAL_APPROVE = "APPEAL_APPROVE";
    public static final String APPEAL_REJECT = "APPEAL_REJECT";

    /** 申诉审理类（通过/驳回均落在 t_appeal 自身，而非原治理目标，target_type=APPEAL） */
    public static final List<String> APPEAL_ACTIONS = List.of(APPEAL_APPROVE, APPEAL_REJECT);

    private ModerationAction() {
    }

    /**
     * 由动作名推出目标类型（第一个下划线前的前缀）。
     *
     * <p>{@link #ANSWER_COMMENT_DELETE} 与 {@link #QUESTION_COMMENT_DELETE} 是例外：目标类型本身带下划线，
     * 按前缀推会得到 ANSWER，因此先按最长前缀匹配。{@link #BADGE_GRANT} / {@link #BADGE_REVOKE}
     * 同为例外：审计行落库时以「被操作的用户」为目标（target_type=USER），与 {@code USER_BAN} 同口径。
     * {@link #ADMIN_LOG_EXPORT} 亦为例外：导出取证无具体业务目标（落库显式写 target_type=LOG、
     * target_id=0），按前缀推会误得 ADMIN。
     *
     * <p>{@code SENSITIVE_WORD_*} 是第四类例外，而且是最危险的一类：目标类型 {@code SENSITIVE_WORD}
     * 自带下划线，按前缀切会得到 {@code "SENSITIVE"}——它<b>恰好也塞得进 VARCHAR(16)</b>，
     * 因此不会在落库时报错，只会让「按敏感词词库筛选治理日志」永远查不到数据。
     */
    public static String targetTypeOf(String action) {
        if (action == null) {
            // 下游 action.indexOf('_') 会抛 NPE；未知动作按「无目标类型」处理
            return null;
        }
        if (action.startsWith(ReportTargetType.ANSWER_COMMENT + "_")) {
            return ReportTargetType.ANSWER_COMMENT;
        }
        if (action.startsWith(ReportTargetType.QUESTION_COMMENT + "_")) {
            return ReportTargetType.QUESTION_COMMENT;
        }
        if (action.startsWith(ModerationTargetType.SENSITIVE_WORD + "_")) {
            return ModerationTargetType.SENSITIVE_WORD;
        }
        if (BADGE_GRANT.equals(action) || BADGE_REVOKE.equals(action)) {
            return ReportTargetType.USER;
        }
        if (ADMIN_LOG_EXPORT.equals(action)) {
            return ModerationTargetType.LOG;
        }
        int idx = action.indexOf('_');
        return idx > 0 ? action.substring(0, idx) : action;
    }

    public static boolean isValid(String action) {
        // 各 *_ACTIONS 均为 List.of(...) 不可变集合，contains(null) 会抛 NPE，必须先行判空
        if (action == null) {
            return false;
        }
        return REPORT_RESOLVE.equals(action) || REPORT_AUTO_CONVERGE.equals(action)
                || CONTENT_ACTIONS.contains(action) || USER_ACTIONS.contains(action)
                || ANNOUNCEMENT_ACTIONS.contains(action) || TAXONOMY_ACTIONS.contains(action)
                || LOG_ACTIONS.contains(action) || BADGE_ACTIONS.contains(action)
                || SENSITIVE_WORD_ACTIONS.contains(action) || APPEAL_ACTIONS.contains(action);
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
            case "REPORT" -> List.of(REPORT_RESOLVE, REPORT_AUTO_CONVERGE);
            case "CONTENT" -> CONTENT_ACTIONS;
            case "USER" -> USER_ACTIONS;
            case "ANNOUNCEMENT" -> ANNOUNCEMENT_ACTIONS;
            case "TAXONOMY" -> TAXONOMY_ACTIONS;
            case "LOG" -> LOG_ACTIONS;
            case "BADGE" -> BADGE_ACTIONS;
            case "SENSITIVE_WORD" -> SENSITIVE_WORD_ACTIONS;
            case "APPEAL" -> APPEAL_ACTIONS;
            default -> isValid(normalized) ? List.of(normalized) : List.of();
        };
    }

    /** 筛选值是否可识别（空 / ALL / 八个类别 / 任一精确动作） */
    public static boolean isValidFilter(String value) {
        if (value == null || value.isBlank() || "ALL".equalsIgnoreCase(value)) {
            return true;
        }
        String normalized = value.trim().toUpperCase(java.util.Locale.ROOT);
        return "REPORT".equals(normalized) || "CONTENT".equals(normalized) || "USER".equals(normalized)
                || "ANNOUNCEMENT".equals(normalized) || "TAXONOMY".equals(normalized)
                || "LOG".equals(normalized) || "BADGE".equals(normalized)
                || "SENSITIVE_WORD".equals(normalized) || "APPEAL".equals(normalized)
                || isValid(normalized);
    }
}
