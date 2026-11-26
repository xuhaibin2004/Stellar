package com.stellarloft.content.client;

import com.stellarloft.common.cache.UserSnapshotCache;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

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
}
