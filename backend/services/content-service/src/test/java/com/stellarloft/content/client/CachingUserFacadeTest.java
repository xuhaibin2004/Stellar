package com.stellarloft.content.client;

import com.stellarloft.common.cache.UserSnapshotCache;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CachingUserFacadeTest {

    private final UserFacade delegate = mock(UserFacade.class);
    private final UserSnapshotCache cache = mock(UserSnapshotCache.class);
    private final CachingUserFacade facade = new CachingUserFacade(delegate, cache);

    @Test
    void postCountChangeEvictsAuthorSnapshot() {
        facade.adjustPostCount(7L, 1);

        verify(delegate).adjustPostCount(7L, 1);
        verify(cache).evict(7L);
    }

    @Test
    void answerAndQuestionCountChangesEvictAuthorSnapshot() {
        facade.adjustAnswerCount(7L, 1);
        facade.adjustQuestionCount(7L, 1);

        verify(cache, times(2)).evict(7L);
    }

    @Test
    void blockedRelationsAreNeverCached() {
        when(delegate.listBlockedRelationIds(7L)).thenReturn(List.of(2L, 3L));

        assertThat(facade.listBlockedRelationIds(7L)).containsExactly(2L, 3L);

        verify(delegate).listBlockedRelationIds(7L);
        verifyNoInteractions(cache);
    }

    @Test
    void guestViewerDoesNotDelegateOrCache() {
        assertThat(facade.listBlockedRelationIds(null)).isEmpty();

        verifyNoInteractions(delegate, cache);
    }
}
