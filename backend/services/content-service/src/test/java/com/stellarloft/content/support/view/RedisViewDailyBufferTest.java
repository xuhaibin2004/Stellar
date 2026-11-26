package com.stellarloft.content.support.view;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.SetOperations;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RedisViewDailyBufferTest {

    private static final LocalDate DATE = LocalDate.of(2026, 1, 1);

    @Test
    @SuppressWarnings("unchecked")
    void recordsMemberWithTtl() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);

        RedisViewDailyBuffer buffer = new RedisViewDailyBuffer(redis);
        buffer.recordPost(7L, "u:1", DATE);

        verify(redis).execute(
                any(RedisScript.class),
                eq(List.of(ViewKeys.POST_ROWS)),
                eq(ViewKeys.rowMember(DATE, 7L, "u:1")),
                eq(Long.toString(ViewKeys.ROW_BUFFER_TTL.toMillis())));
    }

    @Test
    @SuppressWarnings("unchecked")
    void peekParsesMembersAndCleansMalformedOnes() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);
        when(setOps.members(ViewKeys.QUESTION_ROWS))
                .thenReturn(Set.of(ViewKeys.rowMember(DATE, 9L, "g:abc"), "bad-member"));

        RedisViewDailyBuffer buffer = new RedisViewDailyBuffer(redis);

        assertThat(buffer.peekQuestionRows()).containsExactly(new ViewDailyRow(DATE, 9L, "g:abc"));
        verify(setOps).remove(ViewKeys.QUESTION_ROWS, "bad-member");
    }

    @Test
    @SuppressWarnings("unchecked")
    void ackRemovesExactMembers() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        SetOperations<String, String> setOps = mock(SetOperations.class);
        when(redis.opsForSet()).thenReturn(setOps);

        RedisViewDailyBuffer buffer = new RedisViewDailyBuffer(redis);
        buffer.ackPostRows(List.of(new ViewDailyRow(DATE, 7L, "u:1")));

        verify(setOps).remove(ViewKeys.POST_ROWS, ViewKeys.rowMember(DATE, 7L, "u:1"));
    }
}
