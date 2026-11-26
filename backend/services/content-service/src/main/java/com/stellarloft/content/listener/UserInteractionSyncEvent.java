package com.stellarloft.content.listener;

import com.stellarloft.identity.api.ReputationAction;

import java.util.List;

/**
 * 内容写入事务提交后异步同步到 {@code identity-service} 的指令集（PERF-01）。
 * 所有远端统计 / 声望 / 徽章写入均只在本地事务提交后执行，避免主写事务持数据库连接与表行锁等待 RPC。
 */
public record UserInteractionSyncEvent(List<Command> commands) {

    public sealed interface Command {
    }

    public record AdjustPostCount(Long userId, int delta) implements Command {
    }

    public record AdjustLikeReceivedCount(Long userId, int delta) implements Command {
    }

    public record AdjustAnswerCount(Long userId, int delta) implements Command {
    }

    public record AdjustQuestionCount(Long userId, int delta) implements Command {
    }

    public record AdjustReputation(Long userId, ReputationAction action, String targetType, Long targetId)
            implements Command {
    }

    public record RevokePostInteractions(Long authorId, Long postId, int likeCount, int favoriteCount)
            implements Command {
    }

    public record RevokeAnswerInteractions(Long authorId, Long answerId, int upvoteCount) implements Command {
    }

    public record AwardBadge(Long userId, String badgeCode) implements Command {
    }
}
