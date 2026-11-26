package com.stellarloft.identity.event;

/**
 * 徽章被授予（事务提交后由通知监听器消费）。
 *
 * <p>只增不撤：同一用户同一徽章只授予一次，因此事件天然至多一次。
 */
public record BadgeAwardedEvent(

        /** 获得徽章的用户 */
        Long userId,

        /** 徽章编码（t_badge.code） */
        String badgeCode,

        /** 徽章展示名（文案快照用，之后改名不回溯） */
        String badgeName,

        /** 图标字符（emoji） */
        String badgeIcon
) {
}