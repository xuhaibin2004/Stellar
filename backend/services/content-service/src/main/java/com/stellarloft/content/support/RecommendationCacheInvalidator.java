package com.stellarloft.content.support;

import com.stellarloft.common.cache.JsonCache;
import com.stellarloft.content.listener.UserInteractionSyncEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
public class RecommendationCacheInvalidator {

    private final JsonCache cache;

    public RecommendationCacheInvalidator(JsonCache cache) {
        this.cache = cache;
    }

    public void invalidateAllAfterCommit() {
        cache.bumpVersionAfterCommit("rec:feed");
        cache.bumpVersionAfterCommit("rec:related");
    }

    @EventListener
    public void invalidateAfterContentChange(UserInteractionSyncEvent event) {
        if (event.commands().stream().anyMatch(command -> command instanceof UserInteractionSyncEvent.AdjustPostCount
                || command instanceof UserInteractionSyncEvent.AdjustReputation reputation
                && "POST".equals(reputation.targetType())
                && (reputation.action() == com.stellarloft.identity.api.ReputationAction.CONTENT_HIDDEN
                || reputation.action() == com.stellarloft.identity.api.ReputationAction.CONTENT_RESTORED
                || reputation.action() == com.stellarloft.identity.api.ReputationAction.CONTENT_DELETED))) {
            invalidateAllAfterCommit();
        }
    }

    @EventListener
    public void invalidateAfterPostEdit(PostChanged event) {
        invalidateAllAfterCommit();
    }

    public record PostChanged(Long postId) { }
}
