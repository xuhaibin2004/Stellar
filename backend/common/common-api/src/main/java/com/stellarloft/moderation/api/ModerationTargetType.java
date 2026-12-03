package com.stellarloft.moderation.api;

import java.util.List;

/**
 * 治理操作日志目标类型全集（写入 t_moderation_log.target_type）。
 *
 * <p>与 {@link ReportTargetType}（仅 8 类可举报目标）不同：日志的 target_type 还包括
 * 不接受用户举报的治理对象——公告、板块、标签、徽章、敏感词词库，以及日志动作自身（{@link #LOG}）。
 * 后台日志按 target_type 筛选时必须用本类的 {@link #isValid}，绝不可误用
 * {@code ReportTargetType.isValid}（会把 ANNOUNCEMENT / BOARD / TAG 等合法日志误判为非法）。
 *
 * <p>用常量 + 校验而不是 enum：库里存字符串，DTO 校验要给出中文错误信息，
 * enum 反序列化失败会被兜底成「请求体格式错误」。列宽 VARCHAR(16)：
 * 最长的 QUESTION_COMMENT 恰 16 字符（等于上限，不越界）。
 */
public final class ModerationTargetType {

    public static final String POST = "POST";
    public static final String COMMENT = "COMMENT";
    public static final String QUESTION = "QUESTION";
    public static final String ANSWER = "ANSWER";
    public static final String USER = "USER";
    public static final String MESSAGE = "MESSAGE";
    public static final String ANSWER_COMMENT = "ANSWER_COMMENT";
    public static final String QUESTION_COMMENT = "QUESTION_COMMENT";

    /** 举报工单自身（受理 / 驳回 / 自动收敛的审计行指向 REPORT:id） */
    public static final String REPORT = "REPORT";

    /** 公告管理（创建 / 更新 / 发布 / 归档 / 删除） */
    public static final String ANNOUNCEMENT = "ANNOUNCEMENT";

    /** 板块管理（创建 / 更新 / 启用 / 停用） */
    public static final String BOARD = "BOARD";

    /** 标签管理（新建 / 改名 / 合并 / 删除 / 启停 / 别名增删） */
    public static final String TAG = "TAG";

    /** 徽章管理（预留：徽章 CRUD / 人工颁撤审计） */
    public static final String BADGE = "BADGE";

    /**
     * 后台操作日志自身：无具体业务目标的治理动作（如 {@link ModerationAction#ADMIN_LOG_EXPORT}
     * 导出审计）写 target_type=LOG、target_id=0。
     */
    public static final String LOG = "LOG";

    /**
     * 动态敏感词词库（创建 / 修改 / 启停 / 删除 / 批量导入 / 手动重载）。
     *
     * <p>14 字符 ≤ {@code VARCHAR(16)}，可安全落库。注意 {@code ModerationAction#targetTypeOf}
     * 必须对它做前缀特判：按「首个下划线」切分会得到 {@code "SENSITIVE"}（同样塞得进列宽，
     * 因此不会报错，只会让日志筛选静默错位）。
     *
     * <p>批量导入与手动重载没有单一业务目标，落库显式写 {@code target_id = 0}。
     */
    public static final String SENSITIVE_WORD = "SENSITIVE_WORD";

    /**
     * 申诉工单（第 N 轮新增）：用户针对封禁/禁言/内容隐藏/驳回/删除提交申诉，审理时写
     * target_type=APPEAL、target_id=申诉单 ID（而非原内容目标），详见 t_appeal。
     */
    public static final String APPEAL = "APPEAL";

    public static final List<String> ALL = List.of(POST, COMMENT, QUESTION, ANSWER, USER, MESSAGE,
            ANSWER_COMMENT, QUESTION_COMMENT, REPORT, ANNOUNCEMENT, BOARD, TAG, BADGE, LOG,
            SENSITIVE_WORD, APPEAL);

    private ModerationTargetType() {
    }

    public static boolean isValid(String value) {
        // List.of 的 contains(null) 会抛 NPE，这里必须显式判空
        return value != null && ALL.contains(value);
    }
}
