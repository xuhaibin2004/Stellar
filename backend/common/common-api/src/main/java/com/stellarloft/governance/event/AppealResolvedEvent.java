package com.stellarloft.governance.event;

/**
 * 申诉审理完成事件（事务提交后异步通知申诉人；通过时联动恢复结果已落定）。
 *
 * @param appealId          申诉工单 ID
 * @param recipientId       接收者（申诉人）
 * @param operatorId        审理人（与申诉人相同时通知服务会跳过，但正常路径不可自审）
 * @param appealType        USER_BAN / USER_MUTE / CONTENT_HIDE / CONTENT_REJECT / CONTENT_DELETE
 * @param targetType        USER / POST / QUESTION / ANSWER / COMMENT / ANSWER_COMMENT / QUESTION_COMMENT
 * @param targetId          申诉目标 ID
 * @param contextId         跳转父内容 ID（无父内容为 null）
 * @param targetTitle       目标摘要快照（文案素材，监听器不反查业务表）
 * @param approved          true=通过，false=驳回
 * @param handleNote        审理结论说明（驳回原因 / 通过备注）
 * @param restorationStatus 联动恢复结果：NONE / RESTORED / ALREADY_RESTORED / MANUAL_REQUIRED / FAILED
 */
public record AppealResolvedEvent(
        Long appealId,
        Long recipientId,
        Long operatorId,
        String appealType,
        String targetType,
        Long targetId,
        Long contextId,
        String targetTitle,
        boolean approved,
        String handleNote,
        String restorationStatus
) {
}
