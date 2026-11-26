package com.stellarloft.governance.event;

/**
 * 举报处理完成事件（事务提交后异步通知举报人）。
 *
 * @param reportId    工单 ID
 * @param reporterId  接收者（举报人）
 * @param handlerId   触发者（处理人）；与举报人相同时通知服务会跳过
 * @param accepted    true=受理，false=驳回
 * @param targetTitle 目标摘要快照（文案素材，监听器不反查业务表）
 */
public record ReportResolvedEvent(
        Long reportId,
        Long reporterId,
        Long handlerId,
        boolean accepted,
        String targetTitle
) {
}